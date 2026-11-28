package dev.lhpalma.walkerias.ui

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.lhpalma.walkerias.data.MapMode
import dev.lhpalma.walkerias.domain.DayStats
import dev.lhpalma.walkerias.map.MapStyle
import dev.lhpalma.walkerias.map.RouteOverlay
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style

/** Mapa ao vivo da tela Hoje: dá para girar, inclinar e dar zoom. */
@Composable
fun RouteMap(
    stats: DayStats,
    mode: MapMode,
    autoZoom: Int,
    showNow: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapView(context).apply { onCreate(Bundle()) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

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

    AndroidView(factory = {
        mapView.also { view ->
            view.getMapAsync { m ->
                m.uiSettings.isLogoEnabled = false
                m.uiSettings.isCompassEnabled = false
                m.uiSettings.setAttributionTintColor(0xFF8E959B.toInt())
                map = m
            }
        }
    }, modifier = modifier)

    // Troca o estilo quando o modo 3D/2D muda.
    LaunchedEffect(map, mode, autoZoom) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromJson(MapStyle.json(mode, autoZoom))) { loaded ->
            RouteOverlay.install(loaded)
            style = loaded
        }
    }

    // Atualiza a rota e enquadra a câmera.
    LaunchedEffect(style, stats, showNow) {
        val m = map ?: return@LaunchedEffect
        val s = style ?: return@LaunchedEffect
        RouteOverlay.update(s, stats, showNow)
        val bounds = RouteOverlay.bounds(stats) ?: return@LaunchedEffect
        val padding = (48 * context.resources.displayMetrics.density).toInt()
        val camera = m.getCameraForLatLngBounds(
            bounds, intArrayOf(padding, padding, padding, padding), 0.0, MapStyle.tiltFor(mode)
        ) ?: return@LaunchedEffect
        m.animateCamera(CameraUpdateFactory.newCameraPosition(camera), 600)
    }
}
