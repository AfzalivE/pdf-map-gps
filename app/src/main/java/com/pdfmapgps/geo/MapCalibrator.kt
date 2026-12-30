package com.pdfmapgps.geo

import com.pdfmapgps.model.AccuracyEllipse
import com.pdfmapgps.model.CalibrationPoint
import com.pdfmapgps.model.LatLon
import com.pdfmapgps.model.NormalizedPoint
import com.pdfmapgps.model.TransformMode
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Reason calibration points cannot form a valid 2D map transform.
 */
enum class DegenerateReason {
    GPS_POINTS_TOO_CLOSE,
    MAP_POINTS_TOO_CLOSE,
    INVALID_PAGE_SIZE,
    SINGULAR_TRANSFORM
}

/**
 * 8-DOF 2D projective homography mapping screen-aligned ENU (e, s = -north) -> PDF points (px, py):
 *   px = (h00*e + h01*s + h02) / (h20*e + h21*s + 1)
 *   py = (h10*e + h11*s + h12) / (h20*e + h21*s + 1)
 */
data class HomographyWarp(
    val h00: Double,
    val h01: Double,
    val h02: Double,
    val h10: Double,
    val h11: Double,
    val h12: Double,
    val h20: Double,
    val h21: Double
) {
    fun eval(e: Double, s: Double): Pair<Double, Double> {
        val w = h20 * e + h21 * s + 1.0
        val safeW = if (abs(w) < 1e-9) (if (w >= 0.0) 1e-9 else -1e-9) else w
        val px = (h00 * e + h01 * s + h02) / safeW
        val py = (h10 * e + h11 * s + h12) / safeW
        return px to py
    }

    fun denominator(e: Double, s: Double): Double = h20 * e + h21 * s + 1.0

    /**
     * Exact analytical 2x2 Jacobian [dpx/de, dpx/ds, dpy/de, dpy/ds] at (e, s).
     */
    fun jacobian(e: Double, s: Double): DoubleArray {
        val nx = h00 * e + h01 * s + h02
        val ny = h10 * e + h11 * s + h12
        val w = h20 * e + h21 * s + 1.0
        val w2 = (w * w).coerceAtLeast(1e-12)
        val j00 = (h00 * w - h20 * nx) / w2
        val j01 = (h01 * w - h21 * nx) / w2
        val j10 = (h10 * w - h20 * ny) / w2
        val j11 = (h11 * w - h21 * ny) / w2
        return doubleArrayOf(j00, j01, j10, j11)
    }

    /**
     * Exact closed-form inverse (px, py) -> (e, s) via 3x3 adjugate matrix inversion.
     */
    fun inverse(px: Double, py: Double): Pair<Double, Double>? {
        val c00 = h11 - h12 * h21
        val c01 = -(h01 - h02 * h21)
        val c02 = h01 * h12 - h02 * h11
        val c10 = -(h10 - h12 * h20)
        val c11 = h00 - h02 * h20
        val c12 = -(h00 * h12 - h02 * h10)
        val c20 = h10 * h21 - h11 * h20
        val c21 = -(h00 * h21 - h01 * h20)
        val c22 = h00 * h11 - h01 * h10

        val w = c20 * px + c21 * py + c22
        if (abs(w) < 1e-12) return null
        val e = (c00 * px + c01 * py + c02) / w
        val s = (c10 * px + c11 * py + c12) / w
        return e to s
    }
}

/**
 * Optional regularized Thin-Plate Spline warp over screen-aligned ENU coordinates (e, s = -north):
 *   px(e, s) = ax0 + ax1*e + ax2*s + sum_i wx_i * U(r_i)
 *   py(e, s) = ay0 + ay1*e + ay2*s + sum_i wy_i * U(r_i)
 * where U(r) = r^2 * ln(r^2) for r > 0, and U(0) = 0.
 */
