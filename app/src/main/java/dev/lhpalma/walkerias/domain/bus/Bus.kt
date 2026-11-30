package dev.lhpalma.walkerias.domain.bus

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.regions.Geo
import kotlin.math.floor

/** Ponto de ônibus. */
class BusStop(val id: String, val name: String, val lat: Double, val lon: Double)

/**
 * Viagem-padrão de uma linha (linha + sentido): a sequência de pontos e o desenho do caminho.
 * [k] diz, para cada ponto da sequência, em que pedaço do desenho ele fica (vértice inicial).
 */
class BusPattern(
    val id: String,
    /** Código da linha, como no letreiro (ex.: 875A-10). */
    val code: String,
    val name: String,
    val headsign: String,
    val color: String,
    /** Índices em [BusNetwork.stops]. */
    val stops: IntArray,
    val k: IntArray,
    val lat: DoubleArray,
    val lon: DoubleArray,
    /**
     * Linha incompleta no OpenStreetMap (caminho com buraco, pontos fora do caminho ou poucos
     * pontos): o desenho é só a ligação dos pontos em ordem. Não entra no reconhecimento
     * automático; aparece na busca, com aviso, para você associar a viagem.
     */
    val incomplete: Boolean = false,
) {
    val hops get() = stops.size - 1

    /** Desenho entre o ponto [from] e o ponto [to] da sequência (posições, não índices de ponto). */
    fun slice(net: BusNetwork, from: Int, to: Int): Pair<DoubleArray, DoubleArray> {
        val a = net.stops[stops[from]]; val b = net.stops[stops[to]]
        val la = ArrayList<Double>(); val lo = ArrayList<Double>()
        la += a.lat; lo += a.lon
        for (v in (k[from] + 1)..k[to]) { la += lat[v]; lo += lon[v] }
        la += b.lat; lo += b.lon
        return la.toDoubleArray() to lo.toDoubleArray()
    }
}

/**
 * Pontos e linhas de ônibus, com índice espacial dos pontos. Pode juntar várias cidades: o
 * pacote com linhas (GTFS) mais pontos soltos de outras cidades ([credits] diz de onde vieram).
 */
