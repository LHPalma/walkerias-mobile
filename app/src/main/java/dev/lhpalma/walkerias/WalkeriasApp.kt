package dev.lhpalma.walkerias

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import dev.lhpalma.walkerias.data.ExploreRepository
import dev.lhpalma.walkerias.data.ModeRepository
import dev.lhpalma.walkerias.data.SettingsRepository
import dev.lhpalma.walkerias.data.TrackDatabase
import dev.lhpalma.walkerias.diag.Diagnostics
import dev.lhpalma.walkerias.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.maplibre.android.MapLibre

class WalkeriasApp : Application() {

    val database by lazy { TrackDatabase.get(this) }
    val settings by lazy { SettingsRepository(this) }
    /** Escopo que vive enquanto o app estiver aberto (usado pela simulação). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        Diagnostics.installCrashHandler(this)
        MapLibre.getInstance(this)
        createChannels()
        WidgetUpdater.schedulePeriodic(this)
        // Detecta o meio de transporte dos dias que ainda não foram processados.
        appScope.launch {
            ModeRepository.backfill(this@WalkeriasApp)
            // Exploração: refaz se as regras ou a chave de veículos mudaram.
            ExploreRepository.ensureFresh(this@WalkeriasApp)
        }
    }

    private fun createChannels() {
        val channel = NotificationChannel(
            CHANNEL_TRACKING,
            getString(R.string.channel_tracking),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.channel_tracking_desc)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_TRACKING = "tracking"
    }
}

val Context.app: WalkeriasApp get() = applicationContext as WalkeriasApp
