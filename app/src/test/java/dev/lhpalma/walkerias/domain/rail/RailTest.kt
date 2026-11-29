package dev.lhpalma.walkerias.domain.rail

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.regions.Geo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rede de teste: linha A para leste (a0..a4, 1 km entre estações) e linha B para o norte
 * (b0, a2, b2, b3), cruzando na a2. A estação "c" fica a 300 m da a4 (passagem a pé).
 */
private object Net {
    const val LAT = -23.6; const val LON = -46.6
    fun lat(n: Double) = LAT + n / Geo.M_PER_DEG_LAT
    fun lon(e: Double) = LON + e / Geo.M_PER_DEG_LON
    fun st(id: String, e: Double, n: Double) = RailStation(id, id.uppercase(), lat(n), lon(e))
    fun hop(a: RailStation, b: RailStation) = RailHop(doubleArrayOf(a.lat, b.lat), doubleArrayOf(a.lon, b.lon))
    val a = (0..4).map { st("a$it", it * 1000.0, 0.0) }
    val b0 = st("b0", 2000.0, -1000.0); val b2 = st("b2", 2000.0, 1000.0); val b3 = st("b3", 2000.0, 2000.0)
    val c = st("c", 4300.0, 0.0); val c1 = st("c1", 4300.0, 1000.0)
    fun line(id: String, s: List<RailStation>) = RailLine(id, id, "Linha $id", id, "#FFFFFF", "subway", "TESTE", s.map { it.id }, s.zipWithNext { x, y -> hop(x, y) })
    val net = RailNetwork(
        (a + listOf(b0, b2, b3, c, c1)).associateBy { it.id },
        listOf(line("A", a), line("B", listOf(b0, a[2], b2, b3)), line("C", listOf(c, c1))),
    )
}

private fun pt(t: Long, lat: Double, lon: Double, acc: Float = 8f) = TrackPoint(timestamp = t, day = 1, lat = lat, lon = lon, accuracy = acc, speed = null, source = PointSource.APP)
private fun seg(start: Long, end: Long, mode: String) = ActivitySegment(startMillis = start, endMillis = end, day = 1, distanceMeters = 0.0, mode = mode, source = PointSource.APP)

class RailPathTest {
    @Test
    fun caminhoComBaldeacao() {
        val steps = Net.net.path("a0", "b3")!!
        val hops = steps.filter { it.hop >= 0 }.map { it.line to it.hop }
        assertEquals(listOf("A" to 0, "A" to 1, "B" to 1, "B" to 2), hops)
        assertTrue(steps.any { it.hop < 0 && it.from == "a2" })
    }

    @Test
    fun passagemAPe() {
        val steps = Net.net.path("a3", "c1")!!
        assertTrue(steps.any { it.hop < 0 && it.from == "a4" && it.to == "c" })
    }

    @Test
    fun mesmaEstacaoNaoEViagem() = assertNull(Net.net.path("a1", "a1"))
}

class RailTripsTest {
    private val m = 60_000L

    @Test
    fun metroNoTunelDeduzOCaminho() {
        // anda até a a0, some no túnel (sem GPS), reaparece na b3
        val pts = listOf(pt(0, Net.lat(30.0), Net.lon(20.0)), pt(40 * m, Net.lat(2010.0), Net.lon(1990.0)))
        val trips = Rail.trips(Net.net, pts, listOf(seg(1 * m, 39 * m, Modes.SUBWAY)))
        val t = trips.single()
        assertEquals("a0", t.board); assertEquals("b3", t.alight)
        assertEquals(setOf("a2"), t.transfers)
        assertEquals(setOf("a1", "b2"), t.passed)
        assertEquals(4, t.hops.size)
    }

    @Test
    fun tremNaSuperficieConfereOGps() {
        val pts = (0..40).map { i -> pt(i * m / 2, Net.lat(15.0), Net.lon(i * 100.0)) } // a0 → a4 em cima do trilho
        val t = Rail.trips(Net.net, pts, listOf(seg(0, 20 * m, Modes.TRAIN))).single()
        assertEquals("a0", t.board); assertEquals("a4", t.alight)
        assertEquals(setOf("a1", "a2", "a3"), t.passed)
    }

    @Test
    fun veiculoGenericoSoSeColadoNoTrilho() {
        val noTrilho = (0..40).map { i -> pt(i * m / 2, Net.lat(20.0), Net.lon(i * 100.0)) }
        assertEquals(1, Rail.trips(Net.net, noTrilho, listOf(seg(0, 20 * m, Modes.VEHICLE))).size)
        // avenida paralela a 150 m: começa e termina perto das estações, mas não é trem
        val avenida = (0..40).map { i -> pt(i * m / 2, Net.lat(150.0), Net.lon(i * 100.0)) }
        assertTrue(Rail.trips(Net.net, avenida, listOf(seg(0, 20 * m, Modes.VEHICLE))).isEmpty())
        // e carro/ônibus nunca contam
        assertTrue(Rail.trips(Net.net, noTrilho, listOf(seg(0, 20 * m, Modes.BUS))).isEmpty())
    }

    @Test
    fun longeDeEstacaoNaoConta() {
        val pts = listOf(pt(0, Net.lat(3000.0), Net.lon(-3000.0)), pt(30 * m, Net.lat(2010.0), Net.lon(1990.0)))
        assertTrue(Rail.trips(Net.net, pts, listOf(seg(1 * m, 29 * m, Modes.SUBWAY))).isEmpty())
    }

    @Test
    fun resumoContaEstacoesETrechos() {
        val t = Rail.trips(Net.net, listOf(pt(0, Net.lat(30.0), Net.lon(20.0)), pt(40 * m, Net.lat(2010.0), Net.lon(1990.0))), listOf(seg(1 * m, 39 * m, Modes.SUBWAY))).single()
        val states = (setOf(t.board, t.alight) + t.transfers).associateWith { StationState.VISITED } + t.passed.associateWith { StationState.PASSED }
        val s = RailSummary(Net.net, states, emptyMap(), t.hops)
        assertEquals(3, s.visited); assertEquals(2, s.passed); assertEquals(10, s.total)
        val b = Net.net.lines.first { it.id == "B" }
        assertEquals(listOf(3, 4, 2, 3), s.line(b).toList())
        assertEquals(0, s.completeLines)
    }
}
