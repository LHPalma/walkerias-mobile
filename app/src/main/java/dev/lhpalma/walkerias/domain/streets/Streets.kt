package dev.lhpalma.walkerias.domain.streets

import dev.lhpalma.walkerias.domain.regions.District
import dev.lhpalma.walkerias.domain.regions.Geo
import java.util.BitSet
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Um trecho (way do OSM) de uma rua, já simplificado. */
class StreetWay(val lat: DoubleArray, val lon: DoubleArray) {
    val size get() = lat.size
}

/**
 * Uma rua dentro de um bairro: todos os trechos com o mesmo nome. A rua que atravessa dois
 * bairros conta uma vez em cada um.
 *
 * [sampleLat]/[sampleLon] são pontos a cada [StreetRules.STEP_M] ao longo dela, só os que caem
 * dentro do bairro e sem repetir as duas pistas de uma avenida. Andar perto de 90% deles
 * descobre a rua.
 */
class Street(val name: String, val ways: List<StreetWay>, val sampleLat: DoubleArray, val sampleLon: DoubleArray) {
    val samples get() = sampleLat.size
    val lengthM get() = samples * StreetRules.STEP_M
    val minLat = ways.minOf { it.lat.min() }
    val maxLat = ways.maxOf { it.lat.max() }
    val minLon = ways.minOf { it.lon.min() }
    val maxLon = ways.maxOf { it.lon.max() }
}

/** As ruas de um bairro, como vieram do OSM. */
class StreetSet(val district: Long, val streets: List<Street>) {
    val minLat = streets.minOfOrNull { it.minLat } ?: 0.0
    val maxLat = streets.maxOfOrNull { it.maxLat } ?: 0.0
    val minLon = streets.minOfOrNull { it.minLon } ?: 0.0
    val maxLon = streets.maxOfOrNull { it.maxLon } ?: 0.0
}

object StreetRules {
    /** Distância entre os pontos de amostra de uma rua. */
    const val STEP_M = 10.0
    /** Uma amostra conta como andada se você passou a até isso dela (GPS + calçada do outro lado). */
    const val WALK_RADIUS_M = 25.0
    /** Duas pistas da mesma avenida mais perto que isso viram uma só. */
    const val DUAL_CARRIAGEWAY_M = 30.0
    /** Fração andada que descobre a rua. */
    const val DISCOVERED = 0.9

    fun discovered(walked: Int, total: Int) = total > 0 && walked >= DISCOVERED * total
    fun pct(walked: Int, total: Int) = if (total == 0) 0 else (walked * 100 / total).coerceIn(0, 100)
}

/** Grade fina (10 m) para saber por onde você andou, rua a rua. */
object FineGrid {
    const val CELL_M = 10.0
    val D_LAT = CELL_M / Geo.M_PER_DEG_LAT
    val D_LON = CELL_M / Geo.M_PER_DEG_LON

    fun row(lat: Double) = floor(lat / D_LAT).toInt()
    fun col(lon: Double) = floor(lon / D_LON).toInt()
    fun id(row: Int, col: Int): Long = (row.toLong() shl 32) or (col.toLong() and 0xffffffffL)
    fun of(lat: Double, lon: Double) = id(row(lat), col(lon))

    /** Todos os quadradinhos a até [radiusM] de cada ponto do caminho. */
    fun around(lats: DoubleArray, lons: DoubleArray, radiusM: Double): HashSet<Long> {
        val out = HashSet<Long>()
        val k = ceil(radiusM / CELL_M).toInt()
        val r2 = (radiusM + CELL_M * 0.71) * (radiusM + CELL_M * 0.71)
        for (i in lats.indices) {
            val r0 = row(lats[i]); val c0 = col(lons[i])
            val py = lats[i] * Geo.M_PER_DEG_LAT; val px = lons[i] * Geo.M_PER_DEG_LON
            for (dr in -k..k) for (dc in -k..k) {
                val cy = (r0 + dr + 0.5) * CELL_M; val cx = (c0 + dc + 0.5) * CELL_M
                val dy = cy - py; val dx = cx - px
                if (dy * dy + dx * dx <= r2) out += id(r0 + dr, c0 + dc)
            }
        }
        return out
    }
}

