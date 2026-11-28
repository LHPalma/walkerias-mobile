package dev.lhpalma.walkerias.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Um deslocamento com meio de transporte (vem do Timeline do Google: a pé, ônibus, metrô…). */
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

    @Query("SELECT * FROM place_names WHERE `key` = :key")
    suspend fun placeName(key: String): PlaceName?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePlaceName(name: PlaceName)
}
