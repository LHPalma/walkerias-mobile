package dev.lhpalma.walkerias.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.domain.profile.AchievementCategory
import dev.lhpalma.walkerias.domain.profile.AchievementState
import dev.lhpalma.walkerias.domain.profile.ProfileSummary
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Aba PERFIL: RESUMO (quem você é no app, números e recordes) e CONQUISTAS (todas, por
 * categoria). Os números saem das coleções; nada aqui é digitado à mão além do nome.
 */
@Composable
fun ProfileScreen(summary: ProfileSummary, name: String, onName: (String) -> Unit) {
    var sub by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SubTab("RESUMO", sub == 0, Modifier.weight(1f)) { sub = 0 }
            SubTab("CONQUISTAS", sub == 1, Modifier.weight(1f)) { sub = 1 }
        }
        if (sub == 0) Resumo(summary, name, onName, onAll = { sub = 1 }) else Conquistas(summary)
    }
}

@Composable
private fun SubTab(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.fillMaxWidth().height(36.dp)
            .background(if (on) Walkerias.Text else Color.Transparent)
            .border(1.dp, if (on) Walkerias.Text else Walkerias.Line)
            .semantics { selected = on }
            .clickable(role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Walkerias.pixel.copy(fontSize = 10.sp, color = if (on) Walkerias.Bg else Walkerias.TextSoft))
    }
}

private val DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")
private val SHORT = DateTimeFormatter.ofPattern("dd/MM")
private val BR = Locale("pt", "BR")
private fun day(d: Long) = LocalDate.ofEpochDay(d)
private fun dateOf(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
private fun km(v: Double) = if (v >= 100) "%.0f".format(BR, v) else "%.1f".format(BR, v)

// ---------------------------------------------------------------- RESUMO

@Composable
private fun Resumo(s: ProfileSummary, name: String, onName: (String) -> Unit, onAll: () -> Unit) {
    var editing by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(Modifier.size(64.dp))
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    name.ifBlank { "EXPLORADOR" }.uppercase(BR),
                    style = Walkerias.pixel.copy(fontSize = 18.sp),
                    modifier = Modifier.clickable(onClickLabel = "Mudar o nome") { editing = true },
                )
                Text(
                    s.firstDay?.let { "Explorando desde ${day(it).format(DATE)}" } ?: "Grave um dia para começar",
                    style = Walkerias.small.copy(color = Walkerias.TextSoft),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(Walkerias.Yellow))
                    Spacer(Modifier.width(6.dp))
                    Text("${s.input.daysTotal} dias gravados", style = Walkerias.small)
                }
            }
        }

        val i = s.input
        val tiles = listOf(
            Triple("KM A PÉ", km(i.walkKmTotal), ""),
            Triple("BAIRROS", "${i.districtsVisited}", if (i.city.of > 0) " /${i.city.of}" else ""),
            Triple("RUAS", "${i.streetsDiscovered}", ""),
            Triple("ESTAÇÕES", "${s.stationsTouched}", if (s.stationsTotal > 0) " /${s.stationsTotal}" else ""),
            Triple("ACHADOS", "${i.spots}", if (s.spotsTotal > 0) " /${s.spotsTotal}" else ""),
            Triple("NÉVOA", "%.1f".format(BR, i.fogKm2), " km²"),
        )
        tiles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (label, value, of) -> StatTile(label, value, of, Modifier.weight(1f)) }
            }
        }

        Column(Modifier.fillMaxWidth().border(1.dp, Walkerias.LineStrong).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("CONQUISTAS", style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.TextSoft), modifier = Modifier.weight(1f))
                Text("${s.done}", style = Walkerias.value.copy(fontSize = 18.sp))
                Text(" / ${s.achievements.size}", style = Walkerias.small.copy(fontSize = 12.sp), modifier = Modifier.padding(bottom = 2.dp))
            }
            Bar(s.done.toFloat() / s.achievements.size.coerceAtLeast(1), Walkerias.Yellow, 6)
            val recent = s.recent.take(3)
            if (recent.isNotEmpty()) {
                Text("ÚLTIMAS", style = Walkerias.label.copy(fontSize = 8.sp))
                recent.forEach { a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Badge(a, Modifier.size(36.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.achievement.name, style = Walkerias.body.copy(fontWeight = FontWeight.SemiBold))
                            Text(a.achievement.desc, style = Walkerias.small)
                        }
                        s.unlocked[a.achievement.id]?.let { Text(dateOf(it).format(SHORT), style = Walkerias.small.copy(fontSize = 10.sp)) }
                    }
                }
            } else {
                Text("Nenhuma ainda. Ande um pouco: a primeira sai com 1 km.", style = Walkerias.small)
            }
            Box(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).border(1.dp, Walkerias.LineStrong).clickable(role = Role.Button, onClick = onAll),
                contentAlignment = Alignment.Center,
            ) { Text("VER TODAS >", style = Walkerias.pixel.copy(fontSize = 10.sp)) }
        }

        Column {
            Text("RECORDES", style = Walkerias.label.copy(fontSize = 10.sp), modifier = Modifier.padding(bottom = 4.dp))
            Record("Dia mais andado", s.bestDay?.let { (d, k) -> "${km(k)} km · ${day(d).format(SHORT)}" } ?: "—")
            Record("Sequência atual", if (s.streakCurrent == 0) "—" else "${s.streakCurrent} dias" + if (s.streakCurrent >= i.streakBest) " (recorde)" else " (recorde ${i.streakBest})")
            Record("Viagem de trilho mais longa", if (s.railMaxStations == 0) "—" else "${s.railMaxStations} estações")
        }
    }
    if (editing) NameDialog(name, onDismiss = { editing = false }, onSave = { onName(it); editing = false })
}