data class TpsWarp(
    val ctrlE: DoubleArray,
    val ctrlS: DoubleArray,
    val wx: DoubleArray,
    val wy: DoubleArray,
    val ax0: Double,
    val ax1: Double,
    val ax2: Double,
    val ay0: Double,
    val ay1: Double,
    val ay2: Double
) {
    fun eval(e: Double, s: Double): Pair<Double, Double> {
        var px = ax0 + ax1 * e + ax2 * s
        var py = ay0 + ay1 * e + ay2 * s
        for (i in ctrlE.indices) {
            val de = e - ctrlE[i]
            val ds = s - ctrlS[i]
            val r2 = de * de + ds * ds
            if (r2 > 1e-18) {
                val u = r2 * ln(r2)
                px += wx[i] * u
                py += wy[i] * u
            }
        }
        return px to py
    }

    /**
     * Analytical Jacobian [dpx/de, dpx/ds, dpy/de, dpy/ds] at (e, s).
     */
    fun jacobian(e: Double, s: Double): DoubleArray {
        var j00 = ax1
        var j01 = ax2
        var j10 = ay1
        var j11 = ay2
        for (i in ctrlE.indices) {
            val de = e - ctrlE[i]
            val ds = s - ctrlS[i]
            val r2 = de * de + ds * ds
            if (r2 > 1e-18) {
                val factor = 2.0 * (ln(r2) + 1.0)
                val dUde = de * factor
                val dUds = ds * factor
                j00 += wx[i] * dUde
                j01 += wx[i] * dUds
                j10 += wy[i] * dUde
                j11 += wy[i] * dUds
            }
        }
        return doubleArrayOf(j00, j01, j10, j11)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TpsWarp) return false
        return ctrlE.contentEquals(other.ctrlE) &&
            ctrlS.contentEquals(other.ctrlS) &&
            wx.contentEquals(other.wx) &&
            wy.contentEquals(other.wy) &&
            ax0 == other.ax0 && ax1 == other.ax1 && ax2 == other.ax2 &&
            ay0 == other.ay0 && ay1 == other.ay1 && ay2 == other.ay2
    }

    override fun hashCode(): Int {
        var res = ctrlE.contentHashCode()
        res = 31 * res + ctrlS.contentHashCode()
        res = 31 * res + wx.contentHashCode()
        res = 31 * res + wy.contentHashCode()
        return res
    }
}

/**
 * Solved 2D georeferencing transform mapping WGS84 (lat, lon) <-> normalized PDF coordinates (normX, normY).
 *
 * Internally operates in isotropic PDF points (px = normX * pageWidthPts, py = normY * pageHeightPts)
 * with screen-aligned ENU coordinates (e = eastMeters, s = -northMeters).
 *
 * Supports:
 *  - SIMILARITY (2+ points): rigid top-down scale + rotation + translation
 *  - AFFINE (3+ points): 6-DOF parallel oblique / axonometric projection
 *  - PERSPECTIVE (4+ points): 8-DOF projective homography for camera-perspective views
 *  - RUBBER_SHEET (4+ points): regularized Thin-Plate Spline for artistically curved maps
 */
