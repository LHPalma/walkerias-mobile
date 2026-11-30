package dev.lhpalma.walkerias.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Um deslocamento com meio de transporte. Vem do Timeline do Google ou da detecção do próprio
 * app (source "app"/"demo"), que grava a confiança e respeita as correções manuais.
 */
@Entity(tableName = "activity_segments", indices = [Index("day")])
data class ActivitySegment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMillis: Long,
    val endMillis: Long,
    /** Dia local do início (LocalDate.toEpochDay). */
    val day: Long,
    val distanceMeters: Double,
    /** Tipo como o Google grava: WALKING, IN_BUS, IN_SUBWAY… */
    val mode: String,
    val source: String = PointSource.GOOGLE,
    /** 0..1. O Google não informa: fica 1. */
    @ColumnInfo(defaultValue = "1.0") val confidence: Float = 1f,
    /** Corrigido à mão: a detecção automática não sobrescreve. */
    @ColumnInfo(defaultValue = "0") val manual: Boolean = false,
)

/**
 * Evento da Activity Transition API: o Android avisa quando você começa (enter) ou para (exit)
 * de andar, correr, pedalar, estar num veículo ou ficar parado.
 */
@Entity(tableName = "motion_hints", indices = [Index("timestamp")])
data class MotionHintEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    /** STILL, WALKING, RUNNING, BICYCLE ou VEHICLE. */
    val type: String,
    val enter: Boolean,
)

/** Uma visita a um lugar (parada), com o tipo que o Google inferiu (HOME, WORK…). */
@Entity(tableName = "visits", indices = [Index("day")])
data class Visit(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startMillis: Long,
    val endMillis: Long,
    val day: Long,
    val lat: Double,
    val lon: Double,
    val semanticType: String?,
    val placeId: String?,
    val source: String = PointSource.GOOGLE,
)

/** Cache dos nomes de lugar (bairro e cidade) obtidos pelo geocodificador do Android. */
@Entity(tableName = "place_names")
data class PlaceName(
    /** Coordenada arredondada, ex. "-23.618,-46.590". */
    @PrimaryKey val key: String,
    val area: String?,
    val city: String?,
)

@Dao
interface TimelineDao {
    @Insert
    suspend fun insertSegments(items: List<ActivitySegment>)

    @Insert
    suspend fun insertVisits(items: List<Visit>)

    @Query("DELETE FROM activity_segments WHERE source = :source")
    suspend fun deleteSegmentsBySource(source: String)

    @Query("DELETE FROM visits WHERE source = :source")
    suspend fun deleteVisitsBySource(source: String)

    @Query("DELETE FROM activity_segments")
    suspend fun deleteAllSegments()

    @Query("DELETE FROM visits")
    suspend fun deleteAllVisits()

    @Query("SELECT * FROM activity_segments WHERE day BETWEEN :from AND :to ORDER BY startMillis")
    fun observeSegments(from: Long, to: Long): Flow<List<ActivitySegment>>

    @Query("SELECT * FROM visits WHERE day BETWEEN :from AND :to ORDER BY startMillis")
    fun observeVisits(from: Long, to: Long): Flow<List<Visit>>

    @Query("SELECT * FROM activity_segments WHERE day = :day AND source = :source ORDER BY startMillis")
    suspend fun segmentsOf(day: Long, source: String): List<ActivitySegment>

    @Query("DELETE FROM activity_segments WHERE day = :day AND source = :source AND manual = 0")
    suspend fun deleteAutoSegments(day: Long, source: String)

    @Query("DELETE FROM activity_segments WHERE day = :day AND source = :source")
    suspend fun deleteSegmentsOfDay(day: Long, source: String)

    @Query("SELECT DISTINCT day FROM activity_segments WHERE source = :source")
    suspend fun daysWithSegments(source: String): List<Long>

    /** Correção manual do meio de transporte. */
    @Query("UPDATE activity_segments SET mode = :mode, manual = 1, confidence = 1.0 WHERE id = :id")
    suspend fun correctMode(id: Long, mode: String)

    @Query("SELECT day FROM activity_segments WHERE id = :id")
    suspend fun dayOf(id: Long): Long?

    @Update
    suspend fun updateSegment(segment: ActivitySegment)

    @Insert
    suspend fun insertHints(items: List<MotionHintEntity>)

    @Query("SELECT * FROM motion_hints WHERE timestamp BETWEEN :from AND :to ORDER BY timestamp")
    suspend fun hintsBetween(from: Long, to: Long): List<MotionHintEntity>

    @Query("DELETE FROM motion_hints")
    suspend fun deleteAllHints()

    @Query("SELECT * FROM place_names WHERE `key` = :key")
    suspend fun placeName(key: String): PlaceName?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePlaceName(name: PlaceName)
}
