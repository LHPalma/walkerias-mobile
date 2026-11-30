package dev.lhpalma.walkerias.domain.regions

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class GeoPoint(val lat: Double, val lon: Double)

/** Anel de um polígono, guardado como dois arrays para ser leve. Furos têm [hole] = true. */
class Ring(val lat: DoubleArray, val lon: DoubleArray, val hole: Boolean = false) {
    val size get() = lat.size
    val minLat = lat.min()
    val maxLat = lat.max()
    val minLon = lon.min()
    val maxLon = lon.max()
}

/** Um bairro/distrito (relação administrativa do OpenStreetMap). */
class District(
    val id: Long,
    val name: String,
    /** Área em m². */
    val areaM2: Double,
    /** Ponto bom para o rótulo (dentro do polígono, longe da borda). */
    val label: GeoPoint,
    val rings: List<Ring>,
) {
    val minLat = rings.minOf { it.minLat }
    val maxLat = rings.maxOf { it.maxLat }
    val minLon = rings.minOf { it.minLon }
    val maxLon = rings.maxOf { it.maxLon }

    /** Ponto dentro? Regra par-ímpar sobre todos os anéis (os furos se resolvem sozinhos). */
    fun contains(lat: Double, lon: Double): Boolean {
        if (lat < minLat || lat > maxLat || lon < minLon || lon > maxLon) return false
        var inside = false
        for (r in rings) {
            if (lat < r.minLat || lat > r.maxLat || lon < r.minLon || lon > r.maxLon) continue
            if (Geo.inRing(r.lat, r.lon, lat, lon)) inside = !inside
        }
        return inside
    }
}

/** Os bairros de uma cidade, como vieram do OSM. [level] é o admin_level usado (9 em SP, 10 em São Caetano). */
class DistrictSet(val city: String, val osmAreaId: Long, val level: Int, val districts: List<District>) {
    val minLat = districts.minOfOrNull { it.minLat } ?: 0.0
    val maxLat = districts.maxOfOrNull { it.maxLat } ?: 0.0
    val minLon = districts.minOfOrNull { it.minLon } ?: 0.0
    val maxLon = districts.maxOfOrNull { it.maxLon } ?: 0.0
    val totalAreaM2 = districts.sumOf { it.areaM2 }

    fun covers(lat: Double, lon: Double) = lat in minLat..maxLat && lon in minLon..maxLon

    fun find(lat: Double, lon: Double): District? =
        if (!covers(lat, lon)) null else districts.firstOrNull { it.contains(lat, lon) }
}

/** Várias cidades baixadas. */
class DistrictIndex(val sets: List<DistrictSet>) {
    val all = sets.flatMap { it.districts }
    private val byId = all.associateBy { it.id }
    fun find(lat: Double, lon: Double): District? = sets.firstNotNullOfOrNull { it.find(lat, lon) }
    fun byId(id: Long) = byId[id]
    fun covers(lat: Double, lon: Double) = sets.any { it.covers(lat, lon) && it.find(lat, lon) != null }

    companion object {
        val EMPTY = DistrictIndex(emptyList())
    }
}

object Geo {
    /** Latitude de referência das projeções locais (São Paulo). */
    const val LAT0 = -23.55
    const val M_PER_DEG_LAT = 110_574.0
    val M_PER_DEG_LON = 111_320.0 * cos(Math.toRadians(LAT0))

    /** Distância em metros, na projeção local (boa para distâncias de cidade). */
    fun distM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        kotlin.math.hypot((lat2 - lat1) * M_PER_DEG_LAT, (lon2 - lon1) * M_PER_DEG_LON)

    /** Distância em metros do ponto (lat, lon) ao segmento a–b. */
    fun segDistM(lat: Double, lon: Double, la: Double, lo: Double, lb: Double, ob: Double): Double {
        val px = lon * M_PER_DEG_LON; val py = lat * M_PER_DEG_LAT
        val ax = lo * M_PER_DEG_LON; val ay = la * M_PER_DEG_LAT
        val bx = ob * M_PER_DEG_LON; val by = lb * M_PER_DEG_LAT
        val dx = bx - ax; val dy = by - ay; val l2 = dx * dx + dy * dy
        val t = if (l2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / l2).coerceIn(0.0, 1.0)
        return kotlin.math.hypot(px - ax - t * dx, py - ay - t * dy)
    }

