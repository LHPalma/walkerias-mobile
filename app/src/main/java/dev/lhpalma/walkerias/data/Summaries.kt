package dev.lhpalma.walkerias.data

import dev.lhpalma.walkerias.data.bus.BusCheckInFirst
import dev.lhpalma.walkerias.data.bus.BusCodec
import dev.lhpalma.walkerias.data.bus.BusHopDone
import dev.lhpalma.walkerias.data.bus.BusLabelRow
import dev.lhpalma.walkerias.data.bus.BusPending
import dev.lhpalma.walkerias.data.bus.BusStopVisit
import dev.lhpalma.walkerias.data.hotspots.HotspotCount
import dev.lhpalma.walkerias.data.profile.AchievementUnlock
import dev.lhpalma.walkerias.data.profile.DayFactRow
import dev.lhpalma.walkerias.data.rail.RailHopDone
import dev.lhpalma.walkerias.data.rail.RailStationVisit
import dev.lhpalma.walkerias.domain.bus.BusCustomLine
import dev.lhpalma.walkerias.domain.bus.BusNetwork
import dev.lhpalma.walkerias.domain.bus.BusSummary
import dev.lhpalma.walkerias.domain.explore.ExploreGrid
import dev.lhpalma.walkerias.domain.explore.ExploreSummary
import dev.lhpalma.walkerias.domain.hotspots.Hotspot
import dev.lhpalma.walkerias.domain.hotspots.HotspotKind
import dev.lhpalma.walkerias.domain.hotspots.HotspotsSummary
import dev.lhpalma.walkerias.domain.profile.Achievements
import dev.lhpalma.walkerias.domain.profile.Count
import dev.lhpalma.walkerias.domain.profile.ProfileInput
import dev.lhpalma.walkerias.domain.profile.ProfileSummary
import dev.lhpalma.walkerias.domain.profile.Streaks
import dev.lhpalma.walkerias.domain.rail.RailNetwork
import dev.lhpalma.walkerias.domain.rail.RailSummary
import dev.lhpalma.walkerias.domain.rail.StationState
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.streets.StreetSet
import dev.lhpalma.walkerias.domain.streets.StreetState
import dev.lhpalma.walkerias.domain.streets.StreetsSummary
import java.util.BitSet

/**
 * Converte as linhas do banco nos placares do Explorar. Funções puras: o ViewModel só junta
 * os fluxos e chama estas, e os testes conferem a conversão sem Android.
 */
object Summaries {
    fun explore(index: DistrictIndex, counts: List<DistrictCount>, visits: List<DistrictVisit>, totalCells: Int): ExploreSummary =
        ExploreSummary.of(
            index,
            counts.associate { it.district to (it.cells to it.path) },
            visits.associate { it.district to ((it.visitedMillis != null) to (it.passedMillis != null)) },
            totalCells,
        )

    fun streets(sets: Map<Long, StreetSet>, rows: List<StreetProgress>): StreetsSummary =
        StreetsSummary.of(sets, rows.associate { (it.district to it.street) to BitSet.valueOf(it.bits) })

    /** Estação com data de embarque/desembarque = visitada; só com passagem = de passagem. */
    fun rail(net: RailNetwork?, stations: List<RailStationVisit>, hops: List<RailHopDone>): RailSummary =
        RailSummary(
            net,
            stations.associate { it.station to if (it.visitedMillis != null) StationState.VISITED else StationState.PASSED },
            stations.mapNotNull { v -> v.visitedMillis?.let { v.station to it } }.toMap(),
            hops.map { it.line to it.hop }.toSet(),
        )

    /** Coleção de ônibus: pontos, check-ins, trechos e viagens esperando resposta. */
    fun bus(
        net: BusNetwork?, stops: List<BusStopVisit>, checkIns: List<BusCheckInFirst>, hops: List<BusHopDone>, pending: List<BusPending>,
        labels: List<BusLabelRow> = emptyList(),
    ): BusSummary =
        BusSummary.of(
            net,
            stops.associate { it.stop to (it.visitedMillis to it.passedMillis) },
            checkIns.associate { it.stop to it.millis },
            hops.associate { (it.pattern to it.hop) to it.firstMillis },
            if (net == null) emptyList() else pending.mapNotNull { BusCodec.tripOf(net, it) },
            labels.map { l -> BusCustomLine(l.label, l.trips, l.stops.split(',').filter { it.isNotBlank() }.toSet().size, l.lastMillis) }
                .sortedByDescending { it.lastMillis },
        )