data class MapTransform(
    val projection: LocalTangentProjection,
    val pageWidthPts: Double,
    val pageHeightPts: Double,
    val m00: Double,
    val m01: Double,
    val tx: Double,
    val m10: Double,
    val m11: Double,
    val ty: Double,
    val scalePtsPerMeter: Double,
    /** Clockwise angle in degrees from top-of-page to True North (0° = North up, 90° = North right). */
    val northRotationDegrees: Double,
    /** Estimated oblique viewing tilt in degrees from straight top-down (0° = top-down, ~30° = bird's-eye). */
    val obliqueTiltDegrees: Double,
    val rmseMeters: Double,
    val perPointResidualsMeters: Map<String, Double>,
    val effectiveMode: TransformMode,
    val pointCount: Int,
    val homographyWarp: HomographyWarp? = null,
    val tpsWarp: TpsWarp? = null
) {
    val metersPerPdfPoint: Double
        get() = if (scalePtsPerMeter > 1e-12) 1.0 / scalePtsPerMeter else 0.0

    /**
     * Approximate map scale denominator assuming standard PDF 72 points per inch (2834.6457 pts/m on paper).
     */
    val approximatePaperScaleDenominator: Double
        get() = if (scalePtsPerMeter > 1e-12) PDF_POINTS_PER_PAPER_METER / scalePtsPerMeter else 0.0

    fun gpsToPdfPoints(lat: Double, lon: Double): Pair<Double, Double> {
        val enu = projection.toEnu(lat, lon)
        val e = enu.eastMeters
        val s = -enu.northMeters
        return when {
            tpsWarp != null -> tpsWarp.eval(e, s)
            homographyWarp != null -> homographyWarp.eval(e, s)
            else -> (m00 * e + m01 * s + tx) to (m10 * e + m11 * s + ty)
        }
    }

    fun gpsToNormalized(lat: Double, lon: Double): NormalizedPoint {
        val (px, py) = gpsToPdfPoints(lat, lon)
        return NormalizedPoint(
            x = px / pageWidthPts,
            y = py / pageHeightPts
        )
    }

    fun normalizedToGps(normX: Double, normY: Double): LatLon? {
        val targetPx = normX * pageWidthPts
        val targetPy = normY * pageHeightPts

        if (homographyWarp != null) {
            val inv = homographyWarp.inverse(targetPx, targetPy) ?: return null
            return projection.fromEnu(eastMeters = inv.first, northMeters = -inv.second)
        }

        val det = m00 * m11 - m01 * m10
        if (abs(det) < 1e-15) return null
        val dx0 = targetPx - tx
        val dy0 = targetPy - ty
        var e = (m11 * dx0 - m01 * dy0) / det
        var s = (-m10 * dx0 + m00 * dy0) / det

        val warp = tpsWarp
        if (warp != null) {
            for (iter in 0 until 12) {
                val (curPx, curPy) = warp.eval(e, s)
                val rx = targetPx - curPx
                val ry = targetPy - curPy
                if (hypot(rx, ry) < 1e-5) break
                val j = warp.jacobian(e, s)
                val jDet = j[0] * j[3] - j[1] * j[2]
                if (abs(jDet) < 1e-12) break
                e += (j[3] * rx - j[1] * ry) / jDet
                s += (-j[2] * rx + j[0] * ry) / jDet
            }
        }
        return projection.fromEnu(eastMeters = e, northMeters = -s)
    }

    /**
     * Local 2x2 Jacobian [dpx/de, dpx/ds, dpy/de, dpy/ds] at (lat, lon), or at the map origin if omitted.
     */
    fun localJacobian(lat: Double? = null, lon: Double? = null): DoubleArray {
        val (e, s) = if (lat != null && lon != null) {
            val enu = projection.toEnu(lat, lon)
            enu.eastMeters to -enu.northMeters
        } else {
            0.0 to 0.0
        }
        return when {
            tpsWarp != null -> tpsWarp.jacobian(e, s)
            homographyWarp != null -> homographyWarp.jacobian(e, s)
            else -> doubleArrayOf(m00, m01, m10, m11)
        }
    }

    /**
     * Local geometric scale (sqrt(det J), PDF points per meter) at a given GPS location.
     */
    fun localScalePtsPerMeter(lat: Double, lon: Double): Double {
        val j = localJacobian(lat, lon)
        val det = j[0] * j[3] - j[1] * j[2]
        return if (det > 1e-12 && det.isFinite()) sqrt(det) else scalePtsPerMeter
    }

    /**
     * Local clockwise North angle (degrees from top-of-page) at a given GPS location.
     */
    fun localNorthRotationDegrees(lat: Double, lon: Double): Double {
        val j = localJacobian(lat, lon)
        val northVx = -j[1]
        val northVy = -j[3]
        if (hypot(northVx, northVy) < 1e-9) return northRotationDegrees
        return ((Math.toDegrees(atan2(northVx, -northVy)) % 360.0) + 360.0) % 360.0
    }

    /**
     * Converts a ground radius in meters to scalar PDF points (geometric mean scale).
     */
    fun metersToPdfPoints(meters: Double, lat: Double? = null, lon: Double? = null): Double {
        val s = if (lat != null && lon != null) localScalePtsPerMeter(lat, lon) else scalePtsPerMeter
        return meters * s
    }

    /**
     * Projects a circular ground accuracy radius (in meters) through the local 2x2 Jacobian J
     * into its exact PDF-space AccuracyEllipse (circle for top-down maps, foreshortened tilted
     * ellipse for oblique/bird's-eye maps).
     */
    fun accuracyEllipsePdfPts(
        accuracyMeters: Double,
        lat: Double? = null,
        lon: Double? = null
    ): AccuracyEllipse {
        val r = accuracyMeters.coerceAtLeast(0.0)
        val j = localJacobian(lat, lon)
        // Shape matrix A = J * J^T = [[a, b], [b, c]]
        val a = j[0] * j[0] + j[1] * j[1]
        val b = j[0] * j[2] + j[1] * j[3]
        val c = j[2] * j[2] + j[3] * j[3]
        val tr = a + c
        val diff = a - c
        val disc = hypot(diff, 2.0 * b)
        val lambda1 = ((tr + disc) * 0.5).coerceAtLeast(0.0)
        val lambda2 = ((tr - disc) * 0.5).coerceAtLeast(0.0)
        val rotRad = 0.5 * atan2(2.0 * b, diff)
        return AccuracyEllipse(
            majorRadiusPts = r * sqrt(lambda1),
            minorRadiusPts = r * sqrt(lambda2),
            rotationDegrees = Math.toDegrees(rotRad).toFloat()
        )
    }

    /**
     * Pushes a true ground compass bearing (degrees CW from True North) forward through the
     * local 2x2 Jacobian J so heading cones accurately follow oblique, foreshortened, or
     * sheared map axes (not just 90-degree top-down axes).
     */
    fun trueBearingToMapAngleDegrees(
        trueBearingDegrees: Float,
        lat: Double? = null,
        lon: Double? = null
    ): Float {
        val betaRad = Math.toRadians(trueBearingDegrees.toDouble())
        // Unit ground vector in screen-aligned ENU (e = East, s = -North)
        val ue = sin(betaRad)
        val us = -cos(betaRad)
        val j = localJacobian(lat, lon)
        val vx = j[0] * ue + j[1] * us
        val vy = j[2] * ue + j[3] * us
        if (hypot(vx, vy) < 1e-12) {
            return (((trueBearingDegrees + northRotationDegrees) % 360.0) + 360.0).toFloat() % 360f
        }
        return (((Math.toDegrees(atan2(vx, -vy)) % 360.0) + 360.0) % 360.0).toFloat() % 360f
    }

    companion object {
        // 72 PDF points / inch ÷ 0.0254 m / inch
        private const val PDF_POINTS_PER_PAPER_METER = 72.0 / 0.0254
    }
}

