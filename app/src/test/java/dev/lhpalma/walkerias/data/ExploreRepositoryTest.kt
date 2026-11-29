package dev.lhpalma.walkerias.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.data.streets.RawStreet
import dev.lhpalma.walkerias.data.streets.StreetCodec
import dev.lhpalma.walkerias.data.streets.StreetRepository
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.DistrictSet
import dev.lhpalma.walkerias.domain.streets.StreetRules
import dev.lhpalma.walkerias.domain.streets.StreetWay
import dev.lhpalma.walkerias.testutil.Track
import dev.lhpalma.walkerias.testutil.squareDistrict
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExploreRepositoryTest {
    private lateinit var db: TrackDatabase

    // bairro de 1 km com o MASP perto do canto sudoeste; 625 quadrados → 2% = 13
    private val home = squareDistrict(10, "Casa", Track.BASE_LAT - 0.001, Track.BASE_LON - 0.001, 1000.0)
    private val index = DistrictIndex(listOf(DistrictSet("Teste", 1, 9, listOf(home))))

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TrackDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private suspend fun save(t: Track, mode: String) {
        db.trackDao().insertAll(t.points)
        db.timelineDao().insertSegments(listOf(ActivitySegment(startMillis = t.points.first().timestamp, endMillis = t.now, day = t.day, distanceMeters = 0.0, mode = mode, source = PointSource.APP)))
    }

    @Test
    fun caminhadaLiberaEVisita() = runTest {
        val t = Track().apply { at(); north(500.0, steps = 50, stepSeconds = 8) }
        save(t, Modes.WALKING)
        assertNull(ExploreRepository.processDay(db, index, t.day, vehicles = false))
        val counts = db.exploreDao().districtCounts().single()
        assertEquals(10L, counts.district)
        assertTrue(counts.path >= 13)
        val v = db.exploreDao().visit(10)
        assertNotNull(v?.visitedMillis)
        assertNotNull(v?.passedMillis)
    }

    @Test
    fun onibusSoPassa() = runTest {
        val t = Track().apply { at(); north(500.0, steps = 50, stepSeconds = 8) }
        save(t, Modes.BUS)
        ExploreRepository.processDay(db, index, t.day, vehicles = false)
        assertTrue(db.exploreDao().cellIds().isEmpty())
        val v = db.exploreDao().visit(10)
        assertNull(v?.visitedMillis)
        assertNotNull(v?.passedMillis)
    }

    @Test
    fun foraDosBairrosPedeACidade() = runTest {
        val t = Track().apply { north(3000.0, steps = 1, stepSeconds = 8); north(200.0, steps = 20, stepSeconds = 8) }
        save(t, Modes.WALKING)
        assertNotNull(ExploreRepository.processDay(db, index, t.day, vehicles = false))
        assertEquals(listOf(0L), db.exploreDao().districtCounts().map { it.district }.distinct())
    }

    @Test
    fun caminhadaMarcaAsRuas() = runTest {
        // rua de 500 m para o norte, a partir do MASP, dentro do bairro
        val w = StreetWay(
            doubleArrayOf(Track.BASE_LAT, Track.BASE_LAT + 500 / Track.METERS_PER_DEG_LAT), doubleArrayOf(Track.BASE_LON, Track.BASE_LON),
        )
        val set = StreetCodec.build(10, listOf(RawStreet("Rua Teste", listOf(w))), home)
        StreetRepository.setForTest(mapOf(10L to set))
        try {
            val t = Track().apply { at(); north(500.0, steps = 50, stepSeconds = 8) }
            save(t, Modes.WALKING)
            ExploreRepository.processDay(db, index, t.day, vehicles = false)
            val row = db.exploreDao().streetProgress(10).single()
            assertTrue(StreetRules.discovered(row.walked, set.streets[0].samples))
            // refazer o bairro dá o mesmo
            StreetRepository.rebuildDistrict(db, set, vehicles = false)
            assertEquals(row.walked, db.exploreDao().streetProgress(10).single().walked)
        } finally {
            StreetRepository.setForTest(emptyMap())
        }
    }

    @Test
    fun refazerDaOMesmoResultado() = runTest {
        val t = Track().apply { at(); north(500.0, steps = 50, stepSeconds = 8) }
        save(t, Modes.WALKING)
        ExploreRepository.processDay(db, index, t.day, vehicles = false)
        val before = db.exploreDao().cellIds().sorted()
        ExploreRepository.rebuild(db, index, vehicles = false)
        assertEquals(before, db.exploreDao().cellIds().sorted())
    }
}
