package dev.lhpalma.walkerias.domain

import dev.lhpalma.walkerias.data.TrackPoint
import kotlin.math.ceil

/** O que os sensores de movimento do Android dizem que você está fazendo. */
enum class Motion { STILL, WALKING, RUNNING, BICYCLE, VEHICLE }

data class MotionHint(val timestamp: Long, val motion: Motion, val enter: Boolean)

/**
 * Transforma os eventos de entrada/saída em intervalos e responde "quanto de [from, to] foi X".
 * Um estado aberto sem evento de saída vale por no máximo [OPEN_MAX_MS].
 */
class HintTimeline(hints: List<MotionHint>) {
    private data class Span(val start: Long, val end: Long, val motion: Motion)

    private val spans: List<Span>

    init {
        val out = ArrayList<Span>()
        var current: Motion? = null
        var since = 0L
        for (h in hints.sortedBy { it.timestamp }) {
            if (h.enter) {
                current?.let { out += Span(since, h.timestamp, it) }
                current = h.motion
                since = h.timestamp
            } else if (current == h.motion) {
                out += Span(since, h.timestamp, h.motion)
                current = null
            }
        }
        current?.let { out += Span(since, since + OPEN_MAX_MS, it) }
        spans = out
    }

    val isEmpty get() = spans.isEmpty()

    /** Fração de [from, to] coberta por cada tipo de movimento. */
    fun share(from: Long, to: Long): Map<Motion, Double> {
        val len = (to - from).coerceAtLeast(1).toDouble()
        val acc = HashMap<Motion, Double>()
        for (s in spans) {
            val overlap = minOf(to, s.end) - maxOf(from, s.start)
            if (overlap > 0) acc[s.motion] = (acc[s.motion] ?: 0.0) + overlap / len
        }
        return acc
    }

    fun share(from: Long, to: Long, motion: Motion) = share(from, to)[motion] ?: 0.0

    /** O tipo que cobre ao menos [min] do intervalo, se houver. */
    fun dominant(from: Long, to: Long, min: Double = 0.5): Motion? =
        share(from, to).filterValues { it >= min }.maxByOrNull { it.value }?.key

    companion object {
        const val OPEN_MAX_MS = 6 * 3_600_000L
        val EMPTY = HintTimeline(emptyList())
    }
}

/** Um trecho do dia com um meio de transporte. [mode] usa os nomes do Google (WALKING, IN_BUS…). */
data class DetectedSegment(
    val startMillis: Long,
    val endMillis: Long,
    val distanceMeters: Double,
    val mode: String,
    val confidence: Float,
)

object Modes {
    const val WALKING = "WALKING"
    const val RUNNING = "RUNNING"
    const val CYCLING = "CYCLING"
    const val VEHICLE = "IN_VEHICLE"
    const val BUS = "IN_BUS"
    const val SUBWAY = "IN_SUBWAY"
    const val TRAIN = "IN_TRAIN"
    const val CAR = "IN_PASSENGER_VEHICLE"
    const val MOTORCYCLE = "MOTORCYCLING"

    /** Opções da correção manual, na ordem em que aparecem. */
    val CHOICES = listOf(WALKING, RUNNING, CYCLING, BUS, SUBWAY, TRAIN, CAR, MOTORCYCLE, VEHICLE)
}

/**
 * Detecta o meio de transporte de cada trecho de um dia gravado pelo app, só com regras.
 *
 * Mesma receita dos projetos abertos (trackintel, Dawarich, GeoPulse, CBS):
 *  1. Separa o dia em viagens entre as paradas longas.
 *  2. Em cada viagem, rotula cada intervalo entre pontos como "a pé" ou "sobre rodas" pela
 *     velocidade suavizada (mediana em ±75 s), com histerese; as dicas dos sensores do Android
 *     têm prioridade quando existem.
 *  3. Limpa os rótulos: espirro de GPS rápido vira a pé; semáforo e ponto de ônibus no meio de
 *     um trecho de veículo continuam veículo, a não ser que os sensores digam que você andou.
 *  4. Classifica cada trecho pelo percentil 95 da velocidade, mediana, tempo parado, buracos
 *     de sinal (metrô) e dicas. Ônibus × carro fica "VEÍCULO" até a etapa com o OSM.
 */
