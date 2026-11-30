package dev.lhpalma.walkerias.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.Effect
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.data.Settings
import dev.lhpalma.walkerias.diag.TrackingHealth
import dev.lhpalma.walkerias.domain.DayStats
import dev.lhpalma.walkerias.domain.Format
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.StatsCalculator
import dev.lhpalma.walkerias.domain.Stop
import dev.lhpalma.walkerias.domain.YearSummaryCalculator
import dev.lhpalma.walkerias.location.Permissions
import dev.lhpalma.walkerias.ui.components.BlockButton
import dev.lhpalma.walkerias.ui.components.DayPickerSheet
import dev.lhpalma.walkerias.ui.components.PixelArrow
import dev.lhpalma.walkerias.ui.components.SectionLabel
import dev.lhpalma.walkerias.ui.components.Tile
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import org.maplibre.android.geometry.LatLng

private val pt = Locale.forLanguageTag("pt-BR")
private val dayFmt = DateTimeFormatter.ofPattern("EEE dd.MM.yyyy", pt)
private val hm = DateTimeFormatter.ofPattern("HH:mm")
private fun Long.hhmm() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).format(hm)

@Composable
fun HojeScreen(
    day: LocalDate,
    stats: DayStats,
    settings: Settings,
    onShiftDay: (Long) -> Unit,
    onToggleTracking: () -> Unit,
    demoRunning: Boolean = false,
    demoProgress: Float = 0f,
    onToggleDemo: () -> Unit = {},
    daysWithData: Set<LocalDate> = emptySet(),
    onPickDay: (LocalDate) -> Unit = {},
    yearDistances: Map<LocalDate, Double> = emptyMap(),
    onPickerYear: (Int) -> Unit = {},
    segments: List<ActivitySegment> = emptyList(),
    onCorrectSegment: (Long, String) -> Unit = { _, _ -> },
    health: TrackingHealth = TrackingHealth(),
) {
    val isToday = day == LocalDate.now()
    var showPicker by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ActivitySegment?>(null) }
    editing?.let { seg ->
        ModeSheet(current = seg.mode, onPick = { onCorrectSegment(seg.id, it); editing = null }, onDismiss = { editing = null })
    }
    if (showPicker) {
        DayPickerSheet(
            initial = day, daysWithData = daysWithData, yearDistances = yearDistances,
            onYearShown = onPickerYear, onPick = onPickDay, onDismiss = { showPicker = false }
        )
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            PixelArrow(left = true, enabled = true, description = "Dia anterior") { onShiftDay(-1) }
            // Toque na data: abre o calendário.
            Row(
                Modifier.weight(1f).heightIn(min = 44.dp)
                    .clickable(role = Role.Button, onClickLabel = "Escolher dia no calendário") { showPicker = true },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
            ) {
                Text(day.format(dayFmt).uppercase(pt), style = Walkerias.body.copy(fontSize = 13.sp))
                Spacer(Modifier.size(8.dp))
                CalendarIcon()
            }
            PixelArrow(left = false, enabled = !isToday, description = "Próximo dia") { onShiftDay(1) }
        }

        // Hoje: posição atual para o pin (sem rota) e para o botão de centralizar.
        val here = rememberHere(active = isToday)
        Box(
            Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(300.dp)
                .border(1.dp, Walkerias.Line).background(Walkerias.Panel)
        ) {
            if (stats.isEmpty && !isToday) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("NADA GRAVADO NESTE DIA", style = Walkerias.pixel.copy(color = Walkerias.Muted))
                }
            } else {
                // Hoje sem rota: mapa aberto com o pin de onde você está.
                RouteMap(
                    stats = stats, mode = settings.mapMode, autoZoom = settings.autoZoom,
                    showNow = isToday && (settings.trackingEnabled || demoRunning),
                    here = here, fitKey = day, streetNames = settings.streetNames,
                    animateCamera = Effect.CAMERA in settings.effects, modifier = Modifier.fillMaxSize()
                )
                val chip = when {
                    demoRunning -> "SIMULANDO ${(demoProgress * 100).toInt()}%"
                    stats.isEmpty && settings.trackingEnabled -> "AGUARDANDO O 1º PONTO"
                    stats.isEmpty -> "VOCÊ ESTÁ AQUI"
                    stats.path.any { it.source == PointSource.GOOGLE } -> "GOOGLE · ${stats.path.size} PONTOS"
                    else -> "${stats.path.size} PONTOS"
                }
                Text(
                    chip, style = Walkerias.small.copy(fontSize = 10.sp, color = Walkerias.TextSoft),
                    modifier = Modifier.padding(8.dp).background(Walkerias.Bg).border(1.dp, Walkerias.Line).padding(horizontal = 6.dp, vertical = 2.dp)
                )
                if (stats.isEmpty && here == null) {
                    Text(
                        "Buscando sua posição…", style = Walkerias.small,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
            }
        }
        if (isToday && stats.isEmpty) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    if (settings.trackingEnabled)
                        "Gravando. Dentro de casa o GPS costuma ser impreciso e o app descarta essas leituras; a rota aparece quando você se movimentar."
                    else "Inicie a gravação para ver a rota aqui.",
                    style = Walkerias.small
                )
            }
        }
        if (isToday && (stats.isEmpty || demoRunning)) {
            BlockButton(
                text = if (demoRunning) "PARAR SIMULAÇÃO" else "SIMULAR CAMINHADA",
                onClick = onToggleDemo, primary = false,
                modifier = Modifier.padding(horizontal = 12.dp).fillMaxWidth()
            )
        }

        if (isToday) HealthCard(health, settings.trackingEnabled, Modifier.padding(horizontal = 12.dp, vertical = 6.dp))

        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tile("DISTANCIA", Format.km(stats.distanceMeters), "km", Modifier.weight(2f), big = true)
                Tile("PARADAS", stats.stops.size.toString(), modifier = Modifier.weight(1f), big = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Tile("MOVIMENTO", Format.duration(stats.movingMillis), modifier = Modifier.weight(1f))
                if (isToday) {
                    BlockButton(
                        text = if (settings.trackingEnabled) "PAUSAR" else "GRAVAR",
                        onClick = onToggleTracking,
                        primary = !settings.trackingEnabled,
                        modifier = Modifier.weight(2f).height(58.dp)
                    )
                } else {
                    Spacer(Modifier.weight(2f))
                }
            }
        }

        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (segments.isNotEmpty()) {
                SectionLabel("MEIOS DE TRANSPORTE", Modifier.padding(bottom = 6.dp))
                ModeChips(segments)
                Spacer(Modifier.height(14.dp))
            }
            SectionLabel("LINHA DO TEMPO", Modifier.padding(bottom = 6.dp))
            Timeline(stats, segments, isToday && settings.trackingEnabled, onEdit = { editing = it })
            Spacer(Modifier.height(16.dp))
            Text("Mapa © OpenStreetMap · OpenFreeMap", style = Walkerias.small.copy(fontSize = 9.sp))
            Spacer(Modifier.height(16.dp))
        }
    }
}

