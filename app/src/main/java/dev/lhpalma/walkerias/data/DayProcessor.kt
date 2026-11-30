package dev.lhpalma.walkerias.data

import android.content.Context
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.bus.BusRepository
import dev.lhpalma.walkerias.data.profile.ProfileRepository
import dev.lhpalma.walkerias.data.rail.RailRepository
import dev.lhpalma.walkerias.data.regions.RegionRepository
import dev.lhpalma.walkerias.data.streets.StreetRepository
import dev.lhpalma.walkerias.domain.explore.DayExploration
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Processa um dia gravado em etapas, sempre na mesma ordem: névoa (quadrados e bairros),
 * ruas, linhas, ônibus e fatos do perfil. Cada etapa sabe aplicar um dia e apagar o que gravou; refazer tudo é apagar
 * todas as etapas e reaplicar os dias. Uma trava só garante que dois processamentos não se
 * misturem.
 */
object DayProcessor {
    /** Uma etapa do processamento. [apply] devolve um ponto fora dos bairros conhecidos, se achar. */
    interface Stage {
        val name: String
        suspend fun apply(db: TrackDatabase, index: DistrictIndex, day: Long, ex: DayExploration): GeoPoint?
        suspend fun clear(db: TrackDatabase)
    }

    object Fog : Stage {
        override val name = "névoa"
        override suspend fun apply(db: TrackDatabase, index: DistrictIndex, day: Long, ex: DayExploration) =
            ExploreRepository.applyFog(db, index, ex)
        override suspend fun clear(db: TrackDatabase) = ExploreRepository.clear(db)
    }

    object Streets : Stage {
        override val name = "ruas"
        override suspend fun apply(db: TrackDatabase, index: DistrictIndex, day: Long, ex: DayExploration): GeoPoint? {
            StreetRepository.applyDay(db, ex.walk)
            return null
        }
        override suspend fun clear(db: TrackDatabase) = db.exploreDao().clearAllStreets()
    }

    object Rail : Stage {
        override val name = "linhas"
        override suspend fun apply(db: TrackDatabase, index: DistrictIndex, day: Long, ex: DayExploration): GeoPoint? {
            RailRepository.applyDay(db, day)
            return null
        }
        override suspend fun clear(db: TrackDatabase) {
            db.railDao().clearStations(); db.railDao().clearHops()
        }
    }

    /** Viagens de ônibus (depois das linhas: trecho que virou trilho não vira ônibus). */
    object BusStage : Stage {
        override val name = "ônibus"
        override suspend fun apply(db: TrackDatabase, index: DistrictIndex, day: Long, ex: DayExploration): GeoPoint? {
            BusRepository.applyDay(db, day)
            return null
        }
        override suspend fun clear(db: TrackDatabase) = BusRepository.clear(db)
    }

    /** Fatos do dia para o perfil e as conquistas (depois das linhas, que carregam a rede). */
    object Facts : Stage {
        override val name = "fatos"
        override suspend fun apply(db: TrackDatabase, index: DistrictIndex, day: Long, ex: DayExploration): GeoPoint? {
            ProfileRepository.applyDay(db, day)
            return null
        }
        override suspend fun clear(db: TrackDatabase) = ProfileRepository.clear(db)
    }

    /** A ordem das etapas. */
    val STAGES: List<Stage> = listOf(Fog, Streets, Rail, BusStage, Facts)

    private const val PREFS = "explore"
    private val lock = Mutex()

    /**
     * Processa um dia por todas as etapas. Devolve um ponto fora dos bairros conhecidos (para
     * baixar a cidade), se houver. Dias sem pontos do app não passam por nenhuma etapa.
     * [onStage] serve para os testes verem a ordem.
     */
    suspend fun process(
        db: TrackDatabase, index: DistrictIndex, day: Long, vehicles: Boolean,
        onStage: (Stage) -> Unit = {},
    ): GeoPoint? = withContext(Dispatchers.Default) {
        lock.withLock {
            val ex = ExploreRepository.dayOf(db, day, vehicles) ?: return@withLock null
            if (ex.presence.isEmpty()) return@withLock null
            var uncovered: GeoPoint? = null
            for (stage in STAGES) {
                onStage(stage)
                val found = stage.apply(db, index, day, ex)
                if (uncovered == null) uncovered = found
            }
            uncovered
        }
    }

    /** Apaga e refaz tudo (regras novas, chave de veículos mudou, cidade nova baixada, simulação apagada). */
    suspend fun rebuild(db: TrackDatabase, index: DistrictIndex, vehicles: Boolean): List<GeoPoint> {
        lock.withLock { STAGES.forEach { it.clear(db) } }
        return ExploreRepository.days(db).mapNotNull { process(db, index, it, vehicles) }
    }

    /** Refaz uma etapa só (apaga e reaplica todos os dias), por exemplo ao desfazer uma resposta. */
    suspend fun rebuildStage(db: TrackDatabase, stage: Stage, vehicles: Boolean = false) {
        withContext(Dispatchers.Default) {
            lock.withLock {
                stage.clear(db)
                for (day in ExploreRepository.days(db)) {
                    val ex = ExploreRepository.dayOf(db, day, vehicles) ?: continue
                    if (ex.presence.isEmpty()) continue
                    stage.apply(db, DistrictIndex.EMPTY, day, ex)
                }
            }
        }
    }

    // ---- com Context (configuração, download de cidade e de ruas) ----

    /** Carrega os dados de bairros, ruas e linhas, processa o dia e pede o que faltar baixar. */
    suspend fun process(context: Context, day: Long) {
        val index = RegionRepository.load(context)
        StreetRepository.load(context, index)
        RailRepository.load(context)
        BusRepository.load(context)
        val s = context.app.settings.current()
        process(context.app.database, index, day, s.vehiclesDiscover)?.let {
            RegionRepository.request(context, it.lat, it.lon, s.regionsWifiOnly)
        }
        StreetRepository.requestIfMissing(context, s.regionsWifiOnly)
    }

    suspend fun rebuild(context: Context, index: DistrictIndex) {
        StreetRepository.load(context, index)
        RailRepository.load(context)
        BusRepository.load(context)
        val s = context.app.settings.current()
        rebuild(context.app.database, index, s.vehiclesDiscover).firstOrNull()?.let {
            RegionRepository.request(context, it.lat, it.lon, s.regionsWifiOnly)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("version", ExploreRepository.VERSION).putBoolean("vehicles", s.vehiclesDiscover).apply()
    }

    suspend fun rebuild(context: Context) = rebuild(context, RegionRepository.load(context))

    /** Na abertura: refaz se as regras ou a chave de veículos mudaram. */
    suspend fun ensureFresh(context: Context) {
        val index = RegionRepository.load(context)
        val s = context.app.settings.current()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt("version", 0) != ExploreRepository.VERSION || prefs.getBoolean("vehicles", false) != s.vehiclesDiscover) {
            rebuild(context, index)
        } else {
            StreetRepository.load(context, index)
        }
        StreetRepository.requestIfMissing(context, s.regionsWifiOnly)
        RailRepository.ensureFresh(context)
        BusRepository.ensureFresh(context)
        ProfileRepository.ensureFresh(context)
    }
}
