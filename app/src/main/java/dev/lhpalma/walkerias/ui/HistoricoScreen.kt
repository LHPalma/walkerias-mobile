package dev.lhpalma.walkerias.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.domain.PlaceStat
import dev.lhpalma.walkerias.domain.YearSummary
import dev.lhpalma.walkerias.ui.components.DayPickerSheet
import dev.lhpalma.walkerias.ui.components.HeatLegend
import dev.lhpalma.walkerias.ui.components.MONTH_LABELS
import dev.lhpalma.walkerias.ui.components.SectionLabel
import dev.lhpalma.walkerias.ui.components.YearActivityBar
import dev.lhpalma.walkerias.ui.components.YearHeatmap
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val pt = Locale.forLanguageTag("pt-BR")
private val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val MODE_COLORS = listOf(
    Color(0xFFEDEDED), Color(0xFFB4BBC1), Color(0xFF7A8187), Color(0xFF5A6168), Color(0xFF3A3F44), Color(0xFF2A2E32),
)

private fun kmInt(meters: Double) = "%,d".format(pt, (meters / 1000).roundToInt())
private fun km1(meters: Double) = "%.1f".format(pt, meters / 1000)

/**
 * Histórico: o resumo do ano em números no topo, depois o ano em pixels, km por mês,
 * recordes, meios de transporte e os lugares onde você mais ficou.
 */
