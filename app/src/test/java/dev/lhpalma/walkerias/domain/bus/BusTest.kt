package dev.lhpalma.walkerias.domain.bus

import dev.lhpalma.walkerias.data.ActivitySegment
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.domain.Modes
import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.testutil.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rua reta para o norte com pontos a cada 300 m (s0..s6). A linha 100 passa por todos; a 200
 * divide s0..s2 com ela e vira para o leste (e0, e1).
 */
class BusTest {
    private val lat0 = Track.BASE_LAT; private val lon0 = Track.BASE_LON
    private fun lat(n: Double) = lat0 + n / Track.METERS_PER_DEG_LAT
    private fun lon(e: Double) = lon0 + e / Geo.M_PER_DEG_LON

    private val stops = (0..6).map { BusStop("s$it", "Rua Norte, ${it * 300}", lat(it * 300.0), lon0) } +
        listOf(BusStop("e0", "Rua Leste, 300", lat(600.0), lon(300.0)), BusStop("e1", "Rua Leste, 600", lat(600.0), lon(600.0)))

    private fun pattern(id: String, code: String, idx: List<Int>): BusPattern {
        val la = idx.map { stops[it].lat }.toDoubleArray(); val lo = idx.map { stops[it].lon }.toDoubleArray()
        return BusPattern(id, code, "Linha $code", "Fim", "", idx.toIntArray(), IntArray(idx.size) { minOf(it, idx.size - 2) }, la, lo)
    }

    private val net = BusNetwork("Teste", "teste", "2026-11-29", stops, listOf(
        pattern("100-10-0", "100-10", listOf(0, 1, 2, 3, 4, 5, 6)),
        pattern("200-10-0", "200-10", listOf(0, 1, 2, 7, 8)),
    ))

    private fun seg(t: Track, from: Long, to: Long, m: Double, mode: String) =
        ActivitySegment(startMillis = from, endMillis = to, day = t.day, distanceMeters = m, mode = mode, source = PointSource.APP)

    /** Anda até s0, vai de veículo por [meters] para o norte e anda mais um pouco. */
    private fun ride(meters: Double, mode: String = Modes.VEHICLE, walks: Boolean = true): Pair<Track, List<ActivitySegment>> {
        val t = Track()
        t.at()
        if (walks) { t.north(-60.0, steps = 2, stepSeconds = 40); t.north(60.0, steps = 2, stepSeconds = 40) }
        val walk1 = t.now
        t.north(meters, steps = (meters / 60).toInt(), stepSeconds = 15)
        val ride = t.now
        if (walks) t.north(40.0, steps = 2, stepSeconds = 40)
        val segs = buildList {
            if (walks) add(seg(t, t.points.first().timestamp, walk1, 120.0, Modes.WALKING))
            add(seg(t, walk1 + 1, ride, meters, mode))
            if (walks) add(seg(t, ride + 1, t.now, 40.0, Modes.WALKING))
        }
        return t to segs
    }

    @Test fun veiculoColadoNaLinhaComCaminhadaAntesEDepoisContaSozinho() {
        val (t, segs) = ride(1200.0)
        val trip = Bus.trips(net, t.day, t.points, segs).single()
        assertEquals("100-10-0", net.patterns[trip.candidates.first().pattern].id)
        assertEquals(0, trip.candidates.first().from); assertEquals(4, trip.candidates.first().to)
        assertTrue(trip.walkAround)
        val r = Bus.resolve(net, trip, null, emptySet())
        assertTrue(r is BusResolution.Ride && r.auto)
        val (ends, passed, hops) = Bus.credit(net, r)
        assertEquals(setOf(0, 4), ends)
        assertEquals(setOf(1, 2, 3), passed)
        assertEquals((0..3).map { "100-10-0" to it }.toSet(), hops)
    }

    @Test fun andarAPeAoLadoDosPontosNaoContaNada() {
        val t = Track().apply { at(); north(1200.0, steps = 20, stepSeconds = 60) }
        val segs = listOf(seg(t, t.points.first().timestamp, t.now, 1200.0, Modes.WALKING))
        assertTrue(Bus.trips(net, t.day, t.points, segs).isEmpty())
    }

    @Test fun carroCorrigidoAMaoNaoEntra() {
        val (t, segs) = ride(1200.0, mode = Modes.CAR)
        assertTrue(Bus.trips(net, t.day, t.points, segs).isEmpty())
    }

