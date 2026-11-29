package dev.lhpalma.walkerias.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Como os prédios aparecem no mapa. */
enum class MapMode { AUTO, ALWAYS_3D, ONLY_2D }

data class Settings(
    val mapMode: MapMode = MapMode.AUTO,
    /** No modo automático, abaixo deste zoom o mapa vira 2D. */
    val autoZoom: Int = 15,
    val widgetSameMode: Boolean = true,
    /** Nome das ruas no mapa do app. */
    val streetNames: Boolean = true,
    val intervalSeconds: Int = 60,
    val onlyWhenMoving: Boolean = true,
    val trackingEnabled: Boolean = false,
    /** Exploração: trechos de carro/ônibus/metrô também abrem a névoa e descobrem ruas. */
    val vehiclesDiscover: Boolean = false,
    /** Baixar os bairros de uma cidade nova só no Wi-Fi. */
    val regionsWifiOnly: Boolean = true,
)

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val mapMode = stringPreferencesKey("map_mode")
        val autoZoom = intPreferencesKey("auto_zoom")
        val widgetSameMode = booleanPreferencesKey("widget_same_mode")
        val interval = intPreferencesKey("interval_seconds")
        val onlyMoving = booleanPreferencesKey("only_moving")
        val tracking = booleanPreferencesKey("tracking_enabled")
        val streetNames = booleanPreferencesKey("street_names")
        val vehiclesDiscover = booleanPreferencesKey("vehicles_discover")
        val regionsWifiOnly = booleanPreferencesKey("regions_wifi_only")
    }

    val settings: Flow<Settings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): Settings = settings.first()

    suspend fun setMapMode(mode: MapMode) = edit { it[Keys.mapMode] = mode.name }
    suspend fun setAutoZoom(zoom: Int) = edit { it[Keys.autoZoom] = zoom.coerceIn(13, 17) }
    suspend fun setWidgetSameMode(value: Boolean) = edit { it[Keys.widgetSameMode] = value }
    suspend fun setInterval(seconds: Int) = edit { it[Keys.interval] = seconds }
    suspend fun setOnlyWhenMoving(value: Boolean) = edit { it[Keys.onlyMoving] = value }
    suspend fun setVehiclesDiscover(value: Boolean) = edit { it[Keys.vehiclesDiscover] = value }
    suspend fun setRegionsWifiOnly(value: Boolean) = edit { it[Keys.regionsWifiOnly] = value }
    suspend fun setStreetNames(value: Boolean) = edit { it[Keys.streetNames] = value }
    suspend fun setTrackingEnabled(value: Boolean) = edit { it[Keys.tracking] = value }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit { block(it) }
    }

    private fun Preferences.toSettings() = Settings(
        mapMode = this[Keys.mapMode]?.let { runCatching { MapMode.valueOf(it) }.getOrNull() } ?: MapMode.AUTO,
        autoZoom = this[Keys.autoZoom] ?: 15,
        widgetSameMode = this[Keys.widgetSameMode] ?: true,
        intervalSeconds = this[Keys.interval] ?: 60,
        onlyWhenMoving = this[Keys.onlyMoving] ?: true,
        trackingEnabled = this[Keys.tracking] ?: false,
        streetNames = this[Keys.streetNames] ?: true,
        vehiclesDiscover = this[Keys.vehiclesDiscover] ?: false,
        regionsWifiOnly = this[Keys.regionsWifiOnly] ?: true,
    )
}
