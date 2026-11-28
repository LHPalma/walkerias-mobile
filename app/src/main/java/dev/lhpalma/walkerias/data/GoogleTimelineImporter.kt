package dev.lhpalma.walkerias.data

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import androidx.room.withTransaction
import dev.lhpalma.walkerias.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.InputStreamReader
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/**
 * Importa o histórico exportado do Google Maps (Linha do tempo / Timeline).
 *
 * Formatos aceitos:
 *  - Android, export do aparelho (Configurações › Localização › Linha do tempo › Exportar):
 *    objeto com `semanticSegments` (trajetos, visitas, deslocamentos) e `rawSignals`
 *    (posições brutas, só dos últimos dias). Coordenadas como "-23.5°, -46.6°".
 *  - iPhone, export pelo app do Maps: lista de segmentos, coordenadas como "geo:-23.5,-46.6".
 *  - Takeout antigo (Records.json): `locations` com latitudeE7/longitudeE7.
 *
 * O formato não é documentado pelo Google, então a leitura é tolerante: campos ausentes
 * ou desconhecidos são ignorados. Lê o arquivo em fluxo (JsonReader) para não carregar
 * os ~25 MB de uma vez na memória.
 */
object GoogleTimelineImporter {

    data class Result(
        val points: Int,
        val days: Int,
        val skippedDays: Int,
        val firstDay: LocalDate?,
        val lastDay: LocalDate?,
    )

    /** Pontos sem precisão informada (trajetos do Timeline) ganham este valor. */
    private const val DEFAULT_ACCURACY = 20f

    /** Deslocamentos e visitas lidos do arquivo, além dos pontos. */
    private class Extras {
        val segments = ArrayList<ActivitySegment>(16_000)
        val visits = ArrayList<Visit>(16_000)
    }

    suspend fun import(context: Context, uri: Uri): Result {
        val input = context.contentResolver.openInputStream(uri)
            ?: error("Não foi possível abrir o arquivo.")
        return import(input, context.app.database)
    }

    /** Lê o export de [input] (fecha o stream) e grava em [db]. Separado para os testes. */
    suspend fun import(input: InputStream, db: TrackDatabase): Result = withContext(Dispatchers.IO) {
        val raw = ArrayList<TrackPoint>(64_000)
        val extras = Extras()
        input.use { stream ->
            JsonReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                reader.isLenient = true
                when (reader.peek()) {
                    JsonToken.BEGIN_OBJECT -> readRoot(reader, raw, extras)
                    JsonToken.BEGIN_ARRAY -> readSegmentArray(reader, raw, extras)
                    else -> error("Arquivo não parece ser um export do Google Maps.")
                }
            }
        }
        if (raw.isEmpty()) error("Nenhum ponto encontrado no arquivo.")

        val dao = db.trackDao()
        // Dias que o próprio app já gravou ficam com a gravação do app (mais detalhada).
        val appDays = dao.daysWithSource(PointSource.APP).toSet()
        val points = raw
            .filter { it.day !in appDays }
            .sortedBy { it.timestamp }
            .distinctBy { it.timestamp }
        val skipped = raw.map { it.day }.toSet().count { it in appDays }

