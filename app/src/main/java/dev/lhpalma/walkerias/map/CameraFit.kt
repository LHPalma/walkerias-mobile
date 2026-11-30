package dev.lhpalma.walkerias.map

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.tan
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds

/**
 * Calcula centro e zoom para enquadrar um retângulo numa imagem de tamanho fixo,
 * sem precisar de um mapa na tela (usado pelo snapshot do widget).
 */
object CameraFit {
    private const val TILE = 512.0

    private fun mercY(lat: Double): Double {
        val r = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
    }

    fun position(
        bounds: LatLngBounds,
        widthPx: Int,
        heightPx: Int,
        paddingFraction: Double,
        tilt: Double,
        maxZoom: Double = 17.0,
    ): CameraPosition {
        val dx = (bounds.longitudeEast - bounds.longitudeWest) / 360.0
        val dy = abs(mercY(bounds.latitudeSouth) - mercY(bounds.latitudeNorth))
        val availW = widthPx * (1 - 2 * paddingFraction)
        val availH = heightPx * (1 - 2 * paddingFraction)
        val zx = if (dx > 0) log2(availW / (dx * TILE)) else maxZoom
        val zy = if (dy > 0) log2(availH / (dy * TILE)) else maxZoom
        // Com a câmera inclinada, o que está ao fundo encolhe; afasta um pouco o zoom.
        val tiltPenalty = if (tilt > 0) 0.35 else 0.0
        val zoom = (min(zx, zy) - tiltPenalty).coerceIn(3.0, maxZoom)
        val center = LatLng(
            (bounds.latitudeNorth + bounds.latitudeSouth) / 2,
            (bounds.longitudeEast + bounds.longitudeWest) / 2
        )
        return CameraPosition.Builder()
            .target(center)
            .zoom(zoom)
            .tilt(tilt)
            .bearing(0.0)
            .build()
    }
}