    fun inRing(rl: DoubleArray, ro: DoubleArray, lat: Double, lon: Double): Boolean {
        var inside = false
        var j = rl.size - 1
        for (i in rl.indices) {
            if ((rl[i] > lat) != (rl[j] > lat) &&
                lon < (ro[j] - ro[i]) * (lat - rl[i]) / (rl[j] - rl[i]) + ro[i]
            ) inside = !inside
            j = i
        }
        return inside
    }

    /** Área de um anel em m² (projeção local, boa para escala de cidade). */
    fun ringAreaM2(lat: DoubleArray, lon: DoubleArray): Double {
        val kx = 111_320.0 * cos(Math.toRadians(lat.average()))
        var s = 0.0
        var j = lat.size - 1
        for (i in lat.indices) {
            s += (lon[j] * kx) * (lat[i] * M_PER_DEG_LAT) - (lon[i] * kx) * (lat[j] * M_PER_DEG_LAT)
            j = i
        }
        return abs(s) / 2
    }

    /** Douglas–Peucker em metros. */
    fun simplify(pts: List<GeoPoint>, toleranceM: Double): List<GeoPoint> {
        if (pts.size < 4) return pts
        val keep = BooleanArray(pts.size)
        keep[0] = true; keep[pts.size - 1] = true
        val kx = 111_320.0 * cos(Math.toRadians(pts[0].lat))
        fun x(p: GeoPoint) = p.lon * kx
        fun y(p: GeoPoint) = p.lat * M_PER_DEG_LAT
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to pts.size - 1)
        while (stack.isNotEmpty()) {
            val (a, b) = stack.removeLast()
            var best = -1
            var bestD = 0.0
            val ax = x(pts[a]); val ay = y(pts[a]); val bx = x(pts[b]); val by = y(pts[b])
            val dx = bx - ax; val dy = by - ay; val len = sqrt(dx * dx + dy * dy)
            for (i in a + 1 until b) {
                val px = x(pts[i]); val py = y(pts[i])
                val d = if (len == 0.0) sqrt((px - ax) * (px - ax) + (py - ay) * (py - ay))
                else abs(dy * px - dx * py + bx * ay - by * ax) / len
                if (d > bestD) { bestD = d; best = i }
            }
            if (best >= 0 && bestD > toleranceM) {
                keep[best] = true
                stack.addLast(a to best); stack.addLast(best to b)
            }
        }
        return pts.filterIndexed { i, _ -> keep[i] }
    }

    /**
     * Polo de inacessibilidade (algoritmo polylabel da Mapbox): o ponto dentro do polígono
     * mais longe da borda. Usado para pôr o nome do bairro onde ele cabe.
     */
    fun polylabel(rings: List<Ring>, precisionM: Double = 20.0): GeoPoint {
        val outer = rings.filter { !it.hole }.maxByOrNull { ringAreaM2(it.lat, it.lon) } ?: return GeoPoint(0.0, 0.0)
        val use = listOf(outer) + rings.filter { it.hole }
        val kx = 111_320.0 * cos(Math.toRadians((outer.minLat + outer.maxLat) / 2))
        // coordenadas em metros
        val xs = use.map { r -> DoubleArray(r.size) { r.lon[it] * kx } }
        val ys = use.map { r -> DoubleArray(r.size) { r.lat[it] * M_PER_DEG_LAT } }
        fun signedDist(px: Double, py: Double): Double {
            var inside = false
            var minSq = Double.MAX_VALUE
            for (k in use.indices) {
                val rx = xs[k]; val ry = ys[k]
                var j = rx.size - 1
                for (i in rx.indices) {
                    val ax = rx[i]; val ay = ry[i]; val bx = rx[j]; val by = ry[j]
                    if ((ay > py) != (by > py) && px < (bx - ax) * (py - ay) / (by - ay) + ax) inside = !inside
                    minSq = min(minSq, segDistSq(px, py, ax, ay, bx, by))
                    j = i
                }
            }
            return (if (inside) 1 else -1) * sqrt(minSq)
        }
        class Cell(val x: Double, val y: Double, val h: Double) {
            val d = signedDist(x, y)
            val max = d + h * sqrt(2.0)
        }
        val minX = xs[0].min(); val maxX = xs[0].max(); val minY = ys[0].min(); val maxY = ys[0].max()
        val size = min(maxX - minX, maxY - minY)
        var h = size / 2
        val queue = PriorityQueue<Cell>(compareByDescending { it.max })
        if (size == 0.0) return GeoPoint(minY / M_PER_DEG_LAT, minX / kx)
        var x = minX
        while (x < maxX) {
            var y = minY
            while (y < maxY) { queue.add(Cell(x + h, y + h, h)); y += size }
            x += size
        }
        var best = Cell((minX + maxX) / 2, (minY + maxY) / 2, 0.0)
        var guard = 0
        while (queue.isNotEmpty() && guard++ < 20_000) {
            val c = queue.poll()!!
            if (c.d > best.d) best = c
            if (c.max - best.d <= precisionM) continue
            h = c.h / 2
            queue.add(Cell(c.x - h, c.y - h, h)); queue.add(Cell(c.x + h, c.y - h, h))
            queue.add(Cell(c.x - h, c.y + h, h)); queue.add(Cell(c.x + h, c.y + h, h))
        }
        return GeoPoint(best.y / M_PER_DEG_LAT, best.x / kx)
    }

    private fun segDistSq(px: Double, py: Double, ax: Double, ay: Double, bx: Double, by: Double): Double {
        var x = ax; var y = ay
        var dx = bx - x; var dy = by - y
        if (dx != 0.0 || dy != 0.0) {
            val t = ((px - x) * dx + (py - y) * dy) / (dx * dx + dy * dy)
            if (t > 1) { x = bx; y = by } else if (t > 0) { x += dx * t; y += dy * t }
        }
        dx = px - x; dy = py - y
        return dx * dx + dy * dy
    }

    fun clampLat(v: Double) = max(-85.0, min(85.0, v))
}

