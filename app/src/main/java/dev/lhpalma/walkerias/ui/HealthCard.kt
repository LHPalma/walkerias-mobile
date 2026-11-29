package dev.lhpalma.walkerias.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.lhpalma.walkerias.diag.HealthState
import dev.lhpalma.walkerias.diag.TrackingHealth
import dev.lhpalma.walkerias.ui.components.BlockButton
import dev.lhpalma.walkerias.ui.components.SectionLabel
import dev.lhpalma.walkerias.ui.theme.Walkerias
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val Yellow = Color(0xFFF2C94C)

/**
 * Avisos do HOJE sobre a gravação: o que pode ter feito o GPS falhar e como resolver.
 * Não aparece quando está tudo certo.
 */
@Composable
fun HealthCard(h: TrackingHealth, trackingOn: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lines = buildList {
        when (h.state) {
            HealthState.STOPPED -> add("A gravação está ligada, mas o serviço de GPS não está rodando: o sistema fechou o app.")
            HealthState.NO_GPS -> add("O sistema diz que a localização está indisponível agora. Confira se o GPS do celular está ligado.")
            HealthState.STALE -> add("Nenhum ponto novo há ${h.lastFixAgoMin} min, mesmo com a gravação ligada.")
            else -> Unit
        }
        if (h.restarted) add("O sistema tinha fechado o serviço; religuei a gravação ao abrir o app.")
        if (h.gapsToday.isNotEmpty()) {
            val f = DateTimeFormatter.ofPattern("HH:mm")
            fun t(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(f)
            add(
                "O GPS ficou sem pontos ${h.gapsToday.size}x hoje enquanto você se movia: " +
                    h.gapsToday.take(3).joinToString(", ") { "${t(it.fromMillis)}–${t(it.toMillis)} (${it.distM.toInt()} m)" } +
                    ". Os trechos ficam retos no mapa e não abrem névoa nem ruas.",
            )
        }
        if (trackingOn && !h.batteryFree) add("A otimização de bateria está ligada para o Walkerias: com a tela desligada, o Android pode segurar o GPS.")
        if (h.crashAt != null) add("O app fechou sozinho às ${h.crashAt}. O erro foi salvo: exporte o diagnóstico nos Ajustes e me mande.")
    }
    if (lines.isEmpty()) return
    Column(modifier.fillMaxWidth().border(1.dp, Yellow).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("ATENÇÃO NA GRAVAÇÃO")
        lines.forEach { Text("· $it", style = Walkerias.small.copy(color = Walkerias.Text)) }
        if (trackingOn && (!h.batteryFree || h.gapsToday.isNotEmpty() || h.state.alert)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!h.batteryFree) {
                    BlockButton("LIBERAR BATERIA", onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
                        }
                    }, primary = true, modifier = Modifier.weight(1f))
                }
                BlockButton("AJUSTES DO APP", onClick = { openAppSettings(context) }, primary = false, modifier = Modifier.weight(1f))
            }
            Text(
                "Samsung: em Ajustes do app › Bateria, escolha \"Sem restrições\" e tire o Walkerias de \"Apps em suspensão\".",
                style = Walkerias.small.copy(color = Walkerias.TextSoft),
            )
        }
    }
}

fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