class BusNetwork(
    val city: String,
    val source: String,
    val built: String,
    val stops: List<BusStop>,
    val patterns: List<BusPattern>,
    val credits: List<String> = emptyList(),
) {
    val stopIndex: Map<String, Int> = stops.withIndex().associate { it.value.id to it.index }
    val patternIndex: Map<String, Int> = patterns.withIndex().associate { it.value.id to it.index }

    /** Ponto -> (viagem-padrão, posição na sequência). Um ponto pode aparecer duas vezes numa linha em laço. */
    val byStop: Array<List<Pair<Int, Int>>> = run {
        val out = Array(stops.size) { ArrayList<Pair<Int, Int>>(2) }
        patterns.forEachIndexed { p, pat -> pat.stops.forEachIndexed { pos, s -> out[s] += p to pos } }
        @Suppress("UNCHECKED_CAST")
        out as Array<List<Pair<Int, Int>>>
    }

    private val cellLat = CELL_M / Geo.M_PER_DEG_LAT
    private val cellLon = CELL_M / Geo.M_PER_DEG_LON
    private fun key(r: Int, c: Int) = (r.toLong() shl 32) or (c.toLong() and 0xffffffffL)
    private val grid: Map<Long, IntArray> = stops.indices.groupBy { i ->
        key(floor(stops[i].lat / cellLat).toInt(), floor(stops[i].lon / cellLon).toInt())
    }.mapValues { it.value.toIntArray() }

    /** Pontos a até [radiusM], do mais perto para o mais longe: (índice, distância). */
    fun near(lat: Double, lon: Double, radiusM: Double): List<Pair<Int, Double>> {
        val r0 = floor(lat / cellLat).toInt(); val c0 = floor(lon / cellLon).toInt()
        val n = kotlin.math.ceil(radiusM / CELL_M).toInt()
        val out = ArrayList<Pair<Int, Double>>()
        for (dr in -n..n) for (dc in -n..n) {
            val ids = grid[key(r0 + dr, c0 + dc)] ?: continue
            for (i in ids) {
                val d = Geo.distM(lat, lon, stops[i].lat, stops[i].lon)
                if (d <= radiusM) out += i to d
            }
        }
        return out.sortedBy { it.second }
    }

    fun nearest(lat: Double, lon: Double, maxM: Double) = near(lat, lon, maxM).firstOrNull()

    /** Viagens-padrão agrupadas pelo código da linha (os dois sentidos juntos). */
    val lines: Map<String, List<Int>> by lazy { patterns.indices.groupBy { patterns[it].code } }

    /** Ponto sem nenhuma linha completa conhecida (veio do OpenStreetMap, sem GTFS). */
    fun bare(stop: Int) = byStop[stop].none { !patterns[it.first].incomplete }

    companion object {
        const val CELL_M = 150.0
        /** Ponto de outra fonte a menos disso de um que já existe é o mesmo ponto. */
        const val SAME_STOP_M = 15.0

        /**
         * Junta ao pacote [base] os ônibus de outras cidades ([extras]: crédito e rede, com
         * pontos e, se houver, linhas), sem repetir ponto que já existe: ponto a menos de
         * [SAME_STOP_M] de outro vira o mesmo ponto, também nas linhas. As linhas do pacote
         * continuam com os mesmos índices.
         */
        fun merge(base: BusNetwork?, extras: List<Pair<String, BusNetwork>>): BusNetwork? {
            if (extras.isEmpty()) return base
            val stops = ArrayList(base?.stops.orEmpty())
            val patterns = ArrayList(base?.patterns.orEmpty())
            val cellLat = SAME_STOP_M / Geo.M_PER_DEG_LAT; val cellLon = SAME_STOP_M / Geo.M_PER_DEG_LON
            fun key(r: Long, c: Long) = r * 1_000_003L + c
            val grid = HashMap<Long, MutableList<Int>>()
            fun add(i: Int) { val s = stops[i]; grid.getOrPut(key(floor(s.lat / cellLat).toLong(), floor(s.lon / cellLon).toLong())) { ArrayList(1) } += i }
            stops.indices.forEach(::add)
            val ids = HashMap<String, Int>(); stops.forEachIndexed { i, s -> ids[s.id] = i }
            fun same(s: BusStop): Int? {
                ids[s.id]?.let { return it }
                val r = floor(s.lat / cellLat).toLong(); val c = floor(s.lon / cellLon).toLong()
                var best: Int? = null; var bd = SAME_STOP_M
                for (dr in -1L..1L) for (dc in -1L..1L) for (i in grid[key(r + dr, c + dc)].orEmpty()) {
                    val d = Geo.distM(stops[i].lat, stops[i].lon, s.lat, s.lon)
                    if (d <= bd) { bd = d; best = i }
                }
                return best
            }
            for ((_, net) in extras) {
                val map = IntArray(net.stops.size)
                net.stops.forEachIndexed { j, s ->
                    map[j] = same(s) ?: run { stops += s; ids[s.id] = stops.size - 1; add(stops.size - 1); stops.size - 1 }
                }
                for (p in net.patterns) {
                    if (patterns.any { it.id == p.id }) continue
                    // linha que o pacote (GTFS) já tem, cadastrada também no OSM: fica a do pacote
                    if (base?.lines?.containsKey(p.code) == true) continue
                    patterns += BusPattern(p.id, p.code, p.name, p.headsign, p.color, IntArray(p.stops.size) { map[p.stops[it]] }, p.k, p.lat, p.lon, p.incomplete)
                }
            }
            return BusNetwork(
                base?.city ?: extras.first().second.city, base?.source.orEmpty(), base?.built.orEmpty(), stops, patterns,
                base?.credits.orEmpty() + extras.map { it.first },
            )
        }
    }
}

/** Uma linha que bate com o trecho: viagem-padrão, posições de embarque e desembarque, quanto bate. */
data class BusCandidate(val pattern: Int, val from: Int, val to: Int, val match: Double)

