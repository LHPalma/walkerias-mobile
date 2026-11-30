package dev.lhpalma.walkerias.diag

import org.junit.Assert.assertEquals
import org.junit.Test

class HealthRulesTest {
    private fun st(enabled: Boolean = true, running: Boolean = true, gps: Boolean = true, moving: Boolean = false, ago: Long? = 1, interval: Int = 10) =
        HealthRules.state(enabled, running, gps, moving, ago, interval)

    @Test
    fun estados() {
        assertEquals(HealthState.OFF, st(enabled = false, running = false))
        assertEquals(HealthState.STOPPED, st(running = false))
        assertEquals(HealthState.NO_GPS, st(gps = false))
        assertEquals(HealthState.OK, st(ago = 10))
        assertEquals(HealthState.STALE, st(ago = 11))
        // "só em movimento": parado não gera ponto, então não é sem pontos
        assertEquals(HealthState.OK, st(moving = true, ago = 60))
        // intervalo de 5 min: só fica sem pontos depois de 25 min
        assertEquals(HealthState.OK, st(ago = 20, interval = 300))
        assertEquals(HealthState.STALE, st(ago = 26, interval = 300))
    }
}