private sealed class TimelineEvent(val time: Long) {
    class Segment(val seg: ActivitySegment) : TimelineEvent(seg.startMillis)
    class StopEv(val index: Int, val stop: Stop) : TimelineEvent(stop.startMillis)
}

@Composable
private fun Timeline(stats: DayStats, segments: List<ActivitySegment>, live: Boolean, onEdit: (ActivitySegment) -> Unit) {
    if (stats.isEmpty && segments.isEmpty()) {
        Text("Sem registros.", style = Walkerias.small)
        return
    }
    val first = stats.first?.timestamp ?: segments.first().startMillis
    val last = stats.last?.timestamp ?: segments.last().endMillis
    TimelineRow(marker = { Box(Modifier.size(8.dp).border(1.5.dp, Walkerias.Text)) }, title = "Início do dia", time = first.hhmm())
    val events = (segments.map { TimelineEvent.Segment(it) } +
        stats.stops.mapIndexed { i, s -> TimelineEvent.StopEv(i, s) }).sortedBy { it.time }
    events.forEach { ev ->
        when (ev) {
            is TimelineEvent.Segment -> SegmentRow(ev.seg) { onEdit(ev.seg) }
            is TimelineEvent.StopEv -> TimelineRow(
                marker = { Box(Modifier.size(7.dp).rotate(45f).border(1.5.dp, Walkerias.Text)) },
                title = "Parada ${ev.index + 1} · ${Format.duration(ev.stop.durationMillis)}",
                time = "${ev.stop.startMillis.hhmm()}–${ev.stop.endMillis.hhmm()}",
            )
        }
    }
    if (live) {
        TimelineRow(marker = { Box(Modifier.size(8.dp).background(Walkerias.Accent, CircleShape)) }, title = "Em movimento", time = "agora", accent = true)
    } else {
        TimelineRow(marker = { Box(Modifier.size(8.dp).background(Walkerias.Text)) }, title = "Último ponto", time = last.hhmm())
    }
}

/** Sigla de 3 letras de cada meio, para a etiqueta da linha do tempo. */
private fun modeTag(mode: String) = when (mode) {
    Modes.WALKING, "ON_FOOT" -> "PÉ"
    Modes.RUNNING -> "COR"
    Modes.CYCLING, "ON_BICYCLE" -> "BIK"
    Modes.BUS -> "BUS"
    Modes.SUBWAY -> "MET"
    Modes.TRAIN, "IN_TRAM" -> "TRM"
    Modes.CAR, "IN_TAXI" -> "CAR"
    Modes.MOTORCYCLE -> "MOT"
    Modes.VEHICLE -> "VEI"
    else -> "···"
}

