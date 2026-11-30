package dev.lhpalma.walkerias.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import dev.lhpalma.walkerias.domain.explore.ExploreGrid
import dev.lhpalma.walkerias.domain.regions.District
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.geometry.LatLngQuad
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.linear
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconOpacity
import org.maplibre.android.style.layers.PropertyFactory.iconSize
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineDasharray
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.PropertyFactory.rasterFadeDuration
import org.maplibre.android.style.layers.PropertyFactory.rasterOpacity
import org.maplibre.android.style.layers.PropertyFactory.rasterResampling
import org.maplibre.android.style.layers.PropertyFactory.symbolSortKey
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textJustify
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textOpacity
import org.maplibre.android.style.layers.PropertyFactory.textOptional
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.sources.ImageSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * Camadas do mapa de REGIÕES: névoa pixelada (uma imagem, um pixel por quadrado de ~40 m,
 * colada no chão sem suavizar), pontos andando dentro dela, limites e nomes dos bairros.
 */
object ExploreLayers {
    const val YELLOW = MapColors.YELLOW
    private const val SRC_FOG = "explore-fog"
    private const val SRC_CLOUD_A = "explore-cloud-a"
    private const val SRC_CLOUD_B = "explore-cloud-b"
    private const val SRC_LINES = "explore-districts"
    private const val SRC_SEL = "explore-selected"
    private const val SRC_DOTS = "explore-dots"
    private const val SRC_LABELS = "explore-labels"
    private const val SRC_HOTSPOTS = "explore-hotspots"
    /** Camada dos hotspots (para achar o toque com queryRenderedFeatures). */
    const val LAYER_HOTSPOTS = "explore-hotspots"
    /**
     * Lado da imagem de névoa, em quadrados (640 × 40 m ≈ 25 km). É sempre do mesmo tamanho,
     * centrada na câmera: cobre a tela inteira no zoom mínimo, então tirar e pôr zoom não
     * deixa buraco; só é refeita quando a câmera anda para perto da borda.
     */
    const val FOG_SIZE = 640
    /** Cor da névoa lisa (e da capa enquanto a primeira imagem não fica pronta). */
    private const val FOG_FLAT = 0xEC1A1C1F.toInt()