/** Um trecho de veículo que pode ter sido de ônibus. */
data class BusTrip(
    val day: Long,
    val startMillis: Long,
    val endMillis: Long,
    val distanceM: Double,
    val mode: String,
    /** Pontos mais perto do começo e do fim (para "outro ônibus"); null = nenhum perto. */
    val board: Int?,
    val alight: Int?,
    /** Melhores linhas, da que mais bate para a que menos bate (uma por código de linha); vazia em cidade sem dados de linha. */
    val candidates: List<BusCandidate>,
    /** Andou a pé logo antes e logo depois (o normal de quem pega ônibus). */
    val walkAround: Boolean,
    /** Distância do começo e do fim do trecho até os pontos da melhor linha. */
    val endpointsM: Double,
    /** Começo e fim do trecho (para procurar a linha depois). */
    val startLat: Double = 0.0,
    val startLon: Double = 0.0,
    val endLat: Double = 0.0,
    val endLon: Double = 0.0,
)

/** O que fazer com uma viagem. */
sealed interface BusResolution {
    /** Conta na coleção como viagem dessa viagem-padrão, de [from] até [to]. */
    data class Ride(val candidate: BusCandidate, val auto: Boolean) : BusResolution
    /** "Outro ônibus": só embarque e desembarque (o que tiver ponto perto). */
    data class Other(val board: Int?, val alight: Int?) : BusResolution
    data object Car : BusResolution
    data object Pending : BusResolution
}

/**
 * Resposta guardada para uma viagem: viagem-padrão (com posições), "other" ou "car". Em
 * "other", [label] é o nome da linha que você digitou (ex.: "454 EMTU"), se digitou.
 */
data class BusChoice(val choice: String, val from: Int = -1, val to: Int = -1, val label: String? = null) {
    companion object {
        const val OTHER = "other"
        const val CAR = "car"
    }
}

object Bus {
    /** Até onde do começo/fim do trecho pode estar o ponto de embarque/desembarque. */
    const val STOP_RADIUS_M = 80.0
    /** Para contar sozinho, começo e fim precisam estar bem colados nos pontos. */
    const val AUTO_STOP_M = 60.0
    /** Ponto do GPS a até isso do desenho conta como "em cima da linha". */
    const val ON_ROUTE_M = 40.0
    /** Abaixo disso nem pergunta. */
    const val MIN_MATCH = 0.7
    /** Para contar sozinho num veículo genérico. */
    const val AUTO_MATCH = 0.9
    /** A melhor linha precisa ganhar da segunda por isso, senão pergunta qual foi. */
    const val CLEAR_WIN = 0.05
    /** Trechos entre pontos, no mínimo (um ponto só é passar ao lado). */
    const val MIN_HOPS = 2
    /** Ônibus corrigido à mão: procura os pontos das pontas até essa distância. */
    const val MANUAL_RADIUS_M = 400.0
    /** Sem dados de linha, só pergunta de trechos de veículo a partir disso. */
    const val BARE_MIN_M = 500.0
    /** Caminhada até [WALK_GAP_MS] antes/depois conta como "andou até o ponto". */
    const val WALK_GAP_MS = 5 * 60_000L
    const val MAX_CANDIDATES = 3

    val SURE_MODES = setOf(Modes.BUS)
    val MAYBE_MODES = setOf(Modes.VEHICLE)
    private val WALK_MODES = setOf(Modes.WALKING, Modes.RUNNING, "ON_FOOT")