object ModeDetector {
    /** Mude quando as regras mudarem: o app reprocessa os dias gravados. */
    const val VERSION = 2

    private const val MAX_ACCURACY_M = 50f
    /** Sem ponto por mais que isso dentro de uma viagem = buraco de sinal (túnel, metrô). */
    private const val GAP_MS = 150_000L
    /** Buraco tão grande que separa viagens. */
    private const val SPLIT_GAP_MS = 45 * 60_000L
    private const val SMOOTH_HALF_WINDOW_MS = 75_000L

    /** Histerese entre "a pé" e "rodas" (m/s): 8,3 km/h e 10 km/h. */
    private const val FOOT_BELOW = 2.3
    private const val WHEELS_ABOVE = 2.8
    private const val STOPPED_BELOW = 0.5

    private enum class Kind { FOOT, WHEELS }

    private class Step(
        val start: Long,
        val end: Long,
        val meters: Double,
        val gap: Boolean,
    ) {
        val dt get() = end - start
        val speed get() = if (dt > 0) meters / (dt / 1000.0) else 0.0
        var smooth = 0.0
        var kind = Kind.FOOT
    }

    private class Run(val kind: Kind, val steps: MutableList<Step>) {
        val start get() = steps.first().start
        val end get() = steps.last().end
        val dt get() = end - start
        val meters get() = steps.sumOf { it.meters }
    }

    fun detect(points: List<TrackPoint>, hints: HintTimeline = HintTimeline.EMPTY): List<DetectedSegment> {
        val clean = points.filter { it.accuracy <= MAX_ACCURACY_M }
            .sortedBy { it.timestamp }
            .distinctBy { it.timestamp }
        if (clean.size < 2) return emptyList()

        val stops = StatsCalculator.compute(clean).stops
        fun inStop(t: Long) = stops.any { t in it.startMillis..it.endMillis }

        // Viagens: pontos fora das paradas, cortando nos buracos muito longos.
        val trips = ArrayList<List<TrackPoint>>()
        var current = ArrayList<TrackPoint>()
        for (p in clean) {
            val breakHere = inStop(p.timestamp) ||
                (current.isNotEmpty() && p.timestamp - current.last().timestamp > SPLIT_GAP_MS)
            if (breakHere) {
                if (current.size >= 2) trips += current
                current = ArrayList()
                if (inStop(p.timestamp)) continue
            }
            current += p
        }
        if (current.size >= 2) trips += current

        return trips.flatMap { detectTrip(it, hints) }
    }

    private fun detectTrip(pts: List<TrackPoint>, hints: HintTimeline): List<DetectedSegment> {
        val steps = (1 until pts.size).map { i ->
            val a = pts[i - 1]
            val b = pts[i]
            val d = StatsCalculator.haversine(a.lat, a.lon, b.lat, b.lon)
            // Salto menor que a imprecisão das leituras = GPS tremendo, conta como parado.
            val meters = if (d < (a.accuracy + b.accuracy) / 2) 0.0 else d
            Step(a.timestamp, b.timestamp, meters, gap = b.timestamp - a.timestamp > GAP_MS)
        }

        // Velocidade suavizada: mediana dos intervalos próximos (os buracos ficam com a própria).
        val mids = steps.map { (it.start + it.end) / 2 }
        var lo = 0
        var hi = 0
        for ((idx, s) in steps.withIndex()) {
            if (s.gap) { s.smooth = s.speed; continue }
            val mid = mids[idx]
            while (mids[lo] < mid - SMOOTH_HALF_WINDOW_MS) lo++
            while (hi + 1 < steps.size && mids[hi + 1] <= mid + SMOOTH_HALF_WINDOW_MS) hi++
            s.smooth = median((lo..hi).filter { !steps[it].gap }.map { steps[it].speed })
        }

        // Rótulo por intervalo: sensores primeiro, velocidade com histerese depois.
        var prev = Kind.FOOT
        for (s in steps) {
            val hint = hints.dominant(s.start, s.end)
            s.kind = when {
                hint == Motion.VEHICLE || hint == Motion.BICYCLE -> Kind.WHEELS
                (hint == Motion.WALKING || hint == Motion.RUNNING) && s.smooth < 5.0 -> Kind.FOOT
                // Parado (semáforo, ponto): mantém o que vinha.
                hint == Motion.STILL -> prev
                s.smooth >= WHEELS_ABOVE -> Kind.WHEELS
                s.smooth < FOOT_BELOW -> Kind.FOOT
                else -> prev
            }
            prev = s.kind
        }

        val runs = dropTiny(refineEdges(clean(toRuns(steps), hints)))
        return runs.mapNotNull { classify(it, pts, hints) }
    }

