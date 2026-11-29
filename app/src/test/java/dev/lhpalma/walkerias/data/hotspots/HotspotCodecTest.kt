package dev.lhpalma.walkerias.data.hotspots

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.data.regions.RegionCodec
import dev.lhpalma.walkerias.domain.hotspots.HotspotKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** O arquivo de São Paulo embutido no app. */
@RunWith(AndroidJUnit4::class)
class HotspotCodecTest {
    private val points by lazy { HotspotCodec.decode(File("src/main/assets/hotspots/sao-paulo.json").readText()) }

    @Test
    fun saoPauloTemCentenasDeLugares() {
        assertTrue(points.size in 500..1500)
        assertEquals(points.size, points.map { it.id }.toSet().size)
        val museu = points.first { it.name == "Museu Paulista" }
        assertEquals(HotspotKind.MUSEU, museu.kind)
        assertTrue(museu.major)
    }

    @Test
    fun quaseTodosCaemNumDistrito() {
        val sp = RegionCodec.decode(File("src/main/assets/regions/sao-paulo.json").readText())
        val inside = points.count { sp.find(it.lat, it.lon) != null }
        assertTrue("$inside de ${points.size}", inside >= points.size * 0.98)
    }
}
