package dev.lhpalma.walkerias.map

import dev.lhpalma.walkerias.data.MapMode

/**
 * Estilo próprio do Walkerias: cidade em cinza, prédios do OpenStreetMap levantados em 3D
 * pela altura real (campo render_height) e nada de cor além da rota e da posição atual.
 *
 * Os tiles vêm do OpenFreeMap (gratuito, sem chave). A atribuição aparece no botão "i"
 * do mapa, que lê o texto do próprio TileJSON.
 */
object MapStyle {
    const val TILES_URL = "https://tiles.openfreemap.org/planet"

    const val LAYER_BUILDING_FLAT = "building-flat"
    const val LAYER_BUILDING_3D = "building-3d"
    const val LAYER_STREET_NAMES = "street-names"
    const val LAYER_STREET_NAMES_MAJOR = "street-names-major"

    /**
     * Glifos da Silkscreen (a fonte pixelada da interface) gerados por tools/glyphs e
     * guardados nos assets: o texto do mapa não depende de internet.
     */
    private const val GLYPHS_URL = "asset://glyphs/{fontstack}/{range}.pbf"
    const val STREET_FONT = "Silkscreen"

    /** Zoom mínimo em que o OpenFreeMap entrega prédios. */
    private const val BUILDINGS_MIN_ZOOM = 13

    /**
     * @param streetNames nome das ruas por cima de tudo, em cinza, ao longo da rua.
     */
    fun json(mode: MapMode, autoZoom: Int, streetNames: Boolean = false): String {
        // Faixas de zoom de cada camada de prédio, conforme o modo escolhido.
        val (flatMin, flatMax, extrudeMin, extrudeVisible) = when (mode) {
            MapMode.AUTO -> Quad(BUILDINGS_MIN_ZOOM, autoZoom, autoZoom, true)
            MapMode.ALWAYS_3D -> Quad(BUILDINGS_MIN_ZOOM, BUILDINGS_MIN_ZOOM, BUILDINGS_MIN_ZOOM, true)
            MapMode.ONLY_2D -> Quad(BUILDINGS_MIN_ZOOM, 24, 24, false)
        }
        return """
        {
          "version": 8,
          "name": "Walkerias",
          "glyphs": "$GLYPHS_URL",
          "sources": {
            "omt": { "type": "vector", "url": "$TILES_URL" }
          },
          "layers": [
            { "id": "background", "type": "background", "paint": { "background-color": "#0B0C0D" } },
            { "id": "landuse", "type": "fill", "source": "omt", "source-layer": "landcover",
              "paint": { "fill-color": "#0F1112" } },
            { "id": "park", "type": "fill", "source": "omt", "source-layer": "park",
              "paint": { "fill-color": "#101314" } },
            { "id": "water", "type": "fill", "source": "omt", "source-layer": "water",
              "paint": { "fill-color": "#08090A" } },
            { "id": "road-minor", "type": "line", "source": "omt", "source-layer": "transportation",
              "filter": ["in", ["get", "class"], ["literal", ["minor", "service", "track"]]],
              "layout": { "line-cap": "round", "line-join": "round" },
              "paint": { "line-color": "#22262A",
                "line-width": ["interpolate", ["exponential", 1.6], ["zoom"], 12, 0.4, 18, 10] } },
            { "id": "road-major", "type": "line", "source": "omt", "source-layer": "transportation",
              "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary", "tertiary"]]],
              "layout": { "line-cap": "round", "line-join": "round" },
              "paint": { "line-color": "#2E3338",
                "line-width": ["interpolate", ["exponential", 1.6], ["zoom"], 10, 0.8, 18, 18] } },
            { "id": "rail", "type": "line", "source": "omt", "source-layer": "transportation",
              "filter": ["==", ["get", "class"], "rail"],
              "paint": { "line-color": "#262A2E", "line-width": 1, "line-dasharray": [3, 3] } },
            { "id": "$LAYER_BUILDING_FLAT", "type": "fill", "source": "omt", "source-layer": "building",
              "minzoom": $flatMin, "maxzoom": $flatMax,
              "paint": { "fill-color": "#1E2125", "fill-outline-color": "#3A3F44" } },
            { "id": "$LAYER_BUILDING_3D", "type": "fill-extrusion", "source": "omt", "source-layer": "building",
              "minzoom": $extrudeMin,
              "layout": { "visibility": "${if (extrudeVisible) "visible" else "none"}" },
              "paint": {
                "fill-extrusion-color": "#2A2E32",
                "fill-extrusion-height": ["coalesce", ["get", "render_height"], 8],
                "fill-extrusion-base": ["coalesce", ["get", "render_min_height"], 0],
                "fill-extrusion-opacity": 0.92,
                "fill-extrusion-vertical-gradient": true
              } }${if (streetNames) ",\n" + streetNamesLayer() else ""}
          ]
        }
        """.trimIndent()
    }

    /** Avenidas a partir do zoom 13; ruas menores só a partir do 15, para não poluir. */
    private fun streetNamesLayer() =
        nameLayer(LAYER_STREET_NAMES_MAJOR, 13, "in") + ",\n" + nameLayer(LAYER_STREET_NAMES, 15, "!in")

    private fun nameLayer(id: String, minZoom: Int, op: String) = """
            { "id": "$id", "type": "symbol", "source": "omt", "source-layer": "transportation_name",
              "minzoom": $minZoom,
              "filter": ["$op", "class", "motorway", "trunk", "primary", "secondary", "tertiary"],
              "layout": {
                "symbol-placement": "line",
                "text-field": ["coalesce", ["get", "name:pt"], ["get", "name"]],
                "text-font": ["$STREET_FONT"],
                "text-transform": "uppercase",
                "text-letter-spacing": 0.05,
                "text-size": ["step", ["zoom"], 12, 17, 16],
                "text-max-angle": 30,
                "symbol-spacing": 280,
                "text-rotation-alignment": "map",
                "text-pitch-alignment": "viewport"
              },
              "paint": {
                "text-color": "#7A8187",
                "text-halo-color": "#0B0C0D",
                "text-halo-width": 1.4
              } }"""

    /** Inclinação da câmera: 0 no modo só 2D. */
    fun tiltFor(mode: MapMode) = if (mode == MapMode.ONLY_2D) 0.0 else 50.0

    private data class Quad(val a: Int, val b: Int, val c: Int, val d: Boolean)
}
