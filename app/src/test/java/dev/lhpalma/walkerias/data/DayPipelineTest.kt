package dev.lhpalma.walkerias.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lhpalma.walkerias.data.rail.RailRepository
import dev.lhpalma.walkerias.data.streets.RawStreet
import dev.lhpalma.walkerias.data.streets.StreetCodec
import dev.lhpalma.walkerias.data.streets.StreetRepository
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.rail.RailHop
import dev.lhpalma.walkerias.domain.rail.RailLine
import dev.lhpalma.walkerias.domain.rail.RailNetwork
import dev.lhpalma.walkerias.domain.rail.RailStation
import dev.lhpalma.walkerias.domain.regions.DistrictIndex
import dev.lhpalma.walkerias.domain.regions.DistrictSet
import dev.lhpalma.walkerias.domain.streets.StreetWay
import dev.lhpalma.walkerias.testutil.Track
import dev.lhpalma.walkerias.testutil.squareDistrict
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Caracterização do processamento de um dia inteiro: um dia com caminhada, metrô e mais
 * caminhada passa pela névoa (quadrados e bairros), pelas ruas e pelas linhas. Os números
 * são os que o código produz hoje; servem para a refatoração não mudar nada sem querer.
 */
@RunWith(AndroidJUnit4::class)
class DayPipelineTest {
    private lateinit var db: TrackDatabase

    private val lat0 = Track.BASE_LAT; private val lon0 = Track.BASE_LON
    private fun lat(n: Double) = lat0 + n / Track.METERS_PER_DEG_LAT
    private fun lon(e: Double) = lon0 + e / (111_320.0 * Math.cos(Math.toRadians(-23.55)))

    // bairro de 3 km com o ponto de partida perto do canto sudoeste
    private val home = squareDistrict(10, "Casa", lat(-200.0), lon(-200.0), 3000.0)
    private val index = DistrictIndex(listOf(DistrictSet("Teste", 1, 9, listOf(home))))

    // rua de 600 m para o norte, a partir do começo
    private val street = StreetCodec.build(
        10, listOf(RawStreet("Rua Norte", listOf(StreetWay(doubleArrayOf(lat(0.0), lat(600.0)), doubleArrayOf(lon(0.0), lon(0.0)))))), home,
    )

