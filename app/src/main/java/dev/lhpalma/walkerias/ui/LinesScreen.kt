package dev.lhpalma.walkerias.ui

import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.domain.rail.RailLine
import dev.lhpalma.walkerias.domain.rail.RailSummary
import dev.lhpalma.walkerias.domain.rail.StationState
import dev.lhpalma.walkerias.map.LinesLayers
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds

private fun lineColor(hex: String) = runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(Color.Gray)

/**
 * Mapa de LINHAS: a coleção de linhas de trem e metrô. Estação vira VISITADA quando você
 * embarca, desembarca ou faz baldeação nela, e DE PASSAGEM quando o trem só passa; o trecho
 * entre duas estações fica cheio quando você o percorre.
 */
@Composable
internal fun LinesPanel(
    rail: RailSummary,
    autoZoom: Int,
    here: LatLng?,
    animateCamera: Boolean,
    threeD: Boolean,
    onToggle3d: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var lineId by rememberSaveable { mutableStateOf<String?>(null) }
    var stationId by rememberSaveable { mutableStateOf<String?>(null) }
    var focus by remember { mutableStateOf(0) } // pedido para enquadrar a linha escolhida
    val net = rail.net
    val line = net?.lines?.firstOrNull { it.id == lineId }
    val station = stationId?.let { net?.stations?.get(it) }
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LinesMap(
                rail = rail, autoZoom = autoZoom, here = here, animateCamera = animateCamera, threeD = threeD, onToggle3d = onToggle3d,
                selectedLine = lineId, focus = focus,
                onStation = { stationId = it; if (it != null) lineId = null },
                onLine = { lineId = it; stationId = null },
                modifier = Modifier.fillMaxSize(),
            )
            LinesHud(rail, Modifier.align(Alignment.TopStart).padding(10.dp))
            val cardMod = Modifier.align(Alignment.BottomCenter).padding(10.dp)
            when {
                station != null -> StationCard(rail, station.id, onLine = { lineId = it; stationId = null; focus++ }, onClose = { stationId = null }, modifier = cardMod)
                line != null -> LineCard(rail, line, onClose = { lineId = null }, modifier = cardMod)
            }
        }
        if (net != null) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (l in net.lines) {
                    val c = rail.line(l)
                    LineChip(l, "${c[0]}/${c[1]}", selected = l.id == lineId, complete = rail.complete(l)) {
                        lineId = if (lineId == l.id) null else l.id; stationId = null; focus++
                    }
                }
            }
        }
        LinesLegend()
    }
}

@Composable
private fun LineChip(l: RailLine, count: String, selected: Boolean, complete: Boolean, onClick: () -> Unit) {
    val color = lineColor(l.color)
    Row(
        Modifier.height(36.dp).border(if (selected) 2.dp else 1.dp, if (selected) Walkerias.Text else Walkerias.Line)
            .clickable(role = Role.Button, onClickLabel = "Ver ${l.name}", onClick = onClick).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.width(30.dp).height(36.dp).background(color), contentAlignment = Alignment.Center) {
            Text(l.ref, style = Walkerias.pixel.copy(fontSize = 11.sp, color = if (color.luminance() > 0.5f) Walkerias.Bg else Color.White))
        }
        Text(count + if (complete) " ✓" else "", style = Walkerias.small.copy(fontSize = 11.sp, color = if (complete) Walkerias.Text else Walkerias.TextSoft))
    }
}

private fun Color.luminance() = 0.2126f * red + 0.7152f * green + 0.0722f * blue

