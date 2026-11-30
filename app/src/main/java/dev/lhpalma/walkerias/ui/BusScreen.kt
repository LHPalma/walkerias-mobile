package dev.lhpalma.walkerias.ui

import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.domain.bus.Bus
import dev.lhpalma.walkerias.domain.bus.BusCandidate
import dev.lhpalma.walkerias.domain.bus.BusChoice
import dev.lhpalma.walkerias.domain.bus.BusCustomLine
import dev.lhpalma.walkerias.domain.bus.BusLineHit
import dev.lhpalma.walkerias.domain.bus.BusLineSearch
import dev.lhpalma.walkerias.domain.bus.BusLineView
import dev.lhpalma.walkerias.domain.bus.BusNetwork
import dev.lhpalma.walkerias.domain.bus.BusPendingView
import dev.lhpalma.walkerias.domain.bus.BusResolution
import dev.lhpalma.walkerias.domain.bus.BusStopState
import dev.lhpalma.walkerias.domain.bus.BusSummary
import dev.lhpalma.walkerias.domain.bus.BusTrip
import dev.lhpalma.walkerias.map.BusLayers
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds

private val BR = Locale("pt", "BR")
private val DAY = DateTimeFormatter.ofPattern("dd/MM")
private val HOUR = DateTimeFormatter.ofPattern("HH:mm")
private val FULL = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private fun at(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())

private fun stateLabel(s: BusStopState) = when (s) {
    BusStopState.BOARDED -> "COLETADO"
    BusStopState.PASSED -> "DE PASSAGEM"
    BusStopState.MANUAL -> "CHECK-IN MANUAL"
    BusStopState.PENDING -> "A CONFIRMAR"
    BusStopState.UNKNOWN -> "NÃO COLETADO"
}

private fun stateColor(s: BusStopState) = when (s) {
    BusStopState.BOARDED -> Walkerias.Text
    BusStopState.PASSED, BusStopState.PENDING -> Walkerias.Yellow
    BusStopState.MANUAL -> Walkerias.Accent
    BusStopState.UNKNOWN -> Walkerias.Muted
}

/**
 * Mapa de ÔNIBUS: a coleção de pontos. Conta quem andou de ônibus: embarque e desembarque
 * coletam o ponto, os pontos do caminho ficam "de passagem". Passar a pé nunca conta. Viagens
 * com dúvida vão para "a confirmar"; o check-in manual cobre o resto.
 */
@Composable
internal fun BusPanel(
    bus: BusSummary,
    message: BusMessage?,
    busy: Boolean,
    autoZoom: Int,
    here: LatLng?,
    animateCamera: Boolean,
    threeD: Boolean,
    onToggle3d: () -> Unit,
    onDecide: (Long, BusChoice, String) -> Unit,
    onUndo: (Long) -> Unit,
    onCheckIn: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 0 = mapa, 1 = coleção, 2 = a confirmar
    var view by rememberSaveable { mutableStateOf(0) }
    var stop by rememberSaveable { mutableStateOf<Int?>(null) }
    var line by rememberSaveable { mutableStateOf<String?>(null) }
    var focus by remember { mutableStateOf(0) }
    // viagem "a confirmar" para a qual você está procurando a linha
    var searchFor by rememberSaveable { mutableStateOf<Long?>(null) }
    Column(modifier) {
        when (view) {
            1 -> BusCollection(bus, onBack = { view = 0 }, onLine = { line = it; stop = null; focus++; view = 0 }, modifier = Modifier.weight(1f))
            2 -> BusConfirm(bus, busy, onBack = { view = 0 }, onDecide = onDecide, onCheckIn = onCheckIn, onSearch = { searchFor = it; view = 3 }, modifier = Modifier.weight(1f))
            3 -> {
                val trip = bus.pending.firstOrNull { it.startMillis == searchFor }?.trip
                val net = bus.net
                if (trip == null || net == null) LaunchedEffect(Unit) { view = 2 }
                else BusLineSearchView(
                    net, trip, busy, onBack = { view = 2 },
                    onPick = { c, text -> onDecide(trip.startMillis, c, text); view = 2 },
                    onShow = {}, modifier = Modifier.weight(1f),
                )
            }
            else -> {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    BusMap(
                        bus = bus, autoZoom = autoZoom, here = here, animateCamera = animateCamera, threeD = threeD, onToggle3d = onToggle3d,
                        selectedLine = line, focus = focus,
                        onStop = { stop = it; if (it != null) line = null },
                        onLine = { line = it; stop = null },
                        modifier = Modifier.fillMaxSize(),
                    )
                    BusHud(bus, Modifier.align(Alignment.TopStart).padding(10.dp))
                    val s = stop
                    if (s != null && bus.net != null) {
                        BusStopCard(bus, bus.net, s, onLine = { line = it; stop = null; focus++ }, onClose = { stop = null }, modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp))
                    }
                }
                if (bus.pending.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).dashed(Walkerias.Yellow)
                            .clickable(role = Role.Button, onClickLabel = "Ver viagens a confirmar") { view = 2 }.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${bus.pending.size} A CONFIRMAR", style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.Yellow))
                        Spacer(Modifier.width(8.dp))
                        Text("viagens que podem ter sido de ônibus", style = Walkerias.small.copy(color = Walkerias.TextSoft), modifier = Modifier.weight(1f), maxLines = 1)
                        Text(">", style = Walkerias.pixel.copy(fontSize = 12.sp, color = Walkerias.Yellow))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Btn("COLEÇÃO", Modifier.weight(1f)) { view = 1 }
                    Btn(if (busy) "AGUARDE…" else "CHECK-IN NO PONTO", Modifier.weight(1f), enabled = !busy, onClick = onCheckIn)
                }
            }
        }
        if (message != null) MessageBar(message, onUndo = { message.undo?.let(onUndo); onDismiss() }, onDismiss = onDismiss)
    }
}