    // linha de metrô: estação A no fim da caminhada (600 m norte), B e C para leste
    private val stA = RailStation("A", "A", lat(600.0), lon(0.0))
    private val stB = RailStation("B", "B", lat(600.0), lon(1000.0))
    private val stC = RailStation("C", "C", lat(600.0), lon(2000.0))
    private fun hop(a: RailStation, b: RailStation) = RailHop(doubleArrayOf(a.lat, b.lat), doubleArrayOf(a.lon, b.lon))
    private val net = RailNetwork(
        listOf(stA, stB, stC).associateBy { it.id },
        listOf(RailLine("X", "X", "Linha X", "X", "#FFFFFF", "subway", "TESTE", listOf("A", "B", "C"), listOf(hop(stA, stB), hop(stB, stC)))),
    )

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TrackDatabase::class.java)
            .allowMainThreadQueries().build()
        StreetRepository.setForTest(mapOf(10L to street))
        RailRepository.setForTest(net)
    }

    @After
    fun tearDown() {
        StreetRepository.setForTest(emptyMap())
        RailRepository.setForTest(null)
        db.close()
    }

    /** Caminha 600 m (8 s por passo), pega o metrô de A até C (sem GPS no túnel) e anda um pouco perto de C. */
    private suspend fun day(): Long {
        val t = Track().apply { at(); north(600.0, steps = 60, stepSeconds = 8) }
        val walk1End = t.now
        val pts = ArrayList(t.points)
        val day = t.day
        val subwayStart = walk1End + 60_000
        val subwayEnd = subwayStart + 6 * 60_000
        // reaparece em C e anda 200 m para o sul
        val after = (0..20).map { i ->
            TrackPoint(timestamp = subwayEnd + 60_000 + i * 8_000L, day = day, lat = lat(600.0 - i * 10.0), lon = lon(2000.0), accuracy = 8f, speed = null, source = PointSource.APP)
        }
        pts += after
        db.trackDao().insertAll(pts)
        db.timelineDao().insertSegments(listOf(
            ActivitySegment(startMillis = t.points.first().timestamp, endMillis = walk1End, day = day, distanceMeters = 600.0, mode = Modes.WALKING, source = PointSource.APP),
            ActivitySegment(startMillis = subwayStart, endMillis = subwayEnd, day = day, distanceMeters = 2000.0, mode = Modes.SUBWAY, source = PointSource.APP),
            ActivitySegment(startMillis = after.first().timestamp, endMillis = after.last().timestamp, day = day, distanceMeters = 200.0, mode = Modes.WALKING, source = PointSource.APP),
        ))
        return day
    }

    private suspend fun snapshot(): String {
        val e = db.exploreDao()
        val counts = e.districtCounts().sortedBy { it.district }.joinToString { "${it.district}:${it.cells}/${it.path}" }
        val visit = e.visit(10)
        val streets = e.streetProgress(10).sortedBy { it.street }.joinToString { "${it.street}:${it.walked}" }
        val rs = db.railDao().stations().sortedBy { it.station }.joinToString { "${it.station}:${if (it.visitedMillis != null) "V" else "P"}" }
        val hops = db.railDao().hops().sortedBy { it.line + it.hop }.joinToString { "${it.line}${it.hop}" }
        return "cells[$counts] visit[${visit?.visitedMillis != null},${visit?.passedMillis != null}] streets[$streets] rail[$rs] hops[$hops]"
    }

    @Test
    fun umDiaInteiroPassaPorTodasAsEtapas() = runTest {
        val day = day()
        DayProcessor.process(db, index, day, vehicles = false)
        val s = snapshot()
        assertEquals(EXPECTED, s)
    }

    @Test
    fun refazerDoZeroDaOMesmoResultado() = runTest {
        val day = day()
        DayProcessor.process(db, index, day, vehicles = false)
        val once = snapshot()
        DayProcessor.rebuild(db, index, vehicles = false)
        assertEquals(once, snapshot())
        // processar o mesmo dia de novo não muda nada
        DayProcessor.process(db, index, day, vehicles = false)
        assertEquals(once, snapshot())
    }

    @Test
    fun veiculosLigadosNaoMudamODiaComMetroNoTunel() = runTest {
        val day = day()
        DayProcessor.process(db, index, day, vehicles = true)
        // o metrô não tem GPS no túnel: com veículos ligados, os quadrados são os mesmos
        assertEquals(EXPECTED, snapshot())
    }

    @Test
    fun asEtapasRodamNaOrdemNevoaRuasLinhasFatos() = runTest {
        val day = day()
        val seen = mutableListOf<String>()
        DayProcessor.process(db, index, day, vehicles = false) { seen += it.name }
        assertEquals(listOf("névoa", "ruas", "linhas", "ônibus", "fatos"), seen)
    }

    @Test
    fun diaSemPontosNaoPassaPorNenhumaEtapa() = runTest {
        val seen = mutableListOf<String>()
        DayProcessor.process(db, index, 20_000L, vehicles = false) { seen += it.name }
        assertEquals(emptyList<String>(), seen)
    }

    @Test
    fun refazerApagaTodasAsEtapas() = runTest {
        val day = day()
        DayProcessor.process(db, index, day, vehicles = false)
        // sem pontos, o rebuild só apaga
        db.trackDao().deleteBySource(PointSource.APP)
        DayProcessor.rebuild(db, index, vehicles = false)
        assertEquals("cells[] visit[false,false] streets[] rail[] hops[]", snapshot())
    }

    private companion object {
        /** Saída atual do processamento (caracterização). */
        const val EXPECTED = "cells[10:45/45] visit[false,true] streets[0:60] rail[A:V, B:P, C:V] hops[X0, X1]"
    }
}
