package dev.lhpalma.walkerias.data

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import dev.lhpalma.walkerias.app
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Dá nome (bairro e cidade) a uma coordenada usando o geocodificador do próprio Android.
 * O resultado fica guardado no banco, então cada lugar só é consultado uma vez.
 */
object PlaceNamer {
    private val locale = Locale.forLanguageTag("pt-BR")

    private fun key(lat: Double, lon: Double) = "%.3f,%.3f".format(Locale.US, lat, lon)

    suspend fun name(context: Context, lat: Double, lon: Double): PlaceName? {
        val dao = context.app.database.timelineDao()
        val k = key(lat, lon)
        dao.placeName(k)?.let { return it }
        if (!Geocoder.isPresent()) return null
        val address = withTimeoutOrNull(8_000) { lookup(context, lat, lon) } ?: return null
        val result = PlaceName(
            key = k,
            area = address.subLocality ?: address.thoroughfare ?: address.subAdminArea,
            city = address.locality ?: address.subAdminArea,
        )
        dao.savePlaceName(result)
        return result
    }

    @Suppress("DEPRECATION")
    private suspend fun lookup(context: Context, lat: Double, lon: Double): Address? {
        val geocoder = Geocoder(context, locale)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { cont ->
                geocoder.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        if (cont.isActive) cont.resume(addresses.firstOrNull())
                    }

                    override fun onError(errorMessage: String?) {
                        if (cont.isActive) cont.resume(null)
                    }
                })
            }
        } else {
            withContext(Dispatchers.IO) {
                runCatching { geocoder.getFromLocation(lat, lon, 1)?.firstOrNull() }.getOrNull()
            }
        }
    }
}
