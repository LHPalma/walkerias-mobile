package dev.lhpalma.walkerias.testutil

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.data.Visit
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Construtor de trajetos para os testes: anda em metros a partir do MASP, com o relógio
 * correndo, para os números esperados saírem de conta simples.
 */
class Track(
    val date: LocalDate = LocalDate.of(2026, 3, 10),
    val source: String = PointSource.APP,
    startHour: Int = 8,
) {
    private var t = date.atTime(startHour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    var lat = BASE_LAT
        private set
    var lon = BASE_LON
        private set
    val points = ArrayList<TrackPoint>()
    val day get() = date.toEpochDay()
    val now get() = t

    fun at(accuracy: Float = 8f, speed: Float? = null) = apply {
        points += TrackPoint(timestamp = t, day = day, lat = lat, lon = lon, accuracy = accuracy, speed = speed, source = source)
    }

    /** Anda [meters] para o norte em [steps] passos de [stepSeconds] segundos, marcando um ponto por passo. */
    fun north(meters: Double, steps: Int, stepSeconds: Int = 60, accuracy: Float = 8f) = apply {
        repeat(steps) {
            t += stepSeconds * 1000L
            lat += meters / steps / METERS_PER_DEG_LAT
            at(accuracy)
        }
    }

    /** Fica parado [minutes] minutos, com um ponto por minuto e o GPS tremendo ~[jitterM] metros. */
    fun stay(minutes: Int, jitterM: Double = 3.0, accuracy: Float = 10f) = apply {
        val baseLat = lat
        repeat(minutes) { i ->
            t += 60_000
            lat = baseLat + (if (i % 2 == 0) jitterM else -jitterM) / METERS_PER_DEG_LAT
            at(accuracy)
        }
        lat = baseLat
    }

    fun skip(minutes: Int) = apply { t += minutes * 60_000L }

    companion object {
        const val BASE_LAT = -23.5614
        const val BASE_LON = -46.6559
        const val METERS_PER_DEG_LAT = 111_194.93
    }
}

fun segment(date: LocalDate, meters: Double, mode: String = "WALKING", source: String = PointSource.GOOGLE, minutes: Int = 30) =
    date.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli().let { start ->
        ActivitySegment(startMillis = start, endMillis = start + minutes * 60_000L, day = date.toEpochDay(), distanceMeters = meters, mode = mode, source = source)
    }

fun visit(date: LocalDate, lat: Double, lon: Double, hours: Double, type: String? = null) =
    date.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli().let { start ->
        Visit(startMillis = start, endMillis = start + (hours * 3_600_000).toLong(), day = date.toEpochDay(), lat = lat, lon = lon, semanticType = type, placeId = null)
    }
