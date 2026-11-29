package dev.lhpalma.walkerias.ui

import dev.lhpalma.walkerias.domain.explore.ExploreGrid
import dev.lhpalma.walkerias.domain.streets.StreetsSummary

import dev.lhpalma.walkerias.data.Effects

import dev.lhpalma.walkerias.data.Effect

import androidx.compose.runtime.saveable.rememberSaveable

import org.maplibre.android.maps.MapLibreMapOptions

import android.view.View

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.lhpalma.walkerias.data.MapMode
import dev.lhpalma.walkerias.data.Settings
import dev.lhpalma.walkerias.domain.explore.DistrictLevel
import dev.lhpalma.walkerias.domain.explore.DistrictState
import dev.lhpalma.walkerias.domain.explore.ExploreDistrict
import dev.lhpalma.walkerias.domain.explore.ExploreSummary
import dev.lhpalma.walkerias.domain.explore.VisitRules
import dev.lhpalma.walkerias.map.ExploreLayers
import dev.lhpalma.walkerias.map.MapStyle
import dev.lhpalma.walkerias.ui.theme.Walkerias
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import java.util.Locale

private val Yellow = Color(0xFFF2C94C)

/**
 * Aba EXPLORAR, com dois mapas que não se misturam:
 * - RUAS: cada rua dos bairros onde você andou, descoberta com 90% andado;
 * - REGIÕES: névoa pixelada que abre onde você andou, bairros com ◇ e a % liberada.
 */
@Composable
fun ExploreScreen(
    summary: ExploreSummary,
    cells: Set<Long>,
    settings: Settings,
    here: LatLng?,
    streets: StreetsSummary = StreetsSummary.EMPTY,
    streetStatus: String? = null,
    onDownloadStreets: () -> Unit = {},
) {
    var selectedId by remember { mutableStateOf<Long?>(null) }
    val selected = summary.districts.firstOrNull { it.district.id == selectedId }
    var streetsMode by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Segment("RUAS", on = streetsMode, modifier = Modifier.weight(1f)) { streetsMode = true }
            Segment("REGIÕES", on = !streetsMode, modifier = Modifier.weight(1f)) { streetsMode = false }
        }
        if (streetsMode) {
            StreetsPanel(
                streets = streets, regions = summary, status = streetStatus, autoZoom = settings.autoZoom, here = here,
                animateCamera = Effect.CAMERA in settings.effects, onDownload = onDownloadStreets,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            return@Column
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ExploreMap(
                summary = summary, cells = cells, selected = selected, streetNames = settings.streetNames,
                autoZoom = settings.autoZoom, here = here, effects = settings.effects,
                onSelect = { selectedId = it }, modifier = Modifier.fillMaxSize(),
            )
            Hud(summary, Modifier.align(Alignment.TopStart).padding(10.dp))
            if (selected != null) {
                DistrictCard(selected, onClose = { selectedId = null }, modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp))
            }
        }
        Legend()
    }
}

@Composable
private fun Segment(text: String, on: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().height(36.dp)
            .background(if (on) Walkerias.Text else Color.Transparent)
            .border(1.dp, if (on) Walkerias.Text else Walkerias.Line)
            .semantics { selected = on }
            .clickable(enabled = enabled, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Walkerias.pixel.copy(fontSize = 10.sp, color = when { on -> Walkerias.Bg; enabled -> Walkerias.TextSoft; else -> Walkerias.Muted }))
    }
}

