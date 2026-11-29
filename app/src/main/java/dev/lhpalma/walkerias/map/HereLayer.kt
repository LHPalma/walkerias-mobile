package dev.lhpalma.walkerias.map

import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/** "Você está aqui" nos mapas do Explorar: o mesmo pin do mapa do HOJE, por cima de tudo. */
object HereLayer {
    private const val SRC = "you-here"

    fun install(style: Style) {
        if (style.getSource(SRC) != null) return
        style.addSource(GeoJsonSource(SRC, FeatureCollection.fromFeatures(emptyList())))
        style.addLayer(CircleLayer("you-here-halo", SRC).withProperties(
            circleRadius(14f), circleColor("rgba(0,0,0,0)"), circleStrokeColor(RouteOverlay.DARK), circleStrokeWidth(4f)))
        style.addLayer(CircleLayer("you-here-ring", SRC).withProperties(
            circleRadius(12f), circleColor("rgba(0,0,0,0)"), circleStrokeColor(RouteOverlay.ACCENT), circleStrokeWidth(1.5f)))
        style.addLayer(CircleLayer("you-here-dot", SRC).withProperties(
            circleRadius(5f), circleColor(RouteOverlay.ACCENT), circleStrokeColor(RouteOverlay.DARK), circleStrokeWidth(1.5f)))
    }

    fun update(style: Style, here: LatLng?) {
        if (!style.isFullyLoaded) return
        install(style)
        style.getSourceAs<GeoJsonSource>(SRC)?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(here?.let { Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)) }))
        )
    }
}
