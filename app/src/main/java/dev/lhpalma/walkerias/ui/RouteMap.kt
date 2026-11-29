package dev.lhpalma.walkerias.ui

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.lhpalma.walkerias.data.MapMode
import dev.lhpalma.walkerias.domain.DayStats
import dev.lhpalma.walkerias.map.MapStyle
import dev.lhpalma.walkerias.map.RouteOverlay
import dev.lhpalma.walkerias.ui.theme.Walkerias
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdate
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/** O que a câmera está seguindo. */
private enum class Follow {
    /** Enquadra a rota inteira (padrão ao abrir um dia). */
    ROUTE,
    /** Você arrastou o mapa: a câmera fica onde você deixou. */
    FREE,
    /** Você tocou em "centralizar": a câmera acompanha sua posição. */
    ME,
}

private const val ME_ZOOM = 16.5

/** Mapa ao vivo da tela Hoje: dá para arrastar, girar, inclinar e dar zoom. */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun RouteMap(
    stats: DayStats,
    mode: MapMode,
    autoZoom: Int,
    showNow: Boolean,
    modifier: Modifier = Modifier,
    /** Posição atual do GPS (só hoje). Sem rota, vira o pin no mapa. */
    here: LatLng? = null,
    /** Muda quando o dia mostrado muda: volta a enquadrar a rota. */
    fitKey: Any? = null,
    streetNames: Boolean = false,
    /** Desligado (Ajustes › Efeitos), a câmera pula direto em vez de deslizar. */
    animateCamera: Boolean = true,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapView(context).apply { onCreate(Bundle()) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var bearing by remember { mutableStateOf(0.0) }
    var following by remember { mutableStateOf(false) }
    var style by remember { mutableStateOf<Style?>(null) }
    var follow by remember(fitKey) { mutableStateOf(Follow.ROUTE) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    Box(modifier) {
        AndroidView(factory = {
            mapView.also { view ->
                // Enquanto o dedo estiver no mapa, a tela não rola: o gesto é todo do mapa.
                view.setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false // deixa o próprio mapa tratar o gesto
                }
                view.getMapAsync { m ->
                    m.uiSettings.isLogoEnabled = false
                    m.uiSettings.isCompassEnabled = false // a nossa, pixelada, fica nos botões
                    m.uiSettings.setAttributionTintColor(0xFF8E959B.toInt())
                    m.addOnCameraMoveListener { bearing = m.cameraPosition.bearing }
                    // Além disso não há mais detalhe nos dados do mapa: só fundo vazio.
                    m.setMaxZoomPreference(19.0)
                    // Arrastou com o dedo: para de reenquadrar sozinho.
                    m.addOnCameraMoveStartedListener { reason ->
                        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                            follow = Follow.FREE
                            following = false
                        }
                    }
                    map = m
                }
            }
        }, modifier = Modifier.fillMaxSize())

        val target = here ?: stats.last?.let { LatLng(it.lat, it.lon) }
        Column(
            Modifier.align(Alignment.BottomEnd).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompassButton(bearing, following = following) {
                if (following) { following = false; map?.go(CameraUpdateFactory.bearingTo(0.0), animateCamera) } else following = true
            }
            if (target != null) {
                RecenterButton(active = follow == Follow.ME) { follow = Follow.ME }
            }
        }
    }

    // Modo bússola: a frente do mapa vai para onde o celular aponta.
    val heading by rememberHeading(following, here ?: stats.last?.let { LatLng(it.lat, it.lon) })
    LaunchedEffect(map, heading) {
        val m = map ?: return@LaunchedEffect
        val h = heading ?: return@LaunchedEffect
        if (following) m.moveCamera(CameraUpdateFactory.bearingTo(h))
    }

    // Troca o estilo quando o modo 3D/2D ou o nome das ruas muda.
    LaunchedEffect(map, mode, autoZoom, streetNames) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromJson(MapStyle.json(mode, autoZoom, streetNames))) { loaded ->
            RouteOverlay.install(loaded)
            style = loaded
        }
    }

    // Desenha a rota (ou só o pin) sempre que os dados mudam.
    LaunchedEffect(style, stats, showNow, here) {
        val s = style ?: return@LaunchedEffect
        if (stats.isEmpty) {
            here?.let { RouteOverlay.showHere(s, it.latitude, it.longitude) }
        } else {
            RouteOverlay.update(s, stats, showNow)
        }
    }

    // Move a câmera conforme o modo de acompanhamento.
    LaunchedEffect(style, follow, stats, here) {
        val m = map ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        val tilt = MapStyle.tiltFor(mode)
        when (follow) {
            Follow.FREE -> Unit
            Follow.ME -> {
                val p = here ?: stats.last?.let { LatLng(it.lat, it.lon) } ?: return@LaunchedEffect
                val zoom = maxOf(m.cameraPosition.zoom, ME_ZOOM)
                m.go(
                    CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder().target(p).zoom(zoom).tilt(tilt).build()
                    ), animateCamera
                )
            }
            Follow.ROUTE -> {
                if (stats.isEmpty) {
                    val p = here ?: return@LaunchedEffect
                    m.go(
                        CameraUpdateFactory.newCameraPosition(
                            CameraPosition.Builder().target(p).zoom(ME_ZOOM).tilt(tilt).build()
                        ), animateCamera
                    )
                    return@LaunchedEffect
                }
                val bounds = RouteOverlay.bounds(stats) ?: return@LaunchedEffect
                val padding = (48 * context.resources.displayMetrics.density).toInt()
                val fitted = m.getCameraForLatLngBounds(
                    bounds, intArrayOf(padding, padding, padding, padding), 0.0, tilt
                ) ?: return@LaunchedEffect
                val camera = CameraPosition.Builder(fitted)
                    .zoom(minOf(fitted.zoom, RouteOverlay.MAX_FIT_ZOOM))
                    .build()
                m.go(CameraUpdateFactory.newCameraPosition(camera), animateCamera)
            }
        }
    }
}