sealed interface CalibrationResult {
    data object Uncalibrated : CalibrationResult
    data class SingleAnchor(val anchor: CalibrationPoint) : CalibrationResult
    data class Degenerate(val reason: DegenerateReason, val pointCount: Int) : CalibrationResult
    data class Solved(val transform: MapTransform) : CalibrationResult
}

/**
 * Solves 2D PDF georeferencing transforms from user-placed calibration control points.
 */
object MapCalibrator {

    private const val MIN_GPS_SPREAD_METERS = 1.0
    private const val MIN_MAP_SPREAD_PTS = 2.0

    fun solve(
        points: List<CalibrationPoint>,
        pageWidthPts: Double,
        pageHeightPts: Double,
        requestedMode: TransformMode = TransformMode.SIMILARITY
    ): CalibrationResult {
        if (pageWidthPts <= 0.0 || pageHeightPts <= 0.0) {
            return CalibrationResult.Degenerate(DegenerateReason.INVALID_PAGE_SIZE, points.size)
        }
        if (points.isEmpty()) return CalibrationResult.Uncalibrated
        if (points.size == 1) return CalibrationResult.SingleAnchor(points.first())

        val originLat = points.map { it.latitude }.average()
        val originLon = points.map { it.longitude }.average()
        val projection = LocalTangentProjection(originLat, originLon)

        val eVals = DoubleArray(points.size)
        val sVals = DoubleArray(points.size)
        val pxVals = DoubleArray(points.size)
        val pyVals = DoubleArray(points.size)

        for (i in points.indices) {
            val enu = projection.toEnu(points[i].latitude, points[i].longitude)
            eVals[i] = enu.eastMeters
            sVals[i] = -enu.northMeters
            pxVals[i] = points[i].normX * pageWidthPts
            pyVals[i] = points[i].normY * pageHeightPts
        }

        val meanE = eVals.average()
        val meanS = sVals.average()
        val meanPx = pxVals.average()
        val meanPy = pyVals.average()

        var gpsSpreadSq = 0.0
        var mapSpreadSq = 0.0
        for (i in points.indices) {
            val de = eVals[i] - meanE
            val ds = sVals[i] - meanS
            val dpx = pxVals[i] - meanPx
            val dpy = pyVals[i] - meanPy
            gpsSpreadSq += de * de + ds * ds
            mapSpreadSq += dpx * dpx + dpy * dpy
        }

        if (sqrt(gpsSpreadSq) < MIN_GPS_SPREAD_METERS) {
            return CalibrationResult.Degenerate(DegenerateReason.GPS_POINTS_TOO_CLOSE, points.size)
        }
        if (sqrt(mapSpreadSq) < MIN_MAP_SPREAD_PTS) {
            return CalibrationResult.Degenerate(DegenerateReason.MAP_POINTS_TOO_CLOSE, points.size)
        }

        // Perspective Homography (8-DOF projective) for 4+ points
        if (requestedMode == TransformMode.PERSPECTIVE && points.size >= 4) {
            val homography = solveHomography(
                points, projection, pageWidthPts, pageHeightPts, eVals, sVals, pxVals, pyVals
            )
            if (homography != null) return CalibrationResult.Solved(homography)
        }

        // Rubber-Sheet (Thin-Plate Spline) for 4+ points
        if (requestedMode == TransformMode.RUBBER_SHEET && points.size >= 4) {
            val tps = solveThinPlateSpline(
                points, projection, pageWidthPts, pageHeightPts, eVals, sVals, pxVals, pyVals
            )
            if (tps != null) return CalibrationResult.Solved(tps)
        }

        // Affine for 3+ non-collinear points (also graceful fallback for Perspective/Rubber-Sheet)
        if (requestedMode != TransformMode.SIMILARITY && points.size >= 3) {
            val affine = solveAffine(
                points, projection, pageWidthPts, pageHeightPts, eVals, sVals, pxVals, pyVals
            )
            if (affine != null) return CalibrationResult.Solved(affine)
        }

        val similarity = solveSimilarity(
            points, projection, pageWidthPts, pageHeightPts,
            eVals, sVals, pxVals, pyVals,
            meanE, meanS, meanPx, meanPy, gpsSpreadSq
        ) ?: return CalibrationResult.Degenerate(DegenerateReason.SINGULAR_TRANSFORM, points.size)

        return CalibrationResult.Solved(similarity)
    }

