package dev.lhpalma.walkerias.map

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.data.MapMode
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Robolectric só pelo org.json de verdade. */
@RunWith(AndroidJUnit4::class)
class MapStyleTest {
    private fun layers(json: String): List<JSONObject> {
        val arr = JSONObject(json).getJSONArray("layers")
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    @Test
    fun estiloValidoEmTodasAsCombinacoes() {
        for (mode in MapMode.entries) for (names in listOf(true, false)) {
            val style = JSONObject(MapStyle.json(mode, 15, names))
            assertEquals(8, style.getInt("version"))
            assertTrue(style.getString("glyphs").contains("{fontstack}"))
        }
    }

    @Test
    fun nomeDasRuasLigaEDesliga() {
        val ids = { names: Boolean -> layers(MapStyle.json(MapMode.AUTO, 15, names)).map { it.getString("id") } }
        assertFalse(MapStyle.LAYER_STREET_NAMES in ids(false) || MapStyle.LAYER_STREET_NAMES_MAJOR in ids(false))
        // Por último, para ficar por cima dos prédios 3D.
        assertEquals(listOf(MapStyle.LAYER_STREET_NAMES_MAJOR, MapStyle.LAYER_STREET_NAMES), ids(true).takeLast(2))
    }

    @Test
    fun soDoisDEsconde3D() {
        val b3d = layers(MapStyle.json(MapMode.ONLY_2D, 15)).first { it.getString("id") == MapStyle.LAYER_BUILDING_3D }
        assertEquals("none", b3d.getJSONObject("layout").getString("visibility"))
        assertEquals(0.0, MapStyle.tiltFor(MapMode.ONLY_2D), 0.0)
    }
}