@Composable
private fun Btn(text: String, modifier: Modifier, primary: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 44.dp)
            .background(if (primary && enabled) Walkerias.Text else Color.Transparent)
            .border(1.dp, if (primary && enabled) Walkerias.Text else Walkerias.LineStrong)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, textAlign = TextAlign.Center, style = Walkerias.pixel.copy(fontSize = 10.sp, color = when { primary && enabled -> Walkerias.Bg; enabled -> Walkerias.Text; else -> Walkerias.Muted }))
    }
}

private fun Modifier.dashed(color: Color) = drawBehind {
    drawRect(color, style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
}

@Composable
private fun MessageBar(m: BusMessage, onUndo: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Walkerias.PanelHi).border(1.dp, Walkerias.Line).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(m.text, style = Walkerias.small.copy(color = Walkerias.Text), modifier = Modifier.weight(1f).padding(vertical = 10.dp))
        if (m.undo != null) Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onUndo).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            Text("DESFAZER", style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.Yellow))
        }
        Box(Modifier.size(44.dp).clickable(role = Role.Button, onClick = onDismiss).semantics { contentDescription = "Fechar aviso" }, contentAlignment = Alignment.Center) {
            Text("X", style = Walkerias.pixel.copy(color = Walkerias.TextSoft))
        }
    }
}

@Composable
private fun BusHud(b: BusSummary, modifier: Modifier) {
    var open by rememberSaveable { mutableStateOf(true) }
    if (!open) {
        Row(
            modifier.background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong)
                .clickable(onClickLabel = "Mostrar resumo") { open = true }.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("${b.collected}", style = Walkerias.small.copy(fontSize = 12.sp, color = Walkerias.Text))
            Text("+", style = Walkerias.pixel.copy(fontSize = 12.sp, color = Walkerias.TextSoft))
        }
        return
    }
    Column(modifier.width(210.dp).background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("PONTOS COLETADOS", style = Walkerias.label, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(24.dp).border(1.dp, Walkerias.Line).clickable(onClickLabel = "Minimizar resumo") { open = false },
                contentAlignment = Alignment.Center,
            ) { Text("–", style = Walkerias.pixel.copy(fontSize = 12.sp, color = Walkerias.TextSoft)) }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${b.collected}", style = Walkerias.value.copy(fontSize = 26.sp))
            val nl = b.lines.size + b.custom.size
            Text(" · $nl linha${if (nl == 1) "" else "s"}", style = Walkerias.small.copy(fontSize = 12.sp), modifier = Modifier.padding(bottom = 3.dp))
        }
        Text("${b.boarded} embarques/desembarques · ${b.passed} de passagem" + if (b.manual > 0) " · ${b.manual} manual" else "", style = Walkerias.small.copy(fontSize = 10.sp))
        if (b.net == null) Text("Dados de ônibus ainda carregando.", style = Walkerias.small.copy(fontSize = 10.sp, color = Walkerias.Yellow))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BusStopCard(b: BusSummary, net: BusNetwork, stop: Int, onLine: (String) -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val st = net.stops.getOrNull(stop) ?: return
    val state = b.state(stop)
    val first = b.firstMillis[stop]?.let { at(it).format(DAY) }
    val codes = net.byStop[stop].map { net.patterns[it.first].code }.distinct()
    Column(
        modifier.fillMaxWidth().background(Walkerias.Bg).border(1.dp, if (state == BusStopState.PENDING) Walkerias.Yellow else Walkerias.LineStrong).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stateLabel(state), style = Walkerias.label.copy(color = stateColor(state)))
                Text(st.name, style = Walkerias.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold))
            }
            Box(Modifier.size(44.dp).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = "Fechar ponto" }, contentAlignment = Alignment.Center) {
                Text("X", style = Walkerias.pixel.copy(color = Walkerias.TextSoft))
            }
        }
        Text(
            when (state) {
                BusStopState.BOARDED -> "Embarque ou desembarque em $first."
                BusStopState.PASSED -> "De passagem em $first. Embarque ou desça aqui para coletar."
                BusStopState.MANUAL -> "Check-in em $first."
                BusStopState.PENDING -> "Você pode ter embarcado ou descido aqui. Confirme a viagem."
                BusStopState.UNKNOWN -> "Ainda não coletado. Passar a pé não conta: embarque ou desça aqui."
            },
            style = Walkerias.small.copy(color = Walkerias.TextSoft),
        )
        if (codes.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            codes.take(10).forEach { c ->
                Box(
                    Modifier.heightIn(min = 32.dp).border(1.dp, Walkerias.LineStrong).clickable(role = Role.Button, onClickLabel = "Ver a linha $c") { onLine(c) }.padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(c, style = Walkerias.small.copy(fontSize = 10.sp, color = Walkerias.Text)) }
            }
            if (codes.size > 10) Text("+${codes.size - 10}", style = Walkerias.small.copy(fontSize = 10.sp), modifier = Modifier.padding(top = 8.dp))
        }
    }
}

