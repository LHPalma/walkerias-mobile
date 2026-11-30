package dev.lhpalma.walkerias.domain.profile

import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.DistrictSet
import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.domain.regions.Neighbors
import dev.lhpalma.walkerias.testutil.squareDistrict
import org.junit.Assert.assertEquals
import org.junit.Test

class NeighborsTest {
    @Test fun bairrosLadoALadoSaoVizinhosEOLongeNao() {
        val lat = -23.6; val lon = -46.6
        val side = 1000.0
        val dLon = side / Geo.M_PER_DEG_LON
        val a = squareDistrict(1, "A", lat, lon, side)
        val b = squareDistrict(2, "B", lat, lon + dLon, side)           // encosta no leste de A
        val c = squareDistrict(3, "C", lat, lon + 3 * dLon, side)       // 1 km depois de B, sem encostar
        val n = Neighbors.of(DistrictIndex(listOf(DistrictSet("T", 1, 9, listOf(a, b, c)))))
        assertEquals(setOf(2L), n[1])
        assertEquals(setOf(1L), n[2])
        assertEquals(emptySet<Long>(), n[3])
    }
}
