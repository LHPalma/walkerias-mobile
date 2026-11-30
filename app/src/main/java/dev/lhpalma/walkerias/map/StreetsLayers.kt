package dev.lhpalma.walkerias.map

import dev.lhpalma.walkerias.domain.regions.District
import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.domain.streets.StreetProgressView
import dev.lhpalma.walkerias.domain.streets.StreetRules
import dev.lhpalma.walkerias.domain.streets.StreetState
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.backgroundColor
import org.maplibre.android.style.layers.PropertyFactory.backgroundOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.symbolPlacement
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textLetterSpacing
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * Camadas do mapa de RUAS: o mapa base fica escurecido; por cima, as ruas dos bairros
 * baixados: a descobrir (pontilhado apagado), andando (amarelo, com o que já foi andado mais
 * grosso) e descobertas (brancas, com o nome).
 */
object StreetsLayers {
    private const val YELLOW = MapColors.YELLOW
    private const val SRC_STREETS = "streets-all"
    private const val SRC_WALKED = "streets-walked"
    private const val SRC_SEL = "streets-selected"
    private const val SRC_DISTRICTS = "streets-districts"
    private const val SRC_LABELS = "streets-district-labels"

    fun install(style: Style) {
        if (style.getSource(SRC_STREETS) != null) return
        style.addLayer(BackgroundLayer("streets-veil").withProperties(backgroundColor(MapColors.BG), backgroundOpacity(0.72f)))
        listOf(SRC_STREETS, SRC_WALKED, SRC_SEL, SRC_DISTRICTS, SRC_LABELS).forEach {
            style.addSource(GeoJsonSource(it, FeatureCollection.fromFeatures(emptyList())))
        }
        style.addLayer(LineLayer("streets-districts", SRC_DISTRICTS).withProperties(
            lineColor(MapColors.TEXT), lineOpacity(0.25f), lineWidth(1f), lineDasharray(arrayOf(2f, 2f))))
        style.addLayer(LineLayer("streets-unknown", SRC_STREETS).withFilter(eq(get("s"), literal(0))).withProperties(
            lineColor("#6B7278"), lineOpacity(0.55f), lineWidth(1f), lineDasharray(arrayOf(1f, 2f))))
        style.addLayer(LineLayer("streets-progress", SRC_STREETS).withFilter(eq(get("s"), literal(1))).withProperties(
            lineColor(YELLOW), lineOpacity(0.45f), lineWidth(1.2f)))
        style.addLayer(LineLayer("streets-walked", SRC_WALKED).withProperties(
            lineColor(YELLOW), lineWidth(3f), lineCap(Property.LINE_CAP_SQUARE), lineJoin(Property.LINE_JOIN_MITER)))
        style.addLayer(LineLayer("streets-found", SRC_STREETS).withFilter(eq(get("s"), literal(2))).withProperties(
            lineColor(MapColors.TEXT), lineWidth(2.5f), lineJoin(Property.LINE_JOIN_MITER)))
        style.addLayer(LineLayer("streets-selected", SRC_SEL).withProperties(
            lineColor(YELLOW), lineWidth(5f), lineOpacity(0.9f)))
        style.addLayer(SymbolLayer("streets-names", SRC_STREETS).withFilter(eq(get("s"), literal(2))).withProperties(
            symbolPlacement(Property.SYMBOL_PLACEMENT_LINE), textField(get("n")), textFont(arrayOf(MapStyle.STREET_FONT)),
            textSize(10f), textLetterSpacing(0.05f), textColor(MapColors.TEXT), textHaloColor(MapColors.BG), textHaloWidth(1.6f)))
        style.addLayer(SymbolLayer("streets-district-labels", SRC_LABELS).withProperties(
            textField(get("t")), textFont(arrayOf(MapStyle.STREET_FONT)), textSize(10f),
            textColor(get("c")), textHaloColor(MapColors.BG), textHaloWidth(1.6f)))
    }

    /** Rótulo de bairro no mapa de ruas. */
    class Label(val district: District, val text: String, val color: String)

    /** As camadas montadas (pesado: rode fora da thread principal). */
    class Prepared(val lines: FeatureCollection, val walked: FeatureCollection, val districts: FeatureCollection, val labels: FeatureCollection)

    fun apply(style: Style, p: Prepared) {
        style.getSourceAs<GeoJsonSource>(SRC_STREETS)?.setGeoJson(p.lines)
        style.getSourceAs<GeoJsonSource>(SRC_WALKED)?.setGeoJson(p.walked)
        style.getSourceAs<GeoJsonSource>(SRC_DISTRICTS)?.setGeoJson(p.districts)
        style.getSourceAs<GeoJsonSource>(SRC_LABELS)?.setGeoJson(p.labels)
    }

    fun prepare(views: List<StreetProgressView>, districts: List<District>, labels: List<Label>): Prepared {
        val lines = ArrayList<Feature>()
        val walked = ArrayList<Feature>()
        for (v in views) {
            val s = when (v.state) { StreetState.UNKNOWN -> 0; StreetState.IN_PROGRESS -> 1; StreetState.DISCOVERED -> 2 }
            for (w in v.street.ways) {
                lines += Feature.fromGeometry(LineString.fromLngLats((0 until w.size).map { Point.fromLngLat(w.lon[it], w.lat[it]) })).apply {
                    addNumberProperty("s", s); addStringProperty("n", v.street.name)
                }
            }
            if (v.state == StreetState.IN_PROGRESS) walked += walkedRuns(v)
        }
        return Prepared(
            FeatureCollection.fromFeatures(lines),
            FeatureCollection.fromFeatures(walked),
            FeatureCollection.fromFeatures(districts.flatMap { d ->
                d.rings.map { r -> Feature.fromGeometry(LineString.fromLngLats((0 until r.size).map { Point.fromLngLat(r.lon[it], r.lat[it]) })) }
            }),
            FeatureCollection.fromFeatures(labels.map { l ->
                Feature.fromGeometry(Point.fromLngLat(l.district.label.lon, l.district.label.lat)).apply {
                    addStringProperty("t", l.text); addStringProperty("c", l.color)
                }
            }),
        )
    }

    fun select(style: Style, v: StreetProgressView?) {
        val f = v?.street?.ways?.map { w -> Feature.fromGeometry(LineString.fromLngLats((0 until w.size).map { Point.fromLngLat(w.lon[it], w.lat[it]) })) }.orEmpty()
        style.getSourceAs<GeoJsonSource>(SRC_SEL)?.setGeoJson(FeatureCollection.fromFeatures(f))
    }

    /** Trechos andados: amostras vizinhas (≤ 1,6 passo) ambas andadas viram uma linha. */
    private fun walkedRuns(v: StreetProgressView): List<Feature> {
        val bits = v.walked ?: return emptyList()
        val st = v.street
        val out = ArrayList<Feature>()
        var run = ArrayList<Point>()
        fun flush() { if (run.size >= 2) out += Feature.fromGeometry(LineString.fromLngLats(run)); run = ArrayList() }
        for (k in 0 until st.samples) {
            if (!bits[k]) { flush(); continue }
            if (run.isNotEmpty() && k > 0 &&
                Geo.distM(st.sampleLat[k - 1], st.sampleLon[k - 1], st.sampleLat[k], st.sampleLon[k]) > StreetRules.STEP_M * 1.6
            ) flush()
            run += Point.fromLngLat(st.sampleLon[k], st.sampleLat[k])
        }
        flush()
        return out
    }
}
