package dev.lhpalma.walkerias.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.PointSource
import dev.lhpalma.walkerias.diag.Diagnostics
import dev.lhpalma.walkerias.diag.GpsGaps
import dev.lhpalma.walkerias.diag.HealthRules
import dev.lhpalma.walkerias.diag.TrackingHealth
import dev.lhpalma.walkerias.location.Permissions
import dev.lhpalma.walkerias.location.TrackingService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Saúde da gravação (selo do topo, avisos do HOJE, Ajustes › Diagnóstico) e exportação. */
class DiagnosticsViewModel(application: Application) : AndroidViewModel(application) {
    private val ctx = application
    private var restartedOnce = false

    val health: StateFlow<TrackingHealth> = flow {
        while (true) {
            emit(compute())
            delay(20_000)
        }
    }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TrackingHealth())

    private suspend fun compute(): TrackingHealth {
        val s = ctx.app.settings.current()
        val running = TrackingService.running
        // Ligado nos ajustes, mas o serviço sumiu: o sistema fechou o app. Religa uma vez.
        if (s.trackingEnabled && !running && !restartedOnce && Permissions.canTrack(ctx)) {
            restartedOnce = true
            Diagnostics.log(ctx, "SERVICO", "app aberto e o serviço não estava rodando: religando")
            runCatching { TrackingService.start(ctx) }
        }
        val points = ctx.app.database.trackDao().pointsOfDay(LocalDate.now().toEpochDay()).filter { it.source == PointSource.APP }
        val lastFix = maxOf(TrackingService.lastFixMillis, points.maxOfOrNull { it.timestamp } ?: 0L)
        val agoMin = if (lastFix == 0L) null else (System.currentTimeMillis() - lastFix) / 60_000
        val crash = Diagnostics.recentCrash(ctx)?.let {
            Instant.ofEpochMilli(it.lastModified()).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))
        }
        return TrackingHealth(
            state = HealthRules.state(s.trackingEnabled, running, TrackingService.gpsAvailable, s.onlyWhenMoving, agoMin, s.intervalSeconds),
            batteryFree = Permissions.ignoresBatteryOptimizations(ctx),
            lastFixAgoMin = agoMin,
            gapsToday = GpsGaps.of(points),
            crashAt = crash,
            restarted = restartedOnce && running,
        )
    }

    /** Monta o .zip de diagnóstico e devolve o arquivo (a tela abre o compartilhar). */
    suspend fun export(): File = Diagnostics.export(ctx)

    suspend fun status(): String = Diagnostics.status(ctx)
}
