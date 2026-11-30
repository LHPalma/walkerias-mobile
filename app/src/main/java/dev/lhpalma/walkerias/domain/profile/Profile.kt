package dev.lhpalma.walkerias.domain.profile

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.rail.Rail
import dev.lhpalma.walkerias.domain.rail.RailNetwork
import dev.lhpalma.walkerias.domain.regions.Geo
import java.time.Instant
import java.time.ZoneId

/**
 * O que um dia rende para o perfil e que não fica guardado em outro lugar: quanto andou a pé,
 * horários curiosos e o que as viagens de trilho tiveram de especial.
 */
data class DayFacts(
    val day: Long,
    /** Metros a pé (andando ou correndo) nos trechos do dia. */
    val walkM: Double,
    /** Saiu andando entre 4h e 6h. */
    val earlyWalk: Boolean,
    /** Andou entre meia-noite e 4h. */
    val nightWalk: Boolean,
    /** Uma caminhada de 3 km ou mais que terminou perto de onde começou. */
    val loopWalk: Boolean,
    /** Trocou de linha numa viagem de trem/metrô. */
    val railTransfer: Boolean,
    /** Foi de um terminal ao outro da mesma linha numa viagem. */
    val railEndToEnd: Boolean,
    /** Estações da viagem de trilho mais longa do dia. */
    val railMaxStations: Int,
)

object DayFactsCalc {
    val WALK_MODES = setOf(Modes.WALKING, Modes.RUNNING, "ON_FOOT")
    /** Caminhada curta demais não conta para os horários (ir até a padaria às 3h não é passeio). */
    const val MIN_TIMED_WALK_M = 300.0
    const val LOOP_MIN_M = 3_000.0
    const val LOOP_CLOSE_M = 150.0

    fun of(day: Long, points: List<TrackPoint>, segments: List<ActivitySegment>, net: RailNetwork?, zone: ZoneId = ZoneId.systemDefault()): DayFacts {
        val walks = segments.filter { it.mode in WALK_MODES }
        fun hour(t: Long) = Instant.ofEpochMilli(t).atZone(zone).hour
        val timed = walks.filter { it.distanceMeters >= MIN_TIMED_WALK_M }
        val sorted = points.sortedBy { it.timestamp }
        val loop = walks.any { w ->
            if (w.distanceMeters < LOOP_MIN_M) return@any false
            val inside = sorted.filter { it.timestamp in w.startMillis..w.endMillis && it.accuracy <= 60f }
            val a = inside.firstOrNull() ?: return@any false
            val b = inside.last()
            Geo.distM(a.lat, a.lon, b.lat, b.lon) <= LOOP_CLOSE_M
        }
        val trips = if (net == null || points.isEmpty()) emptyList() else Rail.trips(net, points, segments)
        val endToEnd = trips.any { t -> net!!.lines.any { l -> l.hops.isNotEmpty() && l.hops.indices.all { (l.id to it) in t.hops } } }
        return DayFacts(
            day = day,
            walkM = walks.sumOf { it.distanceMeters },
            earlyWalk = timed.any { hour(it.startMillis) in 4..5 },
            nightWalk = timed.any { hour(it.startMillis) in 0..3 },
            loopWalk = loop,
            railTransfer = trips.any { it.transfers.isNotEmpty() },
            railEndToEnd = endToEnd,
            railMaxStations = trips.maxOfOrNull { (it.passed + it.transfers + it.board + it.alight).size } ?: 0,
        )
    }
}

object Streaks {
    /** (sequência atual, melhor sequência) de dias seguidos. A atual vale até o fim de hoje. */
    fun of(days: Collection<Long>, today: Long): Pair<Int, Int> {
        val set = days.toSortedSet()
        var best = 0; var run = 0; var prev = Long.MIN_VALUE
        for (d in set) {
            run = if (d == prev + 1) run + 1 else 1
            best = maxOf(best, run); prev = d
        }
        val end = when { today in set -> today; (today - 1) in set -> today - 1; else -> return 0 to best }
        var cur = 0; var d = end
        while (d in set) { cur++; d-- }
        return cur to best
    }
}

