package dev.lhpalma.walkerias.data.bus

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.DayProcessor
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.data.Summaries
import dev.lhpalma.walkerias.data.TrackDatabase
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.bus.BusCustomLine
import dev.lhpalma.walkerias.domain.bus.BusNetwork
import dev.lhpalma.walkerias.domain.bus.BusPattern
import dev.lhpalma.walkerias.domain.bus.BusStop
import dev.lhpalma.walkerias.domain.bus.BusStopState
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.testutil.Track
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BusRepositoryTest {
    private lateinit var db: TrackDatabase
    private fun lat(n: Double) = Track.BASE_LAT + n / Track.METERS_PER_DEG_LAT
    private val stops = (0..4).map { BusStop("s$it", "Rua Norte, ${it * 300}", lat(it * 300.0), Track.BASE_LON) }
    private val net = BusNetwork("Teste", "teste", "2026-11-29", stops, listOf(
        BusPattern("100-10-0", "100-10", "Linha 100", "Fim", "", intArrayOf(0, 1, 2, 3, 4), intArrayOf(0, 1, 2, 3, 3),
            stops.map { it.lat }.toDoubleArray(), stops.map { it.lon }.toDoubleArray()),
    ))

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TrackDatabase::class.java).allowMainThreadQueries().build()
        BusRepository.setForTest(net)
    }

    @After fun tearDown() { BusRepository.setForTest(null); db.close() }

    /** Veículo de s0 a s4; com [walks], anda a pé antes e depois. */
    private suspend fun day(walks: Boolean): Pair<Long, Long> {
        val t = Track(); t.at()
        if (walks) { t.north(-60.0, steps = 2, stepSeconds = 40); t.north(60.0, steps = 2, stepSeconds = 40) }
        val w1 = t.now
        t.north(1200.0, steps = 20, stepSeconds = 15)
        val r = t.now
        if (walks) t.north(40.0, steps = 2, stepSeconds = 40)
        db.trackDao().insertAll(t.points)
        db.timelineDao().insertSegments(buildList {
            if (walks) add(ActivitySegment(startMillis = t.points.first().timestamp, endMillis = w1, day = t.day, distanceMeters = 120.0, mode = Modes.WALKING, source = PointSource.APP))
            add(ActivitySegment(startMillis = w1 + 1, endMillis = r, day = t.day, distanceMeters = 1200.0, mode = Modes.VEHICLE, source = PointSource.APP))
            if (walks) add(ActivitySegment(startMillis = r + 1, endMillis = t.now, day = t.day, distanceMeters = 40.0, mode = Modes.WALKING, source = PointSource.APP))
        })
        return t.day to w1 + 1
    }

    private suspend fun summary() = db.busDao().let { d ->
        Summaries.bus(net, d.stops(), d.observeCheckIns().first(), d.hops(), d.observePending().first(), d.observeLabels().first())
    }

    @Test fun viagemCertaColetaPontosETrechos() = runTest {
        val (day, _) = day(walks = true)
        DayProcessor.process(db, DistrictIndex.EMPTY, day, vehicles = false)
        val s = summary()
        assertEquals(BusStopState.BOARDED, s.state(0)); assertEquals(BusStopState.BOARDED, s.state(4))
        assertEquals(BusStopState.PASSED, s.state(2))
        assertEquals(5, s.collected)
        assertEquals(4, s.lines.single().hopsDone)
        assertTrue(s.pending.isEmpty())
    }

    @Test fun duvidaVaiParaAConfirmarERespostaColeta() = runTest {
        val (day, start) = day(walks = false)
        DayProcessor.process(db, DistrictIndex.EMPTY, day, vehicles = false)
        var s = summary()
        assertEquals(1, s.pending.size)
        assertEquals(BusStopState.PENDING, s.state(0))
        assertEquals(0, s.collected)
        // resposta "outro ônibus": só embarque e desembarque
        db.busDao().upsertDecision(BusDecision(start, day, "other", -1, -1, "s0", "s4", Modes.VEHICLE, false, 1, label = "454 EMTU"))
        DayProcessor.process(db, DistrictIndex.EMPTY, day, vehicles = false)
        s = summary()
        assertTrue(s.pending.isEmpty())
        assertEquals(2, s.collected)
        assertTrue(s.lines.isEmpty())
        // a linha digitada aparece na coleção como linha registrada por você
        assertEquals(listOf(BusCustomLine("454 EMTU", trips = 1, stops = 2, lastMillis = start)), s.custom)
    }

    @Test fun refazerMantemRespostasECheckIns() = runTest {
        val (day, start) = day(walks = false)
        db.busDao().upsertDecision(BusDecision(start, day, "100-10-0", 0, 4, "s0", "s4", Modes.VEHICLE, false, 1))
        db.busDao().insertCheckIn(BusCheckInRow(stop = "s2", millis = 5, lat = 0.0, lon = 0.0, accuracy = 5f))
        DayProcessor.process(db, DistrictIndex.EMPTY, day, vehicles = false)
        val once = summary()
        DayProcessor.rebuild(db, DistrictIndex.EMPTY, vehicles = false)
        val again = summary()
        assertEquals(once.states, again.states)
        assertEquals(BusStopState.MANUAL, again.state(2)) // check-in vence passagem
        assertEquals(5, again.collected)
        DayProcessor.rebuildStage(db, DayProcessor.BusStage)
        assertEquals(once.states, summary().states)
    }

    @Test fun pendenteComUmaPontaSoSobreviveAoBanco() = runTest {
        val p = BusPending(1, 2, 3, 1200.0, Modes.BUS, "s3", "", false, 10.0, "")
        val trip = BusCodec.tripOf(net, p)!!
        assertEquals(3, trip.board); assertEquals(null, trip.alight)
        assertEquals(null, BusCodec.tripOf(net, p.copy(board = "")))
    }
}
