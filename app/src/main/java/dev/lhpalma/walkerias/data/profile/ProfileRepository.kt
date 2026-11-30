package dev.lhpalma.walkerias.data.profile

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.ExploreRepository
import dev.lhpalma.walkerias.data.TrackDatabase
import dev.lhpalma.walkerias.data.rail.RailRepository
import dev.lhpalma.walkerias.domain.profile.DayFacts
import dev.lhpalma.walkerias.domain.profile.DayFactsCalc
import kotlinx.coroutines.flow.Flow

/** Fatos de um dia (ver [DayFacts]). Refeitos junto com a exploração. */
@Entity(tableName = "day_facts")
data class DayFactRow(
    @PrimaryKey val day: Long,
    val walkM: Double,
    val earlyWalk: Boolean,
    val nightWalk: Boolean,
    val loopWalk: Boolean,
    val railTransfer: Boolean,
    val railEndToEnd: Boolean,
    val railMaxStations: Int,
) {
    fun toFacts() = DayFacts(day, walkM, earlyWalk, nightWalk, loopWalk, railTransfer, railEndToEnd, railMaxStations)

    companion object {
        fun of(f: DayFacts) = DayFactRow(f.day, f.walkM, f.earlyWalk, f.nightWalk, f.loopWalk, f.railTransfer, f.railEndToEnd, f.railMaxStations)
    }
}

/** Quando cada conquista foi desbloqueada. Refazer a exploração não apaga; só apagar o histórico. */
@Entity(tableName = "achievement_unlocks")
data class AchievementUnlock(@PrimaryKey val id: String, val unlockedMillis: Long)

@Dao
interface ProfileDao {
    @Upsert suspend fun upsertFacts(row: DayFactRow)
    @Query("SELECT * FROM day_facts ORDER BY day") fun observeFacts(): Flow<List<DayFactRow>>
    @Query("SELECT * FROM day_facts WHERE day = :day") suspend fun facts(day: Long): DayFactRow?
    @Query("DELETE FROM day_facts") suspend fun clearFacts()

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun unlock(rows: List<AchievementUnlock>)
    @Query("SELECT * FROM achievement_unlocks") fun observeUnlocks(): Flow<List<AchievementUnlock>>
    @Query("DELETE FROM achievement_unlocks") suspend fun clearUnlocks()
}

object ProfileRepository {
    /** Mude quando a regra dos fatos mudar: o app refaz os fatos de todos os dias. */
    const val VERSION = 1
    private const val PREFS = "profile"

    /** Calcula e grava os fatos de um dia (as linhas precisam estar carregadas para as viagens). */
    suspend fun applyDay(db: TrackDatabase, day: Long) {
        val points = db.trackDao().pointsOfDay(day).filter { it.source in ExploreRepository.SOURCES }
        if (points.isEmpty()) return
        val segments = ExploreRepository.SOURCES.flatMap { db.timelineDao().segmentsOf(day, it) }
        db.profileDao().upsertFacts(DayFactRow.of(DayFactsCalc.of(day, points, segments, RailRepository.network.value)))
    }

    suspend fun clear(db: TrackDatabase) = db.profileDao().clearFacts()

    /** Na abertura: os fatos são novos (ou a regra mudou), então calcula para todos os dias. */
    suspend fun ensureFresh(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt("version", 0) == VERSION) return
        RailRepository.load(context)
        val db = context.app.database
        clear(db)
        for (day in ExploreRepository.days(db)) applyDay(db, day)
        prefs.edit().putInt("version", VERSION).apply()
    }
}
