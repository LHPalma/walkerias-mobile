package dev.lhpalma.walkerias.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HeadingTest {
    @Test
    fun caminhoCurtoPassandoPeloNorte() {
        assertEquals(2.0, shortest(359.0, 1.0), 1e-9)
        assertEquals(-2.0, shortest(1.0, 359.0), 1e-9)
        assertEquals(-90.0, shortest(90.0, 0.0), 1e-9)
    }

    @Test
    fun normalizaPara0a360() {
        assertEquals(339.0, norm(-21.0), 1e-9)
        assertEquals(10.0, norm(370.0), 1e-9)
    }
}
