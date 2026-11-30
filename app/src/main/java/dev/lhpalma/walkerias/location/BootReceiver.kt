package dev.lhpalma.walkerias.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.diag.Diagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Retoma a gravação depois de reiniciar o celular, se ela estava ligada. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (context.app.settings.current().trackingEnabled &&
                    Permissions.hasBackground(context)
                ) {
                    Diagnostics.log(context, "SERVICO", "religando depois de ${if (intent.action == Intent.ACTION_BOOT_COMPLETED) "reiniciar o celular" else "atualizar o app"}")
                    runCatching { TrackingService.start(context) }
                }
            } finally {
                pending.finish()
            }
        }
    }
}
