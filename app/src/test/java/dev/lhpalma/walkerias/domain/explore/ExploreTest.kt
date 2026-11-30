package dev.lhpalma.walkerias.domain.explore

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.DistrictSet
import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.testutil.Track
import dev.lhpalma.walkerias.testutil.squareDistrict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExploreGridTest {
    @Test
    fun idIdaEVoltaComNegativos() {
        val id = ExploreGrid.id(-65_000, -129_000)
        assertEquals(-65_000, ExploreGrid.rowOf(id))
        assertEquals(-129_000, ExploreGrid.colOf(id))
    }

    @Test
    fun centroDoQuadradoCaiNele() {
        val id = ExploreGrid.of(Track.BASE_LAT, Track.BASE_LON)
        val r = ExploreGrid.rowOf(id); val c = ExploreGrid.colOf(id)
        assertEquals(id, ExploreGrid.of(ExploreGrid.centerLat(r), ExploreGrid.centerLon(c)))
    }

    @Test
    fun raioAbreSoQuadradosPerto() {
        val out = HashSet<Long>()
        ExploreGrid.around(Track.BASE_LAT, Track.BASE_LON, 30.0, out)
        assertTrue(out.size in 3..9)
        assertTrue(ExploreGrid.of(Track.BASE_LAT, Track.BASE_LON) in out)
        for (id in out) {
            val d = Geo.distM(Track.BASE_LAT, Track.BASE_LON, ExploreGrid.centerLat(ExploreGrid.rowOf(id)), ExploreGrid.centerLon(ExploreGrid.colOf(id)))
            assertTrue("quadrado a ${d}m", d < 30.0 + ExploreGrid.CELL_M)
        }
    }
}

class EnclosureTest {
    /** Contorno quadrado de [inner]×[inner] quadrados livres no meio, com um buraco opcional na borda. */
    private fun ring(inner: Int, gap: Boolean = false): Set<Long> {
        val s = HashSet<Long>()
        for (r in 0..inner + 1) for (c in 0..inner + 1) {
            if (r in 1..inner && c in 1..inner) continue
            s += ExploreGrid.id(r, c)
        }
        if (gap) s -= ExploreGrid.id(0, 1)
        return s
    }

    @Test
    fun voltaNoQuarteiraoAbreOMiolo() {
        val walked = ring(3)
        val miolo = Enclosure.fill(walked, walked)
        assertEquals(9, miolo.size)
        assertTrue(ExploreGrid.id(2, 2) in miolo)
    }

    @Test
    fun areaGrandeNaoAbre() {
        val walked = ring(5) // 25 quadrados > 14
        assertTrue(Enclosure.fill(walked, walked).isEmpty())
    }

    @Test
    fun contornoAbertoNaoAbre() {
        val walked = ring(3, gap = true)
        assertTrue(Enclosure.fill(walked, walked).isEmpty())
    }

    @Test
    fun semSementesNaoFazNada() {
        assertTrue(Enclosure.fill(ring(3), emptyList()).isEmpty())
    }
}

class ExploreEngineTest {
    private fun walk(): Track = Track().apply { at(); north(400.0, steps = 40, stepSeconds = 8) }
    private fun seg(t: Track, mode: String) =
        listOf(ActivitySegment(startMillis = t.points.first().timestamp, endMillis = t.now, day = t.day, distanceMeters = 400.0, mode = mode, source = PointSource.APP))

    @Test
    fun caminhadaAbreOCaminho() {
        val t = walk()
        val ex = ExploreEngine.day(t.points, seg(t, Modes.WALKING), vehiclesCount = false)
        // 400 m com faixa de ~60 m: entre 10 e 11 linhas de quadrados, 2-3 de largura
        assertTrue("abriu ${ex.cells.size}", ex.cells.size in 20..40)
        assertTrue(ExploreGrid.of(t.lat, t.lon) in ex.cells)
    }

