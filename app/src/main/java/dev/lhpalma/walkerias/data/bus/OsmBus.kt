package dev.lhpalma.walkerias.data.bus

import dev.lhpalma.walkerias.domain.bus.BusPattern
import dev.lhpalma.walkerias.domain.bus.BusStop
import dev.lhpalma.walkerias.domain.regions.Geo
import org.json.JSONObject

/** Pontos e linhas de ônibus de uma cidade vindos do OpenStreetMap. */
class OsmBusCity(val stops: List<BusStop>, val patterns: List<BusPattern>, val skipped: List<String>)

/**
 * Ônibus de uma cidade no OpenStreetMap: os pontos da área e as linhas (relações `route=bus`)
 * que passam por eles. Linha completa (caminho contínuo, pontos em ordem e todos colados no
 * caminho) entra como as do GTFS. Linha incompleta entra marcada ([BusPattern.incomplete]),
 * com o desenho ligando os pontos em ordem: só para a busca, com aviso. Linha com menos de 2
 * pontos fica de fora (não há o que coletar).
 */
object OverpassBus {
    /** Folga para emendar um caminho no outro. */
    const val JOIN_M = 20.0
    /** Ponto a mais que isso do caminho da linha = linha incompleta. */
    const val STOP_MAX_M = 60.0
    const val MIN_STOPS = 3

    /**
     * Pontos da área e linhas que passam por eles. Com [onlyExtraLines] (cidade que já tem as
     * linhas do GTFS, como São Paulo): só as linhas de fora da SPTrans (EMTU e outras) e só
     * os pontos delas, para não baixar de novo o que já vem no app.
     */
    fun query(areaId: Long, onlyExtraLines: Boolean = false): String {
        val head = "[out:json][timeout:240];area($areaId)->.a;" +
            "(node(area.a)[\"highway\"=\"bus_stop\"];node(area.a)[\"public_transport\"=\"platform\"][\"bus\"=\"yes\"];)->.s;"
        return if (onlyExtraLines) {
            head + "rel(bn.s)[\"route\"=\"bus\"][\"network\"!~\"sptrans\",i][\"operator\"!~\"sptrans\",i]->.r;" +
                "node(r.r)->.n;.n out;.r out body;way(r.r);out geom;"
        } else {
            head + "rel(bn.s)[\"route\"=\"bus\"]->.r;(.s;node(r.r);)->.n;.n out;.r out body;way(r.r);out geom;"
        }
    }

    private val STOP_ROLES = setOf("stop", "stop_entry_only", "stop_exit_only")
    private val PLATFORM_ROLES = setOf("platform", "platform_entry_only", "platform_exit_only")

    private class Node(val id: Long, val lat: Double, val lon: Double, val tags: JSONObject?)
    internal class Way(val lat: DoubleArray, val lon: DoubleArray)

