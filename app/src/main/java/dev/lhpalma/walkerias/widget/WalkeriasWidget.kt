package dev.lhpalma.walkerias.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.action.actionStartService
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.lhpalma.walkerias.location.TrackingService
import dev.lhpalma.walkerias.ui.MainActivity

private val Bg = Color(0xFF111315)
private val Line = Color(0xFF2A2E32)
private val TextMain = Color(0xFFEDEDED)
private val TextMuted = Color(0xFF8E959B)
private val Dark = Color(0xFF0B0C0D)

class WalkeriasWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WalkeriasWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetUpdater.refreshNow(context)
    }
}

/**
 * Widget da tela inicial. Usa SizeMode.Exact: um único layout no tamanho atual,
 * para mandar a imagem do mapa uma vez só (o Android limita o tamanho dos dados do widget).
 */
class WalkeriasWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { Content() }
    }

    @Composable
    private fun Content() {
        val context = LocalContext.current
        val prefs = currentState<Preferences>()
        val size = LocalSize.current
        val data = WidgetData(
            distance = prefs[WidgetKeys.distance] ?: "0,0",
            moving = prefs[WidgetKeys.moving] ?: "0 min",
            stops = prefs[WidgetKeys.stops] ?: "0",
            lastTime = prefs[WidgetKeys.lastTime] ?: "--:--",
            tracking = prefs[WidgetKeys.tracking] ?: false,
        )
        val version = prefs[WidgetKeys.mapVersion] ?: 0L
        val hasMap = prefs[WidgetKeys.hasMap] ?: false
        val bitmap = remember(version, hasMap) { if (hasMap) loadMap(context) else null }

        val openApp: Action = actionStartActivity<MainActivity>()
        val resume: Action = actionStartService(TrackingService.startIntent(context), isForegroundService = true)

        Box(
            modifier = GlanceModifier.fillMaxSize().background(Bg)
                .clickable(if (data.tracking) openApp else resume)
        ) {
            when {
                size.width < 180.dp && size.height < 180.dp -> Small(bitmap, data)
                size.height < 180.dp -> Wide(bitmap, data)
                else -> Large(bitmap, data)
            }
        }
    }

    @Composable
    private fun MapImage(bitmap: Bitmap?, data: WidgetData, modifier: GlanceModifier) {
        Box(modifier = modifier.background(Bg), contentAlignment = Alignment.Center) {
            if (bitmap != null) {
                Image(
                    provider = ImageProvider(bitmap),
                    contentDescription = "Mapa com o trajeto de hoje",
                    contentScale = ContentScale.Crop,
                    modifier = GlanceModifier.fillMaxSize()
                )
            } else {
                Label("NADA GRAVADO HOJE", TextMuted)
            }
            if (!data.tracking) {
                Box(modifier = GlanceModifier.background(TextMain).padding(horizontal = 8.dp, vertical = 3.dp)) {
                    Label("PAUSADO · TOQUE", Dark)
                }
            }
        }
    }

    @Composable
    private fun Small(bitmap: Bitmap?, data: WidgetData) {
        Column(modifier = GlanceModifier.fillMaxSize()) {
            MapImage(bitmap, data, GlanceModifier.fillMaxWidth().defaultWeight())
            Row(
                modifier = GlanceModifier.fillMaxWidth().background(Bg).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Value("${data.distance} km", 16)
                Spacer(GlanceModifier.defaultWeight())
                Label(data.lastTime, TextMuted)
            }
        }
    }

    @Composable
    private fun Wide(bitmap: Bitmap?, data: WidgetData) {
        Row(modifier = GlanceModifier.fillMaxSize()) {
            MapImage(bitmap, data, GlanceModifier.fillMaxHeight().defaultWeight())
            Spacer(GlanceModifier.width(1.dp).fillMaxHeight().background(Line))
            Column(modifier = GlanceModifier.width(150.dp).fillMaxHeight().padding(12.dp)) {
                Header(data)
                Spacer(GlanceModifier.defaultWeight())
                Value("${data.distance} km", 26)
                Label("PERCORRIDOS", TextMuted)
                Spacer(GlanceModifier.height(8.dp))
                Label("> ${data.moving} em movimento", TextMain)
                Label("> ${data.stops} paradas", TextMain)
            }
        }
    }

    @Composable
    private fun Large(bitmap: Bitmap?, data: WidgetData) {
        Column(modifier = GlanceModifier.fillMaxSize()) {
            Row(modifier = GlanceModifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                Header(data)
            }
            Spacer(GlanceModifier.fillMaxWidth().height(1.dp).background(Line))
            MapImage(bitmap, data, GlanceModifier.fillMaxWidth().defaultWeight())
            Spacer(GlanceModifier.fillMaxWidth().height(1.dp).background(Line))
            Row(modifier = GlanceModifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Stat("DISTANCIA", "${data.distance} km", GlanceModifier.defaultWeight())
                Stat("EM MOVIMENTO", data.moving, GlanceModifier.defaultWeight())
                Stat("PARADAS", data.stops, GlanceModifier.defaultWeight())
            }
        }
    }

    @Composable
    private fun Header(data: WidgetData) {
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = GlanceModifier.background(TextMain).padding(horizontal = 6.dp, vertical = 1.dp)) {
                Label("HOJE", Dark)
            }
            Spacer(GlanceModifier.defaultWeight())
            Label(if (data.tracking) "REC ${data.lastTime}" else "PAUSADO", TextMuted)
        }
    }

    @Composable
    private fun Stat(label: String, value: String, modifier: GlanceModifier) {
        Column(modifier = modifier) {
            Label(label, TextMuted)
            Value(value, 18)
        }
    }

    @Composable
    private fun Label(text: String, color: Color) {
        Text(
            text = text,
            style = TextStyle(color = ColorProvider(color), fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        )
    }

    @Composable
    private fun Value(text: String, sizeSp: Int) {
        Text(
            text = text,
            style = TextStyle(
                color = ColorProvider(TextMain), fontSize = sizeSp.sp,
                fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace
            )
        )
    }

    private fun loadMap(context: Context): Bitmap? {
        val file = WidgetUpdater.mapFile(context)
        if (!file.exists()) return null
        // RGB_565 usa metade da memória; suficiente para um mapa escuro.
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private data class WidgetData(
        val distance: String,
        val moving: String,
        val stops: String,
        val lastTime: String,
        val tracking: Boolean,
    )
}

