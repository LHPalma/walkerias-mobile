package dev.lhpalma.walkerias.data

import android.content.Context
import androidx.room.withTransaction
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.regions.RegionRepository
import dev.lhpalma.walkerias.data.streets.StreetRepository
import dev.lhpalma.walkerias.domain.explore.DayExploration
import dev.lhpalma.walkerias.domain.explore.Enclosure
import dev.lhpalma.walkerias.domain.explore.ExploreEngine
import dev.lhpalma.walkerias.domain.explore.ExploreGrid
import dev.lhpalma.walkerias.domain.explore.VisitRules
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Transforma as gravações do app (e da simulação) em exploração: quadrados liberados,
 * miolos de quadra e presença nos bairros. O histórico importado do Google não entra.
 */
object ExploreRepository {
    /** Mude quando as regras mudarem: o app refaz tudo. */
    const val VERSION = 1
    private const val PREFS = "explore"
    val SOURCES = listOf(PointSource.APP, PointSource.DEMO)
    private val lock = Mutex()

    /** Processa um dia. Devolve um ponto fora dos bairros conhecidos (para baixar a cidade), se houver. */
    suspend fun processDay(db: TrackDatabase, index: DistrictIndex, day: Long, vehicles: Boolean): GeoPoint? =
        withContext(Dispatchers.Default) { lock.withLock { processLocked(db, index, day, vehicles) } }

    /** O que um dia rende (quadrados, paradas, caminho). Null se o dia não tem pontos do app. */
    suspend fun dayOf(db: TrackDatabase, day: Long, vehicles: Boolean): DayExploration? {
        val points = db.trackDao().pointsOfDay(day).filter { it.source in SOURCES }
        if (points.isEmpty()) return null
        val segments = SOURCES.flatMap { db.timelineDao().segmentsOf(day, it) }
        return ExploreEngine.day(points, segments, vehicles)
    }

    /** Dias com pontos do app ou da simulação. */
    suspend fun days(db: TrackDatabase) = SOURCES.flatMap { db.trackDao().daysWithSource(it) }.distinct().sorted()

    private suspend fun processLocked(db: TrackDatabase, index: DistrictIndex, day: Long, vehicles: Boolean): GeoPoint? {
        val dao = db.exploreDao()
        val ex = dayOf(db, day, vehicles) ?: return null
        val points = ex.presence.ifEmpty { return null }
        StreetRepository.applyDay(db, ex.walk)
        dev.lhpalma.walkerias.data.rail.RailRepository.applyDay(db, day)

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

    /** Apaga e refaz tudo (regras novas, chave de veículos mudou, cidade nova baixada, simulação apagada). */
    suspend fun rebuild(db: TrackDatabase, index: DistrictIndex, vehicles: Boolean): List<GeoPoint> {
        lock.withLock {
            db.exploreDao().clearCells(); db.exploreDao().clearVisits(); db.exploreDao().clearAllStreets()
            db.railDao().clearStations(); db.railDao().clearHops()
        }
        val days = days(db)
        return days.mapNotNull { processDay(db, index, it, vehicles) }
    }

    // ---- com Context (configuração, download de cidade) ----

    suspend fun processDay(context: Context, day: Long) {
        val index = RegionRepository.load(context)
        StreetRepository.load(context, index)
        dev.lhpalma.walkerias.data.rail.RailRepository.load(context)
        val s = context.app.settings.current()
        processDay(context.app.database, index, day, s.vehiclesDiscover)?.let {
            RegionRepository.request(context, it.lat, it.lon, s.regionsWifiOnly)
        }
        StreetRepository.requestIfMissing(context, s.regionsWifiOnly)
    }

    suspend fun rebuild(db: TrackDatabase, context: Context, index: DistrictIndex) {
        StreetRepository.load(context, index)
        dev.lhpalma.walkerias.data.rail.RailRepository.load(context)
        val s = context.app.settings.current()
        rebuild(db, index, s.vehiclesDiscover).firstOrNull()?.let { RegionRepository.request(context, it.lat, it.lon, s.regionsWifiOnly) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("version", VERSION).putBoolean("vehicles", s.vehiclesDiscover).apply()
    }

    /** Na abertura: refaz se as regras ou a chave de veículos mudaram. */
    suspend fun ensureFresh(context: Context) {
        val index = RegionRepository.load(context)
        val s = context.app.settings.current()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt("version", 0) != VERSION || prefs.getBoolean("vehicles", false) != s.vehiclesDiscover) {
            rebuild(context.app.database, context, index)
        } else {
            StreetRepository.load(context, index)
        }
        StreetRepository.requestIfMissing(context, s.regionsWifiOnly)
        dev.lhpalma.walkerias.data.rail.RailRepository.ensureFresh(context)
    }
}