    @Test fun semCaminhadaAntesEDepoisFicaAConfirmar() {
        val (t, segs) = ride(1200.0, walks = false)
        val trip = Bus.trips(net, t.day, t.points, segs).single()
        assertEquals(BusResolution.Pending, Bus.resolve(net, trip, null, emptySet()))
    }

    @Test fun onibusCorrigidoAMaoContaMesmoSemCaminhada() {
        val (t, segs) = ride(1200.0, mode = Modes.BUS, walks = false)
        val trip = Bus.trips(net, t.day, t.points, segs).single()
        assertTrue((Bus.resolve(net, trip, null, emptySet()) as BusResolution.Ride).auto)
    }

    @Test fun duasLinhasEmpatadasPerguntaQualFoiEOTrajetoDeSempreResolve() {
        val (t, segs) = ride(600.0)
        val trip = Bus.trips(net, t.day, t.points, segs).single()
        assertEquals(setOf("100-10", "200-10"), trip.candidates.map { net.patterns[it.pattern].code }.toSet())
        assertEquals(BusResolution.Pending, Bus.resolve(net, trip, null, emptySet()))
        val habit = setOf(Triple("200-10-0", "s0", "s2"))
        val r = Bus.resolve(net, trip, null, habit) as BusResolution.Ride
        assertEquals("200-10-0", net.patterns[r.candidate.pattern].id)
    }

    @Test fun respostasGuardadasValemPrimeiro() {
        val (t, segs) = ride(600.0)
        val trip = Bus.trips(net, t.day, t.points, segs).single()
        assertEquals(BusResolution.Car, Bus.resolve(net, trip, BusChoice(BusChoice.CAR), emptySet()))
        val other = Bus.resolve(net, trip, BusChoice(BusChoice.OTHER), emptySet()) as BusResolution.Other
        assertEquals(setOf(0, 2), Bus.credit(net, other).first)
        assertTrue(Bus.credit(net, other).third.isEmpty())
        val ride = Bus.resolve(net, trip, BusChoice("100-10-0", 0, 2), emptySet()) as BusResolution.Ride
        assertTrue(!ride.auto)
    }

    @Test fun trilhoJaReconhecidoNaoViraOnibus() {
        val (t, segs) = ride(1200.0)
        assertTrue(Bus.trips(net, t.day, t.points, segs, skip = setOf(segs[1].startMillis)).isEmpty())
    }

    @Test fun checkIn() {
        assertEquals(BusCheckInResult.Done(1), BusCheckIn.decide(net, lat(310.0), lon0, 10f))
        assertEquals(BusCheckInResult.BadFix(80), BusCheckIn.decide(net, lat(300.0), lon0, 80f))
        assertTrue(BusCheckIn.decide(net, lat(150.0), lon0, 10f) is BusCheckInResult.TooFar)
        assertEquals(BusCheckInResult.NoStop, BusCheckIn.decide(net, lat(-5000.0), lon0, 10f))
    }

    @Test fun placarJuntaEmbarquePassagemManualEPendente() {
        val (t, segs) = ride(600.0)
        val trip = Bus.trips(net, t.day, t.points, segs).single()
        val s = BusSummary.of(
            net,
            visits = mapOf("s0" to (10L to 10L), "s1" to (null to 10L), "s3" to (null to 10L)),
            checkIns = mapOf("s3" to 20L, "e1" to 30L),
            hops = mapOf(("100-10-0" to 0) to 10L),
            pending = listOf(trip.copy(board = 0, alight = 6)),
        )
        assertEquals(BusStopState.BOARDED, s.state(0))
        assertEquals(BusStopState.PASSED, s.state(1))
        assertEquals(BusStopState.MANUAL, s.state(3)) // manual vence passagem
        assertEquals(BusStopState.PENDING, s.state(6))
        assertEquals(4, s.collected)
        val line = s.lines.single()
        assertEquals("100-10", line.code)
        assertEquals(1, line.hopsDone); assertEquals(6, line.hopsTotal)
        assertEquals(3, line.stopsDone); assertEquals(7, line.stopsTotal)
    }

    // ---- cidade sem dados de linha (pontos soltos do OpenStreetMap)