    /**
     * Trechos do dia que podem ter sido de ônibus. Só olha ônibus (correção manual) e veículo
     * genérico; [skip] tira os trechos que já viraram viagem de trilho. Andar a pé nunca entra.
     */
    fun trips(net: BusNetwork, day: Long, points: List<TrackPoint>, segments: List<ActivitySegment>, skip: Set<Long> = emptySet()): List<BusTrip> {
        val sorted = points.sortedBy { it.timestamp }
        val segs = segments.sortedBy { it.startMillis }
        val out = ArrayList<BusTrip>()
        for (seg in segs) {
            if (seg.mode !in SURE_MODES && seg.mode !in MAYBE_MODES) continue
            if (seg.startMillis in skip) continue
            val inside = sorted.filter { it.timestamp in seg.startMillis..seg.endMillis && it.accuracy <= 60f }
            if (inside.size < 3) continue
            val before = sorted.lastOrNull { it.timestamp < seg.startMillis && seg.startMillis - it.timestamp <= 180_000 && it.accuracy <= 60f }
            val after = sorted.firstOrNull { it.timestamp > seg.endMillis && it.timestamp - seg.endMillis <= 180_000 && it.accuracy <= 60f }
            val starts = listOfNotNull(inside.first(), before)
            val ends = listOfNotNull(inside.last(), after)
            val manual = seg.mode in SURE_MODES
            val sLat = inside.first().lat; val sLon = inside.first().lon; val eLat = inside.last().lat; val eLon = inside.last().lon
            fun nearest(ps: List<TrackPoint>, r: Double) = ps.flatMap { p -> net.near(p.lat, p.lon, r) }.minByOrNull { it.second }
            val boardNear = starts.flatMap { p -> net.near(p.lat, p.lon, STOP_RADIUS_M) }.groupBy { it.first }.mapValues { e -> e.value.minOf { it.second } }
            val alightNear = ends.flatMap { p -> net.near(p.lat, p.lon, STOP_RADIUS_M) }.groupBy { it.first }.mapValues { e -> e.value.minOf { it.second } }
            // você disse que foi de ônibus: sempre vai para "a confirmar", mesmo longe de ponto conhecido
            fun manualTrip() {
                val b = nearest(starts, MANUAL_RADIUS_M); val a = nearest(ends, MANUAL_RADIUS_M)
                if (b == null && a == null) return
                out += BusTrip(
                    day = day, startMillis = seg.startMillis, endMillis = seg.endMillis, distanceM = seg.distanceMeters, mode = seg.mode,
                    board = b?.first, alight = a?.first?.takeIf { it != b?.first }, candidates = emptyList(), walkAround = false,
                    endpointsM = listOfNotNull(b?.second, a?.second).average(),
                    startLat = sLat, startLon = sLon, endLat = eLat, endLon = eLon,
                )
            }
            if (boardNear.isEmpty() || alightNear.isEmpty()) { if (manual) manualTrip(); continue }

            // (viagem-padrão) -> melhor (de, até, quanto bate, distância das pontas)
            val best = HashMap<Int, Pair<BusCandidate, Double>>()
            val alightByPattern = HashMap<Int, MutableList<Pair<Int, Double>>>()
            for ((s, d) in alightNear) for ((p, pos) in net.byStop[s]) {
                if (net.patterns[p].incomplete) continue // sem caminho confiável: só pela busca
                alightByPattern.getOrPut(p) { ArrayList() } += pos to d
            }
            for ((s, dB) in boardNear) for ((p, from) in net.byStop[s]) {
                val ends2 = alightByPattern[p] ?: continue
                for ((to, dA) in ends2) {
                    if (to - from < MIN_HOPS) continue
                    val prev = best[p]
                    val m = match(net, net.patterns[p], from, to, inside)
                    val cand = BusCandidate(p, from, to, m)
                    if (prev == null || m > prev.first.match + 1e-9 || (m >= prev.first.match - 1e-9 && dB + dA < prev.second)) best[p] = cand to (dB + dA)
                }
            }
            val ranked = best.values.filter { it.first.match >= MIN_MATCH }
                .sortedWith(compareByDescending<Pair<BusCandidate, Double>> { it.first.match }.thenBy { it.second })
                .distinctBy { net.patterns[it.first.pattern].code }
                .take(MAX_CANDIDATES)
            val walkBefore = segs.any { it.mode in WALK_MODES && it.endMillis <= seg.startMillis && seg.startMillis - it.endMillis <= WALK_GAP_MS }
            val walkAfter = segs.any { it.mode in WALK_MODES && it.startMillis >= seg.endMillis && it.startMillis - seg.endMillis <= WALK_GAP_MS }
            if (ranked.isEmpty() && manual) { manualTrip(); continue }
            if (ranked.isEmpty()) {
                // cidade sem dados de linha: só pergunta se começou ou terminou num ponto solto
                val b = boardNear.minBy { it.value }; val a = alightNear.minBy { it.value }
                val bareNear = boardNear.any { it.value <= AUTO_STOP_M && net.bare(it.key) } || alightNear.any { it.value <= AUTO_STOP_M && net.bare(it.key) }
                if (bareNear && b.value <= AUTO_STOP_M && a.value <= AUTO_STOP_M && b.key != a.key && seg.distanceMeters >= BARE_MIN_M) {
                    out += BusTrip(
                        day = day, startMillis = seg.startMillis, endMillis = seg.endMillis, distanceM = seg.distanceMeters, mode = seg.mode,
                        board = b.key, alight = a.key, candidates = emptyList(), walkAround = walkBefore && walkAfter,
                        endpointsM = (b.value + a.value) / 2,
                        startLat = sLat, startLon = sLon, endLat = eLat, endLon = eLon,
                    )
                }
                continue
            }
            out += BusTrip(
                day = day, startMillis = seg.startMillis, endMillis = seg.endMillis, distanceM = seg.distanceMeters, mode = seg.mode,
                board = boardNear.minBy { it.value }.key, alight = alightNear.minBy { it.value }.key,
                candidates = ranked.map { it.first }, walkAround = walkBefore && walkAfter,
                endpointsM = ranked.first().second / 2,
                startLat = sLat, startLon = sLon, endLat = eLat, endLon = eLon,
            )
        }
        return out
    }