@Composable
private fun StatTile(label: String, value: String, of: String, modifier: Modifier) {
    Column(modifier.border(1.dp, Walkerias.Line).padding(horizontal = 8.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = Walkerias.label.copy(fontSize = 8.sp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = Walkerias.value.copy(fontSize = 20.sp))
            if (of.isNotEmpty()) Text(of, style = Walkerias.small, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

@Composable
private fun Record(label: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Walkerias.body.copy(fontSize = 12.sp, color = Walkerias.TextSoft), modifier = Modifier.weight(1f))
        Text(value, style = Walkerias.body.copy(fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.LineSoft))
}

@Composable
private fun NameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Walkerias.Panel,
        shape = RectangleShape,
        title = { Text("SEU NOME", style = Walkerias.pixel.copy(fontSize = 14.sp)) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it.take(24) }, singleLine = true,
                textStyle = Walkerias.body, shape = RectangleShape,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Walkerias.Text, unfocusedBorderColor = Walkerias.LineStrong, cursorColor = Walkerias.Text),
            )
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text("SALVAR", style = Walkerias.pixel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CANCELAR", style = Walkerias.pixel.copy(color = Walkerias.Muted)) } },
    )
}

// ---------------------------------------------------------------- CONQUISTAS

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Conquistas(s: ProfileSummary) {
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    val groups = remember(s, filter) {
        s.achievements.groupBy { it.achievement.category }.filterKeys { filter == null || it.name == filter }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        item {
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("DESBLOQUEADAS", style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.TextSoft), modifier = Modifier.weight(1f))
                    Text("${s.done}", style = Walkerias.value.copy(fontSize = 22.sp))
                    Text(" / ${s.achievements.size}", style = Walkerias.small.copy(fontSize = 13.sp), modifier = Modifier.padding(bottom = 3.dp))
                }
                Bar(s.done.toFloat() / s.achievements.size.coerceAtLeast(1), Walkerias.Yellow, 6)
                FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("TODAS", filter == null) { filter = null }
                    AchievementCategory.entries.forEach { c -> Chip(c.label, filter == c.name) { filter = c.name } }
                }
            }
        }
        groups.forEach { (cat, list) ->
            item(key = "h-" + cat.name) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 6.dp).semantics { heading() },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(cat.label, style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.TextSoft), modifier = Modifier.weight(1f))
                    Text("${list.count { it.done }} / ${list.size}", style = Walkerias.small)
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.Line))
            }
            items(list, key = { it.achievement.id }) { a -> AchievementRow(a, s.unlocked[a.achievement.id]) }
        }
        if (filter == null) {
            item(key = "bus") {
                Column(Modifier.padding(top = 16.dp)) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("ONIBUS", style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.TextSoft), modifier = Modifier.weight(1f))
                        Text("EM BREVE", style = Walkerias.pixel.copy(fontSize = 9.sp, color = Walkerias.Bg), modifier = Modifier.background(Walkerias.Muted).padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.Line))
                    Row(Modifier.heightIn(min = 60.dp), verticalAlignment = Alignment.CenterVertically) {
                        PixelIcon(BUS_ICON, Walkerias.LineStrong, Modifier.size(40.dp).border(1.dp, Walkerias.Line).padding(6.dp))
                        Spacer(Modifier.width(12.dp))
                        Text("Coleção de pontos de ônibus: conquistas de pontos, linhas e terminais entram quando a coleção existir.", style = Walkerias.small)
                    }
                }
            }
        }
    }
}

