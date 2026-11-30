package dev.lhpalma.walkerias.data.bus

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.domain.bus.BusCandidate
import dev.lhpalma.walkerias.domain.bus.BusNetwork
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Os pacotes embutidos (SPTrans e linhas metropolitanas da ARTESP) abrem e são coerentes. */
@RunWith(AndroidJUnit4::class)
class BusCodecTest {
    private val net by lazy { BusCodec.decode(File("src/main/assets/bus/sao-paulo.json").readText()) }
    private val metro by lazy { BusCodec.decode(File("src/main/assets/bus/artesp-rmsp.json").readText()) }

    @Test fun abreOPacoteDeSaoPaulo() {
        assertEquals("São Paulo", net.city)
        assertTrue(net.stops.size > 20_000)
        assertTrue(net.patterns.size > 2_000)
        for (p in net.patterns) {
            assertEquals(p.stops.size, p.k.size)
            assertTrue(p.k.toList().zipWithNext().all { (a, b) -> b >= a })
            assertTrue(p.k.last() < p.lat.size)
        }
    }

    @Test fun abreAsLinhasMetropolitanas() {
        assertTrue(metro.source.startsWith("ARTESP"))
        assertTrue(metro.lines.size > 400)
        for (p in metro.patterns) {
            assertTrue(p.id.startsWith("artesp:"))
            assertEquals(p.stops.size, p.k.size)
            assertTrue(p.k.toList().zipWithNext().all { (a, b) -> b >= a })
            assertTrue(p.k.last() < p.lat.size)
        }
        assertTrue(metro.stops.all { it.id.startsWith("artesp:") })
        // a 494 (São Caetano – Terminal Sacomã), que não está no OSM, com nome legível
        val l494 = metro.patterns.filter { it.code == "494" }
        assertEquals(2, l494.size)
        assertEquals("São Caetano do Sul (Terminal Rodoviário Nicolau Delic) - São Paulo (Terminal Sacomã)", l494.first().name)
    }

    @Test fun linhasMetropolitanasEntramNoPacoteDeSaoPaulo() {
        val merged = BusNetwork.merge(net, listOf(BusRepository.metroCredit(metro) to metro))!!
        assertTrue(merged.lines.containsKey("494"))
        assertEquals(net.patterns.size + metro.patterns.size, merged.patterns.size)
        // pontos que as duas redes têm (terminais, corredores) viram um só
        assertTrue(merged.stops.size < net.stops.size + metro.stops.size)
        assertTrue(merged.credits.single().startsWith("Linhas metropolitanas: ${metro.lines.size} linhas ARTESP"))
    }

    @Test fun pontosPertoDoTrechoDaLinha() {
        val p = net.patterns.first { it.code.startsWith("875A") }
        val (la, lo) = p.slice(net, 0, p.hops)
        assertTrue(la.size >= p.stops.size)
        assertEquals(net.stops[p.stops.first()].lat, la.first(), 1e-9)
        assertEquals(net.stops[p.stops.last()].lon, lo.last(), 1e-9)
    }

    @Test fun polylineECandidatasIdaEVolta() {
        val (la, lo) = BusCodec.decodePolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        assertEquals(listOf(38.5, 40.7, 43.252), la.toList())
        assertEquals(listOf(-120.2, -120.95, -126.453), lo.toList())
        val c = listOf(BusCandidate(net.patternIndex.getValue(net.patterns[3].id), 1, 4, 0.913))
        assertEquals(c, BusCodec.decodeCandidates(net, BusCodec.encodeCandidates(net, c)))
    }
}