    fun parse(text: String): OsmBusCity {
        val els = JSONObject(text).getJSONArray("elements")
        val nodes = HashMap<Long, Node>()
        val ways = HashMap<Long, Way>()
        val rels = ArrayList<JSONObject>()
        for (i in 0 until els.length()) {
            val e = els.getJSONObject(i)
            when (e.optString("type")) {
                "node" -> nodes[e.getLong("id")] = Node(e.getLong("id"), e.getDouble("lat"), e.getDouble("lon"), e.optJSONObject("tags"))
                "way" -> e.optJSONArray("geometry")?.let { g ->
                    ways[e.getLong("id")] = Way(DoubleArray(g.length()) { g.getJSONObject(it).getDouble("lat") }, DoubleArray(g.length()) { g.getJSONObject(it).getDouble("lon") })
                }
                "relation" -> rels += e
            }
        }
        val stops = LinkedHashMap<Long, BusStop>()
        fun stopOf(n: Node): BusStop = stops.getOrPut(n.id) {
            val name = listOf("name", "ref", "description").firstNotNullOfOrNull { k -> n.tags?.optString(k)?.takeIf { it.isNotBlank() } } ?: "Ponto de ônibus"
            BusStop("osm:${n.id}", name.trim(), n.lat, n.lon)
        }
        // pontos da área (os nós com etiqueta de ponto)
        for (n in nodes.values.sortedBy { it.id }) {
            val t = n.tags ?: continue
            if (t.optString("highway") == "bus_stop" || (t.optString("public_transport") == "platform" && t.optString("bus") == "yes")) stopOf(n)
        }
        val built = ArrayList<BusPatternDraft>()
        val skipped = ArrayList<String>()
        for (r in rels.sortedBy { it.getLong("id") }) {
            val tags = r.optJSONObject("tags")
            val code = tags?.optString("ref")?.takeIf { it.isNotBlank() } ?: tags?.optString("name").orEmpty()
            val label = code.ifBlank { "relação ${r.getLong("id")}" }
            val members = r.optJSONArray("members") ?: run { skipped += label; continue }
            val platforms = ArrayList<Node>(); val stopsRole = ArrayList<Node>(); val wayList = ArrayList<Way>()
            for (i in 0 until members.length()) {
                val m = members.getJSONObject(i)
                val role = m.optString("role")
                when (m.optString("type")) {
                    "node" -> nodes[m.getLong("ref")]?.let { n -> if (role in PLATFORM_ROLES) platforms += n else if (role in STOP_ROLES) stopsRole += n }
                    "way" -> if (role.isEmpty() || role == "forward" || role == "backward") ways[m.getLong("ref")]?.let { wayList += it }
                }
            }
            val seq = (platforms.ifEmpty { stopsRole }).fold(ArrayList<Node>()) { acc, n -> if (acc.lastOrNull()?.id != n.id) acc += n; acc }
            if (seq.size < 2) { skipped += label; continue }
            val line = chain(wayList)
            val placed = line?.let { (la, lo) -> Placement.place(seq.map { it.lat to it.lon }, la, lo) }
            val incomplete = line == null || placed == null || seq.size < MIN_STOPS
            val la = if (incomplete) DoubleArray(seq.size) { seq[it].lat } else line!!.first
            val lo = if (incomplete) DoubleArray(seq.size) { seq[it].lon } else line!!.second
            val k = if (incomplete) IntArray(seq.size) { minOf(it, seq.size - 2) } else placed!!
            built += BusPatternDraft(
                id = "osm:r${r.getLong("id")}", code = code, name = tags?.optString("name")?.takeIf { it.isNotBlank() } ?: code,
                headsign = tags?.optString("to").orEmpty(), color = tags?.optString("colour").orEmpty().removePrefix("#"),
                stops = seq.map { stopOf(it) }, k = k, lat = la, lon = lo, incomplete = incomplete,
            )
        }
        val list = stops.values.toList()
        val index = list.withIndex().associate { it.value.id to it.index }
        return OsmBusCity(list, built.map { d ->
            BusPattern(d.id, d.code, d.name, d.headsign, d.color, d.stops.map { index.getValue(it.id) }.toIntArray(), d.k, d.lat, d.lon, d.incomplete)
        }, skipped)
    }

    private class BusPatternDraft(
        val id: String, val code: String, val name: String, val headsign: String, val color: String,
        val stops: List<BusStop>, val k: IntArray, val lat: DoubleArray, val lon: DoubleArray, val incomplete: Boolean,
    )

