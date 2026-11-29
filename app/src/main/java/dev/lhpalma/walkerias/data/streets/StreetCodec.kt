package dev.lhpalma.walkerias.data.streets

import dev.lhpalma.walkerias.domain.regions.District
import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.domain.regions.GeoPoint
import dev.lhpalma.walkerias.domain.streets.Street
import dev.lhpalma.walkerias.domain.streets.StreetSampler
import dev.lhpalma.walkerias.domain.streets.StreetSet
import dev.lhpalma.walkerias.domain.streets.StreetWay
import org.json.JSONArray
import org.json.JSONObject
import java.text.Collator
import java.util.Locale
import kotlin.math.roundToLong

/** Uma rua crua (nome + trechos), antes de virar [Street] com as amostras do bairro. */
class RawStreet(val name: String, val ways: List<StreetWay>)

/**
 * Arquivo de ruas de um bairro: `{"v":1,"d":<id do bairro>,"s":[{"n":nome,"w":[[lat·1e5,lon·1e5,…],…]}]}`.
 * As amostras não ficam no arquivo: saem dos trechos e do polígono do bairro ao abrir.
 */
object StreetCodec {
    fun decodeRaw(text: String): Pair<Long, List<RawStreet>> {
        val o = JSONObject(text)
        val arr = o.getJSONArray("s")
        val list = (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            val wa = s.getJSONArray("w")
            RawStreet(s.getString("n"), (0 until wa.length()).map { k ->
                val c = wa.getJSONArray(k)
                val n = c.length() / 2
                StreetWay(DoubleArray(n) { c.getLong(it * 2) / 1e5 }, DoubleArray(n) { c.getLong(it * 2 + 1) / 1e5 })
            })
        }
        return o.getLong("d") to list
    }

    fun decode(text: String, district: District?): StreetSet {
        val (id, raw) = decodeRaw(text)
        return build(id, raw, district)
    }

    /** Monta as ruas com as amostras dentro do bairro; ruas que ficam toda fora somem. */
    fun build(id: Long, raw: List<RawStreet>, district: District?): StreetSet {
        val streets = raw.mapNotNull { r ->
            val (la, lo) = StreetSampler.samples(r.ways, district)
            if (la.isEmpty()) null else Street(r.name, r.ways, la, lo)
        }
        return StreetSet(id, streets)
    }

    fun encode(district: Long, raw: List<RawStreet>): String {
        val arr = JSONArray()
        for (r in raw) {
            val ws = JSONArray()
            for (w in r.ways) {
                val c = JSONArray()
                for (i in 0 until w.size) { c.put((w.lat[i] * 1e5).roundToLong()); c.put((w.lon[i] * 1e5).roundToLong()) }
                ws.put(c)
            }
            arr.put(JSONObject().put("n", r.name).put("w", ws))
        }
        return JSONObject().put("v", 1).put("d", district).put("source", "© OpenStreetMap contributors (ODbL)").put("s", arr).toString()
    }
}

/** Ruas de um bairro pelo Overpass. */
object OverpassStreets {
    private const val SIMPLIFY_M = 3.0
    /** Vias por onde dá para andar. Rodovia sem calçada sai pelas tags (foot=no, motorroad). */
    private const val HIGHWAYS = "trunk|primary|secondary|tertiary|residential|unclassified|living_street|pedestrian"

    fun query(districtRelation: Long) =
        "[out:json][timeout:180];rel($districtRelation);map_to_area->.a;" +
            "way(area.a)[\"highway\"~\"^($HIGHWAYS)$\"][\"name\"];out geom;"

    fun parse(text: String): List<RawStreet> {
        val els = JSONObject(text).getJSONArray("elements")
        val byName = LinkedHashMap<String, MutableList<StreetWay>>()
        for (i in 0 until els.length()) {
            val e = els.getJSONObject(i)
            if (e.optString("type") != "way") continue
            val tags = e.optJSONObject("tags") ?: continue
            val name = tags.optString("name").trim()
            if (name.isEmpty() || !walkable(tags)) continue
            val g = e.optJSONArray("geometry") ?: continue
            val pts = (0 until g.length()).mapNotNull { k -> g.optJSONObject(k)?.let { GeoPoint(it.getDouble("lat"), it.getDouble("lon")) } }
            if (pts.size < 2) continue
            val s = Geo.simplify(pts, SIMPLIFY_M)
            byName.getOrPut(name) { ArrayList() } += StreetWay(DoubleArray(s.size) { s[it].lat }, DoubleArray(s.size) { s[it].lon })
        }
        val collator = Collator.getInstance(Locale.forLanguageTag("pt-BR"))
        return byName.entries.sortedWith { a, b -> collator.compare(a.key, b.key) }.map { RawStreet(it.key, it.value) }
    }

    private fun walkable(t: JSONObject): Boolean {
        if (t.optString("foot") == "no" || t.optString("motorroad") == "yes") return false
        if (t.optString("access") in setOf("no", "private")) return false
        if (t.optString("tunnel") in setOf("yes", "building_passage")) return false
        if (t.optString("area") == "yes") return false
        return true
    }
}