    /** Pontos soltos ao norte de s6 (2400 m e 3600 m) e uma viagem de veículo entre eles. */
    private fun bareRide(mode: String, net: BusNetwork): Pair<BusNetwork, BusTrip?> {
        val t = Track()
        t.at(); t.north(2400.0, steps = 40, stepSeconds = 10)
        val w = t.now
        t.north(1200.0, steps = 20, stepSeconds = 15)
        val segs = listOf(
            seg(t, t.points.first().timestamp, w, 2400.0, Modes.WALKING),
            seg(t, w + 1, t.now, 1200.0, mode),
        )
        return net to Bus.trips(net, t.day, t.points, segs).singleOrNull { it.distanceM == 1200.0 }
    }

    private val loose = listOf(BusStop("osm:1", "Rua Norte, 2400", lat(2400.0), lon0), BusStop("osm:2", "Rua Norte, 3600", lat(3600.0), lon0))
    private fun only(stops: List<BusStop>) = BusNetwork("Teste", "", "", stops, emptyList())

    @Test fun pontoSoltoViraAConfirmarSemLinha() {
        val withLoose = BusNetwork.merge(net, listOf("Teste: OSM" to only(loose)))!!
        val (n, trip) = bareRide(Modes.VEHICLE, withLoose)
        trip!!
        assertTrue(trip.candidates.isEmpty())
        assertEquals("osm:1", n.stops[trip.board!!].id); assertEquals("osm:2", n.stops[trip.alight!!].id)
        assertEquals(BusResolution.Pending, Bus.resolve(n, trip, null, emptySet()))
        assertEquals(setOf(trip.board, trip.alight), Bus.credit(n, Bus.resolve(n, trip, BusChoice(BusChoice.OTHER), emptySet())).first)
    }

    @Test fun onibusCorrigidoAMaoSemLinhaPerguntaQualFoi() {
        val withLoose = BusNetwork.merge(net, listOf("Teste: OSM" to only(loose)))!!
        val (n, trip) = bareRide(Modes.BUS, withLoose)
        assertEquals(BusResolution.Pending, Bus.resolve(n, trip!!, null, emptySet()))
        val other = Bus.resolve(n, trip, BusChoice(BusChoice.OTHER, label = "454 EMTU"), emptySet())
        assertEquals(2, Bus.credit(n, other).first.size)
    }

    @Test fun onibusCorrigidoAMaoLongeDePontoConhecidoAindaVaiParaAConfirmar() {
        // de s6 (1800 m) até 3000 m, onde não há ponto nenhum: só a ponta de cima tem ponto
        val t = Track()
        t.at(); t.north(1800.0, steps = 30, stepSeconds = 10)
        val w = t.now
        t.north(1200.0, steps = 20, stepSeconds = 15)
        val segs = listOf(seg(t, t.points.first().timestamp, w, 1800.0, Modes.WALKING), seg(t, w + 1, t.now, 1200.0, Modes.BUS))
        val trip = Bus.trips(net, t.day, t.points, segs).single { it.distanceM == 1200.0 }
        assertEquals(6, trip.board); assertEquals(null, trip.alight)
        assertEquals(BusResolution.Pending, Bus.resolve(net, trip, null, emptySet()))
        assertEquals(setOf(6), Bus.credit(net, Bus.resolve(net, trip, BusChoice(BusChoice.OTHER), emptySet())).first)
        // o mesmo trecho como veículo genérico não pergunta nada (poderia ser carro)
        val car = listOf(segs[0], segs[1].copy(mode = Modes.VEHICLE))
        assertTrue(Bus.trips(net, t.day, t.points, car).none { it.distanceM == 1200.0 })
    }

    @Test fun pontoComLinhaQueNaoBateNaoPerguntaSemLinha() {
        // os mesmos dois pontos, mas de uma linha que vai para o leste entre eles: carro em
        // cidade com GTFS não vira "a confirmar" só por passar perto de pontos
        val east = BusStop("e9", "Rua Leste, 9000", lat(3000.0), lon(3000.0))
        val st = stops + loose + east
        val n = BusNetwork("Teste", "teste", "2026-11-29", st, listOf(
            BusPattern("900-10-0", "900-10", "Linha 900", "Fim", "", intArrayOf(9, 11, 10), intArrayOf(0, 1, 1),
                doubleArrayOf(st[9].lat, east.lat, st[10].lat), doubleArrayOf(st[9].lon, east.lon, st[10].lon)),
        ))
        assertEquals(null, bareRide(Modes.VEHICLE, n).second)
    }