enum class AchievementCategory(val label: String) {
    WALK("CAMINHADA"), STREAK("SEQUENCIA"), DISTRICT("BAIRROS"), STREET("RUAS"),
    RAIL("LINHAS"), BUS("ONIBUS"), SPOT("ACHADOS"), FOG("NEVOA"), SECRET("SEGREDOS"),
}

/** Placar de progresso: quanto tem e quanto precisa. */
data class Count(val have: Int, val of: Int) {
    val complete get() = of > 0 && have >= of
    companion object { val NONE = Count(0, 0) }
}

/** Tudo que as conquistas olham, juntado das coleções. */
data class ProfileInput(
    val walkKmTotal: Double = 0.0,
    val walkKmBestDay: Double = 0.0,
    val daysTotal: Int = 0,
    val streakBest: Int = 0,
    val districtsVisited: Int = 0,
    /** Cidade com mais bairros visitados: (visitados, total). */
    val city: Count = Count.NONE,
    /** Bairro visitado com mais vizinhos visitados: (vizinhos visitados, vizinhos). */
    val neighbors: Count = Count.NONE,
    val streetsDiscovered: Int = 0,
    val longestStreetM: Double = 0.0,
    val bestDistrictStreetsPct: Int = 0,
    val railStations: Int = 0,
    val railTransfer: Boolean = false,
    val railEndToEnd: Boolean = false,
    /** Linha com mais estações tocadas: (tocadas, total). */
    val bestLine: Count = Count.NONE,
    /** Linhas de metrô com algum trecho andado. */
    val subwayLines: Count = Count.NONE,
    /** Pontos de ônibus coletados andando de ônibus (sem contar check-in). */
    val busRideStops: Int = 0,
    /** Pontos de ônibus coletados, check-in incluído. */
    val busStops: Int = 0,
    /** Linhas de ônibus com algum trecho andado. */
    val busLines: Int = 0,
    val spots: Int = 0,
    val viewpoints: Int = 0,
    val museums: Int = 0,
    val fogKm2: Double = 0.0,
    val earlyWalk: Boolean = false,
    val nightWalk: Boolean = false,
    val loopWalk: Boolean = false,
)

data class Achievement(
    val id: String,
    val category: AchievementCategory,
    val name: String,
    val desc: String,
    /** Segredo: até desbloquear, mostra só [hint]. */
    val hint: String? = null,
)

data class AchievementState(val achievement: Achievement, val done: Boolean, val fraction: Float, val progress: String) {
    val secret get() = achievement.hint != null && !done
}

object Achievements {
    private class Rule(val a: Achievement, val eval: (ProfileInput) -> Triple<Double, Double, String>)

    private fun num(v: Double) = if (v == Math.floor(v) && v < 10_000) v.toLong().toString() else "%.1f".format(java.util.Locale("pt", "BR"), v)
    private fun thousands(v: Int) = "%,d".format(java.util.Locale("pt", "BR"), v)
    private fun count(have: Double, goal: Double, unit: String = "") =
        Triple(have, goal, "${num(minOf(have, goal))} / ${if (goal >= 1000) thousands(goal.toInt()) else num(goal)}$unit")
    private fun flag(b: Boolean, missing: String = "falta") = Triple(if (b) 1.0 else 0.0, 1.0, if (b) "feito" else missing)
    private fun best(c: Count, label: String = "melhor") =
        if (c.of == 0) Triple(0.0, 1.0, "—") else Triple(c.have.toDouble(), c.of.toDouble(), "$label: ${c.have} / ${c.of}")

    private fun a(id: String, cat: AchievementCategory, name: String, desc: String, hint: String? = null, eval: (ProfileInput) -> Triple<Double, Double, String>) =
        Rule(Achievement(id, cat, name, desc, hint), eval)