    /** Fração dos pontos do GPS que ficam em cima do desenho entre [from] e [to]. */
    fun match(net: BusNetwork, pat: BusPattern, from: Int, to: Int, inside: List<TrackPoint>): Double {
        val (la, lo) = pat.slice(net, from, to)
        val pad = ON_ROUTE_M / Geo.M_PER_DEG_LAT * 1.5
        val minLat = la.min() - pad; val maxLat = la.max() + pad
        val minLon = lo.min() - pad * 1.2; val maxLon = lo.max() + pad * 1.2
        var on = 0
        for (p in inside) {
            if (p.lat !in minLat..maxLat || p.lon !in minLon..maxLon) continue
            for (i in 0 until la.size - 1) if (Geo.segDistM(p.lat, p.lon, la[i], lo[i], la[i + 1], lo[i + 1]) <= ON_ROUTE_M) { on++; break }
        }
        return on.toDouble() / inside.size
    }

    /**
     * Decide o que fazer com a viagem: a resposta guardada vale primeiro; depois uma resposta
     * igual de outro dia (mesma linha, mesmo embarque e desembarque: o trajeto de sempre);
     * depois conta sozinho se não tem dúvida; senão vai para "a confirmar".
     */
    fun resolve(net: BusNetwork, trip: BusTrip, choice: BusChoice?, habits: Set<Triple<String, String, String>>): BusResolution {
        if (choice != null) return when (choice.choice) {
            BusChoice.CAR -> BusResolution.Car
            BusChoice.OTHER -> BusResolution.Other(trip.board, trip.alight)
            else -> {
                val p = net.patternIndex[choice.choice]
                val c = trip.candidates.firstOrNull { it.pattern == p }
                when {
                    c != null -> BusResolution.Ride(c, auto = false)
                    p != null && choice.from >= 0 && choice.to > choice.from -> BusResolution.Ride(BusCandidate(p, choice.from, choice.to, 0.0), auto = false)
                    else -> BusResolution.Other(trip.board, trip.alight)
                }
            }
        }
        // sem linha que bata: pergunta (dá para dizer qual linha foi, ou só "era ônibus")
        if (trip.candidates.isEmpty()) return BusResolution.Pending
        for (c in trip.candidates) {
            val pat = net.patterns[c.pattern]
            if (Triple(pat.id, net.stops[pat.stops[c.from]].id, net.stops[pat.stops[c.to]].id) in habits) return BusResolution.Ride(c, auto = true)
        }
        val first = trip.candidates.first()
        val second = trip.candidates.getOrNull(1)
        val clear = second == null || first.match - second.match >= CLEAR_WIN
        val sure = trip.mode in SURE_MODES && first.match >= MIN_MATCH
        val maybe = trip.mode in MAYBE_MODES && first.match >= AUTO_MATCH && trip.walkAround && trip.endpointsM <= AUTO_STOP_M
        return if (clear && (sure || maybe)) BusResolution.Ride(first, auto = true) else BusResolution.Pending
    }