@Composable
private fun Hud(s: ExploreSummary, modifier: Modifier) {
    var open by rememberSaveable { mutableStateOf(true) }
    if (!open) {
        // minimizado: só o placar, toque para abrir de novo
        Row(
            modifier.background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong)
                .clickable(onClickLabel = "Mostrar resumo") { open = true }
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("${s.visited}/${s.total}", style = Walkerias.small.copy(fontSize = 12.sp, color = Walkerias.Text))
            Text("+", style = Walkerias.pixel.copy(fontSize = 12.sp, color = Walkerias.TextSoft))
        }
        return
    }
    Column(modifier.width(180.dp).background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong).padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("BAIRROS VISITADOS", style = Walkerias.label, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(24.dp).border(1.dp, Walkerias.Line).clickable(onClickLabel = "Minimizar resumo") { open = false },
                contentAlignment = Alignment.Center,
            ) { Text("–", style = Walkerias.pixel.copy(fontSize = 12.sp, color = Walkerias.TextSoft)) }
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${s.visited}", style = Walkerias.value.copy(fontSize = 26.sp))
            Text(" / ${s.total}", style = Walkerias.small.copy(fontSize = 13.sp), modifier = Modifier.padding(bottom = 3.dp))
        }
        val pct = if (s.cityPct < 1) String.format(Locale.forLanguageTag("pt-BR"), "%.2f", s.cityPct) else String.format(Locale.forLanguageTag("pt-BR"), "%.1f", s.cityPct)
        val km2 = String.format(Locale.forLanguageTag("pt-BR"), "%.1f", s.freedKm2)
        Text(if (s.city.isBlank()) "$km2 km² liberados" else "${s.city.uppercase()} · $pct% · $km2 km²", style = Walkerias.small.copy(fontSize = 10.sp))
    }
}

@Composable
private fun DistrictCard(d: ExploreDistrict, onClose: () -> Unit, modifier: Modifier) {
    val vis = d.state == DistrictState.VISITED
    Column(
        modifier.fillMaxWidth().background(Walkerias.Bg).border(1.dp, if (vis) Walkerias.Text else Yellow).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    when (d.state) { DistrictState.VISITED -> "VISITADO"; DistrictState.PASSED -> "DE PASSAGEM"; else -> "NÃO VISITADO" },
                    style = Walkerias.label.copy(color = if (vis) Walkerias.Muted else Yellow),
                )
                Text(d.district.name, style = Walkerias.body.copy(fontSize = 16.sp))
            }
            Box(
                Modifier.size(44.dp).clickable(role = Role.Button, onClick = onClose).semantics { contentDescription = "Fechar bairro" },
                contentAlignment = Alignment.Center,
            ) { Text("X", style = Walkerias.pixel.copy(color = Walkerias.TextSoft)) }
        }
        if (vis || d.pct > 0) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${d.pct}%", style = Walkerias.value.copy(fontSize = 24.sp))
                Text(" liberado", style = Walkerias.small, modifier = Modifier.weight(1f).padding(bottom = 3.dp))
                Text(d.level.label, style = Walkerias.pixel.copy(fontSize = 10.sp))
            }
            LevelBar(d.pct)
        }
        val next = DistrictLevel.next(d.pct)
        Text(
            when {
                !vis -> if (d.state == DistrictState.PASSED) "Você só cruzou de veículo. Para visitar: fique 10 min parado ou libere ${(VisitRules.MIN_PATH_FRACTION * 100).toInt()}% a pé."
                else "Você nunca entrou aqui. Para visitar: fique 10 min parado ou libere ${(VisitRules.MIN_PATH_FRACTION * 100).toInt()}% a pé."
                next == null -> "Bairro 100% liberado."
                else -> "Faltam ${next.minPct - d.pct}% para ${next.label}. Ande pelas quadras com névoa; dar a volta na quadra libera o miolo."
            },
            style = Walkerias.small,
        )
    }
}

@Composable
private fun LevelBar(pct: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            for (i in 0 until 20) {
                val lit = i < pct / 5
                Box(Modifier.weight(1f).height(8.dp).background(when { lit -> Walkerias.Text; (i + 1) % 5 == 0 -> Walkerias.LineStrong; else -> Walkerias.Line }))
            }
        }
        Row {
            listOf("MAPEADO", "INFILTRADO", "DOMINADO", "LIBERADO").forEach {
                Text(it, style = Walkerias.label.copy(fontSize = 7.sp), modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Legend() {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).border(1.dp, Walkerias.Line).padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically,
    ) {
        LegendItem("BLOQUEADA") { Canvas(Modifier.size(12.dp)) { drawRect(Color(0xFF1B1E21)); drawRect(Color(0xFF2B3034), size = Size(size.width / 2, size.height / 2)); drawRect(Color.White, Offset(size.width * 0.4f, size.height * 0.55f), Size(size.width / 6, size.height / 6)) } }
        LegendItem("VISITADO") { Box(Modifier.size(8.dp).background(Walkerias.Text)) }
        LegendItem("DE PASSAGEM") { Diamond(half = true) }
        LegendItem("NÃO VISITADO") { Diamond(half = false) }
    }
}

@Composable
private fun LegendItem(text: String, icon: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        icon(); Text(text, style = Walkerias.label.copy(fontSize = 8.sp, color = Walkerias.TextSoft))
    }
}

