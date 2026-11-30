package dev.lhpalma.walkerias.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Quadrado de ~40 m já liberado (ver ExploreGrid). [kind]: 0 = pelo caminho, 1 = miolo de quadra fechado. */
@Entity(tableName = "explored_cells", indices = [Index("district")])
data class ExploredCell(
    @PrimaryKey val id: Long,
    /** Id OSM do bairro onde cai o centro do quadrado (0 = fora dos bairros baixados). */
    val district: Long,
    val kind: Int,
    val firstMillis: Long,
)

/** Presença em cada bairro: quando contou como visitado e quando você só passou. */
@Entity(tableName = "district_visits")
data class DistrictVisit(
    @PrimaryKey val district: Long,
    val visitedMillis: Long? = null,
    val passedMillis: Long? = null,
)

data class DistrictCount(val district: Long, val cells: Int, val path: Int)

/**
 * Quanto de uma rua já foi andado: [bits] marca as amostras (ver StreetSampler) pelo índice.
 * [street] é a posição da rua no arquivo de ruas do bairro.
 */
@Entity(tableName = "street_progress", primaryKeys = ["district", "street"])
data class StreetProgress(
    val district: Long,
    val street: Int,
    val bits: ByteArray,
    val walked: Int,
) {
    override fun equals(other: Any?) = other is StreetProgress && other.district == district && other.street == street &&
        other.walked == walked && other.bits.contentEquals(bits)
    override fun hashCode() = (district * 31 + street).hashCode() * 31 + bits.contentHashCode()
}

@Dao
interface ExploreDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCells(cells: List<ExploredCell>)

    @Query("SELECT id FROM explored_cells")
    suspend fun cellIds(): List<Long>

    @Query("SELECT id FROM explored_cells")
    fun observeCellIds(): Flow<List<Long>>

    @Query("SELECT COUNT(*) FROM explored_cells")
    fun observeCellCount(): Flow<Int>

    @Query("SELECT district, COUNT(*) AS cells, SUM(CASE WHEN kind = 0 THEN 1 ELSE 0 END) AS path FROM explored_cells GROUP BY district")
    suspend fun districtCounts(): List<DistrictCount>

    @Query("SELECT district, COUNT(*) AS cells, SUM(CASE WHEN kind = 0 THEN 1 ELSE 0 END) AS path FROM explored_cells GROUP BY district")
    fun observeDistrictCounts(): Flow<List<DistrictCount>>

    @Query("DELETE FROM explored_cells")
    suspend fun clearCells()

    @Query("SELECT * FROM district_visits WHERE district = :id")
    suspend fun visit(id: Long): DistrictVisit?

    @Upsert
    suspend fun upsertVisit(v: DistrictVisit)

    @Query("SELECT * FROM district_visits")
    fun observeVisits(): Flow<List<DistrictVisit>>

    @Query("SELECT * FROM district_visits")
    suspend fun visits(): List<DistrictVisit>

    @Query("DELETE FROM district_visits")
    suspend fun clearVisits()

    @Query("SELECT * FROM street_progress WHERE district = :district")
    suspend fun streetProgress(district: Long): List<StreetProgress>

    @Query("SELECT * FROM street_progress")
    fun observeStreetProgress(): Flow<List<StreetProgress>>

    @Upsert
    suspend fun upsertStreets(items: List<StreetProgress>)

    @Query("DELETE FROM street_progress WHERE district = :district")
    suspend fun clearStreets(district: Long)

    @Query("DELETE FROM street_progress")
    suspend fun clearAllStreets()
}