@Composable
private fun Chip(text: String, on: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 32.dp)
            .background(if (on) Walkerias.Text else Color.Transparent)
            .border(1.dp, if (on) Walkerias.Text else Walkerias.Line)
            .semantics { selected = on }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = Walkerias.pixel.copy(fontSize = 9.sp, color = if (on) Walkerias.Bg else Walkerias.TextSoft)) }
}

@Composable
private fun AchievementRow(a: AchievementState, unlockedMillis: Long?) {
    val secret = a.secret
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Badge(a, Modifier.size(40.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                if (secret) "???" else a.achievement.name,
                style = Walkerias.body.copy(fontWeight = FontWeight.SemiBold, color = when { a.done -> Walkerias.Text; secret -> Walkerias.Muted; else -> Walkerias.TextSoft }),
            )
            Text(if (secret) a.achievement.hint!! else a.achievement.desc, style = Walkerias.small.copy(lineHeight = 15.sp))
            if (!a.done && !secret) Bar(a.fraction, Walkerias.Muted, 4)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            when { a.done -> unlockedMillis?.let { dateOf(it).format(SHORT) } ?: "hoje"; secret -> "segredo"; else -> a.progress },
            style = Walkerias.small.copy(fontSize = 10.sp, color = if (a.done) Walkerias.Yellow else Walkerias.TextSoft),
            textAlign = TextAlign.End,
            modifier = Modifier.width(76.dp),
        )
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.LineSoft))
}

@Composable
private fun Bar(fraction: Float, color: Color, heightDp: Int) {
    Box(Modifier.fillMaxWidth().height(heightDp.dp).background(Walkerias.LineSoft)) {
        val f = fraction.coerceIn(0f, 1f)
        if (f > 0f) Box(Modifier.fillMaxHeight().fillMaxWidth(maxOf(f, 0.02f)).background(color))
    }
}

// ---------------------------------------------------------------- ícones em pixel

/** Medalha da conquista: amarela quando desbloqueada, cinza (tracejada se segredo) quando não. */
@Composable
private fun Badge(a: AchievementState, modifier: Modifier) {
    val secret = a.secret
    val color = if (a.done) Walkerias.Yellow else Walkerias.LineStrong
    Box(
        modifier
            .then(if (a.done) Modifier.background(Walkerias.PanelHi) else Modifier)
            .then(if (secret) Modifier.dashed() else Modifier.border(1.dp, if (a.done) Walkerias.Yellow else Walkerias.Line))
            .padding(6.dp)
            .semantics { contentDescription = if (a.done) "Desbloqueada" else if (secret) "Segredo" else "Bloqueada" },
    ) { PixelIcon(if (secret) SECRET_ICON else ICONS.getValue(a.achievement.category), color, Modifier.fillMaxSize()) }
}

private fun Modifier.dashed(): Modifier = drawBehind {
    drawRect(
        Walkerias.LineStrong,
        style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
    )
}

