package dev.lhpalma.walkerias.diag

import dev.lhpalma.walkerias.testutil.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsGapsTest {
    @Test
    fun buracoAndandoAparece() {
        // anda 200 m, some 12 min, reaparece 900 m adiante
        val t = Track().apply { at(); north(200.0, steps = 10, stepSeconds = 10); skip(12); north(900.0, steps = 1); north(100.0, steps = 5, stepSeconds = 10) }
        val gaps = GpsGaps.of(t.points)
        assertEquals(1, gaps.size)
        assertTrue(gaps[0].minutes in 12..13)
        assertEquals(900.0, gaps[0].distM, 20.0)
    }

    @Test
    fun paradoEmCasaNaoEBuraco() {
        val t = Track().apply { at(); skip(60); at() }
        assertTrue(GpsGaps.of(t.points).isEmpty())
    }
}
