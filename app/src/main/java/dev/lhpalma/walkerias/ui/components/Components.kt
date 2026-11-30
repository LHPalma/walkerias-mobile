package dev.lhpalma.walkerias.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.ui.theme.Walkerias

enum class Tab(val label: String) { HOJE("HOJE"), EXPLORAR("EXPLORAR"), HISTORICO("HISTORICO"), PERFIL("PERFIL"), AJUSTES("AJUSTES") }

@Composable
fun TopBar(tracking: Boolean) = TopBar(if (tracking) "GRAVANDO" else "PAUSADO", on = tracking, alert = false)

/** Selo do topo com o estado real da gravação; [alert] pinta de amarelo (algo errado). */
@Composable
fun TopBar(label: String, on: Boolean, alert: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("WALKERIAS", style = Walkerias.pixel.copy(fontSize = 22.sp))
        Spacer(Modifier.weight(1f))
        Row(
            modifier = Modifier.border(1.dp, if (alert) Walkerias.Yellow else Color(0xFF3A3F44)).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).background(when { alert -> Walkerias.Yellow; on -> Walkerias.Text; else -> Walkerias.Muted }))
            Spacer(Modifier.size(6.dp))
            Text(label, style = Walkerias.small.copy(color = if (alert) Walkerias.Yellow else Walkerias.TextSoft))
        }
    }
}

/** Barra de seções no topo: a aba ativa fica em bloco branco. */
@Composable
fun TabBar(current: Tab, onSelect: (Tab) -> Unit) {
    Row(Modifier.fillMaxWidth().border(1.dp, Walkerias.Line)) {
        Tab.entries.forEach { tab ->
            val on = tab == current
            Box(
                modifier = Modifier.weight(1f).height(44.dp)
                    .background(if (on) Walkerias.Text else Color.Transparent)
                    .semantics { selected = on }
                    .clickable(role = Role.Tab) { onSelect(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Text(tab.label, maxLines = 1, style = Walkerias.pixel.copy(fontSize = 9.sp, color = if (on) Walkerias.Bg else Walkerias.Muted))
            }
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Walkerias.label.copy(fontSize = 10.sp), modifier = modifier)
}

@Composable
fun Tile(label: String, value: String, unit: String? = null, modifier: Modifier = Modifier, big: Boolean = false) {
    Column(modifier.border(1.dp, Walkerias.Line).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = Walkerias.label)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = Walkerias.value.copy(fontSize = if (big) 28.sp else 18.sp))
            if (unit != null) Text(" $unit", style = Walkerias.small.copy(fontSize = 13.sp), modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

/** Botão no estilo do app: bloco branco (principal) ou só contorno. */
@Composable
fun BlockButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = true, enabled: Boolean = true) {
    Box(
        modifier = modifier.heightIn(min = 48.dp)
            .background(if (primary && enabled) Walkerias.Text else Color.Transparent)
            .border(1.dp, if (primary && enabled) Walkerias.Text else Walkerias.LineStrong)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, textAlign = TextAlign.Center,
            style = Walkerias.pixel.copy(fontSize = 12.sp, color = if (primary && enabled) Walkerias.Bg else if (enabled) Walkerias.Text else Walkerias.Muted)
        )
    }
}

/** Seta pixelada (7x7) para navegar entre dias/meses. */
@Composable
fun PixelArrow(left: Boolean, enabled: Boolean, description: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(44.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val color = if (enabled) Walkerias.TextSoft else Color(0xFF3A3F44)
        Canvas(Modifier.size(14.dp)) {
            val px = size.width / 7f
            val cells = listOf(4 to 0, 3 to 1, 2 to 2, 1 to 3, 2 to 4, 3 to 5, 4 to 6)
            cells.forEach { (x, y) ->
                val cx = if (left) x else 6 - x
                drawRect(color, Offset(cx * px, y * px), Size(px, px))
            }
        }
    }
}

@Composable
fun SegmentedRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().border(1.dp, Walkerias.Line), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                modifier = Modifier.weight(1f).height(44.dp)
                    .background(if (on) Walkerias.Text else Color.Transparent)
                    .semantics { this.selected = on }
                    .clickable(role = Role.RadioButton) { onSelect(i) },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = Walkerias.body.copy(fontSize = 12.sp, color = if (on) Walkerias.Bg else Walkerias.Muted))
            }
        }
    }
}

@Composable
fun RowScope.Divider() {
    Box(Modifier.size(1.dp, 44.dp).background(Walkerias.Line))
}