        val timeline = db.timelineDao()
        db.withTransaction {
            dao.deleteBySource(PointSource.GOOGLE)
            points.chunked(2_000).forEach { dao.insertAll(it) }
            timeline.deleteSegmentsBySource(PointSource.GOOGLE)
            timeline.deleteVisitsBySource(PointSource.GOOGLE)
            extras.segments.filter { it.day !in appDays }.chunked(2_000).forEach { timeline.insertSegments(it) }
            extras.visits.filter { it.day !in appDays }.chunked(2_000).forEach { timeline.insertVisits(it) }
        }
        val days = points.map { it.day }.toSortedSet()
        Result(
            points = points.size,
            days = days.size,
            skippedDays = skipped,
            firstDay = days.firstOrNull()?.let(LocalDate::ofEpochDay),
            lastDay = days.lastOrNull()?.let(LocalDate::ofEpochDay),
        )
    }

    // ---- Leitura ---------------------------------------------------------------------

    private fun readRoot(r: JsonReader, out: MutableList<TrackPoint>, extras: Extras) {
        r.beginObject()
        while (r.hasNext()) {
            when (r.nextName()) {
                "semanticSegments" -> readSegmentArray(r, out, extras)
                "rawSignals" -> readArrayOfObjects(r) { addRawSignal(it, out) }
                "locations" -> readArrayOfObjects(r) { addTakeoutRecord(it, out) }
                else -> r.skipValue()
            }
        }
        r.endObject()
    }

    private fun readSegmentArray(r: JsonReader, out: MutableList<TrackPoint>, extras: Extras) =
        readArrayOfObjects(r) { addSegment(it, out, extras) }

    private inline fun readArrayOfObjects(r: JsonReader, onItem: (Map<String, Any?>) -> Unit) {
        r.beginArray()
        while (r.hasNext()) {
            @Suppress("UNCHECKED_CAST")
            val item = readValue(r) as? Map<String, Any?>
            if (item != null) onItem(item)
        }
        r.endArray()
    }

    /** Lê qualquer valor JSON como Map / List / String / Double / Boolean / null. */
    private fun readValue(r: JsonReader): Any? = when (r.peek()) {
        JsonToken.BEGIN_OBJECT -> {
            val map = HashMap<String, Any?>()
            r.beginObject()
            while (r.hasNext()) map[r.nextName()] = readValue(r)
            r.endObject()
            map
        }
        JsonToken.BEGIN_ARRAY -> {
            val list = ArrayList<Any?>()
            r.beginArray()
            while (r.hasNext()) list += readValue(r)
            r.endArray()
            list
        }
        JsonToken.STRING -> r.nextString()
        JsonToken.NUMBER -> r.nextDouble()
        JsonToken.BOOLEAN -> r.nextBoolean()
        JsonToken.NULL -> { r.nextNull(); null }
        else -> { r.skipValue(); null }
    }

    // ---- Conversão -------------------------------------------------------------------

    private fun addSegment(seg: Map<String, Any?>, out: MutableList<TrackPoint>, extras: Extras) {
        val start = seg.str("startTime")?.let(::parseTime)
        val end = seg.str("endTime")?.let(::parseTime)

        // Trajeto: lista de pontos com horário (Android) ou deslocamento em minutos (iPhone).
        (seg["timelinePath"] as? List<*>)?.forEach { p ->
            val m = p as? Map<*, *> ?: return@forEach
            val ll = (m["point"] as? String)?.let(::parseLatLng) ?: return@forEach
            val t = (m["time"] as? String)?.let(::parseTime)
                ?: run {
                    val offsetMin = (m["durationMinutesOffsetFromStartTime"] as? String)?.toLongOrNull()
                    if (start != null && offsetMin != null) start.plusMinutes(offsetMin) else null
                }
                ?: return@forEach
            out += point(ll, t, DEFAULT_ACCURACY, null)
        }

        // Visita: o lugar onde você ficou parado. Pontos no início, meio e fim, para que
        // a parada seja reconhecida (o app considera parada +10 min num raio de 80 m).
        (seg["visit"] as? Map<*, *>)?.let { visit ->
            val cand = visit["topCandidate"] as? Map<*, *>
            val loc = cand?.get("placeLocation")
            val ll = when (loc) {
                is Map<*, *> -> (loc["latLng"] as? String)?.let(::parseLatLng)
                is String -> parseLatLng(loc)
                else -> null
            } ?: return@let
            if (start != null && end != null) {
                val mid = start.plusSeconds((end.toEpochSecond() - start.toEpochSecond()) / 2)
                listOf(start, mid, end).forEach { out += point(ll, it, 10f, 0f) }
                extras.visits += Visit(
                    startMillis = start.toInstant().toEpochMilli(),
                    endMillis = end.toInstant().toEpochMilli(),
                    day = start.toLocalDate().toEpochDay(),
                    lat = ll.first, lon = ll.second,
                    semanticType = cand?.get("semanticType") as? String,
                    placeId = cand?.get("placeId") as? String,
                )
            }
        }

        // Deslocamento: ponto de partida e de chegada.
        (seg["activity"] as? Map<*, *>)?.let { act ->
            val a = act.latLngField("start")
            val b = act.latLngField("end")
            if (a != null && start != null) out += point(a, start, DEFAULT_ACCURACY, null)
            if (b != null && end != null) out += point(b, end, DEFAULT_ACCURACY, null)
            // O export do iPhone grava números como texto ("1234.5").
            val meters = act["distanceMeters"].let { it as? Double ?: (it as? String)?.toDoubleOrNull() }
            if (start != null && end != null && meters != null) {
                // Android: "IN_BUS"; iPhone: "in bus".
                val type = ((act["topCandidate"] as? Map<*, *>)?.get("type") as? String)
                    ?.trim()?.uppercase()?.replace(' ', '_')
                extras.segments += ActivitySegment(
                    startMillis = start.toInstant().toEpochMilli(),
                    endMillis = end.toInstant().toEpochMilli(),
                    day = start.toLocalDate().toEpochDay(),
                    distanceMeters = meters,
                    mode = type ?: "UNKNOWN",
                )
            }
        }
    }

    private fun addRawSignal(sig: Map<String, Any?>, out: MutableList<TrackPoint>) {
        val pos = sig["position"] as? Map<*, *> ?: return
        val ll = (pos["LatLng"] as? String ?: pos["latLng"] as? String)?.let(::parseLatLng) ?: return
        val t = (pos["timestamp"] as? String)?.let(::parseTime) ?: return
        val acc = (pos["accuracyMeters"] as? Double)?.toFloat() ?: DEFAULT_ACCURACY
        val speed = (pos["speedMetersPerSecond"] as? Double)?.toFloat()
        out += point(ll, t, acc, speed)
    }

    private fun addTakeoutRecord(rec: Map<String, Any?>, out: MutableList<TrackPoint>) {
        val lat = (rec["latitudeE7"] as? Double)?.div(1e7) ?: return
        val lon = (rec["longitudeE7"] as? Double)?.div(1e7) ?: return
        val t = (rec["timestamp"] as? String)?.let(::parseTime)
            ?: (rec["timestampMs"] as? String)?.toLongOrNull()?.let {
                Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toOffsetDateTime()
            }
            ?: return
        val acc = (rec["accuracy"] as? Double)?.toFloat() ?: DEFAULT_ACCURACY
        out += point(lat to lon, t, acc, null)
    }

    private fun point(ll: Pair<Double, Double>, t: OffsetDateTime, acc: Float, speed: Float?) = TrackPoint(
        timestamp = t.toInstant().toEpochMilli(),
        // O dia é o do fuso em que o ponto foi gravado (o mesmo que o Google mostra).
        day = t.toLocalDate().toEpochDay(),
        lat = ll.first,
        lon = ll.second,
        accuracy = acc,
        speed = speed,
        source = PointSource.GOOGLE,
    )

    /** "-23.5612345°, -46.6551234°" ou "geo:-23.56,-46.65". */
    private fun parseLatLng(s: String): Pair<Double, Double>? {
        val parts = s.removePrefix("geo:").replace("°", "").split(",")
        if (parts.size != 2) return null
        val lat = parts[0].trim().toDoubleOrNull() ?: return null
        val lon = parts[1].trim().toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return lat to lon
    }

    private fun parseTime(s: String): OffsetDateTime? = runCatching { OffsetDateTime.parse(s) }.getOrNull()
        ?: runCatching { Instant.parse(s).atZone(ZoneId.systemDefault()).toOffsetDateTime() }.getOrNull()

    private fun Map<String, Any?>.str(key: String) = this[key] as? String

    private fun Map<*, *>.latLngField(key: String): Pair<Double, Double>? = when (val v = this[key]) {
        is Map<*, *> -> (v["latLng"] as? String)?.let(::parseLatLng)
        is String -> parseLatLng(v)
        else -> null
    }
}
