package dev.jakob.flights

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** East / North / Up offset in metres from the observer. */
data class Enu(val e: Double, val n: Double, val u: Double) {
    val groundDistance: Double get() = sqrt(e * e + n * n)
    val slantDistance: Double get() = sqrt(e * e + n * n + u * u)
    /** Degrees clockwise from true north. */
    val azimuthDeg: Double get() = (Math.toDegrees(atan2(e, n)) + 360.0) % 360.0
    /** Degrees above the observer's horizontal plane. */
    val elevationDeg: Double get() = Math.toDegrees(atan2(u, groundDistance))
}

object Geo {
    private const val A = 6378137.0                 // WGS84 semi-major axis
    private const val F = 1 / 298.257223563
    private const val E2 = F * (2 - F)

    private fun ecef(latDeg: Double, lonDeg: Double, h: Double): DoubleArray {
        val lat = Math.toRadians(latDeg)
        val lon = Math.toRadians(lonDeg)
        val sLat = sin(lat)
        val n = A / sqrt(1 - E2 * sLat * sLat)
        return doubleArrayOf(
            (n + h) * cos(lat) * cos(lon),
            (n + h) * cos(lat) * sin(lon),
            (n * (1 - E2) + h) * sLat,
        )
    }

    /**
     * Position of a target relative to the observer, in the observer's local
     * East/North/Up frame. Going through ECEF accounts for the curvature of the
     * Earth, which matters for aircraft 100+ km away (they sit lower than a flat
     * model would say).
     */
    fun enu(
        obsLat: Double, obsLon: Double, obsH: Double,
        tgtLat: Double, tgtLon: Double, tgtH: Double,
    ): Enu {
        val o = ecef(obsLat, obsLon, obsH)
        val t = ecef(tgtLat, tgtLon, tgtH)
        val dx = t[0] - o[0]
        val dy = t[1] - o[1]
        val dz = t[2] - o[2]
        val lat = Math.toRadians(obsLat)
        val lon = Math.toRadians(obsLon)
        val sLat = sin(lat); val cLat = cos(lat)
        val sLon = sin(lon); val cLon = cos(lon)
        val e = -sLon * dx + cLon * dy
        val n = -sLat * cLon * dx - sLat * sLon * dy + cLat * dz
        val u = cLat * cLon * dx + cLat * sLon * dy + sLat * dz
        return Enu(e, n, u)
    }

    /** Moves a point [distM] metres along [bearingDeg] (flat approximation, fine for a few km). */
    fun offset(lat: Double, lon: Double, bearingDeg: Double, distM: Double): Pair<Double, Double> {
        val b = Math.toRadians(bearingDeg)
        val dLat = distM * cos(b) / 111_320.0
        val dLon = distM * sin(b) / (111_320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
        return Pair(lat + dLat, lon + dLon)
    }
}
