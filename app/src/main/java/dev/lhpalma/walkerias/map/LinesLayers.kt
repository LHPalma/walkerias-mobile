package dev.lhpalma.walkerias.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import dev.lhpalma.walkerias.domain.rail.RailSummary
import dev.lhpalma.walkerias.domain.rail.StationState
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.backgroundColor
import org.maplibre.android.style.layers.PropertyFactory.backgroundOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOpacity
import org.maplibre.android.style.layers.PropertyFactory.textOptional
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * Camadas do mapa de LINHAS: fundo escurecido; trechos na cor da linha, apagados e
 * tracejados até você percorrer, cheios e grossos depois; estações como quadrados
 * (vazio = a descobrir, meio = de passagem, cheio = visitada).
 */
object LinesLayers {
    private const val SRC_HOPS = "rail-hops"
    private const val SRC_SEL = "rail-selected"
    private const val SRC_STATIONS = "rail-stations"
    const val LAYER_STATIONS = "rail-stations"
    val LAYER_HOPS = arrayOf("rail-hops-done", "rail-hops-todo")

    fun install(style: Style, density: Float) {
        if (style.getSource(SRC_HOPS) != null) return
        style.addLayer(BackgroundLayer("rail-veil").withProperties(backgroundColor(MapColors.BG), backgroundOpacity(0.72f)))
        listOf(SRC_HOPS, SRC_SEL, SRC_STATIONS).forEach { style.addSource(GeoJsonSource(it, FeatureCollection.fromFeatures(emptyList()))) }
        style.addLayer(LineLayer("rail-selected", SRC_SEL).withProperties(
            lineColor(MapColors.TEXT), lineOpacity(0.35f), lineWidth(11f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
        style.addLayer(LineLayer("rail-hops-todo", SRC_HOPS).withFilter(eq(get("d"), literal(0))).withProperties(
            lineColor(get("c")), lineOpacity(0.5f), lineWidth(2f), lineDasharray(arrayOf(2f, 1.5f))))
        style.addLayer(LineLayer("rail-hops-done", SRC_HOPS).withFilter(eq(get("d"), literal(1))).withProperties(
            lineColor(get("c")), lineWidth(5f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
        val px = (12 * density).toInt()
        style.addImage("st-open", station(px, StationState.UNKNOWN))
        style.addImage("st-half", station(px, StationState.PASSED))
        style.addImage("st-done", station(px, StationState.VISITED))
        style.addLayer(SymbolLayer(LAYER_STATIONS, SRC_STATIONS).withProperties(
            iconImage(get("icon")), iconSize(get("z")), iconAllowOverlap(true), iconIgnorePlacement(true),
            textField(get("t")), textFont(arrayOf(MapStyle.STREET_FONT)), textSize(9f), textOptional(true),
            textAnchor(Property.TEXT_ANCHOR_LEFT), textOffset(arrayOf(1.1f, 0f)),
            textColor(MapColors.TEXT), textHaloColor(MapColors.BG), textHaloWidth(1.4f),
            textOpacity(interpolate(linear(), zoom(), stop(12.5, 0f), stop(13.5, 1f)))))
    }

    /** Quadrado da estação: borda branca; meio cheio (de passagem) ou cheio (visitada). */
    private fun station(px: Int, state: StationState): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val s = maxOf(2f, px / 6f)
        c.drawRect(0f, 0f, px.toFloat(), px.toFloat(), Paint().apply { color = Color.parseColor(MapColors.BG) })
        val white = Paint().apply { color = Color.parseColor(MapColors.TEXT) }
        when (state) {
            StationState.VISITED -> c.drawRect(0f, 0f, px.toFloat(), px.toFloat(), white)
            StationState.PASSED -> c.drawRect(0f, px / 2f, px.toFloat(), px.toFloat(), white)
            StationState.UNKNOWN -> Unit
        }
        c.drawRect(s / 2, s / 2, px - s / 2, px - s / 2, Paint().apply { color = Color.parseColor(MapColors.TEXT); style = Paint.Style.STROKE; strokeWidth = s })
        return b
    }

    /** Fontes montadas (rode fora da thread principal). */
    class Prepared(val hops: FeatureCollection, val stations: FeatureCollection)

    fun prepare(r: RailSummary): Prepared {
        val net = r.net ?: return Prepared(FeatureCollection.fromFeatures(emptyList()), FeatureCollection.fromFeatures(emptyList()))
        val hops = ArrayList<Feature>()
        for (l in net.lines) l.hops.forEachIndexed { i, h ->
            hops += Feature.fromGeometry(LineString.fromLngLats((0 until h.lat.size).map { Point.fromLngLat(h.lon[it], h.lat[it]) })).apply {
                addStringProperty("c", l.color); addNumberProperty("d", if ((l.id to i) in r.hops) 1 else 0); addStringProperty("line", l.id)
            }
        }
        val stations = net.stations.values.map { s ->
            Feature.fromGeometry(Point.fromLngLat(s.lon, s.lat)).apply {
                addStringProperty("id", s.id); addStringProperty("t", s.name.uppercase())
                addStringProperty("icon", when (r.state(s.id)) { StationState.VISITED -> "st-done"; StationState.PASSED -> "st-half"; else -> "st-open" })
                addNumberProperty("z", if ((net.linesOf[s.id]?.size ?: 0) > 1) 1.3 else 0.9)
            }
        }
        return Prepared(FeatureCollection.fromFeatures(hops), FeatureCollection.fromFeatures(stations))
    }

    fun apply(style: Style, p: Prepared) {
        style.getSourceAs<GeoJsonSource>(SRC_HOPS)?.setGeoJson(p.hops)
        style.getSourceAs<GeoJsonSource>(SRC_STATIONS)?.setGeoJson(p.stations)
    }

    fun select(style: Style, r: RailSummary, line: String?) {
        val l = r.net?.lines?.firstOrNull { it.id == line }
        val f = l?.hops?.map { h -> Feature.fromGeometry(LineString.fromLngLats((0 until h.lat.size).map { Point.fromLngLat(h.lon[it], h.lat[it]) })) }.orEmpty()
        style.getSourceAs<GeoJsonSource>(SRC_SEL)?.setGeoJson(FeatureCollection.fromFeatures(f))
    }
}