    private fun toRuns(steps: List<Step>): MutableList<Run> {
        val runs = ArrayList<Run>()
        for (s in steps) {
            val last = runs.lastOrNull()
            if (last != null && last.kind == s.kind) last.steps += s else runs += Run(s.kind, mutableListOf(s))
        }
        return runs
    }

    private fun clean(input: MutableList<Run>, hints: HintTimeline): List<Run> {
        var runs = input
        var changed = true
        while (changed && runs.size > 1) {
            changed = false
            for (i in runs.indices) {
                val r = runs[i]
                val before = runs.getOrNull(i - 1)
                val after = runs.getOrNull(i + 1)
                val flip = when (r.kind) {
                    // Espirro de GPS: rápido por pouco tempo, sem os sensores dizerem veículo.
                    Kind.WHEELS -> r.dt < 90_000 && r.meters < 400 &&
                        hints.share(r.start, r.end, Motion.VEHICLE) + hints.share(r.start, r.end, Motion.BICYCLE) < 0.3
                    // Lento entre dois trechos de veículo: trânsito ou ponto, salvo se você andou.
                    Kind.FOOT -> before?.kind == Kind.WHEELS && after?.kind == Kind.WHEELS &&
                        r.dt < 180_000 && hints.share(r.start, r.end, Motion.WALKING) * r.dt < 60_000
                }
                if (flip) {
                    runs[i] = Run(if (r.kind == Kind.FOOT) Kind.WHEELS else Kind.FOOT, r.steps)
                    changed = true
                }
            }
            // Junta vizinhos iguais.
            val merged = ArrayList<Run>()
            for (r in runs) {
                val last = merged.lastOrNull()
                if (last != null && last.kind == r.kind) last.steps += r.steps else merged += Run(r.kind, r.steps.toMutableList())
            }
            runs = merged
        }
        return runs
    }

    /**
     * A suavização atrasa as bordas: o ônibus que sai do ponto só "vira" veículo depois de
     * algumas leituras. Aqui a borda do trecho de veículo avança sobre o trecho a pé enquanto
     * houver intervalos rápidos, até achar um minuto de velocidade de caminhada. Paradas na
     * borda (esperar no ponto) ficam do lado a pé.
     */
    private fun refineEdges(runs: List<Run>): List<Run> {
        val steps = runs.flatMap { r -> r.steps.onEach { it.kind = r.kind } }
        var i = 0
        while (i < steps.size) {
            if (steps[i].kind != Kind.WHEELS) { i++; continue }
            var end = i
            while (end + 1 < steps.size && steps[end + 1].kind == Kind.WHEELS) end++
            // Para trás.
            var j = i - 1
            var walkMs = 0L
            var first = i
            while (j >= 0 && steps[j].kind == Kind.FOOT) {
                val sp = steps[j].speed
                if (sp >= WHEELS_ABOVE) { first = j; walkMs = 0 }
                else if (sp >= STOPPED_BELOW) { walkMs += steps[j].dt; if (walkMs >= 60_000) break }
                j--
            }
            // Para frente.
            var k = end + 1
            walkMs = 0
            var last = end
            while (k < steps.size && steps[k].kind == Kind.FOOT) {
                val sp = steps[k].speed
                if (sp >= WHEELS_ABOVE) { last = k; walkMs = 0 }
                else if (sp >= STOPPED_BELOW) { walkMs += steps[k].dt; if (walkMs >= 60_000) break }
                k++
            }
            for (x in first..last) steps[x].kind = Kind.WHEELS
            i = last + 1
        }
        return toRuns(steps)
    }

