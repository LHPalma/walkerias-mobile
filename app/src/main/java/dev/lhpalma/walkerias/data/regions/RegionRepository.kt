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
import dev.lhpalma.walkerias.data.DayProcessor
import dev.lhpalma.walkerias.data.bus.BusRepository
import dev.lhpalma.walkerias.data.Overpass
import dev.lhpalma.walkerias.data.OverpassException
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.DistrictSet
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Bairros por cidade. São Paulo vem embutido no APK (funciona desde a primeira abertura);
 * as outras cidades o app baixa sozinho do OpenStreetMap (Overpass) quando você grava por lá,
 * por padrão só no Wi-Fi.
 */
object RegionRepository {
    private const val ASSET = "regions/sao-paulo.json"
    private const val DIR = "regions"
    private const val PREFS = "regions"
    /** Não tenta de novo o mesmo lugar sem bairros antes disso. */
    private const val RETRY_MS = 24 * 3_600_000L

    private val _index = MutableStateFlow(DistrictIndex.EMPTY)
    val index: StateFlow<DistrictIndex> = _index
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    @Volatile private var loaded = false
    /** Área do OSM da cidade embutida no APK (São Paulo). */
    @Volatile var embeddedAreaId = 0L
        private set

    suspend fun load(context: Context): DistrictIndex = withContext(Dispatchers.IO) {
        if (!loaded) reload(context)
        _index.value
    }

    fun reload(context: Context) {
        val sets = LinkedHashMap<Long, DistrictSet>()
        runCatching {
            context.assets.open(ASSET).use { RegionCodec.decode(it.readBytes().toString(Charsets.UTF_8)) }
        }.getOrNull()?.let { sets[it.osmAreaId] = it; embeddedAreaId = it.osmAreaId }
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
        val key = "%.1f,%.1f".format(Locale.ROOT, lat, lon)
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
        val text = Overpass.query(OverpassDistricts.query(lat, lon))
        val set = OverpassDistricts.parse(text) ?: return@withContext null
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        File(dir, "${set.osmAreaId}.json").writeText(RegionCodec.encode(set))
        reload(context)
        set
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
                DayProcessor.rebuild(applicationContext, RegionRepository.index.value)
                // cidade nova: os ônibus do OSM dela vêm em seguida
                BusRepository.ensureCities(applicationContext)
            }
            Result.success()
        } catch (e: Exception) {
            RegionRepository.setStatus("Não consegui baixar os bairros (${(e as? OverpassException)?.reason ?: e.message ?: e.javaClass.simpleName}). Tento de novo mais tarde.")
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
