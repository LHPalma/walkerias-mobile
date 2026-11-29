package dev.lhpalma.walkerias.domain

import dev.lhpalma.walkerias.data.TrackPoint
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class Stop(
    val startMillis: Long,
    val endMillis: Long,
    val lat: Double,
    val lon: Double,
) {
    val durationMillis get() = endMillis - startMillis
}

data class DayStats(
    /** Pontos limpos (sem leituras imprecisas), na ordem. */
    val path: List<TrackPoint>,
    val distanceMeters: Double,
    val movingMillis: Long,
    val stops: List<Stop>,
) {
    val isEmpty get() = path.isEmpty()
    val first get() = path.firstOrNull()
    val last get() = path.lastOrNull()

    companion object {
        val EMPTY = DayStats(emptyList(), 0.0, 0, emptyList())
    }
}

object StatsCalculator {
    /** Leituras com precisão pior que isso são descartadas. */
    private const val MAX_ACCURACY_M = 40f
    /** Raio e tempo mínimos para considerar uma parada. */
    private const val STOP_RADIUS_M = 80.0
    private const val STOP_MIN_MILLIS = 10 * 60_000L
    /** Buracos maiores que isso não contam como tempo em movimento. */
    private const val MAX_GAP_MILLIS = 5 * 60_000L
    private const val MIN_MOVING_SPEED = 0.6 // m/s

    fun compute(points: List<TrackPoint>): DayStats {
        val clean = points.filter { it.accuracy <= MAX_ACCURACY_M }.sortedBy { it.timestamp }
        if (clean.isEmpty()) return DayStats.EMPTY

        val stops = detectStops(clean)
        fun inStop(t: Long) = stops.any { t in it.startMillis..it.endMillis }

        var distance = 0.0
        var moving = 0L
        for (i in 1 until clean.size) {
            val a = clean[i - 1]
            val b = clean[i]
            if (inStop(a.timestamp) && inStop(b.timestamp)) continue
            val d = haversine(a.lat, a.lon, b.lat, b.lon)
            val dt = b.timestamp - a.timestamp
            // Ignora saltos menores que a imprecisão das duas leituras (GPS "tremendo").
            if (d < (a.accuracy + b.accuracy) / 2) continue
            distance += d
            if (dt in 1..MAX_GAP_MILLIS && d / (dt / 1000.0) >= MIN_MOVING_SPEED) moving += dt
        }
        return DayStats(clean, distance, moving, stops)
    }

    private fun detectStops(points: List<TrackPoint>): List<Stop> {
        val stops = mutableListOf<Stop>()
        var i = 0
        while (i < points.size) {
            val anchor = points[i]
            var j = i + 1
            var sumLat = anchor.lat
            var sumLon = anchor.lon
            while (j < points.size &&
                haversine(anchor.lat, anchor.lon, points[j].lat, points[j].lon) <= STOP_RADIUS_M
            ) {
                sumLat += points[j].lat
                sumLon += points[j].lon
                j++
            }
            val end = points[j - 1]
            if (end.timestamp - anchor.timestamp >= STOP_MIN_MILLIS) {
                val n = j - i
                stops += Stop(anchor.timestamp, end.timestamp, sumLat / n, sumLon / n)
                i = j
            } else {
                i++
            }
        }
        return stops
    }

    fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val h = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(h))
    }
}

object Format {
    fun km(meters: Double): String = String.format(Locale.forLanguageTag("pt-BR"), "%.1f", meters / 1000)

    fun duration(millis: Long): String {
        val totalMin = millis / 60_000
        val h = totalMin / 60
        val m = totalMin % 60
        return if (h > 0) "${h}h%02d".format(m) else "${m} min"
    }
}
