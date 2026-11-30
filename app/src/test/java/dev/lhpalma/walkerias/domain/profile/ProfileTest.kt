package dev.lhpalma.walkerias.domain.profile

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.testutil.Track
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreaksTest {
    @Test fun semDias() = assertEquals(0 to 0, Streaks.of(emptyList(), 100))

    @Test fun sequenciaAteHojeOuOntemContaComoAtual() {
        val days = listOf(1L, 2, 3, 10, 11, 12, 13, 14)
        assertEquals(5 to 5, Streaks.of(days, 14))
        // ainda não gravou hoje: a sequência de ontem continua valendo
        assertEquals(5 to 5, Streaks.of(days, 15))
        // dois dias sem gravar: zerou, mas o recorde fica
        assertEquals(0 to 5, Streaks.of(days, 16))
    }

    @Test fun diasRepetidosNaoContamDuasVezes() = assertEquals(3 to 3, Streaks.of(listOf(5L, 5, 6, 7, 7), 7))
}

class AchievementsTest {
    private fun state(input: ProfileInput, id: String) = Achievements.evaluate(input).first { it.achievement.id == id }

    @Test fun idsSaoUnicos() {
        val ids = Achievements.ALL.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(34, ids.size)
    }

    @Test fun perfilVazioNaoDesbloqueiaNada() {
        assertTrue(Achievements.evaluate(ProfileInput()).none { it.done })
    }

    @Test fun distanciaComProgressoEmTexto() {
        val i = ProfileInput(walkKmTotal = 61.3, walkKmBestDay = 6.4)
        assertTrue(state(i, "walk_1").done)
        assertTrue(state(i, "walk_42").done)
        val ten = state(i, "walk_day_10")
        assertFalse(ten.done)
        assertEquals("6,4 / 10 km", ten.progress)
        assertEquals(0.64f, ten.fraction, 0.001f)
        assertEquals("61,3 / 1.000", state(i, "walk_1000").progress)
    }

    @Test fun cidadeEVizinhos() {
        val i = ProfileInput(districtsVisited = 48, city = Count(48, 96), neighbors = Count(7, 7))
        assertTrue(state(i, "city_half").done)
        assertFalse(state(i, "city_all").done)
        assertTrue(state(i, "district_neighbors").done)
        // bairro com um vizinho só não vale (seria fácil demais)
        assertFalse(state(ProfileInput(neighbors = Count(1, 1)), "district_neighbors").done)
        assertEquals("—", state(ProfileInput(), "city_all").progress)
    }

    @Test fun onibus() {
        val i = ProfileInput(busRideStops = 0, busStops = 3, busLines = 0)
        assertFalse(state(i, "bus_1").done) // só check-in não é andar de ônibus
        assertEquals("3 / 100", state(i, "bus_stops_100").progress)
        assertTrue(state(ProfileInput(busRideStops = 12, busStops = 12, busLines = 10), "bus_lines_10").done)
    }

    @Test fun segredoSoMostraADicaAteDesbloquear() {
        val locked = state(ProfileInput(), "secret_night")
        assertTrue(locked.secret)
        assertEquals("segredo", locked.progress)
        val open = state(ProfileInput(nightWalk = true), "secret_night")
        assertTrue(open.done)
        assertFalse(open.secret)
    }

    @Test fun linhas() {
        val i = ProfileInput(railStations = 3, railTransfer = true, bestLine = Count(6, 14), subwayLines = Count(2, 8))
        assertTrue(state(i, "rail_1").done)
        assertTrue(state(i, "rail_transfer").done)
        assertFalse(state(i, "rail_end_to_end").done)
        assertEquals("melhor: 6 / 14", state(i, "rail_line").progress)
        assertEquals("2 / 8", state(i, "rail_subway_all").progress)
        assertTrue(state(i.copy(bestLine = Count(14, 14)), "rail_line").done)
    }
}

class DayFactsCalcTest {
    private fun seg(t: Track, from: Long, to: Long, m: Double, mode: String = Modes.WALKING) =
        ActivitySegment(startMillis = from, endMillis = to, day = t.day, distanceMeters = m, mode = mode, source = PointSource.APP)

    @Test fun somaSoOQueFoiAPe() {
        val t = Track(startHour = 9).apply { at(); north(1000.0, steps = 10) }
        val s = listOf(
            seg(t, t.points.first().timestamp, t.points.last().timestamp, 1000.0),
            seg(t, t.now + 60_000, t.now + 600_000, 5000.0, Modes.BUS),
        )
        val f = DayFactsCalc.of(t.day, t.points, s, null, ZoneOffset.UTC)
        assertEquals(1000.0, f.walkM, 0.01)
        assertFalse(f.earlyWalk); assertFalse(f.nightWalk); assertFalse(f.loopWalk)
        assertEquals(0, f.railMaxStations)
    }

    @Test fun madrugadaEAntesDoSol() {
        val night = Track(startHour = 2).apply { at(); north(500.0, steps = 5) }
        val early = Track(startHour = 5).apply { at(); north(500.0, steps = 5) }
        fun facts(t: Track) = DayFactsCalc.of(t.day, t.points, listOf(seg(t, t.points.first().timestamp, t.now, 500.0)), null, ZoneOffset.UTC)
        assertTrue(facts(night).nightWalk); assertFalse(facts(night).earlyWalk)
        assertTrue(facts(early).earlyWalk); assertFalse(facts(early).nightWalk)
        // ir até a esquina às 3h não conta
        val short = Track(startHour = 3).apply { at(); north(100.0, steps = 2) }
        assertFalse(DayFactsCalc.of(short.day, short.points, listOf(seg(short, short.points.first().timestamp, short.now, 100.0)), null, ZoneOffset.UTC).nightWalk)
    }

    @Test fun circuitoTerminaOndeComecou() {
        val t = Track().apply { at(); north(1600.0, steps = 16); north(-1600.0, steps = 16) }
        val f = DayFactsCalc.of(t.day, t.points, listOf(seg(t, t.points.first().timestamp, t.now, 3200.0)), null, ZoneOffset.UTC)
        assertTrue(f.loopWalk)
        val oneWay = Track().apply { at(); north(3200.0, steps = 32) }
        assertFalse(DayFactsCalc.of(oneWay.day, oneWay.points, listOf(seg(oneWay, oneWay.points.first().timestamp, oneWay.now, 3200.0)), null, ZoneOffset.UTC).loopWalk)
    }
}
