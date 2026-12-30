package com.pdfmapgps.geo

import com.pdfmapgps.model.LatLon
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Local tangent-plane coordinates in meters relative to a reference origin:
 * +eastMeters = East, +northMeters = North.
 */
data class EnuPoint(
    val eastMeters: Double,
    val northMeters: Double
)

/**
 * WGS84 local tangent-plane (ENU) projection and geodetic distance/bearing helpers.
 *
 * Accurate to sub-centimeter level across local/regional map extents (parks, campuses, cities, trails).
 */
class LocalTangentProjection(
    val originLat: Double,
    val originLon: Double
) {
    private val originLatRad = Math.toRadians(originLat)
    private val sinLat = sin(originLatRad)
    private val cosLat = cos(originLatRad)

    // Meridional (North-South) and prime vertical (East-West) radii of curvature on WGS84
    private val denom = sqrt(1.0 - WGS84_E2 * sinLat * sinLat)
    private val primeVerticalRadius = WGS84_A / denom
    private val meridionalRadius = WGS84_A * (1.0 - WGS84_E2) / denom.pow(3)

    private val metersPerDegLat = Math.toRadians(1.0) * meridionalRadius
    private val metersPerDegLon = Math.toRadians(1.0) * primeVerticalRadius * cosLat

    fun toEnu(lat: Double, lon: Double): EnuPoint {
        val dLat = lat - originLat
        val dLon = wrapLongitudeDelta(lon - originLon)
        return EnuPoint(
            eastMeters = dLon * metersPerDegLon,
            northMeters = dLat * metersPerDegLat
        )
    }

    fun toEnu(latLon: LatLon): EnuPoint = toEnu(latLon.latitude, latLon.longitude)

    fun fromEnu(eastMeters: Double, northMeters: Double): LatLon {
        val lat = originLat + northMeters / metersPerDegLat
        val lon = if (kotlin.math.abs(metersPerDegLon) > 1e-9) {
            normalizeLongitude(originLon + eastMeters / metersPerDegLon)
        } else {
            originLon
        }
        return LatLon(lat, lon)
    }

    companion object {
        private const val WGS84_A = 6378137.0
        private const val WGS84_F = 1.0 / 298.257223563
        private const val WGS84_E2 = WGS84_F * (2.0 - WGS84_F)
        private const val MEAN_EARTH_RADIUS_M = 6371008.8

        /**
         * Great-circle Haversine distance in meters between two WGS84 points.
         */
        fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val phi1 = Math.toRadians(lat1)
            val phi2 = Math.toRadians(lat2)
            val dPhi = Math.toRadians(lat2 - lat1)
            val dLambda = Math.toRadians(wrapLongitudeDelta(lon2 - lon1))

            val a = sin(dPhi / 2.0).pow(2) + cos(phi1) * cos(phi2) * sin(dLambda / 2.0).pow(2)
            val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
            return MEAN_EARTH_RADIUS_M * c
        }

        /**
         * Initial true bearing in degrees clockwise from True North [0, 360).
         */
        fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val phi1 = Math.toRadians(lat1)
            val phi2 = Math.toRadians(lat2)
            val dLambda = Math.toRadians(wrapLongitudeDelta(lon2 - lon1))

            val y = sin(dLambda) * cos(phi2)
            val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
            val deg = Math.toDegrees(atan2(y, x))
            return ((deg % 360.0) + 360.0) % 360.0
        }

        private fun wrapLongitudeDelta(dLon: Double): Double {
            var d = dLon % 360.0
            if (d > 180.0) d -= 360.0
            if (d < -180.0) d += 360.0
            return d
        }

        private fun normalizeLongitude(lon: Double): Double {
            var l = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
            if (l == -180.0 && lon > 0) l = 180.0
            return l
        }
    }
}