// ---------------------------------------------------------------- COLEÇÃO

@Composable
private fun BackRow(title: String, titleColor: Color = Walkerias.Muted, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClickLabel = "Voltar ao mapa", onClick = onBack), contentAlignment = Alignment.CenterStart) {
            Text("< MAPA", style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.TextSoft))
        }
        Spacer(Modifier.weight(1f))
        Text(title, style = Walkerias.pixel.copy(fontSize = 10.sp, color = titleColor))
    }
}

@Composable
internal fun BusCollection(b: BusSummary, onBack: () -> Unit, onLine: (String) -> Unit, modifier: Modifier) {
    // 0 = por linha, 1 = por ponto, 2 = buscar linha
    var tab by rememberSaveable { mutableStateOf(0) }
    val net = b.net
    if (tab == 2 && net != null) {
        Column(modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tab2("POR LINHA", false, Modifier.weight(1f)) { tab = 0 }
                Tab2("POR PONTO", false, Modifier.weight(1f)) { tab = 1 }
                Tab2("BUSCAR", true, Modifier.weight(1f)) { tab = 2 }
            }
            BusLineSearchView(net, null, false, onBack = onBack, onPick = { _, _ -> }, onShow = onLine, modifier = Modifier.weight(1f))
        }
        return
    }
    val byStop = tab == 1
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item { BackRow("COLEÇÃO", onBack = onBack) }
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tile3("PONTOS", "${b.collected}", "de ${"%,d".format(BR, b.total)}", Modifier.weight(1f))
                Tile3("LINHAS", "${b.lines.size + b.custom.size}", "com viagem", Modifier.weight(1f))
                Tile3("TRECHOS", "${b.hops.size}", "entre pontos", Modifier.weight(1f))
            }
        }
        item {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Tab2("POR LINHA", tab == 0, Modifier.weight(1f)) { tab = 0 }
                Tab2("POR PONTO", tab == 1, Modifier.weight(1f)) { tab = 1 }
                Tab2("BUSCAR", tab == 2, Modifier.weight(1f)) { tab = 2 }
            }
        }
        if (net == null) {
            item { Text("Os dados de ônibus ainda não carregaram.", style = Walkerias.small, modifier = Modifier.padding(16.dp)) }
        } else if (!byStop) {
            if (b.lines.isEmpty() && b.custom.isEmpty()) item { Empty("Nenhuma linha ainda. Ande de ônibus (ou confirme uma viagem) para começar.") }
            items(b.lines, key = { "l-" + it.code }) { l -> LineRow(l, onClick = { onLine(l.code) }) }
            items(b.custom, key = { "c-" + it.label }) { c -> CustomLineRow(c) }
        } else {
            val list = b.recentStops
            if (list.isEmpty()) item { Empty("Nenhum ponto ainda.") }
            items(list, key = { "s-$it" }) { s -> StopRow(b, net, s) }
        }
        if (net != null) item {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.LineSoft))
                val built = runCatching { LocalDate.parse(net.built).format(FULL) }.getOrDefault(net.built)
                if (net.source.isNotBlank()) Text("${net.city}: linhas e pontos ${net.source} · pacote de $built", style = Walkerias.small.copy(fontSize = 10.sp), modifier = Modifier.padding(top = 8.dp))
                net.credits.forEach { Text(it, style = Walkerias.small.copy(fontSize = 10.sp)) }
            }
        }
    }
}

@Composable
private fun Empty(text: String) = Text(text, style = Walkerias.small, modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp))

@Composable
private fun Tile3(label: String, value: String, sub: String, modifier: Modifier) {
    Column(modifier.border(1.dp, Walkerias.Line).padding(horizontal = 8.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = Walkerias.label.copy(fontSize = 8.sp))
        Text(value, style = Walkerias.value.copy(fontSize = 20.sp))
        Text(sub, style = Walkerias.small.copy(fontSize = 10.sp))
    }
}

