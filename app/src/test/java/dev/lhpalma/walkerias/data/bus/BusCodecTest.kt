package dev.lhpalma.walkerias.data.bus

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.domain.bus.BusCandidate
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** O pacote embutido de São Paulo abre e é coerente. */
@RunWith(AndroidJUnit4::class)
class BusCodecTest {
    private val net by lazy { BusCodec.decode(File("src/main/assets/bus/sao-paulo.json").readText()) }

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
