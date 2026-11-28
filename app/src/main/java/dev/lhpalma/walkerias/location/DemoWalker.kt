package dev.lhpalma.walkerias.location

import android.content.Context
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.ModeRepository
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.domain.StatsCalculator
import dev.lhpalma.walkerias.widget.WidgetUpdater
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random

/**
 * Modo de simulação: "anda" por uma rota de exemplo na Av. Paulista e na Rua da Consolação,
 * gravando pontos com origem "demo". Serve para testar o mapa e o widget sem sair de casa.
 *
 * Os pontos chegam em tempo real (um a cada [STEP_REAL_MS]), mas com horários simulados de
 * uma caminhada de verdade: ~1,4 m/s e duas paradas de 12 min. Assim distância, tempo em
 * movimento e paradas saem realistas. O último ponto cai no horário atual.
 */
object DemoWalker {
    private const val STEP_METERS = 20.0
    private const val WALK_SPEED = 1.4 // m/s
    private const val STOP_MILLIS = 12 * 60_000L
    private const val STEP_REAL_MS = 400L

    /** Rota de exemplo (lat, lon): Paulista sentido Consolação, depois subindo a Consolação. */
    private val ROUTE = listOf(
        -23.564648 to -46.652672, -23.564085 to -46.653416, -23.563653 to -46.653705,
        -23.563358 to -46.654065, -23.563358 to -46.654306, -23.562281 to -46.655379,
        -23.562069 to -46.655883, -23.561824 to -46.656173, -23.561352 to -46.656484,
        -23.561214 to -46.656838, -23.560948 to -46.657144, -23.560348 to -46.657594,
        -23.560186 to -46.657766, -23.559989 to -46.657954, -23.558401 to -46.659992,
        -23.558175 to -46.660261, -23.557494 to -46.660872, -23.557314 to -46.661258,
        -23.556828 to -46.661822, -23.556326 to -46.661993, -23.555962 to -46.662640,
        -23.555588 to -46.662862, -23.555628 to -46.662986, -23.554015 to -46.660896,
        -23.553366 to -46.660033, -23.552820 to -46.659075, -23.552653 to -46.659113,
        -23.552390 to -46.658560, -23.552237 to -46.658289,
    )

    /** Em que fração do caminho acontecem as paradas ("trabalho" e "faculdade"). */
    private val STOPS_AT = listOf(0.38, 0.70)

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _progress = MutableStateFlow(0f)
    val progress: StateFlow<Float> = _progress.asStateFlow()

    private var job: Job? = null

    private data class Step(val lat: Double, val lon: Double, val dtMillis: Long)

    fun start(context: Context) {
        if (_running.value) return
        val app = context.app
        _running.value = true
        _progress.value = 0f
        job = app.appScope.launch {
            try {
                val dao = app.database.trackDao()
                val today = LocalDate.now().toEpochDay()
                dao.deleteBySourceAndDay(PointSource.DEMO, today)
                app.database.timelineDao().deleteSegmentsOfDay(today, PointSource.DEMO)
                val steps = buildSteps()
                val total = steps.sumOf { it.dtMillis }
                var t = System.currentTimeMillis() - total
                steps.forEachIndexed { i, step ->
                    t += step.dtMillis
                    dao.insert(
                        TrackPoint(
                            timestamp = t, day = today,
                            lat = step.lat, lon = step.lon,
                            accuracy = 6f + Random.nextFloat() * 6f,
                            speed = if (step.dtMillis < 60_000) WALK_SPEED.toFloat() else 0f,
                            source = PointSource.DEMO,
                        )
                    )
                    _progress.value = (i + 1f) / steps.size
                    if (i % 15 == 0) WidgetUpdater.refreshNow(context)
                    delay(STEP_REAL_MS)
                }
            } finally {
                _running.value = false
                ModeRepository.detectDay(context, LocalDate.now().toEpochDay())
                WidgetUpdater.refreshNow(context)
            }
        }
    }

    /**
     * Debug: gera de uma vez uma caminhada completa num dia qualquer (ex.: ontem),
     * começando às 08:30. Substitui uma simulação anterior desse mesmo dia.
     */
    suspend fun generateDay(context: Context, date: LocalDate) {
        val day = date.toEpochDay()
        var t = date.atTime(8, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val points = buildSteps().map { step ->
            t += step.dtMillis
            TrackPoint(
                timestamp = t, day = day,
                lat = step.lat, lon = step.lon,
                accuracy = 6f + Random.nextFloat() * 6f,
                speed = if (step.dtMillis < 60_000) WALK_SPEED.toFloat() else 0f,
                source = PointSource.DEMO,
            )
        }
        replaceDay(context, day, points)
    }

    /**
     * Debug: um dia com vários meios de transporte (a pé, ônibus na Paulista, metrô sem sinal
     * do Paraíso à Sé, a pé) a partir das 07:40, para testar a detecção.
     */
    suspend fun generateCommuteDay(context: Context, date: LocalDate) {
        val day = date.toEpochDay()
        val start = date.atTime(7, 40).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        replaceDay(context, day, SyntheticDay.commute(start, day, seed = Random.nextInt()))
    }

    private suspend fun replaceDay(context: Context, day: Long, points: List<TrackPoint>) {
        val db = context.app.database
        db.trackDao().deleteBySourceAndDay(PointSource.DEMO, day)
        db.timelineDao().deleteSegmentsOfDay(day, PointSource.DEMO)
        db.trackDao().insertAll(points)
        ModeRepository.detectDay(context, day)
        WidgetUpdater.refreshNow(context)
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    suspend fun clear(context: Context) {
        stop()
        context.app.database.trackDao().deleteBySource(PointSource.DEMO)
        context.app.database.timelineDao().deleteSegmentsBySource(PointSource.DEMO)
        WidgetUpdater.refreshNow(context)
    }

    /** Divide a rota em passos de ~20 m e encaixa as paradas. */
    private fun buildSteps(): List<Step> {
        val dense = mutableListOf(ROUTE.first())
        for (i in 1 until ROUTE.size) {
            val (aLat, aLon) = ROUTE[i - 1]
            val (bLat, bLon) = ROUTE[i]
            val d = StatsCalculator.haversine(aLat, aLon, bLat, bLon)
            val n = maxOf(1, (d / STEP_METERS).toInt())
            for (k in 1..n) {
                val f = k.toDouble() / n
                dense += (aLat + (bLat - aLat) * f) to (aLon + (bLon - aLon) * f)
            }
        }
        val stepMillis = (STEP_METERS / WALK_SPEED * 1000).toLong()
        val stopIndexes = STOPS_AT.map { (it * dense.size).toInt() }.toSet()
        val steps = mutableListOf<Step>()
        dense.forEachIndexed { i, (lat, lon) ->
            steps += Step(jitter(lat), jitter(lon), if (i == 0) 0 else stepMillis)
            if (i in stopIndexes) {
                // Parada: alguns pontos no mesmo lugar, espalhados por 12 minutos.
                val n = 6
                repeat(n) { steps += Step(jitter(lat, 0.00005), jitter(lon, 0.00005), STOP_MILLIS / n) }
            }
        }
        return steps
    }

    private fun jitter(v: Double, amount: Double = 0.00002) = v + (Random.nextDouble() - 0.5) * amount
}
