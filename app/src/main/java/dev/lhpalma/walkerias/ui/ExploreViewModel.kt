package dev.lhpalma.walkerias.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.Summaries
import dev.lhpalma.walkerias.data.hotspots.HotspotRepository
import dev.lhpalma.walkerias.data.rail.RailRepository
import dev.lhpalma.walkerias.data.regions.RegionRepository
import dev.lhpalma.walkerias.data.streets.StreetRepository
import dev.lhpalma.walkerias.domain.explore.ExploreSummary
import dev.lhpalma.walkerias.domain.hotspots.CheckInResult
import dev.lhpalma.walkerias.domain.hotspots.HotspotsSummary
import dev.lhpalma.walkerias.domain.rail.RailSummary
import dev.lhpalma.walkerias.domain.streets.StreetsSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.maplibre.android.geometry.LatLng

/** Aba EXPLORAR: placares de regiões, ruas, linhas e hotspots, e o check-in. */
class ExploreViewModel(application: Application) : AndroidViewModel(application) {
    private val ctx = application
    private val db = ctx.app.database
    private val exploreDao = db.exploreDao()
    private val railDao = db.railDao()
    private val hotspotDao = db.hotspotDao()
    private val settings = ctx.app.settings

    /** Quadrados liberados (para a névoa). */
    val cells: StateFlow<Set<Long>> = exploreDao.observeCellIds()
        .map { it.toHashSet() as Set<Long> }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val summary: StateFlow<ExploreSummary> = combine(
        RegionRepository.index, exploreDao.observeDistrictCounts(), exploreDao.observeVisits(), cells,
    ) { index, counts, visits, cells -> Summaries.explore(index, counts, visits, cells.size) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExploreSummary.EMPTY)

    val regionStatus: StateFlow<String?> = RegionRepository.status

    /** Ruas dos bairros baixados, com o quanto de cada uma foi andado. */
    val streets: StateFlow<StreetsSummary> = combine(StreetRepository.sets, exploreDao.observeStreetProgress()) { sets, rows ->
        Summaries.streets(sets, rows)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StreetsSummary.EMPTY)

    val streetStatus: StateFlow<String?> = StreetRepository.status

    val rail: StateFlow<RailSummary> = combine(RailRepository.network, railDao.observeStations(), railDao.observeHops()) { net, st, hops ->
        Summaries.rail(net, st, hops)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RailSummary.EMPTY)

    val hotspots: StateFlow<HotspotsSummary> = combine(HotspotRepository.points, RegionRepository.index, hotspotDao.observeCounts()) { points, index, counts ->
        Summaries.hotspots(points, index, counts)
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HotspotsSummary.EMPTY)

    val checkIn = MutableStateFlow(CheckInState())

    /** Último ponto gravado, para centralizar o Explorar e baixar a cidade de onde você está. */
    val lastPoint = MutableStateFlow<LatLng?>(null)

    init {
        viewModelScope.launch {
            StreetRepository.load(ctx, RegionRepository.load(ctx))
            HotspotRepository.load(ctx)
            RailRepository.load(ctx)
            db.trackDao().latest()?.let { lastPoint.value = LatLng(it.lat, it.lon) }
        }
    }

    /** Check-in com a posição de agora. */
    fun checkIn(id: String) = viewModelScope.launch {
        val h = HotspotRepository.points.value.firstOrNull { it.id == id } ?: return@launch
        checkIn.value = CheckInState(id, busy = true)
        val r = HotspotRepository.checkIn(ctx, hotspotDao, h)
        checkIn.value = CheckInState(id, busy = false, message = checkInText(r), ok = r == CheckInResult.Done)
    }

    /** Mapa de ruas / Ajustes: baixa já as ruas dos bairros onde você andou. */
    fun downloadStreets() = viewModelScope.launch {
        StreetRepository.requestIfMissing(ctx, settings.current().regionsWifiOnly, force = true)
    }

    /** Ajustes > Baixar agora: bairros da cidade onde está o último ponto gravado. */
    fun downloadRegionsHere() = viewModelScope.launch {
        val p = db.trackDao().latest()
        if (p == null) {
            RegionRepository.setStatusPublic("Grave algum ponto primeiro: o app baixa a cidade de onde você está.")
            return@launch
        }
        RegionRepository.request(ctx, p.lat, p.lon, settings.current().regionsWifiOnly, force = true)
    }

    fun setExplore3d(v: Boolean) = viewModelScope.launch { settings.setExplore3d(v) }
}
