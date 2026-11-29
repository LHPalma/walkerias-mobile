package dev.lhpalma.walkerias.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.location.SyntheticDay
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DaoTest {
    private lateinit var db: TrackDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TrackDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun seg(day: Long, start: Long, manual: Boolean, source: String = PointSource.APP) =
        ActivitySegment(startMillis = start, endMillis = start + 60_000, day = day, distanceMeters = 100.0, mode = Modes.VEHICLE, source = source, confidence = 0.5f, manual = manual)

    @Test
    fun apagarAutomaticosMantemCorrigidos() = runTest {
        val t = db.timelineDao()
        t.insertSegments(listOf(seg(1, 0, false), seg(1, 100_000, true), seg(2, 0, false), seg(1, 200_000, false, PointSource.DEMO)))
        t.deleteAutoSegments(1, PointSource.APP)
        assertEquals(listOf(true), t.segmentsOf(1, PointSource.APP).map { it.manual })
        assertEquals(1, t.segmentsOf(2, PointSource.APP).size)
        assertEquals(1, t.segmentsOf(1, PointSource.DEMO).size)
    }

    @Test
    fun correcaoMarcaManualEConfiancaCheia() = runTest {
        val t = db.timelineDao()
        t.insertSegments(listOf(seg(1, 0, false)))
        val id = t.segmentsOf(1, PointSource.APP).single().id
        t.correctMode(id, Modes.BUS)
        val s = t.segmentsOf(1, PointSource.APP).single()
        assertEquals(Modes.BUS, s.mode)
        assertTrue(s.manual)
        assertEquals(1f, s.confidence)
    }

    @Test
    fun dicasNoIntervaloEmOrdem() = runTest {
        val t = db.timelineDao()
        t.insertHints(listOf(MotionHintEntity(timestamp = 300, type = "VEHICLE", enter = true), MotionHintEntity(timestamp = 100, type = "WALKING", enter = true), MotionHintEntity(timestamp = 900, type = "STILL", enter = true)))
        assertEquals(listOf(100L, 300L), t.hintsBetween(0, 500).map { it.timestamp })
    }

    @Test
    fun apagarSimulacaoDeUmDiaSo() = runTest {
        val d = db.trackDao()
        fun p(day: Long, source: String) = TrackPoint(timestamp = day * 1000 + source.length, day = day, lat = 0.0, lon = 0.0, accuracy = 5f, speed = null, source = source)
        d.insertAll(listOf(p(1, PointSource.DEMO), p(2, PointSource.DEMO), p(1, PointSource.APP)))
        d.deleteBySourceAndDay(PointSource.DEMO, 1)
        assertEquals(listOf(PointSource.APP), d.pointsOfDay(1).map { it.source })
        assertEquals(listOf(2L), d.daysWithSource(PointSource.DEMO))
    }
}

@RunWith(AndroidJUnit4::class)
class ModeRepositoryTest {
    private lateinit var db: TrackDatabase
    private val day = 20_600L

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TrackDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private suspend fun seed() {
        db.trackDao().insertAll(SyntheticDay.commute(day * 86_400_000L + 10 * 3_600_000L, day, source = PointSource.DEMO))
    }

    @Test
    fun detectaEGravaODia() = runTest {
        seed()
        ModeRepository.detectDay(db, day)
        val segs = db.timelineDao().segmentsOf(day, PointSource.DEMO)
        assertEquals(listOf(Modes.WALKING, Modes.VEHICLE, Modes.WALKING, Modes.SUBWAY, Modes.WALKING), segs.map { it.mode })
        assertTrue(segs.none { it.manual })
    }

    @Test
    fun correcaoSobreviveAoReprocessamentoSemDuplicar() = runTest {
        seed()
        ModeRepository.detectDay(db, day)
        val bus = db.timelineDao().segmentsOf(day, PointSource.DEMO).first { it.mode == Modes.VEHICLE }
        db.timelineDao().correctMode(bus.id, Modes.BUS)
        ModeRepository.detectDay(db, day)
        ModeRepository.detectDay(db, day)
        val segs = db.timelineDao().segmentsOf(day, PointSource.DEMO)
        assertEquals(listOf(Modes.WALKING, Modes.BUS, Modes.WALKING, Modes.SUBWAY, Modes.WALKING), segs.map { it.mode })
        assertEquals(1, segs.count { it.manual })
    }

