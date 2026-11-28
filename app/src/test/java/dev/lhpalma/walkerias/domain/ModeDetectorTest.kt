package dev.lhpalma.walkerias.domain

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.ModeRepository
import dev.lhpalma.walkerias.location.SyntheticDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeDetectorTest {
    private val start = 1_780_000_000_000L
    private val day = 20_600L

    private fun modes(segs: List<DetectedSegment>) =
        segs.map { it.mode }.fold(listOf<String>()) { acc, m -> if (acc.lastOrNull() == m) acc else acc + m }

    private fun dump(segs: List<DetectedSegment>) = segs.joinToString("\n") {
        "%s %5.0fm %4.1fmin conf=%.2f".format(it.mode, it.distanceMeters, (it.endMillis - it.startMillis) / 60000.0, it.confidence)
    }

    @Test
    fun commuteSemSensores() {
        repeat(20) { seed ->
            val segs = ModeDetector.detect(SyntheticDay.commute(start, day, seed = seed))
            assertEquals(
                "seed $seed\n${dump(segs)}",
                listOf(Modes.WALKING, Modes.VEHICLE, Modes.WALKING, Modes.SUBWAY, Modes.WALKING),
                modes(segs),
            )
        }
    }

    @Test
    fun distanciaDoOnibusPareceReal() {
        val segs = ModeDetector.detect(SyntheticDay.commute(start, day))
        val bus = segs.first { it.mode == Modes.VEHICLE }
        // Paulista, da Consolação ao Paraíso: ~2,4 km.
        assertTrue(dump(segs), bus.distanceMeters in 2_250.0..2_600.0)
    }

    @Test
    fun caminhadaPura() {
        val pts = SyntheticDay(start, day, sampleSeconds = 60).startAt(-23.5646, -46.6527)
            .walk(listOf(-23.5600 to -46.6575, -23.5566 to -46.6620, -23.5522 to -46.6583))
            .points
        val segs = ModeDetector.detect(pts)
        assertEquals(dump(segs), listOf(Modes.WALKING), modes(segs))
    }

    @Test
    fun transitoParadoComSensorDeVeiculo() {
        // Ônibus no trânsito: 3 m/s com paradas de 2 min. Sem sensores parece a pé em parte.
        val sim = SyntheticDay(start, day).startAt(-23.5566, -46.6620)
        val pts = sim.ride(listOf(-23.5714 to -46.6446), cruise = 3.2, stopEvery = 250.0, dwellS = 120).points
        val hints = HintTimeline(listOf(MotionHint(start, Motion.VEHICLE, true)))
        val segs = ModeDetector.detect(pts, hints)
        assertEquals(dump(segs), listOf(Modes.VEHICLE), modes(segs))
    }

    @Test
    fun bicicletaPeloSensor() {
        val pts = SyntheticDay(start, day).startAt(-23.5566, -46.6620)
            .ride(listOf(-23.5714 to -46.6446), cruise = 5.0, stopEvery = 800.0, dwellS = 20).points
        val hints = HintTimeline(listOf(MotionHint(start, Motion.BICYCLE, true)))
        assertEquals(listOf(Modes.CYCLING), modes(ModeDetector.detect(pts, hints)))
    }

    @Test
    fun hintTimelineFecharEAbrir() {
        val h = HintTimeline(
            listOf(
                MotionHint(0, Motion.WALKING, true),
                MotionHint(100, Motion.WALKING, false),
                MotionHint(100, Motion.VEHICLE, true),
            )
        )
        assertEquals(0.5, h.share(50, 150, Motion.WALKING), 1e-9)
        assertEquals(0.5, h.share(50, 150, Motion.VEHICLE), 1e-9)
        assertEquals(Motion.VEHICLE, h.dominant(100, 400))
    }

    @Test
    fun correcaoManualSobrevive() {
        val manual = ActivitySegment(id = 9, startMillis = 1_000, endMillis = 600_000, day = day, distanceMeters = 900.0, mode = Modes.BUS, source = "app", manual = true)
        val detected = listOf(
            DetectedSegment(0, 900_000, 1_500.0, Modes.VEHICLE, 0.6f),
            DetectedSegment(900_000, 1_400_000, 400.0, Modes.WALKING, 0.9f),
        )
        val (updates, inserts) = ModeRepository.reconcile(detected, listOf(manual))
        assertEquals(1, updates.size)
        assertEquals(Modes.BUS, updates[0].mode)
        assertEquals(900_000L, updates[0].endMillis)
        assertEquals(listOf(Modes.WALKING), inserts.map { it.mode })
    }
}
