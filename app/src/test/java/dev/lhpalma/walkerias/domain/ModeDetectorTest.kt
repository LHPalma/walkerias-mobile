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

class ModeDetectorEdgeTest {
    private val start = 1_780_000_000_000L
    private val day = 20_600L

    @Test
    fun semPontosOuUmSo() {
        assertTrue(ModeDetector.detect(emptyList()).isEmpty())
        val um = SyntheticDay(start, day).startAt(-23.56, -46.65).points
        assertTrue(ModeDetector.detect(um).isEmpty())
    }

    @Test
    fun corridaSemSensores() {
        val pts = SyntheticDay(start, day).startAt(-23.5646, -46.6527)
            .walk(listOf(-23.5566 to -46.6620, -23.5522 to -46.6583), speed = 3.3).points
        assertEquals(listOf(Modes.RUNNING), ModeDetector.detect(pts).map { it.mode }.distinct())
    }

    @Test
    fun tunelCurtoNoCarroNaoViraMetro() {
        val pts = SyntheticDay(start, day).startAt(-23.5566, -46.6620)
            .ride(listOf(-23.5714 to -46.6446), cruise = 14.0, stopEvery = 3_000.0, dwellS = 10)
            .underground(-23.5750, -46.6400, 200)
            .ride(listOf(-23.6000 to -46.6200), cruise = 14.0, stopEvery = 3_000.0, dwellS = 10)
            .points
        val modes = ModeDetector.detect(pts).map { it.mode }.distinct()
        assertEquals(listOf(Modes.VEHICLE), modes)
    }

    @Test
    fun paradaLongaSeparaViagens() {
        val pts = SyntheticDay(start, day).startAt(-23.5646, -46.6527)
            .walk(listOf(-23.5600 to -46.6575))
            .wait(40 * 60)
            .walk(listOf(-23.5566 to -46.6620))
            .points
        val segs = ModeDetector.detect(pts)
        assertEquals(2, segs.size)
        assertTrue(segs[1].startMillis - segs[0].endMillis >= 39 * 60_000L)
    }

    @Test
    fun trechosOrdenadosSemSobreposicaoEConfiancaValida() {
        repeat(30) { seed ->
            val pts = SyntheticDay.commute(start, day, seed = seed)
            val segs = ModeDetector.detect(pts)
            segs.zipWithNext().forEach { (a, b) -> assertTrue("seed $seed", a.endMillis <= b.startMillis) }
            segs.forEach {
                assertTrue(it.confidence in 0f..1f)
                assertTrue(it.startMillis >= pts.first().timestamp && it.endMillis <= pts.last().timestamp)
                assertTrue(it.distanceMeters > 0)
            }
        }
    }

    @Test
    fun deterministico() {
        val pts = SyntheticDay.commute(start, day, seed = 3)
        assertEquals(ModeDetector.detect(pts), ModeDetector.detect(pts))
    }

    @Test
    fun distanciaAPeBateComOCalculoDoDia() {
        val pts = SyntheticDay(start, day, sampleSeconds = 60).startAt(-23.5646, -46.6527)
            .walk(listOf(-23.5600 to -46.6575, -23.5566 to -46.6620)).points
        val detected = ModeDetector.detect(pts).sumOf { it.distanceMeters }
        val stats = StatsCalculator.compute(pts).distanceMeters
        assertEquals(stats, detected, stats * 0.05)
    }

    @Test
    fun sensorDeCorridaVenceAVelocidade() {
        val pts = SyntheticDay(start, day).startAt(-23.5646, -46.6527)
            .walk(listOf(-23.5566 to -46.6620), speed = 2.0).points
        val hints = HintTimeline(listOf(MotionHint(start, Motion.RUNNING, true)))
        assertEquals(listOf(Modes.RUNNING), ModeDetector.detect(pts, hints).map { it.mode })
    }
}

class ReconcileTest {
    private fun manual(start: Long, end: Long) =
        ActivitySegment(id = 1, startMillis = start, endMillis = end, day = 1, distanceMeters = 1_000.0, mode = Modes.BUS, source = "app", manual = true)

    @Test
    fun semCorrecoesEntraTudoMenosOsCurtos() {
        val d = listOf(DetectedSegment(0, 120_000, 300.0, Modes.WALKING, 0.9f), DetectedSegment(120_000, 150_000, 50.0, Modes.WALKING, 0.9f))
        val (updates, inserts) = ModeRepository.reconcile(d, emptyList())
        assertTrue(updates.isEmpty())
        assertEquals(1, inserts.size)
    }

    @Test
    fun sobreposicaoPequenaApara() {
        // Detectado 0–10 min; corrigido 9–30 min: sobrepõe 1 min, o detectado vira 0–9 min.
        val d = listOf(DetectedSegment(0, 600_000, 1_000.0, Modes.WALKING, 0.9f))
        val (updates, inserts) = ModeRepository.reconcile(d, listOf(manual(540_000, 1_800_000)))
        assertTrue(updates.isEmpty())
        assertEquals(540_000L, inserts.single().endMillis)
        assertEquals(900.0, inserts.single().distanceMeters, 1e-9)
    }

    @Test
    fun correcaoAcompanhaOTrechoQueCresceu() {
        // Ao vivo: corrigiu às 10:05 um ônibus que começou 09:50; às 10:30 o trecho detectado é maior.
        val d = listOf(DetectedSegment(0, 2_400_000, 6_000.0, Modes.VEHICLE, 0.6f))
        val (updates, inserts) = ModeRepository.reconcile(d, listOf(manual(0, 900_000)))
        assertTrue(inserts.isEmpty())
        assertEquals(Modes.BUS, updates.single().mode)
        assertEquals(2_400_000L, updates.single().endMillis)
        assertEquals(6_000.0, updates.single().distanceMeters, 0.0)
    }
}
