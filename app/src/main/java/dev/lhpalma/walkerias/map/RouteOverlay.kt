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
    const val DARK = MapColors.BG
    const val ACCENT = MapColors.ACCENT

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

    /**
     * Retângulo que contém a rota, com no mínimo ~200 m de lado. Sem esse mínimo, uma rota
     * de poucos metros (GPS parado dentro de casa) faria a câmera dar um zoom extremo,
     * onde não aparece rua nem prédio, só o fundo.
     */
    fun bounds(stats: DayStats): LatLngBounds? {
        if (stats.path.isEmpty()) return null
        var south = stats.path.minOf { it.lat }
        var north = stats.path.maxOf { it.lat }
        var west = stats.path.minOf { it.lon }
        var east = stats.path.maxOf { it.lon }
        val minSpan = MIN_SPAN_DEG
        if (north - south < minSpan) {
            val c = (north + south) / 2; south = c - minSpan / 2; north = c + minSpan / 2
        }
        if (east - west < minSpan) {
            val c = (east + west) / 2; west = c - minSpan / 2; east = c + minSpan / 2
        }
        return LatLngBounds.Builder()
            .include(LatLng(south, west))
            .include(LatLng(north, east))
            .build()
    }

    /** ~200 m em latitude. */
    private const val MIN_SPAN_DEG = 0.0018

    /** Zoom máximo ao enquadrar a rota automaticamente. */
    const val MAX_FIT_ZOOM = 17.0
}
