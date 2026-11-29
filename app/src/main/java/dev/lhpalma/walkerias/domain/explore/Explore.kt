package dev.lhpalma.walkerias.domain.explore

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.StatsCalculator
import dev.lhpalma.walkerias.domain.regions.District
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.domain.regions.GeoPoint
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Grade de exploração: quadrados de ~40 m em latitude/longitude. O id junta linha e coluna
 * num Long (linha nos 32 bits altos). O tamanho em longitude é fixo pela latitude de São Paulo.
 */
object ExploreGrid {
    const val CELL_M = 40.0
    val D_LAT = CELL_M / Geo.M_PER_DEG_LAT
    val D_LON = CELL_M / Geo.M_PER_DEG_LON
    const val CELL_AREA_M2 = CELL_M * CELL_M

    fun row(lat: Double) = floor(lat / D_LAT).toInt()
    fun col(lon: Double) = floor(lon / D_LON).toInt()
    fun id(row: Int, col: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xffffffffL)
    fun rowOf(id: Long) = (id shr 32).toInt()
    fun colOf(id: Long) = id.toInt()
    fun of(lat: Double, lon: Double) = id(row(lat), col(lon))
    fun centerLat(row: Int) = (row + 0.5) * D_LAT
    fun centerLon(col: Int) = (col + 0.5) * D_LON

    /** Quadrados com o centro a até [radiusM] do ponto. */
    fun around(lat: Double, lon: Double, radiusM: Double, out: MutableSet<Long>) {
        val r0 = row(lat); val c0 = col(lon)
        val k = ceil(radiusM / CELL_M).toInt() + 1
        for (dr in -k..k) for (dc in -k..k) {
            val r = r0 + dr; val c = c0 + dc
            val dy = (centerLat(r) - lat) * Geo.M_PER_DEG_LAT
            val dx = (centerLon(c) - lon) * Geo.M_PER_DEG_LON
            if (dx * dx + dy * dy <= radiusM * radiusM) out += id(r, c)
        }
    }
}

/** Abre os miolos de quadra: áreas pequenas de névoa totalmente cercadas por área já aberta. */
object Enclosure {
    /** ~2,2 ha: cabe uma quadra grande de SP, não cabe um parque ou um bairro. */
    const val MAX_CELLS = 14
    private const val CHUNK = 64
    private const val MARGIN = 12

    fun fill(revealed: Set<Long>, seeds: Collection<Long>, maxCells: Int = MAX_CELLS): Set<Long> {
        if (seeds.isEmpty()) return emptySet()
        val out = HashSet<Long>()
        // por pedaços da cidade, para não varrer uma caixa gigante quando o dia cruza a cidade
        val chunks = seeds.groupBy { Math.floorDiv(ExploreGrid.rowOf(it), CHUNK) to Math.floorDiv(ExploreGrid.colOf(it), CHUNK) }
        for ((key, _) in chunks) {
            val r0 = key.first * CHUNK - MARGIN; val r1 = (key.first + 1) * CHUNK + MARGIN
            val c0 = key.second * CHUNK - MARGIN; val c1 = (key.second + 1) * CHUNK + MARGIN
            val seen = HashSet<Long>()
            for (r in r0..r1) for (c in c0..c1) {
                val start = ExploreGrid.id(r, c)
                if (start in revealed || start in out || start in seen) continue
                val comp = ArrayList<Long>()
                var touchesEdge = false
                val stack = ArrayDeque<Long>().apply { addLast(start) }
                seen += start
                while (stack.isNotEmpty()) {
                    val id = stack.removeLast(); comp += id
                    val rr = ExploreGrid.rowOf(id); val cc = ExploreGrid.colOf(id)
                    if (rr == r0 || rr == r1 || cc == c0 || cc == c1) touchesEdge = true
                    for ((dr, dc) in NEIGHBORS) {
                        val nr = rr + dr; val nc = cc + dc
                        if (nr < r0 || nr > r1 || nc < c0 || nc > c1) continue
                        val n = ExploreGrid.id(nr, nc)
                        if (n in revealed || n in seen) continue
                        seen += n; stack.addLast(n)
                    }
                }
                if (!touchesEdge && comp.size <= maxCells) out += comp
            }
        }
        return out
    }

    private val NEIGHBORS = listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)
}

/** O que um dia gravado rende para a exploração. */
data class DayExploration(
    /** Quadrados abertos pelo caminho a pé (ou de veículo, se a chave estiver ligada) e pelas paradas. */
    val cells: Map<Long, Long>,
    /** Paradas de 10+ min (contam como visita ao bairro). */
    val stops: List<Pair<Double, Double>>,
    val stopStarts: List<Long>,
    /** Todos os pontos do dia, de qualquer jeito (para o "de passagem"). */
    val presence: List<TrackPoint>,
    /** O caminho que conta (a pé, ou de veículo com a chave ligada), com pontos a cada ≤15 m. Para as ruas. */
    val walk: List<GeoPoint> = emptyList(),
)

object ExploreEngine {
    const val REVEAL_RADIUS_M = 30.0
    private const val STEP_M = 15.0
    private const val MAX_GAP_MS = 180_000L
    private const val MAX_JUMP_M = 400.0
    private const val MAX_ACCURACY_M = 40f

    val FOOT_MODES = setOf(Modes.WALKING, Modes.RUNNING, Modes.CYCLING, "ON_FOOT", "ON_BICYCLE")

