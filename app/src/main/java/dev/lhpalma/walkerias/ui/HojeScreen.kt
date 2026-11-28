package dev.lhpalma.walkerias.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import android.annotation.SuppressLint
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import dev.lhpalma.walkerias.ui.components.DayPickerSheet
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dev.lhpalma.walkerias.domain.StatsCalculator
import dev.lhpalma.walkerias.location.Permissions
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import org.maplibre.android.geometry.LatLng
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.data.Settings
import dev.lhpalma.walkerias.domain.DayStats
import dev.lhpalma.walkerias.domain.Format
import dev.lhpalma.walkerias.ui.components.BlockButton
import dev.lhpalma.walkerias.ui.components.PixelArrow
import dev.lhpalma.walkerias.ui.components.SectionLabel
import dev.lhpalma.walkerias.ui.components.Tile
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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
) {
    val isToday = day == LocalDate.now()
    var showPicker by remember { mutableStateOf(false) }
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
                    here = here, fitKey = day, modifier = Modifier.fillMaxSize()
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
            SectionLabel("LINHA DO TEMPO", Modifier.padding(bottom = 6.dp))
            Timeline(stats, isToday && settings.trackingEnabled)
            Spacer(Modifier.height(16.dp))
            Text("Mapa © OpenStreetMap · OpenFreeMap", style = Walkerias.small.copy(fontSize = 9.sp))
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Timeline(stats: DayStats, live: Boolean) {
    if (stats.isEmpty) {
        Text("Sem registros.", style = Walkerias.small)
        return
    }
    TimelineRow(marker = { Box(Modifier.size(8.dp).border(1.5.dp, Walkerias.Text)) }, title = "Início do dia", time = stats.first!!.timestamp.hhmm())
    stats.stops.forEachIndexed { i, stop ->
        TimelineRow(
            marker = { Box(Modifier.size(7.dp).rotate(45f).border(1.5.dp, Walkerias.Text)) },
            title = "Parada ${i + 1} · ${Format.duration(stop.durationMillis)}",
            time = "${stop.startMillis.hhmm()}–${stop.endMillis.hhmm()}",
        )
    }
    if (live) {
        TimelineRow(marker = { Box(Modifier.size(8.dp).background(Walkerias.Accent, CircleShape)) }, title = "Em movimento", time = "agora", accent = true)
    } else {
        TimelineRow(marker = { Box(Modifier.size(8.dp).background(Walkerias.Text)) }, title = "Último ponto", time = stats.last!!.timestamp.hhmm())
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
private fun rememberHere(active: Boolean): LatLng? {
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
    androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
        val px = size.width / 9f
        val c = Walkerias.TextSoft
        fun cell(x: Int, y: Int) = drawRect(c, androidx.compose.ui.geometry.Offset(x * px, y * px), androidx.compose.ui.geometry.Size(px, px))
        for (x in 0..8) { cell(x, 1); cell(x, 2); cell(x, 8) }
        for (y in 1..8) { cell(0, y); cell(8, y) }
        cell(2, 0); cell(6, 0)
        for (x in listOf(2, 4, 6)) { cell(x, 4); cell(x, 6) }
    }
}