    @Test fun juntarNaoRepetePontoQueJaExiste() {
        val dup = BusStop("osm:9", "Rua Norte, 300 (OSM)", lat(305.0), lon0) // 5 m do s1
        val merged = BusNetwork.merge(net, listOf("Teste: OSM" to only(loose + dup)))!!
        assertEquals(net.stops.size + 2, merged.stops.size)
        assertEquals(net.patterns.size, merged.patterns.size)
        assertEquals(listOf("Teste: OSM"), merged.credits)
        assertTrue(merged.bare(merged.stopIndex.getValue("osm:1")))
        assertTrue(!merged.bare(1))
        // sem pacote de linhas, só pontos soltos
        assertEquals(2, BusNetwork.merge(null, listOf("X" to only(loose)))!!.stops.size)
    }

    @Test fun juntarLinhasDeOutraCidadeRemapeiaOsPontos() {
        // linha do OSM com o primeiro ponto em cima do s6 (vira o mesmo ponto) e dois novos
        val a = BusStop("osm:10", "Rua Norte, 1800 (OSM)", lat(1805.0), lon0)
        val st = listOf(a) + loose
        val la = st.map { it.lat }.toDoubleArray(); val lo = st.map { it.lon }.toDoubleArray()
        val osm = BusNetwork("Outra", "", "", st, listOf(BusPattern("osm:r1", "10", "Linha 10", "", "", intArrayOf(0, 1, 2), intArrayOf(0, 1, 1), la, lo)))
        val merged = BusNetwork.merge(net, listOf("Outra: OSM" to osm))!!
        val p = merged.patterns.last()
        assertEquals("osm:r1", p.id)
        assertEquals(6, p.stops[0]) // s6
        assertEquals(listOf("osm:1", "osm:2"), listOf(merged.stops[p.stops[1]].id, merged.stops[p.stops[2]].id))
        assertTrue(!merged.bare(merged.stopIndex.getValue("osm:1")))
    }

    @Test fun linhaDoOsmQueOPacoteJaTemFicaADoPacote() {
        val st = loose
        val la = st.map { it.lat }.toDoubleArray(); val lo = st.map { it.lon }.toDoubleArray()
        val osm = BusNetwork("SP", "", "", st, listOf(
            BusPattern("osm:r5", "100-10", "Linha 100 (OSM)", "", "", intArrayOf(0, 1), intArrayOf(0, 0), la, lo),
            BusPattern("osm:r6", "454", "EMTU 454", "", "", intArrayOf(0, 1), intArrayOf(0, 0), la, lo),
        ))
        val merged = BusNetwork.merge(net, listOf("SP: OSM" to osm))!!
        assertEquals(listOf("100-10-0", "200-10-0", "osm:r6"), merged.patterns.map { it.id })
    }

    @Test fun linhaMetropolitanaFicaNaBaseEOOsmNaoRepete() {
        // SPTrans + ARTESP viram a base; depois o OSM traz a mesma 494 e uma municipal (06)
        val la = loose.map { it.lat }.toDoubleArray(); val lo = loose.map { it.lon }.toDoubleArray()
        val metroStops = loose.map { BusStop("artesp:" + it.id, it.name, it.lat, it.lon) }
        val metro = BusNetwork("SP", "ARTESP", "", metroStops, listOf(BusPattern("artesp:494-0", "494", "São Caetano - Sacomã", "", "", intArrayOf(0, 1), intArrayOf(0, 0), la, lo)))
        val base = BusNetwork.merge(net, listOf("Linhas metropolitanas" to metro))!!
        val osm = BusNetwork("São Caetano", "", "", loose, listOf(
            BusPattern("osm:r7", "494", "EMTU 494 (OSM)", "", "", intArrayOf(0, 1), intArrayOf(0, 0), la, lo),
            BusPattern("osm:r8", "06", "Nova Gerty", "", "", intArrayOf(0, 1), intArrayOf(0, 0), la, lo),
        ))
        val merged = BusNetwork.merge(base, listOf("São Caetano: OSM" to osm))!!
        assertEquals(listOf("100-10-0", "200-10-0", "artesp:494-0", "osm:r8"), merged.patterns.map { it.id })
        assertEquals(listOf("Linhas metropolitanas", "São Caetano: OSM"), merged.credits)
        // os pontos do OSM caem em cima dos da ARTESP
        assertEquals(net.stops.size + loose.size, merged.stops.size)
    }