    /**
     * Emenda os caminhos da relação na ordem em que aparecem, virando os que estão ao
     * contrário. Rotatória (caminho fechado) é percorrida no sentido do desenho até a saída.
     * Devolve null se houver um buraco (linha incompleta).
     */
    internal fun chain(ways: List<Way>): Pair<DoubleArray, DoubleArray>? {
        if (ways.isEmpty()) return null
        fun d(la: Double, lo: Double, lb: Double, ob: Double) = Geo.distM(la, lo, lb, ob)
        fun closed(w: Way) = w.lat.size > 3 && d(w.lat.first(), w.lon.first(), w.lat.last(), w.lon.last()) < 1.0
        val la = ArrayList<Double>(); val lo = ArrayList<Double>()
        fun add(w: Way, reversed: Boolean, from: Int = 0) {
            val idx = if (reversed) w.lat.indices.reversed() else w.lat.indices
            for ((n, i) in idx.withIndex()) {
                if (n < from) continue
                if (la.isNotEmpty() && d(la.last(), lo.last(), w.lat[i], w.lon[i]) < 0.5) continue
                la += w.lat[i]; lo += w.lon[i]
            }
        }
        // sentido do primeiro: o que encosta no segundo
        val first = ways[0]
        if (ways.size == 1) { add(first, false); return la.toDoubleArray() to lo.toDoubleArray() }
        val second = ways[1]
        fun touches(lat: Double, lon: Double, w: Way) = (0 until w.lat.size).any { d(lat, lon, w.lat[it], w.lon[it]) <= JOIN_M }
        val reverseFirst = !closed(first) && !touches(first.lat.last(), first.lon.last(), second) && touches(first.lat.first(), first.lon.first(), second)
        add(first, reverseFirst)
        for (wi in 1 until ways.size) {
            val w = ways[wi]
            val endLat = la.last(); val endLon = lo.last()
            if (closed(w)) {
                // entra na rotatória onde o caminho chegou e sai onde o próximo começa
                val inAt = (0 until w.lat.size - 1).minByOrNull { d(endLat, endLon, w.lat[it], w.lon[it]) } ?: return null
                if (d(endLat, endLon, w.lat[inAt], w.lon[inAt]) > JOIN_M) return null
                val next = ways.getOrNull(wi + 1)
                val n = w.lat.size - 1
                val outAt = if (next == null) inAt else (0 until n).minByOrNull { j ->
                    minOf(d(w.lat[j], w.lon[j], next.lat.first(), next.lon.first()), d(w.lat[j], w.lon[j], next.lat.last(), next.lon.last()))
                } ?: return null
                var j = inAt
                do { j = (j + 1) % n; la += w.lat[j]; lo += w.lon[j] } while (j != outAt)
                continue
            }
            when {
                d(endLat, endLon, w.lat.first(), w.lon.first()) <= JOIN_M -> add(w, false)
                d(endLat, endLon, w.lat.last(), w.lon.last()) <= JOIN_M -> add(w, true)
                else -> return null
            }
        }
        return la.toDoubleArray() to lo.toDoubleArray()
    }
}

/** Onde cada ponto fica no caminho da linha (mesma regra do tools/bus/build.py). */
object Placement {
    /**
     * Para cada ponto, o vértice onde começa o pedaço do caminho mais perto dele, sempre para
     * frente (programação dinâmica que minimiza a soma das distâncias). Null se algum ponto
     * ficar a mais de [OverpassBus.STOP_MAX_M] do seu pedaço.
     */
    fun place(stops: List<Pair<Double, Double>>, la: DoubleArray, lo: DoubleArray): IntArray? {
        val m = la.size - 1
        if (m < 1) return null
        val dist = Array(stops.size) { i -> DoubleArray(m) { k -> Geo.segDistM(stops[i].first, stops[i].second, la[k], lo[k], la[k + 1], lo[k + 1]) } }
        var prev = dist[0].copyOf()
        val back = ArrayList<IntArray>()
        back += IntArray(m) { it }
        for (i in 1 until stops.size) {
            val cost = DoubleArray(m); val arg = IntArray(m)
            var best = Double.MAX_VALUE; var bk = 0
            for (k in 0 until m) {
                if (prev[k] < best) { best = prev[k]; bk = k }
                cost[k] = dist[i][k] + best; arg[k] = bk
            }
            back += arg; prev = cost
        }
        var k = (0 until m).minBy { prev[it] }
        val out = IntArray(stops.size)
        for (i in stops.indices.reversed()) { out[i] = k; k = back[i][k] }
        if (stops.indices.any { dist[it][out[it]] > OverpassBus.STOP_MAX_M }) return null
        return out
    }
}
