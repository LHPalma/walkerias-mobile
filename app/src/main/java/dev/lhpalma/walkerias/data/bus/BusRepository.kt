package dev.lhpalma.walkerias.data.bus

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.DayProcessor
import dev.lhpalma.walkerias.data.ExploreRepository
import dev.lhpalma.walkerias.data.Overpass
import dev.lhpalma.walkerias.data.TrackDatabase
import dev.lhpalma.walkerias.data.rail.RailRepository
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.bus.Bus
import dev.lhpalma.walkerias.domain.bus.BusCandidate
import dev.lhpalma.walkerias.domain.bus.BusCheckIn
import dev.lhpalma.walkerias.domain.bus.BusCheckInResult
import dev.lhpalma.walkerias.domain.bus.BusChoice
import dev.lhpalma.walkerias.domain.bus.BusNetwork
import dev.lhpalma.walkerias.domain.bus.BusPattern
import dev.lhpalma.walkerias.domain.bus.BusResolution
import dev.lhpalma.walkerias.domain.bus.BusStop
import dev.lhpalma.walkerias.domain.bus.BusTrip
import dev.lhpalma.walkerias.domain.rail.Rail
import dev.lhpalma.walkerias.location.Permissions
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** Ponto com a primeira vez que embarcou/desceu nele e a primeira que passou por ele de ônibus. */
@Entity(tableName = "bus_stops")
data class BusStopVisit(@PrimaryKey val stop: String, val visitedMillis: Long?, val passedMillis: Long?)

/** Trecho entre dois pontos de uma viagem-padrão. */
@Entity(tableName = "bus_hops", primaryKeys = ["pattern", "hop"])
data class BusHopDone(val pattern: String, val hop: Int, val firstMillis: Long)

/** Viagem esperando resposta. Refeita a cada processamento do dia. */
@Entity(tableName = "bus_pending", indices = [Index("day")])
data class BusPending(
    @PrimaryKey val startMillis: Long,
    val day: Long,
    val endMillis: Long,
    val distanceM: Double,
    val mode: String,
    val board: String,
    val alight: String,
    val walkAround: Boolean,
    val endpointsM: Double,
    /** "viagemPadrão,de,até,quantoBate;..." */
    val candidates: String,
)

/**
 * Resposta para uma viagem ("car", "other" ou o id da viagem-padrão com as posições). Fica
 * mesmo quando a coleção é refeita. Guarda o meio do trecho de antes para poder desfazer.
 */
@Entity(tableName = "bus_decisions", indices = [Index("day")])
data class BusDecision(
    @PrimaryKey val startMillis: Long,
    val day: Long,
    val choice: String,
    val fromPos: Int,
    val toPos: Int,
    val board: String,
    val alight: String,
    val prevMode: String?,
    val prevManual: Boolean,
    val millis: Long,
)

/** Check-in manual num ponto. Fica mesmo quando a coleção é refeita. */
@Entity(tableName = "bus_checkins", indices = [Index("stop")])
data class BusCheckInRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val stop: String,
    val millis: Long,
    val lat: Double,
    val lon: Double,
    val accuracy: Float,
)

data class BusCheckInFirst(val stop: String, val millis: Long)

@Dao
interface BusDao {
    @Query("SELECT * FROM bus_stops") suspend fun stops(): List<BusStopVisit>
    @Query("SELECT * FROM bus_stops") fun observeStops(): Flow<List<BusStopVisit>>
    @Upsert suspend fun upsertStops(items: List<BusStopVisit>)
    @Query("SELECT * FROM bus_hops") suspend fun hops(): List<BusHopDone>
    @Query("SELECT * FROM bus_hops") fun observeHops(): Flow<List<BusHopDone>>
    @Upsert suspend fun upsertHops(items: List<BusHopDone>)

    @Query("SELECT * FROM bus_pending ORDER BY startMillis DESC") fun observePending(): Flow<List<BusPending>>
    @Query("SELECT * FROM bus_pending WHERE startMillis = :start") suspend fun pending(start: Long): BusPending?
    @Query("DELETE FROM bus_pending WHERE day = :day") suspend fun clearPendingOf(day: Long)
    @Insert suspend fun insertPending(items: List<BusPending>)

    @Query("SELECT * FROM bus_decisions WHERE day = :day") suspend fun decisionsOf(day: Long): List<BusDecision>
    @Query("SELECT * FROM bus_decisions WHERE startMillis = :start") suspend fun decision(start: Long): BusDecision?
    @Query("SELECT * FROM bus_decisions WHERE choice != 'car' AND choice != 'other'") suspend fun rides(): List<BusDecision>
    @Upsert suspend fun upsertDecision(d: BusDecision)
    @Query("DELETE FROM bus_decisions WHERE startMillis = :start") suspend fun deleteDecision(start: Long)

