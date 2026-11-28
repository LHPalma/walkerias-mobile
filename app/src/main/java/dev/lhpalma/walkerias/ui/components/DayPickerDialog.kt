package dev.lhpalma.walkerias.ui.components

import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Calendário para pular direto para um dia. Só os dias com registro (e hoje) podem ser
 * escolhidos, então dá para navegar por um histórico espaçado sem cair em dias vazios.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayPickerDialog(
    initial: LocalDate,
    daysWithData: Set<LocalDate>,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val today = LocalDate.now()
    val firstYear = remember(daysWithData) { daysWithData.minOfOrNull { it.year } ?: today.year }
    val selectable = remember(daysWithData) {
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                val date = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate()
                return date == today || date in daysWithData
            }

            override fun isSelectableYear(year: Int) = year in firstYear..today.year
        }
    }
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        yearRange = firstYear..today.year,
        selectableDates = selectable,
    )
    val colors = DatePickerDefaults.colors(
        containerColor = Walkerias.Panel,
        titleContentColor = Walkerias.Muted,
        headlineContentColor = Walkerias.Text,
        weekdayContentColor = Walkerias.Muted,
        subheadContentColor = Walkerias.Muted,
        navigationContentColor = Walkerias.Text,
        yearContentColor = Walkerias.Text,
        disabledYearContentColor = Color(0xFF3A3F44),
        currentYearContentColor = Walkerias.Accent,
        selectedYearContentColor = Walkerias.Bg,
        selectedYearContainerColor = Walkerias.Text,
        dayContentColor = Walkerias.Text,
        disabledDayContentColor = Color(0xFF3A3F44),
        selectedDayContentColor = Walkerias.Bg,
        selectedDayContainerColor = Walkerias.Text,
        todayContentColor = Walkerias.Accent,
        todayDateBorderColor = Walkerias.Accent,
        dividerColor = Walkerias.Line,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        colors = colors,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let {
                    onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                }
                onDismiss()
            }) { Text("ABRIR", style = Walkerias.pixel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("CANCELAR", style = Walkerias.pixel.copy(color = Walkerias.Muted)) }
        },
    ) {
        DatePicker(
            state = state,
            colors = colors,
            title = {
                Text(
                    "DIAS COM REGISTRO FICAM ACESOS",
                    style = Walkerias.label.copy(fontSize = Walkerias.label.fontSize),
                    modifier = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)
                )
            },
        )
    }
}