@Composable
private fun Diamond(half: Boolean) {
    Canvas(Modifier.size(12.dp)) {
        val w = size.width; val s = w / 8
        val p = Path().apply { moveTo(w / 2, s); lineTo(w - s, w / 2); lineTo(w / 2, w - s); lineTo(s, w / 2); close() }
        if (half) drawPath(Path().apply { moveTo(w / 2, s); lineTo(s, w / 2); lineTo(w / 2, w - s); close() }, Yellow)
        drawPath(p, Yellow, style = Stroke(width = s))
    }
}

// ---------------------------------------------------------------------------------------

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun ExploreMap(
    summary: ExploreSummary,
    cells: Set<Long>,
    selected: ExploreDistrict?,
    streetNames: Boolean,
    autoZoom: Int,
    here: LatLng?,
    effects: Effects,
    onSelect: (Long?) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val density = context.resources.displayMetrics.density
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // TextureView e cor de carregamento escura: com o GLSurfaceView o primeiro quadro às vezes
    // só saía depois de um toque, e o fundo bege padrão aparecia no lugar do mapa.
    val mapView = remember {
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true).foregroundLoadColor(0xFF0B0C0D.toInt()))
            .apply { onCreate(Bundle()) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var cameraTick by remember { mutableStateOf(0) }
    var fog by remember { mutableStateOf<ExploreLayers.FogArea?>(null) }
    /** Centro (linha, coluna) da imagem de névoa; muda só quando a câmera chega perto da borda. */
    var fogCenter by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val start = remember { here ?: LatLng(-23.5614, -46.6559) }
    val detail = Effect.FOG_DETAIL in effects
    val animated = Effect.FOG_ANIMATION in effects && detail
    val dots = Effect.FOG_DOTS in effects
    val animateCamera = Effect.CAMERA in effects
    val currentSummary by rememberUpdatedState(summary)
    val currentOnSelect by rememberUpdatedState(onSelect)

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        // Só liga o mapa depois que a view entrou na tela: a aba abre com a Activity já em
        // RESUMED, e o onStart/onResume antes do attach deixava o mapa sem desenhar.
        val attach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { lifecycle.addObserver(observer) }
            override fun onViewDetachedFromWindow(v: View) = Unit
        }
        if (mapView.isAttachedToWindow) lifecycle.addObserver(observer) else mapView.addOnAttachStateChangeListener(attach)
        onDispose {
            mapView.removeOnAttachStateChangeListener(attach)
            lifecycle.removeObserver(observer)
            mapView.onPause(); mapView.onStop(); mapView.onDestroy()
        }
    }

    Box(modifier) {
        AndroidView(factory = {
            mapView.also { view ->
                view.setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> v.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                view.getMapAsync { m ->
                    m.uiSettings.isLogoEnabled = false
                    m.uiSettings.isCompassEnabled = false
                    m.uiSettings.isRotateGesturesEnabled = false
                    m.uiSettings.isTiltGesturesEnabled = false
                    m.uiSettings.setAttributionTintColor(0xFF8E959B.toInt())
                    // Mais longe que isso a névoa não cabe numa imagem só.
                    m.setMinZoomPreference(12.0)
                    m.setMaxZoomPreference(18.0)
                    m.cameraPosition = CameraPosition.Builder().target(start).zoom(14.0).build()
                    fun checkFog() {
                        val area = fog
                        if (area != null && ExploreLayers.covers(area, m.projection.visibleRegion.latLngBounds)) return
                        val t = m.cameraPosition.target ?: return
                        // centro arredondado de 32 em 32: arrastando o mapa, a névoa é refeita a cada ~1,3 km, não a cada quadro
                        val next = snap(ExploreGrid.row(t.latitude)) to snap(ExploreGrid.col(t.longitude))
                        if (area == null || next != fogCenter) fogCenter = next
                    }
                    // na hora que a câmera se mexe, não só quando para: a névoa nova já vai sendo feita
                    m.addOnCameraMoveListener { checkFog() }
                    m.addOnCameraIdleListener { checkFog(); cameraTick++ }
                    m.addOnMapClickListener { p ->
                        currentOnSelect(currentSummary.districts.firstOrNull { it.district.contains(p.latitude, p.longitude) }?.district?.id)
                        true
                    }
                    map = m
                }
            }
        }, modifier = Modifier.fillMaxSize())

        if (here != null) {
            RecenterButton(active = false, modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp)) {
                map?.go(CameraUpdateFactory.newLatLngZoom(here, 15.5), animateCamera)
            }
        }
    }

    LaunchedEffect(map, streetNames, autoZoom) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromJson(MapStyle.json(MapMode.ONLY_2D, autoZoom, streetNames))) { s ->
            ExploreLayers.install(s, density, start)
            fog = null
            style = s
            m.triggerRepaint()
            val t = m.cameraPosition.target ?: start
            fogCenter = snap(ExploreGrid.row(t.latitude)) to snap(ExploreGrid.col(t.longitude))
            cameraTick++
        }
    }

    // Névoa: refaz quando a câmera chega perto da borda da imagem, quando abrem quadrados novos
    // ou quando os efeitos mudam. Zoom não refaz nada.
    LaunchedEffect(style, fogCenter, cells, detail, animated) {
        val s = style ?: return@LaunchedEffect
        val (r, c) = fogCenter ?: return@LaunchedEffect
        val img = withContext(Dispatchers.Default) { ExploreLayers.computeFog(r, c, cells, detail, animated) }
        fog = ExploreLayers.applyFog(s, img)
    }

    // Nuvens: as duas camadas se alternam num ciclo de ~7 s.
    LaunchedEffect(style, animated) {
        val s = style ?: return@LaunchedEffect
        if (!animated) return@LaunchedEffect
        val t0 = System.nanoTime()
        while (true) {
            ExploreLayers.animateClouds(s, ((System.nanoTime() - t0) / 1e9 / 7.0) % 1.0)
            delay(80)
        }
    }

    // Bairros: limites, ◇ e textos.
    LaunchedEffect(style, summary, selected) {
        val s = style ?: return@LaunchedEffect
        val labels = summary.districts.map { d ->
            when (d.state) {
                DistrictState.VISITED -> ExploreLayers.Label(d.district, "${d.district.name.uppercase()}\n${d.pct}% · ${d.level.label}", "explore-sq", "#EDEDED", 0)
                DistrictState.PASSED -> ExploreLayers.Label(d.district, "${d.district.name.uppercase()}\nDE PASSAGEM", "explore-dia-half", ExploreLayers.YELLOW, 1)
                DistrictState.NOT_VISITED -> ExploreLayers.Label(d.district, "${d.district.name.uppercase()}\nNÃO VISITADO", "explore-dia-empty", ExploreLayers.YELLOW, 2)
            }
        }
        ExploreLayers.updateDistricts(s, summary.districts.map { it.district }, labels, selected?.district)
    }

    // Pontos andando a esmo dentro da névoa (na parte que está na tela).
    LaunchedEffect(style, fog, cameraTick, dots) {
        val s = style ?: return@LaunchedEffect
        if (!dots) { ExploreLayers.clearDots(s); return@LaunchedEffect }
        val area = fog ?: return@LaunchedEffect
        val bounds = map?.projection?.visibleRegion?.latLngBounds ?: return@LaunchedEffect
        val walkers = ExploreLayers.spawn(area, bounds, 60)
        while (true) {
            ExploreLayers.step(s, area, walkers)
            delay(280)
        }
    }
}

private fun snap(v: Int) = Math.floorDiv(v, 32) * 32 + 16
