package dev.lhpalma.walkerias.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.Summaries
import dev.lhpalma.walkerias.data.bus.BusRepository
import dev.lhpalma.walkerias.data.hotspots.HotspotRepository
import dev.lhpalma.walkerias.data.profile.AchievementUnlock
import dev.lhpalma.walkerias.data.rail.RailRepository
import dev.lhpalma.walkerias.data.regions.RegionRepository
import dev.lhpalma.walkerias.data.streets.StreetRepository
import dev.lhpalma.walkerias.domain.bus.BusSummary
import dev.lhpalma.walkerias.domain.hotspots.HotspotsSummary
import dev.lhpalma.walkerias.domain.profile.ProfileSummary
import dev.lhpalma.walkerias.domain.rail.RailSummary
import dev.lhpalma.walkerias.domain.regions.Neighbors
import dev.lhpalma.walkerias.domain.streets.StreetsSummary
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Aba PERFIL: números de tudo que foi coletado e as conquistas. */
class ProfileViewModel(application: Application) : AndroidViewModel(application) {
    private val ctx = application
    private val db = ctx.app.database
    private val profileDao = db.profileDao()
    private val exploreDao = db.exploreDao()
    private val railDao = db.railDao()

    /** Vizinhos de cada bairro: caro, então só quando os bairros mudam. */
    private val neighbors = RegionRepository.index
        .map { it to Neighbors.of(it) }
        .flowOn(Dispatchers.Default)

    private val streets = combine(StreetRepository.sets, exploreDao.observeStreetProgress()) { sets, rows -> Summaries.streets(sets, rows) }
    private val rail = combine(RailRepository.network, railDao.observeStations(), railDao.observeHops()) { net, st, hops -> Summaries.rail(net, st, hops) }
    private val hotspots = combine(HotspotRepository.points, RegionRepository.index, db.hotspotDao().observeCounts()) { p, i, c -> Summaries.hotspots(p, i, c) }
    private val explore = combine(neighbors, exploreDao.observeVisits(), exploreDao.observeCellCount()) { n, v, c -> Triple(n, v, c) }
    private val bus = combine(
        BusRepository.network, db.busDao().observeStops(), db.busDao().observeCheckIns(), db.busDao().observeHops(),
        combine(db.busDao().observePending(), db.busDao().observeLabels()) { p, l -> p to l },
    ) { n, s, c, h, (p, l) -> Summaries.bus(n, s, c, h, p, l) }
    private val collections = combine(streets, rail, hotspots, bus) { st, rl, hs, bs -> listOf(st, rl, hs, bs) }
    private val days = combine(profileDao.observeFacts(), db.trackDao().observeAppDays(), profileDao.observeUnlocks()) { f, d, u -> Triple(f, d, u) }

    val summary: StateFlow<ProfileSummary> = combine(days, explore, collections) { (facts, days, unlocks), (n, visits, cells), c ->
        Summaries.profile(
            facts, days, LocalDate.now().toEpochDay(), n.first, n.second, visits, cells,
            c[0] as StreetsSummary, c[1] as RailSummary, c[2] as HotspotsSummary, unlocks, c[3] as BusSummary,
        )
    }.flowOn(Dispatchers.Default)
        .onEach { unlockNew(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileSummary.EMPTY)

    init {
        viewModelScope.launch {
            StreetRepository.load(ctx, RegionRepository.load(ctx))
            HotspotRepository.load(ctx)
            RailRepository.load(ctx)
            BusRepository.load(ctx)
        }
    }

    /** Grava a data das conquistas que acabaram de ser desbloqueadas (na ordem da lista). */
    private suspend fun unlockNew(s: ProfileSummary) {
        val fresh = s.achievements.filter { it.done && it.achievement.id !in s.unlocked }
        if (fresh.isEmpty()) return
        val now = System.currentTimeMillis()
        profileDao.unlock(fresh.mapIndexed { i, st -> AchievementUnlock(st.achievement.id, now - (fresh.size - i)) })
    }

    fun setName(name: String) = viewModelScope.launch { ctx.app.settings.setProfileName(name) }
}