    private val W = AchievementCategory.WALK
    private val S = AchievementCategory.STREAK
    private val D = AchievementCategory.DISTRICT
    private val R = AchievementCategory.STREET
    private val L = AchievementCategory.RAIL
    private val B = AchievementCategory.BUS
    private val H = AchievementCategory.SPOT
    private val F = AchievementCategory.FOG
    private val X = AchievementCategory.SECRET

    private val RULES = listOf(
        a("walk_1", W, "Primeiros passos", "Grave 1 km a pé.") { count(it.walkKmTotal, 1.0, " km") },
        a("walk_day_10", W, "Dez mil", "Ande 10 km a pé num dia só.") { count(it.walkKmBestDay, 10.0, " km") },
        a("walk_42", W, "Maratona acumulada", "Some 42 km a pé.") { count(it.walkKmTotal, 42.0, " km") },
        a("walk_100", W, "Centenário", "Some 100 km a pé.") { count(it.walkKmTotal, 100.0, " km") },
        a("walk_1000", W, "Mil quilômetros", "Some 1.000 km a pé.") { count(it.walkKmTotal, 1000.0) },

        a("streak_7", S, "Semana cheia", "Grave 7 dias seguidos.") { count(it.streakBest.toDouble(), 7.0, " dias") },
        a("streak_30", S, "Mês de rua", "Grave 30 dias seguidos.") { count(it.streakBest.toDouble(), 30.0, " dias") },
        a("days_365", S, "Um ano de Walkerias", "Grave em 365 dias diferentes.") { count(it.daysTotal.toDouble(), 365.0) },

        a("district_1", D, "Desbravador", "Visite um bairro (parada de 10 min ou 2% liberado a pé).") { count(it.districtsVisited.toDouble(), 1.0) },
        a("district_neighbors", D, "Vizinho de todos", "Visite todos os bairros que fazem divisa com um bairro que você já visitou.") {
            if (it.neighbors.of < 2) Triple(0.0, 1.0, "—") else Triple(it.neighbors.have.toDouble(), it.neighbors.of.toDouble(), "${it.neighbors.have} / ${it.neighbors.of}")
        },
        a("district_10", D, "Dez bairros", "Visite 10 bairros.") { count(it.districtsVisited.toDouble(), 10.0) },
        a("city_half", D, "Meia cidade", "Visite metade dos bairros de uma cidade.") {
            if (it.city.of == 0) Triple(0.0, 1.0, "—") else count(it.city.have.toDouble(), Math.ceil(it.city.of / 2.0))
        },
        a("city_all", D, "Cidade inteira", "Visite todos os bairros de uma cidade.") {
            if (it.city.of == 0) Triple(0.0, 1.0, "—") else count(it.city.have.toDouble(), it.city.of.toDouble())
        },

        a("street_1", R, "Primeira rua", "Descubra uma rua (90% andada).") { count(it.streetsDiscovered.toDouble(), 1.0) },
        a("street_100", R, "Cem ruas", "Descubra 100 ruas.") { count(it.streetsDiscovered.toDouble(), 100.0) },
        a("street_long", R, "Avenida inteira", "Descubra uma rua com mais de 2 km.") {
            Triple(it.longestStreetM, 2000.0, "melhor: ${num(Math.round(it.longestStreetM / 100.0) / 10.0)} km")
        },
        a("street_district", R, "Bairro varrido", "Descubra todas as ruas de um bairro.") {
            Triple(it.bestDistrictStreetsPct.toDouble(), 100.0, "melhor: ${it.bestDistrictStreetsPct}%")
        },

        a("rail_1", L, "Embarque", "Faça a primeira viagem de trem ou metrô.") { flag(it.railStations > 0) },
        a("rail_transfer", L, "Baldeação", "Troque de linha numa viagem.") { flag(it.railTransfer) },
        a("rail_end_to_end", L, "Ponta a ponta", "Vá de um terminal ao outro da mesma linha.") { flag(it.railEndToEnd) },
        a("rail_line", L, "Linha completa", "Passe por todas as estações de uma linha.") { best(it.bestLine) },
        a("rail_subway_all", L, "Todas as cores", "Ande em todas as linhas do metrô.") {
            if (it.subwayLines.of == 0) Triple(0.0, 1.0, "—") else count(it.subwayLines.have.toDouble(), it.subwayLines.of.toDouble())
        },

        a("bus_1", B, "Próxima parada", "Colete um ponto andando de ônibus.") { flag(it.busRideStops > 0) },
        a("bus_stops_100", B, "Cem pontos", "Colete 100 pontos de ônibus.") { count(it.busStops.toDouble(), 100.0) },
        a("bus_lines_10", B, "Dez linhas", "Ande em 10 linhas de ônibus diferentes.") { count(it.busLines.toDouble(), 10.0) },

        a("spot_1", H, "Primeiro achado", "Faça check-in num hotspot.") { count(it.spots.toDouble(), 1.0) },
        a("spot_25", H, "Colecionador", "Faça check-in em 25 lugares diferentes.") { count(it.spots.toDouble(), 25.0) },
        a("spot_viewpoints", H, "Vista do alto", "Faça check-in em 5 mirantes.") { count(it.viewpoints.toDouble(), 5.0) },
        a("spot_museums", H, "Museu a museu", "Faça check-in em 10 museus.") { count(it.museums.toDouble(), 10.0) },

        a("fog_1", F, "Céu aberto", "Libere 1 km² de névoa.") { count(it.fogKm2, 1.0, " km²") },
        a("fog_10", F, "Dez quilômetros quadrados", "Libere 10 km² de névoa.") { count(it.fogKm2, 10.0, " km²") },

        a("secret_early", X, "Madrugador", "Saia andando entre 4h e 6h.", hint = "Quem sai antes do sol vê outra cidade.") { flag(it.earlyWalk, "segredo") },
        a("secret_night", X, "Notívago", "Ande pela cidade entre meia-noite e 4h.", hint = "Algumas ruas só contam quando a cidade dorme.") { flag(it.nightWalk, "segredo") },
        a("secret_loop", X, "Circuito", "Faça uma caminhada de 3 km ou mais que termina onde começou.", hint = "Às vezes o melhor caminho volta ao começo.") { flag(it.loopWalk, "segredo") },
    )

