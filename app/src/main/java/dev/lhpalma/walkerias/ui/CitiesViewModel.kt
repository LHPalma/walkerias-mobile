package dev.lhpalma.walkerias.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lhpalma.walkerias.data.bus.BusRepository
import dev.lhpalma.walkerias.data.cities.CityRepository
import dev.lhpalma.walkerias.data.cities.CitySearchResult
import dev.lhpalma.walkerias.data.regions.RegionRepository
import dev.lhpalma.walkerias.data.streets.StreetRepository
import dev.lhpalma.walkerias.domain.regions.DistrictSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** O que uma cidade tem baixado. */
data class CityView(
    val set: DistrictSet,
    val streetsDone: Int,
    /** Cidade embutida, com as linhas de ônibus (GTFS). */
    val busLines: Boolean,
    /** Pontos de ônibus baixados do OSM (null = ainda não). */
    val busStops: Int?,
    /** Linhas do OSM e quantas delas vieram incompletas (entram com aviso). */
    val osmLines: Int = 0,
    val osmIncomplete: Int = 0,
)

data class CitySearch(val query: String = "", val busy: Boolean = false, val results: List<CitySearchResult> = emptyList(), val error: String? = null)

/** Tela CIDADES. */
class CitiesViewModel(application: Application) : AndroidViewModel(application) {
    private val ctx = application

    val cities: StateFlow<List<CityView>> = combine(RegionRepository.index, StreetRepository.sets, BusRepository.network) { index, streets, _ ->
        val bus = BusRepository.downloaded(ctx).associate { (area, n) ->
            val byCode = n.patterns.groupBy { it.code }
            area to Triple(n.stops.size, byCode.size, byCode.count { (_, ps) -> ps.all { it.incomplete } })
        }
        index.sets.map { s ->
            CityView(
                set = s,
                streetsDone = s.districts.count { it.id in streets },
                busLines = s.osmAreaId == RegionRepository.embeddedAreaId,
                busStops = bus[s.osmAreaId]?.first,
                osmLines = bus[s.osmAreaId]?.second ?: 0,
                osmIncomplete = bus[s.osmAreaId]?.third ?: 0,
            )
        }.sortedWith(compareByDescending<CityView> { it.busLines }.thenBy { it.set.city })
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val status = CityRepository.status
    val streetStatus = StreetRepository.status
    val search = MutableStateFlow(CitySearch())

    init {
        viewModelScope.launch {
            val index = RegionRepository.load(ctx)
            StreetRepository.load(ctx, index)
            BusRepository.load(ctx)
        }
    }

    fun setQuery(q: String) { search.value = search.value.copy(query = q) }

    fun runSearch() {
        val q = search.value.query.trim()
        if (q.length < 2) return
        search.value = search.value.copy(busy = true, error = null)
        viewModelScope.launch {
            search.value = runCatching { CityRepository.search(q) }.fold(
                { r -> search.value.copy(busy = false, results = r, error = if (r.isEmpty()) "Nenhuma cidade com esse nome." else null) },
                { e -> search.value.copy(busy = false, error = "Não consegui buscar agora (${e.message ?: e.javaClass.simpleName}).") },
            )
        }
    }

    /** A cidade do resultado já está baixada? */
    fun has(r: CitySearchResult) = RegionRepository.index.value.find(r.lat, r.lon) != null

    fun add(r: CitySearchResult) {
        CityRepository.add(ctx, r)
        search.value = CitySearch()
    }

    fun downloadStreets(c: CityView) = CityRepository.downloadStreets(ctx, c.set)
    fun downloadBus(c: CityView) = CityRepository.downloadBus(ctx, c.set)
}
