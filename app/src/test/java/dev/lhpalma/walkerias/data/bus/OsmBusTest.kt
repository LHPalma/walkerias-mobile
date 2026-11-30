package dev.lhpalma.walkerias.data.bus

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.domain.regions.Geo
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Linha do OSM numa rua reta para o norte (3 caminhos, o do meio desenhado ao contrário) com
 * 4 pontos a 10 m da rua.
 */
@RunWith(AndroidJUnit4::class)
class OsmBusTest {
    private val lat0 = -23.62; private val lon0 = -46.56
    private fun lat(n: Double) = lat0 + n / Geo.M_PER_DEG_LAT
    private val side = 10.0 / Geo.M_PER_DEG_LON

    private fun node(id: Long, n: Double, stop: Boolean = true, name: String? = null) = JSONObject().put("type", "node").put("id", id)
        .put("lat", lat(n)).put("lon", lon0 + side)
        .put("tags", JSONObject().apply { if (stop) put("highway", "bus_stop"); name?.let { put("name", it) } })

    private fun way(id: Long, vararg ns: Double) = JSONObject().put("type", "way").put("id", id)
        .put("geometry", JSONArray().apply { ns.forEach { put(JSONObject().put("lat", lat(it)).put("lon", lon0)) } })

    private fun rel(id: Long, ref: String, ways: List<Long>, stops: List<Long>) = JSONObject().put("type", "relation").put("id", id)
        .put("tags", JSONObject().put("route", "bus").put("ref", ref).put("name", "Linha $ref").put("to", "Centro"))
        .put("members", JSONArray().apply {
            stops.forEach { put(JSONObject().put("type", "node").put("ref", it).put("role", "platform")) }
            ways.forEach { put(JSONObject().put("type", "way").put("ref", it).put("role", "")) }
        })

    private fun json(vararg els: JSONObject) = JSONObject().put("elements", JSONArray(els.toList())).toString()

    private val stops = arrayOf(node(1, 0.0, name = "Ponto A"), node(2, 400.0), node(3, 800.0), node(4, 1200.0))
    private val ways = arrayOf(way(10, 0.0, 200.0, 500.0), way(11, 900.0, 700.0, 500.0), way(12, 900.0, 1200.0))

    @Test fun linhaCompletaViraViagemPadrao() {
        val osm = OverpassBus.parse(json(*stops, *ways, rel(100, "SCS-01", listOf(10, 11, 12), listOf(1, 2, 3, 4))))
        assertEquals(4, osm.stops.size)
        val p = osm.patterns.single()
        assertEquals("osm:r100", p.id); assertEquals("SCS-01", p.code); assertEquals("Centro", p.headsign)
        assertEquals(listOf("osm:1", "osm:2", "osm:3", "osm:4"), p.stops.map { osm.stops[it].id })
        // caminho emendado e na ordem certa (o do meio foi virado)
        assertTrue(p.lat.toList().zipWithNext().all { (a, b) -> b > a })
        assertTrue(p.k.toList().zipWithNext().all { (a, b) -> b >= a })
        assertTrue(osm.skipped.isEmpty())
        assertTrue(!p.incomplete)
    }

    @Test fun buracoNoCaminhoEntraComoIncompleta() {
        val gap = way(11, 900.0, 700.0, 560.0) // não encosta no primeiro
        val osm = OverpassBus.parse(json(*stops, ways[0], gap, ways[2], rel(100, "SCS-01", listOf(10, 11, 12), listOf(1, 2, 3, 4))))
        val p = osm.patterns.single()
        assertTrue(p.incomplete)
        assertTrue(osm.skipped.isEmpty())
        // o desenho é a ligação dos pontos em ordem
        assertEquals(4, p.lat.size)
        assertEquals(listOf(0, 1, 2, 2), p.k.toList())
    }

    @Test fun pontoLongeOuPoucosPontosEntramComoIncompletasEUmPontoSoFicaDeFora() {
        val far = JSONObject(node(5, 600.0).toString()).put("lon", lon0 + 200.0 / Geo.M_PER_DEG_LON)
        val osm = OverpassBus.parse(json(*stops, far, *ways,
            rel(100, "LONGE", listOf(10, 11, 12), listOf(1, 5, 3, 4)),
            rel(101, "CURTA", listOf(10, 11, 12), listOf(1, 4)),
            rel(102, "UM", listOf(10, 11, 12), listOf(1))))
        assertEquals(listOf("LONGE" to true, "CURTA" to true), osm.patterns.map { it.code to it.incomplete })
        assertEquals(listOf("UM"), osm.skipped)
    }

    @Test fun rotatoriaEPercorridaAteASaida() {
        val la = DoubleArray(5); val lo = DoubleArray(5)
        // quadrado de 40 m fechado: entra pelo canto de baixo e sai pelo de cima
        val sq = listOf(0.0 to 0.0, 0.0 to 40.0, 40.0 to 40.0, 40.0 to 0.0, 0.0 to 0.0)
        sq.forEachIndexed { i, (n, e) -> la[i] = lat(500.0 + n); lo[i] = lon0 + e / Geo.M_PER_DEG_LON }
        val ring = OverpassBus.Way(la, lo)
        val inW = OverpassBus.Way(doubleArrayOf(lat(0.0), lat(500.0)), doubleArrayOf(lon0, lon0))
        val outW = OverpassBus.Way(doubleArrayOf(lat(540.0), lat(1000.0)), doubleArrayOf(lon0, lon0))
        val (cl, _) = OverpassBus.chain(listOf(inW, ring, outW))!!
        assertEquals(lat(1000.0), cl.last(), 1e-9)
        assertTrue(cl.size >= 5)
    }

    @Test fun pacoteComLinhasIdaEVolta() {
        val osm = OverpassBus.parse(json(*stops, *ways, rel(100, "SCS-01", listOf(10, 11, 12), listOf(1, 2, 3, 4))))
        val text = BusCodec.encode("São Caetano do Sul", "OpenStreetMap", "2026-11-29", osm.stops, osm.patterns, listOf("SCS-99"))
        val net = BusCodec.decode(text)
        val p = net.patterns.single()
        assertEquals(osm.patterns[0].stops.toList(), p.stops.toList())
        assertEquals(osm.patterns[0].k.toList(), p.k.toList())
        assertEquals(osm.patterns[0].lat.size, p.lat.size)
        assertEquals(osm.patterns[0].lat.last(), p.lat.last(), 1e-5)
        assertEquals(listOf("SCS-99"), BusCodec.skipped(text))
        assertTrue(!p.incomplete)
        val gap = way(11, 900.0, 700.0, 560.0)
        val inc = OverpassBus.parse(json(*stops, ways[0], gap, ways[2], rel(100, "SCS-01", listOf(10, 11, 12), listOf(1, 2, 3, 4))))
        assertTrue(BusCodec.decode(BusCodec.encode("X", "OSM", "2026-11-30", inc.stops, inc.patterns)).patterns.single().incomplete)
    }

    @Test fun emSaoPauloSoAsLinhasDeForaDaSptrans() {
        val q = OverpassBus.query(3600298285, onlyExtraLines = true)
        assertTrue(q.contains("[\"network\"!~\"sptrans\",i]"))
        assertTrue(q.contains("node(r.r)->.n;.n out;")) // só os pontos das linhas, não os 20 mil da cidade
        assertTrue(!q.contains("(.s;node(r.r);)"))
        assertTrue(OverpassBus.query(3600298170).contains("(.s;node(r.r);)"))
    }
}
