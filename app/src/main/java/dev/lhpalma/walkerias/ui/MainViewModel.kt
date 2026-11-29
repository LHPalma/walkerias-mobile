package dev.lhpalma.walkerias.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.Effect
import dev.lhpalma.walkerias.data.EffectsMode
import dev.lhpalma.walkerias.data.ExploreRepository
import dev.lhpalma.walkerias.data.GoogleTimelineImporter
import dev.lhpalma.walkerias.data.MapMode
import dev.lhpalma.walkerias.data.ModeRepository
import dev.lhpalma.walkerias.data.PlaceNamer
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.data.Settings
import dev.lhpalma.walkerias.data.hotspots.HotspotRepository
import dev.lhpalma.walkerias.data.rail.RailRepository
import dev.lhpalma.walkerias.data.regions.RegionRepository
import dev.lhpalma.walkerias.data.streets.StreetRepository
import dev.lhpalma.walkerias.diag.Diagnostics
import dev.lhpalma.walkerias.diag.GpsGaps
import dev.lhpalma.walkerias.diag.HealthState
import dev.lhpalma.walkerias.diag.TrackingHealth
import dev.lhpalma.walkerias.domain.DayStats
import dev.lhpalma.walkerias.domain.StatsCalculator
import dev.lhpalma.walkerias.domain.YearSummary
import dev.lhpalma.walkerias.domain.YearSummaryCalculator
import dev.lhpalma.walkerias.domain.explore.ExploreSummary
import dev.lhpalma.walkerias.domain.hotspots.CheckInResult
import dev.lhpalma.walkerias.domain.hotspots.HotspotsSummary
import dev.lhpalma.walkerias.domain.rail.RailSummary
import dev.lhpalma.walkerias.domain.rail.StationState
import dev.lhpalma.walkerias.domain.streets.StreetsSummary
import dev.lhpalma.walkerias.location.DemoWalker
import dev.lhpalma.walkerias.location.Permissions
import dev.lhpalma.walkerias.location.TrackingService
import dev.lhpalma.walkerias.widget.WidgetUpdater
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.BitSet
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import org.maplibre.android.geometry.LatLng

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val ctx = application
    private val dao = ctx.app.database.trackDao()
    private val repo = ctx.app.settings
    private val timeline = ctx.app.database.timelineDao()

    val settings: StateFlow<Settings> =
        repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    val selectedDay = MutableStateFlow(LocalDate.now())

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayStats: StateFlow<DayStats> = selectedDay
        .flatMapLatest { dao.observeDay(it.toEpochDay()) }
        .map { StatsCalculator.compute(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DayStats.EMPTY)

    /** Trechos com meio de transporte do dia mostrado (Google ou detectados pelo app). */
    @OptIn(ExperimentalCoroutinesApi::class)
    val daySegments: StateFlow<List<ActivitySegment>> = selectedDay
        .flatMapLatest { timeline.observeSegments(it.toEpochDay(), it.toEpochDay()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // Detecta o meio de transporte do dia aberto sempre que chegam pontos novos.
        @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
        selectedDay
            .flatMapLatest { d -> dao.observeDay(d.toEpochDay()).map { pts -> d to pts } }
            .debounce(1_500)
            .onEach { (d, pts) ->
                if (pts.any { it.source == PointSource.APP || it.source == PointSource.DEMO }) {
                    ModeRepository.detectDay(ctx, d.toEpochDay())
                }
            }
            .flowOn(Dispatchers.Default)
            .launchIn(viewModelScope)
    }

    fun correctSegment(id: Long, mode: String) = viewModelScope.launch { timeline.correctMode(id, mode) }

    /** Dias que têm algum ponto gravado, para o calendário. */
    val daysWithData: StateFlow<Set<LocalDate>> = dao.observeDayCounts()
        .map { list -> list.map { LocalDate.ofEpochDay(it.day) }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Ano mostrado no seletor de dia e a distância de cada dia dele (para o mapa de calor). */
    val pickerYear = MutableStateFlow(LocalDate.now().year)


    private fun range(y: Int) = LocalDate.of(y, 1, 1).toEpochDay() to LocalDate.of(y, 12, 31).toEpochDay()

    @OptIn(ExperimentalCoroutinesApi::class)
    val pickerYearDistances: StateFlow<Map<LocalDate, Double>> = pickerYear
        .flatMapLatest { y ->
            val (f, t) = range(y)
            combine(dao.observeRange(f, t), timeline.observeSegments(f, t)) { pts, segs ->
                YearSummaryCalculator.dayDistances(pts, segs)
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Ano mostrado no Histórico e o resumo dele. */
    val historyYear = MutableStateFlow(LocalDate.now().year)

    @OptIn(ExperimentalCoroutinesApi::class)
    val historySummary: StateFlow<YearSummary?> = historyYear
        .flatMapLatest { y ->
            val (f, t) = range(y)
            val (pf, pt) = range(y - 1)
            combine(
                dao.observeRange(f, t), timeline.observeSegments(f, t), timeline.observeVisits(f, t),
                dao.observeRange(pf, pt), timeline.observeSegments(pf, pt),
            ) { pts, segs, visits, prevPts, prevSegs ->
                val prev = YearSummaryCalculator.dayDistances(prevPts, prevSegs).values.sum().takeIf { it > 0 }
                YearSummaryCalculator.compute(y, pts, segs, visits, prev)
            }.transformLatest { summary ->
                emit(summary)
                emit(withPlaceNames(summary))
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun showHistoryYear(year: Int) { historyYear.value = year }

    /** Busca bairro e cidade dos lugares e do ponto mais distante (com cache no banco). */
    private suspend fun withPlaceNames(s: YearSummary): YearSummary = s.copy(
        places = s.places.map { p -> PlaceNamer.name(ctx, p.lat, p.lon)?.let { p.copy(area = it.area, city = it.city) } ?: p },
        farthest = s.farthest?.let { f -> PlaceNamer.name(ctx, f.lat, f.lon)?.let { f.copy(city = it.city ?: it.area) } ?: f },
    )

    fun showPickerYear(year: Int) { pickerYear.value = year }

    fun selectDay(day: LocalDate) { selectedDay.value = minOf(day, LocalDate.now()) }
    fun shiftDay(delta: Long) = selectDay(selectedDay.value.plusDays(delta))

    val demoRunning = DemoWalker.running
    val demoProgress = DemoWalker.progress

    fun startDemo() { selectedDay.value = LocalDate.now(); DemoWalker.start(ctx) }
    fun stopDemo() = DemoWalker.stop()
    fun clearDemo() = viewModelScope.launch {
        DemoWalker.clear(ctx)
        ExploreRepository.rebuild(ctx.app.database, ctx, RegionRepository.load(ctx))
    }

    // ---------- Explorar ----------
    private val exploreDao = ctx.app.database.exploreDao()

    /** Quadrados liberados (para a névoa). */
    val exploreCells: StateFlow<Set<Long>> = exploreDao.observeCellIds()
        .map { it.toHashSet() as Set<Long> }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    val exploreSummary: StateFlow<ExploreSummary> = combine(
        RegionRepository.index, exploreDao.observeDistrictCounts(), exploreDao.observeVisits(), exploreCells,
    ) { index, counts, visits, cells ->
        ExploreSummary.of(
            index,
            counts.associate { it.district to (it.cells to it.path) },
            visits.associate { it.district to ((it.visitedMillis != null) to (it.passedMillis != null)) },
            cells.size,
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExploreSummary.EMPTY)

    val regionStatus: StateFlow<String?> = RegionRepository.status

    /** Ruas dos bairros baixados, com o quanto de cada uma foi andado. */
    val streetsSummary: StateFlow<StreetsSummary> = combine(
        StreetRepository.sets, exploreDao.observeStreetProgress(),
    ) { sets, rows ->
        StreetsSummary.of(
            sets, rows.associate { (it.district to it.street) to BitSet.valueOf(it.bits) },
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StreetsSummary.EMPTY)

    val streetStatus: StateFlow<String?> = StreetRepository.status

    // ---------- Saúde da gravação (para depurar) ----------
    private var restartedOnce = false
    val health: StateFlow<TrackingHealth> = flow {
        while (true) {
            emit(computeHealth())
            delay(20_000)
        }
    }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TrackingHealth())

    private suspend fun computeHealth(): TrackingHealth {
        val s = repo.current()
        val running = TrackingService.running
        // Ligado nos ajustes, mas o serviço sumiu: o sistema fechou o app. Religa uma vez.
        if (s.trackingEnabled && !running && !restartedOnce && Permissions.canTrack(ctx)) {
            restartedOnce = true
            Diagnostics.log(ctx, "SERVICO", "app aberto e o serviço não estava rodando: religando")
            runCatching { TrackingService.start(ctx) }
        }
        val today = LocalDate.now().toEpochDay()
        val points = dao.pointsOfDay(today).filter { it.source == PointSource.APP }
        val lastFix = maxOf(TrackingService.lastFixMillis, points.maxOfOrNull { it.timestamp } ?: 0L)
        val agoMin = if (lastFix == 0L) null else (System.currentTimeMillis() - lastFix) / 60_000
        val staleAfter = maxOf(10L, s.intervalSeconds * 5L / 60)
        val state = when {
            !s.trackingEnabled -> HealthState.OFF
            !running -> HealthState.STOPPED
            !TrackingService.gpsAvailable -> HealthState.NO_GPS
            !s.onlyWhenMoving && agoMin != null && agoMin > staleAfter -> HealthState.STALE
            else -> HealthState.OK
        }
        val crash = Diagnostics.recentCrash(ctx)?.let {
            Instant.ofEpochMilli(it.lastModified()).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
        }
        return TrackingHealth(
            state = state,
            batteryFree = Permissions.ignoresBatteryOptimizations(ctx),
            lastFixAgoMin = agoMin,
            gapsToday = GpsGaps.of(points),
            crashAt = crash,
            restarted = restartedOnce && running,
        )
    }

    /** Monta o .zip de diagnóstico e devolve o arquivo (a tela abre o compartilhar). */
    suspend fun exportDiagnostics(): File = Diagnostics.export(ctx)

    suspend fun diagnosticsStatus(): String = Diagnostics.status(ctx)

    // ---------- Linhas de trem e metrô ----------
    private val railDao = ctx.app.database.railDao()

    val railSummary: StateFlow<RailSummary> = combine(
        RailRepository.network, railDao.observeStations(), railDao.observeHops(),
    ) { net, st, hops ->
        RailSummary(
            net,
            st.associate { it.station to if (it.visitedMillis != null) StationState.VISITED else StationState.PASSED },
            st.mapNotNull { v -> v.visitedMillis?.let { v.station to it } }.toMap(),
            hops.map { it.line to it.hop }.toSet(),
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RailSummary.EMPTY)

    // ---------- Hotspots ----------
    private val hotspotDao = ctx.app.database.hotspotDao()

    val hotspotsSummary: StateFlow<HotspotsSummary> = combine(
        HotspotRepository.points, RegionRepository.index, hotspotDao.observeCounts(),
    ) { points, index, counts ->
        HotspotsSummary.of(
            points, { h -> index.find(h.lat, h.lon)?.id ?: 0L }, counts.associate { it.hotspot to (it.total to it.lastMillis) },
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HotspotsSummary.EMPTY)

    val checkIn = MutableStateFlow(CheckInState())

    /** Check-in com a posição de agora. */
    fun checkIn(id: String) = viewModelScope.launch {
        val h = HotspotRepository.points.value.firstOrNull { it.id == id } ?: return@launch
        checkIn.value = CheckInState(id, busy = true)
        val r = HotspotRepository.checkIn(ctx, hotspotDao, h)
        checkIn.value = CheckInState(id, busy = false, message = checkInText(r), ok = r == CheckInResult.Done)
    }

    private fun checkInText(r: CheckInResult) = when (r) {
        CheckInResult.Done -> "Check-in feito."
        CheckInResult.AlreadyToday -> "Você já fez check-in aqui hoje. Volte amanhã."
        is CheckInResult.TooFar ->
            "Você está a ${if (r.distM < 1000) "${r.distM} m" else "%.1f km".format(Locale.forLanguageTag("pt-BR"), r.distM / 1000.0)}. Chegue a ${r.reachM} m do lugar."
        is CheckInResult.BadFix -> "GPS impreciso agora (±${r.accuracyM} m). Tente de novo em céu aberto."
        CheckInResult.NoLocation -> "Não consegui sua posição. A localização do celular está ligada?"
        CheckInResult.NoPermission -> "Sem permissão de localização precisa. Libere nos ajustes do Android."
    }

    /** Mapa de ruas / Ajustes: baixa já as ruas dos bairros onde você andou. */
    fun downloadStreets() = viewModelScope.launch {
        StreetRepository.requestIfMissing(ctx, settings.value.regionsWifiOnly, force = true)
    }

    /** Último ponto gravado, para centralizar o Explorar e baixar a cidade de onde você está. */
    val lastPoint = MutableStateFlow<LatLng?>(null)

    init {
        viewModelScope.launch {
            StreetRepository.load(ctx, RegionRepository.load(ctx))
            HotspotRepository.load(ctx)
            RailRepository.load(ctx)
            dao.latest()?.let { lastPoint.value = LatLng(it.lat, it.lon) }
        }
    }

    fun setVehiclesDiscover(v: Boolean) = viewModelScope.launch {
        repo.setVehiclesDiscover(v)
        ExploreRepository.rebuild(ctx.app.database, ctx, RegionRepository.load(ctx))
    }

    fun setRegionsWifiOnly(v: Boolean) = viewModelScope.launch { repo.setRegionsWifiOnly(v) }
    fun setExplore3d(v: Boolean) = viewModelScope.launch { repo.setExplore3d(v) }
    fun setEffectsMode(m: EffectsMode) = viewModelScope.launch { repo.setEffectsMode(m) }
    fun setEffect(e: Effect, on: Boolean) = viewModelScope.launch { repo.setEffect(e, on) }

    /** Ajustes > Baixar agora: bairros da cidade onde está o último ponto gravado. */
    fun downloadRegionsHere() = viewModelScope.launch {
        val p = dao.latest()
        if (p == null) {
            RegionRepository.setStatusPublic("Grave algum ponto primeiro: o app baixa a cidade de onde você está.")
            return@launch
        }
        RegionRepository.request(ctx, p.lat, p.lon, settings.value.regionsWifiOnly, force = true)
    }

    /** Mensagem da importação do Google (null = nada em andamento ou feito). */
    val importStatus = MutableStateFlow<String?>(null)
    val importing = MutableStateFlow(false)

    fun importGoogle(uri: Uri) = viewModelScope.launch {
        importing.value = true
        importStatus.value = "Importando… arquivos grandes levam alguns segundos."
        importStatus.value = try {
            val r = GoogleTimelineImporter.import(ctx, uri)
            val fmt = DateTimeFormatter.ofPattern("dd/MM/yyyy")
            buildString {
                append("${r.points} pontos em ${r.days} dias")
                if (r.firstDay != null && r.lastDay != null) append(" (${r.firstDay.format(fmt)} a ${r.lastDay.format(fmt)})")
                append(".")
                if (r.skippedDays > 0) append(" ${r.skippedDays} dia(s) ignorado(s) por já terem gravação do app.")
            }
        } catch (e: Exception) {
            "Não deu para importar: ${e.message ?: "arquivo inválido"}"
        } finally {
            importing.value = false
        }
        WidgetUpdater.refreshNow(ctx)
    }

    fun clearImported() = viewModelScope.launch {
        dao.deleteBySource(PointSource.GOOGLE)
        timeline.deleteSegmentsBySource(PointSource.GOOGLE)
        timeline.deleteVisitsBySource(PointSource.GOOGLE)
        importStatus.value = "Dados importados do Google apagados."
        WidgetUpdater.refreshNow(ctx)
    }

    /** Debug: gera a caminhada de exemplo no dia de ontem e abre esse dia. */
    fun generateYesterday() = viewModelScope.launch {
        val yesterday = LocalDate.now().minusDays(1)
        DemoWalker.generateDay(ctx, yesterday)
        ExploreRepository.rebuild(ctx.app.database, ctx, RegionRepository.load(ctx))
        selectedDay.value = yesterday
        historyYear.value = yesterday.year
    }

    /** Debug: dia com a pé + ônibus + metrô ontem, para testar a detecção. */
    fun generateCommute() = viewModelScope.launch {
        val yesterday = LocalDate.now().minusDays(1)
        DemoWalker.generateCommuteDay(ctx, yesterday)
        ExploreRepository.rebuild(ctx.app.database, ctx, RegionRepository.load(ctx))
        selectedDay.value = yesterday
        historyYear.value = yesterday.year
    }

    val redetecting = MutableStateFlow(false)

    /** Debug: roda a detecção de novo em todos os dias gravados (mantém as correções). */
    fun redetectAll() = viewModelScope.launch {
        redetecting.value = true
        try { ModeRepository.backfill(ctx, force = true) } finally { redetecting.value = false }
    }

    fun startTracking() = TrackingService.start(ctx)
    fun stopTracking() = TrackingService.stop(ctx)

    fun setMapMode(mode: MapMode) = save { repo.setMapMode(mode) }
    fun setAutoZoom(zoom: Int) = save { repo.setAutoZoom(zoom) }
    fun setWidgetSameMode(v: Boolean) = save { repo.setWidgetSameMode(v) }
    fun setStreetNames(v: Boolean) = save { repo.setStreetNames(v) }
    fun setOnlyWhenMoving(v: Boolean) = save(restartTracking = true) { repo.setOnlyWhenMoving(v) }
    fun setInterval(seconds: Int) = save(restartTracking = true) { repo.setInterval(seconds) }

    fun deleteHistory() = viewModelScope.launch {
        dao.deleteAll()
        timeline.deleteAllSegments()
        timeline.deleteAllVisits()
        timeline.deleteAllHints()
        exploreDao.clearCells()
        exploreDao.clearVisits()
        exploreDao.clearAllStreets()
        hotspotDao.clear()
        railDao.clearStations(); railDao.clearHops()
        WidgetUpdater.refreshNow(ctx)
    }

    private fun save(restartTracking: Boolean = false, block: suspend () -> Unit) = viewModelScope.launch {
        block()
        WidgetUpdater.refreshNow(ctx)
        // O intervalo só vale para novas leituras: reinicia o pedido de localização.
        if (restartTracking && settings.value.trackingEnabled) TrackingService.start(ctx)
    }
}
