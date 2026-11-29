package dev.lhpalma.walkerias.testutil

import dev.lhpalma.walkerias.domain.regions.District
import dev.lhpalma.walkerias.domain.regions.GeoPoint
import dev.lhpalma.walkerias.domain.regions.Geo
import dev.lhpalma.walkerias.domain.regions.Ring

/** Bairro quadrado de [sideM] metros com o canto sudoeste em (lat, lon). */
fun squareDistrict(id: Long, name: String, lat: Double, lon: Double, sideM: Double): District {
    val dLat = sideM / Geo.M_PER_DEG_LAT
    val dLon = sideM / Geo.M_PER_DEG_LON
    val la = doubleArrayOf(lat, lat, lat + dLat, lat + dLat, lat)
    val lo = doubleArrayOf(lon, lon + dLon, lon + dLon, lon, lon)
    val ring = Ring(la, lo)
    return District(id, name, Geo.ringAreaM2(la, lo), GeoPoint(lat + dLat / 2, lon + dLon / 2), listOf(ring))
}
