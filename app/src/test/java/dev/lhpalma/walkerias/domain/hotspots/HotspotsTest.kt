package dev.lhpalma.walkerias.domain.hotspots

import dev.lhpalma.walkerias.domain.regions.Geo
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckInTest {
    private val masp = Hotspot("w1", "MASP", HotspotKind.MUSEU, -23.5614, -46.6559, wikidata = "Q82941")
    private val parque = masp.copy(id = "r2", name = "Parque", kind = HotspotKind.PARQUE, radiusM = 400)
    private fun north(m: Double) = masp.lat + m / Geo.M_PER_DEG_LAT
    private val zone = ZoneId.of("America/Sao_Paulo")
    private fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 11, day, hour, 0).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun pertoFaz() {
        assertEquals(CheckInResult.Done, CheckIn.decide(masp, north(40.0), masp.lon, 10f, at(28, 10), null))
    }

    @Test
    fun longeDizADistancia() {
        val r = CheckIn.decide(masp, north(320.0), masp.lon, 10f, at(28, 10), null)
        assertTrue(r is CheckInResult.TooFar)
        assertEquals(320, (r as CheckInResult.TooFar).distM, 2)
        assertEquals(60, r.reachM)
    }

    @Test
    fun areaGrandeValeEmQualquerParte() {
        assertEquals(CheckInResult.Done, CheckIn.decide(parque, north(420.0), masp.lon, 10f, at(28, 10), null))
        assertTrue(CheckIn.decide(parque, north(460.0), masp.lon, 10f, at(28, 10), null) is CheckInResult.TooFar)
    }

    @Test
    fun gpsRuimNaoVale() {
        assertTrue(CheckIn.decide(masp, masp.lat, masp.lon, 90f, at(28, 10), null) is CheckInResult.BadFix)
    }

    @Test
    fun umPorDia() {
        assertTrue(HotspotRules.sameDay(at(28, 1), at(28, 23), zone))
        assertTrue(!HotspotRules.sameDay(at(28, 23), at(29, 1), zone))
    }

    @Test
    fun resumoContaLugaresECheckIns() {
        val s = HotspotsSummary.of(listOf(masp, parque), { 7L }, mapOf("w1" to (3 to at(28, 10))))
        assertEquals(1, s.visitedPlaces)
        assertEquals(2, s.total)
        assertEquals(3, s.checkIns)
        assertTrue(s.views.first { it.hotspot.id == "w1" }.checked)
        assertTrue(masp.major && !parque.copy(wikidata = null).major)
    }
}

private fun assertEquals(expected: Int, actual: Int, tol: Int) =
    assertTrue("esperado $expected±$tol, veio $actual", abs(expected - actual) <= tol)
