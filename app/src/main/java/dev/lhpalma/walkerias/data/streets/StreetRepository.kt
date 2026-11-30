package dev.lhpalma.walkerias.data.streets

import android.content.Context
import androidx.room.withTransaction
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
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.ExploreRepository
import dev.lhpalma.walkerias.data.Overpass
import dev.lhpalma.walkerias.data.OverpassException
import dev.lhpalma.walkerias.data.StreetProgress
import dev.lhpalma.walkerias.data.TrackDatabase
import dev.lhpalma.walkerias.data.regions.RegionRepository
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.GeoPoint
import dev.lhpalma.walkerias.domain.streets.StreetMatcher
import dev.lhpalma.walkerias.domain.streets.StreetSet
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Duration
import java.util.BitSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Ruas por bairro. Não vêm no APK: o app baixa do OpenStreetMap as ruas de cada bairro onde
 * você andou (respeitando o "só no Wi-Fi") e as dos bairros pedidos na tela CIDADES, e guarda
 * em `files/streets/<bairro>.json`.
 */
object StreetRepository {
    private const val DIR = "streets"
    private const val PREFS = "streets"

    private val _sets = MutableStateFlow<Map<Long, StreetSet>>(emptyMap())
    val sets: StateFlow<Map<Long, StreetSet>> = _sets
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status
    private val lock = Mutex()
    @Volatile private var loadedFor: DistrictIndex? = null

    /** Lê os arquivos baixados (uma vez por conjunto de bairros). */
    suspend fun load(context: Context, index: DistrictIndex): Map<Long, StreetSet> = withContext(Dispatchers.IO) {
        if (loadedFor === index) return@withContext _sets.value
        val out = HashMap<Long, StreetSet>()
        dir(context).listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
            runCatching {
                val (id, raw) = StreetCodec.decodeRaw(f.readText())
                val d = index.byId(id) ?: return@runCatching
                out[id] = StreetCodec.build(id, raw, d)
            }
        }
        _sets.value = out
        loadedFor = index
        out
    }

    /** Para os testes: ruas já montadas. */
    fun setForTest(sets: Map<Long, StreetSet>) { _sets.value = sets; loadedFor = null }

    fun hasData(district: Long) = district in _sets.value

    private fun dir(context: Context) = File(context.filesDir, DIR)

    /** Soma o caminho de um dia às ruas de todos os bairros baixados. */
    suspend fun applyDay(db: TrackDatabase, walk: List<GeoPoint>, only: Collection<StreetSet> = _sets.value.values) {
        if (walk.isEmpty() || only.isEmpty()) return
        val la = DoubleArray(walk.size) { walk[it].lat }
        val lo = DoubleArray(walk.size) { walk[it].lon }
        lock.withLock {
            val dao = db.exploreDao()
            for (set in only) {
                val hits = StreetMatcher.match(set, la, lo)
                if (hits.isEmpty()) continue
                val old = dao.streetProgress(set.district).associateBy { it.street }
                val rows = hits.map { (i, bits) ->
                    old[i]?.let { bits.or(BitSet.valueOf(it.bits)) }
                    StreetProgress(set.district, i, bits.toByteArray(), bits.cardinality())
                }
                db.withTransaction { dao.upsertStreets(rows) }
            }
        }
    }

    /** Refaz um bairro com todos os dias gravados (ruas recém-baixadas). */
    suspend fun rebuildDistrict(db: TrackDatabase, set: StreetSet, vehicles: Boolean) {
        lock.withLock { db.exploreDao().clearStreets(set.district) }
        for (day in ExploreRepository.days(db)) {
            val ex = ExploreRepository.dayOf(db, day, vehicles) ?: continue
            applyDay(db, ex.walk, listOf(set))
        }
    }

    /**
     * Bairros sem as ruas: primeiro os onde você andou (quadrados abertos pelo caminho), depois
     * os pedidos na tela CIDADES ([wanted]).
     */
    suspend fun missing(db: TrackDatabase, index: DistrictIndex, wanted: Set<Long> = emptySet()): List<Long> {
        val walked = db.exploreDao().districtCounts()
            .filter { it.path > 0 && it.district != 0L && index.byId(it.district) != null && it.district !in _sets.value }
            .sortedByDescending { it.path }
            .map { it.district }
        val asked = wanted.filter { index.byId(it) != null && it !in _sets.value && it !in walked }.sortedBy { index.byId(it)?.name }
        return walked + asked
    }

    /** Bairros pedidos na tela CIDADES (baixar as ruas mesmo sem ter andado por lá). */
    fun wanted(context: Context): Set<Long> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet("wanted", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    /** Pede as ruas de [districts] agora (em qualquer rede: foi você que pediu). */
    fun want(context: Context, districts: Collection<Long>) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putStringSet("wanted", (wanted(context) + districts).map { it.toString() }.toSet()).apply()
        val req = OneTimeWorkRequestBuilder<StreetDownloadWorker>()
            .setInputData(workDataOf(StreetDownloadWorker.ANY_NETWORK to true))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, Duration.ofMinutes(2))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("streets", ExistingWorkPolicy.REPLACE, req)
        _status.value = "Baixando as ruas de ${districts.size} bairro(s)…"
    }

    /** Agenda o download se falta algum bairro. */
    suspend fun requestIfMissing(context: Context, wifiOnly: Boolean, force: Boolean = false) {
        val index = RegionRepository.load(context)
        load(context, index)
        val miss = missing(context.app.database, index, wanted(context))
        if (miss.isEmpty()) {
            if (force) _status.value = "Ruas de todos os bairros onde você andou já estão baixadas."
            return
        }
        val req = OneTimeWorkRequestBuilder<StreetDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, Duration.ofMinutes(2))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("streets", if (force) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, req)
        _status.value = "Faltam as ruas de ${miss.size} bairro(s)" + if (wifiOnly) "; baixo quando houver Wi-Fi." else "; baixando…"
    }

    /** Baixa as ruas de um bairro, grava e já soma os dias gravados. */
    suspend fun download(context: Context, index: DistrictIndex, district: Long): StreetSet? = withContext(Dispatchers.IO) {
        val d = index.byId(district) ?: return@withContext null
        val raw = OverpassStreets.parse(Overpass.query(OverpassStreets.query(district)))
        dir(context).mkdirs()
        File(dir(context), "$district.json").writeText(StreetCodec.encode(district, raw))
        val set = StreetCodec.build(district, raw, d)
        _sets.value = _sets.value + (district to set)
        set
    }

    internal fun setStatus(s: String?) { _status.value = s }
}

class StreetDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val db = ctx.app.database
        val index = RegionRepository.load(ctx)
        StreetRepository.load(ctx, index)
        val vehicles = ctx.app.settings.current().vehiclesDiscover
        val miss = StreetRepository.missing(db, index, StreetRepository.wanted(ctx))
        val anyNetwork = inputData.getBoolean(ANY_NETWORK, false)
        var done = 0
        var failed: Pair<String, String>? = null
        for (d in miss.take(PER_RUN_LIMIT)) {
            val name = index.byId(d)?.name ?: "bairro"
            // o Overpass limita consultas seguidas do mesmo IP: espera e tenta de novo
            var set: StreetSet? = null
            for ((attempt, wait) in listOf(0L, 30_000L, 90_000L).withIndex()) {
                if (wait > 0) {
                    StreetRepository.setStatus("Servidor ocupado; tento as ruas de $name de novo em ${wait / 1000} s…")
                    delay(wait)
                }
                StreetRepository.setStatus("Baixando as ruas de $name…" + if (attempt > 0) " (tentativa ${attempt + 1})" else "")
                try {
                    set = StreetRepository.download(ctx, index, d)
                    break
                } catch (e: OverpassException) {
                    failed = name to e.reason
                    if (!e.retryable) break
                } catch (e: Exception) {
                    failed = name to (e.message ?: e.javaClass.simpleName)
                    break
                }
            }
            if (set == null) break // para aqui; o resto fica para a próxima rodada
            failed = null
            StreetRepository.setStatus("Somando seus dias nas ruas de $name…")
            try {
                StreetRepository.rebuildDistrict(db, set, vehicles)
            } catch (e: Exception) {
                // as ruas ficam salvas; só a soma dos dias antigos falhou
                StreetRepository.setStatus("Ruas de $name baixadas, mas falhou somar os dias (${e.javaClass.simpleName}: ${e.message}).")
                return Result.failure()
            }
            done++
            delay(10_000) // respiro entre bairros
        }
        failed?.let { (name, why) ->
            StreetRepository.setStatus("Não consegui baixar as ruas de $name ($why). Tento de novo mais tarde.")
            return if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
        val left = miss.size - done
        StreetRepository.setStatus(if (left > 0) "Ruas de $done bairro(s) baixadas; faltam $left." else "Ruas baixadas.")
        if (left > 0) {
            // próxima rodada, depois desta terminar
            val wifi = ctx.app.settings.current().regionsWifiOnly && !anyNetwork
            val req = OneTimeWorkRequestBuilder<StreetDownloadWorker>()
                .setInputData(workDataOf(ANY_NETWORK to anyNetwork))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifi) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
                .setInitialDelay(Duration.ofSeconds(30))
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("streets", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }
        return Result.success()
    }

    /** Bairros por rodada; o resto fica para a próxima (o Overpass é compartilhado). */
    companion object {
        private const val PER_RUN_LIMIT = 6
        /** Pedido pela tela CIDADES: baixa em qualquer rede, também nas próximas rodadas. */
        const val ANY_NETWORK = "any_network"
    }
}