    /** Cada hotspot ganha o bairro onde cai (0 = fora dos bairros conhecidos). */
    fun hotspots(points: List<Hotspot>, index: DistrictIndex, counts: List<HotspotCount>): HotspotsSummary =
        HotspotsSummary.of(points, { h -> index.find(h.lat, h.lon)?.id ?: 0L }, counts.associate { it.hotspot to (it.total to it.lastMillis) })

    /**
     * Junta as coleções no placar do perfil e avalia as conquistas.
     * [neighbors] vem de [Neighbors.of] (caro: calcule uma vez por índice de bairros).
     */
    fun profile(
        facts: List<DayFactRow>,
        days: List<Long>,
        today: Long,
        index: DistrictIndex,
        neighbors: Map<Long, Set<Long>>,
        visits: List<DistrictVisit>,
        cellCount: Int,
        streets: StreetsSummary,
        rail: RailSummary,
        hotspots: HotspotsSummary,
        unlocks: List<AchievementUnlock>,
        bus: BusSummary = BusSummary.EMPTY,
    ): ProfileSummary {
        val visited = visits.filter { it.visitedMillis != null }.map { it.district }.toHashSet()
        val city = index.sets.map { s -> Count(s.districts.count { it.id in visited }, s.districts.size) }
            .maxWithOrNull(compareBy<Count> { it.have }.thenBy { -it.of }) ?: Count.NONE
        val near = visited.mapNotNull { d -> neighbors[d]?.takeIf { it.size >= 2 }?.let { n -> Count(n.count { it in visited }, n.size) } }
            .maxWithOrNull(compareBy<Count> { it.have.toDouble() / it.of }.thenBy { it.of }) ?: Count.NONE
        val discovered = streets.views.filter { it.state == StreetState.DISCOVERED }
        val bestDistrictPct = streets.byDistrict.values.maxOfOrNull { (d, t) -> if (t == 0) 0 else d * 100 / t } ?: 0
        val net = rail.net
        val touched = rail.stations.keys
        val bestLine = net?.lines?.map { l -> Count(l.stations.distinct().count { it in touched }, l.stations.distinct().size) }
            ?.maxWithOrNull(compareBy<Count> { it.have.toDouble() / maxOf(1, it.of) }.thenBy { it.of }) ?: Count.NONE
        val subway = net?.lines?.filter { it.kind == "subway" || it.kind == "monorail" }.orEmpty()
        val subwayLines = Count(subway.count { l -> l.hops.indices.any { (l.id to it) in rail.hops } }, subway.size)
        val checked = hotspots.views.filter { it.checked }
        val (streakCurrent, streakBest) = Streaks.of(days, today)
        val walkBest = facts.maxByOrNull { it.walkM }
        val input = ProfileInput(
            walkKmTotal = facts.sumOf { it.walkM } / 1000.0,
            walkKmBestDay = (walkBest?.walkM ?: 0.0) / 1000.0,
            daysTotal = days.size,
            streakBest = streakBest,
            districtsVisited = visited.size,
            city = city,
            neighbors = near,
            streetsDiscovered = discovered.size,
            longestStreetM = discovered.maxOfOrNull { it.street.lengthM } ?: 0.0,
            bestDistrictStreetsPct = bestDistrictPct,
            railStations = rail.visited,
            railTransfer = facts.any { it.railTransfer },
            railEndToEnd = facts.any { it.railEndToEnd },
            bestLine = bestLine,
            subwayLines = subwayLines,
            busRideStops = bus.boarded + bus.passed,
            busStops = bus.collected,
            busLines = bus.lines.size + bus.custom.size,
            spots = checked.size,
            viewpoints = checked.count { it.hotspot.kind == HotspotKind.MIRANTE },
            museums = checked.count { it.hotspot.kind == HotspotKind.MUSEU },
            fogKm2 = cellCount * ExploreGrid.CELL_AREA_M2 / 1_000_000.0,
            earlyWalk = facts.any { it.earlyWalk },
            nightWalk = facts.any { it.nightWalk },
            loopWalk = facts.any { it.loopWalk },
        )
        return ProfileSummary(
            input = input,
            achievements = Achievements.evaluate(input),
            unlocked = unlocks.associate { it.id to it.unlockedMillis },
            firstDay = days.minOrNull(),
            streakCurrent = streakCurrent,
            bestDay = walkBest?.takeIf { it.walkM > 0 }?.let { it.day to it.walkM / 1000.0 },
            railMaxStations = facts.maxOfOrNull { it.railMaxStations } ?: 0,
            stationsTouched = touched.size,
            stationsTotal = rail.total,
            spotsTotal = hotspots.total,
        )
    }
}
