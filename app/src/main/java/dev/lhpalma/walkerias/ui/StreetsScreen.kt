package dev.lhpalma.walkerias.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.domain.explore.ExploreDistrict
import dev.lhpalma.walkerias.domain.explore.ExploreSummary
import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.domain.streets.StreetProgressView
import dev.lhpalma.walkerias.domain.streets.StreetRules
import dev.lhpalma.walkerias.domain.streets.StreetState
import dev.lhpalma.walkerias.domain.streets.StreetsSummary
import dev.lhpalma.walkerias.map.MapColors
import dev.lhpalma.walkerias.map.StreetsLayers
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.geometry.LatLng


/** O que foi tocado no mapa de ruas. */
private sealed interface StreetPick {
    data class OfStreet(val district: Long, val index: Int) : StreetPick
    data class OfDistrict(val id: Long) : StreetPick
}

/**
 * Mapa de RUAS da aba EXPLORAR: cada rua dos bairros onde você andou, descoberta quando você
 * anda 90% dela. Placar por bairro (X/Y) e da cidade (sem porcentagem).
 */
@Composable
internal fun StreetsPanel(
    streets: StreetsSummary,
    regions: ExploreSummary,
    status: String?,
    autoZoom: Int,
    here: LatLng?,
    animateCamera: Boolean,
    onDownload: () -> Unit,
    threeD: Boolean = false,
    onToggle3d: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var pick by remember { mutableStateOf<StreetPick?>(null) }
    val pickedStreet = (pick as? StreetPick.OfStreet)?.let { p -> streets.views.firstOrNull { it.district == p.district && it.index == p.index } }
    val pickedDistrict = (pick as? StreetPick.OfDistrict)?.let { p -> regions.districts.firstOrNull { it.district.id == p.id } }
    Column(modifier) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            StreetsMap(
                streets = streets, regions = regions, autoZoom = autoZoom, here = here, animateCamera = animateCamera,
                threeD = threeD, onToggle3d = onToggle3d, selected = pickedStreet, onPick = { pick = it }, modifier = Modifier.fillMaxSize(),
            )
            StreetsHud(streets, regions, status, Modifier.align(Alignment.TopStart).padding(10.dp))
            val cardMod = Modifier.align(Alignment.BottomCenter).padding(10.dp)
            when {
                pickedStreet != null -> StreetCard(pickedStreet, regions, onClose = { pick = null }, modifier = cardMod)
                pickedDistrict != null -> DistrictStreetsCard(pickedDistrict, streets, onDownload, onClose = { pick = null }, modifier = cardMod)
            }
        }
        StreetsLegend()
    }
}

@Composable
private fun StreetsHud(s: StreetsSummary, regions: ExploreSummary, status: String?, modifier: Modifier) {
    var open by rememberSaveable { mutableStateOf(true) }
    if (!open) {
        Row(
            modifier.background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong)
                .clickable(onClickLabel = "Mostrar resumo") { open = true }
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("${s.discovered} RUAS", style = Walkerias.small.copy(fontSize = 12.sp, color = Walkerias.Text))
            Text("+", style = Walkerias.pixel.copy(fontSize = 12.sp, color = Walkerias.TextSoft))
        }
        return
    }
    Column(modifier.width(200.dp).background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("RUAS DESCOBERTAS", style = Walkerias.label, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(24.dp).border(1.dp, Walkerias.Line).clickable(onClickLabel = "Minimizar resumo") { open = false },
                contentAlignment = Alignment.Center,
            ) { Text("–", style = Walkerias.pixel.copy(fontSize = 12.sp, color = Walkerias.TextSoft)) }
        }
        Text("${s.discovered}", style = Walkerias.value.copy(fontSize = 26.sp))
        val city = regions.city.uppercase().ifBlank { "CIDADE" }
        Text(
            if (s.byDistrict.isEmpty()) "Ande por um bairro e as ruas dele aparecem aqui."
            else "$city · ${s.inProgress} andando · ${s.byDistrict.size} bairro(s)",
            style = Walkerias.small.copy(fontSize = 10.sp),
        )
        if (status != null) Text(status, style = Walkerias.small.copy(fontSize = 10.sp, color = Walkerias.Yellow))
    }
}