object StreetSampler {
    /**
     * Pontos a cada [StreetRules.STEP_M] nos trechos, dentro do [district]. Um ponto de um trecho
     * que fica a menos de [StreetRules.DUAL_CARRIAGEWAY_M] de um ponto já guardado de outro
     * trecho é descartado: assim a ida e a volta de uma avenida contam como uma rua só.
     */
    fun samples(ways: List<StreetWay>, district: District?): Pair<DoubleArray, DoubleArray> {
        val outLat = ArrayList<Double>(); val outLon = ArrayList<Double>()
        val kept = HashMap<Long, MutableList<Int>>() // célula fina -> índices guardados
        val owner = ArrayList<Int>()
        val k = ceil(StreetRules.DUAL_CARRIAGEWAY_M / FineGrid.CELL_M).toInt()
        fun near(lat: Double, lon: Double, way: Int): Boolean {
            val r0 = FineGrid.row(lat); val c0 = FineGrid.col(lon)
            for (dr in -k..k) for (dc in -k..k) {
                val list = kept[FineGrid.id(r0 + dr, c0 + dc)] ?: continue
                for (i in list) {
                    if (owner[i] == way) continue
                    if (distM(lat, lon, outLat[i], outLon[i]) < StreetRules.DUAL_CARRIAGEWAY_M) return true
                }
            }
            return false
        }
        ways.forEachIndexed { w, way ->
            var carry = 0.0 // metros desde a última amostra
            for (i in 0 until way.size - 1) {
                val la = way.lat[i]; val lo = way.lon[i]; val lb = way.lat[i + 1]; val ob = way.lon[i + 1]
                val seg = distM(la, lo, lb, ob)
                var t = if (i == 0) 0.0 else StreetRules.STEP_M - carry
                while (t <= seg) {
                    val f = if (seg == 0.0) 0.0 else t / seg
                    val lat = la + (lb - la) * f; val lon = lo + (ob - lo) * f
                    if ((district == null || district.contains(lat, lon)) && !near(lat, lon, w)) {
                        val idx = outLat.size
                        outLat += lat; outLon += lon; owner += w
                        kept.getOrPut(FineGrid.of(lat, lon)) { ArrayList(2) } += idx
                    }
                    t += StreetRules.STEP_M
                }
                carry = seg - (t - StreetRules.STEP_M)
            }
        }
        return DoubleArray(outLat.size) { outLat[it] } to DoubleArray(outLon.size) { outLon[it] }
    }

    fun distM(lat1: Double, lon1: Double, lat2: Double, lon2: Double) =
        hypot((lat2 - lat1) * Geo.M_PER_DEG_LAT, (lon2 - lon1) * Geo.M_PER_DEG_LON)
}

/** Marca, nas amostras das ruas, o que um caminho percorreu. */
object StreetMatcher {
    /**
     * Para cada rua de [set] tocada por [walkLat]/[walkLon], as amostras andadas (bits pelo
     * índice da amostra). Ruas não tocadas ficam de fora.
     */
    fun match(set: StreetSet, walkLat: DoubleArray, walkLon: DoubleArray): Map<Int, BitSet> {
        if (walkLat.isEmpty()) return emptyMap()
        val pad = StreetRules.WALK_RADIUS_M / Geo.M_PER_DEG_LAT * 2
        var mnLat = Double.MAX_VALUE; var mxLat = -Double.MAX_VALUE; var mnLon = Double.MAX_VALUE; var mxLon = -Double.MAX_VALUE
        for (i in walkLat.indices) {
            mnLat = min(mnLat, walkLat[i]); mxLat = max(mxLat, walkLat[i]); mnLon = min(mnLon, walkLon[i]); mxLon = max(mxLon, walkLon[i])
        }
        if (mxLat + pad < set.minLat || mnLat - pad > set.maxLat || mxLon + pad < set.minLon || mnLon - pad > set.maxLon) return emptyMap()
        val cells = FineGrid.around(walkLat, walkLon, StreetRules.WALK_RADIUS_M)
        val out = HashMap<Int, BitSet>()
        set.streets.forEachIndexed { si, st ->
            if (mxLat + pad < st.minLat || mnLat - pad > st.maxLat || mxLon + pad < st.minLon || mnLon - pad > st.maxLon) return@forEachIndexed
            var bits: BitSet? = null
            for (k in 0 until st.samples) {
                if (FineGrid.of(st.sampleLat[k], st.sampleLon[k]) in cells) {
                    if (bits == null) bits = BitSet(st.samples)
                    bits.set(k)
                }
            }
            if (bits != null) out[si] = bits
        }
        return out
    }
}

enum class StreetState { UNKNOWN, IN_PROGRESS, DISCOVERED }

/** Uma rua com o quanto já foi andado. */
class StreetProgressView(val district: Long, val index: Int, val street: Street, val walked: BitSet?) {
    val walkedCount = walked?.cardinality() ?: 0
    val state = when {
        StreetRules.discovered(walkedCount, street.samples) -> StreetState.DISCOVERED
        walkedCount > 0 -> StreetState.IN_PROGRESS
        else -> StreetState.UNKNOWN
    }
    val pct get() = StreetRules.pct(walkedCount, street.samples)
}

/** Placar das ruas: por bairro (X/Y) e da cidade (sem porcentagem). */
data class StreetsSummary(
    /** Bairro -> (descobertas, total). Só bairros com as ruas baixadas. */
    val byDistrict: Map<Long, Pair<Int, Int>>,
    val discovered: Int,
    val inProgress: Int,
    val views: List<StreetProgressView>,
) {
    companion object {
        val EMPTY = StreetsSummary(emptyMap(), 0, 0, emptyList())

        fun of(sets: Map<Long, StreetSet>, progress: Map<Pair<Long, Int>, BitSet>): StreetsSummary {
            val views = ArrayList<StreetProgressView>()
            val by = HashMap<Long, Pair<Int, Int>>()
            for ((d, set) in sets) {
                var disc = 0
                set.streets.forEachIndexed { i, st ->
                    val v = StreetProgressView(d, i, st, progress[d to i])
                    views += v
                    if (v.state == StreetState.DISCOVERED) disc++
                }
                by[d] = disc to set.streets.size
            }
            return StreetsSummary(by, views.count { it.state == StreetState.DISCOVERED }, views.count { it.state == StreetState.IN_PROGRESS }, views)
        }
    }
}
