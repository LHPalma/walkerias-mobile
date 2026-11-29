package dev.lhpalma.walkerias.data.rail

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.withTransaction
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.ExploreRepository
import dev.lhpalma.walkerias.data.TrackDatabase
import dev.lhpalma.walkerias.domain.rail.Rail
import dev.lhpalma.walkerias.domain.rail.RailHop
import dev.lhpalma.walkerias.domain.rail.RailLine
import dev.lhpalma.walkerias.domain.rail.RailNetwork
import dev.lhpalma.walkerias.domain.rail.RailStation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Estação com a primeira vez que você embarcou/desembarcou e a primeira que passou por ela. */
@Entity(tableName = "rail_stations")
data class RailStationVisit(
    @PrimaryKey val station: String,
    val visitedMillis: Long?,
    val passedMillis: Long?,
)

/** Trecho percorrido (linha + índice do trecho entre duas estações). */
@Entity(tableName = "rail_hops", primaryKeys = ["line", "hop"])
data class RailHopDone(val line: String, val hop: Int, val firstMillis: Long)

@Dao
interface RailDao {
    @Query("SELECT * FROM rail_stations") suspend fun stations(): List<RailStationVisit>
    @Query("SELECT * FROM rail_stations") fun observeStations(): Flow<List<RailStationVisit>>
    @Upsert suspend fun upsertStations(items: List<RailStationVisit>)
    @Query("SELECT * FROM rail_hops") suspend fun hops(): List<RailHopDone>
    @Query("SELECT * FROM rail_hops") fun observeHops(): Flow<List<RailHopDone>>
    @Upsert suspend fun upsertHops(items: List<RailHopDone>)
    @Query("DELETE FROM rail_stations") suspend fun clearStations()
    @Query("DELETE FROM rail_hops") suspend fun clearHops()
}

/** Lê `assets/rail/<cidade>.json` (gerado por tools/rail/build.py). */
object RailCodec {
    fun decode(text: String): RailNetwork {
        val o = JSONObject(text)
        val st = o.getJSONArray("stations")
        val stations = (0 until st.length()).associate { i ->
            val s = st.getJSONObject(i); val l = s.getJSONArray("l")
            s.getString("id") to RailStation(s.getString("id"), s.getString("n"), l.getDouble(0), l.getDouble(1))
        }
        val ls = o.getJSONArray("lines")
        val lines = (0 until ls.length()).map { i ->
            val l = ls.getJSONObject(i)
            val sts = l.getJSONArray("st"); val hs = l.getJSONArray("hops")
            RailLine(
                id = l.getString("id"), ref = l.getString("ref"), name = l.getString("n"), short = l.getString("short"),
                color = l.getString("c"), kind = l.optString("k"), operator = l.optString("op"),
                stations = (0 until sts.length()).map { sts.getString(it) },
                hops = (0 until hs.length()).map { k ->
                    val c = hs.getJSONArray(k); val n = c.length() / 2
                    RailHop(DoubleArray(n) { c.getLong(it * 2) / 1e5 }, DoubleArray(n) { c.getLong(it * 2 + 1) / 1e5 })
                },
            )
        }
        return RailNetwork(stations, lines)
    }
}

/**
 * Coleção de linhas de trem e metrô. Por enquanto só São Paulo (arquivo embutido). Cada dia
 * processado vira viagens reconhecidas, que marcam estações e trechos.
 */
object RailRepository {
    /** Mude quando a regra das viagens mudar: refaz tudo. */
    const val VERSION = 1
    private const val ASSET = "rail/sao-paulo.json"

    private val _net = MutableStateFlow<RailNetwork?>(null)
    val network: StateFlow<RailNetwork?> = _net
    private val lock = Mutex()

    suspend fun load(context: Context): RailNetwork? = withContext(Dispatchers.IO) {
        _net.value ?: runCatching { context.assets.open(ASSET).use { RailCodec.decode(it.readBytes().toString(Charsets.UTF_8)) } }
            .getOrNull()?.also { _net.value = it }
    }

    fun setForTest(net: RailNetwork?) { _net.value = net }

    /** Reconhece as viagens de um dia e soma na coleção. */
    suspend fun applyDay(db: TrackDatabase, day: Long) {
        val net = _net.value ?: return
        val points = db.trackDao().pointsOfDay(day).filter { it.source in ExploreRepository.SOURCES }
        if (points.isEmpty()) return
        val segments = ExploreRepository.SOURCES.flatMap { db.timelineDao().segmentsOf(day, it) }
        val trips = Rail.trips(net, points, segments)
        if (trips.isEmpty()) return
        lock.withLock {
            val dao = db.railDao()
            val old = dao.stations().associateBy { it.station }.toMutableMap()
            fun mark(id: String, t: Long, visited: Boolean) {
                val o = old[id]
                old[id] = RailStationVisit(
                    id,
                    visitedMillis = if (visited) minOf(o?.visitedMillis ?: t, t) else o?.visitedMillis,
                    passedMillis = minOf(o?.passedMillis ?: t, t),
                )
            }
            val hops = dao.hops().associateBy { it.line to it.hop }.toMutableMap()
            for (trip in trips) {
                (setOf(trip.board, trip.alight) + trip.transfers).forEach { mark(it, trip.startMillis, visited = true) }
                trip.passed.forEach { mark(it, trip.startMillis, visited = false) }
                for (h in trip.hops) {
                    val o = hops[h]
                    if (o == null || trip.startMillis < o.firstMillis) hops[h] = RailHopDone(h.first, h.second, trip.startMillis)
                }
            }
            db.withTransaction {
                dao.upsertStations(old.values.toList())
                dao.upsertHops(hops.values.toList())
            }
        }
    }

    /** Refaz a coleção com todos os dias gravados. */
    suspend fun rebuild(db: TrackDatabase) {
        lock.withLock { db.railDao().clearStations(); db.railDao().clearHops() }
        for (day in ExploreRepository.days(db)) applyDay(db, day)
    }

    /** Refaz se a regra mudou (versão guardada nas preferências). */
    suspend fun ensureFresh(context: Context) {
        load(context) ?: return
        val prefs = context.getSharedPreferences("explore", Context.MODE_PRIVATE)
        if (prefs.getInt("rail_version", 0) != VERSION) {
            rebuild(context.app.database)
            prefs.edit().putInt("rail_version", VERSION).apply()
        }
    }
}