@Composable
private fun StreetCard(v: StreetProgressView, regions: ExploreSummary, onClose: () -> Unit, modifier: Modifier) {
    val found = v.state == StreetState.DISCOVERED
    val district = regions.districts.firstOrNull { it.district.id == v.district }?.district?.name.orEmpty()
    Column(
        modifier.fillMaxWidth().background(Walkerias.Bg).border(1.dp, if (found) Walkerias.Text else Walkerias.Yellow).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    when (v.state) { StreetState.DISCOVERED -> "RUA DESCOBERTA"; StreetState.IN_PROGRESS -> "ANDANDO"; else -> "A DESCOBRIR" } +
                        if (district.isNotBlank()) " · ${district.uppercase()}" else "",
                    style = Walkerias.label.copy(color = if (found) Walkerias.Muted else Walkerias.Yellow),
                )
                Text(v.street.name, style = Walkerias.body.copy(fontSize = 16.sp))
            }
            CloseBox("Fechar rua", onClose)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${v.pct}%", style = Walkerias.value.copy(fontSize = 24.sp))
            Text(" andado", style = Walkerias.small, modifier = Modifier.weight(1f).padding(bottom = 3.dp))
            Text(km(v.walkedCount * StreetRules.STEP_M) + " de " + km(v.street.lengthM), style = Walkerias.small.copy(fontSize = 10.sp))
        }
        StreetBar(v.pct)
        Text(
            if (found) "Rua descoberta neste bairro."
            else "Ande ${(StreetRules.DISCOVERED * 100).toInt()}% dela para descobrir. Faltam ${km(maxOf(0.0, StreetRules.DISCOVERED * v.street.samples - v.walkedCount) * StreetRules.STEP_M)}.",
            style = Walkerias.small,
        )
    }
}

@Composable
private fun DistrictStreetsCard(d: ExploreDistrict, s: StreetsSummary, onDownload: () -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val counts = s.byDistrict[d.district.id]
    Column(
        modifier.fillMaxWidth().background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("BAIRRO", style = Walkerias.label)
                Text(d.district.name, style = Walkerias.body.copy(fontSize = 16.sp))
            }
            CloseBox("Fechar bairro", onClose)
        }
        if (counts != null) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${counts.first}", style = Walkerias.value.copy(fontSize = 24.sp))
                Text(" / ${counts.second} ruas descobertas", style = Walkerias.small, modifier = Modifier.padding(bottom = 3.dp))
            }
            val going = s.views.count { it.district == d.district.id && it.state == StreetState.IN_PROGRESS }
            Text(if (going > 0) "$going rua(s) andando. Toque numa rua para ver quanto falta." else "Toque numa rua para ver quanto falta.", style = Walkerias.small)
        } else {
            Text(
                if (d.freed > 0) "As ruas deste bairro ainda não foram baixadas." else "Você ainda não andou aqui. As ruas são baixadas quando você anda no bairro.",
                style = Walkerias.small,
            )
            if (d.freed > 0) {
                Box(
                    Modifier.fillMaxWidth().height(40.dp).border(1.dp, Walkerias.Text).clickable(role = Role.Button, onClick = onDownload),
                    contentAlignment = Alignment.Center,
                ) { Text("BAIXAR RUAS", style = Walkerias.pixel.copy(fontSize = 10.sp)) }
            }
        }
    }
}

@Composable
private fun CloseBox(desc: String, onClose: () -> Unit) {
    Box(
        Modifier.size(44.dp).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) { Text("X", style = Walkerias.pixel.copy(color = Walkerias.TextSoft)) }
}

/** 20 blocos, com a marca dos 90% que descobrem a rua. */
@Composable
private fun StreetBar(pct: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in 0 until 20) {
            val lit = i < pct / 5
            val goal = i == 17
            Box(Modifier.weight(1f).height(8.dp).background(when { lit && pct >= 90 -> Walkerias.Text; lit -> Walkerias.Yellow; goal -> Walkerias.LineStrong; else -> Walkerias.Line }))
        }
    }
}

private fun km(m: Double) = if (m < 1000) "${m.toInt()} m" else String.format(Locale.forLanguageTag("pt-BR"), "%.1f km", m / 1000)

