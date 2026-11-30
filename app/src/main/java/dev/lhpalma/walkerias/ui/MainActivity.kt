package dev.lhpalma.walkerias.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lhpalma.walkerias.data.regions.RegionRepository
import dev.lhpalma.walkerias.location.MotionHints
import dev.lhpalma.walkerias.location.Permissions
import dev.lhpalma.walkerias.ui.components.Tab
import dev.lhpalma.walkerias.ui.components.TabBar
import dev.lhpalma.walkerias.ui.components.TopBar
import dev.lhpalma.walkerias.ui.theme.Walkerias
import dev.lhpalma.walkerias.ui.theme.WalkeriasTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val explore: ExploreViewModel by viewModels()
    private val diag: DiagnosticsViewModel by viewModels()
    private val profile: ProfileViewModel by viewModels()
    private val cities: CitiesViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { WalkeriasTheme { WalkeriasRoot(vm, explore, diag, profile, cities) } }
    }
}

@Composable
private fun WalkeriasRoot(vm: MainViewModel, explore: ExploreViewModel, diag: DiagnosticsViewModel, profile: ProfileViewModel, cities: CitiesViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val day by vm.selectedDay.collectAsStateWithLifecycle()
    val stats by vm.dayStats.collectAsStateWithLifecycle()
    val demoRunning by vm.demoRunning.collectAsStateWithLifecycle()
    val demoProgress by vm.demoProgress.collectAsStateWithLifecycle()
    val importing by vm.importing.collectAsStateWithLifecycle()
    val daysWithData by vm.daysWithData.collectAsStateWithLifecycle()
    val yearDistances by vm.pickerYearDistances.collectAsStateWithLifecycle()
    val historyYear by vm.historyYear.collectAsStateWithLifecycle()
    val historySummary by vm.historySummary.collectAsStateWithLifecycle()
    val importStatus by vm.importStatus.collectAsStateWithLifecycle()
    val redetecting by vm.redetecting.collectAsStateWithLifecycle()
    val daySegments by vm.daySegments.collectAsStateWithLifecycle()
    val exploreSummary by explore.summary.collectAsStateWithLifecycle()
    val exploreCells by explore.cells.collectAsStateWithLifecycle()
    val lastPoint by explore.lastPoint.collectAsStateWithLifecycle()
    val regionStatus by explore.regionStatus.collectAsStateWithLifecycle()
    val streetsSummary by explore.streets.collectAsStateWithLifecycle()
    val streetStatus by explore.streetStatus.collectAsStateWithLifecycle()
    val hotspotsSummary by explore.hotspots.collectAsStateWithLifecycle()
    val checkIn by explore.checkIn.collectAsStateWithLifecycle()
    val railSummary by explore.rail.collectAsStateWithLifecycle()
    val busSummary by explore.bus.collectAsStateWithLifecycle()
    val busMessage by explore.busMessage.collectAsStateWithLifecycle()
    val busBusy by explore.busBusy.collectAsStateWithLifecycle()
    val health by diag.health.collectAsStateWithLifecycle()
    val profileSummary by profile.summary.collectAsStateWithLifecycle()
    val cityList by cities.cities.collectAsStateWithLifecycle()
    val citySearch by cities.search.collectAsStateWithLifecycle()
    val cityStatus by cities.status.collectAsStateWithLifecycle()
    var citiesOpen by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(Tab.HOJE) }
    var showSetup by rememberSaveable { mutableStateOf(!Permissions.canTrack(context)) }

    Box(Modifier.fillMaxSize().background(Walkerias.Bg).safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            TopBar(health.state.label, on = settings.trackingEnabled, alert = health.state.alert)
            if (showSetup) {
                AtivarScreen(onStart = {
                    vm.startTracking()
                    showSetup = false
                })
                return@Column
            }
            TabBar(tab) { tab = it }
            when (tab) {
                Tab.HOJE -> HojeScreen(
                    day = day, stats = stats, settings = settings,
                    onShiftDay = vm::shiftDay,
                    onToggleTracking = {
                        when {
                            settings.trackingEnabled -> vm.stopTracking()
                            Permissions.canTrack(context) -> vm.startTracking()
                            else -> showSetup = true
                        }
                    },
                    demoRunning = demoRunning,
                    demoProgress = demoProgress,
                    onToggleDemo = { if (demoRunning) vm.stopDemo() else vm.startDemo() },
                    daysWithData = daysWithData,
                    onPickDay = vm::selectDay,
                    yearDistances = yearDistances,
                    onPickerYear = vm::showPickerYear,
                    segments = daySegments,
                    onCorrectSegment = vm::correctSegment,
                    health = health,
                )
                Tab.EXPLORAR -> ExploreScreen(
                    summary = exploreSummary, cells = exploreCells, settings = settings, here = lastPoint,
                    streets = streetsSummary, streetStatus = streetStatus, onDownloadStreets = { explore.downloadStreets() },
                    hotspots = hotspotsSummary, checkIn = checkIn, onCheckIn = explore::checkIn,
                    onToggle3d = { explore.setExplore3d(!settings.explore3d) },
                    rail = railSummary,
                    bus = busSummary, busMessage = busMessage, busBusy = busBusy,
                    onBusDecide = explore::busDecide, onBusUndo = explore::busUndo,
                    onBusCheckIn = explore::busCheckIn, onBusDismiss = explore::dismissBusMessage,
                )
                Tab.HISTORICO -> HistoricoScreen(
                    year = historyYear,
                    summary = historySummary,
                    daysWithData = daysWithData,
                    onYear = vm::showHistoryYear,
                    onOpenDay = { vm.selectDay(it); tab = Tab.HOJE },
                    yearDistances = yearDistances,
                    onPickerYear = vm::showPickerYear,
                )
                Tab.PERFIL -> ProfileScreen(summary = profileSummary, name = settings.profileName, onName = profile::setName)
                Tab.AJUSTES -> if (citiesOpen) {
                    BackHandler { citiesOpen = false }
                    CitiesScreen(
                        cities = cityList, search = citySearch, status = cityStatus, streetStatus = streetStatus,
                        isDownloaded = cities::has, onQuery = cities::setQuery, onSearch = cities::runSearch, onAdd = cities::add,
                        onStreets = cities::downloadStreets, onBus = cities::downloadBus, onBack = { citiesOpen = false },
                    )
                } else AjustesScreen(
                    settings = settings,
                    onMapMode = vm::setMapMode,
                    onAutoZoom = vm::setAutoZoom,
                    onWidgetSameMode = vm::setWidgetSameMode,
                    onStreetNames = vm::setStreetNames,
                    onInterval = vm::setInterval,
                    onOnlyMoving = vm::setOnlyWhenMoving,
                    onDeleteHistory = vm::deleteHistory,
                    onClearDemo = { vm.clearDemo() },
                    onGenerateYesterday = { vm.generateYesterday(); tab = Tab.HOJE },
                    onLiveDemo = { vm.startDemo(); tab = Tab.HOJE },
                    demoRunning = demoRunning,
                    onImportGoogle = vm::importGoogle,
                    onClearImported = { vm.clearImported() },
                    importing = importing,
                    importStatus = importStatus,
                    onGenerateCommute = { vm.generateCommute(); tab = Tab.HOJE },
                    onRedetect = { vm.redetectAll() },
                    redetecting = redetecting,
                    onMotionGranted = { if (settings.trackingEnabled) MotionHints.register(context) },
                    onVehiclesDiscover = vm::setVehiclesDiscover,
                    onRegionsWifiOnly = vm::setRegionsWifiOnly,
                    onEffectsMode = vm::setEffectsMode,
                    onEffect = vm::setEffect,
                    onDownloadRegions = { explore.downloadRegionsHere() },
                    onOpenCities = { citiesOpen = true },
                    regionStatus = regionStatus,
                    onDownloadStreets = { explore.downloadStreets() },
                    streetStatus = streetStatus,
                    health = health,
                    onExportDiagnostics = {
                        scope.launch {
                            val f = diag.export()
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
                            val send = Intent(Intent.ACTION_SEND)
                                .setType("application/zip")
                                .putExtra(Intent.EXTRA_STREAM, uri)
                                .putExtra(Intent.EXTRA_SUBJECT, f.name)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(send, "Mandar diagnóstico"))
                        }
                    },
                    diagnosticsStatus = { diag.status() },
                    regionSummary = remember(regionStatus, exploreSummary) { RegionRepository.summary() },
                )
            }
        }
    }
}
