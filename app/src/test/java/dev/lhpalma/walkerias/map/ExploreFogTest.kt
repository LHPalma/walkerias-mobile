package dev.lhpalma.walkerias.map

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.domain.explore.ExploreGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds

@RunWith(AndroidJUnit4::class)
class ExploreFogTest {
    private val lat = -23.5614; private val lon = -46.6559
    private val open = ExploreGrid.of(lat, lon)
    private val r = ExploreGrid.rowOf(open); private val c = ExploreGrid.colOf(open)

    private fun ExploreLayers.FogImage.alpha(img: Bitmap, rr: Int, cc: Int) =
        Color.alpha(img.getPixel(cc - area.c0, area.r1 - rr))

    @Test
    fun abertoFicaTransparenteEOLongeFicaFechado() {
        val fog = ExploreLayers.computeFog(r, c, setOf(open), detail = true, animated = false)
        assertEquals(ExploreLayers.FOG_SIZE, fog.base.width)
        assertEquals(0, fog.alpha(fog.base, r, c))
        assertEquals(236, fog.alpha(fog.base, r + 5, c + 5))
        assertEquals(200, fog.alpha(fog.base, r + 2, c))
        assertNull(fog.cloudA)
        assertFalse(fog.area.locked(r, c))
        assertTrue(fog.area.locked(r + 1, c))
    }

    @Test
    fun animadaTemNuvensComOsMesmosBuracos() {
        val fog = ExploreLayers.computeFog(r, c, setOf(open), detail = true, animated = true)
        assertNotNull(fog.cloudA); assertNotNull(fog.cloudB)
        assertEquals(0, fog.alpha(fog.cloudA!!, r, c))
        assertEquals(0, fog.alpha(fog.cloudB!!, r, c))
        // alguma nuvem visível em algum lugar fechado
        assertTrue((0 until 200).any { fog.alpha(fog.cloudA!!, r + 10 + it, c + 10) > 0 })
    }

    @Test
    fun lisaSemDetalhe() {
        val fog = ExploreLayers.computeFog(r, c, setOf(open), detail = false, animated = true)
        assertNull(fog.cloudA)
        assertEquals(0, fog.alpha(fog.base, r, c))
        assertEquals(fog.base.getPixel(10, 10), fog.base.getPixel(400, 300))
        assertTrue(fog.alpha(fog.base, r + 1, c) > 200) // sem xadrez na borda
    }

    @Test
    fun cobreATelaAteChegarPertoDaBorda() {
        val fog = ExploreLayers.computeFog(r, c, emptySet(), detail = true, animated = false)
        fun box(dLat: Double, dLon: Double, half: Double) =
            LatLngBounds.Builder().include(LatLng(lat + dLat - half, lon + dLon - half)).include(LatLng(lat + dLat + half, lon + dLon + half)).build()
        assertTrue(ExploreLayers.covers(fog.area, box(0.0, 0.0, 0.05)))  // ~11 km de lado: zoom 12
        assertFalse(ExploreLayers.covers(fog.area, box(0.08, 0.0, 0.05))) // andou ~9 km para o norte
    }
}
