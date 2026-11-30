package dev.lhpalma.walkerias.domain.streets

import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.testutil.Track
import dev.lhpalma.walkerias.testutil.squareDistrict
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ruas sintéticas em metros a partir do MASP. */
private object M {
    val lat0 = Track.BASE_LAT; val lon0 = Track.BASE_LON
    fun lat(northM: Double) = lat0 + northM / Geo.M_PER_DEG_LAT
    fun lon(eastM: Double) = lon0 + eastM / Geo.M_PER_DEG_LON
    /** Trecho de (e1, n1) a (e2, n2), em metros. */
    fun way(e1: Double, n1: Double, e2: Double, n2: Double) =
        StreetWay(doubleArrayOf(lat(n1), lat(n2)), doubleArrayOf(lon(e1), lon(e2)))
    fun street(name: String, vararg ways: StreetWay): Street {
        val (la, lo) = StreetSampler.samples(ways.toList(), null)
        return Street(name, ways.toList(), la, lo)
    }
    /** Caminho de (e1, n1) a (e2, n2) com um ponto a cada 10 m. */
    fun walk(e1: Double, n1: Double, e2: Double, n2: Double): Pair<DoubleArray, DoubleArray> {
        val d = hypot(e2 - e1, n2 - n1); val n = (d / 10).toInt()
        return DoubleArray(n + 1) { lat(n1 + (n2 - n1) * it / n) } to DoubleArray(n + 1) { lon(e1 + (e2 - e1) * it / n) }
    }
}

class StreetSamplerTest {
    @Test
    fun amostraACada10Metros() {
        val st = M.street("Rua A", M.way(0.0, 0.0, 100.0, 0.0))
        assertEquals(11, st.samples)
        assertEquals(110.0, st.lengthM, 0.1)
    }

    @Test
    fun continuaContandoEntreOsPontosDoTrecho() {
        // 15 m + 15 m: amostras em 0, 10, 20 e 30 (sem recomeçar no meio)
        val w = StreetWay(doubleArrayOf(M.lat(0.0), M.lat(0.0), M.lat(0.0)), doubleArrayOf(M.lon(0.0), M.lon(15.0), M.lon(30.0)))
        assertEquals(4, M.street("Rua B", w).samples)
    }

    @Test
    fun duasPistasDaMesmaAvenidaViramUma() {
        val ida = M.way(0.0, 0.0, 300.0, 0.0)
        val volta = M.way(300.0, 20.0, 0.0, 20.0) // pista paralela a 20 m
        val st = M.street("Avenida C", ida, volta)
        assertEquals(31, st.samples)
        // pistas a 60 m não são a mesma: contam as duas
        assertEquals(62, M.street("Avenida D", ida, M.way(300.0, 60.0, 0.0, 60.0)).samples)
    }

    @Test
    fun soContaDentroDoBairro() {
        // bairro de 200 m com o canto em (0,0); rua de -100 a 300 m
        val d = squareDistrict(1, "B", M.lat(-50.0), M.lon(0.0), 200.0)
        val (la, _) = StreetSampler.samples(listOf(M.way(-100.0, 0.0, 300.0, 0.0)), d)
        assertTrue(la.size in 19..21)
    }
}

class StreetMatcherTest {
    private val set = StreetSet(1, listOf(
        M.street("Rua Andada", M.way(0.0, 0.0, 400.0, 0.0)),
        M.street("Rua Paralela", M.way(0.0, 100.0, 400.0, 100.0)),
        M.street("Rua Cruzada", M.way(200.0, -200.0, 200.0, 200.0)),
    ))

    @Test
    fun andarPelaRuaDescobre() {
        val (la, lo) = M.walk(0.0, 8.0, 400.0, 8.0) // pela calçada, 8 m do eixo
        val hits = StreetMatcher.match(set, la, lo)
        val walked = hits[0]!!.cardinality()
        assertTrue(StreetRules.discovered(walked, set.streets[0].samples))
        assertFalse(1 in hits) // paralela a 100 m
        val cross = hits[2]?.cardinality() ?: 0
        assertTrue("cruzada marcou $cross", cross in 1..7) // só o cruzamento
        assertFalse(StreetRules.discovered(cross, set.streets[2].samples))
    }

    @Test
    fun metadeDaRuaNaoDescobre() {
        val (la, lo) = M.walk(0.0, 0.0, 200.0, 0.0)
        val walked = StreetMatcher.match(set, la, lo)[0]!!.cardinality()
        assertEquals(50, StreetRules.pct(walked, set.streets[0].samples), 8)
        assertFalse(StreetRules.discovered(walked, set.streets[0].samples))
    }

    @Test
    fun longeNaoMarcaNada() {
        val (la, lo) = M.walk(5000.0, 0.0, 5400.0, 0.0)
        assertTrue(StreetMatcher.match(set, la, lo).isEmpty())
    }

    @Test
    fun resumoContaPorBairro() {
        val (la, lo) = M.walk(0.0, 0.0, 400.0, 0.0)
        val hits = StreetMatcher.match(set, la, lo)
        val s = StreetsSummary.of(mapOf(1L to set), hits.mapKeys { (k, _) -> 1L to k })
        assertEquals(1 to 3, s.byDistrict[1L])
        assertEquals(1, s.discovered)
        assertEquals(1, s.inProgress) // a cruzada
    }
}

private fun assertEquals(expected: Int, actual: Int, tol: Int) =
    assertTrue("esperado $expected±$tol, veio $actual", abs(expected - actual) <= tol)
