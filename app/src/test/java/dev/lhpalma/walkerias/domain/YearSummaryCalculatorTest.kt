package dev.lhpalma.walkerias.domain

import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.testutil.Track
import dev.lhpalma.walkerias.testutil.segment
import dev.lhpalma.walkerias.testutil.visit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class YearSummaryCalculatorTest {
    private val mar10 = LocalDate.of(2026, 3, 10)

    @Test
    fun distanciaDoGooglePrevaleceNoDia() {
        val pts = Track(mar10, PointSource.GOOGLE).at().north(1_000.0, 2).points
        val km = YearSummaryCalculator.dayDistances(pts, listOf(segment(mar10, 3_500.0)))
        assertEquals(3_500.0, km[mar10]!!, 0.0)
    }

    @Test
    fun trechosDetectadosPeloAppNaoSubstituemOsPontos() {
        val pts = Track(mar10).at().north(1_000.0, 10).points
        val km = YearSummaryCalculator.dayDistances(pts, listOf(segment(mar10, 9_999.0, source = PointSource.APP)))
        assertEquals(1_000.0, km[mar10]!!, 1.0)
    }

    @Test
    fun diaSoComTrechos() {
        val km = YearSummaryCalculator.dayDistances(emptyList(), listOf(segment(mar10, 800.0), segment(mar10, 200.0)))
        assertEquals(1_000.0, km[mar10]!!, 0.0)
    }

    @Test
    fun anoVazioMantemAnoAnterior() {
        val s = YearSummaryCalculator.compute(2026, emptyList(), emptyList(), emptyList(), 12_000.0)
        assertEquals(0.0, s.totalMeters, 0.0)
        assertEquals(12_000.0, s.previousYearMeters!!, 0.0)
        assertNull(s.topDay)
    }

    @Test
    fun totaisMesesRecordeESequencia() {
        val days = listOf(
            LocalDate.of(2026, 1, 5) to 1_000.0,
            LocalDate.of(2026, 1, 6) to 2_000.0,
            LocalDate.of(2026, 1, 7) to 500.0,
            LocalDate.of(2026, 2, 1) to 4_000.0,
        )
        val segs = days.map { (d, m) -> segment(d, m) }
        val pts = days.flatMap { (d, _) -> Track(d, PointSource.GOOGLE).at().points }
        val s = YearSummaryCalculator.compute(2026, pts, segs, emptyList(), null)
        assertEquals(7_500.0, s.totalMeters, 0.0)
        assertEquals(3_500.0, s.monthMeters[0], 0.0)
        assertEquals(4_000.0, s.monthMeters[1], 0.0)
        assertEquals(LocalDate.of(2026, 2, 1), s.topDay!!.first)
        assertEquals(4, s.days)
        assertEquals(3, s.streak)
    }

    @Test
    fun modosJuntamRotulosEIgnoramPouco() {
        val segs = listOf(
            segment(mar10, 1_000.0, "WALKING"),
            segment(mar10, 700.0, "ON_FOOT"),
            segment(mar10, 5_000.0, "IN_BUS"),
            segment(mar10, 300.0, "CYCLING"),
        )
        val s = YearSummaryCalculator.compute(2026, emptyList(), segs, emptyList(), null)
        assertEquals(listOf("ÔNIBUS" to 5_000.0, "A PÉ" to 1_700.0), s.modes)
    }

    @Test
    fun rotulosDosModos() {
        assertEquals("METRÔ", YearSummaryCalculator.modeLabel(Modes.SUBWAY))
        assertEquals("VEÍCULO", YearSummaryCalculator.modeLabel(Modes.VEHICLE))
        assertEquals("CARRO", YearSummaryCalculator.modeLabel(Modes.CAR))
        assertEquals("OUTRO", YearSummaryCalculator.modeLabel("TELEPORTE"))
        // Toda opção da correção manual tem um rótulo de verdade.
        Modes.CHOICES.forEach { assertTrue(it, YearSummaryCalculator.modeLabel(it) != "OUTRO") }
    }

    @Test
    fun lugaresAgrupamVisitasPertoECasaVemDoTipo() {
        val casa = Track.BASE_LAT to Track.BASE_LON
        val pertoDeCasa = (Track.BASE_LAT + 80 / Track.METERS_PER_DEG_LAT) to Track.BASE_LON
        val trabalho = -23.5503 to -46.6339
        val visits = listOf(
            visit(mar10, casa.first, casa.second, 10.0, "INFERRED_HOME"),
            visit(mar10.plusDays(1), pertoDeCasa.first, pertoDeCasa.second, 9.0, "INFERRED_HOME"),
            visit(mar10, trabalho.first, trabalho.second, 8.0, "INFERRED_WORK"),
        )
        val s = YearSummaryCalculator.compute(2026, emptyList(), emptyList(), visits, null)
        assertEquals(2, s.places.size)
        assertEquals("HOME", s.places[0].kind)
        assertEquals(19.0, s.places[0].hours, 1e-9)
        assertEquals(2, s.places[0].days)
        assertEquals("WORK", s.places[1].kind)
        // O mais longe de casa é o trabalho.
        assertEquals(trabalho.first, s.farthest!!.lat, 1e-9)
    }
}
