package dev.lhpalma.walkerias.ui

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import org.maplibre.android.geometry.LatLng
import kotlin.math.abs

/**
 * Para onde o celular está apontando, em graus a partir do norte verdadeiro (0..360), ou null
 * se o aparelho não tem bússola. Só liga o sensor enquanto [enabled].
 *
 * Usa o vetor de rotação (bússola + giroscópio), suavizado, e corrige a declinação magnética
 * (em SP o norte da bússola fica ~21° a oeste do norte verdadeiro) quando sabe onde você está.
 */
@Composable
fun rememberHeading(enabled: Boolean, here: LatLng?): State<Double?> {
    val context = LocalContext.current
    val state = remember { mutableStateOf<Double?>(null) }
    val declination = remember(here?.latitude?.let { (it * 10).toInt() }, here?.longitude?.let { (it * 10).toInt() }) {
        here?.let { GeomagneticField(it.latitude.toFloat(), it.longitude.toFloat(), 0f, System.currentTimeMillis()).declination } ?: 0f
    }
    DisposableEffect(enabled, declination) {
        if (!enabled) { state.value = null; return@DisposableEffect onDispose { } }
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        if (sensor == null) { state.value = null; return@DisposableEffect onDispose { } }
        val rot = FloatArray(9); val remap = FloatArray(9); val orient = FloatArray(3)
        var smooth: Double? = null
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                // celular deitado ou em pé, em qualquer rotação de tela
                val (x, y) = when (displayRotation(context)) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(rot, x, y, remap)
                SensorManager.getOrientation(remap, orient)
                val raw = norm(Math.toDegrees(orient[0].toDouble()) + declination)
                // filtro passa-baixa pelo caminho curto (359° → 1° não dá a volta inteira)
                val prev = smooth
                smooth = if (prev == null) raw else norm(prev + 0.15 * shortest(prev, raw))
                if (prev == null || abs(shortest(prev, smooth!!)) >= 0.5) state.value = smooth
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose { sm.unregisterListener(listener); state.value = null }
    }
    return state
}

@Suppress("DEPRECATION")
private fun displayRotation(context: Context) =
    (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation

internal fun norm(d: Double) = ((d % 360) + 360) % 360

/** Diferença angular de [from] para [to], entre -180 e 180. */
internal fun shortest(from: Double, to: Double): Double = ((to - from + 540) % 360) - 180