@Composable
private fun LinesHud(r: RailSummary, modifier: Modifier) {
    var open by rememberSaveable { mutableStateOf(true) }
    if (!open) {
        Row(
            modifier.background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong)
                .clickable(onClickLabel = "Mostrar resumo") { open = true }.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("${r.visited + r.passed}/${r.total}", style = Walkerias.small.copy(fontSize = 12.sp, color = Walkerias.Text))
            Text("+", style = Walkerias.pixel.copy(fontSize = 12.sp, color = Walkerias.TextSoft))
        }
        return
    }
    Column(modifier.width(200.dp).background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("ESTAÇÕES", style = Walkerias.label, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(24.dp).border(1.dp, Walkerias.Line).clickable(onClickLabel = "Minimizar resumo") { open = false },
                contentAlignment = Alignment.Center,
            ) { Text("–", style = Walkerias.pixel.copy(fontSize = 12.sp, color = Walkerias.TextSoft)) }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${r.visited + r.passed}", style = Walkerias.value.copy(fontSize = 26.sp))
            Text(" / ${r.total}", style = Walkerias.small.copy(fontSize = 13.sp), modifier = Modifier.padding(bottom = 3.dp))
        }
        Text("${r.visited} visitadas · ${r.passed} de passagem", style = Walkerias.small.copy(fontSize = 10.sp))
        Text("TRECHOS ${r.hops.size} / ${r.net?.totalHops ?: 0} · LINHAS COMPLETAS ${r.completeLines} / ${r.net?.lines?.size ?: 0}", style = Walkerias.label.copy(color = Walkerias.TextSoft))
    }
}

@Composable
private fun LineCard(r: RailSummary, l: RailLine, onClose: () -> Unit, modifier: Modifier) {
    val c = r.line(l)
    val color = lineColor(l.color)
    Column(modifier.fillMaxWidth().background(Walkerias.Bg).border(1.dp, color).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("LINHA ${l.ref} · ${l.operator}", style = Walkerias.label.copy(color = color))
                Text(l.name.substringAfter(" - ", l.name), style = Walkerias.body.copy(fontSize = 16.sp))
            }
            CloseX("Fechar linha", onClose)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stat("${c[0]} / ${c[1]}", "estações")
            Stat("${c[2]} / ${c[3]}", "trechos")
        }
        Bar(if (c[3] == 0) 0f else c[2].toFloat() / c[3], color)
        Text(
            if (r.complete(l)) "Linha completa: você percorreu todos os trechos."
            else "Percorra os trechos que faltam para completar a linha. Embarcar ou desembarcar numa estação marca ela como visitada.",
            style = Walkerias.small,
        )
    }
}

@Composable
private fun StationCard(r: RailSummary, id: String, onLine: (String) -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val net = r.net ?: return
    val s = net.stations[id] ?: return
    val state = r.state(id)
    val fmt = remember { DateTimeFormatter.ofPattern("dd/MM/yy") }
    Column(modifier.fillMaxWidth().background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    when (state) { StationState.VISITED -> "ESTAÇÃO VISITADA"; StationState.PASSED -> "DE PASSAGEM"; else -> "A DESCOBRIR" },
                    style = Walkerias.label.copy(color = if (state == StationState.UNKNOWN) Walkerias.Muted else Walkerias.Text),
                )
                Text(s.name, style = Walkerias.body.copy(fontSize = 16.sp))
            }
            CloseX("Fechar estação", onClose)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (l in net.linesOf[id].orEmpty()) {
                val color = lineColor(l.color)
                Box(
                    Modifier.size(width = 34.dp, height = 28.dp).background(color).clickable(role = Role.Button, onClickLabel = "Ver ${l.name}") { onLine(l.id) },
                    contentAlignment = Alignment.Center,
                ) { Text(l.ref, style = Walkerias.pixel.copy(fontSize = 11.sp, color = if (color.luminance() > 0.5f) Walkerias.Bg else Color.White)) }
            }
        }
        Text(
            when (state) {
                StationState.VISITED -> "Primeira vez: " + (r.firstVisit[id]?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(fmt) } ?: "—")
                StationState.PASSED -> "O trem já passou por aqui. Embarque ou desembarque para visitar."
                else -> "Embarque, desembarque ou faça baldeação aqui para descobrir."
            },
            style = Walkerias.small,
        )
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column {
        Text(value, style = Walkerias.value.copy(fontSize = 20.sp))
        Text(label, style = Walkerias.small.copy(fontSize = 10.sp))
    }
}

@Composable
private fun Bar(f: Float, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in 0 until 20) Box(Modifier.weight(1f).height(8.dp).background(if (i < (f * 20).toInt()) color else Walkerias.Line))
    }
}

@Composable
private fun CloseX(desc: String, onClose: () -> Unit) {
    Box(
        Modifier.size(44.dp).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) { Text("X", style = Walkerias.pixel.copy(color = Walkerias.TextSoft)) }
}

