package dev.lhpalma.walkerias.data

import dev.lhpalma.walkerias.data.hotspots.HotspotCount
import dev.lhpalma.walkerias.data.rail.RailHopDone
import dev.lhpalma.walkerias.data.rail.RailStationVisit
import dev.lhpalma.walkerias.domain.explore.ExploreSummary
import dev.lhpalma.walkerias.domain.hotspots.Hotspot
import dev.lhpalma.walkerias.domain.hotspots.HotspotsSummary
import dev.lhpalma.walkerias.domain.rail.RailNetwork
import dev.lhpalma.walkerias.domain.rail.RailSummary
import dev.lhpalma.walkerias.domain.rail.StationState
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.streets.StreetSet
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

    /** Cada hotspot ganha o bairro onde cai (0 = fora dos bairros conhecidos). */
    fun hotspots(points: List<Hotspot>, index: DistrictIndex, counts: List<HotspotCount>): HotspotsSummary =
        HotspotsSummary.of(points, { h -> index.find(h.lat, h.lon)?.id ?: 0L }, counts.associate { it.hotspot to (it.total to it.lastMillis) })
}