    @Test
    fun onibusNaoAbreComChaveDesligada() {
        val t = walk()
        assertTrue(ExploreEngine.day(t.points, seg(t, Modes.BUS), vehiclesCount = false).cells.isEmpty())
        assertTrue(ExploreEngine.day(t.points, seg(t, Modes.BUS), vehiclesCount = true).cells.isNotEmpty())
    }

    @Test
    fun semTrechoNaoAbre() {
        val t = walk()
        assertTrue(ExploreEngine.day(t.points, emptyList(), vehiclesCount = true).cells.isEmpty())
    }

    @Test
    fun gpsRuimEIgnorado() {
        val t = Track().apply { at(accuracy = 80f); north(400.0, steps = 40, stepSeconds = 8, accuracy = 80f) }
        assertTrue(ExploreEngine.day(t.points, seg(t, Modes.WALKING), vehiclesCount = false).cells.isEmpty())
    }

    @Test
    fun paradaLongaViraParadaEAbre() {
        val t = Track().apply { at(); stay(15) }
        val ex = ExploreEngine.day(t.points, emptyList(), vehiclesCount = false)
        assertEquals(1, ex.stops.size)
        assertTrue(ex.cells.isNotEmpty())
    }
}

class VisitRulesTest {
    @Test
    fun niveisNasBordas() {
        assertEquals(DistrictLevel.RECONHECIDO, DistrictLevel.of(0))
        assertEquals(DistrictLevel.RECONHECIDO, DistrictLevel.of(24))
        assertEquals(DistrictLevel.MAPEADO, DistrictLevel.of(25))
        assertEquals(DistrictLevel.INFILTRADO, DistrictLevel.of(50))
        assertEquals(DistrictLevel.DOMINADO, DistrictLevel.of(99))
        assertEquals(DistrictLevel.LIBERADO, DistrictLevel.of(100))
        assertEquals(DistrictLevel.MAPEADO, DistrictLevel.next(10))
        assertNull(DistrictLevel.next(100))
    }

    @Test
    fun estados() {
        assertEquals(DistrictState.NOT_VISITED, VisitRules.state(false, false))
        assertEquals(DistrictState.PASSED, VisitRules.state(false, true))
        assertEquals(DistrictState.VISITED, VisitRules.state(true, true))
    }

    @Test
    fun doisPorCentoAPe() {
        val area = 1_000_000.0 // 625 quadrados → 2% = 12,5
        assertFalse(VisitRules.pathEnough(12, area))
        assertTrue(VisitRules.pathEnough(13, area))
    }

    @Test
    fun porcentagemArredondaSoNoFim() {
        val area = 1_000_000.0
        assertEquals(0, VisitRules.pct(0, area))
        assertEquals(99, VisitRules.pct(620, area)) // 99,2%
        assertEquals(100, VisitRules.pct(624, area)) // 99,8% arredonda: a borda nunca fecha exata
        assertEquals(100, VisitRules.pct(625, area))
    }
}

class ExploreSummaryTest {
    @Test
    fun resumoDaCidade() {
        val a = squareDistrict(1, "A", -23.56, -46.66, 800.0)
        val b = squareDistrict(2, "B", -23.56, -46.65, 800.0)
        val index = DistrictIndex(listOf(DistrictSet("Teste", 9, 9, listOf(a, b))))
        val s = ExploreSummary.of(index, mapOf(1L to (100 to 80)), mapOf(1L to (true to true), 2L to (false to true)), totalCells = 120)
        assertEquals("Teste", s.city)
        assertEquals(1, s.visited)
        assertEquals(2, s.total)
        assertEquals(DistrictState.PASSED, s.districts.first { it.district.id == 2L }.state)
        assertEquals(25, s.districts.first { it.district.id == 1L }.pct) // 100 de 400
        assertEquals(120 * 1600 / 1e6, s.freedKm2, 1e-9)
        assertEquals(12.5, s.cityPct, 0.2)
    }

    @Test
    fun semCidade() {
        assertEquals(0, ExploreSummary.of(DistrictIndex.EMPTY, emptyMap(), emptyMap(), 0).total)
    }
}
