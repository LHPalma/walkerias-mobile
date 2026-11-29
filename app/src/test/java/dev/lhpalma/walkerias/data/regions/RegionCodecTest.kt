package dev.lhpalma.walkerias.data.regions

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.domain.regions.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** org.json só existe de verdade no Robolectric. */
@RunWith(AndroidJUnit4::class)
class RegionCodecTest {
    private val sp by lazy { RegionCodec.decode(File("src/main/assets/regions/sao-paulo.json").readText()) }

    @Test
    fun saoPauloEmbutido() {
        assertEquals(96, sp.districts.size)
        assertEquals(9, sp.level)
        assertEquals(1522.0, sp.totalAreaM2 / 1e6, 30.0)
        assertEquals("Sé", sp.find(-23.5503, -46.6339)?.name)
        assertNull(sp.find(-22.9068, -43.1729)) // Rio
    }

    @Test
    fun rotulosFicamDentroDoBairro() {
        for (d in sp.districts) assertTrue(d.name, d.contains(d.label.lat, d.label.lon))
    }

    @Test
    fun idaEVolta() {
        val back = RegionCodec.decode(RegionCodec.encode(sp))
        assertEquals(sp.districts.map { it.name }, back.districts.map { it.name })
        assertEquals(sp.totalAreaM2, back.totalAreaM2, sp.totalAreaM2 * 1e-3)
        assertEquals(sp.osmAreaId, back.osmAreaId)
    }

    // ---- Overpass ----

    private fun way(role: String, vararg p: Pair<Double, Double>) =
        """{"type":"way","role":"$role","geometry":[${p.joinToString(",") { """{"lat":${it.first},"lon":${it.second}}""" }}]}"""

    /** Quadrado de ~1,1 km partido em dois trechos, para testar a montagem do anel. */
    private fun rel(id: Long, name: String, level: Int, lat: Double, lon: Double, hole: Boolean = false): String {
        val d = 0.01
        val members = mutableListOf(
            way("outer", lat to lon, lat to lon + d, lat + d to lon + d),
            way("outer", lat to lon, lat + d to lon, lat + d to lon + d), // ao contrário de propósito
        )
        if (hole) members += way("inner", lat + 0.004 to lon + 0.004, lat + 0.004 to lon + 0.006, lat + 0.006 to lon + 0.006, lat + 0.006 to lon + 0.004, lat + 0.004 to lon + 0.004)
        return """{"type":"relation","id":$id,"tags":{"name":"$name","admin_level":"$level","boundary":"administrative"},"members":[${members.joinToString(",")}]}"""
    }

    @Test
    fun overpassEscolheONivelComMaisDivisoes() {
        val json = """{"elements":[
            {"type":"area","id":3600298286,"tags":{"name":"Cidade X","admin_level":"8"}},
            ${rel(1, "Zona", 9, -23.60, -46.60)},
            ${rel(2, "Alfa", 10, -23.60, -46.60, hole = true)},
            ${rel(3, "Beta", 10, -23.60, -46.59)},
            ${rel(4, "Gama", 10, -23.59, -46.60)}
        ]}"""
        val set = OverpassDistricts.parse(json)
        assertNotNull(set)
        set!!
        assertEquals("Cidade X", set.city)
        assertEquals(10, set.level)
        assertEquals(listOf("Alfa", "Beta", "Gama"), set.districts.map { it.name })
        val alfa = set.districts[0]
        assertEquals(alfa, set.find(-23.598, -46.598))
        assertNull(set.find(-23.595, -46.595)) // no furo
        val beta = set.districts[1]
        assertTrue(alfa.areaM2 < beta.areaM2)
        assertEquals(1.02 * 1.11, beta.areaM2 / 1e6, 0.08)
    }

    @Test
    fun overpassSemDivisoesDevolveNulo() {
        val json = """{"elements":[{"type":"area","id":1,"tags":{"name":"Vila"}}, ${rel(1, "Único", 10, -10.0, -50.0)}]}"""
        assertNull(OverpassDistricts.parse(json))
    }

    @Test
    fun montaAnelDeTrechosSoltos() {
        val a = GeoPoint(0.0, 0.0); val b = GeoPoint(0.0, 1.0); val c = GeoPoint(1.0, 1.0); val d = GeoPoint(1.0, 0.0)
        val rings = RingAssembler.assemble(listOf(listOf(a, b), listOf(c, d), listOf(b, c), listOf(a, d)))
        assertEquals(1, rings.size)
        assertEquals(5, rings[0].size)
    }
}