private val ICONS = mapOf(
    AchievementCategory.WALK to "M3 2h3v5H3z M4 8h2v2H4z M10 5h3v5h-3z M11 11h2v2h-2z",
    AchievementCategory.STREAK to "M2 3h12v11H2z M3 6h10v7H3z M4 1h1v3H4z M11 1h1v3h-1z M5 8h2v2H5z",
    AchievementCategory.DISTRICT to "M2 2h8l4 4v8H2z M4 4h5l3 3v5H4z M7 7h2v2H7z",
    AchievementCategory.STREET to "M2 1h2v14H2z M12 1h2v14h-2z M7 2h2v3H7z M7 7h2v3H7z M7 12h2v3H7z",
    AchievementCategory.RAIL to "M4 1h8v10H4z M6 3h4v3H6z M5 12h2v2H5z M9 12h2v2H9z M3 14h10v1H3z",
    AchievementCategory.SPOT to "M3 2h10v9H3z M5 4h6v5H5z M7 11h2v4H7z",
    AchievementCategory.FOG to "M5 4h5v2h2v2h2v4H2V8h3z",
    AchievementCategory.SECRET to "M6 2h5v2H8v8h3v2H6v-2H4V4h2z",
)
private const val SECRET_ICON = "M5 2h6v2h1v4h-2v1H9v2H7V8h1V7h2V4H6v2H4V4h1z M7 12h2v2H7z"
private const val BUS_ICON = "M3 2h10v10H3z M5 4h6v3H5z M4 12h2v2H4z M10 12h2v2h-2z"

/** Desenha um ícone 16x16 descrito com M/h/v/H/V/l/z (o mesmo formato do design). */
@Composable
private fun PixelIcon(spec: String, color: Color, modifier: Modifier) {
    val path = remember(spec) { parsePixelPath(spec) }
    Canvas(modifier) {
        val k = minOf(size.width, size.height) / 16f
        translate((size.width - 16 * k) / 2, (size.height - 16 * k) / 2) {
            scale(k, k, pivot = Offset.Zero) { drawPath(path, color) }
        }
    }
}

/** Só o necessário para os ícones: M x y, h/v/H/V, l dx dy e z. */
internal fun parsePixelPath(spec: String): Path {
    val p = Path().apply { fillType = PathFillType.EvenOdd }
    val tokens = Regex("[MmHhVvLlZz]|-?\\d+(\\.\\d+)?").findAll(spec).map { it.value }.toList()
    var i = 0; var x = 0f; var y = 0f; var cmd = 'M'
    fun num() = tokens[i++].toFloat()
    while (i < tokens.size) {
        val t = tokens[i]
        if (t[0].isLetter()) { cmd = t[0]; i++; if (cmd == 'Z' || cmd == 'z') { p.close(); continue } }
        when (cmd) {
            'M' -> { x = num(); y = num(); p.moveTo(x, y); cmd = 'L' }
            'L' -> { x = num(); y = num(); p.lineTo(x, y) }
            'l' -> { x += num(); y += num(); p.lineTo(x, y) }
            'h' -> { x += num(); p.lineTo(x, y) }
            'v' -> { y += num(); p.lineTo(x, y) }
            'H' -> { x = num(); p.lineTo(x, y) }
            'V' -> { y = num(); p.lineTo(x, y) }
            else -> i++
        }
    }
    return p
}

/** Boneco em pixel do perfil. */
@Composable
private fun Avatar(modifier: Modifier) {
    val body = remember { parsePixelPath("M6 3h4v1h1v3h-1v1H6V7H5V4h1z M4 10h8v1h1v3H3v-3h1z") }
    val cap = remember { parsePixelPath("M5 4h6v1H5z") }
    Canvas(modifier.background(Walkerias.PanelHi).border(1.dp, Color(0xFF3A3F44)).semantics { contentDescription = "Avatar" }) {
        val k = size.width / 16f
        scale(k, k, pivot = Offset.Zero) {
            drawPath(body, Walkerias.Text)
            drawPath(cap, Walkerias.Yellow)
        }
    }
}
