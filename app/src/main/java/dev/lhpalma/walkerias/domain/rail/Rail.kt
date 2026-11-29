package dev.lhpalma.walkerias.domain.rail

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.regions.Geo
import java.util.PriorityQueue
import kotlin.math.hypot

/** Estação (ou complexo de baldeação: o mesmo nome em várias linhas é uma estação só). */
data class RailStation(val id: String, val name: String, val lat: Double, val lon: Double)

/** Pedaço do trilho entre duas estações seguidas de uma linha. */
class RailHop(val lat: DoubleArray, val lon: DoubleArray) {
    val lengthM: Double by lazy { (0 until lat.size - 1).sumOf { Rail.distM(lat[it], lon[it], lat[it + 1], lon[it + 1]) } }
}

/**
 * Linha (Metrô, CPTM, ViaQuatro, ViaMobilidade, TIC). [stations] em ordem; [hops] tem um a
 * menos: o trecho i vai de stations[i] a stations[i+1].
 */
data class RailLine(
    val id: String,
    val ref: String,
    val name: String,
    val short: String,
    val color: String,
    val kind: String,
    val operator: String,
    val stations: List<String>,
    val hops: List<RailHop>,
)

/** A rede inteira, com o grafo para achar o caminho de uma viagem. */
class RailNetwork(val stations: Map<String, RailStation>, val lines: List<RailLine>) {
    val linesOf: Map<String, List<RailLine>> = stations.keys.associateWith { s -> lines.filter { s in it.stations } }
    val totalHops = lines.sumOf { it.hops.size }

    /** Estações de nomes diferentes ligadas por passagem a pé (Paulista–Consolação, por exemplo). */
    val walkLinks: Map<String, List<String>> = run {
        val list = stations.values.toList()
        val out = HashMap<String, MutableList<String>>()
        for (i in list.indices) for (j in i + 1 until list.size) {
            val a = list[i]; val b = list[j]
            if (Rail.distM(a.lat, a.lon, b.lat, b.lon) <= Rail.WALK_TRANSFER_M) {
                out.getOrPut(a.id) { ArrayList() } += b.id
                out.getOrPut(b.id) { ArrayList() } += a.id
            }
        }
        out
    }

    fun nearest(lat: Double, lon: Double, maxM: Double): Pair<RailStation, Double>? =
        stations.values.map { it to Rail.distM(lat, lon, it.lat, it.lon) }.filter { it.second <= maxM }.minByOrNull { it.second }

    /** Um passo do caminho: trecho [hop] da linha [line], ou baldeação (hop = -1). */
    data class Step(val line: String, val hop: Int, val from: String, val to: String)

    /**
     * Caminho mais curto de [from] a [to] pelos trilhos, trocando de linha quando precisa
     * (cada troca custa como ~600 m de trilho, para preferir menos baldeações).
     */
    fun path(from: String, to: String): List<Step>? {
        if (from == to) return null
        data class St(val station: String, val line: String)
        val dist = HashMap<St, Double>(); val prev = HashMap<St, Pair<St, Step>>()
        val pq = PriorityQueue<Pair<Double, St>>(compareBy { it.first })
        for (l in linesOf[from].orEmpty()) { val s = St(from, l.id); dist[s] = 0.0; pq += 0.0 to s }
        val byId = lines.associateBy { it.id }
        var goal: St? = null
        while (pq.isNotEmpty()) {
            val (d, s) = pq.poll()
            if (d > (dist[s] ?: Double.MAX_VALUE)) continue
            if (s.station == to) { goal = s; break }
            val line = byId.getValue(s.line)
            val i = line.stations.indexOf(s.station)
            fun relax(n: St, cost: Double, step: Step) {
                val nd = d + cost
                if (nd < (dist[n] ?: Double.MAX_VALUE)) { dist[n] = nd; prev[n] = s to step; pq += nd to n }
            }
            if (i > 0) relax(St(line.stations[i - 1], line.id), line.hops[i - 1].lengthM, Step(line.id, i - 1, s.station, line.stations[i - 1]))
            if (i >= 0 && i < line.hops.size) relax(St(line.stations[i + 1], line.id), line.hops[i].lengthM, Step(line.id, i, s.station, line.stations[i + 1]))
            for (other in linesOf[s.station].orEmpty()) if (other.id != line.id) relax(St(s.station, other.id), Rail.TRANSFER_COST_M, Step(other.id, -1, s.station, s.station))
            for (w in walkLinks[s.station].orEmpty()) for (other in linesOf[w].orEmpty()) relax(St(w, other.id), Rail.TRANSFER_COST_M * 1.5, Step(other.id, -1, s.station, w))
        }
        val g = goal ?: return null
        val steps = ArrayList<Step>()
        var cur = g
        while (true) { val (p, step) = prev[cur] ?: break; steps += step; cur = p }
        return steps.reversed()
    }
}

/** Uma viagem reconhecida: onde entrou, onde saiu, trocas e trechos percorridos. */
data class RailTrip(
    val startMillis: Long,
    val board: String,
    val alight: String,
    /** Estações onde você desceu de um trem e pegou outro (contam como visitadas). */
    val transfers: Set<String>,
    /** Estações em que o trem só passou. */
    val passed: Set<String>,
    /** (linha, índice do trecho). */
    val hops: Set<Pair<String, Int>>,
)

