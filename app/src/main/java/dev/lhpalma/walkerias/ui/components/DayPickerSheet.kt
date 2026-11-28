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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.domain.Format
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val pt = Locale.forLanguageTag("pt-BR")
private val MONTHS = listOf("JAN", "FEV", "MAR", "ABR", "MAI", "JUN", "JUL", "AGO", "SET", "OUT", "NOV", "DEZ")
private val NO_DATA = Color(0xFF16191B)
private val LEVELS = listOf(NO_DATA, Color(0xFF3A3F44), Color(0xFF7A8187), Color(0xFFEDEDED))

/** 0 = sem dado, 1 = menos de 10 km, 2 = menos de 30 km, 3 = 30 km ou mais. */
private fun level(hasData: Boolean, meters: Double?): Int = when {
    !hasData -> 0
    meters == null || meters < 10_000 -> 1
    meters < 30_000 -> 2
    else -> 3
}

/**
 * Seletor de dia no estilo do app: barra de atividade por ano no topo, mapa de calor do
 * ano escolhido (um quadradinho por dia) e, embaixo, os dias do mês em tamanho de toque.
 *
 * @param daysWithData todos os dias que têm algum ponto (para as barras de ano e o que pode ser escolhido).
 * @param yearDistances distância por dia do ano mostrado; pedida via [onYearShown].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayPickerSheet(
    initial: LocalDate,
    daysWithData: Set<LocalDate>,
    yearDistances: Map<LocalDate, Double>,
    onYearShown: (Int) -> Unit,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val today = LocalDate.now()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var year by remember { mutableIntStateOf(initial.year) }
    var month by remember { mutableIntStateOf(initial.monthValue) }
    var day by remember { mutableStateOf<Int?>(if (initial in daysWithData || initial == today) initial.dayOfMonth else null) }

    LaunchedEffect(year) { onYearShown(year) }

    val perYear = remember(daysWithData) { daysWithData.groupingBy { it.year }.eachCount() }
    val firstYear = perYear.keys.minOrNull() ?: today.year
    val years = (firstYear..today.year).toList()

    fun monthHas(y: Int, m: Int): Boolean {
        val ym = YearMonth.of(y, m)
        return (1..ym.lengthOfMonth()).any { ym.atDay(it) in daysWithData }
    }

    fun selectYear(y: Int) {
        year = y
        // Abre no último mês com registro daquele ano.
        month = (12 downTo 1).firstOrNull { monthHas(y, it) } ?: 1
        day = null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RectangleShape,
        containerColor = Walkerias.Panel,
        scrimColor = Color.Black.copy(alpha = 0.6f),
        dragHandle = null,
    ) {
        Column(
            Modifier
                .drawBehind { drawRect(Walkerias.Text, size = Size(size.width, 2.dp.toPx())) }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            // Cabeçalho
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "IR PARA", style = Walkerias.pixel.copy(color = Walkerias.Bg),
                    modifier = Modifier.background(Walkerias.Text).padding(horizontal = 6.dp, vertical = 2.dp)
                )
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.size(44.dp).clickable(role = Role.Button, onClick = onDismiss)
                        .semantics { contentDescription = "Fechar" },
                    contentAlignment = Alignment.Center
                ) { Text("×", style = Walkerias.body.copy(fontSize = 20.sp, color = Walkerias.TextSoft)) }
            }

            // 1 · Barra de atividade por ano
            Text("ANO · BARRA = DIAS REGISTRADOS", style = Walkerias.label, modifier = Modifier.padding(start = 2.dp, top = 4.dp, bottom = 6.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val colW = maxOf(36.dp, maxWidth / years.size)
                Row(Modifier.horizontalScroll(rememberScrollState(Int.MAX_VALUE)), verticalAlignment = Alignment.Bottom) {
                    years.forEach { y ->
                        val n = perYear[y] ?: 0
                        val on = y == year
                        Column(
                            Modifier.width(colW).height(84.dp)
                                .semantics { selected = on; contentDescription = "$y, $n dias registrados" }
                                .clickable(role = Role.Tab) { selectYear(y) },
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

            // 2 · Mapa de calor do ano
            val yearKm = yearDistances.filterKeys { it.year == year }.values.sum()
            Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                Text("$year · ${perYear[year] ?: 0} DIAS", style = Walkerias.label, modifier = Modifier.weight(1f))
                Text("~${Format.km(yearKm)} km no ano", style = Walkerias.small.copy(fontSize = 10.sp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                (1..12).forEach { m ->
                    val ym = YearMonth.of(year, m)
                    val any = monthHas(year, m)
                    val on = m == month
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (on) Walkerias.PanelHi else Color.Transparent)
                            .border(1.dp, if (on) Walkerias.LineStrong else Color.Transparent)
                            .clickable(enabled = any, role = Role.Button) { month = m; day = null }
                            .semantics { contentDescription = "${MONTHS[m - 1]} $year" + if (any) "" else ", sem registro" }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            MONTHS[m - 1], style = Walkerias.pixel.copy(fontSize = 9.sp, color = if (any) Walkerias.TextSoft else Color(0xFF3A3F44)),
                            modifier = Modifier.width(26.dp)
                        )
                        // 31 quadradinhos desenhados de uma vez (mais leve que 31 componentes).
                        Canvas(Modifier.weight(1f).aspectRatio(31f / 1.05f)) {
                            val gap = 2.dp.toPx()
                            val cell = (size.width - gap * 30) / 31
                            for (d in 1..ym.lengthOfMonth()) {
                                val date = ym.atDay(d)
                                if (date.isAfter(today)) continue
                                val lv = level(date in daysWithData, yearDistances[date])
                                val x = (d - 1) * (cell + gap)
                                drawRect(LEVELS[lv], Offset(x, 0f), Size(cell, cell))
                                if (on && d == day) {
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
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Legend("sem dado", NO_DATA, border = true); Legend("<10", LEVELS[1]); Legend("<30", LEVELS[2]); Legend("30+ km", LEVELS[3])
            }

            // 3 · Dias do mês em tamanho de toque
            val ym = YearMonth.of(year, month)
            Text(
                "${MONTHS[month - 1]} $year · ESCOLHA O DIA", style = Walkerias.label,
                modifier = Modifier.padding(start = 2.dp, top = 12.dp, bottom = 6.dp)
            )
            (1..ym.lengthOfMonth()).chunked(8).forEach { week ->
                Row(Modifier.fillMaxWidth().padding(bottom = 3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    week.forEach { d ->
                        val date = ym.atDay(d)
                        val ok = (date in daysWithData || date == today) && !date.isAfter(today)
                        val lv = level(date in daysWithData, yearDistances[date])
                        val on = d == day
                        val bg = when { on -> Walkerias.Text; !ok -> Color.Transparent; else -> LEVELS[lv.coerceAtLeast(1)] }
                        val fg = when { on -> Walkerias.Bg; !ok -> Color(0xFF2A2E32); lv >= 2 -> Walkerias.Bg; else -> Walkerias.Text }
                        Box(
                            Modifier.weight(1f).heightIn(min = 36.dp).background(bg)
                                .border(1.dp, if (on) Walkerias.Accent else bg)
                                .clickable(enabled = ok, role = Role.Button) { day = d }
                                .semantics { contentDescription = "$d de ${MONTHS[month - 1].lowercase(pt)}" + if (ok) "" else ", sem registro" },
                            contentAlignment = Alignment.Center,
                        ) { Text(d.toString(), style = Walkerias.body.copy(fontSize = 12.sp, color = fg), textAlign = TextAlign.Center) }
                    }
                    repeat(8 - week.size) { Spacer(Modifier.weight(1f)) }
                }
            }

            // Rodapé: dia escolhido + abrir
            val chosen = day?.let { ym.atDay(it) }
            Row(
                Modifier.padding(top = 12.dp).fillMaxWidth().border(1.dp, Walkerias.Text).background(Walkerias.PanelHi).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        chosen?.format(DateTimeFormatter.ofPattern("EEE dd.MM.yyyy", pt))?.uppercase(pt) ?: "${MONTHS[month - 1]} $year",
                        style = Walkerias.label.copy(fontSize = 10.sp)
                    )
                    val km = chosen?.let { yearDistances[it] }
                    Text(
                        when {
                            chosen == null -> "Toque num dia acima"
                            km != null && km >= 100 -> "${Format.km(km)} km"
                            else -> "Dia registrado"
                        },
                        style = Walkerias.body.copy(fontSize = 15.sp)
                    )
                }
                BlockButton(
                    "ABRIR", enabled = chosen != null, modifier = Modifier.width(96.dp),
                    onClick = { chosen?.let { onPick(it) }; onDismiss() }
                )
            }
        }
    }
}

@Composable
private fun Legend(text: String, color: Color, border: Boolean = false) {
    Text(text, style = Walkerias.small.copy(fontSize = 10.sp), modifier = Modifier.padding(start = 6.dp, end = 4.dp))
    Box(Modifier.size(9.dp).background(color).then(if (border) Modifier.border(1.dp, Color(0xFF22262A)) else Modifier))
}

