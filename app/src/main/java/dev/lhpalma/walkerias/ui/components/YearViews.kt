package dev.lhpalma.walkerias.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.LocalDate
import java.time.YearMonth

val MONTH_LABELS = listOf("JAN", "FEV", "MAR", "ABR", "MAI", "JUN", "JUL", "AGO", "SET", "OUT", "NOV", "DEZ")
val HEAT_NO_DATA = Color(0xFF16191B)
val HEAT_LEVELS = listOf(HEAT_NO_DATA, Color(0xFF3A3F44), Color(0xFF7A8187), Color(0xFFEDEDED))

/** 0 = sem dado, 1 = menos de 10 km, 2 = menos de 30 km, 3 = 30 km ou mais. */
fun heatLevel(hasData: Boolean, meters: Double?): Int = when {
    !hasData -> 0
    meters == null || meters < 10_000 -> 1
    meters < 30_000 -> 2
    else -> 3
}

/** Uma coluna por ano, com altura proporcional aos dias registrados. */
@Composable
fun YearActivityBar(perYear: Map<Int, Int>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val today = LocalDate.now()
    val years = ((perYear.keys.minOrNull() ?: today.year)..today.year).toList()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val colW = maxOf(36.dp, maxWidth / years.size)
        Row(Modifier.horizontalScroll(rememberScrollState(Int.MAX_VALUE)), verticalAlignment = Alignment.Bottom) {
            years.forEach { y ->
                val n = perYear[y] ?: 0
                val on = y == selected
                Column(
                    Modifier.width(colW).height(84.dp)
                        .semantics { this.selected = on; contentDescription = "$y, $n dias registrados" }
                        .clickable(role = Role.Tab) { onSelect(y) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Text(n.toString(), style = Walkerias.small.copy(fontSize = 9.sp))
                    Spacer(Modifier.height(2.dp))
                    Box(
                        Modifier.fillMaxWidth(0.62f).height((52 * n / 366f).coerceAtLeast(3f).dp)
                            .background(if (on) Walkerias.Text else Walkerias.LineStrong)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "'" + (y % 100).toString().padStart(2, '0'),
                        style = Walkerias.pixel.copy(fontSize = 10.sp, color = if (on) Walkerias.Bg else Walkerias.Muted),
                        modifier = Modifier.background(if (on) Walkerias.Text else Color.Transparent).padding(horizontal = 2.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}

/**
 * Mapa de calor do ano: uma linha por mês, um quadradinho por dia, colorido pelos km.
 * [selectedMonth]/[selectedDay] destacam a linha e o dia (contorno ciano).
 */
@Composable
fun YearHeatmap(
    year: Int,
    daysWithData: Set<LocalDate>,
    dayMeters: Map<LocalDate, Double>,
    modifier: Modifier = Modifier,
    selectedMonth: Int? = null,
    selectedDay: Int? = null,
    onMonth: ((Int) -> Unit)? = null,
) {
    val today = LocalDate.now()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        (1..12).forEach { m ->
            val ym = YearMonth.of(year, m)
            val any = (1..ym.lengthOfMonth()).any { ym.atDay(it) in daysWithData }
            val on = m == selectedMonth
            Row(
                Modifier.fillMaxWidth()
                    .background(if (on) Walkerias.PanelHi else Color.Transparent)
                    .border(1.dp, if (on) Walkerias.LineStrong else Color.Transparent)
                    .then(if (onMonth != null) Modifier.clickable(enabled = any, role = Role.Button) { onMonth(m) } else Modifier)
                    .semantics { contentDescription = "${MONTH_LABELS[m - 1]} $year" + if (any) "" else ", sem registro" }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    MONTH_LABELS[m - 1],
                    style = Walkerias.pixel.copy(fontSize = 9.sp, color = if (any) Walkerias.TextSoft else Color(0xFF3A3F44)),
                    modifier = Modifier.width(26.dp)
                )
                // 31 quadradinhos desenhados de uma vez (mais leve que 31 componentes).
                Canvas(Modifier.weight(1f).aspectRatio(31f / 1.05f)) {
                    val gap = 2.dp.toPx()
                    val cell = (size.width - gap * 30) / 31
                    for (d in 1..ym.lengthOfMonth()) {
                        val date = ym.atDay(d)
                        if (date.isAfter(today)) continue
                        val lv = heatLevel(date in daysWithData, dayMeters[date])
                        val x = (d - 1) * (cell + gap)
                        drawRect(HEAT_LEVELS[lv], Offset(x, 0f), Size(cell, cell))
                        if (on && d == selectedDay) {
                            drawRect(
                                Walkerias.Accent, Offset(x - 1.5f, -1.5f), Size(cell + 3f, cell + 3f),
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HeatLegend(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
        listOf("sem dado" to 0, "<10" to 1, "<30" to 2, "30+ km" to 3).forEach { (t, lv) ->
            Text(t, style = Walkerias.small.copy(fontSize = 10.sp), modifier = Modifier.padding(start = 6.dp, end = 4.dp))
            Box(
                Modifier.size(9.dp).background(HEAT_LEVELS[lv])
                    .then(if (lv == 0) Modifier.border(1.dp, Color(0xFF22262A)) else Modifier)
            )
        }
    }
}