    /**
     * Hartley-normalized 8-DOF 2D projective homography solver via DLT normal equations.
     * Ideal for perspective-camera oblique / bird's-eye maps (4+ non-collinear points).
     */
    private fun solveHomography(
        points: List<CalibrationPoint>,
        projection: LocalTangentProjection,
        pageWidthPts: Double,
        pageHeightPts: Double,
        eVals: DoubleArray,
        sVals: DoubleArray,
        pxVals: DoubleArray,
        pyVals: DoubleArray
    ): MapTransform? {
        val affineBaseline = solveAffine(
            points, projection, pageWidthPts, pageHeightPts, eVals, sVals, pxVals, pyVals
        ) ?: return null

        val n = points.size
        // Hartley normalization of source (e, s) and destination (px, py)
        val me = eVals.average()
        val ms = sVals.average()
        val mx = pxVals.average()
        val my = pyVals.average()

        var srcRms = 0.0
        var dstRms = 0.0
        for (i in 0 until n) {
            srcRms += hypot(eVals[i] - me, sVals[i] - ms)
            dstRms += hypot(pxVals[i] - mx, pyVals[i] - my)
        }
        val sSrc = sqrt(2.0) / (srcRms / n).coerceAtLeast(1e-6)
        val sDst = sqrt(2.0) / (dstRms / n).coerceAtLeast(1e-6)

        // Assemble 8x9 normal equations A^T A h = A^T b in normalized coordinates
        val ata = Array(8) { DoubleArray(9) }
        val row1 = DoubleArray(8)
        val row2 = DoubleArray(8)

        for (i in 0 until n) {
            val u = (eVals[i] - me) * sSrc
            val v = (sVals[i] - ms) * sSrc
            val x = (pxVals[i] - mx) * sDst
            val y = (pyVals[i] - my) * sDst

            row1[0] = u; row1[1] = v; row1[2] = 1.0; row1[3] = 0.0; row1[4] = 0.0; row1[5] = 0.0; row1[6] = -x * u; row1[7] = -x * v
            row2[0] = 0.0; row2[1] = 0.0; row2[2] = 0.0; row2[3] = u; row2[4] = v; row2[5] = 1.0; row2[6] = -y * u; row2[7] = -y * v

            for (r in 0 until 8) {
                for (c in 0 until 8) {
                    ata[r][c] += row1[r] * row1[c] + row2[r] * row2[c]
                }
                ata[r][8] += row1[r] * x + row2[r] * y
            }
        }

        val hNorm = solveLinearSystem(ata, 8) ?: return null
        // H_norm as 3x3: [[h0, h1, h2], [h3, h4, h5], [h6, h7, 1]]
        val hn = arrayOf(
            doubleArrayOf(hNorm[0], hNorm[1], hNorm[2]),
            doubleArrayOf(hNorm[3], hNorm[4], hNorm[5]),
            doubleArrayOf(hNorm[6], hNorm[7], 1.0)
        )
        // Denormalize: H = T_dst^-1 * H_norm * T_src
        val tSrc = arrayOf(
            doubleArrayOf(sSrc, 0.0, -sSrc * me),
            doubleArrayOf(0.0, sSrc, -sSrc * ms),
            doubleArrayOf(0.0, 0.0, 1.0)
        )
        val tDstInv = arrayOf(
            doubleArrayOf(1.0 / sDst, 0.0, mx),
            doubleArrayOf(0.0, 1.0 / sDst, my),
            doubleArrayOf(0.0, 0.0, 1.0)
        )
        val hRaw = matMul3x3(tDstInv, matMul3x3(hn, tSrc))
        val h22 = hRaw[2][2]
        if (!h22.isFinite() || abs(h22) < 1e-12) return null

        val warp = HomographyWarp(
            h00 = hRaw[0][0] / h22, h01 = hRaw[0][1] / h22, h02 = hRaw[0][2] / h22,
            h10 = hRaw[1][0] / h22, h11 = hRaw[1][1] / h22, h12 = hRaw[1][2] / h22,
            h20 = hRaw[2][0] / h22, h21 = hRaw[2][1] / h22
        )

        // Reject solutions where the horizon cuts across or near the control points
        for (i in 0 until n) {
            val denom = warp.denominator(eVals[i], sVals[i])
            if (!denom.isFinite() || denom <= 0.1) return null
            val jPt = warp.jacobian(eVals[i], sVals[i])
            val detPt = jPt[0] * jPt[3] - jPt[1] * jPt[2]
            if (!detPt.isFinite() || detPt <= 1e-12) return null
        }

        val jCenter = warp.jacobian(0.0, 0.0)
        val detCenter = jCenter[0] * jCenter[3] - jCenter[1] * jCenter[2]
        if (!detCenter.isFinite() || detCenter <= 1e-12) return null

        val centerScale = sqrt(detCenter)
        val northRotDeg = normalizeDegrees(Math.toDegrees(atan2(-jCenter[1], jCenter[3])))
        val tiltDeg = computeObliqueTiltDegrees(jCenter[0], jCenter[1], jCenter[2], jCenter[3])

        return buildTransformWithResiduals(
            points = points,
            projection = projection,
            pageWidthPts = pageWidthPts,
            pageHeightPts = pageHeightPts,
            m00 = affineBaseline.m00,
            m01 = affineBaseline.m01,
            tx = affineBaseline.tx,
            m10 = affineBaseline.m10,
            m11 = affineBaseline.m11,
            ty = affineBaseline.ty,
            scalePtsPerMeter = centerScale,
            northRotationDegrees = northRotDeg,
            obliqueTiltDegrees = tiltDeg,
            effectiveMode = TransformMode.PERSPECTIVE,
            homographyWarp = warp
        )
    }

