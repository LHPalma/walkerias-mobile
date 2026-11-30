package dev.lhpalma.walkerias.domain

import dev.lhpalma.walkerias.testutil.Track
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsCalculatorTest {

    @Test
    fun haversineUmGrauDeLatitude() {
        assertEquals(111_194.9, StatsCalculator.haversine(0.0, 0.0, 1.0, 0.0), 0.1)
    }

    @Test
    fun haversineSimetricoEZero() {
        val a = StatsCalculator.haversine(-23.5614, -46.6559, -23.5503, -46.6339)
        val b = StatsCalculator.haversine(-23.5503, -46.6339, -23.5614, -46.6559)
        assertEquals(a, b, 1e-9)
        assertEquals(0.0, StatsCalculator.haversine(-23.5, -46.6, -23.5, -46.6), 0.0)
        // MASP → Sé: uns 2,6 km em linha reta.
        assertTrue("$a", a in 2_400.0..2_700.0)
    }

    @Test
    fun diaVazio() {
        assertEquals(DayStats.EMPTY, StatsCalculator.compute(emptyList()))
    }

    @Test
    fun caminhadaEmLinhaReta() {
        val track = Track().at().north(840.0, steps = 10)
        val stats = StatsCalculator.compute(track.points)
        assertEquals(840.0, stats.distanceMeters, 1.0)
        assertEquals(10 * 60_000L, stats.movingMillis)
        assertTrue(stats.stops.isEmpty())
    }

    @Test
    fun gpsTremendoParadoNaoSomaDistancia() {
        val stats = StatsCalculator.compute(Track().at().stay(20).points)
        assertEquals(0.0, stats.distanceMeters, 0.0)
        assertEquals(0L, stats.movingMillis)
        assertEquals(1, stats.stops.size)
        assertEquals(20 * 60_000L, stats.stops[0].durationMillis)
    }

    @Test
    fun paradaNoMeioDaCaminhada() {
        val track = Track().at().north(500.0, 6).stay(15).north(500.0, 6)
        val stats = StatsCalculator.compute(track.points)
        assertEquals(1, stats.stops.size)
        // A borda da parada perde os ~3 m do tremor do GPS.
        assertEquals(1_000.0, stats.distanceMeters, 5.0)
    }

    @Test
    fun paradaCurtaNaoContaComoParada() {
        val stats = StatsCalculator.compute(Track().at().north(300.0, 3).stay(9).north(300.0, 3).points)
        assertTrue(stats.stops.isEmpty())
    }

    @Test
    fun leiturasImprecisasSaoDescartadas() {
        val track = Track().at().north(200.0, 2)
        val ruim = Track().apply { north(5_000.0, 1, accuracy = 300f) }.points
        val stats = StatsCalculator.compute(track.points + ruim)
        assertEquals(track.points.size, stats.path.size)
        assertEquals(200.0, stats.distanceMeters, 1.0)
    }

    @Test
    fun ordemDosPontosNaoImporta() {
        val pts = Track().at().north(600.0, 6).stay(12).north(300.0, 3).points
        assertEquals(StatsCalculator.compute(pts), StatsCalculator.compute(pts.shuffled(Random(1))))
    }

    @Test
    fun buracoLongoSomaDistanciaMasNaoTempo() {
        val track = Track().at().north(100.0, 1).skip(30).north(1_000.0, 1)
        val stats = StatsCalculator.compute(track.points)
        assertEquals(1_100.0, stats.distanceMeters, 1.0)
        // Só o primeiro minuto conta; o trecho de 31 min tem buraco maior que 5 min.
        assertEquals(60_000L, stats.movingMillis)
    }
}

class FormatTest {
    @Test
    fun quilometrosComVirgula() {
        assertEquals("1,2", Format.km(1_234.0))
        assertEquals("0,0", Format.km(0.0))
        assertEquals("12,5", Format.km(12_460.0))
    }

    @Test
    fun duracao() {
        assertEquals("0 min", Format.duration(0))
        assertEquals("9 min", Format.duration(9 * 60_000L + 59_000))
        assertEquals("1h05", Format.duration(65 * 60_000L))
        assertEquals("12h00", Format.duration(12 * 3_600_000L))
    }
}