@Composable
private fun LinesLegend() {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).border(1.dp, Walkerias.Line).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically,
    ) {
        StationKey("VISITADA", StationState.VISITED)
        StationKey("DE PASSAGEM", StationState.PASSED)
        StationKey("A DESCOBRIR", StationState.UNKNOWN)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Canvas(Modifier.size(width = 16.dp, height = 8.dp)) {
                drawLine(Walkerias.Text, Offset(0f, size.height / 2), Offset(size.width / 2, size.height / 2), strokeWidth = 3 * density)
                drawLine(Walkerias.Muted, Offset(size.width / 2, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 1.5f * density,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(2 * density, 2 * density)))
            }
            Text("TRECHO", style = Walkerias.label.copy(fontSize = 8.sp, color = Walkerias.TextSoft))
        }
    }
}

@Composable
private fun StationKey(text: String, state: StationState) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.size(10.dp)) {
            val w = size.width
            when (state) {
                StationState.VISITED -> drawRect(Walkerias.Text)
                StationState.PASSED -> drawRect(Walkerias.Text, Offset(0f, w / 2), Size(w, w / 2))
                else -> Unit
            }
            drawRect(Walkerias.Text, style = Stroke(width = w / 6))
        }
        Text(text, style = Walkerias.label.copy(fontSize = 8.sp, color = Walkerias.TextSoft))
    }
}

// ---------------------------------------------------------------------------------------

@Composable
private fun LinesMap(
    rail: RailSummary,
    autoZoom: Int,
    here: LatLng?,
    animateCamera: Boolean,
    threeD: Boolean,
    onToggle3d: () -> Unit,
    selectedLine: String?,
    focus: Int,
    onStation: (String?) -> Unit,
    onLine: (String?) -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current.density
    val state = rememberExploreMapState()
    // começa na Sé, vendo o centro da rede (ou perto de você, se já tiver posição)
    val start = remember { here ?: LatLng(-23.5503, -46.6339) }
    val camera = remember { ExploreCamera(startZoom = if (here != null) 13.5 else 11.0, minZoom = 9.0, recenterZoom = 15.0) }

    ExploreMapHost(
        state = state, start = start, camera = camera, threeD = threeD, onToggle3d = onToggle3d,
        here = here, animateCamera = animateCamera, autoZoom = autoZoom, streetNames = false, modifier = modifier,
        onInstall = { s -> LinesLayers.install(s, density) },
        onClick = { m, p ->
            val pt = m.projection.toScreenLocation(p)
            val r = 14 * density
            val box = RectF(pt.x - r, pt.y - r, pt.x + r, pt.y + r)
            val st = m.queryRenderedFeatures(box, LinesLayers.LAYER_STATIONS).firstNotNullOfOrNull { it.getStringProperty("id") }
            if (st != null) onStation(st)
            else {
                val ln = m.queryRenderedFeatures(box, *LinesLayers.LAYER_HOPS).firstNotNullOfOrNull { it.getStringProperty("line") }
                if (ln != null) onLine(ln) else { onStation(null); onLine(null) }
            }
        },
    )

    LaunchedEffect(state.style, rail) {
        val s = state.style ?: return@LaunchedEffect
        val prepared = withContext(Dispatchers.Default) { LinesLayers.prepare(rail) }
        if (!s.isFullyLoaded) return@LaunchedEffect
        LinesLayers.apply(s, prepared)
    }

    LaunchedEffect(state.style, selectedLine, rail.net) {
        val s = state.style ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        LinesLayers.select(s, rail, selectedLine)
    }

    // escolheu uma linha na lista: enquadra ela
    LaunchedEffect(state.map, focus) {
        if (focus == 0) return@LaunchedEffect
        val m = state.map ?: return@LaunchedEffect
        val l = rail.net?.lines?.firstOrNull { it.id == selectedLine } ?: return@LaunchedEffect
        val b = LatLngBounds.Builder()
        l.hops.forEach { h -> for (i in h.lat.indices) b.include(LatLng(h.lat[i], h.lon[i])) }
        val pad = (48 * density).toInt()
        runCatching { m.go(CameraUpdateFactory.newLatLngBounds(b.build(), pad, pad, pad, pad * 4), animateCamera) }
    }
}
