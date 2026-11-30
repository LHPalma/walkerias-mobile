package dev.lhpalma.walkerias.ui

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.data.Effect
import dev.lhpalma.walkerias.data.EffectsMode
import dev.lhpalma.walkerias.data.MapMode
import dev.lhpalma.walkerias.data.Settings
import dev.lhpalma.walkerias.diag.TrackingHealth
import dev.lhpalma.walkerias.location.Permissions
import dev.lhpalma.walkerias.ui.components.BlockButton
import dev.lhpalma.walkerias.ui.components.SectionLabel
import dev.lhpalma.walkerias.ui.components.SegmentedRow
import dev.lhpalma.walkerias.ui.theme.Walkerias
import kotlin.math.roundToInt

private val intervals = listOf(30, 60, 120)

@Composable
fun AjustesScreen(
    settings: Settings,
    onMapMode: (MapMode) -> Unit,
    onAutoZoom: (Int) -> Unit,
    onWidgetSameMode: (Boolean) -> Unit,
    onStreetNames: (Boolean) -> Unit = {},
    onInterval: (Int) -> Unit,
    onOnlyMoving: (Boolean) -> Unit,
    onDeleteHistory: () -> Unit,
    onClearDemo: () -> Unit = {},
    onGenerateYesterday: () -> Unit = {},
    onLiveDemo: () -> Unit = {},
    demoRunning: Boolean = false,
    onImportGoogle: (Uri) -> Unit = {},
    onClearImported: () -> Unit = {},
    importing: Boolean = false,
    importStatus: String? = null,
    onGenerateCommute: () -> Unit = {},
    onRedetect: () -> Unit = {},
    redetecting: Boolean = false,
    onMotionGranted: () -> Unit = {},
    onVehiclesDiscover: (Boolean) -> Unit = {},
    onRegionsWifiOnly: (Boolean) -> Unit = {},
    onDownloadRegions: () -> Unit = {},
    onOpenCities: () -> Unit = {},
    regionStatus: String? = null,
    regionSummary: String = "",
    onDownloadStreets: () -> Unit = {},
    health: TrackingHealth = TrackingHealth(),
    onExportDiagnostics: () -> Unit = {},
    diagnosticsStatus: suspend () -> String = { "" },
    streetStatus: String? = null,
    onEffectsMode: (EffectsMode) -> Unit = {},
    onEffect: (Effect, Boolean) -> Unit = { _, _ -> },
) {
    val context = LocalContext.current
    var motionGranted by remember { mutableStateOf(Permissions.hasActivity(context)) }
    val askMotion = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        motionGranted = ok
        if (ok) onMotionGranted()
    }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportGoogle(uri)
    }
    var confirmDelete by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(20.dp))
        SectionLabel("MAPA / PREDIOS EM 3D", Modifier.padding(bottom = 10.dp))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ModeOption("Automático", "3D de perto, 2D ao afastar o zoom.", settings.mapMode == MapMode.AUTO) { onMapMode(MapMode.AUTO) }
            ModeOption("Sempre 3D", "Prédios em 3D em qualquer zoom. Mais pesado em áreas densas.", settings.mapMode == MapMode.ALWAYS_3D) { onMapMode(MapMode.ALWAYS_3D) }
            ModeOption("Só 2D", "Mapa plano, sem prédios levantados. O mais leve.", settings.mapMode == MapMode.ONLY_2D) { onMapMode(MapMode.ONLY_2D) }
        }

        if (settings.mapMode == MapMode.AUTO) {
            var zoom by remember(settings.autoZoom) { mutableFloatStateOf(settings.autoZoom.toFloat()) }
            Column(Modifier.padding(top = 10.dp).fillMaxWidth().border(1.dp, Walkerias.Line).padding(12.dp)) {
                Row {
                    Text("Trocar para 2D abaixo do zoom", style = Walkerias.body.copy(fontSize = 12.sp, color = Walkerias.TextSoft), modifier = Modifier.weight(1f))
                    Text(zoom.roundToInt().toString(), style = Walkerias.body.copy(fontSize = 12.sp))
                }
                Slider(
                    value = zoom, onValueChange = { zoom = it },
                    onValueChangeFinished = { onAutoZoom(zoom.roundToInt()) },
                    valueRange = 13f..17f, steps = 3,
                    colors = SliderDefaults.colors(
                        thumbColor = Walkerias.Text, activeTrackColor = Walkerias.Text,
                        inactiveTrackColor = Walkerias.Line, activeTickColor = Walkerias.Bg, inactiveTickColor = Walkerias.Muted
                    )
                )
                Row {
                    Text("13 · cidade", style = Walkerias.small.copy(fontSize = 10.sp), modifier = Modifier.weight(1f))
                    Text("15 · bairro", style = Walkerias.small.copy(fontSize = 10.sp), modifier = Modifier.weight(1f))
                    Text("17 · rua", style = Walkerias.small.copy(fontSize = 10.sp))
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        SwitchRow("Nome das ruas", "avenidas a partir do zoom 13, ruas a partir do 15", settings.streetNames, onStreetNames)

        Spacer(Modifier.height(24.dp))
        SectionLabel("DIAGNÓSTICO", Modifier.padding(bottom = 6.dp))
        Text(
            "Gravação: ${health.state.label}" +
                (health.lastFixAgoMin?.let { " · último ponto há $it min" } ?: "") +
                "\nBateria: " + (if (health.batteryFree) "fora da otimização" else "otimizada (pode parar o GPS no bolso)") +
                "\nBuracos no GPS hoje: ${health.gapsToday.size}" +
                (health.crashAt?.let { "\nÚltimo fechamento inesperado: $it" } ?: ""),
            style = Walkerias.small, modifier = Modifier.padding(bottom = 8.dp),
        )
        var statusText by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) { statusText = diagnosticsStatus() }
        BlockButton("EXPORTAR DIAGNÓSTICO", onClick = onExportDiagnostics, primary = false, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        BlockButton("AJUSTES DE BATERIA DO APP", onClick = { openAppSettings(context) }, primary = false, modifier = Modifier.fillMaxWidth())
        Text(
            "O diagnóstico junta o registro do serviço de GPS, os erros de quando o app fechou e o banco com seus pontos num .zip. Mande pelo chat para análise.",
            style = Walkerias.small.copy(fontSize = 10.sp), modifier = Modifier.padding(top = 6.dp),
        )
        statusText?.let { st ->
            var open by remember { mutableStateOf(false) }
            Text(if (open) "▾ DETALHES" else "▸ DETALHES", style = Walkerias.label, modifier = Modifier.padding(top = 8.dp).clickable { open = !open })
            if (open) Text(st, style = Walkerias.small.copy(fontSize = 10.sp), modifier = Modifier.padding(top = 4.dp))
        }

        Spacer(Modifier.height(20.dp))
        SectionLabel("EFEITOS", Modifier.padding(bottom = 8.dp))
        val modes = EffectsMode.entries
        SegmentedRow(listOf("PERFORMANCE", "BELEZA", "AVANÇADO"), modes.indexOf(settings.effectsMode)) { onEffectsMode(modes[it]) }
        Text(
            when (settings.effectsMode) {
                EffectsMode.PERFORMANCE -> "Sem animações. Mais leve e gasta menos bateria."
                EffectsMode.BEAUTY -> "Todos os efeitos ligados."
                EffectsMode.ADVANCED -> "Escolha efeito por efeito."
            },
            style = Walkerias.small, modifier = Modifier.padding(top = 6.dp),
        )
        if (settings.effectsMode == EffectsMode.ADVANCED) {
            Effect.entries.forEach { e ->
                SwitchRow(e.title, e.subtitle, e in settings.customEffects) { onEffect(e, it) }
            }
        }

        Spacer(Modifier.height(20.dp))
        SectionLabel("WIDGET", Modifier.padding(bottom = 4.dp))
        SwitchRow("Usar o mesmo modo no widget", "desligado: widget sempre em 2D", settings.widgetSameMode, onWidgetSameMode)

        Spacer(Modifier.height(20.dp))
        SectionLabel("GRAVACAO", Modifier.padding(bottom = 8.dp))
        Text("Intervalo entre pontos", style = Walkerias.body.copy(fontSize = 12.sp, color = Walkerias.TextSoft), modifier = Modifier.padding(bottom = 8.dp))
        SegmentedRow(listOf("30 s", "60 s", "2 min"), intervals.indexOf(settings.intervalSeconds).coerceAtLeast(0)) {
            onInterval(intervals[it])
        }
        SwitchRow("Gravar só em movimento", "economiza bateria parado", settings.onlyWhenMoving, onOnlyMoving)

        Spacer(Modifier.height(20.dp))
        SectionLabel("EXPLORAR", Modifier.padding(bottom = 4.dp))
        SwitchRow("Veículos contam na descoberta", "carro, ônibus e metrô também abrem a névoa", settings.vehiclesDiscover, onVehiclesDiscover)
        SwitchRow("Baixar bairros e ruas só no Wi-Fi", "cidades e ruas novas vêm do OpenStreetMap", settings.regionsWifiOnly, onRegionsWifiOnly)
        Text(
            if (regionSummary.isBlank()) "Nenhuma cidade carregada." else "Bairros: $regionSummary",
            style = Walkerias.small, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
        )
        BlockButton("CIDADES: BAIXAR DE QUALQUER LUGAR >", onClick = onOpenCities, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        BlockButton("BAIXAR BAIRROS DE ONDE ESTOU", onClick = onDownloadRegions, primary = false, modifier = Modifier.fillMaxWidth())
        if (regionStatus != null) Text(regionStatus, style = Walkerias.small, modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(8.dp))
        BlockButton("BAIXAR RUAS DOS BAIRROS ANDADOS", onClick = onDownloadStreets, primary = false, modifier = Modifier.fillMaxWidth())
        if (streetStatus != null) Text(streetStatus, style = Walkerias.small, modifier = Modifier.padding(top = 6.dp))

        Spacer(Modifier.height(20.dp))
        SectionLabel("MEIO DE TRANSPORTE", Modifier.padding(bottom = 8.dp))
        Text(
            "O app separa o dia em trechos a pé, de bike ou de veículo pela velocidade. Com os sensores de movimento do Android (acelerômetro, quase sem gasto de bateria) ele acerta mais, principalmente no trânsito parado. Toque num trecho da linha do tempo para corrigir.",
            style = Walkerias.small, modifier = Modifier.padding(bottom = 10.dp)
        )
        if (motionGranted) {
            Text("✓ Sensores de movimento ativos", style = Walkerias.body.copy(fontSize = 12.sp, color = Walkerias.TextSoft))
        } else {
            BlockButton(
                "PERMITIR SENSORES DE MOVIMENTO",
                onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        askMotion.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                    }
                },
                primary = false, modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(20.dp))
        SectionLabel("DADOS", Modifier.padding(bottom = 4.dp))
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { confirmDelete = true },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Apagar histórico", style = Walkerias.body, modifier = Modifier.weight(1f))
            Text(">", style = Walkerias.small)
        }
        Spacer(Modifier.height(20.dp))
        SectionLabel("IMPORTAR", Modifier.padding(bottom = 8.dp))
        Text(
            "Traga seu histórico do Google Maps. No celular: Configurações › Localização › Serviços de localização › Linha do tempo › Exportar dados.",
            style = Walkerias.small, modifier = Modifier.padding(bottom = 10.dp)
        )
        BlockButton(
            if (importing) "IMPORTANDO…" else "IMPORTAR DO GOOGLE MAPS",
            onClick = { pickFile.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
            enabled = !importing, modifier = Modifier.fillMaxWidth()
        )
        if (importStatus != null) {
            Text(importStatus, style = Walkerias.body.copy(fontSize = 12.sp, color = Walkerias.TextSoft), modifier = Modifier.padding(top = 8.dp))
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClearImported),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Apagar dados importados", style = Walkerias.body)
                Text("remove só o que veio do Google", style = Walkerias.small)
            }
            Text(">", style = Walkerias.small)
        }

        Spacer(Modifier.height(20.dp))
        SectionLabel("DEBUG", Modifier.padding(bottom = 8.dp))
        Text(
            "Gera uma caminhada de exemplo (Av. Paulista → Rua da Consolação, 2,1 km, duas paradas) para testar mapa, números e widget.",
            style = Walkerias.small, modifier = Modifier.padding(bottom = 10.dp)
        )
        BlockButton("GERAR CAMINHADA DE ONTEM", onClick = onGenerateYesterday, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        BlockButton("GERAR ÔNIBUS + METRÔ DE ONTEM", onClick = onGenerateCommute, primary = false, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        BlockButton(
            if (demoRunning) "SIMULANDO AO VIVO…" else "SIMULAR AO VIVO (HOJE)",
            onClick = onLiveDemo, primary = false, enabled = !demoRunning, modifier = Modifier.fillMaxWidth()
        )
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClearDemo),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Apagar dados da simulação", style = Walkerias.body)
                Text("remove só os pontos simulados, de todos os dias", style = Walkerias.small)
            }
            Text(">", style = Walkerias.small)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, enabled = !redetecting, onClick = onRedetect),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(if (redetecting) "Reprocessando…" else "Reprocessar meios de transporte", style = Walkerias.body)
                Text("roda a detecção de novo em todos os dias; mantém suas correções", style = Walkerias.small)
            }
            Text(">", style = Walkerias.small)
        }

        Spacer(Modifier.height(16.dp))
        Text("Seus dados ficam só neste aparelho. Mapa © OpenStreetMap · OpenFreeMap.", style = Walkerias.small.copy(fontSize = 10.sp))
        Spacer(Modifier.height(24.dp))
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = Walkerias.Panel,
            title = { Text("Apagar todo o histórico?", style = Walkerias.body.copy(fontSize = 15.sp)) },
            text = { Text("Todas as rotas gravadas serão removidas deste aparelho. Não dá para desfazer.", style = Walkerias.small.copy(fontSize = 12.sp)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; onDeleteHistory() }) { Text("APAGAR", style = Walkerias.pixel) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("CANCELAR", style = Walkerias.pixel.copy(color = Walkerias.Muted)) }
            },
        )
    }
}

@Composable
private fun ModeOption(title: String, description: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .border(1.dp, if (selected) Walkerias.Text else Walkerias.Line)
            .background(if (selected) Walkerias.PanelHi else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Walkerias.body.copy(fontSize = 14.sp))
            Text(description, style = Walkerias.small)
        }
        Spacer(Modifier.size(12.dp))
        Box(
            Modifier.size(14.dp).border(1.dp, if (selected) Walkerias.Text else Walkerias.LineStrong).padding(3.dp)
                .background(if (selected) Walkerias.Text else Color.Transparent)
        )
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .selectable(selected = checked, role = Role.Switch) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Walkerias.body)
            Text(subtitle, style = Walkerias.small)
        }
        Switch(
            checked = checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Walkerias.Bg, checkedTrackColor = Walkerias.Text,
                uncheckedThumbColor = Walkerias.Muted, uncheckedTrackColor = Walkerias.Panel, uncheckedBorderColor = Walkerias.Line
            )
        )
    }
}