    @Test
    fun backfillSoRodaOQueFalta() = runTest {
        seed()
        assertEquals(1, ModeRepository.backfill(db, all = false))
        assertEquals(0, ModeRepository.backfill(db, all = false))
        assertEquals(1, ModeRepository.backfill(db, all = true))
    }

    @Test
    fun diaSemPontosLimpaOsAutomaticos() = runTest {
        seed()
        ModeRepository.detectDay(db, day)
        db.trackDao().deleteBySource(PointSource.DEMO)
        ModeRepository.detectDay(db, day)
        assertTrue(db.timelineDao().segmentsOf(day, PointSource.DEMO).isEmpty())
    }
}

/** As migrações automáticas do Room com os esquemas exportados em app/schemas. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val name = "migration-test"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), TrackDatabase::class.java)

    @Test
    fun v1ParaV3MantemOsPontos() {
        helper.createDatabase(name, 1).apply {
            execSQL("INSERT INTO track_points (timestamp, day, lat, lon, accuracy, speed, source) VALUES (1000, 5, -23.5, -46.6, 8.0, NULL, 'app')")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 3, true)
        db.query("SELECT lat, source FROM track_points").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(-23.5, c.getDouble(0), 1e-9)
            assertEquals("app", c.getString(1))
        }
        db.close()
    }

    @Test
    fun v2ParaV3TrechosGanhamPadroes() {
        helper.createDatabase(name, 2).apply {
            execSQL("INSERT INTO activity_segments (startMillis, endMillis, day, distanceMeters, mode, source) VALUES (0, 60000, 5, 1200.0, 'IN_BUS', 'google')")
            close()
        }
        val db = helper.runMigrationsAndValidate(name, 3, true)
        db.query("SELECT confidence, manual FROM activity_segments").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1.0, c.getDouble(0), 1e-9)
            assertEquals(0, c.getInt(1))
        }
        db.query("SELECT COUNT(*) FROM motion_hints").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.close()
    }
}

@RunWith(AndroidJUnit4::class)
class MigrationV4Test {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), TrackDatabase::class.java)

    @Test
    fun v3ParaV4CriaTabelasDaExploracao() {
        helper.createDatabase("mig4", 3).apply {
            execSQL("INSERT INTO track_points (timestamp, day, lat, lon, accuracy, speed, source) VALUES (1000, 5, -23.5, -46.6, 8.0, NULL, 'app')")
            close()
        }
        val db = helper.runMigrationsAndValidate("mig4", 4, true)
        db.query("SELECT COUNT(*) FROM track_points").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM explored_cells").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM district_visits").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.close()
    }
}

@RunWith(AndroidJUnit4::class)
class MigrationV5Test {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), TrackDatabase::class.java)

    @Test
    fun v4ParaV5CriaATabelaDeRuas() {
        helper.createDatabase("mig5", 4).apply {
            execSQL("INSERT INTO explored_cells (id, district, kind, firstMillis) VALUES (1, 2, 0, 3)")
            close()
        }
        val db = helper.runMigrationsAndValidate("mig5", 5, true)
        db.query("SELECT COUNT(*) FROM explored_cells").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM street_progress").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.close()
    }
}

@RunWith(AndroidJUnit4::class)
class MigrationV6Test {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), TrackDatabase::class.java)

    @Test
    fun v5ParaV6CriaOsCheckIns() {
        helper.createDatabase("mig6", 5).close()
        val db = helper.runMigrationsAndValidate("mig6", 6, true)
        db.query("SELECT COUNT(*) FROM hotspot_checkins").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.close()
    }
}

@RunWith(AndroidJUnit4::class)
class MigrationV7Test {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), TrackDatabase::class.java)

    @Test
    fun v6ParaV7CriaAColecaoDeLinhas() {
        helper.createDatabase("mig7", 6).close()
        val db = helper.runMigrationsAndValidate("mig7", 7, true)
        db.query("SELECT COUNT(*) FROM rail_stations").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM rail_hops").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.close()
    }
}
