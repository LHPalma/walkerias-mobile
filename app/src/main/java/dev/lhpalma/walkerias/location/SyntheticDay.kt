package dev.lhpalma.walkerias.location

import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.domain.StatsCalculator
import kotlin.random.Random

/**
 * Gera trajetos sintéticos com física simples (aceleração, frenagem, paradas), para a
 * simulação de debug e para os testes do detector de meio de transporte. Sem Android.
 */
class SyntheticDay(
    startMillis: Long,
    private val day: Long,
    private val source: String = PointSource.DEMO,
    /** De quanto em quanto tempo sai um ponto, como o pedido de localização do app. */
    private val sampleSeconds: Int = 30,
    seed: Int = 7,
) {
    private val rnd = Random(seed)
    private var t = startMillis
    private var lat = 0.0
    private var lon = 0.0
    private var sinceSample = 0
    val points = ArrayList<TrackPoint>()

    fun startAt(lat: Double, lon: Double) = apply { this.lat = lat; this.lon = lon; emit(0.0) }

    /** Caminhada pelo trajeto, ~1,35 m/s. */
    fun walk(path: List<Pair<Double, Double>>, speed: Double = 1.35) = move(path, cruise = speed, accel = 0.5, stopEvery = Double.MAX_VALUE, dwellS = 0, wobble = 0.15)

    /** Veículo pelo trajeto: acelera até [cruise] e para a cada [stopEvery] metros por [dwellS] s. */
    fun ride(path: List<Pair<Double, Double>>, cruise: Double, stopEvery: Double, dwellS: Int) =
        move(path, cruise, accel = 1.0, stopEvery = stopEvery, dwellS = dwellS, wobble = 0.0)

    /** Parado no mesmo lugar (ponto de ônibus, trabalho), soltando pontos com o GPS tremendo. */
    fun wait(seconds: Int) = apply { repeat(seconds) { tick(0.0) } }

    /** Some o sinal (metrô): o próximo ponto aparece em [lat2],[lon2] depois de [seconds]. */
    fun underground(lat2: Double, lon2: Double, seconds: Int) = apply {
        t += seconds * 1000L
        lat = lat2; lon = lon2
        sinceSample = 0
        emit(0.0)
    }

    private fun move(path: List<Pair<Double, Double>>, cruise: Double, accel: Double, stopEvery: Double, dwellS: Int, wobble: Double) = apply {
        val full = listOf(lat to lon) + path
        val cum = DoubleArray(full.size)
        for (i in 1 until full.size) {
            cum[i] = cum[i - 1] + StatsCalculator.haversine(full[i - 1].first, full[i - 1].second, full[i].first, full[i].second)
        }
        val total = cum.last()
        var s = 0.0
        var v = 0.0
        var dwell = 0
        var nextStop = minOf(stopEvery, total)
        var guard = 0
        while (s < total - 0.5 && guard++ < 200_000) {
            if (dwell > 0) {
                dwell--; v = 0.0
            } else {
                val toStop = nextStop - s
                val brake = v * v / (2 * 1.2)
                if (toStop <= brake + 1.0) {
                    v = maxOf(0.0, v - 1.2)
                    if (v < 0.3 || toStop < 2.0) {
                        s = nextStop; v = 0.0
                        if (nextStop < total) { dwell = dwellS; nextStop = minOf(nextStop + stopEvery, total) }
                    }
                } else {
                    val target = cruise * (1 + wobble * (rnd.nextDouble() - 0.5))
                    v = minOf(target, v + accel)
                }
                s = minOf(total, s + v)
            }
            val (la, lo) = at(full, cum, s)
            lat = la; lon = lo
            tick(v)
        }
    }

    private fun tick(speed: Double) {
        t += 1000
        if (++sinceSample >= sampleSeconds) {
            sinceSample = 0
            emit(speed)
        }
    }

    private fun emit(speed: Double) {
        val jitter = 0.00004
        points += TrackPoint(
            timestamp = t, day = day,
            lat = lat + (rnd.nextDouble() - 0.5) * jitter,
            lon = lon + (rnd.nextDouble() - 0.5) * jitter,
            accuracy = 5f + rnd.nextFloat() * 7f,
            speed = speed.toFloat(),
            source = source,
        )
    }

    private fun at(full: List<Pair<Double, Double>>, cum: DoubleArray, s: Double): Pair<Double, Double> {
        var i = 1
        while (i < cum.size - 1 && cum[i] < s) i++
        val seg = (cum[i] - cum[i - 1]).coerceAtLeast(1e-6)
        val f = ((s - cum[i - 1]) / seg).coerceIn(0.0, 1.0)
        val (aLat, aLon) = full[i - 1]
        val (bLat, bLon) = full[i]
        return (aLat + (bLat - aLat) * f) to (aLon + (bLon - aLon) * f)
    }

    companion object {
        /**
         * Ida ao trabalho: a pé pela Consolação, ônibus pela Paulista, a pé até o metrô Paraíso,
         * metrô até a Sé (sem sinal), a pé e algumas horas parado.
         */
        fun commute(startMillis: Long, day: Long, source: String = PointSource.DEMO, seed: Int = 7) =
            SyntheticDay(startMillis, day, source, seed = seed)
                .startAt(-23.552237, -46.658289)
                .walk(listOf(-23.552820 to -46.659075, -23.553366 to -46.660033, -23.554015 to -46.660896, -23.555628 to -46.662986, -23.556600 to -46.662050))
                .wait(4 * 60)
                .ride(
                    listOf(-23.5614 to -46.6559, -23.5646 to -46.6527, -23.5680 to -46.6488, -23.5714 to -46.6446),
                    cruise = 10.0, stopEvery = 450.0, dwellS = 35,
                )
                .walk(listOf(-23.5730 to -46.6432, -23.5752 to -46.6412))
                .underground(-23.5503, -46.6339, 9 * 60)
                .walk(listOf(-23.5494 to -46.6350, -23.5482 to -46.6364))
                .wait(3 * 3600)
                .points
    }
}
