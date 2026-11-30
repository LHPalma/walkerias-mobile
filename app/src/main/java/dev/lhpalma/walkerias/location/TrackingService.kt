package dev.lhpalma.walkerias.location

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import dev.lhpalma.walkerias.R
import dev.lhpalma.walkerias.WalkeriasApp
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.ModeRepository
import dev.lhpalma.walkerias.data.TrackPoint
import dev.lhpalma.walkerias.diag.Diagnostics
import dev.lhpalma.walkerias.domain.Format
import dev.lhpalma.walkerias.domain.StatsCalculator
import dev.lhpalma.walkerias.ui.MainActivity
import dev.lhpalma.walkerias.widget.WidgetUpdater
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Serviço em primeiro plano que grava a posição. O Android exige a notificação fixa
 * enquanto ele roda; ela mostra a distância do dia e um botão para pausar.
 */
class TrackingService : LifecycleService() {

    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var lastWidgetRefresh = 0L
    private var todayDistance = 0.0

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.locations.forEach(::save)
        }

        override fun onLocationAvailability(availability: LocationAvailability) {
            if (availability.isLocationAvailable != gpsAvailable) {
                gpsAvailable = availability.isLocationAvailable
                Diagnostics.log(this@TrackingService, "GPS", if (gpsAvailable) "localização voltou" else "localização indisponível (sistema segurou o GPS?)")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        Diagnostics.log(this, "SERVICO", "criado (pid ${Process.myPid()})")
        // "estou vivo" a cada 10 min: um buraco aqui no registro = o sistema congelou ou matou o app
        lifecycleScope.launch {
            while (true) {
                delay(10 * 60_000L)
                val pm = getSystemService(PowerManager::class.java)
                val ago = if (lastFixMillis == 0L) "nenhum ponto ainda" else "último ponto há ${(System.currentTimeMillis() - lastFixMillis) / 60_000} min"
                Diagnostics.log(this@TrackingService, "VIVO", "$ago · tela ${if (pm.isInteractive) "ligada" else "desligada"} · soneca ${pm.isDeviceIdleMode} · economia ${pm.isPowerSaveMode}")
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        Diagnostics.log(this, "SERVICO", "app tirado dos recentes (o serviço deve continuar)")
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        Diagnostics.log(
            this, "SERVICO",
            "start: ação=${intent?.action ?: "nenhuma (reiniciado pelo sistema depois de ser fechado)"} flags=$flags id=$startId",
        )
        if (intent?.action == ACTION_STOP) {
            stopTracking()
            return START_NOT_STICKY
        }
        startInForeground()
        lifecycleScope.launch {
            app.settings.setTrackingEnabled(true)
            requestUpdates()
            MotionHints.register(this@TrackingService)
            refreshTodayDistance()
            WidgetUpdater.refreshNow(this@TrackingService)
        }
        return START_STICKY
    }

    private fun startInForeground() {
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
        } catch (e: SecurityException) {
            // Sem permissão de localização: não há o que gravar.
            stopSelf()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestUpdates() {
        val s = app.settings.current()
        val intervalMs = s.intervalSeconds * 1000L
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
            .setMinUpdateIntervalMillis(intervalMs / 2)
            // "Só em movimento": o sistema só entrega um ponto novo depois de 20 m andados.
            .setMinUpdateDistanceMeters(if (s.onlyWhenMoving) 20f else 0f)
            .setWaitForAccurateLocation(false)
            .build()
        fused.removeLocationUpdates(callback)
        try {
            fused.requestLocationUpdates(request, callback, Looper.getMainLooper())
        } catch (e: SecurityException) {
            stopTracking()
        }
    }

    private fun save(location: Location) {
        if (lastFixMillis != 0L && location.time - lastFixMillis > GAP_LOG_MS) {
            Diagnostics.log(this, "GPS", "buraco de ${(location.time - lastFixMillis) / 60_000} min sem ponto (±${location.accuracy.toInt()} m agora)")
        }
        lastFixMillis = maxOf(lastFixMillis, location.time)
        val zone = ZoneId.systemDefault()
        val day = Instant.ofEpochMilli(location.time).atZone(zone).toLocalDate().toEpochDay()
        val point = TrackPoint(
            timestamp = location.time,
            day = day,
            lat = location.latitude,
            lon = location.longitude,
            accuracy = if (location.hasAccuracy()) location.accuracy else 999f,
            speed = if (location.hasSpeed()) location.speed else null,
        )
        lifecycleScope.launch {
            app.database.trackDao().insert(point)
            refreshTodayDistance()
            val now = System.currentTimeMillis()
            if (now - lastWidgetRefresh > WIDGET_REFRESH_MS) {
                lastWidgetRefresh = now
                ModeRepository.detectDay(this@TrackingService, point.day)
                WidgetUpdater.refreshNow(this@TrackingService)
            }
        }
    }

    private suspend fun refreshTodayDistance() {
        val today = LocalDate.now().toEpochDay()
        val points = app.database.trackDao().pointsOfDay(today)
        todayDistance = StatsCalculator.compute(points).distanceMeters
        ContextCompat.getSystemService(this, NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, TrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, WalkeriasApp.CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Gravando a rota de hoje")
            .setContentText("${Format.km(todayDistance)} km percorridos")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Pausar", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun stopTracking() {
        Diagnostics.log(this, "SERVICO", "pausado pelo usuário")
        fused.removeLocationUpdates(callback)
        MotionHints.unregister(this)
        lifecycleScope.launch {
            ModeRepository.detectDay(this@TrackingService, LocalDate.now().toEpochDay())
            app.settings.setTrackingEnabled(false)
            WidgetUpdater.refreshNow(this@TrackingService)
            ServiceCompat.stopForeground(this@TrackingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        running = false
        Diagnostics.log(this, "SERVICO", "destruído")
        fused.removeLocationUpdates(callback)
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "dev.lhpalma.walkerias.START"
        const val ACTION_STOP = "dev.lhpalma.walkerias.STOP"
        private const val NOTIFICATION_ID = 42
        private const val WIDGET_REFRESH_MS = 5 * 60_000L
        private const val GAP_LOG_MS = 5 * 60_000L

        /** O serviço existe neste processo agora (se o sistema matar o app, volta a false). */
        @Volatile var running = false
            private set
        /** Último aviso do sistema sobre a localização. */
        @Volatile var gpsAvailable = true
            private set
        /** Horário do último ponto recebido nesta execução do serviço. */
        @Volatile var lastFixMillis = 0L
            private set

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, TrackingService::class.java).setAction(ACTION_START)
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, TrackingService::class.java).setAction(ACTION_STOP))
        }

        fun startIntent(context: Context): Intent =
            Intent(context, TrackingService::class.java).setAction(ACTION_START)
    }
}
