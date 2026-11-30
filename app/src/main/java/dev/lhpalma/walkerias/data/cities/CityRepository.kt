package dev.lhpalma.walkerias.data.cities

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.lhpalma.walkerias.BuildConfig
import dev.lhpalma.walkerias.data.DayProcessor
import dev.lhpalma.walkerias.data.OverpassException
import dev.lhpalma.walkerias.data.bus.BusRepository
import dev.lhpalma.walkerias.data.bus.OsmBusCity
import dev.lhpalma.walkerias.data.regions.RegionRepository
import dev.lhpalma.walkerias.data.streets.StreetRepository
import dev.lhpalma.walkerias.diag.Diagnostics
import dev.lhpalma.walkerias.domain.regions.DistrictSet
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** Cidade achada na busca. [lat]/[lon] é um ponto dentro dela (o centro administrativo). */
data class CitySearchResult(val name: String, val state: String, val lat: Double, val lon: Double, val osmId: Long)

/** Busca de cidades no Nominatim (geocodificador do OpenStreetMap), só no Brasil. */
object Nominatim {
    fun url(query: String) =
        "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&countrycodes=br&limit=10&featureType=city&q=" +
            URLEncoder.encode(query.trim(), "UTF-8")

    fun parse(text: String): List<CitySearchResult> {
        val arr = JSONArray(text)
        val out = LinkedHashMap<Long, CitySearchResult>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("osm_type") != "relation") continue
            val addr = o.optJSONObject("address")
            val name = o.optString("name").ifBlank { addr?.optString("city").orEmpty() }.ifBlank { continue }
            val id = o.optLong("osm_id")
            out.getOrPut(id) {
                CitySearchResult(name, addr?.optString("state").orEmpty(), o.optString("lat").toDouble(), o.optString("lon").toDouble(), id)
            }
        }
        return out.values.toList()
    }
}

/**
 * Tela CIDADES: buscar uma cidade e baixar bairros, ruas e pontos de ônibus dela sem estar lá.
 * Os downloads são pedidos por você, então vão em qualquer rede.
 */
object CityRepository {
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    internal fun setStatus(s: String?) { _status.value = s }

    suspend fun search(query: String): List<CitySearchResult> = withContext(Dispatchers.IO) {
        val conn = (URL(Nominatim.url(query)).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 20_000
            setRequestProperty("User-Agent", "Walkerias/${BuildConfig.VERSION_NAME} (github.com/LHPalma/walkerias-mobile)")
            setRequestProperty("Accept-Language", "pt-BR")
        }
        try {
            if (conn.responseCode != 200) throw IllegalStateException("busca respondeu ${conn.responseCode}")
            Nominatim.parse(conn.inputStream.bufferedReader().readText())
        } finally {
            conn.disconnect()
        }
    }

    /** Baixa os bairros da cidade e, fora da cidade embutida, os pontos de ônibus do OSM. */
    fun add(context: Context, r: CitySearchResult) {
        enqueue(context, "city-${r.osmId}", workDataOf(CityDownloadWorker.KIND to "regions", "lat" to r.lat, "lon" to r.lon, "name" to r.name))
        _status.value = "Baixando ${r.name}…"
    }

    /**
     * Ônibus do OSM de uma cidade. Pedido por você: agora, em qualquer rede. Automático
     * ([quiet]): em segundo plano, sem trocar um download que já está na fila.
     */
    fun downloadBus(context: Context, set: DistrictSet, wifiOnly: Boolean = false, quiet: Boolean = false) {
        enqueue(
            context, "bus-${set.osmAreaId}", workDataOf(CityDownloadWorker.KIND to "bus", "area" to set.osmAreaId, "name" to set.city, "quiet" to quiet),
            network = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
            policy = if (quiet) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE,
        )
        if (!quiet) _status.value = "Baixando os ônibus de ${set.city}…"
    }

    fun downloadStreets(context: Context, set: DistrictSet) = StreetRepository.want(context, set.districts.map { it.id })

    private fun enqueue(
        context: Context, name: String, data: androidx.work.Data,
        network: NetworkType = NetworkType.CONNECTED, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE,
    ) {
        val req = OneTimeWorkRequestBuilder<CityDownloadWorker>()
            .setInputData(data)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, Duration.ofMinutes(1))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(name, policy, req)
    }
}

class CityDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val name = inputData.getString("name").orEmpty()
        return try {
            when (inputData.getString(KIND)) {
                "regions" -> {
                    val set = RegionRepository.download(ctx, inputData.getDouble("lat", 0.0), inputData.getDouble("lon", 0.0))
                    if (set == null) {
                        CityRepository.setStatus("$name não tem bairros no OpenStreetMap.")
                        return Result.success()
                    }
                    CityRepository.setStatus("${set.city}: ${set.districts.size} bairros baixados.")
                    DayProcessor.rebuild(ctx, RegionRepository.index.value)
                    CityRepository.setStatus("${set.city}: ${set.districts.size} bairros baixados. Baixando os ônibus…")
                    val osm = BusRepository.downloadCity(ctx, set.osmAreaId, set.city)
                    CityRepository.setStatus("${set.city}: ${set.districts.size} bairros e ${busText(osm)}.")
                }
                "bus" -> {
                    val osm = BusRepository.downloadCity(ctx, inputData.getLong("area", 0L), name)
                    Diagnostics.log(ctx, "ONIBUS", "$name: ${busText(osm)}")
                    if (!inputData.getBoolean("quiet", false)) CityRepository.setStatus("$name: ${busText(osm)}.")
                }
            }
            Result.success()
        } catch (e: Exception) {
            val why = (e as? OverpassException)?.reason ?: e.message ?: e.javaClass.simpleName
            val retry = (e as? OverpassException)?.retryable != false && runAttemptCount < 3
            if (!inputData.getBoolean("quiet", false)) CityRepository.setStatus("Não consegui baixar $name ($why)." + if (retry) " Tento de novo em instantes." else "")
            Diagnostics.log(ctx, "ONIBUS", "falhou baixar $name: $why")
            if (retry) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KIND = "kind"

        /** "239 pontos e 11 linhas de ônibus do OpenStreetMap (2 incompletas, com aviso)". */
        fun busText(osm: OsmBusCity): String {
            val byCode = osm.patterns.groupBy { it.code }
            val lines = byCode.size
            val inc = byCode.count { (_, ps) -> ps.all { it.incomplete } }
            return "${osm.stops.size} pontos e $lines linha${if (lines == 1) "" else "s"} de ônibus do OpenStreetMap" +
                if (inc > 0) " ($inc incompleta${if (inc == 1) "" else "s"}, com aviso)" else ""
        }
    }
}
