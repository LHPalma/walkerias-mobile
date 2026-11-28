package dev.lhpalma.walkerias.domain

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.data.Visit
import java.time.LocalDate

/** Um lugar onde você ficou parado, somando todas as visitas próximas no ano. */
data class PlaceStat(
    val lat: Double,
    val lon: Double,
    val hours: Double,
    val days: Int,
    /** "HOME", "WORK" ou null, conforme o tipo mais comum nas visitas. */
    val kind: String?,
    val area: String? = null,
    val city: String? = null,
)

data class Farthest(val meters: Double, val date: LocalDate, val lat: Double, val lon: Double, val city: String? = null)

data class YearSummary(
    val year: Int,
    val dayKm: Map<LocalDate, Double>,
    val totalMeters: Double,
    val days: Int,
    val monthMeters: List<Double>,
    /** Meio de transporte (rótulo) → metros, do maior para o menor. */
    val modes: List<Pair<String, Double>>,
    val topDay: Pair<LocalDate, Double>?,
    val farthest: Farthest?,
    val streak: Int,
    val places: List<PlaceStat>,
    val previousYearMeters: Double?,
) {
    companion object {
        fun empty(year: Int) = YearSummary(year, emptyMap(), 0.0, 0, List(12) { 0.0 }, emptyList(), null, null, 0, emptyList(), null)
    }
}

object YearSummaryCalculator {
    private const val PLACE_RADIUS_M = 150.0

    private val MODE_LABELS = mapOf(
        "WALKING" to "A PÉ", "ON_FOOT" to "A PÉ", "RUNNING" to "CORRIDA",
        "CYCLING" to "BIKE", "ON_BICYCLE" to "BIKE",
        "IN_BUS" to "ÔNIBUS", "IN_SUBWAY" to "METRÔ", "IN_TRAIN" to "TREM", "IN_TRAM" to "TREM",
        "IN_PASSENGER_VEHICLE" to "CARRO", "IN_VEHICLE" to "VEÍCULO", "IN_TAXI" to "CARRO",
        "MOTORCYCLING" to "MOTO", "FLYING" to "AVIÃO", "IN_FERRY" to "BARCA",
    )

    fun modeLabel(mode: String) = MODE_LABELS[mode] ?: "OUTRO"

    /**
     * Distância de cada dia. Quando o dia tem deslocamentos do Google, usa a distância que o
     * Google calculou (mais precisa que ligar os pontos, que vêm a cada ~10 min). Senão, usa
     * a distância calculada a partir dos pontos gravados.
     */
    fun dayDistances(points: List<TrackPoint>, segments: List<ActivitySegment>): Map<LocalDate, Double> {
        // Só os trechos do Google: os detectados pelo app saem dos próprios pontos.
        val segByDay = segments.filter { it.source == PointSource.GOOGLE }.groupBy { it.day }.mapValues { e -> e.value.sumOf { it.distanceMeters } }
        val ptsByDay = points.groupBy { it.day }
        val days = ptsByDay.keys + segByDay.keys
        return days.associate { d ->
            val seg = segByDay[d] ?: 0.0
            val meters = if (seg > 0) seg else StatsCalculator.compute(ptsByDay[d].orEmpty()).distanceMeters
            LocalDate.ofEpochDay(d) to meters
        }
    }

    fun compute(
        year: Int,
        points: List<TrackPoint>,
        segments: List<ActivitySegment>,
        visits: List<Visit>,
        previousYearMeters: Double?,
    ): YearSummary {
        if (points.isEmpty() && segments.isEmpty() && visits.isEmpty()) return YearSummary.empty(year).copy(previousYearMeters = previousYearMeters)

        val dayKm = dayDistances(points, segments)
        val months = MutableList(12) { 0.0 }
        dayKm.forEach { (d, m) -> months[d.monthValue - 1] += m }

        val modes = segments.groupBy { modeLabel(it.mode) }
            .mapValues { e -> e.value.sumOf { it.distanceMeters } }
            .filterValues { it >= 500 }
            .toList().sortedByDescending { it.second }

        val days = (points.map { it.day } + visits.map { it.day }).toSortedSet()
        var streak = 0
        var run = 0
        var prev: Long? = null
        days.forEach { d -> run = if (prev != null && d == prev!! + 1) run + 1 else 1; streak = maxOf(streak, run); prev = d }

        val places = places(points, visits)
        val home = places.firstOrNull { it.kind == "HOME" } ?: places.firstOrNull()
        val farthest = home?.let { h ->
            var best: Farthest? = null
            fun check(lat: Double, lon: Double, day: Long) {
                val m = StatsCalculator.haversine(h.lat, h.lon, lat, lon)
                if (best == null || m > best!!.meters) best = Farthest(m, LocalDate.ofEpochDay(day), lat, lon)
            }
            points.forEach { if (it.accuracy <= 50f) check(it.lat, it.lon, it.day) }
            visits.forEach { check(it.lat, it.lon, it.day) }
            best
        }

        return YearSummary(
            year = year,
            dayKm = dayKm,
            totalMeters = dayKm.values.sum(),
            days = days.size,
            monthMeters = months,
            modes = modes,
            topDay = dayKm.maxByOrNull { it.value }?.toPair(),
            farthest = farthest,
            streak = streak,
            places = places.take(5),
            previousYearMeters = previousYearMeters,
        )
    }

    /**
     * Junta as visitas do Google e as paradas das gravações do app em lugares de ~150 m,
     * ordenados pelo total de horas.
     */
    private fun places(points: List<TrackPoint>, visits: List<Visit>): List<PlaceStat> {
        data class Stay(val lat: Double, val lon: Double, val hours: Double, val day: Long, val kind: String?)

        val stays = ArrayList<Stay>()
        visits.forEach {
            val kind = when {
                it.semanticType?.contains("HOME") == true -> "HOME"
                it.semanticType?.contains("WORK") == true -> "WORK"
                else -> null
            }
            stays += Stay(it.lat, it.lon, (it.endMillis - it.startMillis) / 3_600_000.0, it.day, kind)
        }
        points.filter { it.source != PointSource.GOOGLE }.groupBy { it.day }.forEach { (day, pts) ->
            StatsCalculator.compute(pts).stops.forEach {
                stays += Stay(it.lat, it.lon, it.durationMillis / 3_600_000.0, day, null)
            }
        }

        class Cluster(val lat: Double, val lon: Double) {
            var hours = 0.0
            val days = HashSet<Long>()
            val kinds = HashMap<String, Int>()
        }
        val clusters = ArrayList<Cluster>()
        stays.sortedByDescending { it.hours }.forEach { s ->
            val c = clusters.firstOrNull { StatsCalculator.haversine(it.lat, it.lon, s.lat, s.lon) < PLACE_RADIUS_M }
                ?: Cluster(s.lat, s.lon).also { clusters += it }
            c.hours += s.hours
            c.days += s.day
            s.kind?.let { c.kinds[it] = (c.kinds[it] ?: 0) + 1 }
        }
        return clusters.sortedByDescending { it.hours }.map { c ->
            PlaceStat(c.lat, c.lon, c.hours, c.days.size, c.kinds.maxByOrNull { it.value }?.key)
        }
    }
}