    @Insert suspend fun insertCheckIn(row: BusCheckInRow)
    @Query("SELECT stop, MIN(millis) AS millis FROM bus_checkins GROUP BY stop") fun observeCheckIns(): Flow<List<BusCheckInFirst>>

    @Query("DELETE FROM bus_stops") suspend fun clearStops()
    @Query("DELETE FROM bus_hops") suspend fun clearHops()
    @Query("DELETE FROM bus_pending") suspend fun clearPending()
    @Query("DELETE FROM bus_decisions") suspend fun clearDecisions()
    @Query("DELETE FROM bus_checkins") suspend fun clearCheckIns()
}

/** Pontos de ônibus de uma cidade no OpenStreetMap (para cidades sem GTFS). */
object OverpassBusStops {
    fun query(areaId: Long) =
        "[out:json][timeout:120];area($areaId)->.a;(node(area.a)[\"highway\"=\"bus_stop\"];" +
            "node(area.a)[\"public_transport\"=\"platform\"][\"bus\"=\"yes\"];);out;"

    fun parse(text: String): List<BusStop> {
        val els = JSONObject(text).getJSONArray("elements")
        val out = LinkedHashMap<String, BusStop>()
        for (i in 0 until els.length()) {
            val e = els.getJSONObject(i)
            if (e.optString("type") != "node") continue
            val tags = e.optJSONObject("tags")
            val name = listOf("name", "ref", "description").firstNotNullOfOrNull { k -> tags?.optString(k)?.takeIf { it.isNotBlank() } } ?: "Ponto de ônibus"
            val id = "osm:" + e.getLong("id")
            out[id] = BusStop(id, name.trim(), e.getDouble("lat"), e.getDouble("lon"))
        }
        return out.values.toList()
    }
}

/** Lê `assets/bus/<cidade>.json` (gerado por tools/bus/build.py) e os pontos baixados do OSM. */
object BusCodec {
    /** Pacote só com pontos (sem linhas), no mesmo formato do embutido. */
    fun encodeStops(city: String, source: String, built: String, stops: List<BusStop>): String {
        val st = org.json.JSONArray()
        stops.forEach { s -> st.put(org.json.JSONArray().put(s.id).put(s.name).put(s.lat).put(s.lon)) }
        return JSONObject().put("v", 1).put("city", city).put("source", source).put("built", built)
            .put("stops", st).put("lines", org.json.JSONArray()).toString()
    }

    fun decode(text: String): BusNetwork {
        val o = JSONObject(text)
        val st = o.getJSONArray("stops")
        val stops = (0 until st.length()).map { i ->
            val s = st.getJSONArray(i)
            BusStop(s.getString(0), s.getString(1), s.getDouble(2), s.getDouble(3))
        }
        val ls = o.getJSONArray("lines")
        val patterns = (0 until ls.length()).map { i ->
            val l = ls.getJSONObject(i)
            val s = l.getJSONArray("s"); val k = l.getJSONArray("k")
            val (la, lo) = decodePolyline(l.getString("p"))
            BusPattern(
                id = l.getString("id"), code = l.getString("c"), name = l.getString("n"), headsign = l.optString("h"),
                color = l.optString("col"), stops = IntArray(s.length()) { s.getInt(it) }, k = IntArray(k.length()) { k.getInt(it) },
                lat = la, lon = lo,
            )
        }
        return BusNetwork(o.optString("city"), o.optString("source"), o.optString("built"), stops, patterns)
    }

    /** Polyline do Google com precisão 1e5. */
    fun decodePolyline(s: String): Pair<DoubleArray, DoubleArray> {
        val la = ArrayList<Double>(); val lo = ArrayList<Double>()
        var i = 0; var lat = 0; var lon = 0
        while (i < s.length) {
            for (axis in 0..1) {
                var r = 0; var shift = 0
                while (true) {
                    val b = s[i++].code - 63
                    r = r or ((b and 0x1f) shl shift); shift += 5
                    if (b < 0x20) break
                }
                val v = if (r and 1 != 0) (r shr 1).inv() else r shr 1
                if (axis == 0) lat += v else lon += v
            }
            la += lat / 1e5; lo += lon / 1e5
        }
        return la.toDoubleArray() to lo.toDoubleArray()
    }

    fun encodeCandidates(net: BusNetwork, list: List<BusCandidate>) =
        list.joinToString(";") { "${net.patterns[it.pattern].id},${it.from},${it.to},${"%.3f".format(java.util.Locale.ROOT, it.match)}" }

    fun decodeCandidates(net: BusNetwork, s: String): List<BusCandidate> = s.split(';').filter { it.isNotBlank() }.mapNotNull { e ->
        val f = e.split(',')
        val p = net.patternIndex[f[0]] ?: return@mapNotNull null
        BusCandidate(p, f[1].toInt(), f[2].toInt(), f[3].toDouble())
    }