    /** Pontos e trechos que uma viagem rende: (embarque/desembarque, de passagem, trechos). */
    fun credit(net: BusNetwork, r: BusResolution): Triple<Set<Int>, Set<Int>, Set<Pair<String, Int>>> = when (r) {
        is BusResolution.Ride -> {
            val pat = net.patterns[r.candidate.pattern]
            val ends = setOf(pat.stops[r.candidate.from], pat.stops[r.candidate.to])
            val passed = ((r.candidate.from + 1) until r.candidate.to).map { pat.stops[it] }.toSet() - ends
            Triple(ends, passed, (r.candidate.from until r.candidate.to).map { pat.id to it }.toSet())
        }
        is BusResolution.Other -> Triple(setOfNotNull(r.board, r.alight), emptySet(), emptySet())
        else -> Triple(emptySet(), emptySet(), emptySet())
    }
}

/** Como um ponto está na coleção. */
/** Uma linha achada na busca: código, nome, viagens-padrão e quão perto passa da viagem. */
data class BusLineHit(
    val code: String,
    val name: String,
    val patterns: List<Int>,
    /** Distância até o começo e até o fim da viagem (null = não passa a até [BusLineSearch.NEAR_M]). */
    val nearStartM: Double? = null,
    val nearEndM: Double? = null,
    /** A viagem encaixa nela (sentido certo, embarque antes da descida). */
    val fits: Boolean = false,
    /** Todas as viagens-padrão dela estão incompletas no OpenStreetMap. */
    val incomplete: Boolean = false,
)

/** Busca de linhas pelo código ou nome, com as que passam perto da viagem primeiro. */
object BusLineSearch {
    /** Linha "passa perto" se tem ponto a até isso do começo ou do fim da viagem. */
    const val NEAR_M = 400.0

    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /**
     * Linhas que batem com [query] (todas as palavras no código ou no nome). Com uma viagem,
     * as que passam perto do começo e do fim vêm primeiro; com a busca vazia, só essas.
     */
    fun search(net: BusNetwork, query: String, trip: BusTrip? = null, limit: Int = 40): List<BusLineHit> {
        val words = norm(query).split(Regex("\\s+")).filter { it.isNotBlank() }
        fun nearCodes(lat: Double, lon: Double): Map<String, Double> {
            if (lat == 0.0 && lon == 0.0) return emptyMap()
            val out = HashMap<String, Double>()
            for ((s, d) in net.near(lat, lon, NEAR_M)) for ((p, _) in net.byStop[s]) {
                val c = net.patterns[p].code
                if (d < (out[c] ?: Double.MAX_VALUE)) out[c] = d
            }
            return out
        }
        val ns = trip?.let { nearCodes(it.startLat, it.startLon) }.orEmpty()
        val ne = trip?.let { nearCodes(it.endLat, it.endLon) }.orEmpty()
        val hits = net.lines.mapNotNull { (code, pats) ->
            val name = net.patterns[pats.first()].name
            val text = norm("$code $name " + pats.joinToString(" ") { net.patterns[it].headsign })
            if (words.isNotEmpty() && !words.all { it in text }) return@mapNotNull null
            if (words.isEmpty() && code !in ns && code !in ne) return@mapNotNull null
            val fits = trip != null && code in ns && code in ne && fit(net, code, trip) != null
            BusLineHit(code, name, pats, ns[code], ne[code], fits, pats.all { net.patterns[it].incomplete })
        }
        return hits.sortedWith(
            compareBy<BusLineHit> { if (it.fits) 0 else if (it.nearStartM != null && it.nearEndM != null) 1 else if (it.nearStartM != null || it.nearEndM != null) 2 else 3 }
                .thenBy { (it.nearStartM ?: NEAR_M) + (it.nearEndM ?: NEAR_M) }
                .thenBy { if (words.isNotEmpty() && norm(it.code).startsWith(words.first())) 0 else 1 }
                .thenBy { it.code },
        ).take(limit)
    }