@Composable
private fun Tab2(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(40.dp).background(if (on) Walkerias.Text else Color.Transparent).border(1.dp, if (on) Walkerias.Text else Walkerias.LineStrong)
            .semantics { selected = on }.clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Walkerias.pixel.copy(fontSize = 10.sp, color = if (on) Walkerias.Bg else Walkerias.TextSoft)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LineRow(l: BusLineView, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Ver a linha ${l.code} no mapa", onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(l.code, style = Walkerias.body.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.border(1.dp, Walkerias.Text).padding(horizontal = 6.dp, vertical = 4.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(l.name, style = Walkerias.body.copy(fontWeight = FontWeight.SemiBold), maxLines = 2)
                Text("${l.boarded} embarques/desembarques · ${l.stopsDone - l.boarded} outros", style = Walkerias.small)
                if (l.incomplete) IncompleteNote()
            }
            l.lastMillis?.let { Spacer(Modifier.width(8.dp)); Text(at(it).format(DAY), style = Walkerias.small.copy(fontSize = 10.sp)) }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "Pontos da linha ${l.code}: ${l.stopsDone} de ${l.stopsTotal} coletados" },
        ) {
            l.strip.forEach { s ->
                Box(Modifier.size(8.dp).background(when (s) {
                    BusStopState.BOARDED -> Walkerias.Text
                    BusStopState.PASSED -> Walkerias.Yellow
                    BusStopState.MANUAL -> Walkerias.Accent
                    else -> Color(0xFF23272B)
                }))
            }
        }
        Row {
            Text("pontos ${l.stopsDone} / ${l.stopsTotal}", style = Walkerias.small.copy(color = Walkerias.TextSoft), modifier = Modifier.weight(1f))
            Text("trechos ${l.hopsDone} / ${l.hopsTotal}", style = Walkerias.small.copy(color = Walkerias.TextSoft))
        }
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Walkerias.LineSoft))
}

/** Aviso de linha incompleta no OpenStreetMap. */
@Composable
private fun IncompleteNote() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        Text("INCOMPLETA", style = Walkerias.pixel.copy(fontSize = 8.sp, color = Walkerias.Bg), modifier = Modifier.background(Walkerias.Yellow).padding(horizontal = 4.dp, vertical = 1.dp))
        Spacer(Modifier.width(6.dp))
        Text("no OpenStreetMap: caminho aproximado", style = Walkerias.small.copy(fontSize = 10.sp, color = Walkerias.Yellow))
    }
}

/** Linha que você nomeou em "outro ônibus" (o app não tem o desenho dela). */
@Composable
private fun CustomLineRow(c: BusCustomLine) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(c.label, style = Walkerias.body.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.border(1.dp, Walkerias.LineStrong).padding(horizontal = 6.dp, vertical = 4.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Registrada por você", style = Walkerias.body.copy(fontWeight = FontWeight.SemiBold))
            Text("${c.trips} viage${if (c.trips == 1) "m" else "ns"} · ${c.stops} ponto${if (c.stops == 1) "" else "s"} de embarque/desembarque", style = Walkerias.small)
        }
        Spacer(Modifier.width(8.dp))
        Text(at(c.lastMillis).format(DAY), style = Walkerias.small.copy(fontSize = 10.sp))
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Walkerias.LineSoft))
}

@Composable
private fun StopRow(b: BusSummary, net: BusNetwork, stop: Int) {
    val state = b.state(stop)
    val st = net.stops[stop]
    val codes = net.byStop[stop].map { net.patterns[it.first].code }.distinct()
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) { StopMark(state) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(st.name, style = Walkerias.body.copy(fontWeight = FontWeight.SemiBold))
            Text((codes.take(3).joinToString(", ") + if (codes.size > 3) " +${codes.size - 3}" else "") + " · " + stateLabel(state).lowercase(BR), style = Walkerias.small)
        }
        Text(
            if (state == BusStopState.PENDING) "a confirmar" else b.firstMillis[stop]?.let { at(it).format(DAY) } ?: "",
            style = Walkerias.small.copy(fontSize = 10.sp, color = if (state == BusStopState.PENDING) Walkerias.Yellow else Walkerias.Muted),
        )
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Walkerias.LineSoft))
}

@Composable
private fun StopMark(s: BusStopState) {
    Canvas(Modifier.size(12.dp)) {
        val w = size.width
        when (s) {
            BusStopState.BOARDED -> drawRect(Walkerias.Text)
            BusStopState.PASSED -> drawRect(Walkerias.Yellow, Offset(w * 0.15f, w * 0.15f), Size(w * 0.7f, w * 0.7f))
            BusStopState.PENDING -> drawRect(Walkerias.Yellow, style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(w / 4, w / 6))))
            BusStopState.MANUAL -> drawRect(Walkerias.Accent, style = Stroke(width = 2.dp.toPx()))
            BusStopState.UNKNOWN -> drawRect(Walkerias.LineStrong, Offset(w * 0.3f, w * 0.3f), Size(w * 0.4f, w * 0.4f))
        }
    }
}

