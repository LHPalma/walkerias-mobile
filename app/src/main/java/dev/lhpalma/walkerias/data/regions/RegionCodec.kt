package dev.lhpalma.walkerias.data.regions

import dev.lhpalma.walkerias.domain.regions.District
import dev.lhpalma.walkerias.domain.regions.DistrictSet
import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.domain.regions.GeoPoint
import dev.lhpalma.walkerias.domain.regions.Ring
import java.util.Locale
import kotlin.math.roundToLong
import org.json.JSONArray
import org.json.JSONObject

/**
 * Formato dos arquivos de bairros (o embutido de SP e os baixados):
 * `{"v":1,"city","osm","level","districts":[{"id","n","a","l":[lat,lon],"r":[{"h",c:[lat*1e5, lon*1e5, ...]}]}]}`.
 */
object RegionCodec {
    fun decode(text: String): DistrictSet {
        val o = JSONObject(text)
        val arr = o.getJSONArray("districts")
        val list = (0 until arr.length()).map { i ->
            val d = arr.getJSONObject(i)
            val ra = d.getJSONArray("r")
            val rings = (0 until ra.length()).map { k ->
                val r = ra.getJSONObject(k)
                val c = r.getJSONArray("c")
                val n = c.length() / 2
                Ring(DoubleArray(n) { c.getLong(it * 2) / 1e5 }, DoubleArray(n) { c.getLong(it * 2 + 1) / 1e5 }, r.optBoolean("h"))
            }
            val l = d.getJSONArray("l")
            District(d.getLong("id"), d.getString("n"), d.getDouble("a"), GeoPoint(l.getDouble(0), l.getDouble(1)), rings)
        }
        return DistrictSet(o.optString("city"), o.optLong("osm"), o.optInt("level", 0), list)
    }

    fun encode(set: DistrictSet): String {
        val ds = JSONArray()
        for (d in set.districts) {
            val rings = JSONArray()
            for (r in d.rings) {
                val c = JSONArray()
                for (i in 0 until r.size) { c.put((r.lat[i] * 1e5).roundToLong()); c.put((r.lon[i] * 1e5).roundToLong()) }
                rings.put(JSONObject().put("h", r.hole).put("c", c))
            }
            ds.put(
                JSONObject().put("id", d.id).put("n", d.name).put("a", d.areaM2.roundToLong())
                    .put("l", JSONArray().put(d.label.lat).put(d.label.lon)).put("r", rings)
            )
        }
        return JSONObject().put("v", 1).put("city", set.city).put("osm", set.osmAreaId).put("level", set.level)
            .put("source", "© OpenStreetMap contributors (ODbL)").put("districts", ds).toString()
    }
}

/**
 * Lê a resposta do Overpass (`out geom`) com o município (área) e as relações de nível 9 e 10,
 * escolhe o nível que de fato divide a cidade e monta os polígonos.
 */
object OverpassDistricts {
    private const val SIMPLIFY_M = 5.0

    fun query(lat: Double, lon: Double) =
        "[out:json][timeout:120];is_in(%.6f,%.6f)->.a;area.a[\"admin_level\"=\"8\"]->.m;.m out tags;".format(Locale.ROOT, lat, lon) +
            "(relation(area.m)[\"boundary\"=\"administrative\"][\"admin_level\"=\"9\"];" +
            "relation(area.m)[\"boundary\"=\"administrative\"][\"admin_level\"=\"10\"];);out geom;"

    fun parse(text: String): DistrictSet? {
        val els = JSONObject(text).getJSONArray("elements")
        var city = ""
        var areaId = 0L
        val rels = ArrayList<JSONObject>()
        for (i in 0 until els.length()) {
            val e = els.getJSONObject(i)
            when (e.optString("type")) {
                "area" -> { city = e.optJSONObject("tags")?.optString("name").orEmpty(); areaId = e.optLong("id") }
                "relation" -> rels += e
            }
        }
        // O nível que divide a cidade: o que tem mais relações (mínimo 3).
        val byLevel = rels.groupBy { it.optJSONObject("tags")?.optString("admin_level") }
        val (level, chosen) = listOf("9", "10").map { it to byLevel[it].orEmpty() }
            .filter { it.second.size >= 3 }.maxByOrNull { it.second.size } ?: return null
        val districts = chosen.mapNotNull { build(it) }
        if (districts.size < 3) return null
        return DistrictSet(city, areaId, level.toInt(), districts.sortedBy { it.name })
    }

    private fun build(rel: JSONObject): District? {
        val name = rel.optJSONObject("tags")?.optString("name")?.takeIf { it.isNotBlank() } ?: return null
        val outer = ArrayList<List<GeoPoint>>()
        val inner = ArrayList<List<GeoPoint>>()
        val members = rel.optJSONArray("members") ?: return null
        for (i in 0 until members.length()) {
            val m = members.getJSONObject(i)
            if (m.optString("type") != "way") continue
            val g = m.optJSONArray("geometry") ?: continue
            val pts = (0 until g.length()).mapNotNull { k -> g.optJSONObject(k)?.let { GeoPoint(it.getDouble("lat"), it.getDouble("lon")) } }
            if (pts.size < 2) continue
            when (m.optString("role")) {
                "outer", "" -> outer += pts
                "inner" -> inner += pts
            }
        }
        val rings = RingAssembler.assemble(outer).map { toRing(it, false) } + RingAssembler.assemble(inner).map { toRing(it, true) }
        val valid = rings.filter { it.size >= 4 }
        if (valid.none { !it.hole }) return null
        val area = valid.sumOf { (if (it.hole) -1 else 1) * Geo.ringAreaM2(it.lat, it.lon) }
        return District(rel.getLong("id"), name, area, Geo.polylabel(valid), valid)
    }

    private fun toRing(pts: List<GeoPoint>, hole: Boolean): Ring {
        val s = Geo.simplify(pts, SIMPLIFY_M)
        return Ring(DoubleArray(s.size) { s[it].lat }, DoubleArray(s.size) { s[it].lon }, hole)
    }
}

/** Junta os trechos (ways) de uma relação em anéis fechados, pelas pontas que se tocam. */
object RingAssembler {
    fun assemble(ways: List<List<GeoPoint>>): List<List<GeoPoint>> {
        val pool = ways.map { it.toMutableList() }.toMutableList()
        val rings = ArrayList<List<GeoPoint>>()
        while (pool.isNotEmpty()) {
            val cur = pool.removeAt(0)
            var guard = 0
            while (cur.first() != cur.last() && guard++ < 10_000) {
                val end = cur.last()
                val idx = pool.indexOfFirst { it.first() == end || it.last() == end }
                if (idx < 0) break
                val next = pool.removeAt(idx)
                if (next.first() == end) cur.addAll(next.drop(1)) else cur.addAll(next.reversed().drop(1))
            }
            if (cur.size >= 4 && cur.first() == cur.last()) rings += cur
        }
        return rings
    }
}
