package dev.lhpalma.walkerias.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.lhpalma.walkerias.data.MapMode
import dev.lhpalma.walkerias.domain.explore.ExploreDistrict
import dev.lhpalma.walkerias.domain.explore.ExploreSummary
import dev.lhpalma.walkerias.domain.streets.StreetProgressView
import dev.lhpalma.walkerias.domain.streets.StreetRules
import dev.lhpalma.walkerias.domain.streets.StreetState
import dev.lhpalma.walkerias.domain.streets.StreetsSummary
import dev.lhpalma.walkerias.map.HereLayer
import dev.lhpalma.walkerias.map.MapStyle
import dev.lhpalma.walkerias.map.StreetsLayers
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

private val Yellow = Color(0xFFF2C94C)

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
        if (status != null) Text(status, style = Walkerias.small.copy(fontSize = 10.sp, color = Yellow))
    }
}

@Composable
private fun StreetCard(v: StreetProgressView, regions: ExploreSummary, onClose: () -> Unit, modifier: Modifier) {
    val found = v.state == StreetState.DISCOVERED
    val district = regions.districts.firstOrNull { it.district.id == v.district }?.district?.name.orEmpty()
    Column(
        modifier.fillMaxWidth().background(Walkerias.Bg).border(1.dp, if (found) Walkerias.Text else Yellow).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    when (v.state) { StreetState.DISCOVERED -> "RUA DESCOBERTA"; StreetState.IN_PROGRESS -> "ANDANDO"; else -> "A DESCOBRIR" } +
                        if (district.isNotBlank()) " · ${district.uppercase()}" else "",
                    style = Walkerias.label.copy(color = if (found) Walkerias.Muted else Yellow),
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
            Box(Modifier.weight(1f).height(8.dp).background(when { lit && pct >= 90 -> Walkerias.Text; lit -> Yellow; goal -> Walkerias.LineStrong; else -> Walkerias.Line }))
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
        LineItem("ANDANDO", Yellow, 3f, dashed = false)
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

@SuppressLint("ClickableViewAccessibility")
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
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true).foregroundLoadColor(0xFF0B0C0D.toInt()))
            .apply { onCreate(Bundle()) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    var bearing by remember { mutableStateOf(0.0) }
    var following by remember { mutableStateOf(false) }
    val start = remember { here ?: LatLng(-23.5614, -46.6559) }
    val currentStreets by rememberUpdatedState(streets)
    val currentRegions by rememberUpdatedState(regions)
    val currentOnPick by rememberUpdatedState(onPick)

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
                    m.uiSettings.isCompassEnabled = false // a nossa, pixelada, fica nos botões
                    m.uiSettings.isRotateGesturesEnabled = true
                    m.addOnCameraMoveStartedListener { reason ->
                        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) following = false
                    }
                    m.addOnCameraMoveListener { bearing = m.cameraPosition.bearing }
                    m.uiSettings.isTiltGesturesEnabled = threeD
                    m.setMaxPitchPreference(STREETS_MAX_TILT)
                    m.uiSettings.setAttributionTintColor(0xFF8E959B.toInt())
                    m.setMinZoomPreference(11.0)
                    m.setMaxZoomPreference(18.0)
                    m.cameraPosition = CameraPosition.Builder().target(start).zoom(15.0).tilt(if (threeD) STREETS_TILT else 0.0).build()
                    m.addOnMapClickListener { p ->
                        // rua a até ~20 m de tela-metros no zoom atual, senão o bairro
                        val tolM = maxOf(15.0, m.projection.getMetersPerPixelAtLatitude(p.latitude) * 24)
                        val street = nearestStreet(currentStreets.views, p.latitude, p.longitude, tolM)
                        currentOnPick(
                            street?.let { StreetPick.OfStreet(it.district, it.index) }
                                ?: currentRegions.districts.firstOrNull { it.district.contains(p.latitude, p.longitude) }?.let { StreetPick.OfDistrict(it.district.id) }
                        )
                        true
                    }
                    map = m
                }
            }
        }, modifier = Modifier.fillMaxSize())

        Column(
            Modifier.align(Alignment.BottomEnd).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End,
        ) {
            CompassButton(bearing, following = following) {
                if (following) { following = false; map?.go(CameraUpdateFactory.bearingTo(0.0), animateCamera) } else following = true
            }
            Box(
                Modifier.size(44.dp).background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong)
                    .clickable(role = Role.Button, onClickLabel = if (threeD) "Mudar para 2D" else "Mudar para 3D", onClick = onToggle3d),
                contentAlignment = Alignment.Center,
            ) { Text(if (threeD) "2D" else "3D", style = Walkerias.pixel.copy(fontSize = 12.sp)) }
            if (here != null) {
                RecenterButton(active = false) {
                    map?.go(CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder().target(here).zoom(16.0).tilt(if (threeD) STREETS_TILT else 0.0).build()
                    ), animateCamera)
                }
            }
        }
    }

    // Liga/desliga o 3D: inclina a câmera; o estilo (prédios) troca no efeito de baixo.
    // Modo bússola: a frente do mapa vai para onde o celular aponta.
    val heading by rememberHeading(following, here)
    LaunchedEffect(map, heading) {
        val m = map ?: return@LaunchedEffect
        val h = heading ?: return@LaunchedEffect
        if (following) m.moveCamera(CameraUpdateFactory.bearingTo(h))
    }

    // "você está aqui"
    LaunchedEffect(style, here) {
        val s = style ?: return@LaunchedEffect
        HereLayer.update(s, here)
    }

    LaunchedEffect(map, threeD) {
        val m = map ?: return@LaunchedEffect
        m.uiSettings.isTiltGesturesEnabled = threeD
        val cam = m.cameraPosition
        val want = if (threeD) STREETS_TILT else 0.0
        if (cam.tilt != want) m.go(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(cam).tilt(want).build()), animateCamera)
    }

    LaunchedEffect(map, autoZoom, threeD) {
        val m = map ?: return@LaunchedEffect
        style = null
        // sem nomes do mapa base: o nome aparece quando você descobre a rua. No 3D, os prédios
        // ficam embaixo do véu escuro e as ruas por cima deles, para nenhuma rua sumir atrás de um prédio.
        m.setStyle(Style.Builder().fromJson(MapStyle.json(if (threeD) MapMode.ALWAYS_3D else MapMode.ONLY_2D, autoZoom, streetNames = false))) { s ->
            StreetsLayers.install(s)
            HereLayer.install(s)
            style = s
            m.triggerRepaint()
        }
    }

    LaunchedEffect(style, streets, regions) {
        val s = style ?: return@LaunchedEffect
        val withData = streets.byDistrict.keys
        val shown = regions.districts.filter { it.district.id in withData || it.freed > 0 }
        val labels = shown.map { d ->
            val c = streets.byDistrict[d.district.id]
            if (c != null) StreetsLayers.Label(d.district, "${d.district.name.uppercase()}\n${c.first} / ${c.second} RUAS", "#EDEDED")
            else StreetsLayers.Label(d.district, "${d.district.name.uppercase()}\nRUAS A BAIXAR", ExploreLayersYellow)
        }
        val prepared = withContext(Dispatchers.Default) { StreetsLayers.prepare(streets.views, shown.map { it.district }, labels) }
        if (!s.isFullyLoaded) return@LaunchedEffect
        StreetsLayers.apply(s, prepared)
    }

    LaunchedEffect(style, selected) {
        val s = style ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        StreetsLayers.select(s, selected)
    }
}

