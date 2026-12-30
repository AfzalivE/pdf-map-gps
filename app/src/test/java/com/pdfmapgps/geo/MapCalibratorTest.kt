package com.pdfmapgps.geo

import com.pdfmapgps.model.CalibrationPoint
import com.pdfmapgps.model.TransformMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class MapCalibratorTest {

    private val pageW = 612.0
    private val pageH = 792.0
    private val originLat = 49.3017
    private val originLon = -123.1417

    @Test
    fun returnsUncalibratedForZeroPoints() {
        val res = MapCalibrator.solve(emptyList(), pageW, pageH)
        assertTrue(res is CalibrationResult.Uncalibrated)
    }

    @Test
    fun returnsSingleAnchorForOnePoint() {
        val pt = CalibrationPoint("1", "P1", 0.25, 0.75, originLat, originLon)
        val res = MapCalibrator.solve(listOf(pt), pageW, pageH)
        assertTrue(res is CalibrationResult.SingleAnchor)
    }

    @Test
    fun detectsDegenerateWhenGpsPointsAreIdentical() {
        val p1 = CalibrationPoint("1", "P1", 0.2, 0.2, originLat, originLon)
        val p2 = CalibrationPoint("2", "P2", 0.8, 0.8, originLat, originLon)
        val res = MapCalibrator.solve(listOf(p1, p2), pageW, pageH)
        assertTrue(res is CalibrationResult.Degenerate)
        assertEquals(
            DegenerateReason.GPS_POINTS_TOO_CLOSE,
            (res as CalibrationResult.Degenerate).reason
        )
    }

    @Test
    fun solvesExactTwoPointNorthUpSimilarityOnNonSquarePdf() {
        val proj = LocalTangentProjection(originLat, originLon)
        // True scale: 1.5 PDF points per meter, North is Up (0° rotation), origin at center of PDF
        val scale = 1.5
        val cx = pageW / 2.0
        val cy = pageH / 2.0

        fun synthPoint(id: String, eastM: Double, northM: Double): CalibrationPoint {
            val ll = proj.fromEnu(eastM, northM)
            val px = cx + eastM * scale
            val py = cy - northM * scale
            return CalibrationPoint(id, id, px / pageW, py / pageH, ll.latitude, ll.longitude)
        }

        val p1 = synthPoint("1", -80.0, -60.0)
        val p2 = synthPoint("2", 100.0, 90.0)

        val result = MapCalibrator.solve(listOf(p1, p2), pageW, pageH, TransformMode.SIMILARITY)
        assertTrue("Expected Solved, got $result", result is CalibrationResult.Solved)
        val transform = (result as CalibrationResult.Solved).transform

        assertEquals(scale, transform.scalePtsPerMeter, 1e-4)
        assertEquals(0.0, angularError(transform.northRotationDegrees, 0.0), 0.05)
        assertEquals(0.0, transform.rmseMeters, 1e-4)

        // Verify an unseen 3rd test spot maps accurately
        val testEast = 40.0
        val testNorth = -120.0
        val testLl = proj.fromEnu(testEast, testNorth)
        val mapped = transform.gpsToNormalized(testLl.latitude, testLl.longitude)
        assertEquals((cx + testEast * scale) / pageW, mapped.x, 1e-4)
        assertEquals((cy - testNorth * scale) / pageH, mapped.y, 1e-4)

        // Verify inverse mapping back to GPS
        val inverse = transform.normalizedToGps(mapped.x, mapped.y)
        assertNotNull(inverse)
        assertEquals(testLl.latitude, inverse!!.latitude, 1e-6)
        assertEquals(testLl.longitude, inverse.longitude, 1e-6)
    }

    @Test
    fun solvesRotatedMapAndAdjustsCompassHeading() {
        val proj = LocalTangentProjection(originLat, originLon)
        // Map where True North points 60° clockwise from top-of-page
        val scale = 2.0
        val thetaDeg = 60.0
        val thetaRad = Math.toRadians(thetaDeg)
        val a = scale * cos(thetaRad)
        val b = scale * sin(thetaRad)
        val cx = pageW * 0.5
        val cy = pageH * 0.5

        fun synthRotated(id: String, eastM: Double, northM: Double): CalibrationPoint {
            val ll = proj.fromEnu(eastM, northM)
            val s = -northM
            val px = a * eastM - b * s + cx
            val py = b * eastM + a * s + cy
            return CalibrationPoint(id, id, px / pageW, py / pageH, ll.latitude, ll.longitude)
        }

        val pts = listOf(
            synthRotated("1", -50.0, -40.0),
            synthRotated("2", 60.0, -30.0),
            synthRotated("3", 10.0, 80.0)
        )

        val res = MapCalibrator.solve(pts, pageW, pageH, TransformMode.SIMILARITY)
        assertTrue(res is CalibrationResult.Solved)
        val transform = (res as CalibrationResult.Solved).transform

        assertEquals(scale, transform.scalePtsPerMeter, 1e-3)
        assertEquals(0.0, angularError(transform.northRotationDegrees, thetaDeg), 0.1)
        assertEquals(0.0, transform.rmseMeters, 1e-3)

        // Facing True North (0°) should point 60° CW on the map; facing East (90°) should point 150° CW
        assertEquals(60f, transform.trueBearingToMapAngleDegrees(0f), 0.2f)
        assertEquals(150f, transform.trueBearingToMapAngleDegrees(90f), 0.2f)
    }

    @Test
    fun solvesAffineTransformForSkewedScanAndFallsBackForCollinearPoints() {
        val proj = LocalTangentProjection(originLat, originLon)
        val cx = pageW * 0.5
        val cy = pageH * 0.5

        // Slightly stretched/sheared PDF scan: different X/Y scales + small shear
        val m00 = 1.8
        val m01 = 0.12
        val m10 = -0.05
        val m11 = 1.6

        fun synthAffine(id: String, eastM: Double, northM: Double): CalibrationPoint {
            val ll = proj.fromEnu(eastM, northM)
            val s = -northM
            val px = m00 * eastM + m01 * s + cx
            val py = m10 * eastM + m11 * s + cy
            return CalibrationPoint(id, id, px / pageW, py / pageH, ll.latitude, ll.longitude)
        }

        val pts = listOf(
            synthAffine("1", -80.0, -80.0),
            synthAffine("2", 90.0, -60.0),
            synthAffine("3", 40.0, 95.0),
            synthAffine("4", -70.0, 75.0)
        )

        val affineRes = MapCalibrator.solve(pts, pageW, pageH, TransformMode.AFFINE)
        assertTrue(affineRes is CalibrationResult.Solved)
        val affine = (affineRes as CalibrationResult.Solved).transform
        assertEquals(TransformMode.AFFINE, affine.effectiveMode)
        assertEquals(0.0, affine.rmseMeters, 1e-2)

        // Verify collinear points gracefully fall back to SIMILARITY instead of exploding
        val collinear = listOf(
            synthAffine("1", -50.0, 0.0),
            synthAffine("2", 0.0, 0.0),
            synthAffine("3", 50.0, 0.0)
        )
        val fallbackRes = MapCalibrator.solve(collinear, pageW, pageH, TransformMode.AFFINE)
        assertTrue(fallbackRes is CalibrationResult.Solved)
        assertEquals(
            TransformMode.SIMILARITY,
            (fallbackRes as CalibrationResult.Solved).transform.effectiveMode
        )
    }

    @Test
    fun solvesRubberSheetTpsOnRealQuintaDaRegaleiraMapWithHeldOutLandmarks() {
        val regW = 601.44
        val regH = 850.32
        val starter = com.pdfmapgps.data.RegaleiraPreset.starterCalibrationPoints()

        val simRes = MapCalibrator.solve(starter, regW, regH, TransformMode.SIMILARITY)
        val tpsRes = MapCalibrator.solve(starter, regW, regH, TransformMode.RUBBER_SHEET)

        assertTrue(simRes is CalibrationResult.Solved)
        assertTrue(tpsRes is CalibrationResult.Solved)
        val sim = (simRes as CalibrationResult.Solved).transform
        val tps = (tpsRes as CalibrationResult.Solved).transform

        assertEquals(TransformMode.RUBBER_SHEET, tps.effectiveMode)
        // Printed compass rose on regaleira_mapa2019.pdf points ~150 deg CW (down-right)
        assertTrue(
            "Expected North rotation ~150 deg CW, got ${tps.northRotationDegrees}",
            angularError(tps.northRotationDegrees, 150.0) < 12.0
        )
        // Rubber-Sheet should achieve lower control-point RMSE than rigid similarity
        assertTrue(
            "Expected TPS RMSE (${tps.rmseMeters}m) < Similarity RMSE (${sim.rmseMeters}m)",
            tps.rmseMeters < sim.rmseMeters
        )
        assertTrue("Expected TPS RMSE < 2.0m, got ${tps.rmseMeters}", tps.rmseMeters < 2.0)

        // Check unseen held-out landmarks (Capela, Portal dos Guardiães, Lago da Cascata)
        val capelaMapped = tps.gpsToNormalized(38.795822, -9.396192)
        assertEquals(0.560, capelaMapped.x, 0.04)
        assertEquals(0.695, capelaMapped.y, 0.04)

        val portalMapped = tps.gpsToNormalized(38.794751, -9.396783)
        assertEquals(0.505, portalMapped.x, 0.04)
        assertEquals(0.310, portalMapped.y, 0.04)

        val lagoMapped = tps.gpsToNormalized(38.794823, -9.396226)
        assertEquals(0.355, lagoMapped.x, 0.04)
        assertEquals(0.395, lagoMapped.y, 0.04)

        // Verify Gauss-Newton inverse normalizedToGps round-trip on TPS surface
        val inv = tps.normalizedToGps(portalMapped.x, portalMapped.y)
        assertNotNull(inv)
        assertEquals(38.794751, inv!!.latitude, 1e-5)
        assertEquals(-9.396783, inv.longitude, 1e-5)
    }

    private fun angularError(actual: Double, expected: Double): Double {
        var diff = (actual - expected) % 360.0
        if (diff > 180.0) diff -= 360.0
        if (diff < -180.0) diff += 360.0
        return kotlin.math.abs(diff)
    }
}