    fun tripOf(net: BusNetwork, p: BusPending): BusTrip? {
        val b = net.stopIndex[p.board] ?: return null
        val a = net.stopIndex[p.alight] ?: return null
        return BusTrip(p.day, p.startMillis, p.endMillis, p.distanceM, p.mode, b, a, decodeCandidates(net, p.candidates), p.walkAround, p.endpointsM)
    }
}

/**
 * Coleção de pontos de ônibus: São Paulo com linhas (pacote embutido, do GTFS da SPTrans) e
 * pontos soltos de outras cidades baixados do OpenStreetMap pela tela CIDADES.
 * É a etapa "ônibus" do [DayProcessor]: cada dia vira viagens contadas ou "a confirmar".
 */
object BusRepository {
    /** Mude quando a regra das viagens mudar: refaz a coleção. */
    const val VERSION = 1
    private const val ASSET = "bus/sao-paulo.json"
    /** Pontos de outras cidades baixados do OSM: files/bus/<área>.json. */
    private const val DIR = "bus"
    private const val PREFS = "explore"

    private val _net = MutableStateFlow<BusNetwork?>(null)
    val network: StateFlow<BusNetwork?> = _net
    private val lock = Mutex()

    suspend fun load(context: Context): BusNetwork? = withContext(Dispatchers.IO) {
        _net.value ?: reload(context)
    }

    /** Lê de novo o pacote embutido e os pontos baixados (depois de baixar uma cidade). */
    suspend fun reload(context: Context): BusNetwork? = withContext(Dispatchers.IO) {
        val base = runCatching { context.assets.open(ASSET).use { BusCodec.decode(it.readBytes().toString(Charsets.UTF_8)) } }.getOrNull()
        val extras = downloaded(context).map { (_, n) -> credit(n) to n.stops }
        BusNetwork.merge(base, extras).also { _net.value = it }
    }

    private fun credit(n: BusNetwork): String {
        val date = runCatching { java.time.LocalDate.parse(n.built).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")) }.getOrDefault(n.built)
        return "${n.city}: pontos © colaboradores do OpenStreetMap (baixados em $date)"
    }

    /** Cidades com pontos baixados do OSM: área -> pontos daquela cidade. */
    fun downloaded(context: Context): List<Pair<Long, BusNetwork>> =
        File(context.filesDir, DIR).listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }.mapNotNull { f ->
            val area = f.nameWithoutExtension.toLongOrNull() ?: return@mapNotNull null
            runCatching { area to BusCodec.decode(f.readText()) }.getOrNull()
        }

    /**
     * Baixa os pontos de ônibus de uma cidade do OpenStreetMap, junta à coleção e reprocessa a
     * etapa de ônibus (viagens antigas por lá viram "a confirmar"). Devolve quantos pontos vieram.
     */
    suspend fun downloadStops(context: Context, areaId: Long, city: String): Int = withContext(Dispatchers.IO) {
        val stops = OverpassBusStops.parse(Overpass.query(OverpassBusStops.query(areaId)))
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        File(dir, "$areaId.json").writeText(BusCodec.encodeStops(city, "OpenStreetMap", java.time.LocalDate.now().toString(), stops))
        reload(context)
        RailRepository.load(context)
        DayProcessor.rebuildStage(context.app.database, DayProcessor.BusStage)
        stops.size
    }

    /** Para testes. */
    fun setForTest(net: BusNetwork?) { _net.value = net }

