package dev.lhpalma.walkerias.data.rail

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** A rede de SP embutida no app. */
@RunWith(AndroidJUnit4::class)
class RailCodecTest {
    private val net by lazy { RailCodec.decode(File("src/main/assets/rail/sao-paulo.json").readText()) }

    @Test
    fun linhasDeSaoPaulo() {
        val refs = net.lines.map { it.ref }
        assertTrue(refs.containsAll(listOf("1", "2", "3", "4", "5", "7", "8", "9", "10", "11", "12", "13", "15")))
        for (l in net.lines) {
            assertEquals(l.name, l.stations.size - 1, l.hops.size)
            assertTrue(l.name, l.stations.all { it in net.stations })
            assertTrue(l.name, l.color.startsWith("#"))
        }
        val azul = net.lines.first { it.ref == "1" }
        assertEquals(23, azul.stations.size)
        assertEquals(20.0, azul.hops.sumOf { it.lengthM } / 1000, 1.5)
    }

    @Test
    fun seEBaldeacaoEntreAzulEVermelha() {
        val se = net.stations.values.first { it.name == "Sé" }
        assertEquals(setOf("1", "3"), net.linesOf.getValue(se.id).map { it.ref }.toSet())
        val jabaquara = net.stations.values.first { it.name.startsWith("Jabaquara") }
        val itaquera = net.stations.values.first { it.name.startsWith("Corinthians") }
        val steps = net.path(jabaquara.id, itaquera.id)!!
        assertTrue(steps.filter { it.hop < 0 }.all { it.from == se.id || it.to == se.id || net.stations[it.from]!!.name in setOf("Paraíso", "Ana Rosa", "Sé") })
        assertEquals(setOf("1", "3"), steps.filter { it.hop >= 0 }.map { net.lines.first { l -> l.id == it.line }.ref }.toSet())
    }
}
