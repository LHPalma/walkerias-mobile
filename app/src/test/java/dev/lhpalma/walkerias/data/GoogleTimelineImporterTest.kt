package dev.lhpalma.walkerias.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** Os arquivos em test/resources/timeline são sintéticos, no formato de cada export. */
@RunWith(AndroidJUnit4::class)
class GoogleTimelineImporterTest {
    private lateinit var db: TrackDatabase
    private val mar10 = LocalDate.of(2026, 3, 10).toEpochDay()
    private val mar11 = LocalDate.of(2026, 3, 11).toEpochDay()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TrackDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun fixture(name: String) = javaClass.getResourceAsStream("/timeline/$name")!!

    @Test
    fun exportDoAndroid() = runTest {
        val r = GoogleTimelineImporter.import(fixture("ondevice.json"), db)
        // 08:00, 08:05 (sinal bruto), 08:10, 08:40, 13:20 (meio da visita), 18:00. Horários repetidos viram um ponto só.
        assertEquals(6, r.points)
        assertEquals(1, r.days)
        assertEquals(LocalDate.of(2026, 3, 10), r.firstDay)

        val pts = db.trackDao().pointsOfDay(mar10)
        assertTrue(pts.all { it.source == PointSource.GOOGLE })
        assertEquals(12f, pts.first { it.speed == 1.4f }.accuracy)

        val seg = db.timelineDao().segmentsOf(mar10, PointSource.GOOGLE).single()
        assertEquals("IN_BUS", seg.mode)
        assertEquals(2_600.0, seg.distanceMeters, 0.0)
        assertEquals(30 * 60_000L, seg.endMillis - seg.startMillis)

        val visit = db.timelineDao().observeVisits(mar10, mar10).first().single()
        assertEquals("INFERRED_WORK", visit.semanticType)
        assertEquals("ChIJ_teste", visit.placeId)
        assertEquals(-23.5503, visit.lat, 1e-9)
    }

    @Test
    fun exportDoIphone() = runTest {
        val r = GoogleTimelineImporter.import(fixture("iphone.json"), db)
        // 09:00 e 09:30 (trajeto por minutos), 10:00, 11:00, 12:00 (visita), 12:20 (fim do deslocamento).
        assertEquals(6, r.points)
        val seg = db.timelineDao().segmentsOf(mar11, PointSource.GOOGLE).single()
        // O iPhone grava números como texto e o tipo em minúsculas.
        assertEquals(2_500.0, seg.distanceMeters, 0.0)
        assertEquals("WALKING", seg.mode)
    }

    @Test
    fun takeoutAntigo() = runTest {
        val r = GoogleTimelineImporter.import(fixture("takeout.json"), db)
        assertEquals(2, r.points)
        assertEquals(LocalDate.of(2019, 5, 1), r.firstDay)
        val pts = db.trackDao().pointsOfDay(LocalDate.of(2019, 5, 1).toEpochDay())
        assertEquals(-23.5614, pts[0].lat, 1e-9)
        assertEquals(15f, pts[0].accuracy)
    }

    @Test
    fun arquivoInvalido() = runTest {
        try {
            GoogleTimelineImporter.import(fixture("invalid.json"), db)
            fail("deveria recusar")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("export"))
        }
        try {
            GoogleTimelineImporter.import("[]".byteInputStream(), db)
            fail("deveria recusar")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("Nenhum ponto"))
        }
    }

    @Test
    fun diaGravadoPeloAppNaoESobrescrito() = runTest {
        val app = TrackPoint(timestamp = 1, day = mar10, lat = 0.0, lon = 0.0, accuracy = 5f, speed = null, source = PointSource.APP)
        db.trackDao().insert(app)
        val r = GoogleTimelineImporter.import(fixture("ondevice.json"), db)
        assertEquals(0, r.points)
        assertEquals(1, r.skippedDays)
        assertEquals(listOf(app.copy(id = 1)), db.trackDao().pointsOfDay(mar10))
        assertTrue(db.timelineDao().segmentsOf(mar10, PointSource.GOOGLE).isEmpty())
    }

    @Test
    fun importarDeNovoNaoDuplica() = runTest {
        GoogleTimelineImporter.import(fixture("ondevice.json"), db)
        GoogleTimelineImporter.import(fixture("ondevice.json"), db)
        assertEquals(6, db.trackDao().pointsOfDay(mar10).size)
        assertEquals(1, db.timelineDao().segmentsOf(mar10, PointSource.GOOGLE).size)
        assertEquals(1, db.timelineDao().observeVisits(mar10, mar10).first().size)
    }
}
