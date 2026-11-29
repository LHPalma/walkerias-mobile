package dev.lhpalma.walkerias.ui

import dev.lhpalma.walkerias.domain.hotspots.CheckInResult
import org.junit.Assert.assertEquals
import org.junit.Test

class CheckInTextTest {
    @Test
    fun textos() {
        assertEquals("Check-in feito.", checkInText(CheckInResult.Done))
        assertEquals("Você está a 320 m. Chegue a 60 m do lugar.", checkInText(CheckInResult.TooFar(320, 60)))
        assertEquals("Você está a 1,5 km. Chegue a 60 m do lugar.", checkInText(CheckInResult.TooFar(1500, 60)))
        assertEquals("GPS impreciso agora (±85 m). Tente de novo em céu aberto.", checkInText(CheckInResult.BadFix(85)))
    }
}
