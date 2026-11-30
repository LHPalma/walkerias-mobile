package dev.lhpalma.walkerias.data.cities

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.data.bus.BusCodec
import dev.lhpalma.walkerias.data.bus.OverpassBusStops
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CityParseTest {
    @Test fun buscaFicaSoComCidades() {
        val json = """[
          {"osm_type":"relation","osm_id":298170,"lat":"-23.6229","lon":"-46.5548","name":"São Caetano do Sul","address":{"city":"São Caetano do Sul","state":"São Paulo"}},
          {"osm_type":"node","osm_id":1,"lat":"-23.6","lon":"-46.5","name":"São Caetano","address":{"state":"São Paulo"}},
          {"osm_type":"relation","osm_id":298170,"lat":"-23.6229","lon":"-46.5548","name":"São Caetano do Sul","address":{"state":"São Paulo"}},
          {"osm_type":"relation","osm_id":2,"lat":"-8.3","lon":"-36.1","name":"São Caetano","address":{"state":"Pernambuco"}}
        ]"""
        val r = Nominatim.parse(json)
        assertEquals(listOf("São Caetano do Sul" to "São Paulo", "São Caetano" to "Pernambuco"), r.map { it.name to it.state })
        assertEquals(-23.6229, r[0].lat, 1e-9)
        assertTrue(Nominatim.url("São Caetano").endsWith("q=S%C3%A3o+Caetano"))
    }

    @Test fun pontosDoOsmViramPacoteSemLinhas() {
        val json = """{"elements":[
          {"type":"node","id":10,"lat":-23.62,"lon":-46.55,"tags":{"highway":"bus_stop","name":"Av. Goiás, 1000"}},
          {"type":"node","id":11,"lat":-23.63,"lon":-46.56,"tags":{"highway":"bus_stop"}},
          {"type":"node","id":10,"lat":-23.62,"lon":-46.55,"tags":{"public_transport":"platform","bus":"yes"}}
        ]}"""
        val stops = OverpassBusStops.parse(json)
        assertEquals(listOf("osm:10", "osm:11"), stops.map { it.id })
        assertEquals("Ponto de ônibus", stops[1].name)
        assertTrue(OverpassBusStops.query(3600298170).contains("area(3600298170)"))
        val net = BusCodec.decode(BusCodec.encodeStops("São Caetano do Sul", "OpenStreetMap", "2026-11-29", stops))
        assertEquals("São Caetano do Sul", net.city)
        assertEquals(2, net.stops.size)
        assertTrue(net.patterns.isEmpty())
    }
}