    /** Pedaço a pé minúsculo grudado num veículo (descer do ônibus e o GPS ainda não marcar). */
    private fun dropTiny(runs: List<Run>): List<Run> = runs.filter { r ->
        !(r.kind == Kind.FOOT && r.meters < 40 && r.dt < 60_000 && runs.size > 1)
    }

    private fun classify(r: Run, pts: List<TrackPoint>, hints: HintTimeline): DetectedSegment? {
        val meters = r.meters
        if (meters < 30) return null
        val moving = r.steps.filter { !it.gap }
        val pairSpeeds = moving.map { it.speed }
        // Velocidade do GPS (Doppler) é mais fiel quando o aparelho informa.
        val inRun = pts.filter { it.timestamp in r.start..r.end }
        val gpsSpeeds = inRun.mapNotNull { it.speed?.toDouble() }
        val speeds = if (gpsSpeeds.size >= inRun.size * 0.6 && gpsSpeeds.size >= 3) gpsSpeeds else pairSpeeds
        val p95 = percentile(speeds, 0.95)
        val med = median(speeds)
        val movingMs = moving.sumOf { it.dt }.coerceAtLeast(1)
        val stoppedShare = moving.filter { it.speed < STOPPED_BELOW }.sumOf { it.dt } / movingMs.toDouble()
        val gapMeters = r.steps.filter { it.gap }.sumOf { it.meters }
        val gapMs = r.steps.filter { it.gap }.sumOf { it.dt }
        val share = hints.share(r.start, r.end)
        fun h(m: Motion) = share[m] ?: 0.0

        var (mode, conf) = when (r.kind) {
            Kind.FOOT -> when {
                h(Motion.RUNNING) >= 0.5 -> Modes.RUNNING to 0.75f
                h(Motion.WALKING) < 0.5 && p95 >= 3.0 && med >= 2.4 -> Modes.RUNNING to 0.45f
                h(Motion.WALKING) >= 0.5 -> Modes.WALKING to 0.9f
                else -> Modes.WALKING to 0.75f
            }
            Kind.WHEELS -> when {
                h(Motion.BICYCLE) >= 0.5 -> Modes.CYCLING to 0.8f
                // Sumiu o sinal na maior parte do caminho, numa velocidade de trilho: metrô.
                gapMeters >= meters * 0.5 && gapMs >= 180_000 && gapMeters / (gapMs / 1000.0) in 4.0..25.0 ->
                    Modes.SUBWAY to 0.4f
                h(Motion.VEHICLE) >= 0.3 -> Modes.VEHICLE to 0.75f
                // Rápido demais para andar, devagar e constante demais para trânsito: corrida.
                p95 <= 4.5 && stoppedShare < 0.1 -> Modes.RUNNING to 0.4f
                p95 <= 7.0 && med >= 3.5 && stoppedShare < 0.15 -> Modes.CYCLING to 0.4f
                p95 > 7.0 -> Modes.VEHICLE to 0.65f
                else -> Modes.VEHICLE to 0.5f
            }
        }
        if (r.dt < 120_000) conf *= 0.8f
        return DetectedSegment(r.start, r.end, meters, mode, conf)
    }

    private fun median(v: List<Double>) = percentile(v, 0.5)

    private fun percentile(v: List<Double>, q: Double): Double {
        if (v.isEmpty()) return 0.0
        val s = v.sorted()
        val idx = (ceil(q * s.size).toInt() - 1).coerceIn(0, s.size - 1)
        return s[idx]
    }
}
