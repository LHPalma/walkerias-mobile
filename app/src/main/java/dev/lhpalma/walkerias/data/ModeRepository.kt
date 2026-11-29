package dev.lhpalma.walkerias.data

import android.content.Context
import androidx.room.withTransaction
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.domain.DetectedSegment
import dev.lhpalma.walkerias.domain.HintTimeline
import dev.lhpalma.walkerias.domain.ModeDetector
import dev.lhpalma.walkerias.domain.Motion
import dev.lhpalma.walkerias.domain.MotionHint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock

/**
 * Roda o [ModeDetector] nos dias gravados pelo app (e na simulação) e grava os trechos.
 * Correções manuais ficam: um trecho detectado que cai em cima de um corrigido só ajusta
 * os horários e a distância dele, sem trocar o meio de transporte escolhido.
 */
object ModeRepository {
    private val SOURCES = listOf(PointSource.APP, PointSource.DEMO)
    private const val PREFS = "mode_detector"
    private const val KEY_VERSION = "version"
    private val lock = Mutex()

    /** Detecta e, em seguida, atualiza a exploração do dia (névoa e bairros). */
    suspend fun detectDay(context: Context, day: Long) {
        detectDay(context.app.database, day)
        ExploreRepository.processDay(context, day)
    }

    suspend fun detectDay(db: TrackDatabase, day: Long) = withContext(Dispatchers.Default) { lock.withLock {
        val dao = db.timelineDao()
        val all = db.trackDao().pointsOfDay(day)
        for (source in SOURCES) {
            val points = all.filter { it.source == source }
            val manual = dao.segmentsOf(day, source).filter { it.manual }
            val detected = if (points.size < 2) emptyList() else {
                val from = points.first().timestamp - HintTimeline.OPEN_MAX_MS
                val hints = dao.hintsBetween(from, points.last().timestamp).mapNotNull { h ->
                    runCatching { Motion.valueOf(h.type) }.getOrNull()?.let { MotionHint(h.timestamp, it, h.enter) }
                }
                ModeDetector.detect(points, HintTimeline(hints))
            }
            val (updates, inserts) = reconcile(detected, manual)
            db.withTransaction {
                dao.deleteAutoSegments(day, source)
                updates.forEach { dao.updateSegment(it) }
                if (inserts.isNotEmpty()) dao.insertSegments(inserts.map {
                    ActivitySegment(
                        startMillis = it.startMillis, endMillis = it.endMillis, day = day,
                        distanceMeters = it.distanceMeters, mode = it.mode, source = source,
                        confidence = it.confidence,
                    )
                })
            }
        }
    } }

    /**
     * Junta o que foi detectado agora com as correções manuais. Se um trecho novo cobre a maior
     * parte de um corrigido (ou vice-versa), é o mesmo deslocamento: o corrigido ganha os horários
     * novos. Sobreposição pequena: o trecho novo é aparado.
     */
    internal fun reconcile(
        detected: List<DetectedSegment>,
        manual: List<ActivitySegment>,
    ): Pair<List<ActivitySegment>, List<DetectedSegment>> {
        val updated = HashMap<Long, ActivitySegment>()
        val inserts = ArrayList<DetectedSegment>()
        for (d in detected) {
            var seg: DetectedSegment? = d
            for (m in manual) {
                val s = seg ?: break
                val overlap = minOf(s.endMillis, m.endMillis) - maxOf(s.startMillis, m.startMillis)
                if (overlap <= 0) continue
                val dLen = (s.endMillis - s.startMillis).coerceAtLeast(1)
                val mLen = (m.endMillis - m.startMillis).coerceAtLeast(1)
                if (overlap * 2 >= dLen || overlap * 2 >= mLen) {
                    if (m.id !in updated) {
                        updated[m.id] = m.copy(startMillis = s.startMillis, endMillis = s.endMillis, distanceMeters = s.distanceMeters)
                    }
                    seg = null
                } else {
                    seg = if (s.startMillis < m.startMillis) trim(s, s.startMillis, m.startMillis) else trim(s, m.endMillis, s.endMillis)
                }
            }
            seg?.takeIf { it.endMillis - it.startMillis >= 60_000 }?.let { inserts += it }
        }
        return updated.values.toList() to inserts
    }

    private fun trim(s: DetectedSegment, start: Long, end: Long): DetectedSegment {
        val f = (end - start).toDouble() / (s.endMillis - s.startMillis).coerceAtLeast(1)
        return s.copy(startMillis = start, endMillis = end, distanceMeters = s.distanceMeters * f)
    }

    /**
     * Na abertura do app: detecta os dias que ainda não têm trechos e, se as regras mudaram
     * ([ModeDetector.VERSION]), reprocessa todos.
     */
    suspend fun backfill(context: Context, force: Boolean = false) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val outdated = force || prefs.getInt(KEY_VERSION, 0) != ModeDetector.VERSION
        backfill(context.app.database, outdated)
        prefs.edit().putInt(KEY_VERSION, ModeDetector.VERSION).apply()
    }

    /** Detecta os dias sem trechos; com [all], reprocessa todos. Devolve quantos dias rodou. */
    suspend fun backfill(db: TrackDatabase, all: Boolean): Int {
        var count = 0
        for (source in SOURCES) {
            val days = db.trackDao().daysWithSource(source)
            val done = if (all) emptySet() else db.timelineDao().daysWithSegments(source).toSet()
            days.filter { it !in done }.forEach { detectDay(db, it); count++ }
        }
        return count
    }
}