    // ---- busca de linhas

    private val twoWay = BusNetwork("Teste", "teste", "2026-11-29", stops, listOf(
        pattern("100-10-0", "100-10", listOf(0, 1, 2, 3, 4, 5, 6)),
        pattern("100-10-1", "100-10", listOf(6, 5, 4, 3, 2, 1, 0)),
        pattern("200-10-0", "200-10", listOf(0, 1, 2, 7, 8)),
    ))

    private fun tripAt(fromN: Double, toN: Double) = BusTrip(
        1, 0, 1, 1000.0, Modes.BUS, null, null, emptyList(), false, 0.0,
        startLat = lat(fromN), startLon = lon0, endLat = lat(toN), endLon = lon0,
    )

    @Test fun buscaPorNumeroENomeSemAcento() {
        assertEquals(listOf("100-10"), BusLineSearch.search(twoWay, "100").map { it.code })
        assertEquals(listOf("100-10", "200-10"), BusLineSearch.search(twoWay, "linha").map { it.code })
        val withAccent = BusNetwork("T", "", "", stops, listOf(BusPattern("p", "454", "Estr. das Lágrimas - Centro", "", "", intArrayOf(0, 1), intArrayOf(0, 0), doubleArrayOf(0.0, 0.0), doubleArrayOf(0.0, 0.0))))
        assertEquals(1, BusLineSearch.search(withAccent, "lagrimas").size)
    }

    @Test fun semTextoMostraSoAsLinhasPertoDaViagemComAsDuasPontasPrimeiro() {
        // de s0 até e1 (leste): a 200 passa nas duas pontas, a 100 só no começo
        val trip = tripAt(0.0, 600.0).copy(endLon = lon(600.0))
        val hits = BusLineSearch.search(twoWay, "", trip)
        assertEquals(listOf("200-10", "100-10"), hits.map { it.code })
        assertTrue(hits[0].nearEndM != null && hits[1].nearEndM == null)
        assertTrue(BusLineSearch.search(twoWay, "", null).isEmpty())
    }

    @Test fun escolherALinhaAchaOSentidoEOsPontos() {
        val down = BusLineSearch.fit(twoWay, "100-10", tripAt(1510.0, 290.0))!!
        assertEquals("100-10-1", twoWay.patterns[down.pattern].id) // volta: de s5 até s1
        assertEquals(listOf(5, 1), listOf(twoWay.patterns[down.pattern].stops[down.from], twoWay.patterns[down.pattern].stops[down.to]))
        val up = BusLineSearch.fit(twoWay, "100-10", tripAt(290.0, 1510.0))!!
        assertEquals("100-10-0", twoWay.patterns[up.pattern].id)
        // a 200 não chega perto de s6
        assertEquals(null, BusLineSearch.fit(twoWay, "200-10", tripAt(0.0, 1800.0)))
        // a resposta com a linha achada conta como viagem dela
        val r = Bus.resolve(twoWay, tripAt(290.0, 1510.0), BusChoice("100-10-0", up.from, up.to), emptySet()) as BusResolution.Ride
        assertEquals(setOf(1, 5), Bus.credit(twoWay, r).first)
    }

    @Test fun linhaIncompletaNaoEntraNoAutomaticoMasApareceNaBuscaComAviso() {
        val inc = BusNetwork("Teste", "teste", "2026-11-29", stops, listOf(
            pattern("100-10-0", "100-10", listOf(0, 1, 2, 3, 4, 5, 6)).let {
                BusPattern("osm:r9", "SCS-9", "Linha SCS-9", "", "", it.stops, it.k, it.lat, it.lon, incomplete = true)
            },
        ))
        val (t, segs) = ride(1200.0, mode = Modes.BUS, walks = true)
        val trip = Bus.trips(inc, t.day, t.points, segs).single()
        assertTrue(trip.candidates.isEmpty()) // vai para a confirmar sem candidata
        val hit = BusLineSearch.search(inc, "scs").single()
        assertTrue(hit.incomplete)
        val withEnds = trip.copy(startLat = lat(0.0), startLon = lon0, endLat = lat(1200.0), endLon = lon0)
        val fit = BusLineSearch.fit(inc, "SCS-9", withEnds)!!
        assertEquals(listOf(0, 4), listOf(fit.from, fit.to))
        assertTrue(inc.bare(0)) // ponto só de linha incompleta conta como solto
    }
}
