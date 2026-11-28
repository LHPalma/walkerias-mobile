package dev.lhpalma.walkerias.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.lhpalma.walkerias.location.Permissions
import dev.lhpalma.walkerias.ui.components.BlockButton
import dev.lhpalma.walkerias.ui.theme.Walkerias

/**
 * Passo a passo das permissões. O Android exige pedir a localização em segundo plano
 * separado, depois da localização normal; ele abre uma tela do sistema para isso.
 */
@SuppressLint("BatteryLife")
@Composable
fun AtivarScreen(onStart: () -> Unit) {
    val context = LocalContext.current
    // Recalcula ao voltar das telas do sistema.
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    val fine = remember(tick) { Permissions.hasFine(context) }
    val background = remember(tick) { Permissions.hasBackground(context) }
    val notifications = remember(tick) { Permissions.hasNotifications(context) }
    val battery = remember(tick) { Permissions.ignoresBatteryOptimizations(context) }

    val fineLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val singleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }

    val pending = listOf(fine, background, notifications, battery).count { !it }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "ACESSO NECESSARIO", style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.Bg),
                modifier = Modifier.background(Walkerias.Text).padding(horizontal = 6.dp, vertical = 2.dp)
            )
            Text("Liberar o rastreio do dia", style = Walkerias.body.copy(fontSize = 24.sp))
            Text(
                "O app grava sua posição em segundo plano para desenhar a rota no widget. Tudo fica salvo só neste aparelho.",
                style = Walkerias.body.copy(fontSize = 12.sp, color = Walkerias.TextSoft)
            )
        }

        Column(Modifier.padding(horizontal = 12.dp).border(1.dp, Walkerias.Line)) {
            PermissionRow("Localização precisa", "GPS ativo", fine, "CONCEDER") {
                fineLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            PermissionRow("Segundo plano", "escolha \"Permitir o tempo todo\"", background, "CONCEDER", enabled = fine) {
                singleLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
            PermissionRow("Notificações", "aviso fixo enquanto grava", notifications, "CONCEDER") {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) singleLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            PermissionRow("Bateria sem restrição", "evita o sistema fechar o app", battery, "AJUSTAR", last = true) {
                context.startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                )
            }
        }

        Spacer(Modifier.height(24.dp))
        Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (pending == 0) "Tudo pronto" else "$pending permissão(ões) pendente(s)",
                style = Walkerias.small, modifier = Modifier.padding(bottom = 10.dp)
            )
            BlockButton(
                "INICIAR GRAVACAO", onClick = onStart, enabled = fine && background,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            )
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    action: String,
    enabled: Boolean = true,
    last: Boolean = false,
    onClick: () -> Unit,
) {
    Column {
        Row(
            Modifier.fillMaxWidth().background(if (!granted && enabled) Walkerias.PanelHi else Color.Transparent)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (granted) "OK" else "!", style = Walkerias.pixel.copy(color = if (granted) Walkerias.Muted else Walkerias.Text), modifier = Modifier.width(24.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = Walkerias.body)
                Text(subtitle, style = Walkerias.small)
            }
            if (!granted) {
                BlockButton(action, onClick = onClick, enabled = enabled, primary = action == "CONCEDER", modifier = Modifier.width(110.dp))
            }
        }
        if (!last) Spacer(Modifier.fillMaxWidth().height(1.dp).background(Walkerias.Line))
    }
}