// ---------------------------------------------------------------- A CONFIRMAR

@Composable
internal fun BusConfirm(
    b: BusSummary, busy: Boolean, onBack: () -> Unit, onDecide: (Long, BusChoice, String) -> Unit, onCheckIn: () -> Unit,
    onSearch: (Long) -> Unit = {}, modifier: Modifier,
) {
    val hidden = remember { mutableStateListOf<Long>() }
    val shown = b.pending.filter { it.startMillis !in hidden }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { BackRow(if (b.pending.isEmpty()) "NADA A CONFIRMAR" else "${b.pending.size} A CONFIRMAR", Walkerias.Yellow, onBack) }
        item {
            Text(
                "O app viu trechos de veículo que podem ter sido de ônibus. Confirme para coletar os pontos; passar a pé por um ponto nunca conta.",
                style = Walkerias.small.copy(color = Walkerias.TextSoft, lineHeight = 16.sp), modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        val net = b.net
        if (net != null) items(shown, key = { it.startMillis }) { p ->
            PendingCard(net, p, busy, onDecide = onDecide, onSearch = { onSearch(p.startMillis) }, onLater = { hidden += p.startMillis }, modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (shown.isEmpty() && b.pending.isNotEmpty()) item { Empty("As outras ficaram para depois. Elas continuam aqui.") }
        item {
            Column(Modifier.padding(horizontal = 16.dp).padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("CHECK-IN NO PONTO", style = Walkerias.label.copy(fontSize = 10.sp), modifier = Modifier.semantics { heading() })
                Text(
                    "Para quando o GPS falhou no ônibus ou não há dados de linha. Vale com o GPS a até 50 m do ponto e boa precisão; fica marcado como manual na coleção.",
                    style = Walkerias.small.copy(color = Walkerias.TextSoft, lineHeight = 16.sp),
                )
                Btn(if (busy) "AGUARDE…" else "FAZER CHECK-IN AQUI", Modifier.fillMaxWidth(), primary = true, enabled = !busy, onClick = onCheckIn)
            }
        }
    }
}

/** Texto do que a resposta coleta. */
private fun resultText(net: BusNetwork, p: BusPendingView, choice: BusChoice): String = when (choice.choice) {
    BusChoice.CAR -> "Marcado como carro. Nada foi coletado."
    BusChoice.OTHER -> {
        val n = listOfNotNull(p.trip.board, p.trip.alight).size
        val pts = if (n == 1) "1 ponto coletado" else "$n pontos coletados (embarque e desembarque)"
        choice.label?.takeIf { it.isNotBlank() }?.let { "Linha ${it.trim()} registrada: $pts." } ?: "$pts."
    }
    else -> {
        val c = p.trip.candidates.firstOrNull { net.patterns[it.pattern].id == choice.choice }
            ?: BusCandidate(net.patternIndex.getValue(choice.choice), choice.from, choice.to, 0.0)
        val (ends, passed, _) = Bus.credit(net, BusResolution.Ride(c, auto = false))
        "Linha ${net.patterns[c.pattern].code}: ${ends.size} pontos de embarque/desembarque e ${passed.size} de passagem."
    }
}

@Composable
private fun PendingCard(
    net: BusNetwork, p: BusPendingView, busy: Boolean, onDecide: (Long, BusChoice, String) -> Unit,
    onSearch: () -> Unit, onLater: () -> Unit, modifier: Modifier,
) {
    val t = p.trip
    val bare = t.candidates.isEmpty()
    val opts: List<Pair<BusChoice, Triple<String, String, String>>> = remember(p) {
        t.candidates.map { c ->
            val pat = net.patterns[c.pattern]
            BusChoice(pat.id, c.from, c.to) to Triple(pat.code, pat.name, "bate ${(c.match * 100).toInt()}%")
        } + listOf(BusChoice(BusChoice.CAR) to Triple("Não era ônibus", "carro, táxi ou app: não coleta nada", ""))
    }
    var pick by rememberSaveable(p.startMillis) { mutableStateOf(0) }
    val start = at(t.startMillis); val end = at(t.endMillis)
    val today = LocalDate.now()
    val dayText = when (start.toLocalDate()) { today -> "HOJE"; today.minusDays(1) -> "ONTEM"; else -> start.format(DAY) }
    Column(modifier.fillMaxWidth().dashed(Walkerias.Yellow).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("$dayText · ${start.format(HOUR)} → ${end.format(HOUR)}", style = Walkerias.pixel.copy(fontSize = 10.sp), modifier = Modifier.weight(1f))
            Text("%.1f km · %d min".format(BR, t.distanceM / 1000, ((t.endMillis - t.startMillis) / 60_000).toInt()), style = Walkerias.small)
        }
        if (!bare) MiniRoute(net, t.candidates.first(), Modifier.fillMaxWidth().height(110.dp))
        Text(
            run {
                val b = t.board?.let { net.stops[it].name }; val a = t.alight?.let { net.stops[it].name }
                when {
                    b != null && a != null -> "De $b até $a."
                    b != null -> "Embarque perto de $b; o fim não tem ponto conhecido por perto."
                    else -> "Descida perto de $a; o começo não tem ponto conhecido por perto."
                }
            } + when {
                bare -> " Nenhuma linha conhecida faz esse caminho. Procure a linha pelo número ou nome."
                t.candidates.size > 1 -> " Mais de uma linha faz esse caminho: qual foi?"
                else -> " Um carro faria o mesmo caminho. Era ônibus?"
            },
            style = Walkerias.small,
        )
        if (!bare) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            opts.forEachIndexed { i, (_, text) ->
                val on = i == pick
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).background(if (on) Walkerias.PanelHi else Color.Transparent)
                        .border(1.dp, if (on) Walkerias.Text else Walkerias.Line)
                        .semantics { selected = on }.clickable(role = Role.RadioButton) { pick = i }.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(14.dp).border(1.dp, if (on) Walkerias.Text else Walkerias.LineStrong).padding(3.dp)) {
                        if (on) Box(Modifier.fillMaxSize().background(Walkerias.Text))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(text.first, style = Walkerias.body.copy(fontWeight = FontWeight.SemiBold))
                        Text(text.second, style = Walkerias.small)
                    }
                    if (text.third.isNotEmpty()) Text(text.third, style = Walkerias.small.copy(fontSize = 10.sp, color = Walkerias.TextSoft))
                }
            }
        }
        Btn(if (bare) "PROCURAR A LINHA >" else "NÃO ESTÁ AQUI? PROCURAR A LINHA >", Modifier.fillMaxWidth(), primary = bare, enabled = !busy, onClick = onSearch)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (bare) Btn("NÃO ERA ÔNIBUS", Modifier.weight(1f), enabled = !busy) {
                val c = BusChoice(BusChoice.CAR)
                onDecide(t.startMillis, c, resultText(net, p, c))
            } else Btn(if (busy) "AGUARDE…" else "CONFIRMAR", Modifier.weight(1f), primary = true, enabled = !busy) {
                val c = opts[pick].first
                onDecide(t.startMillis, c, resultText(net, p, c))
            }
            Btn("AGORA NÃO", Modifier.weight(1f), onClick = onLater)
        }
    }
}

