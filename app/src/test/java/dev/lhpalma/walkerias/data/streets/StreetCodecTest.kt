package dev.lhpalma.walkerias.data.streets

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.testutil.squareDistrict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** org.json só existe de verdade no Robolectric. */
@RunWith(AndroidJUnit4::class)
class StreetCodecTest {
    private fun way(name: String, tags: String, vararg p: Pair<Double, Double>) =
        """{"type":"way","tags":{"name":"$name","highway":"residential"$tags},"geometry":[${p.joinToString(",") { """{"lat":${it.first},"lon":${it.second}}""" }}]}"""

    private val json = """{"elements":[
        ${way("Rua Ébano", "", -23.560 to -46.660, -23.560 to -46.655)},
        ${way("Avenida Brasil", "", -23.561 to -46.660, -23.561 to -46.655)},
        ${way("Avenida Brasil", "", -23.5612 to -46.655, -23.5612 to -46.660)},
        ${way("Rodovia X", ""","foot":"no"""", -23.562 to -46.660, -23.562 to -46.655)},
        ${way("Túnel Y", ""","tunnel":"yes"""", -23.563 to -46.660, -23.563 to -46.655)},
        {"type":"node","id":1}
    ]}"""

    @Test
    fun agrupaPorNomeEDescartaOQueNaoDaPraAndar() {
        val raw = OverpassStreets.parse(json)
        assertEquals(listOf("Avenida Brasil", "Rua Ébano"), raw.map { it.name })
        assertEquals(2, raw[0].ways.size)
    }

    @Test
    fun idaEVoltaDoArquivo() {
        val raw = OverpassStreets.parse(json)
        val d = squareDistrict(7, "B", -23.57, -46.67, 3000.0)
        val set = StreetCodec.decode(StreetCodec.encode(7, raw), d)
        assertEquals(7L, set.district)
        assertEquals(listOf("Avenida Brasil", "Rua Ébano"), set.streets.map { it.name })
        // ~510 m de rua; as duas pistas (22 m) contam uma vez
        assertTrue(set.streets[0].lengthM in 480.0..560.0)
    }

    @Test
    fun ruaForaDoBairroSome() {
        val raw = OverpassStreets.parse(json)
        val longe = squareDistrict(8, "Longe", -22.0, -45.0, 500.0)
        assertTrue(StreetCodec.build(8, raw, longe).streets.isEmpty())
    }
}