object Rail {
    /** Até onde do começo/fim do trecho pode estar a estação de embarque/desembarque. */
    const val STATION_RADIUS_M = 350.0
    const val WALK_TRANSFER_M = 450.0
    const val TRANSFER_COST_M = 600.0
    /** Pontos do GPS a até isso do trilho contam como "em cima da linha". */
    const val ON_TRACK_M = 70.0

    private val RAIL_MODES = setOf(Modes.SUBWAY, Modes.TRAIN, "IN_TRAM", "IN_RAIL_VEHICLE")
    private val MAYBE_RAIL = setOf(Modes.VEHICLE)

    fun distM(lat1: Double, lon1: Double, lat2: Double, lon2: Double) =
        hypot((lat2 - lat1) * Geo.M_PER_DEG_LAT, (lon2 - lon1) * Geo.M_PER_DEG_LON)

    /**
     * Viagens de trem/metrô do dia. Um trecho conta se o modo é metrô/trem (ou veículo genérico
     * colado no trilho), começa e termina perto de estações, e o GPS que existe bate com o
     * caminho pelos trilhos. No túnel quase não há GPS: aí vale o caminho deduzido.
     */
    fun trips(net: RailNetwork, points: List<TrackPoint>, segments: List<ActivitySegment>): List<RailTrip> {
        val sorted = points.sortedBy { it.timestamp }
        val out = ArrayList<RailTrip>()
        for (seg in segments.sortedBy { it.startMillis }) {
            val strict = seg.mode in MAYBE_RAIL
            if (seg.mode !in RAIL_MODES && !strict) continue
            val inside = sorted.filter { it.timestamp in seg.startMillis..seg.endMillis && it.accuracy <= 60f }
            // o último ponto antes de entrar e o primeiro depois de sair (GPS some na estação)
            val before = sorted.lastOrNull { it.timestamp < seg.startMillis && seg.startMillis - it.timestamp <= 180_000 }
            val after = sorted.firstOrNull { it.timestamp > seg.endMillis && it.timestamp - seg.endMillis <= 180_000 }
            val board = listOfNotNull(inside.firstOrNull(), before).mapNotNull { net.nearest(it.lat, it.lon, STATION_RADIUS_M) }.minByOrNull { it.second }?.first ?: continue
            val alight = listOfNotNull(inside.lastOrNull(), after).mapNotNull { net.nearest(it.lat, it.lon, STATION_RADIUS_M) }.minByOrNull { it.second }?.first ?: continue
            val steps = net.path(board.id, alight.id) ?: continue
            val hopSteps = steps.filter { it.hop >= 0 }
            if (hopSteps.isEmpty()) continue
            val lines = net.lines.associateBy { it.id }
            // confere o GPS com o caminho
            if (inside.size >= 5) {
                val on = inside.count { p -> hopSteps.any { s -> nearHop(lines.getValue(s.line).hops[s.hop], p.lat, p.lon) } }
                val need = if (strict) 0.85 else 0.5
                if (on < need * inside.size) continue
            } else if (strict) continue
            val transfers = HashSet<String>()
            for (s in steps) if (s.hop < 0) { transfers += s.from; transfers += s.to }
            val touched = hopSteps.flatMap { listOf(it.from, it.to) }.toSet()
            out += RailTrip(
                startMillis = seg.startMillis, board = board.id, alight = alight.id, transfers = transfers,
                passed = touched - board.id - alight.id - transfers,
                hops = hopSteps.map { it.line to it.hop }.toSet(),
            )
        }
        return out
    }

    private fun nearHop(h: RailHop, lat: Double, lon: Double): Boolean {
        for (i in 0 until h.lat.size - 1) if (segDistM(lat, lon, h.lat[i], h.lon[i], h.lat[i + 1], h.lon[i + 1]) <= ON_TRACK_M) return true
        return false
    }

    fun segDistM(lat: Double, lon: Double, la: Double, lo: Double, lb: Double, ob: Double): Double {
        val px = lon * Geo.M_PER_DEG_LON; val py = lat * Geo.M_PER_DEG_LAT
        val ax = lo * Geo.M_PER_DEG_LON; val ay = la * Geo.M_PER_DEG_LAT
        val bx = ob * Geo.M_PER_DEG_LON; val by = lb * Geo.M_PER_DEG_LAT
        val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
        val t = if (l2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0.0, 1.0)
        return hypot(px - ax - t * dx, py - ay - t * dy)
    }
}

enum class StationState { UNKNOWN, PASSED, VISITED }

/** Placar da coleção. */
data class RailSummary(
    val net: RailNetwork?,
    val stations: Map<String, StationState>,
    val firstVisit: Map<String, Long>,
    val hops: Set<Pair<String, Int>>,
) {
    val visited get() = stations.count { it.value == StationState.VISITED }
    val passed get() = stations.count { it.value == StationState.PASSED }
    val total get() = net?.stations?.size ?: 0
    fun state(id: String) = stations[id] ?: StationState.UNKNOWN

    /** Linha: (estações descobertas, total, trechos percorridos, total de trechos). */
    fun line(l: RailLine): IntArray = intArrayOf(
        l.stations.count { state(it) != StationState.UNKNOWN }, l.stations.size,
        l.hops.indices.count { (l.id to it) in hops }, l.hops.size,
    )

    fun complete(l: RailLine) = l.hops.isNotEmpty() && l.hops.indices.all { (l.id to it) in hops }
    val completeLines get() = net?.lines?.count { complete(it) } ?: 0

    companion object {
        val EMPTY = RailSummary(null, emptyMap(), emptyMap(), emptySet())
    }
}
