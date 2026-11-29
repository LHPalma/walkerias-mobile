package dev.lhpalma.walkerias.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.lhpalma.walkerias.data.MapMode
import dev.lhpalma.walkerias.map.HereLayer
import dev.lhpalma.walkerias.map.MapStyle
import dev.lhpalma.walkerias.ui.theme.Walkerias
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/** Mapa e estilo atuais de um mapa do Explorar, para as camadas de cada aba usarem. */
@Stable
class ExploreMapState {
    var map by mutableStateOf<MapLibreMap?>(null)
        internal set
    var style by mutableStateOf<Style?>(null)
        internal set
    /** Sobe cada vez que a câmera para (ou o estilo carrega). */
    var cameraTick by mutableIntStateOf(0)
        internal set
}

@Composable
fun rememberExploreMapState() = remember { ExploreMapState() }

/** Zooms de cada mapa, em 2D e em 3D. */
data class ExploreCamera(
    val startZoom: Double,
    val minZoom: Double,
    val recenterZoom: Double,
    val startZoom3d: Double = startZoom,
    val minZoom3d: Double = minZoom,
    val recenterZoom3d: Double = recenterZoom,
    val maxZoom: Double = 18.0,
)

/** Regras de câmera comuns aos mapas do Explorar (testáveis sem o MapLibre). */
object ExploreCameraRules {
    /** Inclinação do 3D (estilo cutscene). */
    const val TILT = 55.0
    const val MAX_TILT = 60.0

    fun tilt(threeD: Boolean) = if (threeD) TILT else 0.0
    fun minZoom(c: ExploreCamera, threeD: Boolean) = if (threeD) c.minZoom3d else c.minZoom
    fun startZoom(c: ExploreCamera, threeD: Boolean) = if (threeD) c.startZoom3d else c.startZoom
    fun recenterZoom(c: ExploreCamera, threeD: Boolean) = if (threeD) c.recenterZoom3d else c.recenterZoom
    fun styleMode(threeD: Boolean) = if (threeD) MapMode.ALWAYS_3D else MapMode.ONLY_2D

    /**
     * Câmera depois de ligar/desligar o 3D: (inclinação, zoom), ou null se já está certa.
     * Só a inclinação muda; no 3D o zoom sobe até o mínimo do 3D, se estiver abaixo.
     */
    fun toggled(c: ExploreCamera, threeD: Boolean, tilt: Double, zoom: Double): Pair<Double, Double>? {
        val want = tilt(threeD)
        if (tilt == want) return null
        return want to if (threeD) maxOf(zoom, c.minZoom3d) else zoom
    }
}

