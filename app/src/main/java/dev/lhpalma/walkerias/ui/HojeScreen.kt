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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
) {
    val isToday = day == LocalDate.now()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            PixelArrow(left = true, enabled = true, description = "Dia anterior") { onShiftDay(-1) }
            Text(
                day.format(dayFmt).uppercase(pt), style = Walkerias.body.copy(fontSize = 13.sp),
                modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            PixelArrow(left = false, enabled = !isToday, description = "Próximo dia") { onShiftDay(1) }
        }

        Box(
            Modifier.padding(horizontal = 12.dp).fillMaxWidth().height(300.dp)
                .border(1.dp, Walkerias.Line).background(Walkerias.Panel)
        ) {
            if (stats.isEmpty) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (isToday) "NADA GRAVADO HOJE" else "NADA GRAVADO NESTE DIA", style = Walkerias.pixel.copy(color = Walkerias.Muted))
                    if (isToday && !settings.trackingEnabled) {
                        Spacer(Modifier.height(6.dp))
                        Text("Inicie a gravação para ver a rota aqui.", style = Walkerias.small)
                    }
                }
            } else {
                RouteMap(
                    stats = stats, mode = settings.mapMode, autoZoom = settings.autoZoom,
                    showNow = isToday && settings.trackingEnabled, modifier = Modifier.fillMaxSize()
                )
                Text(
                    "${stats.path.size} PONTOS", style = Walkerias.small.copy(fontSize = 10.sp, color = Walkerias.TextSoft),
                    modifier = Modifier.padding(8.dp).background(Walkerias.Bg).border(1.dp, Walkerias.Line).padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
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
