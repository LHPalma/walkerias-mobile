package dev.lhpalma.walkerias.data

import dev.lhpalma.walkerias.data.hotspots.HotspotCount
import dev.lhpalma.walkerias.data.profile.AchievementUnlock
import dev.lhpalma.walkerias.data.profile.DayFactRow
import dev.lhpalma.walkerias.domain.profile.Count
import dev.lhpalma.walkerias.data.rail.RailHopDone
import dev.lhpalma.walkerias.data.rail.RailStationVisit
import dev.lhpalma.walkerias.domain.hotspots.Hotspot
import dev.lhpalma.walkerias.domain.hotspots.HotspotKind
import dev.lhpalma.walkerias.domain.rail.StationState
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.DistrictSet
import dev.lhpalma.walkerias.domain.streets.StreetSampler
import dev.lhpalma.walkerias.domain.streets.Street
import dev.lhpalma.walkerias.domain.streets.StreetSet
import dev.lhpalma.walkerias.domain.streets.StreetWay
import dev.lhpalma.walkerias.testutil.Track
import dev.lhpalma.walkerias.testutil.squareDistrict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.BitSet

/** Conversão das linhas do banco nos placares, igual ao que o MainViewModel fazia. */
class SummariesTest {
    private val home = squareDistrict(10, "Casa", Track.BASE_LAT - 0.001, Track.BASE_LON - 0.001, 1000.0)
    private val index = DistrictIndex(listOf(DistrictSet("Teste", 1, 9, listOf(home))))

    @Test
    fun regioes() {
        val s = Summaries.explore(index, listOf(DistrictCount(10, 40, 30)), listOf(DistrictVisit(10, visitedMillis = 5, passedMillis = 1)), totalCells = 40)
        assertEquals(1, s.visited)
        assertEquals(1, s.total)
        assertEquals(6, s.districts.single().pct) // 40 de 625
    }

    @Test
    fun ruas() {
        val way = StreetWay(doubleArrayOf(Track.BASE_LAT, Track.BASE_LAT + 0.001), doubleArrayOf(Track.BASE_LON, Track.BASE_LON))
        val (la, lo) = StreetSampler.samples(listOf(way), null)
        val set = StreetSet(10, listOf(Street("Rua", listOf(way), la, lo)))
        val bits = BitSet().apply { set(0, la.size) }
        val s = Summaries.streets(mapOf(10L to set), listOf(StreetProgress(10, 0, bits.toByteArray(), bits.cardinality())))
        assertEquals(1, s.discovered)
        assertEquals(1 to 1, s.byDistrict[10L])
    }

    @Test
    fun linhas() {
        val s = Summaries.rail(null, listOf(RailStationVisit("A", 100, 50), RailStationVisit("B", null, 60)), listOf(RailHopDone("1", 0, 50)))
        assertEquals(StationState.VISITED, s.state("A"))
        assertEquals(StationState.PASSED, s.state("B"))
        assertEquals(StationState.UNKNOWN, s.state("C"))
        assertEquals(100L, s.firstVisit["A"])
        assertNull(s.firstVisit["B"])
        assertEquals(setOf("1" to 0), s.hops)
    }

    @Test
    fun hotspotsGanhamOBairro() {
        val dentro = Hotspot("n1", "MASP", HotspotKind.MUSEU, Track.BASE_LAT, Track.BASE_LON)
        val fora = Hotspot("n2", "Longe", HotspotKind.ARTE, -22.0, -45.0)
        val s = Summaries.hotspots(listOf(dentro, fora), index, listOf(HotspotCount("n1", 2, 99)))
        assertEquals(10L, s.views.first { it.hotspot.id == "n1" }.district)
        assertEquals(0L, s.views.first { it.hotspot.id == "n2" }.district)
        assertEquals(1, s.visitedPlaces)
        assertEquals(2, s.checkIns)
    }

    @Test
    fun perfilJuntaAsColecoes() {
        val way = StreetWay(doubleArrayOf(Track.BASE_LAT, Track.BASE_LAT + 0.001), doubleArrayOf(Track.BASE_LON, Track.BASE_LON))
        val (la, lo) = StreetSampler.samples(listOf(way), null)
        val set = StreetSet(10, listOf(Street("Rua", listOf(way), la, lo)))
        val bits = BitSet().apply { set(0, la.size) }
        val streets = Summaries.streets(mapOf(10L to set), listOf(StreetProgress(10, 0, bits.toByteArray(), bits.cardinality())))
        val museu = Hotspot("n1", "MASP", HotspotKind.MUSEU, Track.BASE_LAT, Track.BASE_LON)
        val hotspots = Summaries.hotspots(listOf(museu), index, listOf(HotspotCount("n1", 2, 99)))
        val facts = listOf(
            DayFactRow(1, 1500.0, earlyWalk = true, nightWalk = false, loopWalk = false, railTransfer = false, railEndToEnd = false, railMaxStations = 0),
            DayFactRow(2, 4000.0, earlyWalk = false, nightWalk = false, loopWalk = false, railTransfer = true, railEndToEnd = false, railMaxStations = 5),
        )
        val p = Summaries.profile(
            facts, days = listOf(1L, 2L), today = 2L, index = index, neighbors = emptyMap(),
            visits = listOf(DistrictVisit(10, visitedMillis = 5, passedMillis = 1)), cellCount = 1250,
            streets = streets, rail = Summaries.rail(null, listOf(RailStationVisit("A", 100, 50)), emptyList()),
            hotspots = hotspots, unlocks = listOf(AchievementUnlock("walk_1", 777)),
        )
        val i = p.input
        assertEquals(5.5, i.walkKmTotal, 1e-9)
        assertEquals(4.0, i.walkKmBestDay, 1e-9)
        assertEquals(2, i.streakBest)
        assertEquals(Count(1, 1), i.city)
        assertEquals(1, i.streetsDiscovered)
        assertEquals(100, i.bestDistrictStreetsPct)
        assertEquals(1, i.museums)
        assertEquals(2.0, i.fogKm2, 1e-9) // 1250 quadrados de 40 m
        assertEquals(2L to 4.0, p.bestDay)
        assertEquals(5, p.railMaxStations)
        val done = p.achievements.filter { it.done }.map { it.achievement.id }.toSet()
        assertEquals(setOf("walk_1", "district_1", "city_half", "city_all", "street_1", "street_district", "rail_1", "rail_transfer", "spot_1", "fog_1", "secret_early"), done)
        assertEquals("walk_1", p.recent.last().achievement.id) // já tinha data; as novas vêm antes
    }
}
