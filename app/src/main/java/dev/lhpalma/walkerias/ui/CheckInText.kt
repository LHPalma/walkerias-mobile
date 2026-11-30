package dev.lhpalma.walkerias.ui

import dev.lhpalma.walkerias.domain.bus.BusCheckIn
import dev.lhpalma.walkerias.domain.bus.BusCheckInResult
import dev.lhpalma.walkerias.domain.bus.BusNetwork
import dev.lhpalma.walkerias.domain.hotspots.CheckInResult
import java.util.Locale

/** Texto do cartão do hotspot para cada resultado de check-in. */
fun checkInText(r: CheckInResult): String = when (r) {
    CheckInResult.Done -> "Check-in feito."
    CheckInResult.AlreadyToday -> "Você já fez check-in aqui hoje. Volte amanhã."
    is CheckInResult.TooFar ->
        "Você está a ${if (r.distM < 1000) "${r.distM} m" else "%.1f km".format(Locale.forLanguageTag("pt-BR"), r.distM / 1000.0)}. Chegue a ${r.reachM} m do lugar."
    is CheckInResult.BadFix -> "GPS impreciso agora (±${r.accuracyM} m). Tente de novo em céu aberto."
    CheckInResult.NoLocation -> "Não consegui sua posição. A localização do celular está ligada?"
    CheckInResult.NoPermission -> "Sem permissão de localização precisa. Libere nos ajustes do Android."
}

/** Aviso do ônibus, com a viagem que dá para desfazer. */
data class BusMessage(val text: String, val undo: Long? = null)

/** Texto do resultado do check-in no ponto de ônibus. */
fun busCheckInText(r: BusCheckInResult, net: BusNetwork?): String = when (r) {
    is BusCheckInResult.Done -> "Check-in feito: ${net?.stops?.getOrNull(r.stop)?.name ?: "ponto"}."
    is BusCheckInResult.TooFar -> "O ponto mais perto (${net?.stops?.getOrNull(r.stop)?.name ?: "ponto"}) está a ${r.distM} m. Chegue a até ${BusCheckIn.RADIUS_M.toInt()} m."
    is BusCheckInResult.BadFix -> "GPS impreciso agora (±${r.accuracyM} m). Espere um pouco em céu aberto e tente de novo."
    BusCheckInResult.NoStop -> "Nenhum ponto de ônibus conhecido por perto."
    BusCheckInResult.NoLocation -> "Não consegui sua posição agora. Tente de novo em instantes."
    BusCheckInResult.NoPermission -> "Para o check-in, o app precisa da localização precisa."
}