    /**
     * Encaixa a viagem numa linha escolhida: o sentido e os pontos de embarque e descida mais
     * perto do começo e do fim (a até [NEAR_M]), com a descida depois do embarque. Null se a
     * linha não passa perto das duas pontas.
     */
    fun fit(net: BusNetwork, code: String, trip: BusTrip): BusCandidate? {
        var best: BusCandidate? = null; var bestCost = Double.MAX_VALUE
        for (p in net.lines[code].orEmpty()) {
            val pat = net.patterns[p]
            val dStart = pat.stops.map { s -> Geo.distM(trip.startLat, trip.startLon, net.stops[s].lat, net.stops[s].lon) }
            val dEnd = pat.stops.map { s -> Geo.distM(trip.endLat, trip.endLon, net.stops[s].lat, net.stops[s].lon) }
            for (from in pat.stops.indices) {
                if (dStart[from] > NEAR_M) continue
                for (to in (from + 1) until pat.stops.size) {
                    if (dEnd[to] > NEAR_M) continue
                    val cost = dStart[from] + dEnd[to]
                    if (cost < bestCost) { bestCost = cost; best = BusCandidate(p, from, to, 0.0) }
                }
            }
        }
        return best
    }
}

/** Em ordem de força: um estado mais forte substitui um mais fraco no mesmo ponto. */
enum class BusStopState { UNKNOWN, PENDING, PASSED, MANUAL, BOARDED }

/** Check-in manual no ponto mais perto. */
sealed interface BusCheckInResult {
    data class Done(val stop: Int) : BusCheckInResult
    data class TooFar(val stop: Int, val distM: Int) : BusCheckInResult
    data class BadFix(val accuracyM: Int) : BusCheckInResult
    data object NoStop : BusCheckInResult
    data object NoLocation : BusCheckInResult
    data object NoPermission : BusCheckInResult
}

object BusCheckIn {
    const val RADIUS_M = 50.0
    const val MAX_ACCURACY_M = 50f

    fun decide(net: BusNetwork, lat: Double, lon: Double, accuracy: Float): BusCheckInResult {
        if (accuracy > MAX_ACCURACY_M) return BusCheckInResult.BadFix(accuracy.toInt())
        val (stop, d) = net.nearest(lat, lon, 500.0) ?: return BusCheckInResult.NoStop
        return if (d <= RADIUS_M) BusCheckInResult.Done(stop) else BusCheckInResult.TooFar(stop, d.toInt())
    }
}

/** Viagem esperando resposta, com as linhas candidatas. */
data class BusPendingView(val trip: BusTrip) {
    val startMillis get() = trip.startMillis
}

/** Linha nomeada por você em "outro ônibus": viagens e pontos de embarque/desembarque. */
data class BusCustomLine(val label: String, val trips: Int, val stops: Int, val lastMillis: Long)

/** Uma linha na coleção (os dois sentidos juntos). */
data class BusLineView(
    val code: String,
    val name: String,
    /** Viagem-padrão mais andada (a faixa de pontos mostra ela). */
    val pattern: Int,
    /** Estado de cada ponto da viagem-padrão mostrada, em ordem. */
    val strip: List<BusStopState>,
    val stopsDone: Int,
    val stopsTotal: Int,
    val hopsDone: Int,
    val hopsTotal: Int,
    val boarded: Int,
    val lastMillis: Long?,
    /** A linha veio incompleta do OpenStreetMap. */
    val incomplete: Boolean = false,
)