/** Desenho da linha candidata entre o embarque e o desembarque, encaixado no quadro. */
@Composable
private fun MiniRoute(net: BusNetwork, c: BusCandidate, modifier: Modifier) {
    val pts = remember(c) { net.patterns[c.pattern].slice(net, c.from, c.to) }
    Canvas(modifier.background(Color(0xFF0E1012)).border(1.dp, Walkerias.LineSoft).semantics { contentDescription = "Caminho da viagem" }) {
        val (la, lo) = pts
        val k = kotlin.math.cos(Math.toRadians(la.average()))
        val minX = lo.min() * k; val maxX = lo.max() * k; val minY = la.min(); val maxY = la.max()
        val pad = 14.dp.toPx()
        val sx = (size.width - 2 * pad) / maxOf(maxX - minX, 1e-9); val sy = (size.height - 2 * pad) / maxOf(maxY - minY, 1e-9)
        val s = minOf(sx, sy)
        val ox = (size.width - (maxX - minX) * s) / 2; val oy = (size.height - (maxY - minY) * s) / 2
        fun x(i: Int) = (ox + (lo[i] * k - minX) * s).toFloat()
        fun y(i: Int) = (size.height - oy - (la[i] - minY) * s).toFloat()
        val path = Path().apply { moveTo(x(0), y(0)); for (i in 1 until la.size) lineTo(x(i), y(i)) }
        drawPath(path, Walkerias.Yellow, style = Stroke(width = 3.dp.toPx()))
        val pat = net.patterns[c.pattern]
        for (pos in (c.from + 1) until c.to) {
            val st = net.stops[pat.stops[pos]]
            val px = (ox + (st.lon * k - minX) * s).toFloat(); val py = (size.height - oy - (st.lat - minY) * s).toFloat()
            drawRect(Walkerias.LineStrong, Offset(px - 3.dp.toPx(), py - 3.dp.toPx()), Size(6.dp.toPx(), 6.dp.toPx()))
        }
        val d = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx()))
        for (i in listOf(0, la.size - 1)) drawRect(Walkerias.Yellow, Offset(x(i) - 6.dp.toPx(), y(i) - 6.dp.toPx()), Size(12.dp.toPx(), 12.dp.toPx()), style = Stroke(width = 1.dp.toPx(), pathEffect = d))
    }
}