/** Bairros que fazem divisa: sonda pontos logo fora da borda de cada bairro. */
object Neighbors {
    /** Distância da sonda para fora da borda. */
    const val PROBE_M = 60.0
    /** Espaço entre os pontos de borda testados (aumenta em bairro de borda muito comprida). */
    const val STEP_M = 100.0
    const val MAX_SAMPLES = 400

    fun of(index: DistrictIndex): Map<Long, Set<Long>> {
        val dLat = PROBE_M / Geo.M_PER_DEG_LAT
        val dLon = PROBE_M / Geo.M_PER_DEG_LON
        val probes = listOf(dLat to 0.0, -dLat to 0.0, 0.0 to dLon, 0.0 to -dLon)
        return index.all.associate { d ->
            val out = HashSet<Long>()
            for (ring in d.rings) {
                if (ring.hole || ring.size < 2) continue
                val perimeter = (0 until ring.size - 1).sumOf { Geo.distM(ring.lat[it], ring.lon[it], ring.lat[it + 1], ring.lon[it + 1]) }
                val step = maxOf(STEP_M, perimeter / MAX_SAMPLES)
                // pontos no meio dos passos ao longo da borda (evita os cantos, onde a divisa é ambígua)
                var carry = step / 2
                for (k in 0 until ring.size - 1) {
                    val la = ring.lat[k]; val lo = ring.lon[k]; val lb = ring.lat[k + 1]; val ob = ring.lon[k + 1]
                    val len = Geo.distM(la, lo, lb, ob)
                    var t = carry
                    while (t <= len) {
                        val f = t / len
                        val lat = la + (lb - la) * f; val lon = lo + (ob - lo) * f
                        for ((a, b) in probes) {
                            val n = index.find(lat + a, lon + b) ?: continue
                            if (n.id != d.id) out += n.id
                        }
                        t += step
                    }
                    carry = t - len
                }
            }
            d.id to out
        }
    }
}
