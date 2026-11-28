package dev.lhpalma.walkerias.map

import dev.lhpalma.walkerias.domain.DayStats
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Desenha a rota do dia por cima do estilo: linha branca, paradas e posição atual. */
object RouteOverlay {
    const val WHITE = "#F2F2F2"
    const val DARK = "#0B0C0D"
    const val ACCENT = "#6CC4D4"

    private const val SRC_ROUTE = "route"
    private const val SRC_STOPS = "stops"
    private const val SRC_START = "start"
    private const val SRC_NOW = "now"

    fun install(style: Style) {
        if (style.getSource(SRC_ROUTE) != null) return
        listOf(SRC_ROUTE, SRC_STOPS, SRC_START, SRC_NOW).forEach {
            style.addSource(GeoJsonSource(it, FeatureCollection.fromFeatures(emptyList())))
        }
        style.addLayer(
            LineLayer("route-casing", SRC_ROUTE).withProperties(
                lineColor(DARK), lineWidth(7f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
        style.addLayer(
            LineLayer("route-line", SRC_ROUTE).withProperties(
                lineColor(WHITE), lineWidth(3f),
                lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)
            )
        )
        style.addLayer(
            CircleLayer("stops", SRC_STOPS).withProperties(
                circleRadius(5f), circleColor(DARK), circleStrokeColor(WHITE), circleStrokeWidth(2f)
            )
        )
        style.addLayer(
            CircleLayer("start", SRC_START).withProperties(
                circleRadius(5f), circleColor(WHITE), circleStrokeColor(DARK), circleStrokeWidth(2f)
            )
        )
        style.addLayer(
            CircleLayer("now-ring", SRC_NOW).withProperties(
                circleRadius(12f), circleColor("rgba(0,0,0,0)"),
                circleStrokeColor(ACCENT), circleStrokeWidth(1.5f)
            )
        )
        style.addLayer(
            CircleLayer("now-dot", SRC_NOW).withProperties(circleRadius(5f), circleColor(ACCENT))
        )
    }

    fun update(style: Style, stats: DayStats, showNow: Boolean) {
        install(style)
        val pts = stats.path.map { Point.fromLngLat(it.lon, it.lat) }
        style.getSourceAs<GeoJsonSource>(SRC_ROUTE)?.setGeoJson(
            if (pts.size >= 2) FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(pts)))
            else FeatureCollection.fromFeatures(emptyList())
        )
        style.getSourceAs<GeoJsonSource>(SRC_STOPS)?.setGeoJson(
            FeatureCollection.fromFeatures(stats.stops.map { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })
        )
        style.getSourceAs<GeoJsonSource>(SRC_START)?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(pts.firstOrNull()?.let { Feature.fromGeometry(it) }))
        )
        style.getSourceAs<GeoJsonSource>(SRC_NOW)?.setGeoJson(
            FeatureCollection.fromFeatures(
                listOfNotNull(pts.lastOrNull()?.takeIf { showNow }?.let { Feature.fromGeometry(it) })
            )
        )
    }

    /** Sem rota ainda: mostra só o pin da posição atual (como num app de mapas). */
    fun showHere(style: Style, lat: Double, lon: Double) {
        install(style)
        listOf(SRC_ROUTE, SRC_STOPS, SRC_START).forEach {
            style.getSourceAs<GeoJsonSource>(it)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        }
        style.getSourceAs<GeoJsonSource>(SRC_NOW)?.setGeoJson(
            FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(lon, lat)))
        )
    }

    /** Retângulo que contém a rota, ou null se não há pontos suficientes. */
    fun bounds(stats: DayStats): LatLngBounds? {
        val pts = stats.path.map { LatLng(it.lat, it.lon) }.distinct()
        if (pts.isEmpty()) return null
        if (pts.size == 1) {
            val p = pts[0]
            val d = 0.003
            return LatLngBounds.Builder()
                .include(LatLng(p.latitude - d, p.longitude - d))
                .include(LatLng(p.latitude + d, p.longitude + d))
                .build()
        }
        return LatLngBounds.Builder().includes(pts).build()
    }
}
