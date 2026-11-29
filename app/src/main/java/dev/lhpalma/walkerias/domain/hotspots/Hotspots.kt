package dev.lhpalma.walkerias.domain.hotspots

import dev.lhpalma.walkerias.domain.regions.Geo
import java.time.Instant
import java.time.ZoneId
import kotlin.math.hypot

/** Tipo do lugar, como aparece no cartão. */
enum class HotspotKind(val label: String) {
    MUSEU("MUSEU"), GALERIA("GALERIA"), MIRANTE("MIRANTE"), ARTE("ARTE PÚBLICA"), MONUMENTO("MONUMENTO"),
    MEMORIAL("MEMORIAL"), TEATRO("TEATRO"), CULTURA("CENTRO CULTURAL"), BIBLIOTECA("BIBLIOTECA"),
    PLANETARIO("PLANETÁRIO"), TEMPLO("TEMPLO"), ESTADIO("ESTÁDIO"), PARQUE("PARQUE"), JARDIM("JARDIM"),
    HISTORICO("HISTÓRICO"), ATRACAO("ATRAÇÃO");

    companion object {
        fun of(s: String) = entries.firstOrNull { it.name == s } ?: ATRACAO
    }
}

/**
 * Ponto de check-in (como o City Hotspots do Watch Dogs), tirado do OpenStreetMap.
 * [radiusM] existe para áreas (parque, estádio): vale fazer check-in em qualquer lugar dela.
 * [wikidata]/[wikipedia] ficam guardados para o texto do lugar, que vem depois.
 */
data class Hotspot(
    val id: String,
    val name: String,
    val kind: HotspotKind,
    val lat: Double,
    val lon: Double,
    val radiusM: Int? = null,
    val wikidata: String? = null,
    val wikipedia: String? = null,
) {
    /** Com Wikidata é um lugar "de cartão-postal"; sem, é um achado (estátua, grafite, placa). */
    val major get() = wikidata != null
}

object HotspotRules {
    /** Distância máxima até o ponto para o check-in valer. */
    const val CHECKIN_RADIUS_M = 60.0
    /** GPS pior que isso não serve para check-in. */
    const val MAX_ACCURACY_M = 60f

    fun distM(h: Hotspot, lat: Double, lon: Double) =
        hypot((lat - h.lat) * Geo.M_PER_DEG_LAT, (lon - h.lon) * Geo.M_PER_DEG_LON)

    /** Até onde vale: o raio padrão, ou a área do lugar com folga. */
    fun reachM(h: Hotspot) = maxOf(CHECKIN_RADIUS_M, (h.radiusM ?: 0) + 40.0)

    fun inRange(h: Hotspot, lat: Double, lon: Double) = distM(h, lat, lon) <= reachM(h)

    /** Um check-in por lugar por dia. */
    fun sameDay(a: Long, b: Long, zone: ZoneId = ZoneId.systemDefault()) =
        Instant.ofEpochMilli(a).atZone(zone).toLocalDate() == Instant.ofEpochMilli(b).atZone(zone).toLocalDate()
}

/** Resultado de tentar um check-in. */
sealed interface CheckInResult {
    data object Done : CheckInResult
    data object AlreadyToday : CheckInResult
    data class TooFar(val distM: Int, val reachM: Int) : CheckInResult
    data class BadFix(val accuracyM: Int) : CheckInResult
    data object NoLocation : CheckInResult
    data object NoPermission : CheckInResult
}

object CheckIn {
    /** Decide o check-in a partir da posição atual e do último check-in no lugar. */
    fun decide(h: Hotspot, lat: Double, lon: Double, accuracy: Float, now: Long, lastMillis: Long?): CheckInResult = when {
        accuracy > HotspotRules.MAX_ACCURACY_M -> CheckInResult.BadFix(accuracy.toInt())
        !HotspotRules.inRange(h, lat, lon) -> CheckInResult.TooFar(HotspotRules.distM(h, lat, lon).toInt(), HotspotRules.reachM(h).toInt())
        lastMillis != null && HotspotRules.sameDay(lastMillis, now) -> CheckInResult.AlreadyToday
        else -> CheckInResult.Done
    }
}

/** Um hotspot com o bairro e os check-ins. */
data class HotspotView(val hotspot: Hotspot, val district: Long, val checkIns: Int, val lastMillis: Long?) {
    val checked get() = checkIns > 0
}

/** Placar: lugares com check-in sobre o total da cidade, e o total de check-ins. */
data class HotspotsSummary(val views: List<HotspotView>, val visitedPlaces: Int, val total: Int, val checkIns: Int) {
    companion object {
        val EMPTY = HotspotsSummary(emptyList(), 0, 0, 0)

        fun of(points: List<Hotspot>, districtOf: (Hotspot) -> Long, checkIns: Map<String, Pair<Int, Long>>): HotspotsSummary {
            val views = points.map { h -> checkIns[h.id].let { c -> HotspotView(h, districtOf(h), c?.first ?: 0, c?.second) } }
            return HotspotsSummary(views, views.count { it.checked }, views.size, views.sumOf { it.checkIns })
        }
    }
}
