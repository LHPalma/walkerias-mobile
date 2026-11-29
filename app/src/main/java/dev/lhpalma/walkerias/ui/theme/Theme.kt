package dev.lhpalma.walkerias.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.R

object Walkerias {
    val Bg = Color(0xFF0B0C0D)
    val Panel = Color(0xFF111315)
    val PanelHi = Color(0xFF16191B)
    val Line = Color(0xFF2A2E32)
    val LineSoft = Color(0xFF1C1F22)
    val LineStrong = Color(0xFF5A6168)
    val Text = Color(0xFFEDEDED)
    val TextSoft = Color(0xFFC4C9CD)
    val Muted = Color(0xFF8E959B)
    val Accent = Color(0xFF6CC4D4)
    /** Destaque do Explorar: ◇ dos bairros, hotspots, avisos. */
    val Yellow = Color(0xFFF2C94C)

    val Mono = FontFamily(
        Font(R.font.plex_mono_regular, FontWeight.Normal),
        Font(R.font.plex_mono_medium, FontWeight.Medium),
        Font(R.font.plex_mono_semibold, FontWeight.SemiBold),
    )
    val Pixel = FontFamily(Font(R.font.silkscreen_regular, FontWeight.Normal))

    val pixel = TextStyle(fontFamily = Pixel, fontSize = 11.sp, color = Text)
    val label = TextStyle(fontFamily = Pixel, fontSize = 9.sp, color = Muted)
    val body = TextStyle(fontFamily = Mono, fontSize = 13.sp, color = Text)
    val small = TextStyle(fontFamily = Mono, fontSize = 11.sp, color = Muted)
    val value = TextStyle(fontFamily = Mono, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Text)
}

@Composable
fun WalkeriasTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Walkerias.Bg,
            surface = Walkerias.Panel,
            primary = Walkerias.Text,
            onPrimary = Walkerias.Bg,
            onBackground = Walkerias.Text,
            onSurface = Walkerias.Text,
            outline = Walkerias.Line,
        ),
        typography = Typography(bodyMedium = Walkerias.body, bodyLarge = Walkerias.body),
        content = content,
    )
}
