package dev.lhpalma.walkerias.data.hotspots

import android.annotation.SuppressLint
import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import dev.lhpalma.walkerias.domain.hotspots.CheckIn
import dev.lhpalma.walkerias.domain.hotspots.CheckInResult
import dev.lhpalma.walkerias.domain.hotspots.Hotspot
import dev.lhpalma.walkerias.domain.hotspots.HotspotKind
import dev.lhpalma.walkerias.location.Permissions
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** Um check-in feito num hotspot. */
@Entity(tableName = "hotspot_checkins", indices = [Index("hotspot")])
data class HotspotCheckIn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Id OSM do lugar ("n123", "w456", "r789"). */
    val hotspot: String,
    val millis: Long,
    val lat: Double,
    val lon: Double,
    val accuracy: Float,
)

data class HotspotCount(val hotspot: String, val total: Int, val lastMillis: Long)

@Dao
interface HotspotDao {
    @Insert
    suspend fun insert(c: HotspotCheckIn)

    @Query("SELECT MAX(millis) FROM hotspot_checkins WHERE hotspot = :id")
    suspend fun lastFor(id: String): Long?

    @Query("SELECT hotspot, COUNT(*) AS total, MAX(millis) AS lastMillis FROM hotspot_checkins GROUP BY hotspot")
    fun observeCounts(): Flow<List<HotspotCount>>

    @Query("DELETE FROM hotspot_checkins")
    suspend fun clear()
}

/** Lê o arquivo de hotspots: `{"v":1,"city","osm","points":[{"id","n","k","l":[lat,lon],"r"?,"wd"?,"wp"?}]}`. */
object HotspotCodec {
    fun decode(text: String): List<Hotspot> {
        val arr = JSONObject(text).getJSONArray("points")
        return (0 until arr.length()).map { i ->
            val p = arr.getJSONObject(i)
            val l = p.getJSONArray("l")
            Hotspot(
                id = p.getString("id"), name = p.getString("n"), kind = HotspotKind.of(p.optString("k")),
                lat = l.getDouble(0), lon = l.getDouble(1),
                radiusM = if (p.has("r")) p.getInt("r") else null,
                wikidata = p.optString("wd").ifBlank { null }, wikipedia = p.optString("wp").ifBlank { null },
            )
        }
    }
}

/**
 * Hotspots. Por enquanto só São Paulo, embutido no APK (ver tools/hotspots). Arquivos de
 * outras cidades na pasta `files/hotspots` já são lidos, para quando o download existir
 * (issue #2).
 */
object HotspotRepository {
    private const val ASSET = "hotspots/sao-paulo.json"
    private const val DIR = "hotspots"

    private val _points = MutableStateFlow<List<Hotspot>>(emptyList())
    val points: StateFlow<List<Hotspot>> = _points
    @Volatile private var loaded = false

    suspend fun load(context: Context): List<Hotspot> = withContext(Dispatchers.IO) {
        if (loaded) return@withContext _points.value
        val byId = LinkedHashMap<String, Hotspot>()
        runCatching { context.assets.open(ASSET).use { HotspotCodec.decode(it.readBytes().toString(Charsets.UTF_8)) } }
            .getOrNull()?.forEach { byId[it.id] = it }
        File(context.filesDir, DIR).listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
            runCatching { HotspotCodec.decode(f.readText()) }.getOrNull()?.forEach { byId[it.id] = it }
        }
        _points.value = byId.values.toList()
        loaded = true
        _points.value
    }

    /** Tenta o check-in com a posição de agora (GPS ligado na hora, até 15 s). */
    @SuppressLint("MissingPermission")
    suspend fun checkIn(context: Context, dao: HotspotDao, h: Hotspot): CheckInResult {
        if (!Permissions.hasFine(context)) return CheckInResult.NoPermission
        val client = LocationServices.getFusedLocationProviderClient(context)
        val cts = CancellationTokenSource()
        val loc = withTimeoutOrNull(15_000) {
            runCatching { client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token).await() }.getOrNull()
        }
        if (loc == null) { cts.cancel(); return CheckInResult.NoLocation }
        val now = System.currentTimeMillis()
        val r = CheckIn.decide(h, loc.latitude, loc.longitude, loc.accuracy, now, dao.lastFor(h.id))
        if (r == CheckInResult.Done) dao.insert(HotspotCheckIn(hotspot = h.id, millis = now, lat = loc.latitude, lon = loc.longitude, accuracy = loc.accuracy))
        return r
    }

}