    fun install(style: Style, density: Float, center: LatLng) {
        if (style.getSource(SRC_FOG) != null) return
        // Até a primeira névoa ficar pronta, uma capa lisa cobre a região: não aparece o mapa por baixo.
        val cover = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(FOG_FLAT) }
        val d = 0.4
        style.addSource(ImageSource(SRC_FOG, quad(center.latitude + d, center.latitude - d, center.longitude - d, center.longitude + d), cover))
        style.addLayer(RasterLayer("explore-fog", SRC_FOG).withProperties(
            rasterResampling(Property.RASTER_RESAMPLING_NEAREST), rasterOpacity(1f), rasterFadeDuration(0f)))
        val clear = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        for (src in listOf(SRC_CLOUD_A, SRC_CLOUD_B)) {
            style.addSource(ImageSource(src, quad(center.latitude + 0.001, center.latitude, center.longitude, center.longitude + 0.001), clear))
            style.addLayer(RasterLayer(src, src).withProperties(
                rasterResampling(Property.RASTER_RESAMPLING_NEAREST), rasterOpacity(0f), rasterFadeDuration(0f)))
        }
        listOf(SRC_LINES, SRC_SEL, SRC_DOTS, SRC_LABELS, SRC_HOTSPOTS).forEach { style.addSource(GeoJsonSource(it, FeatureCollection.fromFeatures(emptyList()))) }
        style.addLayer(LineLayer("explore-lines", SRC_LINES).withProperties(
            lineColor(MapColors.TEXT), lineOpacity(0.35f), lineWidth(1f), lineDasharray(arrayOf(2f, 2f))))
        style.addLayer(LineLayer("explore-selected", SRC_SEL).withProperties(lineColor(MapColors.TEXT), lineWidth(2f)))
        style.addImage("explore-dot", square(3, Color.WHITE))
        style.addLayer(SymbolLayer("explore-dots", SRC_DOTS).withProperties(
            iconImage("explore-dot"), iconAllowOverlap(true), iconIgnorePlacement(true), iconOpacity(get("o"))))
        style.addImage("hs-open", plaque((16 * density).toInt(), done = false))
        style.addImage("hs-done", plaque((16 * density).toInt(), done = true))
        style.addLayer(SymbolLayer(LAYER_HOTSPOTS, SRC_HOTSPOTS).withProperties(
            iconImage(get("icon")), iconSize(get("z")), iconAllowOverlap(true), iconIgnorePlacement(true),
            textField(get("t")), textFont(arrayOf(MapStyle.STREET_FONT)), textSize(9f),
            textAnchor(Property.TEXT_ANCHOR_TOP), textOffset(arrayOf(0f, 1.2f)), textOptional(true),
            textColor(MapColors.TEXT), textHaloColor(MapColors.BG), textHaloWidth(1.4f),
            textOpacity(interpolate(linear(), zoom(), stop(14.5, 0f), stop(15.5, 1f)))))
        style.addImage("explore-sq", square((8 * density).toInt(), Color.parseColor(MapColors.TEXT)))
        style.addImage("explore-dia-empty", diamond((14 * density).toInt(), half = false))
        style.addImage("explore-dia-half", diamond((14 * density).toInt(), half = true))
        style.addLayer(SymbolLayer("explore-labels", SRC_LABELS).withProperties(
            iconImage(get("icon")), iconAllowOverlap(true),
            textField(get("t")), textFont(arrayOf(MapStyle.STREET_FONT)), textSize(10f),
            textAnchor(Property.TEXT_ANCHOR_LEFT), textJustify(Property.TEXT_JUSTIFY_LEFT), textOffset(arrayOf(1.1f, 0f)),
            textColor(get("c")), textHaloColor(MapColors.BG), textHaloWidth(1.6f),
            symbolSortKey(get("k"))))
    }

    private fun quad(north: Double, south: Double, west: Double, east: Double) =
        LatLngQuad(LatLng(north, west), LatLng(north, east), LatLng(south, east), LatLng(south, west))

    /** Placa quadrada com um ✓, como as do Watch Dogs. Feita: amarela cheia. */
    private fun plaque(px: Int, done: Boolean): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val y = Color.parseColor(YELLOW)
        val stroke = maxOf(2f, px / 9f)
        val box = Paint().apply { color = if (done) y else Color.parseColor(MapColors.BG); style = Paint.Style.FILL }
        c.drawRect(0f, 0f, px.toFloat(), px.toFloat(), box)
        if (!done) c.drawRect(stroke / 2, stroke / 2, px - stroke / 2, px - stroke / 2, Paint().apply { color = y; style = Paint.Style.STROKE; strokeWidth = stroke })
        val check = Path().apply { moveTo(px * 0.25f, px * 0.52f); lineTo(px * 0.43f, px * 0.70f); lineTo(px * 0.76f, px * 0.32f) }
        c.drawPath(check, Paint().apply { color = if (done) Color.parseColor(MapColors.BG) else y; style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.SQUARE })
        return b
    }

    /** Um hotspot no mapa. [major]: lugar com Wikidata (ícone maior). */
    class HotspotMark(val id: String, val name: String, val lat: Double, val lon: Double, val done: Boolean, val major: Boolean)

    fun updateHotspots(style: Style, marks: List<HotspotMark>) {
        style.getSourceAs<GeoJsonSource>(SRC_HOTSPOTS)?.setGeoJson(FeatureCollection.fromFeatures(marks.map { m ->
            Feature.fromGeometry(Point.fromLngLat(m.lon, m.lat)).apply {
                addStringProperty("id", m.id); addStringProperty("t", m.name.uppercase())
                addStringProperty("icon", if (m.done) "hs-done" else "hs-open")
                addNumberProperty("z", if (m.major) 1.0 else 0.72)
            }
        }))
    }

    private fun square(px: Int, color: Int) = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun diamond(px: Int, half: Boolean): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val stroke = px / 8f
        val y = Color.parseColor(YELLOW)
        val path = Path().apply {
            moveTo(px / 2f, stroke); lineTo(px - stroke, px / 2f); lineTo(px / 2f, px - stroke); lineTo(stroke, px / 2f); close()
        }
        if (half) {
            val left = Path().apply { moveTo(px / 2f, stroke); lineTo(stroke, px / 2f); lineTo(px / 2f, px - stroke); close() }
            c.drawPath(left, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = y; style = Paint.Style.FILL })
        }
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = y; style = Paint.Style.STROKE; strokeWidth = stroke })
        return b
    }

    // ---------- névoa ----------

    /** Área (em quadrados) coberta pela imagem de névoa atual, para os pontos andarem dentro. */
    class FogArea(val r0: Int, val r1: Int, val c0: Int, val c1: Int, val locked: (Int, Int) -> Boolean)

    /** Imagem de névoa pronta para colar no mapa. [cloudA]/[cloudB] só existem com a névoa animada. */
    class FogImage(val area: FogArea, val base: Bitmap, val cloudA: Bitmap?, val cloudB: Bitmap?, val quad: LatLngQuad)

    /** A imagem atual ainda cobre a tela (com folga de 8% da imagem em cada borda)? */
    fun covers(area: FogArea, bounds: LatLngBounds): Boolean {
        val m = (area.r1 - area.r0) * 0.08
        return ExploreGrid.row(bounds.latitudeSouth) >= area.r0 + m && ExploreGrid.row(bounds.latitudeNorth) <= area.r1 - m &&
            ExploreGrid.col(bounds.longitudeWest) >= area.c0 + m && ExploreGrid.col(bounds.longitudeEast) <= area.c1 - m
    }

    /**
     * Calcula a névoa num quadrado de [FOG_SIZE] centrado em ([centerRow], [centerCol]), fora da
     * thread principal. Quadrado aberto = transparente.
     *
     * - [detail]: nuvem em tons de cinza e borda que vai rareando em xadrez; sem ele, cinza liso.
     * - [animated]: além da base, duas camadas de nuvens claras que se alternam devagar
     *   (a troca é só de opacidade, sem refazer a imagem).
     */
    fun computeFog(centerRow: Int, centerCol: Int, cells: Set<Long>, detail: Boolean, animated: Boolean): FogImage {
        val half = FOG_SIZE / 2
        val r0 = centerRow - half; val r1 = r0 + FOG_SIZE - 1
        val c0 = centerCol - half; val c1 = c0 + FOG_SIZE - 1
        val w = FOG_SIZE; val h = FOG_SIZE
        // grade com 2 de margem: aberto e distância (Chebyshev, até 2) ao aberto mais perto
        val m = 2; val gw = w + 2 * m; val gh = h + 2 * m
        val dist = ByteArray(gw * gh) { 3 }
        val openGrid = BooleanArray(gw * gh)
        for (id in cells) {
            val r = ExploreGrid.rowOf(id); val c = ExploreGrid.colOf(id)
            if (r < r0 - m || r > r1 + m || c < c0 - m || c > c1 + m) continue
            val gy = r - r0 + m; val gx = c - c0 + m
            openGrid[gy * gw + gx] = true
            for (dy in -2..2) for (dx in -2..2) {
                val y = gy + dy; val x = gx + dx
                if (y < 0 || y >= gh || x < 0 || x >= gw) continue
                val k = maxOf(abs(dy), abs(dx)).toByte()
                if (dist[y * gw + x] > k) dist[y * gw + x] = k
            }
        }
        val base = IntArray(w * h)
        val anim = animated && detail // névoa lisa não tem nuvens para animar
        val ca = if (anim) IntArray(w * h) else null
        val cb = if (anim) IntArray(w * h) else null
        for (y in 0 until h) {
            val r = r1 - y   // a linha 0 da imagem é o norte
            val gy = r - r0 + m
            for (x in 0 until w) {
                val c = c0 + x
                val i = y * w + x
                val ring = if (detail) dist[gy * gw + x + m].toInt() else if (openGrid[gy * gw + x + m]) 0 else 3
                if (ring == 0) continue
                if (ring == 1 && Math.floorMod(r + c, 2) == 0) continue
                if (!detail) { base[i] = FOG_FLAT; continue }
                val alpha = when (ring) { 1 -> 120; 2 -> 200; else -> 236 }
                // com as nuvens animadas, a base fica mais escura e lisa: o relevo vem delas
                val g = if (anim) 12 + grey(r, c) / 4 else grey(r, c)
                base[i] = argb(alpha, g)
                if (ca != null && cb != null) {
                    val k = when (ring) { 1 -> 0.35; 2 -> 0.65; else -> 1.0 }
                    ca[i] = argb((cloud(r, c, 0) * 150 * k).toInt(), 58)
                    cb[i] = argb((cloud(r, c, 1) * 150 * k).toInt(), 58)
                }
            }
        }
        fun bmp(px: IntArray) = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
        val north = (r1 + 1) * ExploreGrid.D_LAT; val south = r0 * ExploreGrid.D_LAT
        val west = c0 * ExploreGrid.D_LON; val east = (c1 + 1) * ExploreGrid.D_LON
        val area = FogArea(r0, r1, c0, c1) { r, c ->
            val gy = r - r0 + m; val gx = c - c0 + m
            gy !in 0 until gh || gx !in 0 until gw || !openGrid[gy * gw + gx]
        }
        return FogImage(area, bmp(base), ca?.let(::bmp), cb?.let(::bmp), quad(north, south, west, east))
    }

    private fun argb(a: Int, g: Int) = (a.coerceIn(0, 255) shl 24) or (g shl 16) or ((g + 3) shl 8) or (g + 6)

    /** Cola a névoa calculada no mapa (thread principal). */
    fun applyFog(style: Style, fog: FogImage): FogArea? {
        val src = style.getSourceAs<ImageSource>(SRC_FOG) ?: return null
        src.setCoordinates(fog.quad)
        src.setImage(fog.base)
        for ((id, img) in listOf(SRC_CLOUD_A to fog.cloudA, SRC_CLOUD_B to fog.cloudB)) {
            val s = style.getSourceAs<ImageSource>(id) ?: continue
            if (img == null) { style.getLayer(id)?.setProperties(rasterOpacity(0f)); continue }
            s.setCoordinates(fog.quad)
            s.setImage(img)
        }
        return fog.area
    }

    /** Fase [phase] (0..1, em volta) da troca entre as duas camadas de nuvem. */
    fun animateClouds(style: Style, phase: Double) {
        val a = (0.5 + 0.5 * sin(phase * 2 * Math.PI)).toFloat()
        style.getLayer(SRC_CLOUD_A)?.setProperties(rasterOpacity(a))
        style.getLayer(SRC_CLOUD_B)?.setProperties(rasterOpacity(1f - a))
    }

    /** Nuvem clara [k]: tufos grandes + blocos que piscam, deslocados entre as duas camadas. */
    private fun cloud(r: Int, c: Int, k: Int): Double {
        val ox = 37 * (k + 1); val oy = 53 * (k + 1)
        val v = valueNoise((c + ox) / 9.0, (r + oy) / 9.0) * 0.7 + hash(c * 3 + k, r * 7 - k) * 0.3
        val t = ((v - 0.45) / 0.55).coerceIn(0.0, 1.0)
        return t * t
    }

    private fun hash(a: Int, b: Int): Double {
        var h = a * 374761393 + b * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0x7fffffff) / 2147483647.0
    }

    private fun valueNoise(fx: Double, fy: Double): Double {
        val x0 = floor(fx).toInt(); val y0 = floor(fy).toInt()
        val tx = fx - x0; val ty = fy - y0
        val a = hash(x0, y0) * (1 - tx) + hash(x0 + 1, y0) * tx
        val b = hash(x0, y0 + 1) * (1 - tx) + hash(x0 + 1, y0 + 1) * tx
        return a * (1 - ty) + b * ty
    }

    private val LEVELS = intArrayOf(16, 21, 27, 34, 43)

    /** Cinza estável por quadrado: ruído de baixa frequência (nuvens) + um pouco por bloco. */
    private fun grey(r: Int, c: Int): Int {
        val v = valueNoise(c / 7.0, r / 7.0) * 0.8 + hash(c, r) * 0.2
        return LEVELS[(v * LEVELS.size).toInt().coerceIn(0, LEVELS.size - 1)]
    }

    // ---------- pontos andando ----------

    class Walker(var r: Int, var c: Int, var o: Float)

    /** Pontos sorteados dentro da tela ([bounds]), só onde ainda há névoa. */
    fun spawn(area: FogArea, bounds: LatLngBounds, n: Int, rnd: Random = Random.Default): MutableList<Walker> {
        val out = ArrayList<Walker>()
        val rr0 = maxOf(area.r0, ExploreGrid.row(bounds.latitudeSouth)); val rr1 = minOf(area.r1, ExploreGrid.row(bounds.latitudeNorth))
        val cc0 = maxOf(area.c0, ExploreGrid.col(bounds.longitudeWest)); val cc1 = minOf(area.c1, ExploreGrid.col(bounds.longitudeEast))
        if (rr1 < rr0 || cc1 < cc0) return out
        var guard = 0
        while (out.size < n && guard++ < n * 60) {
            val r = rnd.nextInt(rr0, rr1 + 1); val c = rnd.nextInt(cc0, cc1 + 1)
            if (area.locked(r, c)) out += Walker(r, c, 0.3f + rnd.nextFloat() * 0.6f)
        }
        return out
    }

    private val DIRS = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1, 0 to 0)

    fun step(style: Style, area: FogArea, walkers: List<Walker>, rnd: Random = Random.Default) {
        for (w in walkers) {
            val (dr, dc) = DIRS[rnd.nextInt(DIRS.size)]
            val nr = w.r + dr; val nc = w.c + dc
            if (nr in area.r0..area.r1 && nc in area.c0..area.c1 && area.locked(nr, nc)) { w.r = nr; w.c = nc }
            if (rnd.nextFloat() < 0.15f) w.o = 0.2f + rnd.nextFloat() * 0.75f
        }
        style.getSourceAs<GeoJsonSource>(SRC_DOTS)?.setGeoJson(FeatureCollection.fromFeatures(walkers.map {
            Feature.fromGeometry(Point.fromLngLat(ExploreGrid.centerLon(it.c), ExploreGrid.centerLat(it.r))).apply { addNumberProperty("o", it.o) }
        }))
    }

    fun clearDots(style: Style) {
        style.getSourceAs<GeoJsonSource>(SRC_DOTS)?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
    }

    // ---------- bairros ----------

    class Label(val district: District, val text: String, val icon: String, val color: String, val sort: Int)

    fun updateDistricts(style: Style, districts: List<District>, labels: List<Label>, selected: District?) {
        style.getSourceAs<GeoJsonSource>(SRC_LINES)?.setGeoJson(FeatureCollection.fromFeatures(districts.flatMap { lines(it) }))
        style.getSourceAs<GeoJsonSource>(SRC_SEL)?.setGeoJson(FeatureCollection.fromFeatures(selected?.let { lines(it) }.orEmpty()))
        style.getSourceAs<GeoJsonSource>(SRC_LABELS)?.setGeoJson(FeatureCollection.fromFeatures(labels.map { l ->
            Feature.fromGeometry(Point.fromLngLat(l.district.label.lon, l.district.label.lat)).apply {
                addStringProperty("t", l.text); addStringProperty("icon", l.icon)
                addStringProperty("c", l.color); addNumberProperty("k", l.sort)
            }
        }))
    }

    private fun lines(d: District) = d.rings.map { r ->
        Feature.fromGeometry(LineString.fromLngLats((0 until r.size).map { Point.fromLngLat(r.lon[it], r.lat[it]) }))
    }
}