    /** Reconhece as viagens de ônibus de um dia: conta as certas e põe as outras em "a confirmar". */
    suspend fun applyDay(db: TrackDatabase, day: Long) {
        val net = _net.value ?: return
        val points = db.trackDao().pointsOfDay(day).filter { it.source in ExploreRepository.SOURCES }
        if (points.isEmpty()) return
        val segments = ExploreRepository.SOURCES.flatMap { db.timelineDao().segmentsOf(day, it) }
        val rail = RailRepository.network.value?.let { r -> Rail.trips(r, points, segments).map { it.startMillis }.toSet() }.orEmpty()
        val trips = Bus.trips(net, day, points, segments, skip = rail)
        lock.withLock {
            val dao = db.busDao()
            val decisions = dao.decisionsOf(day).associateBy { it.startMillis }
            val habits = dao.rides().map { Triple(it.choice, it.board, it.alight) }.toSet()
            val visits = dao.stops().associateBy { it.stop }.toMutableMap()
            val hops = dao.hops().associateBy { it.pattern to it.hop }.toMutableMap()
            val pending = ArrayList<BusPending>()
            for (trip in trips) {
                val d = decisions[trip.startMillis]
                val r = Bus.resolve(net, trip, d?.let { BusChoice(it.choice, it.fromPos, it.toPos) }, habits)
                if (r == BusResolution.Pending) {
                    pending += BusPending(
                        trip.startMillis, day, trip.endMillis, trip.distanceM, trip.mode, net.stops[trip.board].id, net.stops[trip.alight].id,
                        trip.walkAround, trip.endpointsM, BusCodec.encodeCandidates(net, trip.candidates),
                    )
                    continue
                }
                val (ends, passed, hopSet) = Bus.credit(net, r)
                val t = trip.startMillis
                fun mark(stop: Int, visited: Boolean) {
                    val id = net.stops[stop].id; val o = visits[id]
                    visits[id] = BusStopVisit(
                        id,
                        visitedMillis = if (visited) minOf(o?.visitedMillis ?: t, t) else o?.visitedMillis,
                        passedMillis = minOf(o?.passedMillis ?: t, t),
                    )
                }
                ends.forEach { mark(it, true) }
                passed.forEach { mark(it, false) }
                for (h in hopSet) { val o = hops[h]; if (o == null || t < o.firstMillis) hops[h] = BusHopDone(h.first, h.second, t) }
            }
            db.withTransaction {
                dao.clearPendingOf(day)
                if (pending.isNotEmpty()) dao.insertPending(pending)
                dao.upsertStops(visits.values.toList())
                dao.upsertHops(hops.values.toList())
            }
        }
    }

    /** Apaga o que dá para refazer (respostas e check-ins ficam). */
    suspend fun clear(db: TrackDatabase) = lock.withLock {
        db.busDao().clearStops(); db.busDao().clearHops(); db.busDao().clearPending()
    }

    /**
     * Responde uma viagem "a confirmar": guarda a resposta, corrige o meio do trecho (ônibus ou
     * carro) e reprocessa o dia para coletar os pontos.
     */
    suspend fun decide(context: Context, startMillis: Long, choice: BusChoice) {
        val db = context.app.database
        val p = db.busDao().pending(startMillis) ?: return
        val seg = ExploreRepository.SOURCES.flatMap { db.timelineDao().segmentsOf(p.day, it) }.firstOrNull { it.startMillis == startMillis }
        db.busDao().upsertDecision(BusDecision(startMillis, p.day, choice.choice, choice.from, choice.to, p.board, p.alight, seg?.mode, seg?.manual ?: false, System.currentTimeMillis()))
        if (seg != null) db.timelineDao().correctMode(seg.id, if (choice.choice == BusChoice.CAR) Modes.CAR else Modes.BUS)
        DayProcessor.process(context, p.day)
    }

    /** Desfaz uma resposta: volta o meio do trecho e refaz a coleção (pontos não "descontam" sozinhos). */
    suspend fun undo(context: Context, startMillis: Long) {
        val db = context.app.database
        val d = db.busDao().decision(startMillis) ?: return
        val seg = ExploreRepository.SOURCES.flatMap { db.timelineDao().segmentsOf(d.day, it) }.firstOrNull { it.startMillis == startMillis }
        if (seg != null && d.prevMode != null) db.timelineDao().updateSegment(seg.copy(mode = d.prevMode, manual = d.prevManual))
        db.busDao().deleteDecision(startMillis)
        load(context)
        DayProcessor.rebuildStage(db, DayProcessor.BusStage)
    }

    /** Check-in no ponto mais perto da posição de agora. */
    suspend fun checkIn(context: Context): BusCheckInResult {
        val net = load(context) ?: return BusCheckInResult.NoStop
        if (!Permissions.hasFine(context)) return BusCheckInResult.NoPermission
        val client = LocationServices.getFusedLocationProviderClient(context)
        val cts = CancellationTokenSource()
        val loc = withTimeoutOrNull(15_000) {
            runCatching { client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token).await() }.getOrNull()
        }
        if (loc == null) { cts.cancel(); return BusCheckInResult.NoLocation }
        val r = BusCheckIn.decide(net, loc.latitude, loc.longitude, loc.accuracy)
        if (r is BusCheckInResult.Done) {
            context.app.database.busDao().insertCheckIn(BusCheckInRow(stop = net.stops[r.stop].id, millis = System.currentTimeMillis(), lat = loc.latitude, lon = loc.longitude, accuracy = loc.accuracy))
        }
        return r
    }

    /** Na abertura: coleção nova (ou regra mudou) = processa todos os dias. */
    suspend fun ensureFresh(context: Context) {
        load(context) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt("bus_version", 0) != VERSION) {
            RailRepository.load(context)
            DayProcessor.rebuildStage(context.app.database, DayProcessor.BusStage)
            prefs.edit().putInt("bus_version", VERSION).apply()
        }
    }
}