@Composable
fun HistoricoScreen(
    year: Int,
    summary: YearSummary?,
    daysWithData: Set<LocalDate>,
    onYear: (Int) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
    yearDistances: Map<LocalDate, Double> = emptyMap(),
    onPickerYear: (Int) -> Unit = {},
) {
    val perYear = remember(daysWithData) { daysWithData.groupingBy { it.year }.eachCount() }
    var pickerAt by remember { mutableStateOf<LocalDate?>(null) }
    pickerAt?.let { start ->
        DayPickerSheet(
            initial = start, daysWithData = daysWithData, yearDistances = yearDistances,
            onYearShown = onPickerYear, onPick = onOpenDay, onDismiss = { pickerAt = null }
        )
    }
    val s = summary?.takeIf { it.year == year }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        Spacer(Modifier.height(14.dp))
        SectionLabel("ANO · BARRA = DIAS REGISTRADOS", Modifier.padding(bottom = 6.dp))
        YearActivityBar(perYear = perYear, selected = year, onSelect = onYear)

        if (s == null) {
            Text("Calculando…", style = Walkerias.small, modifier = Modifier.padding(vertical = 24.dp))
            return@Column
        }
        if (s.days == 0) {
            Text("Nada registrado em $year.", style = Walkerias.small, modifier = Modifier.padding(vertical = 24.dp))
            return@Column
        }

        // Resumo em números
        Column(
            Modifier.padding(top = 16.dp).fillMaxWidth().border(1.dp, Walkerias.Text).background(Walkerias.PanelHi)
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Text("KM EM $year", style = Walkerias.label)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(kmInt(s.totalMeters), style = Walkerias.value.copy(fontSize = 40.sp))
                Text(" km", style = Walkerias.small.copy(fontSize = 15.sp), modifier = Modifier.padding(bottom = 7.dp))
            }
            val prev = s.previousYearMeters
            Text(
                if (prev == null) "primeiro ano registrado"
                else {
                    val diff = ((s.totalMeters - prev) / prev * 100).roundToInt()
                    (if (diff >= 0) "+" else "") + "$diff% em relação a ${year - 1}"
                },
                style = Walkerias.small
            )
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberTile("DIAS REGISTRADOS", s.days.toString(), null, Modifier.weight(1f))
            NumberTile("MEDIA POR DIA", km1(s.totalMeters / s.days), "km", Modifier.weight(1f))
        }

        // Ano em pixels
        Row(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
            SectionLabel("ANO EM PIXELS", Modifier.weight(1f))
            Text("toque num mês para abrir", style = Walkerias.small.copy(fontSize = 10.sp))
        }
        YearHeatmap(
            year = year, daysWithData = daysWithData, dayMeters = s.dayKm,
            onMonth = { m ->
                val ym = YearMonth.of(year, m)
                pickerAt = (ym.lengthOfMonth() downTo 1).map { ym.atDay(it) }.firstOrNull { it in daysWithData } ?: ym.atEndOfMonth()
            }
        )
        HeatLegend(Modifier.padding(top = 6.dp))

        // Km por mês
        SectionLabel("KM POR MES", Modifier.padding(top = 24.dp, bottom = 10.dp))
        MonthBars(s.monthMeters)

        // Recordes
        SectionLabel("RECORDES", Modifier.padding(top = 24.dp, bottom = 8.dp))
        Column(Modifier.border(1.dp, Walkerias.Line)) {
            s.topDay?.let { (d, m) -> RecordRow("01", "Dia com mais km", d.format(dateFmt), "${km1(m)} km", line = true) }
            s.farthest?.let { f ->
                RecordRow("02", "Mais longe de casa", listOfNotNull(f.city, f.date.format(dateFmt)).joinToString(" · "), "${kmInt(f.meters)} km", line = true)
            }
            RecordRow("03", "Maior sequência", "dias seguidos com registro", "${s.streak} dias", line = false)
        }

        // Meios de transporte
        SectionLabel("COMO VOCE SE MOVEU", Modifier.padding(top = 24.dp, bottom = 10.dp))
        if (s.modes.isEmpty()) {
            Text(
                "Sem meio de transporte neste ano. Por enquanto ele vem só dos dados importados do Google.",
                style = Walkerias.small
            )
        } else {
            val total = s.modes.sumOf { it.second }
            Row(Modifier.fillMaxWidth().height(22.dp).border(1.dp, Walkerias.Line)) {
                s.modes.take(6).forEachIndexed { i, (_, m) ->
                    Box(Modifier.weight((m / total).toFloat().coerceAtLeast(0.001f)).fillMaxHeight().background(MODE_COLORS[i]))
                }
            }
            Column(Modifier.padding(top = 8.dp)) {
                s.modes.take(6).forEachIndexed { i, (name, m) ->
                    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(MODE_COLORS[i]).border(1.dp, Color(0xFF3A3F44)))
                        Text(name, style = Walkerias.pixel.copy(fontSize = 10.sp), modifier = Modifier.padding(start = 10.dp).weight(1f))
                        Text("${kmInt(m)} km", style = Walkerias.body.copy(fontSize = 12.sp, color = Walkerias.TextSoft))
                        Text(
                            "${(m / total * 100).roundToInt()}%", style = Walkerias.small.copy(fontSize = 12.sp),
                            textAlign = TextAlign.End, modifier = Modifier.width(44.dp)
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.LineSoft))
                }
            }
        }

        // Lugares
        SectionLabel("ONDE VOCE MAIS FICOU", Modifier.padding(top = 24.dp, bottom = 10.dp))
        if (s.places.isEmpty()) {
            Text("Nenhuma parada longa registrada neste ano.", style = Walkerias.small)
        } else {
            val maxH = s.places.maxOf { it.hours }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                s.places.take(4).forEachIndexed { i, p -> PlaceRow(i, p, maxH) }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Nomes de lugar pelo geocodificador do Android. Mapa © OpenStreetMap.", style = Walkerias.small.copy(fontSize = 9.sp))
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun NumberTile(label: String, value: String, unit: String?, modifier: Modifier) {
    Column(modifier.border(1.dp, Walkerias.Line).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = Walkerias.label)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = Walkerias.value.copy(fontSize = 22.sp))
            if (unit != null) Text(" $unit", style = Walkerias.small.copy(fontSize = 12.sp), modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

/** Gráfico de barras dos 12 meses; o mês com mais km fica em branco. */
@Composable
private fun MonthBars(months: List<Double>) {
    val max = months.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        months.forEach { m ->
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                if (m > 0) Text(kmInt(m), style = Walkerias.small.copy(fontSize = 8.sp), maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Box(
                    Modifier.fillMaxWidth().height((120 * (m / max)).toFloat().coerceAtLeast(if (m > 0) 3f else 0f).dp)
                        .background(if (m == max) Walkerias.Text else Walkerias.LineStrong)
                )
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.Line))
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        MONTH_LABELS.forEach {
            Text(it.take(1), style = Walkerias.pixel.copy(fontSize = 8.sp, color = Walkerias.Muted), textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun RecordRow(n: String, title: String, sub: String, value: String, line: Boolean) {
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(n, style = Walkerias.pixel.copy(fontSize = 16.sp, color = Color(0xFF7A8187)), modifier = Modifier.width(32.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = Walkerias.body)
            Text(sub, style = Walkerias.small)
        }
        Text(value, style = Walkerias.body.copy(fontSize = 15.sp))
    }
    if (line) Box(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.Line))
}

@Composable
private fun PlaceRow(i: Int, p: PlaceStat, maxHours: Double) {
    val name = when (p.kind) { "HOME" -> "Casa"; "WORK" -> "Trabalho"; else -> p.area ?: "Lugar ${i + 1}" }
    val sub = listOfNotNull(p.area.takeIf { p.kind != null }, p.city, "${p.days} dias").joinToString(" · ")
    Row(verticalAlignment = Alignment.Top) {
        Text(
            (i + 1).toString().padStart(2, '0'), style = Walkerias.pixel.copy(fontSize = 12.sp, color = Color(0xFF7A8187)),
            modifier = Modifier.width(30.dp).padding(top = 2.dp)
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(name, style = Walkerias.body, modifier = Modifier.weight(1f))
                Text("${"%,d".format(pt, p.hours.roundToInt())} h", style = Walkerias.body.copy(fontSize = 13.sp))
            }
            Box(Modifier.fillMaxWidth().height(6.dp).background(Walkerias.LineSoft)) {
                Box(
                    Modifier.fillMaxWidth((p.hours / maxHours).toFloat().coerceIn(0.02f, 1f)).fillMaxHeight()
                        .background(if (i == 0) Walkerias.Text else Color(0xFF7A8187))
                )
            }
            Text(sub, style = Walkerias.small.copy(fontSize = 10.sp))
        }
    }
}