    fun day(points: List<TrackPoint>, segments: List<ActivitySegment>, vehiclesCount: Boolean): DayExploration {
        val clean = points.filter { it.accuracy <= MAX_ACCURACY_M }.sortedBy { it.timestamp }
        val counted = segments.filter { vehiclesCount || it.mode in FOOT_MODES }
        fun counts(t: Long) = counted.any { t in it.startMillis..it.endMillis }
        val cells = HashMap<Long, Long>()
        val walk = ArrayList<GeoPoint>()
        fun add(lat: Double, lon: Double, t: Long) {
            val tmp = HashSet<Long>()
            ExploreGrid.around(lat, lon, REVEAL_RADIUS_M, tmp)
            for (id in tmp) cells.putIfAbsent(id, t)
        }
        for (i in clean.indices) {
            val p = clean[i]
            if (!counts(p.timestamp)) continue
            add(p.lat, p.lon, p.timestamp)
            walk += GeoPoint(p.lat, p.lon)
            val q = clean.getOrNull(i + 1) ?: continue
            if (!counts(q.timestamp) || q.timestamp - p.timestamp > MAX_GAP_MS) continue
            val d = StatsCalculator.haversine(p.lat, p.lon, q.lat, q.lon)
            if (d > MAX_JUMP_M) continue
            val n = (d / STEP_M).toInt()
            for (k in 1..n) {
                val f = k.toDouble() / (n + 1)
                add(p.lat + (q.lat - p.lat) * f, p.lon + (q.lon - p.lon) * f, p.timestamp)
                walk += GeoPoint(p.lat + (q.lat - p.lat) * f, p.lon + (q.lon - p.lon) * f)
            }
        }
        val stops = StatsCalculator.compute(clean).stops
        stops.forEach { add(it.lat, it.lon, it.startMillis) }
        return DayExploration(cells, stops.map { it.lat to it.lon }, stops.map { it.startMillis }, clean, walk)
    }
}

/** Níveis do bairro pela porcentagem liberada. */
enum class DistrictLevel(val minPct: Int, val label: String) {
    RECONHECIDO(0, "RECONHECIDO"), MAPEADO(25, "MAPEADO"), INFILTRADO(50, "INFILTRADO"),
    DOMINADO(75, "DOMINADO"), LIBERADO(100, "LIBERADO");

    companion object {
        fun of(pct: Int) = entries.last { pct >= it.minPct }
        fun next(pct: Int) = entries.firstOrNull { it.minPct > pct }
    }
}

enum class DistrictState { NOT_VISITED, PASSED, VISITED }

/** Regras: visitado com parada de 10+ min ou 2% liberado a pé; só cruzou = de passagem. */
object VisitRules {
    const val MIN_PATH_FRACTION = 0.02

    fun totalCells(areaM2: Double) = maxOf(1, (areaM2 / ExploreGrid.CELL_AREA_M2).toInt())

    fun pct(freedCells: Int, areaM2: Double): Int {
        val p = freedCells * 100.0 / totalCells(areaM2)
        return if (p >= 99.5) 100 else p.toInt().coerceIn(0, 99)
    }

    fun pathEnough(pathCells: Int, areaM2: Double) = pathCells >= MIN_PATH_FRACTION * totalCells(areaM2)

    fun state(visited: Boolean, passed: Boolean) = when {
        visited -> DistrictState.VISITED
        passed -> DistrictState.PASSED
        else -> DistrictState.NOT_VISITED
    }

    fun distM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dy = (lat2 - lat1) * Geo.M_PER_DEG_LAT; val dx = (lon2 - lon1) * Geo.M_PER_DEG_LON
        return sqrt(dx * dx + dy * dy)
    }
}

/** Um bairro com o progresso calculado, para a tela. */
data class ExploreDistrict(
    val district: District,
    val state: DistrictState,
    val pct: Int,
    val level: DistrictLevel,
    val freed: Int,
)

data class ExploreSummary(
    val city: String,
    val districts: List<ExploreDistrict>,
    val visited: Int,
    val total: Int,
    val freedKm2: Double,
    val cityPct: Double,
) {
    companion object {
        val EMPTY = ExploreSummary("", emptyList(), 0, 0, 0.0, 0.0)

        fun of(
            index: DistrictIndex,
            counts: Map<Long, Pair<Int, Int>>,
            visits: Map<Long, Pair<Boolean, Boolean>>,
            totalCells: Int,
        ): ExploreSummary {
            val all = index.all.map { d ->
                val (cells, _) = counts[d.id] ?: (0 to 0)
                val (vis, pass) = visits[d.id] ?: (false to false)
                val pct = VisitRules.pct(cells, d.areaM2)
                ExploreDistrict(d, VisitRules.state(vis, pass), pct, DistrictLevel.of(pct), cells)
            }
            // a cidade do resumo: onde há mais bairros visitados (ou a primeira)
            val set = index.sets.maxByOrNull { s -> all.count { it.state == DistrictState.VISITED && s.districts.contains(it.district) } }
                ?: return EMPTY.copy(districts = all, freedKm2 = totalCells * ExploreGrid.CELL_AREA_M2 / 1e6)
            val inSet = all.filter { set.districts.contains(it.district) }
            val freedInSet = inSet.sumOf { it.freed }
            return ExploreSummary(
                city = set.city, districts = all,
                visited = inSet.count { it.state == DistrictState.VISITED }, total = set.districts.size,
                freedKm2 = totalCells * ExploreGrid.CELL_AREA_M2 / 1e6,
                cityPct = freedInSet * ExploreGrid.CELL_AREA_M2 / set.totalAreaM2 * 100,
            )
        }
    }
}