@Composable
private fun SegmentRow(seg: ActivitySegment, onClick: () -> Unit) {
    val unsure = seg.confidence < 0.6f && !seg.manual
    val label = YearSummaryCalculator.modeLabel(seg.mode) + if (unsure) "?" else ""
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = "Corrigir meio de transporte", onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(width = 34.dp, height = 18.dp)
                .border(1.dp, if (unsure) Walkerias.Muted else Walkerias.Text)
                .background(if (seg.manual) Walkerias.PanelHi else Walkerias.Bg),
            contentAlignment = Alignment.Center
        ) {
            Text(modeTag(seg.mode), style = Walkerias.pixel.copy(fontSize = 9.sp, color = if (unsure) Walkerias.Muted else Walkerias.Text))
        }
        Spacer(Modifier.size(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = Walkerias.body.copy(fontSize = 12.sp))
            Text(
                "${Format.km(seg.distanceMeters)} km · ${Format.duration(seg.endMillis - seg.startMillis)}" +
                    if (seg.manual) " · corrigido" else if (unsure) " · toque para corrigir" else "",
                style = Walkerias.small.copy(fontSize = 10.sp)
            )
        }
        Text("${seg.startMillis.hhmm()}–${seg.endMillis.hhmm()}", style = Walkerias.small.copy(fontSize = 12.sp))
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.LineSoft))
}

/** Quilômetros por meio de transporte no dia. */
@Composable
private fun ModeChips(segments: List<ActivitySegment>) {
    val totals = segments.groupBy { YearSummaryCalculator.modeLabel(it.mode) }
        .mapValues { e -> e.value.sumOf { it.distanceMeters } }
        .toList().sortedByDescending { it.second }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        totals.forEach { (label, m) ->
            Text(
                "$label ${Format.km(m)} KM",
                style = Walkerias.pixel.copy(fontSize = 10.sp),
                modifier = Modifier.border(1.dp, Walkerias.Line).padding(horizontal = 8.dp, vertical = 5.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModeSheet(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RectangleShape,
        containerColor = Walkerias.Panel,
        scrimColor = Color.Black.copy(alpha = 0.6f),
        dragHandle = null,
    ) {
        Column(
            Modifier.drawBehind { drawRect(Walkerias.Text, size = Size(size.width, 2.dp.toPx())) }
                .padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 24.dp).navigationBarsPadding()
                .selectableGroup()
        ) {
            SectionLabel("COMO FOI ESSE TRECHO?", Modifier.padding(bottom = 10.dp))
            Modes.CHOICES.forEach { mode ->
                val selected = mode == current
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .selectable(selected = selected, role = Role.RadioButton) { onPick(mode) }
                        .border(1.dp, if (selected) Walkerias.Text else Color.Transparent)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(modeTag(mode), style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.TextSoft), modifier = Modifier.size(width = 40.dp, height = 14.dp))
                    Text(YearSummaryCalculator.modeLabel(mode), style = Walkerias.body, modifier = Modifier.weight(1f))
                    if (selected) Text("ATUAL", style = Walkerias.small.copy(fontSize = 10.sp))
                }
            }
        }
    }
}

@Composable
private fun TimelineRow(marker: @Composable () -> Unit, title: String, time: String, accent: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) { marker() }
        Spacer(Modifier.size(10.dp))
        Text(title, style = Walkerias.body.copy(fontSize = 12.sp, color = if (accent) Walkerias.Accent else Walkerias.Text), modifier = Modifier.weight(1f))
        Text(time, style = Walkerias.small.copy(fontSize = 12.sp))
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.LineSoft))
}

/** Posição atual para o mapa de hoje sem rota. Atualiza a cada 15 s se você se mover 30 m. */
@SuppressLint("MissingPermission")
@Composable
internal fun rememberHere(active: Boolean): LatLng? {
    val context = LocalContext.current
    val here by produceState<LatLng?>(initialValue = null, active) {
        if (!active || !Permissions.hasFine(context)) return@produceState
        val client = LocationServices.getFusedLocationProviderClient(context)
        while (true) {
            try {
                val loc = client.getCurrentLocation(
                    Priority.PRIORITY_BALANCED_POWER_ACCURACY, CancellationTokenSource().token
                ).await() ?: client.lastLocation.await()
                if (loc != null) {
                    val prev = value
                    if (prev == null || StatsCalculator.haversine(prev.latitude, prev.longitude, loc.latitude, loc.longitude) > 30) {
                        value = LatLng(loc.latitude, loc.longitude)
                    }
                }
            } catch (e: SecurityException) {
                return@produceState
            } catch (e: Exception) {
                // Sem sinal no momento: tenta de novo na próxima volta.
            }
            delay(15_000)
        }
    }
    return here
}

/** Calendário pixelado 9x9 ao lado da data. */
@Composable
private fun CalendarIcon() {
    Canvas(Modifier.size(14.dp)) {
        val px = size.width / 9f
        val c = Walkerias.TextSoft
        fun cell(x: Int, y: Int) = drawRect(c, Offset(x * px, y * px), Size(px, px))
        for (x in 0..8) { cell(x, 1); cell(x, 2); cell(x, 8) }
        for (y in 1..8) { cell(0, y); cell(8, y) }
        cell(2, 0); cell(6, 0)
        for (x in listOf(2, 4, 6)) { cell(x, 4); cell(x, 6) }
    }
}