// ---------------------------------------------------------------- busca de linhas

/**
 * Busca de linhas pelo número ou nome. Com uma viagem ([trip]): as linhas que passam perto
 * do começo e do fim vêm primeiro, e escolher uma encaixa a viagem nela (sentido, embarque e
 * descida). Registrar pelo nome só quando a linha não está no app. Sem viagem: ver a linha
 * no mapa.
 */
@Composable
private fun BusLineSearchView(
    net: BusNetwork,
    trip: BusTrip?,
    busy: Boolean,
    onBack: () -> Unit,
    onPick: (BusChoice, String) -> Unit,
    onShow: (String) -> Unit,
    modifier: Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var manual by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<BusLineHit>>(emptyList()) }
    LaunchedEffect(query, trip) {
        kotlinx.coroutines.delay(200)
        hits = withContext(Dispatchers.Default) { BusLineSearch.search(net, query, trip) }
    }
    val fit = remember(picked, trip) { if (trip == null) null else picked?.let { BusLineSearch.fit(net, it, trip) } }
    Column(modifier.fillMaxWidth()) {
        if (trip != null) BackRow("LINHA DA VIAGEM", Walkerias.Yellow, onBack)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (trip != null) {
                val st = at(trip.startMillis); val en = at(trip.endMillis)
                Text("${st.format(DAY)} · ${st.format(HOUR)} → ${en.format(HOUR)} · %.1f km".format(BR, trip.distanceM / 1000), style = Walkerias.small.copy(color = Walkerias.TextSoft))
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it.take(40); picked = null }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Número ou nome da linha", style = Walkerias.body.copy(color = Walkerias.Muted)) },
                textStyle = Walkerias.body, shape = RectangleShape,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Walkerias.Text, unfocusedBorderColor = Walkerias.LineStrong, cursorColor = Walkerias.Text),
            )
            if (query.isBlank() && trip != null) Text("Linhas que passam perto desta viagem:", style = Walkerias.small)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
            if (hits.isEmpty()) item {
                Empty(if (query.isBlank()) (if (trip != null) "Nenhuma linha conhecida passa perto. Procure pelo número ou registre pelo nome lá embaixo." else "Digite o número ou o nome da linha.") else "Nenhuma linha com esse número ou nome.")
            }
            items(hits, key = { "h-" + it.code }) { h ->
                val on = h.code == picked
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).background(if (on) Walkerias.PanelHi else Color.Transparent)
                        .semantics { selected = on }
                        .clickable(role = Role.Button) { if (trip == null) onShow(h.code) else picked = h.code }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(h.code, style = Walkerias.body.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.border(1.dp, if (on) Walkerias.Text else Walkerias.LineStrong).padding(horizontal = 6.dp, vertical = 4.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(h.name, style = Walkerias.body.copy(fontWeight = FontWeight.SemiBold), maxLines = 2)
                        val near = listOfNotNull(h.nearStartM?.let { "${it.toInt()} m do começo" }, h.nearEndM?.let { "${it.toInt()} m do fim" })
                        if (near.isNotEmpty()) Text("passa a " + near.joinToString(" e "), style = Walkerias.small.copy(color = Walkerias.Yellow))
                        if (h.incomplete) IncompleteNote()
                    }
                }
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Walkerias.LineSoft))
            }
            if (trip != null) item {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("NÃO ACHOU A LINHA?", style = Walkerias.label.copy(fontSize = 10.sp), modifier = Modifier.semantics { heading() })
                    Text("Registre pelo nome: coleta o embarque e a descida, e a linha entra na coleção como registrada por você.", style = Walkerias.small)
                    OutlinedTextField(
                        value = manual, onValueChange = { manual = it.take(40) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text("ex.: 454 EMTU", style = Walkerias.body.copy(color = Walkerias.Muted)) },
                        textStyle = Walkerias.body, shape = RectangleShape,
                        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Walkerias.Text, unfocusedBorderColor = Walkerias.LineStrong, cursorColor = Walkerias.Text),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Btn("REGISTRAR PELO NOME", Modifier.weight(1f), enabled = !busy && manual.isNotBlank()) {
                            val c = BusChoice(BusChoice.OTHER, label = manual.trim())
                            onPick(c, otherText(trip, c.label))
                        }
                        Btn("NÃO SEI A LINHA", Modifier.weight(1f), enabled = !busy) { onPick(BusChoice(BusChoice.OTHER), otherText(trip, null)) }
                    }
                }
            }
        }
        if (trip != null && picked != null) {
            Column(Modifier.fillMaxWidth().background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val f = fit
                if (f != null) {
                    val pat = net.patterns[f.pattern]
                    val (ends, passed, hops) = Bus.credit(net, BusResolution.Ride(f, auto = false))
                    Text("${pat.code} → ${pat.headsign.ifBlank { pat.name }}", style = Walkerias.body.copy(fontWeight = FontWeight.SemiBold))
                    if (pat.incomplete) Text(
                        "Linha incompleta no OpenStreetMap: o caminho é aproximado e a lista de pontos pode ter falhas. Confira o embarque e a descida.",
                        style = Walkerias.small.copy(color = Walkerias.Yellow, lineHeight = 16.sp),
                    )
                    Text("Embarque: ${net.stops[pat.stops[f.from]].name}\nDescida: ${net.stops[pat.stops[f.to]].name}", style = Walkerias.small.copy(color = Walkerias.TextSoft, lineHeight = 16.sp))
                    Text("${ends.size + passed.size} pontos e ${hops.size} trechos", style = Walkerias.small)
                    Btn(if (busy) "AGUARDE…" else "CONFIRMAR ESSA LINHA", Modifier.fillMaxWidth(), primary = true, enabled = !busy) {
                        onPick(BusChoice(pat.id, f.from, f.to), "Linha ${pat.code}: ${ends.size} pontos de embarque/desembarque e ${passed.size} de passagem.")
                    }
                } else {
                    Text("A linha $picked não passa perto do começo e do fim desta viagem.", style = Walkerias.small.copy(color = Walkerias.Yellow))
                    Btn("REGISTRAR COMO $picked ASSIM MESMO", Modifier.fillMaxWidth(), enabled = !busy) {
                        val c = BusChoice(BusChoice.OTHER, label = picked)
                        onPick(c, otherText(trip, picked))
                    }
                }
            }
        }
    }
}

