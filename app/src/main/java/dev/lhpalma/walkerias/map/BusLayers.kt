package dev.lhpalma.walkerias.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import dev.lhpalma.walkerias.domain.bus.BusStopState
import dev.lhpalma.walkerias.domain.bus.BusSummary
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.gt
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.backgroundColor
import org.maplibre.android.style.layers.PropertyFactory.backgroundOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * Camadas do mapa de ÔNIBUS: fundo escurecido; das linhas em que você andou, os trechos
 * percorridos em branco e o resto tracejado; pontos como quadradinhos (branco = embarque ou
 * desembarque, amarelo = de passagem, tracejado = a confirmar, azul = check-in manual, cinza
 * = ainda não coletado, só de perto).
 */
object BusLayers {
    private const val SRC_HOPS = "bus-hops"
    private const val SRC_SEL = "bus-selected"
    private const val SRC_STOPS = "bus-stops"
    const val LAYER_STOPS = "bus-stops-got"
    const val LAYER_STOPS_NONE = "bus-stops-none"
    val LAYER_HOPS = arrayOf("bus-hops-done", "bus-hops-todo")
    /** Pontos não coletados só aparecem daqui para perto (São Paulo tem mais de 20 mil). */
    const val NONE_MIN_ZOOM = 14.5f

    fun install(style: Style, density: Float) {
        if (style.getSource(SRC_HOPS) != null) return
        style.addLayer(BackgroundLayer("bus-veil").withProperties(backgroundColor(MapColors.BG), backgroundOpacity(0.72f)))
        listOf(SRC_HOPS, SRC_SEL, SRC_STOPS).forEach { style.addSource(GeoJsonSource(it, FeatureCollection.fromFeatures(emptyList()))) }
        style.addLayer(LineLayer("bus-selected", SRC_SEL).withProperties(
            lineColor(MapColors.ACCENT), lineOpacity(0.45f), lineWidth(10f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
        style.addLayer(LineLayer("bus-hops-todo", SRC_HOPS).withFilter(eq(get("d"), literal(0))).withProperties(
            lineColor("#5A6168"), lineWidth(2f), lineDasharray(arrayOf(2f, 2f))))
        style.addLayer(LineLayer("bus-hops-done", SRC_HOPS).withFilter(eq(get("d"), literal(1))).withProperties(
            lineColor(MapColors.TEXT), lineWidth(4f), lineCap(Property.LINE_CAP_ROUND), lineJoin(Property.LINE_JOIN_ROUND)))
        val px = (12 * density).toInt()
        BusStopState.entries.forEach { style.addImage(icon(it), stopIcon(px, it)) }
        style.addLayer(SymbolLayer(LAYER_STOPS_NONE, SRC_STOPS).withFilter(eq(get("s"), literal(0))).withProperties(
            iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true)).apply { minZoom = NONE_MIN_ZOOM })
        style.addLayer(SymbolLayer(LAYER_STOPS, SRC_STOPS).withFilter(gt(get("s"), literal(0))).withProperties(
            iconImage(get("icon")), iconAllowOverlap(true), iconIgnorePlacement(true)))
    }

    private fun icon(s: BusStopState) = "bus-" + s.name.lowercase()

    private fun stopIcon(px: Int, state: BusStopState): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val f = px.toFloat()
        fun fill(color: String, inset: Float) {
            c.drawRect(inset - 2, inset - 2, f - inset + 2, f - inset + 2, Paint().apply { this.color = Color.parseColor(MapColors.BG) })
            c.drawRect(inset, inset, f - inset, f - inset, Paint().apply { this.color = Color.parseColor(color) })
        }
        fun outline(color: String, dashed: Boolean) {
            c.drawRect(1f, 1f, f - 1, f - 1, Paint().apply { this.color = Color.parseColor(MapColors.BG) })
            c.drawRect(2f, 2f, f - 2, f - 2, Paint().apply {
                this.color = Color.parseColor(color); style = Paint.Style.STROKE; strokeWidth = maxOf(2f, f / 8)
                if (dashed) pathEffect = DashPathEffect(floatArrayOf(f / 5, f / 7), 0f)
            })
        }
        when (state) {
            BusStopState.BOARDED -> fill(MapColors.TEXT, 2f)
            BusStopState.PASSED -> fill(MapColors.YELLOW, f * 0.22f)
            BusStopState.PENDING -> outline(MapColors.YELLOW, dashed = true)
            BusStopState.MANUAL -> outline(MapColors.ACCENT, dashed = false)
            BusStopState.UNKNOWN -> c.drawRect(f * 0.3f, f * 0.3f, f * 0.7f, f * 0.7f, Paint().apply { color = Color.parseColor("#5A6168") })
        }
        return b
    }

    /** Fontes montadas (rode fora da thread principal). */
    class Prepared(val hops: FeatureCollection, val stops: FeatureCollection)

    fun prepare(s: BusSummary): Prepared {
        val net = s.net ?: return Prepared(FeatureCollection.fromFeatures(emptyList()), FeatureCollection.fromFeatures(emptyList()))
        val hops = ArrayList<Feature>()
        val ridden = s.hops.keys.map { it.first }.toSet()
        for (pid in ridden) {
            val p = net.patternIndex[pid] ?: continue
            val pat = net.patterns[p]
            for (h in 0 until pat.hops) {
                val (la, lo) = pat.slice(net, h, h + 1)
                hops += Feature.fromGeometry(LineString.fromLngLats(la.indices.map { Point.fromLngLat(lo[it], la[it]) })).apply {
                    addNumberProperty("d", if ((pid to h) in s.hops) 1 else 0); addStringProperty("code", pat.code)
                }
            }
        }
        val stops = net.stops.mapIndexed { i, st ->
            val state = s.state(i)
            Feature.fromGeometry(Point.fromLngLat(st.lon, st.lat)).apply {
                addNumberProperty("i", i); addNumberProperty("s", state.ordinal); addStringProperty("icon", icon(state))
            }
        }
        return Prepared(FeatureCollection.fromFeatures(hops), FeatureCollection.fromFeatures(stops))
    }

    fun apply(style: Style, p: Prepared) {
        style.getSourceAs<GeoJsonSource>(SRC_HOPS)?.setGeoJson(p.hops)
        style.getSourceAs<GeoJsonSource>(SRC_STOPS)?.setGeoJson(p.stops)
    }

    /** Destaca os dois sentidos de uma linha. */
    fun select(style: Style, s: BusSummary, code: String?) {
        val net = s.net
        val f = if (net == null || code == null) emptyList() else net.lines[code].orEmpty().map { p ->
            val pat = net.patterns[p]
            Feature.fromGeometry(LineString.fromLngLats(pat.lat.indices.map { Point.fromLngLat(pat.lon[it], pat.lat[it]) }))
        }
        style.getSourceAs<GeoJsonSource>(SRC_SEL)?.setGeoJson(FeatureCollection.fromFeatures(f))
    }
}
