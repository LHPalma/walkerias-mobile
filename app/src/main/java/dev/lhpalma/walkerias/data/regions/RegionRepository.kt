package dev.lhpalma.walkerias.data.regions

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.lhpalma.walkerias.BuildConfig
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.ExploreRepository
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.DistrictSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Bairros por cidade. São Paulo vem embutido no APK (funciona desde a primeira abertura);
 * as outras cidades o app baixa sozinho do OpenStreetMap (Overpass) quando você grava por lá,
 * por padrão só no Wi-Fi.
 */
object RegionRepository {
    private const val ASSET = "regions/sao-paulo.json"
    private const val DIR = "regions"
    private const val PREFS = "regions"
    private const val OVERPASS = "https://overpass-api.de/api/interpreter"
    /** Não tenta de novo o mesmo lugar sem bairros antes disso. */
    private const val RETRY_MS = 24 * 3_600_000L

    private val _index = MutableStateFlow(DistrictIndex.EMPTY)
    val index: StateFlow<DistrictIndex> = _index
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    @Volatile private var loaded = false

    suspend fun load(context: Context): DistrictIndex = withContext(Dispatchers.IO) {
        if (!loaded) reload(context)
        _index.value
    }

    fun reload(context: Context) {
        val sets = LinkedHashMap<Long, DistrictSet>()
        runCatching {
            context.assets.open(ASSET).use { RegionCodec.decode(it.readBytes().toString(Charsets.UTF_8)) }
        }.getOrNull()?.let { sets[it.osmAreaId] = it }
        File(context.filesDir, DIR).listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
            runCatching { RegionCodec.decode(f.readText()) }.getOrNull()?.let { sets[it.osmAreaId] = it }
        }
        _index.value = DistrictIndex(sets.values.toList())
        loaded = true
    }

    /** Cidades baixadas ou embutidas, para mostrar nos Ajustes. */
    fun summary(): String = _index.value.sets.joinToString(" · ") { "${it.city} (${it.districts.size})" }

    /**
     * Pede o download dos bairros do lugar, se ele ainda não estiver coberto. O WorkManager
     * espera o Wi-Fi quando [wifiOnly] e tenta de novo se falhar.
     */
    fun request(context: Context, lat: Double, lon: Double, wifiOnly: Boolean, force: Boolean = false) {
        if (!force && _index.value.find(lat, lon) != null) return
        val key = "%.1f,%.1f".format(java.util.Locale.ROOT, lat, lon)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!force && System.currentTimeMillis() - prefs.getLong("tried:$key", 0) < RETRY_MS) return
        prefs.edit().putLong("tried:$key", System.currentTimeMillis()).apply()
        val req = OneTimeWorkRequestBuilder<RegionDownloadWorker>()
            .setInputData(workDataOf("lat" to lat, "lon" to lon))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("region-$key", if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req)
        _status.value = if (wifiOnly) "Baixando bairros quando houver Wi-Fi…" else "Baixando bairros…"
    }

    /** Baixa e grava. Devolve a cidade, ou null se o lugar não tem bairros no OSM. */
    suspend fun download(context: Context, lat: Double, lon: Double): DistrictSet? = withContext(Dispatchers.IO) {
        val body = "data=" + URLEncoder.encode(OverpassDistricts.query(lat, lon), "UTF-8")
        val conn = (URL(OVERPASS).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true
            connectTimeout = 30_000; readTimeout = 150_000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Walkerias/${BuildConfig.VERSION_NAME} (github.com/LHPalma/walkerias-mobile)")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray()) }
            if (conn.responseCode != 200) error("Overpass respondeu ${conn.responseCode}")
            val text = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            val set = OverpassDistricts.parse(text) ?: return@withContext null
            val dir = File(context.filesDir, DIR).apply { mkdirs() }
            File(dir, "${set.osmAreaId}.json").writeText(RegionCodec.encode(set))
            reload(context)
            set
        } finally {
            conn.disconnect()
        }
    }

    internal fun setStatus(s: String?) { _status.value = s }
    fun setStatusPublic(s: String?) { _status.value = s }
}

class RegionDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val lat = inputData.getDouble("lat", Double.NaN)
        val lon = inputData.getDouble("lon", Double.NaN)
        if (lat.isNaN() || lon.isNaN()) return Result.failure()
        return try {
            val set = RegionRepository.download(applicationContext, lat, lon)
            if (set == null) {
                RegionRepository.setStatus("Esse lugar não tem bairros no OpenStreetMap.")
            } else {
                RegionRepository.setStatus("${set.city}: ${set.districts.size} bairros baixados.")
                // quadrados gravados antes ficaram sem bairro: refaz a conta
                ExploreRepository.rebuild(applicationContext.app.database, applicationContext, RegionRepository.index.value)
            }
            Result.success()
        } catch (e: Exception) {
            RegionRepository.setStatus("Falha ao baixar bairros; tento de novo depois.")
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