/** Placar da coleção de ônibus. */
data class BusSummary(
    val net: BusNetwork?,
    /** Ponto -> estado (só os que têm algo). */
    val states: Map<Int, BusStopState>,
    /** Ponto -> primeira vez coletado. */
    val firstMillis: Map<Int, Long>,
    val hops: Map<Pair<String, Int>, Long>,
    val pending: List<BusPendingView>,
    /** Linhas que você nomeou em "outro ônibus" (sem dados de linha no app). */
    val custom: List<BusCustomLine> = emptyList(),
) {
    val boarded get() = states.count { it.value == BusStopState.BOARDED }
    val passed get() = states.count { it.value == BusStopState.PASSED }
    val manual get() = states.count { it.value == BusStopState.MANUAL }
    val collected get() = boarded + passed + manual
    val total get() = net?.stops?.size ?: 0
    fun state(stop: Int) = states[stop] ?: BusStopState.UNKNOWN

    /** Linhas com algum trecho andado, da mais recente para a mais antiga. */
    val lines: List<BusLineView> by lazy {
        val net = net ?: return@lazy emptyList()
        val byPattern = hops.keys.groupBy { it.first }
        val codes = byPattern.keys.mapNotNull { net.patternIndex[it] }.map { net.patterns[it].code }.toSet()
        codes.map { code ->
            val pats = net.lines.getValue(code)
            val main = pats.maxBy { p -> byPattern[net.patterns[p].id]?.size ?: 0 }
            val stopSet = pats.flatMap { net.patterns[it].stops.toList() }.toSet()
            val hopKeys = pats.flatMap { p -> (0 until net.patterns[p].hops).map { net.patterns[p].id to it } }
            val done = hopKeys.filter { it in hops }
            BusLineView(
                code = code, name = net.patterns[main].name, pattern = main,
                strip = net.patterns[main].stops.map { state(it) },
                stopsDone = stopSet.count { states[it] != null && states[it] != BusStopState.PENDING },
                stopsTotal = stopSet.size,
                hopsDone = done.size, hopsTotal = hopKeys.size,
                boarded = stopSet.count { states[it] == BusStopState.BOARDED },
                lastMillis = done.maxOfOrNull { hops.getValue(it) },
                incomplete = net.patterns[main].incomplete,
            )
        }.sortedByDescending { it.lastMillis ?: 0L }
    }

    /** Pontos coletados (e pendentes), do mais recente para o mais antigo. */
    val recentStops: List<Int> get() = states.keys.sortedByDescending { firstMillis[it] ?: Long.MAX_VALUE }

    companion object {
        val EMPTY = BusSummary(null, emptyMap(), emptyMap(), emptyMap(), emptyList())

        /**
         * Junta embarque/desembarque, passagem, check-ins e pendentes num estado por ponto.
         * Embarque vale mais que manual, que vale mais que passagem; pendente só onde não há nada.
         */
        fun of(
            net: BusNetwork?,
            visits: Map<String, Pair<Long?, Long?>>,
            checkIns: Map<String, Long>,
            hops: Map<Pair<String, Int>, Long>,
            pending: List<BusTrip>,
            custom: List<BusCustomLine> = emptyList(),
        ): BusSummary {
            if (net == null) return EMPTY.copy(pending = pending.map { BusPendingView(it) }, custom = custom)
            val states = HashMap<Int, BusStopState>(); val first = HashMap<Int, Long>()
            fun put(id: String, st: BusStopState, t: Long) {
                val i = net.stopIndex[id] ?: return
                val cur = states[i]
                if (cur == null || st.ordinal > cur.ordinal) states[i] = st
                first[i] = minOf(first[i] ?: t, t)
            }
            for ((id, v) in visits) {
                v.second?.let { put(id, BusStopState.PASSED, it) }
                v.first?.let { put(id, BusStopState.BOARDED, it) }
            }
            for ((id, t) in checkIns) put(id, BusStopState.MANUAL, t)
            for (p in pending) for (s in listOfNotNull(p.board, p.alight)) if (states[s] == null) { states[s] = BusStopState.PENDING; first[s] = p.startMillis }
            return BusSummary(net, states, first, hops, pending.sortedByDescending { it.startMillis }.map { BusPendingView(it) }, custom)
        }
    }
}