private fun otherText(trip: BusTrip, label: String?): String {
    val n = listOfNotNull(trip.board, trip.alight).size
    val pts = if (n == 1) "1 ponto coletado" else "$n pontos coletados (embarque e desembarque)"
    return label?.let { "Linha $it registrada: $pts." } ?: "$pts."
}

// ---------------------------------------------------------------- mapa

@Composable
private fun BusMap(
    bus: BusSummary,
    autoZoom: Int,
    here: LatLng?,
    animateCamera: Boolean,
    threeD: Boolean,
    onToggle3d: () -> Unit,
    selectedLine: String?,
    focus: Int,
    onStop: (Int?) -> Unit,
    onLine: (String?) -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current.density
    val state = rememberExploreMapState()
    val start = remember { here ?: LatLng(-23.5503, -46.6339) }
    val camera = remember { ExploreCamera(startZoom = if (here != null) 15.0 else 12.0, minZoom = 10.0, recenterZoom = 15.5) }

    ExploreMapHost(
        state = state, start = start, camera = camera, threeD = threeD, onToggle3d = onToggle3d,
        here = here, animateCamera = animateCamera, autoZoom = autoZoom, streetNames = true, modifier = modifier,
        onInstall = { s -> BusLayers.install(s, density) },
        onClick = { m, p ->
            val pt = m.projection.toScreenLocation(p)
            val r = 14 * density
            val box = RectF(pt.x - r, pt.y - r, pt.x + r, pt.y + r)
            val st = m.queryRenderedFeatures(box, BusLayers.LAYER_STOPS, BusLayers.LAYER_STOPS_NONE).firstNotNullOfOrNull { it.getNumberProperty("i")?.toInt() }
            if (st != null) onStop(st)
            else {
                val ln = m.queryRenderedFeatures(box, *BusLayers.LAYER_HOPS).firstNotNullOfOrNull { it.getStringProperty("code") }
                if (ln != null) onLine(ln) else { onStop(null); onLine(null) }
            }
        },
    )

    LaunchedEffect(state.style, bus) {
        val s = state.style ?: return@LaunchedEffect
        val prepared = withContext(Dispatchers.Default) { BusLayers.prepare(bus) }
        if (!s.isFullyLoaded) return@LaunchedEffect
        BusLayers.apply(s, prepared)
    }

    LaunchedEffect(state.style, selectedLine, bus.net) {
        val s = state.style ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        BusLayers.select(s, bus, selectedLine)
    }

    // escolheu uma linha na coleção: enquadra os dois sentidos
    LaunchedEffect(state.map, focus) {
        if (focus == 0) return@LaunchedEffect
        val m = state.map ?: return@LaunchedEffect
        val net = bus.net ?: return@LaunchedEffect
        val pats = net.lines[selectedLine ?: return@LaunchedEffect].orEmpty()
        if (pats.isEmpty()) return@LaunchedEffect
        val b = LatLngBounds.Builder()
        pats.forEach { p -> val pat = net.patterns[p]; for (i in pat.lat.indices) b.include(LatLng(pat.lat[i], pat.lon[i])) }
        val pad = (48 * density).toInt()
        runCatching { m.go(CameraUpdateFactory.newLatLngBounds(b.build(), pad, pad, pad, pad * 3), animateCamera) }
    }
}