/**
 * O que os três mapas do Explorar (RUAS, REGIÕES, LINHAS) têm em comum: criar o MapView,
 * ligar no ciclo de vida da tela, gestos, 3D, bússola (e modo bússola), centralizar,
 * "você está aqui" e trocar o estilo sem deixar ninguém usar o estilo antigo.
 *
 * Cada aba só passa as suas camadas: [onInstall] instala por baixo do pin (a cada estilo
 * novo), [onStyleReady] roda depois que o estilo vale, [onReady] adiciona ouvintes extras
 * e [onClick] trata o toque. As camadas da aba usam [state] (`state.style` volta a null
 * enquanto o estilo troca; confira `isFullyLoaded` depois de qualquer espera).
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
internal fun ExploreMapHost(
    state: ExploreMapState,
    start: LatLng,
    camera: ExploreCamera,
    threeD: Boolean,
    onToggle3d: () -> Unit,
    here: LatLng?,
    animateCamera: Boolean,
    autoZoom: Int,
    streetNames: Boolean,
    onInstall: (Style) -> Unit,
    onClick: (MapLibreMap, LatLng) -> Unit,
    modifier: Modifier = Modifier,
    onReady: (MapLibreMap) -> Unit = {},
    onStyleReady: (Style, MapLibreMap) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // TextureView e cor de carregamento escura: com o GLSurfaceView o primeiro quadro às vezes
    // só saía depois de um toque, e o fundo bege padrão aparecia no lugar do mapa.
    val mapView = remember {
        MapView(context, MapLibreMapOptions.createFromAttributes(context).textureMode(true).foregroundLoadColor(Walkerias.Bg.toArgb()))
            .apply { onCreate(Bundle()) }
    }
    var bearing by remember { mutableStateOf(0.0) }
    var following by remember { mutableStateOf(false) }
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnReady by rememberUpdatedState(onReady)
    val currentOnInstall by rememberUpdatedState(onInstall)
    val currentOnStyleReady by rememberUpdatedState(onStyleReady)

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
                    m.uiSettings.isCompassEnabled = false // a nossa, pixelada, fica nos botões
                    m.uiSettings.isRotateGesturesEnabled = true
                    m.uiSettings.isTiltGesturesEnabled = threeD
                    m.uiSettings.setAttributionTintColor(0xFF8E959B.toInt())
                    m.setMinZoomPreference(ExploreCameraRules.minZoom(camera, threeD))
                    m.setMaxZoomPreference(camera.maxZoom)
                    m.setMaxPitchPreference(ExploreCameraRules.MAX_TILT)
                    m.cameraPosition = CameraPosition.Builder().target(start)
                        .zoom(ExploreCameraRules.startZoom(camera, threeD)).tilt(ExploreCameraRules.tilt(threeD)).build()
                    m.addOnCameraMoveStartedListener { reason ->
                        if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) following = false
                    }
                    m.addOnCameraMoveListener { bearing = m.cameraPosition.bearing }
                    m.addOnCameraIdleListener { state.cameraTick++ }
                    m.addOnMapClickListener { p -> currentOnClick(m, p); true }
                    currentOnReady(m)
                    state.map = m
                }
            }
        }, modifier = Modifier.fillMaxSize())

        Column(
            Modifier.align(Alignment.BottomEnd).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End,
        ) {
            CompassButton(bearing, following = following) {
                if (following) { following = false; state.map?.go(CameraUpdateFactory.bearingTo(0.0), animateCamera) } else following = true
            }
            // 3D inclinado (cutscene) ou 2D chapado, como no mapa do HOJE
            Box(
                Modifier.size(44.dp).background(Walkerias.Bg).border(1.dp, Walkerias.LineStrong)
                    .clickable(role = Role.Button, onClickLabel = if (threeD) "Mudar para 2D" else "Mudar para 3D", onClick = onToggle3d),
                contentAlignment = Alignment.Center,
            ) { Text(if (threeD) "2D" else "3D", style = Walkerias.pixel.copy(fontSize = 12.sp)) }
            if (here != null) {
                RecenterButton(active = false) {
                    state.map?.go(CameraUpdateFactory.newCameraPosition(
                        CameraPosition.Builder().target(here).zoom(ExploreCameraRules.recenterZoom(camera, threeD)).tilt(ExploreCameraRules.tilt(threeD)).build()
                    ), animateCamera)
                }
            }
        }
    }

    // Modo bússola: a frente do mapa vai para onde o celular aponta.
    val heading by rememberHeading(following, here)
    LaunchedEffect(state.map, heading) {
        val m = state.map ?: return@LaunchedEffect
        val h = heading ?: return@LaunchedEffect
        if (following) m.moveCamera(CameraUpdateFactory.bearingTo(h))
    }

    // "você está aqui"
    LaunchedEffect(state.style, here) {
        val s = state.style ?: return@LaunchedEffect
        HereLayer.update(s, here)
    }

    // Liga/desliga o 3D sem recriar o mapa: inclina a câmera (o estilo troca no efeito de baixo).
    LaunchedEffect(state.map, threeD) {
        val m = state.map ?: return@LaunchedEffect
        m.uiSettings.isTiltGesturesEnabled = threeD
        m.setMinZoomPreference(ExploreCameraRules.minZoom(camera, threeD))
        val cam = m.cameraPosition
        ExploreCameraRules.toggled(camera, threeD, cam.tilt, cam.zoom)?.let { (tilt, zoom) ->
            m.go(CameraUpdateFactory.newCameraPosition(CameraPosition.Builder(cam).tilt(tilt).zoom(zoom).build()), animateCamera)
        }
    }

    // Estilo: base 2D/3D; as camadas da aba e o pin por cima. Enquanto troca, style = null.
    LaunchedEffect(state.map, streetNames, autoZoom, threeD) {
        val m = state.map ?: return@LaunchedEffect
        state.style = null
        m.setStyle(Style.Builder().fromJson(MapStyle.json(ExploreCameraRules.styleMode(threeD), autoZoom, streetNames))) { s ->
            currentOnInstall(s)
            HereLayer.install(s)
            state.style = s
            m.triggerRepaint()
            currentOnStyleReady(s, m)
            state.cameraTick++
        }
    }
}
