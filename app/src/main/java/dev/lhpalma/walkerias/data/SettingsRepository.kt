package dev.lhpalma.walkerias.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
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

/** Efeitos visuais: tudo desligado, tudo ligado, ou um por um. */
enum class EffectsMode { PERFORMANCE, BEAUTY, ADVANCED }

/** Um efeito que pode ser ligado sozinho no modo avançado. */
enum class Effect(val title: String, val subtitle: String) {
    FOG_ANIMATION("Névoa animada", "as nuvens de pixels mudam devagar"),
    FOG_DOTS("Pontos na névoa", "pontinhos andando a esmo onde você não foi"),
    FOG_DETAIL("Névoa detalhada", "nuvem em tons e borda em xadrez; desligado é um cinza liso"),
    CAMERA("Câmera animada", "o mapa desliza ao centralizar; desligado pula direto"),
}

/** O que está valendo, já resolvido pelo modo escolhido. */
data class Effects(val on: Set<Effect>) {
    operator fun contains(e: Effect) = e in on
    companion object {
        val ALL = Effects(Effect.entries.toSet())
        val NONE = Effects(emptySet())
    }
}

data class Settings(
    val mapMode: MapMode = MapMode.AUTO,
    /** No modo automático, abaixo deste zoom o mapa vira 2D. */
    val autoZoom: Int = 15,
    val widgetSameMode: Boolean = true,
    /** Nome das ruas no mapa do app. */
    val streetNames: Boolean = true,
    /** Mapa de REGIÕES inclinado, com prédios (estilo cutscene do Watch Dogs). */
    val explore3d: Boolean = true,
    val intervalSeconds: Int = 60,
    val onlyWhenMoving: Boolean = true,
    val trackingEnabled: Boolean = false,
    /** Exploração: trechos de carro/ônibus/metrô também abrem a névoa e descobrem ruas. */
    val vehiclesDiscover: Boolean = false,
    /** Baixar os bairros de uma cidade nova só no Wi-Fi. */
    val regionsWifiOnly: Boolean = true,
    val effectsMode: EffectsMode = EffectsMode.BEAUTY,
    /** Escolhas do modo avançado (as outras ficam guardadas, mas só valem nele). */
    val customEffects: Set<Effect> = Effect.entries.toSet(),
    /** Nome mostrado no PERFIL (vazio = "EXPLORADOR"). */
    val profileName: String = "",
) {
    val effects: Effects get() = when (effectsMode) {
        EffectsMode.PERFORMANCE -> Effects.NONE
        EffectsMode.BEAUTY -> Effects.ALL
        EffectsMode.ADVANCED -> Effects(customEffects)
    }
}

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
        val explore3d = booleanPreferencesKey("explore_3d")
        val vehiclesDiscover = booleanPreferencesKey("vehicles_discover")
        val regionsWifiOnly = booleanPreferencesKey("regions_wifi_only")
        val effectsMode = stringPreferencesKey("effects_mode")
        val profileName = stringPreferencesKey("profile_name")
        fun effect(e: Effect) = booleanPreferencesKey("effect_" + e.name.lowercase())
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
    suspend fun setEffectsMode(mode: EffectsMode) = edit { it[Keys.effectsMode] = mode.name }
    suspend fun setEffect(e: Effect, on: Boolean) = edit { it[Keys.effect(e)] = on }
    suspend fun setStreetNames(value: Boolean) = edit { it[Keys.streetNames] = value }
    suspend fun setExplore3d(value: Boolean) = edit { it[Keys.explore3d] = value }
    suspend fun setTrackingEnabled(value: Boolean) = edit { it[Keys.tracking] = value }
    suspend fun setProfileName(value: String) = edit { it[Keys.profileName] = value.trim().take(24) }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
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
        explore3d = this[Keys.explore3d] ?: true,
        vehiclesDiscover = this[Keys.vehiclesDiscover] ?: false,
        regionsWifiOnly = this[Keys.regionsWifiOnly] ?: true,
        effectsMode = this[Keys.effectsMode]?.let { runCatching { EffectsMode.valueOf(it) }.getOrNull() } ?: EffectsMode.BEAUTY,
        customEffects = Effect.entries.filter { this[Keys.effect(it)] ?: true }.toSet(),
        profileName = this[Keys.profileName] ?: "",
    )
}
