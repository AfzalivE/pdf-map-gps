package com.pdfmapgps.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoProjectionTest {

    @Test
    fun roundTripEnuMatchesOriginalCoordinates() {
        val originLat = 49.2827
        val originLon = -123.1207
        val proj = LocalTangentProjection(originLat, originLon)

        val targetLat = 49.2865
        val targetLon = -123.1120

        val enu = proj.toEnu(targetLat, targetLon)
        assertTrue("Expected positive east offset", enu.eastMeters > 500.0)
        assertTrue("Expected positive north offset", enu.northMeters > 400.0)

        val back = proj.fromEnu(enu.eastMeters, enu.northMeters)
        assertEquals(targetLat, back.latitude, 1e-8)
        assertEquals(targetLon, back.longitude, 1e-8)
    }

    @Test
    fun haversineMatchesEnuMagnitudeAcrossParkScale() {
        val lat1 = 49.3000
        val lon1 = -123.1400
        val lat2 = 49.3030
        val lon2 = -123.1350

        val proj = LocalTangentProjection(lat1, lon1)
        val enu = proj.toEnu(lat2, lon2)
        val enuDist = kotlin.math.hypot(enu.eastMeters, enu.northMeters)
        val haversineDist = LocalTangentProjection.distanceMeters(lat1, lon1, lat2, lon2)

        assertEquals(haversineDist, enuDist, 1.0)
    }

    @Test
    fun bearingDegreesComputesCardinalDirections() {
        val lat = 49.0
        val lon = -123.0

        assertEquals(0.0, LocalTangentProjection.bearingDegrees(lat, lon, lat + 0.01, lon), 0.2)
        assertEquals(90.0, LocalTangentProjection.bearingDegrees(lat, lon, lat, lon + 0.01), 0.2)
        assertEquals(180.0, LocalTangentProjection.bearingDegrees(lat, lon, lat - 0.01, lon), 0.2)
        assertEquals(270.0, LocalTangentProjection.bearingDegrees(lat, lon, lat, lon - 0.01), 0.2)
    }
}
