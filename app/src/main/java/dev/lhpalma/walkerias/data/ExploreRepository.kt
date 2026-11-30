package dev.lhpalma.walkerias.data

import androidx.room.withTransaction
import dev.lhpalma.walkerias.domain.explore.DayExploration
import dev.lhpalma.walkerias.domain.explore.Enclosure
import dev.lhpalma.walkerias.domain.explore.ExploreEngine
import dev.lhpalma.walkerias.domain.explore.ExploreGrid
import dev.lhpalma.walkerias.domain.explore.VisitRules
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.GeoPoint

/**
 * Transforma as gravações do app (e da simulação) em exploração: quadrados liberados,
 * miolos de quadra e presença nos bairros. O histórico importado do Google não entra.
 */
object ExploreRepository {
    /** Mude quando as regras mudarem: o app refaz tudo. */
    const val VERSION = 1
    val SOURCES = listOf(PointSource.APP, PointSource.DEMO)

    /** O que um dia rende (quadrados, paradas, caminho). Null se o dia não tem pontos do app. */
    suspend fun dayOf(db: TrackDatabase, day: Long, vehicles: Boolean): DayExploration? {
        val points = db.trackDao().pointsOfDay(day).filter { it.source in SOURCES }
        if (points.isEmpty()) return null
        val segments = SOURCES.flatMap { db.timelineDao().segmentsOf(day, it) }
        return ExploreEngine.day(points, segments, vehicles)
    }

    /** Dias com pontos do app ou da simulação. */
    suspend fun days(db: TrackDatabase) = SOURCES.flatMap { db.trackDao().daysWithSource(it) }.distinct().sorted()

    /**
     * Etapa da névoa: grava os quadrados liberados, os miolos de quadra e a presença nos bairros.
     * Devolve um ponto fora dos bairros conhecidos (para baixar a cidade), se houver.
     * Quem chama é o [DayProcessor], que cuida da trava e da ordem das etapas.
     */
    internal suspend fun applyFog(db: TrackDatabase, index: DistrictIndex, ex: DayExploration): GeoPoint? {
        val dao = db.exploreDao()
        val points = ex.presence.ifEmpty { return null }

        val existing = dao.cellIds().toHashSet()
        val fresh = ex.cells.filterKeys { it !in existing }
        fun districtOf(id: Long) = index.find(
            ExploreGrid.centerLat(ExploreGrid.rowOf(id)), ExploreGrid.centerLon(ExploreGrid.colOf(id))
        )?.id ?: 0L
        val pathRows = fresh.map { (id, t) -> ExploredCell(id, districtOf(id), 0, t) }
        val all = existing.apply { addAll(fresh.keys) }
        val enclosed = Enclosure.fill(all, fresh.keys)
        val lastT = points.last().timestamp
        val enclosedRows = enclosed.map { ExploredCell(it, districtOf(it), 1, lastT) }

        db.withTransaction {
            pathRows.chunked(1_000).forEach { dao.insertCells(it) }
            enclosedRows.chunked(1_000).forEach { dao.insertCells(it) }
        }

        // Presença nos bairros
        val visits = dao.visits().associateBy { it.district }.toMutableMap()
        fun mark(id: Long, visited: Long? = null, passed: Long? = null) {
            if (id == 0L) return
            val v = visits[id] ?: DistrictVisit(id)
            visits[id] = v.copy(
                visitedMillis = minOf(v.visitedMillis ?: Long.MAX_VALUE, visited ?: Long.MAX_VALUE).takeIf { it != Long.MAX_VALUE },
                passedMillis = minOf(v.passedMillis ?: Long.MAX_VALUE, passed ?: Long.MAX_VALUE).takeIf { it != Long.MAX_VALUE },
            )
        }
        // qualquer ponto (até de ônibus) = passou por lá; amostra a cada ~30 s para ser rápido
        var lastSample = 0L
        var uncovered: GeoPoint? = null
        for (p in ex.presence) {
            if (p.timestamp - lastSample < 30_000) continue
            lastSample = p.timestamp
            val d = index.find(p.lat, p.lon)
            if (d == null) { if (uncovered == null) uncovered = GeoPoint(p.lat, p.lon); continue }
            mark(d.id, passed = p.timestamp)
        }
        // parada de 10+ min = visitado
        ex.stops.forEachIndexed { i, (lat, lon) -> index.find(lat, lon)?.let { mark(it.id, visited = ex.stopStarts[i]) } }
        // 2% liberado a pé = visitado
        for (c in dao.districtCounts()) {
            val d = index.byId(c.district) ?: continue
            if (VisitRules.pathEnough(c.path, d.areaM2)) mark(d.id, visited = lastT)
        }
        db.withTransaction { visits.values.forEach { dao.upsertVisit(it) } }
        return uncovered
    }

    /** Apaga os quadrados e a presença nos bairros. */
    internal suspend fun clear(db: TrackDatabase) {
        db.exploreDao().clearCells(); db.exploreDao().clearVisits()
    }
}
