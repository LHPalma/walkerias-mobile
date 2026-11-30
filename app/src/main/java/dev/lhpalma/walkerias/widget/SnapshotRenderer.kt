package dev.lhpalma.walkerias.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import dev.lhpalma.walkerias.data.MapMode
import dev.lhpalma.walkerias.domain.DayStats
import dev.lhpalma.walkerias.map.CameraFit
import dev.lhpalma.walkerias.map.MapStyle
import dev.lhpalma.walkerias.map.RouteOverlay
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter

/**
 * Gera a imagem do mapa para o widget: um "retrato" do mapa 3D (ou 2D) com a rota
 * desenhada por cima. O widget do Android não roda mapa ao vivo, só mostra imagens.
 */
object SnapshotRenderer {

    suspend fun render(
        context: Context,
        stats: DayStats,
        mode: MapMode,
        autoZoom: Int,
        widthPx: Int,
        heightPx: Int,
        showNow: Boolean,
    ): Bitmap? {
        val bounds = RouteOverlay.bounds(stats) ?: return null
        val tilt = MapStyle.tiltFor(mode)
        val camera = CameraFit.position(bounds, widthPx, heightPx, 0.14, tilt)

        val options = MapSnapshotter.Options(widthPx, heightPx)
            .withStyleBuilder(Style.Builder().fromJson(MapStyle.json(mode, autoZoom)))
            .withCameraPosition(camera)
            .withPixelRatio(1f)
            .withLogo(false)

        return withTimeoutOrNull(30_000) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val snapshotter = MapSnapshotter(context, options)
                    // o cancelamento pode chegar de outra thread (WorkManager cancelando a
                    // atualização do widget), mas o MapLibre só aceita cancel() na principal
                    val main = Handler(Looper.getMainLooper())
                    cont.invokeOnCancellation { main.post { runCatching { snapshotter.cancel() } } }
                    snapshotter.start({ snapshot ->
                        val base = snapshot.bitmap.copy(Bitmap.Config.ARGB_8888, true)
                        drawRoute(base, stats, showNow) { lat, lon ->
                            val p = snapshot.pixelForLatLng(LatLng(lat, lon))
                            p.x to p.y
                        }
                        if (cont.isActive) cont.resume(base)
                    }, { _ ->
                        if (cont.isActive) cont.resume(null)
                    })
                }
            }
        }
    }

    private fun drawRoute(
        bitmap: Bitmap,
        stats: DayStats,
        showNow: Boolean,
        project: (Double, Double) -> Pair<Float, Float>,
    ) {
        val canvas = Canvas(bitmap)
        val density = bitmap.width / 360f
        val path = Path()
        stats.path.forEachIndexed { i, p ->
            val (x, y) = project(p.lat, p.lon)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val casing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = Color.parseColor(RouteOverlay.DARK)
            strokeWidth = 7f * density; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
        }
        val line = Paint(casing).apply { color = Color.parseColor(RouteOverlay.WHITE); strokeWidth = 3f * density }
        canvas.drawPath(path, casing)
        canvas.drawPath(path, line)

        val fillDark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor(RouteOverlay.DARK) }
        val strokeWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = Color.parseColor(RouteOverlay.WHITE); strokeWidth = 2f * density
        }
        // Início do dia: quadrado.
        stats.first?.let {
            val (x, y) = project(it.lat, it.lon)
            val r = 5f * density
            canvas.drawRect(x - r, y - r, x + r, y + r, fillDark)
            canvas.drawRect(x - r, y - r, x + r, y + r, strokeWhite)
        }
        // Paradas: losangos.
        stats.stops.forEach {
            val (x, y) = project(it.lat, it.lon)
            val r = 6f * density
            val d = Path().apply { moveTo(x, y - r); lineTo(x + r, y); lineTo(x, y + r); lineTo(x - r, y); close() }
            canvas.drawPath(d, fillDark)
            canvas.drawPath(d, strokeWhite)
        }
        // Posição atual: a única cor.
        if (showNow) stats.last?.let {
            val (x, y) = project(it.lat, it.lon)
            val accent = Color.parseColor(RouteOverlay.ACCENT)
            canvas.drawCircle(x, y, 11f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; color = accent; strokeWidth = 1.5f * density
            })
            canvas.drawCircle(x, y, 4.5f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent })
        }
    }
}