private const val ExploreLayersYellow = "#F2C94C"
private const val STREETS_TILT = 55.0
private const val STREETS_MAX_TILT = 60.0

/** A rua com uma amostra mais perto do toque, até [tolM]. */
private fun nearestStreet(views: List<StreetProgressView>, lat: Double, lon: Double, tolM: Double): StreetProgressView? {
    val dLat = tolM / 110_574.0
    var best: StreetProgressView? = null
    var bestD = tolM
    for (v in views) {
        val st = v.street
        if (lat < st.minLat - dLat || lat > st.maxLat + dLat || lon < st.minLon - dLat * 1.1 || lon > st.maxLon + dLat * 1.1) continue
        for (w in st.ways) for (i in 0 until w.size - 1) {
            val d = segDist(lat, lon, w.lat[i], w.lon[i], w.lat[i + 1], w.lon[i + 1])
            if (d < bestD) { bestD = d; best = v }
        }
    }
    return best
}

private fun segDist(lat: Double, lon: Double, la: Double, lo: Double, lb: Double, ob: Double): Double {
    val kx = 111_320.0 * cos(Math.toRadians(lat)); val ky = 110_574.0
    val px = lon * kx; val py = lat * ky
    val ax = lo * kx; val ay = la * ky; val bx = ob * kx; val by = lb * ky
    val dx = bx - ax; val dy = by - ay
    val len2 = dx * dx + dy * dy
    val t = if (len2 == 0.0) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
    return hypot(px - (ax + t * dx), py - (ay + t * dy))
}
