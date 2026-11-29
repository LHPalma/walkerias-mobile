package dev.lhpalma.walkerias.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.GoogleTimelineImporter
import dev.lhpalma.walkerias.data.ExploreRepository
import dev.lhpalma.walkerias.data.ModeRepository
import dev.lhpalma.walkerias.data.regions.RegionRepository
import dev.lhpalma.walkerias.domain.explore.ExploreSummary
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.data.PlaceNamer
import dev.lhpalma.walkerias.domain.YearSummary
import dev.lhpalma.walkerias.domain.YearSummaryCalculator
import dev.lhpalma.walkerias.data.MapMode
import dev.lhpalma.walkerias.data.Settings
import dev.lhpalma.walkerias.domain.DayStats
import dev.lhpalma.walkerias.domain.StatsCalculator
import dev.lhpalma.walkerias.location.DemoWalker
import dev.lhpalma.walkerias.location.TrackingService
import dev.lhpalma.walkerias.widget.WidgetUpdater
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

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
        @OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
        selectedDay
            .flatMapLatest { d -> dao.observeDay(d.toEpochDay()).map { pts -> d to pts } }
            .debounce(1_500)
            .onEach { (d, pts) ->
                if (pts.any { it.source == PointSource.APP || it.source == PointSource.DEMO }) {
                    ModeRepository.detectDay(ctx, d.toEpochDay())
                }
            }
            .flowOn(kotlinx.coroutines.Dispatchers.Default)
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
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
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
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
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
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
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
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExploreSummary.EMPTY)

    val regionStatus: StateFlow<String?> = RegionRepository.status

    /** Ruas dos bairros baixados, com o quanto de cada uma foi andado. */
    val streetsSummary: StateFlow<dev.lhpalma.walkerias.domain.streets.StreetsSummary> = combine(
        dev.lhpalma.walkerias.data.streets.StreetRepository.sets, exploreDao.observeStreetProgress(),
    ) { sets, rows ->
        dev.lhpalma.walkerias.domain.streets.StreetsSummary.of(
            sets, rows.associate { (it.district to it.street) to java.util.BitSet.valueOf(it.bits) },
        )
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), dev.lhpalma.walkerias.domain.streets.StreetsSummary.EMPTY)

    val streetStatus: StateFlow<String?> = dev.lhpalma.walkerias.data.streets.StreetRepository.status

    // ---------- Saúde da gravação (para depurar) ----------
    private var restartedOnce = false
    val health: StateFlow<dev.lhpalma.walkerias.diag.TrackingHealth> = kotlinx.coroutines.flow.flow {
        while (true) {
            emit(computeHealth())
            kotlinx.coroutines.delay(20_000)
        }
    }.flowOn(kotlinx.coroutines.Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), dev.lhpalma.walkerias.diag.TrackingHealth())

    private suspend fun computeHealth(): dev.lhpalma.walkerias.diag.TrackingHealth {
        val s = repo.current()
        val running = dev.lhpalma.walkerias.location.TrackingService.running
        // Ligado nos ajustes, mas o serviço sumiu: o sistema fechou o app. Religa uma vez.
        if (s.trackingEnabled && !running && !restartedOnce && dev.lhpalma.walkerias.location.Permissions.canTrack(ctx)) {
            restartedOnce = true
            dev.lhpalma.walkerias.diag.Diagnostics.log(ctx, "SERVICO", "app aberto e o serviço não estava rodando: religando")
            runCatching { dev.lhpalma.walkerias.location.TrackingService.start(ctx) }
        }
        val today = java.time.LocalDate.now().toEpochDay()
        val points = dao.pointsOfDay(today).filter { it.source == dev.lhpalma.walkerias.data.PointSource.APP }
        val lastFix = maxOf(dev.lhpalma.walkerias.location.TrackingService.lastFixMillis, points.maxOfOrNull { it.timestamp } ?: 0L)
        val agoMin = if (lastFix == 0L) null else (System.currentTimeMillis() - lastFix) / 60_000
        val staleAfter = maxOf(10L, s.intervalSeconds * 5L / 60)
        val state = when {
            !s.trackingEnabled -> dev.lhpalma.walkerias.diag.HealthState.OFF
            !running -> dev.lhpalma.walkerias.diag.HealthState.STOPPED
            !dev.lhpalma.walkerias.location.TrackingService.gpsAvailable -> dev.lhpalma.walkerias.diag.HealthState.NO_GPS
            !s.onlyWhenMoving && agoMin != null && agoMin > staleAfter -> dev.lhpalma.walkerias.diag.HealthState.STALE
            else -> dev.lhpalma.walkerias.diag.HealthState.OK
        }
        val crash = dev.lhpalma.walkerias.diag.Diagnostics.recentCrash(ctx)?.let {
            java.time.Instant.ofEpochMilli(it.lastModified()).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        }
        return dev.lhpalma.walkerias.diag.TrackingHealth(
            state = state,
            batteryFree = dev.lhpalma.walkerias.location.Permissions.ignoresBatteryOptimizations(ctx),
            lastFixAgoMin = agoMin,
            gapsToday = dev.lhpalma.walkerias.diag.GpsGaps.of(points),
            crashAt = crash,
            restarted = restartedOnce && running,
        )
    }

    /** Monta o .zip de diagnóstico e devolve o arquivo (a tela abre o compartilhar). */
    suspend fun exportDiagnostics(): java.io.File = dev.lhpalma.walkerias.diag.Diagnostics.export(ctx)

    suspend fun diagnosticsStatus(): String = dev.lhpalma.walkerias.diag.Diagnostics.status(ctx)

    // ---------- Linhas de trem e metrô ----------
    private val railDao = ctx.app.database.railDao()

    val railSummary: StateFlow<dev.lhpalma.walkerias.domain.rail.RailSummary> = combine(
        dev.lhpalma.walkerias.data.rail.RailRepository.network, railDao.observeStations(), railDao.observeHops(),
    ) { net, st, hops ->
        dev.lhpalma.walkerias.domain.rail.RailSummary(
            net,
            st.associate { it.station to if (it.visitedMillis != null) dev.lhpalma.walkerias.domain.rail.StationState.VISITED else dev.lhpalma.walkerias.domain.rail.StationState.PASSED },
            st.mapNotNull { v -> v.visitedMillis?.let { v.station to it } }.toMap(),
            hops.map { it.line to it.hop }.toSet(),
        )
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), dev.lhpalma.walkerias.domain.rail.RailSummary.EMPTY)

    // ---------- Hotspots ----------
    private val hotspotDao = ctx.app.database.hotspotDao()

    val hotspotsSummary: StateFlow<dev.lhpalma.walkerias.domain.hotspots.HotspotsSummary> = combine(
        dev.lhpalma.walkerias.data.hotspots.HotspotRepository.points, RegionRepository.index, hotspotDao.observeCounts(),
    ) { points, index, counts ->
        dev.lhpalma.walkerias.domain.hotspots.HotspotsSummary.of(
            points, { h -> index.find(h.lat, h.lon)?.id ?: 0L }, counts.associate { it.hotspot to (it.total to it.lastMillis) },
        )
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), dev.lhpalma.walkerias.domain.hotspots.HotspotsSummary.EMPTY)

    val checkIn = MutableStateFlow(CheckInState())

    /** Check-in com a posição de agora. */
    fun checkIn(id: String) = viewModelScope.launch {
        val h = dev.lhpalma.walkerias.data.hotspots.HotspotRepository.points.value.firstOrNull { it.id == id } ?: return@launch
        checkIn.value = CheckInState(id, busy = true)
        val r = dev.lhpalma.walkerias.data.hotspots.HotspotRepository.checkIn(ctx, hotspotDao, h)
        checkIn.value = CheckInState(id, busy = false, message = checkInText(r), ok = r == dev.lhpalma.walkerias.domain.hotspots.CheckInResult.Done)
    }

    private fun checkInText(r: dev.lhpalma.walkerias.domain.hotspots.CheckInResult) = when (r) {
        dev.lhpalma.walkerias.domain.hotspots.CheckInResult.Done -> "Check-in feito."
        dev.lhpalma.walkerias.domain.hotspots.CheckInResult.AlreadyToday -> "Você já fez check-in aqui hoje. Volte amanhã."
        is dev.lhpalma.walkerias.domain.hotspots.CheckInResult.TooFar ->
            "Você está a ${if (r.distM < 1000) "${r.distM} m" else "%.1f km".format(java.util.Locale.forLanguageTag("pt-BR"), r.distM / 1000.0)}. Chegue a ${r.reachM} m do lugar."
        is dev.lhpalma.walkerias.domain.hotspots.CheckInResult.BadFix -> "GPS impreciso agora (±${r.accuracyM} m). Tente de novo em céu aberto."
        dev.lhpalma.walkerias.domain.hotspots.CheckInResult.NoLocation -> "Não consegui sua posição. A localização do celular está ligada?"
        dev.lhpalma.walkerias.domain.hotspots.CheckInResult.NoPermission -> "Sem permissão de localização precisa. Libere nos ajustes do Android."
    }

    /** Mapa de ruas / Ajustes: baixa já as ruas dos bairros onde você andou. */
    fun downloadStreets() = viewModelScope.launch {
        dev.lhpalma.walkerias.data.streets.StreetRepository.requestIfMissing(ctx, settings.value.regionsWifiOnly, force = true)
    }

    /** Último ponto gravado, para centralizar o Explorar e baixar a cidade de onde você está. */
    val lastPoint = MutableStateFlow<org.maplibre.android.geometry.LatLng?>(null)

    init {
        viewModelScope.launch {
            dev.lhpalma.walkerias.data.streets.StreetRepository.load(ctx, RegionRepository.load(ctx))
            dev.lhpalma.walkerias.data.hotspots.HotspotRepository.load(ctx)
            dev.lhpalma.walkerias.data.rail.RailRepository.load(ctx)
            dao.latest()?.let { lastPoint.value = org.maplibre.android.geometry.LatLng(it.lat, it.lon) }
        }
    }

    fun setVehiclesDiscover(v: Boolean) = viewModelScope.launch {
        repo.setVehiclesDiscover(v)
        ExploreRepository.rebuild(ctx.app.database, ctx, RegionRepository.load(ctx))
    }

    fun setRegionsWifiOnly(v: Boolean) = viewModelScope.launch { repo.setRegionsWifiOnly(v) }
    fun setExplore3d(v: Boolean) = viewModelScope.launch { repo.setExplore3d(v) }
    fun setEffectsMode(m: dev.lhpalma.walkerias.data.EffectsMode) = viewModelScope.launch { repo.setEffectsMode(m) }
    fun setEffect(e: dev.lhpalma.walkerias.data.Effect, on: Boolean) = viewModelScope.launch { repo.setEffect(e, on) }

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

    fun importGoogle(uri: android.net.Uri) = viewModelScope.launch {
        importing.value = true
        importStatus.value = "Importando… arquivos grandes levam alguns segundos."
        importStatus.value = try {
            val r = GoogleTimelineImporter.import(ctx, uri)
            val fmt = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")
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
        dao.deleteBySource(dev.lhpalma.walkerias.data.PointSource.GOOGLE)
        timeline.deleteSegmentsBySource(dev.lhpalma.walkerias.data.PointSource.GOOGLE)
        timeline.deleteVisitsBySource(dev.lhpalma.walkerias.data.PointSource.GOOGLE)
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