@Composable
private fun StreetsLegend() {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).border(1.dp, Walkerias.Line).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically,
    ) {
        LineItem("DESCOBERTA", Walkerias.Text, 3f, dashed = false)
        LineItem("ANDANDO", Walkerias.Yellow, 3f, dashed = false)
        LineItem("A DESCOBRIR", Walkerias.Muted, 1.5f, dashed = true)
    }
}

@Composable
private fun LineItem(text: String, color: Color, width: Float, dashed: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.size(width = 16.dp, height = 8.dp)) {
            drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = width * density / 2,
                pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(2 * density, 3 * density)) else null)
        }
        Text(text, style = Walkerias.label.copy(fontSize = 8.sp, color = Walkerias.TextSoft))
    }
}

// ---------------------------------------------------------------------------------------

private val STREETS_CAMERA = ExploreCamera(startZoom = 15.0, minZoom = 11.0, recenterZoom = 16.0)

@Composable
private fun StreetsMap(
    streets: StreetsSummary,
    regions: ExploreSummary,
    autoZoom: Int,
    here: LatLng?,
    animateCamera: Boolean,
    threeD: Boolean,
    onToggle3d: () -> Unit,
    selected: StreetProgressView?,
    onPick: (StreetPick?) -> Unit,
    modifier: Modifier,
) {
    val state = rememberExploreMapState()
    val start = remember { here ?: LatLng(-23.5614, -46.6559) }
    val currentStreets by rememberUpdatedState(streets)
    val currentRegions by rememberUpdatedState(regions)

    // Sem nomes do mapa base: o nome aparece quando você descobre a rua. No 3D, os prédios
    // ficam embaixo do véu escuro e as ruas por cima deles, para nenhuma rua sumir atrás de um prédio.
    ExploreMapHost(
        state = state, start = start, camera = STREETS_CAMERA, threeD = threeD, onToggle3d = onToggle3d,
        here = here, animateCamera = animateCamera, autoZoom = autoZoom, streetNames = false, modifier = modifier,
        onInstall = { s -> StreetsLayers.install(s) },
        onClick = { m, p ->
            // rua a até ~20 m de tela-metros no zoom atual, senão o bairro
            val tolM = maxOf(15.0, m.projection.getMetersPerPixelAtLatitude(p.latitude) * 24)
            val street = nearestStreet(currentStreets.views, p.latitude, p.longitude, tolM)
            onPick(
                street?.let { StreetPick.OfStreet(it.district, it.index) }
                    ?: currentRegions.districts.firstOrNull { it.district.contains(p.latitude, p.longitude) }?.let { StreetPick.OfDistrict(it.district.id) }
            )
        },
    )

    LaunchedEffect(state.style, streets, regions) {
        val s = state.style ?: return@LaunchedEffect
        val withData = streets.byDistrict.keys
        val shown = regions.districts.filter { it.district.id in withData || it.freed > 0 }
        val labels = shown.map { d ->
            val c = streets.byDistrict[d.district.id]
            if (c != null) StreetsLayers.Label(d.district, "${d.district.name.uppercase()}\n${c.first} / ${c.second} RUAS", MapColors.TEXT)
            else StreetsLayers.Label(d.district, "${d.district.name.uppercase()}\nRUAS A BAIXAR", MapColors.YELLOW)
        }
        val prepared = withContext(Dispatchers.Default) { StreetsLayers.prepare(streets.views, shown.map { it.district }, labels) }
        if (!s.isFullyLoaded) return@LaunchedEffect
        StreetsLayers.apply(s, prepared)
    }

    LaunchedEffect(state.style, selected) {
        val s = state.style ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        StreetsLayers.select(s, selected)
    }
}

/** A rua com uma amostra mais perto do toque, até [tolM]. */
private fun nearestStreet(views: List<StreetProgressView>, lat: Double, lon: Double, tolM: Double): StreetProgressView? {
    val dLat = tolM / 110_574.0
    var best: StreetProgressView? = null
    var bestD = tolM
    for (v in views) {
        val st = v.street
        if (lat < st.minLat - dLat || lat > st.maxLat + dLat || lon < st.minLon - dLat * 1.1 || lon > st.maxLon + dLat * 1.1) continue
        for (w in st.ways) for (i in 0 until w.size - 1) {
            val d = Geo.segDistM(lat, lon, w.lat[i], w.lon[i], w.lat[i + 1], w.lon[i + 1])
            if (d < bestD) { bestD = d; best = v }
        }
    }
    return best
}