    /**
     * Regularized Thin-Plate Spline (TPS) solver:
     *   [ K + lambda*I   P ] [ w ] = [ v ]
     *   [     P^T        0 ] [ a ]   [ 0 ]
     * Smooth regularization (lambda = 1.0 * avgDist^2) resists GPS jitter and edge overshoot
     * while accurately warping genuinely curved/artistic maps.
     */
    private fun solveThinPlateSpline(
        points: List<CalibrationPoint>,
        projection: LocalTangentProjection,
        pageWidthPts: Double,
        pageHeightPts: Double,
        eVals: DoubleArray,
        sVals: DoubleArray,
        pxVals: DoubleArray,
        pyVals: DoubleArray
    ): MapTransform? {
        val n = points.size
        val affineBaseline = solveAffine(
            points, projection, pageWidthPts, pageHeightPts, eVals, sVals, pxVals, pyVals
        ) ?: return null

        var distSum = 0.0
        var pairCount = 0
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                distSum += hypot(eVals[i] - eVals[j], sVals[i] - sVals[j])
                pairCount++
            }
        }
        val avgDist = if (pairCount > 0) distSum / pairCount else 1.0
        if (avgDist < 1.0) return null

        // Balanced regularization for strong generalization on real noisy GPS + illustrated maps
        val lambda = 1.0 * avgDist * avgDist

        val dim = n + 3
        val lhsX = Array(dim) { DoubleArray(dim + 1) }
        val lhsY = Array(dim) { DoubleArray(dim + 1) }

        for (i in 0 until n) {
            for (j in 0 until n) {
                val kij = if (i == j) {
                    lambda
                } else {
                    val de = eVals[i] - eVals[j]
                    val ds = sVals[i] - sVals[j]
                    val r2 = de * de + ds * ds
                    if (r2 > 1e-18) r2 * ln(r2) else 0.0
                }
                lhsX[i][j] = kij
                lhsY[i][j] = kij
            }
            lhsX[i][n] = 1.0; lhsX[i][n + 1] = eVals[i]; lhsX[i][n + 2] = sVals[i]
            lhsY[i][n] = 1.0; lhsY[i][n + 1] = eVals[i]; lhsY[i][n + 2] = sVals[i]
            lhsX[n][i] = 1.0; lhsX[n + 1][i] = eVals[i]; lhsX[n + 2][i] = sVals[i]
            lhsY[n][i] = 1.0; lhsY[n + 1][i] = eVals[i]; lhsY[n + 2][i] = sVals[i]
            lhsX[i][dim] = pxVals[i]
            lhsY[i][dim] = pyVals[i]
        }

        val solX = solveLinearSystem(lhsX, dim) ?: return null
        val solY = solveLinearSystem(lhsY, dim) ?: return null

        val warp = TpsWarp(
            ctrlE = eVals.copyOf(),
            ctrlS = sVals.copyOf(),
            wx = DoubleArray(n) { solX[it] },
            wy = DoubleArray(n) { solY[it] },
            ax0 = solX[n], ax1 = solX[n + 1], ax2 = solX[n + 2],
            ay0 = solY[n], ay1 = solY[n + 1], ay2 = solY[n + 2]
        )

        val jCenter = warp.jacobian(0.0, 0.0)
        val detCenter = jCenter[0] * jCenter[3] - jCenter[1] * jCenter[2]
        if (!detCenter.isFinite() || detCenter <= 1e-12) return null

        val centerScale = sqrt(detCenter)
        val northRotDeg = normalizeDegrees(Math.toDegrees(atan2(-jCenter[1], jCenter[3])))
        val tiltDeg = computeObliqueTiltDegrees(jCenter[0], jCenter[1], jCenter[2], jCenter[3])

        return buildTransformWithResiduals(
            points = points,
            projection = projection,
            pageWidthPts = pageWidthPts,
            pageHeightPts = pageHeightPts,
            m00 = affineBaseline.m00,
            m01 = affineBaseline.m01,
            tx = affineBaseline.tx,
            m10 = affineBaseline.m10,
            m11 = affineBaseline.m11,
            ty = affineBaseline.ty,
            scalePtsPerMeter = centerScale,
            northRotationDegrees = northRotDeg,
            obliqueTiltDegrees = tiltDeg,
            effectiveMode = TransformMode.RUBBER_SHEET,
            tpsWarp = warp
        )
    }

    private fun solveSimilarity(
        points: List<CalibrationPoint>,
        projection: LocalTangentProjection,
        pageWidthPts: Double,
        pageHeightPts: Double,
        eVals: DoubleArray,
        sVals: DoubleArray,
        pxVals: DoubleArray,
        pyVals: DoubleArray,
        meanE: Double,
        meanS: Double,
        meanPx: Double,
        meanPy: Double,
        gpsSpreadSq: Double
    ): MapTransform? {
        var numA = 0.0
        var numB = 0.0
        for (i in points.indices) {
            val de = eVals[i] - meanE
            val ds = sVals[i] - meanS
            val dpx = pxVals[i] - meanPx
            val dpy = pyVals[i] - meanPy
            numA += de * dpx + ds * dpy
            numB += de * dpy - ds * dpx
        }

        val a = numA / gpsSpreadSq
        val b = numB / gpsSpreadSq
        val scale = hypot(a, b)
        if (!scale.isFinite() || scale < 1e-9) return null

        val tx = meanPx - (a * meanE - b * meanS)
        val ty = meanPy - (b * meanE + a * meanS)
        val northRotDeg = normalizeDegrees(Math.toDegrees(atan2(b, a)))

        return buildTransformWithResiduals(
            points = points,
            projection = projection,
            pageWidthPts = pageWidthPts,
            pageHeightPts = pageHeightPts,
            m00 = a, m01 = -b, tx = tx,
            m10 = b, m11 = a, ty = ty,
            scalePtsPerMeter = scale,
            northRotationDegrees = northRotDeg,
            obliqueTiltDegrees = 0.0,
            effectiveMode = TransformMode.SIMILARITY
        )
    }

    private fun solveAffine(
        points: List<CalibrationPoint>,
        projection: LocalTangentProjection,
        pageWidthPts: Double,
        pageHeightPts: Double,
        eVals: DoubleArray,
        sVals: DoubleArray,
        pxVals: DoubleArray,
        pyVals: DoubleArray
    ): MapTransform? {
        val n = points.size.toDouble()
        var sEE = 0.0; var sES = 0.0; var sSS = 0.0; var sE = 0.0; var sS = 0.0
        var bX0 = 0.0; var bX1 = 0.0; var bX2 = 0.0
        var bY0 = 0.0; var bY1 = 0.0; var bY2 = 0.0

        for (i in points.indices) {
            val e = eVals[i]; val s = sVals[i]
            val px = pxVals[i]; val py = pyVals[i]
            sEE += e * e; sES += e * s; sSS += s * s; sE += e; sS += s
            bX0 += e * px; bX1 += s * px; bX2 += px
            bY0 += e * py; bY1 += s * py; bY2 += py
        }

        val meanE = sE / n
        val meanS = sS / n
        val covEE = sEE / n - meanE * meanE
        val covSS = sSS / n - meanS * meanS
        val covES = sES / n - meanE * meanS
        val covDet = covEE * covSS - covES * covES
        val covTrace = covEE + covSS
        if (covTrace <= 1e-6 || covDet / (covTrace * covTrace) < 1e-3) return null

        val solX = solveLinearSystem(
            arrayOf(
                doubleArrayOf(sEE, sES, sE, bX0),
                doubleArrayOf(sES, sSS, sS, bX1),
                doubleArrayOf(sE, sS, n, bX2)
            ),
            3
        ) ?: return null

        val solY = solveLinearSystem(
            arrayOf(
                doubleArrayOf(sEE, sES, sE, bY0),
                doubleArrayOf(sES, sSS, sS, bY1),
                doubleArrayOf(sE, sS, n, bY2)
            ),
            3
        ) ?: return null

        val m00 = solX[0]; val m01 = solX[1]; val tx = solX[2]
        val m10 = solY[0]; val m11 = solY[1]; val ty = solY[2]

        val det = m00 * m11 - m01 * m10
        if (!det.isFinite() || det <= 1e-12) return null

        val scale = sqrt(det)
        val northRotDeg = normalizeDegrees(Math.toDegrees(atan2(-m01, m11)))
        val tiltDeg = computeObliqueTiltDegrees(m00, m01, m10, m11)

        return buildTransformWithResiduals(
            points = points,
            projection = projection,
            pageWidthPts = pageWidthPts,
            pageHeightPts = pageHeightPts,
            m00 = m00, m01 = m01, tx = tx,
            m10 = m10, m11 = m11, ty = ty,
            scalePtsPerMeter = scale,
            northRotationDegrees = northRotDeg,
            obliqueTiltDegrees = tiltDeg,
            effectiveMode = TransformMode.AFFINE
        )
    }

    private fun buildTransformWithResiduals(
        points: List<CalibrationPoint>,
        projection: LocalTangentProjection,
        pageWidthPts: Double,
        pageHeightPts: Double,
        m00: Double,
        m01: Double,
        tx: Double,
        m10: Double,
        m11: Double,
        ty: Double,
        scalePtsPerMeter: Double,
        northRotationDegrees: Double,
        obliqueTiltDegrees: Double,
        effectiveMode: TransformMode,
        homographyWarp: HomographyWarp? = null,
        tpsWarp: TpsWarp? = null
    ): MapTransform {
        val residuals = LinkedHashMap<String, Double>(points.size)
        var sumSqMeters = 0.0

        for (pt in points) {
            val enu = projection.toEnu(pt.latitude, pt.longitude)
            val e = enu.eastMeters
            val s = -enu.northMeters
            val (predPx, predPy) = when {
                tpsWarp != null -> tpsWarp.eval(e, s)
                homographyWarp != null -> homographyWarp.eval(e, s)
                else -> (m00 * e + m01 * s + tx) to (m10 * e + m11 * s + ty)
            }
            val actualPx = pt.normX * pageWidthPts
            val actualPy = pt.normY * pageHeightPts
            val errPts = hypot(predPx - actualPx, predPy - actualPy)
            val errMeters = errPts / scalePtsPerMeter
            residuals[pt.id] = errMeters
            sumSqMeters += errMeters * errMeters
        }

        return MapTransform(
            projection = projection,
            pageWidthPts = pageWidthPts,
            pageHeightPts = pageHeightPts,
            m00 = m00, m01 = m01, tx = tx,
            m10 = m10, m11 = m11, ty = ty,
            scalePtsPerMeter = scalePtsPerMeter,
            northRotationDegrees = northRotationDegrees,
            obliqueTiltDegrees = obliqueTiltDegrees,
            rmseMeters = sqrt(sumSqMeters / points.size),
            perPointResidualsMeters = residuals,
            effectiveMode = effectiveMode,
            pointCount = points.size,
            homographyWarp = homographyWarp,
            tpsWarp = tpsWarp
        )
    }

    /**
     * Estimates effective oblique tilt angle arccos(sigma_min / sigma_max) from a 2x2 Jacobian.
     */
    private fun computeObliqueTiltDegrees(j00: Double, j01: Double, j10: Double, j11: Double): Double {
        val a = j00 * j00 + j01 * j01
        val b = j00 * j10 + j01 * j11
        val c = j10 * j10 + j11 * j11
        val tr = a + c
        val disc = hypot(a - c, 2.0 * b)
        val l1 = ((tr + disc) * 0.5).coerceAtLeast(1e-12)
        val l2 = ((tr - disc) * 0.5).coerceAtLeast(0.0)
        val ratio = sqrt(l2 / l1).coerceIn(0.0, 1.0)
        return Math.toDegrees(acos(ratio))
    }

    private fun matMul3x3(a: Array<DoubleArray>, b: Array<DoubleArray>): Array<DoubleArray> {
        val out = Array(3) { DoubleArray(3) }
        for (i in 0 until 3) {
            for (j in 0 until 3) {
                out[i][j] = a[i][0] * b[0][j] + a[i][1] * b[1][j] + a[i][2] * b[2][j]
            }
        }
        return out
    }

    private fun solveLinearSystem(mat: Array<DoubleArray>, n: Int): DoubleArray? {
        for (col in 0 until n) {
            var pivot = col
            for (row in col + 1 until n) {
                if (abs(mat[row][col]) > abs(mat[pivot][col])) pivot = row
            }
            if (abs(mat[pivot][col]) < 1e-12) return null
            if (pivot != col) {
                val tmp = mat[col]
                mat[col] = mat[pivot]
                mat[pivot] = tmp
            }
            val div = mat[col][col]
            for (k in col..n) mat[col][k] /= div
            for (row in 0 until n) {
                if (row != col) {
                    val factor = mat[row][col]
                    if (factor != 0.0) {
                        for (k in col..n) mat[row][k] -= factor * mat[col][k]
                    }
                }
            }
        }
        return DoubleArray(n) { mat[it][n] }
    }

    private fun normalizeDegrees(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0
}
