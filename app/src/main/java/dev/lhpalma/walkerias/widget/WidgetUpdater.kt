package dev.lhpalma.walkerias.widget

import android.content.Context
import android.graphics.Bitmap
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.work.CoroutineWorker
import dev.lhpalma.walkerias.data.ModeRepository
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.MapMode
import dev.lhpalma.walkerias.domain.Format
import dev.lhpalma.walkerias.domain.StatsCalculator
import dev.lhpalma.walkerias.location.DemoWalker
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** Chaves do estado do widget (guardado pelo Glance para cada widget na tela). */
object WidgetKeys {
    val distance = stringPreferencesKey("distance")
    val moving = stringPreferencesKey("moving")
    val stops = stringPreferencesKey("stops")
    val lastTime = stringPreferencesKey("last_time")
    val tracking = booleanPreferencesKey("tracking")
    val hasMap = booleanPreferencesKey("has_map")
    val mapVersion = longPreferencesKey("map_version")
}

object WidgetUpdater {
    private const val PERIODIC = "widget-periodic"
    private const val NOW = "widget-now"

    /** A cada 15 min (o mínimo que o Android permite para tarefas periódicas). */
    fun schedulePeriodic(context: Context) {
        val req = PeriodicWorkRequestBuilder<WidgetUpdateWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun refreshNow(context: Context) {
        val req = OneTimeWorkRequestBuilder<WidgetUpdateWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
    }

    fun mapFile(context: Context) = File(context.filesDir, "widget/map.png")
}

class WidgetUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        // Mantém os meios de transporte de hoje em dia mesmo sem abrir o app.
        ModeRepository.detectDay(ctx, LocalDate.now().toEpochDay())
        val ids = GlanceAppWidgetManager(ctx).getGlanceIds(WalkeriasWidget::class.java)
        if (ids.isEmpty()) return Result.success()

        val settings = ctx.app.settings.current()
        val today = LocalDate.now().toEpochDay()
        val stats = StatsCalculator.compute(ctx.app.database.trackDao().pointsOfDay(today))

        val mode = if (settings.widgetSameMode) settings.mapMode else MapMode.ONLY_2D
        val bitmap = if (stats.isEmpty) null else SnapshotRenderer.render(
            ctx, stats, mode, settings.autoZoom,
            widthPx = MAP_W, heightPx = MAP_H, showNow = settings.trackingEnabled || DemoWalker.running.value
        )
        val file = WidgetUpdater.mapFile(ctx)
        if (bitmap != null) {
            file.parentFile?.mkdirs()
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        } else if (stats.isEmpty) {
            file.delete()
        }

        val lastTime = stats.last?.let {
            Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm"))
        } ?: "--:--"
        val version = System.currentTimeMillis()
        ids.forEach { id ->
            updateAppWidgetState(ctx, id) { prefs ->
                prefs[WidgetKeys.distance] = Format.km(stats.distanceMeters)
                prefs[WidgetKeys.moving] = Format.duration(stats.movingMillis)
                prefs[WidgetKeys.stops] = stats.stops.size.toString()
                prefs[WidgetKeys.lastTime] = lastTime
                prefs[WidgetKeys.tracking] = settings.trackingEnabled || DemoWalker.running.value
                prefs[WidgetKeys.hasMap] = file.exists()
                prefs[WidgetKeys.mapVersion] = version
            }
            WalkeriasWidget().update(ctx, id)
        }
        return Result.success()
    }

    companion object {
        /** Tamanho da imagem: suficiente para o widget grande sem estourar o limite do Android. */
        const val MAP_W = 720
        const val MAP_H = 540
    }
}
