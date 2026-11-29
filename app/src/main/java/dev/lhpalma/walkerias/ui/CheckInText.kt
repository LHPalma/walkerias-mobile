package dev.lhpalma.walkerias.ui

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