    val ALL: List<Achievement> = RULES.map { it.a }

    fun evaluate(input: ProfileInput): List<AchievementState> = RULES.map { r ->
        val (have, goal, text) = r.eval(input)
        val done = goal > 0 && have >= goal
        AchievementState(r.a, done, if (goal <= 0) 0f else (have / goal).toFloat().coerceIn(0f, 1f), text)
    }
}

/** Tudo que a aba PERFIL mostra. */
data class ProfileSummary(
    val input: ProfileInput,
    val achievements: List<AchievementState>,
    /** Conquista -> quando desbloqueou. */
    val unlocked: Map<String, Long>,
    val firstDay: Long?,
    val streakCurrent: Int,
    /** Dia mais andado a pé: (dia, km). */
    val bestDay: Pair<Long, Double>?,
    val railMaxStations: Int,
    val stationsTouched: Int,
    val stationsTotal: Int,
    val spotsTotal: Int,
) {
    val done get() = achievements.count { it.done }

    /** As desbloqueadas, da mais recente para a mais antiga. */
    val recent: List<AchievementState> get() = achievements.filter { it.done }
        .sortedWith(compareByDescending<AchievementState> { unlocked[it.achievement.id] ?: Long.MAX_VALUE }
            .thenByDescending { Achievements.ALL.indexOf(it.achievement) })

    companion object {
        val EMPTY = ProfileSummary(ProfileInput(), Achievements.evaluate(ProfileInput()), emptyMap(), null, 0, null, 0, 0, 0, 0)
    }
}
