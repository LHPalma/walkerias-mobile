package dev.lhpalma.walkerias.location

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity
import dev.lhpalma.walkerias.app
import dev.lhpalma.walkerias.data.MotionHintEntity
import dev.lhpalma.walkerias.domain.ModeDetector
import dev.lhpalma.walkerias.domain.Motion
import kotlinx.coroutines.launch

/**
 * Liga a Activity Transition API do Android: o sistema usa o acelerômetro (barato em bateria)
 * para dizer quando você começou a andar, pedalar, estar num veículo etc. Os eventos viram
 * dicas para o [ModeDetector], que decide junto com a velocidade.
 */
object MotionHints {
    private val TYPES = mapOf(
        DetectedActivity.STILL to Motion.STILL,
        DetectedActivity.WALKING to Motion.WALKING,
        DetectedActivity.RUNNING to Motion.RUNNING,
        DetectedActivity.ON_BICYCLE to Motion.BICYCLE,
        DetectedActivity.IN_VEHICLE to Motion.VEHICLE,
    )

    @SuppressLint("MissingPermission")
    fun register(context: Context) {
        if (!Permissions.hasActivity(context)) return
        val transitions = TYPES.keys.flatMap { type ->
            listOf(ActivityTransition.ACTIVITY_TRANSITION_ENTER, ActivityTransition.ACTIVITY_TRANSITION_EXIT).map {
                ActivityTransition.Builder().setActivityType(type).setActivityTransition(it).build()
            }
        }
        try {
            ActivityRecognition.getClient(context)
                .requestActivityTransitionUpdates(ActivityTransitionRequest(transitions), pendingIntent(context))
        } catch (e: SecurityException) {
            // Permissão revogada: segue só com a velocidade do GPS.
        }
    }

    @SuppressLint("MissingPermission")
    fun unregister(context: Context) {
        if (!Permissions.hasActivity(context)) return
        try {
            ActivityRecognition.getClient(context).removeActivityTransitionUpdates(pendingIntent(context))
        } catch (e: SecurityException) {
        }
    }

    private fun pendingIntent(context: Context): PendingIntent {
        // O sistema preenche o resultado no Intent, então ele precisa ser mutável.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
        return PendingIntent.getBroadcast(context, 7, Intent(context, MotionReceiver::class.java), flags)
    }

    internal fun toEntities(result: ActivityTransitionResult): List<MotionHintEntity> {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtimeNanos()
        return result.transitionEvents.mapNotNull { e ->
            val motion = TYPES[e.activityType] ?: return@mapNotNull null
            MotionHintEntity(
                timestamp = nowWall - (nowElapsed - e.elapsedRealTimeNanos) / 1_000_000,
                type = motion.name,
                enter = e.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER,
            )
        }
    }
}

class MotionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!ActivityTransitionResult.hasResult(intent)) return
        val result = ActivityTransitionResult.extractResult(intent) ?: return
        val items = MotionHints.toEntities(result)
        if (items.isEmpty()) return
        val pending = goAsync()
        context.app.appScope.launch {
            try {
                context.app.database.timelineDao().insertHints(items)
            } finally {
                pending.finish()
            }
        }
    }
}
