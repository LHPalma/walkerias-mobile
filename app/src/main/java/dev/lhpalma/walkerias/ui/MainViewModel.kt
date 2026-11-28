package dev.lhpalma.walkerias.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.GoogleTimelineImporter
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
import kotlinx.coroutines.flow.flatMapLatest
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

    val settings: StateFlow<Settings> =
        repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, Settings())

    val selectedDay = MutableStateFlow(LocalDate.now())
    val shownMonth = MutableStateFlow(YearMonth.now())

    @OptIn(ExperimentalCoroutinesApi::class)
    val dayStats: StateFlow<DayStats> = selectedDay
        .flatMapLatest { dao.observeDay(it.toEpochDay()) }
        .map { StatsCalculator.compute(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DayStats.EMPTY)

    /** Distância por dia do mês mostrado no Histórico. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val monthDistances: StateFlow<Map<LocalDate, Double>> = shownMonth
        .flatMapLatest { ym ->
            dao.observeRange(ym.atDay(1).toEpochDay(), ym.atEndOfMonth().toEpochDay())
        }
        .map { points ->
            points.groupBy { it.day }.mapKeys { LocalDate.ofEpochDay(it.key) }
                .mapValues { StatsCalculator.compute(it.value).distanceMeters }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Dias que têm algum ponto gravado, para o calendário. */
    val daysWithData: StateFlow<Set<LocalDate>> = dao.observeDayCounts()
        .map { list -> list.map { LocalDate.ofEpochDay(it.day) }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Ano mostrado no seletor de dia e a distância de cada dia dele (para o mapa de calor). */
    val pickerYear = MutableStateFlow(LocalDate.now().year)

    @OptIn(ExperimentalCoroutinesApi::class)
    val pickerYearDistances: StateFlow<Map<LocalDate, Double>> = pickerYear
        .flatMapLatest { y ->
            dao.observeRange(LocalDate.of(y, 1, 1).toEpochDay(), LocalDate.of(y, 12, 31).toEpochDay())
        }
        .map { points ->
            points.groupBy { it.day }.mapKeys { LocalDate.ofEpochDay(it.key) }
                .mapValues { StatsCalculator.compute(it.value).distanceMeters }
        }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    fun showPickerYear(year: Int) { pickerYear.value = year }

    fun selectDay(day: LocalDate) { selectedDay.value = minOf(day, LocalDate.now()) }
    fun shiftDay(delta: Long) = selectDay(selectedDay.value.plusDays(delta))
    fun shiftMonth(delta: Long) {
        val next = shownMonth.value.plusMonths(delta)
        if (!next.isAfter(YearMonth.now())) shownMonth.value = next
    }

    val demoRunning = DemoWalker.running
    val demoProgress = DemoWalker.progress

    fun startDemo() { selectedDay.value = LocalDate.now(); DemoWalker.start(ctx) }
    fun stopDemo() = DemoWalker.stop()
    fun clearDemo() = viewModelScope.launch { DemoWalker.clear(ctx) }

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
        importStatus.value = "Dados importados do Google apagados."
        WidgetUpdater.refreshNow(ctx)
    }

    /** Debug: gera a caminhada de exemplo no dia de ontem e abre esse dia. */
    fun generateYesterday() = viewModelScope.launch {
        val yesterday = LocalDate.now().minusDays(1)
        DemoWalker.generateDay(ctx, yesterday)
        selectedDay.value = yesterday
        shownMonth.value = YearMonth.from(yesterday)
    }

    fun startTracking() = TrackingService.start(ctx)
    fun stopTracking() = TrackingService.stop(ctx)

    fun setMapMode(mode: MapMode) = save { repo.setMapMode(mode) }
    fun setAutoZoom(zoom: Int) = save { repo.setAutoZoom(zoom) }
    fun setWidgetSameMode(v: Boolean) = save { repo.setWidgetSameMode(v) }
    fun setOnlyWhenMoving(v: Boolean) = save(restartTracking = true) { repo.setOnlyWhenMoving(v) }
    fun setInterval(seconds: Int) = save(restartTracking = true) { repo.setInterval(seconds) }

    fun deleteHistory() = viewModelScope.launch {
        dao.deleteAll()
        WidgetUpdater.refreshNow(ctx)
    }

    private fun save(restartTracking: Boolean = false, block: suspend () -> Unit) = viewModelScope.launch {
        block()
        WidgetUpdater.refreshNow(ctx)
        // O intervalo só vale para novas leituras: reinicia o pedido de localização.
        if (restartTracking && settings.value.trackingEnabled) TrackingService.start(ctx)
    }
}
