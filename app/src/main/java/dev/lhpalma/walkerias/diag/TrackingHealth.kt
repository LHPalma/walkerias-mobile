package dev.lhpalma.walkerias.diag

/** Estado real da gravação, para o selo do topo e os avisos do HOJE. */
enum class HealthState(val label: String, val alert: Boolean) {
    OFF("PAUSADO", false),
    OK("GRAVANDO", false),
    /** Ligado nos ajustes, mas o serviço não existe: o sistema fechou o app. */
    STOPPED("PARADO", true),
    /** Serviço vivo, mas o sistema diz que não há localização. */
    NO_GPS("SEM GPS", true),
    /** Serviço vivo, sem ponto novo faz tempo (e não está no "só em movimento"). */
    STALE("SEM PONTOS", true),
}

data class TrackingHealth(
    val state: HealthState = HealthState.OFF,
    val batteryFree: Boolean = true,
    val lastFixAgoMin: Long? = null,
    val gapsToday: List<GpsGap> = emptyList(),
    /** Hora (HH:mm) do último crash nas últimas 24 h. */
    val crashAt: String? = null,
    /** O app religou a gravação ao abrir porque o sistema tinha fechado o serviço. */
    val restarted: Boolean = false,
)

/** Regra do estado da gravação, sem Android (o ViewModel junta os dados e chama esta). */
object HealthRules {
    /**
     * - Desligado nos ajustes: OFF.
     * - Ligado, mas sem serviço no processo: STOPPED (o sistema fechou o app).
     * - Serviço vivo, sistema sem localização: NO_GPS.
     * - Sem ponto novo há mais de max(10 min, 5 intervalos), fora do "só em movimento": STALE.
     */
    fun state(enabled: Boolean, running: Boolean, gpsAvailable: Boolean, onlyWhenMoving: Boolean, lastFixAgoMin: Long?, intervalSeconds: Int): HealthState {
        val staleAfter = maxOf(10L, intervalSeconds * 5L / 60)
        return when {
            !enabled -> HealthState.OFF
            !running -> HealthState.STOPPED
            !gpsAvailable -> HealthState.NO_GPS
            !onlyWhenMoving && lastFixAgoMin != null && lastFixAgoMin > staleAfter -> HealthState.STALE
            else -> HealthState.OK
        }
    }
}
