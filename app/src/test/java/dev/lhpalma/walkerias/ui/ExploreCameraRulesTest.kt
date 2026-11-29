package dev.lhpalma.walkerias.ui

import dev.lhpalma.walkerias.data.MapMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Regras de câmera dos mapas do Explorar, as mesmas que cada mapa tinha antes do host. */
class ExploreCameraRulesTest {
    private val regions = ExploreCamera(startZoom = 14.0, startZoom3d = 15.0, minZoom = 12.0, minZoom3d = 13.5, recenterZoom = 15.5, recenterZoom3d = 16.0)
    private val streets = ExploreCamera(startZoom = 15.0, minZoom = 11.0, recenterZoom = 16.0)

    @Test
    fun zoomsPorModo() {
        assertEquals(12.0, ExploreCameraRules.minZoom(regions, false), 0.0)
        assertEquals(13.5, ExploreCameraRules.minZoom(regions, true), 0.0)
        assertEquals(15.0, ExploreCameraRules.startZoom(regions, true), 0.0)
        assertEquals(16.0, ExploreCameraRules.recenterZoom(regions, true), 0.0)
        assertEquals(11.0, ExploreCameraRules.minZoom(streets, true), 0.0)
        assertEquals(MapMode.ALWAYS_3D, ExploreCameraRules.styleMode(true))
        assertEquals(MapMode.ONLY_2D, ExploreCameraRules.styleMode(false))
    }

    @Test
    fun ligar3dInclinaESobeOZoomSeFaltar() {
        assertEquals(55.0 to 13.5, ExploreCameraRules.toggled(regions, true, tilt = 0.0, zoom = 12.2))
        assertEquals(55.0 to 16.0, ExploreCameraRules.toggled(regions, true, tilt = 0.0, zoom = 16.0))
        // ruas: mínimo igual no 2D e no 3D, então só inclina
        assertEquals(55.0 to 12.0, ExploreCameraRules.toggled(streets, true, tilt = 0.0, zoom = 12.0))
    }

    @Test
    fun desligar3dSoEndireita() {
        assertEquals(0.0 to 13.7, ExploreCameraRules.toggled(regions, false, tilt = 55.0, zoom = 13.7))
    }

    @Test
    fun jaNaInclinacaoCertaNaoMexe() {
        assertNull(ExploreCameraRules.toggled(regions, true, tilt = 55.0, zoom = 14.0))
        assertNull(ExploreCameraRules.toggled(regions, false, tilt = 0.0, zoom = 14.0))
    }
}
