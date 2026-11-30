package dev.lhpalma.walkerias.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import dev.lhpalma.walkerias.data.bus.BusCheckInRow
import dev.lhpalma.walkerias.data.bus.BusDao
import dev.lhpalma.walkerias.data.bus.BusDecision
import dev.lhpalma.walkerias.data.bus.BusHopDone
import dev.lhpalma.walkerias.data.bus.BusPending
import dev.lhpalma.walkerias.data.bus.BusStopVisit
import dev.lhpalma.walkerias.data.hotspots.HotspotCheckIn
import dev.lhpalma.walkerias.data.hotspots.HotspotDao
import dev.lhpalma.walkerias.data.profile.AchievementUnlock
import dev.lhpalma.walkerias.data.profile.DayFactRow
import dev.lhpalma.walkerias.data.profile.ProfileDao
import dev.lhpalma.walkerias.data.rail.RailDao
import dev.lhpalma.walkerias.data.rail.RailHopDone
import dev.lhpalma.walkerias.data.rail.RailStationVisit
import kotlinx.coroutines.flow.Flow

/** De onde veio o ponto. A v2 vai gravar "google" ao importar o Timeline. */
object PointSource {
    const val APP = "app"
    const val GOOGLE = "google"
    /** Pontos do modo de simulação. */
    const val DEMO = "demo"
}

@Entity(
    tableName = "track_points",
    indices = [Index("day"), Index("timestamp")]
)
data class TrackPoint(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Epoch millis UTC. */
    val timestamp: Long,
    /** Dia local (LocalDate.toEpochDay) em que o ponto foi gravado. */
    val day: Long,
    val lat: Double,
    val lon: Double,
    val accuracy: Float,
    val speed: Float?,
    val source: String = PointSource.APP,
)

data class DayCount(val day: Long, val points: Int)

@Dao
interface TrackDao {
    @Insert
    suspend fun insert(point: TrackPoint)

    @Insert
    suspend fun insertAll(points: List<TrackPoint>)

    @Query("SELECT * FROM track_points WHERE day = :day ORDER BY timestamp")
    fun observeDay(day: Long): Flow<List<TrackPoint>>

    @Query("SELECT * FROM track_points WHERE source != 'google' ORDER BY timestamp DESC LIMIT 1")
    suspend fun latest(): TrackPoint?

    @Query("SELECT * FROM track_points WHERE day = :day ORDER BY timestamp")
    suspend fun pointsOfDay(day: Long): List<TrackPoint>

    @Query("SELECT * FROM track_points WHERE day BETWEEN :from AND :to ORDER BY timestamp")
    fun observeRange(from: Long, to: Long): Flow<List<TrackPoint>>

    @Query("SELECT day, COUNT(*) AS points FROM track_points GROUP BY day ORDER BY day")
    fun observeDayCounts(): Flow<List<DayCount>>

    @Query("DELETE FROM track_points")
    suspend fun deleteAll()

    @Query("DELETE FROM track_points WHERE source = :source")
    suspend fun deleteBySource(source: String)

    /** Dias com pontos do app ou da simulação (o histórico do Google não entra no perfil). */
    @Query("SELECT DISTINCT day FROM track_points WHERE source IN ('app', 'demo') ORDER BY day")
    fun observeAppDays(): Flow<List<Long>>

    @Query("SELECT DISTINCT day FROM track_points WHERE source = :source")
    suspend fun daysWithSource(source: String): List<Long>

    @Query("DELETE FROM track_points WHERE source = :source AND day = :day")
    suspend fun deleteBySourceAndDay(source: String, day: Long)
}

@Database(
    entities = [TrackPoint::class, ActivitySegment::class, Visit::class, PlaceName::class, MotionHintEntity::class, ExploredCell::class, DistrictVisit::class, StreetProgress::class, HotspotCheckIn::class,
        RailStationVisit::class, RailHopDone::class, DayFactRow::class, AchievementUnlock::class,
        BusStopVisit::class, BusHopDone::class, BusPending::class, BusDecision::class, BusCheckInRow::class],
    version = 11,
    exportSchema = true,
    // v2: deslocamentos com meio de transporte, visitas e cache de nomes (tabelas novas).
    // v4: exploração (quadrados liberados e presença nos bairros).
    // v5: ruas andadas.
    // v6: check-ins nos hotspots.
    // v7: coleção de linhas (estações e trechos).
    // v8: perfil (fatos do dia e conquistas desbloqueadas).
    // v9: coleção de ônibus (pontos, trechos, a confirmar, respostas e check-ins).
    // v10: nome da linha nas respostas "outro ônibus".
    // v11: começo e fim das viagens a confirmar (para procurar a linha).
    // v3: confiança e correção manual nos deslocamentos; eventos de movimento do Android.
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11)],
)
abstract class TrackDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun timelineDao(): TimelineDao
    abstract fun exploreDao(): ExploreDao
    abstract fun hotspotDao(): HotspotDao
    abstract fun railDao(): RailDao
    abstract fun profileDao(): ProfileDao
    abstract fun busDao(): BusDao

    companion object {
        @Volatile private var instance: TrackDatabase? = null

        fun get(context: Context): TrackDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TrackDatabase::class.java,
                    "walkerias.db"
                ).build().also { instance = it }
            }
    }
}
