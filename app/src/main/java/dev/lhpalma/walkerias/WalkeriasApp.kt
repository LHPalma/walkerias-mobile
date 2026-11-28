package dev.lhpalma.walkerias

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import dev.lhpalma.walkerias.data.SettingsRepository
import dev.lhpalma.walkerias.data.TrackDatabase
import dev.lhpalma.walkerias.widget.WidgetUpdater
import org.maplibre.android.MapLibre

class WalkeriasApp : Application() {

    val database by lazy { TrackDatabase.get(this) }
    val settings by lazy { SettingsRepository(this) }

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        createChannels()
        WidgetUpdater.schedulePeriodic(this)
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

val android.content.Context.app: WalkeriasApp get() = applicationContext as WalkeriasApp
