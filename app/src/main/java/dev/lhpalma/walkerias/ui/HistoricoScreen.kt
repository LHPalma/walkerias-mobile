package dev.lhpalma.walkerias.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.domain.Format
import dev.lhpalma.walkerias.ui.components.BlockButton
import dev.lhpalma.walkerias.ui.components.DayPickerSheet
import dev.lhpalma.walkerias.ui.components.PixelArrow
import dev.lhpalma.walkerias.ui.components.Tile
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val pt = Locale.forLanguageTag("pt-BR")

private fun levelColor(meters: Double?): Color = when {
    meters == null || meters <= 0 -> Walkerias.LineSoft
    meters < 10_000 -> Color(0xFF3A3F44)
    meters < 20_000 -> Color(0xFF7A8187)
    else -> Walkerias.Text
}

@Composable
fun HistoricoScreen(
    month: YearMonth,
    distances: Map<LocalDate, Double>,
    onShiftMonth: (Long) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
    daysWithData: Set<LocalDate> = emptySet(),
    yearDistances: Map<LocalDate, Double> = emptyMap(),
    onPickerYear: (Int) -> Unit = {},
) {
    var showPicker by remember { mutableStateOf(false) }
    if (showPicker) {
        DayPickerSheet(
            initial = if (YearMonth.from(LocalDate.now()) == month) LocalDate.now() else month.atEndOfMonth(),
            daysWithData = daysWithData, yearDistances = yearDistances,
            onYearShown = onPickerYear, onPick = onOpenDay, onDismiss = { showPicker = false }
        )
    }
    val today = LocalDate.now()
    var selected by remember(month) { mutableStateOf(if (YearMonth.from(today) == month) today else month.atEndOfMonth()) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            PixelArrow(true, true, "Mês anterior") { onShiftMonth(-1) }
            Text(
                month.format(DateTimeFormatter.ofPattern("MMMM yyyy", pt)).uppercase(pt),
                style = Walkerias.pixel.copy(fontSize = 14.sp), textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f).heightIn(min = 44.dp).wrapContentHeight()
                    .clickable(role = Role.Button, onClickLabel = "Escolher dia no calendário") { showPicker = true }
            )
            PixelArrow(false, month < YearMonth.from(today), "Próximo mês") { onShiftMonth(1) }
        }

        Column(Modifier.padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth()) {
                listOf("D", "S", "T", "Q", "Q", "S", "S").forEach {
                    Text(it, style = Walkerias.label, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(vertical = 2.dp))
                }
            }
            // Semana começando no domingo.
            val offset = month.atDay(1).dayOfWeek.value % 7
            val cells = List(offset) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
            cells.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    week.forEach { date ->
                        Box(Modifier.weight(1f)) {
                            if (date != null) DayCell(date, distances[date], date == selected, date.isAfter(today)) { selected = date }
                        }
                    }
                    repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Text("menos ", style = Walkerias.small.copy(fontSize = 10.sp))
                listOf(null, 5_000.0, 15_000.0, 25_000.0).forEach {
                    Box(Modifier.padding(horizontal = 2.dp).size(10.dp).background(levelColor(it)))
                }
                Text(" mais km", style = Walkerias.small.copy(fontSize = 10.sp))
            }
        }

        val total = distances.values.sum()
        val recorded = distances.count { it.value > 0 }
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tile("NO MES", Format.km(total), "km", Modifier.weight(1f))
            Tile("DIAS GRAVADOS", recorded.toString(), modifier = Modifier.weight(1f))
        }

        val selKm = distances[selected]
        Row(
            Modifier.padding(horizontal = 12.dp).fillMaxWidth().border(1.dp, Walkerias.Text).background(Walkerias.PanelHi).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(selected.format(DateTimeFormatter.ofPattern("EEE dd.MM", pt)).uppercase(pt), style = Walkerias.label.copy(fontSize = 10.sp))
                Text(
                    if (selKm == null || selKm <= 0) "Nada gravado neste dia" else "${Format.km(selKm)} km",
                    style = Walkerias.body.copy(fontSize = 14.sp)
                )
            }
            BlockButton("ABRIR", onClick = { onOpenDay(selected) }, modifier = Modifier.width(96.dp), enabled = selKm != null)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun DayCell(date: LocalDate, meters: Double?, selected: Boolean, future: Boolean, onClick: () -> Unit) {
    val description = if (meters == null) "${date.dayOfMonth}, sem dados" else "${date.dayOfMonth}, ${Format.km(meters)} km"
    Column(
        Modifier.fillMaxWidth().height(44.dp)
            .background(if (selected) Walkerias.PanelHi else Color.Transparent)
            .border(1.dp, if (selected) Walkerias.Text else Walkerias.LineSoft)
            .clickable(enabled = !future, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            date.dayOfMonth.toString(),
            style = Walkerias.body.copy(fontSize = 12.sp, color = if (future) Color(0xFF3A3F44) else Walkerias.TextSoft)
        )
        Spacer(Modifier.height(4.dp))
        Box(Modifier.size(16.dp, 4.dp).background(if (future) Color.Transparent else levelColor(meters)))
    }
}