/** Botão quadrado com uma mira pixelada. Aceso (branco) enquanto acompanha sua posição. */
@Composable
internal fun RecenterButton(active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val bg = if (active) Walkerias.Text else Walkerias.Bg
    val fg = if (active) Walkerias.Bg else Walkerias.Text
    Box(
        modifier = modifier.size(44.dp)
            .background(bg)
            .border(1.dp, if (active) Walkerias.Text else Walkerias.LineStrong)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Centralizar na minha posição" },
        contentAlignment = Alignment.Center,
    ) {
        // Mira 9x9 em pixels: anel quadrado com hastes e ponto central.
        Canvas(Modifier.size(18.dp)) {
            val px = size.width / 9f
            fun cell(x: Int, y: Int) = drawRect(fg, Offset(x * px, y * px), Size(px, px))
            for (i in 2..6) { cell(i, 2); cell(i, 6); cell(2, i); cell(6, i) }
            cell(4, 0); cell(4, 1); cell(4, 7); cell(4, 8)
            cell(0, 4); cell(1, 4); cell(7, 4); cell(8, 4)
            cell(4, 4)
        }
    }
}

/**
 * Bússola pixelada: a agulha (norte amarelo, sul apagado) gira com o mapa.
 * Toque alterna entre "norte para cima" e "seguindo o celular" ([following], borda amarela),
 * em que o mapa gira para a frente ficar para onde você está apontando.
 */
@Composable
internal fun CompassButton(bearing: Double, modifier: Modifier = Modifier, following: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = modifier.size(44.dp)
            .background(Walkerias.Bg)
            .border(if (following) 2.dp else 1.dp, if (following) Color(0xFFF2C94C) else Walkerias.LineStrong)
            .clickable(role = Role.Button, onClickLabel = if (following) "Voltar o norte para cima" else "Girar o mapa com o celular", onClick = onClick)
            .semantics { contentDescription = "Bússola: ${((360 - bearing) % 360).toInt()} graus" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(22.dp)) {
            val px = size.width / 11f
            rotate(-bearing.toFloat()) {
                fun cell(x: Int, y: Int, c: Color) = drawRect(c, Offset(x * px, y * px), Size(px, px))
                val north = Color(0xFFF2C94C)
                val south = Walkerias.Muted
                // agulha em losango de 11 células: metade de cima norte, de baixo sul
                for (y in 0..10) {
                    val half = if (y <= 5) y / 2 else (10 - y) / 2
                    for (x in 5 - half..5 + half) cell(x, y, if (y < 5) north else if (y > 5) south else Walkerias.Text)
                }
            }
        }
    }
}

/** Move a câmera deslizando (600 ms) ou de uma vez. */
internal fun MapLibreMap.go(update: CameraUpdate, animate: Boolean) {
    if (animate) animateCamera(update, 600) else moveCamera(update)
}
