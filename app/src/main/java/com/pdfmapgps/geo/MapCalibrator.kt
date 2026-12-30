package com.pdfmapgps.geo

import com.pdfmapgps.model.CalibrationPoint
import com.pdfmapgps.model.LatLon
import com.pdfmapgps.model.NormalizedPoint
import com.pdfmapgps.model.TransformMode
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.ln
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
     * d/de [r^2 ln(r^2)] = 2 * de * (ln(r^2) + 1)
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
 *  - SIMILARITY (2+ points): rigid uniform scale + rotation + translation
 *  - AFFINE (3+ points): 6-DOF global affine (scale X/Y + rotation + shear)
 *  - RUBBER_SHEET (4+ points): regularized Thin-Plate Spline for illustrated / bird's-eye maps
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
    val rmseMeters: Double,
    val perPointResidualsMeters: Map<String, Double>,
    val effectiveMode: TransformMode,
    val pointCount: Int,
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
        return if (tpsWarp != null) {
            tpsWarp.eval(e, s)
        } else {
            val px = m00 * e + m01 * s + tx
            val py = m10 * e + m11 * s + ty
            px to py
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

        val det = m00 * m11 - m01 * m10
        if (abs(det) < 1e-15) return null
        val dx0 = targetPx - tx
        val dy0 = targetPy - ty
        var e = (m11 * dx0 - m01 * dy0) / det
        var s = (-m10 * dx0 + m00 * dy0) / det

        val warp = tpsWarp
        if (warp != null) {
            // Refine initial affine estimate via damped Newton-Raphson on the TPS surface
            for (iter in 0 until 12) {
                val (curPx, curPy) = warp.eval(e, s)
                val rx = targetPx - curPx
                val ry = targetPy - curPy
                if (hypot(rx, ry) < 1e-5) break
                val j = warp.jacobian(e, s)
                val jDet = j[0] * j[3] - j[1] * j[2]
                if (abs(jDet) < 1e-12) break
                val stepE = (j[3] * rx - j[1] * ry) / jDet
                val stepS = (-j[2] * rx + j[0] * ry) / jDet
                e += stepE
                s += stepS
            }
        }
        return projection.fromEnu(eastMeters = e, northMeters = -s)
    }

    /**
     * Local scale (PDF points per meter) at a given GPS location.
     * Adapts automatically for RUBBER_SHEET warps; constant for SIMILARITY/AFFINE.
     */
    fun localScalePtsPerMeter(lat: Double, lon: Double): Double {
        val warp = tpsWarp ?: return scalePtsPerMeter
        val enu = projection.toEnu(lat, lon)
        val j = warp.jacobian(enu.eastMeters, -enu.northMeters)
        val det = j[0] * j[3] - j[1] * j[2]
        return if (det > 1e-12 && det.isFinite()) sqrt(det) else scalePtsPerMeter
    }

    /**
     * Local clockwise North angle (degrees from top-of-page) at a given GPS location.
     */
    fun localNorthRotationDegrees(lat: Double, lon: Double): Double {
        val warp = tpsWarp ?: return northRotationDegrees
        val enu = projection.toEnu(lat, lon)
        val j = warp.jacobian(enu.eastMeters, -enu.northMeters)
        // North vector in (e, s) is (0, -1), mapped to (-j01, -j11)
        val northVx = -j[1]
        val northVy = -j[3]
        if (hypot(northVx, northVy) < 1e-9) return northRotationDegrees
        return ((Math.toDegrees(atan2(northVx, -northVy)) % 360.0) + 360.0) % 360.0
    }

    /**
     * Converts a ground radius in meters (such as GPS horizontal accuracy) to PDF points.
     */
    fun metersToPdfPoints(meters: Double, lat: Double? = null, lon: Double? = null): Double {
        val s = if (lat != null && lon != null) localScalePtsPerMeter(lat, lon) else scalePtsPerMeter
        return meters * s
    }

    /**
     * Converts a true compass bearing (degrees CW from True North) to screen/PDF angle
     * (degrees CW from top-of-page).
     */
    fun trueBearingToMapAngleDegrees(
        trueBearingDegrees: Float,
        lat: Double? = null,
        lon: Double? = null
    ): Float {
        val northDeg = if (lat != null && lon != null) {
            localNorthRotationDegrees(lat, lon)
        } else {
            northRotationDegrees
        }
        return (((trueBearingDegrees + northDeg) % 360.0) + 360.0).toFloat() % 360f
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

        // Rubber-Sheet (Thin-Plate Spline) for 4+ non-collinear points
        if (requestedMode == TransformMode.RUBBER_SHEET && points.size >= 4) {
            val tps = solveThinPlateSpline(
                points = points,
                projection = projection,
                pageWidthPts = pageWidthPts,
                pageHeightPts = pageHeightPts,
                eVals = eVals,
                sVals = sVals,
                pxVals = pxVals,
                pyVals = pyVals
            )
            if (tps != null) {
                return CalibrationResult.Solved(tps)
            }
        }

        // Affine for 3+ non-collinear points (also fallback if TPS fails on collinear/3 pts)
        if ((requestedMode == TransformMode.AFFINE || requestedMode == TransformMode.RUBBER_SHEET) &&
            points.size >= 3
        ) {
            val affine = solveAffine(
                points = points,
                projection = projection,
                pageWidthPts = pageWidthPts,
                pageHeightPts = pageHeightPts,
                eVals = eVals,
                sVals = sVals,
                pxVals = pxVals,
                pyVals = pyVals
            )
            if (affine != null) {
                return CalibrationResult.Solved(affine)
            }
        }

        val similarity = solveSimilarity(
            points = points,
            projection = projection,
            pageWidthPts = pageWidthPts,
            pageHeightPts = pageHeightPts,
            eVals = eVals,
            sVals = sVals,
            pxVals = pxVals,
            pyVals = pyVals,
            meanE = meanE,
            meanS = meanS,
            meanPx = meanPx,
            meanPy = meanPy,
            gpsSpreadSq = gpsSpreadSq
        ) ?: return CalibrationResult.Degenerate(DegenerateReason.SINGULAR_TRANSFORM, points.size)

        return CalibrationResult.Solved(similarity)
    }

    /**
     * Regularized Thin-Plate Spline (TPS) solver:
     *   [ K + lambda*I   P ] [ w ] = [ v ]
     *   [     P^T        0 ] [ a ]   [ 0 ]
     * where K_ij = U(||x_i - x_j||), U(r) = r^2 ln(r^2), P_i = [1, e_i, s_i].
     * Mild regularization lambda prevents wild folding from small GPS noise while accurately
     * correcting local perspective distortion in illustrated tourist maps.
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
        // Verify non-collinear 2D spread first
        val affineBaseline = solveAffine(
            points, projection, pageWidthPts, pageHeightPts, eVals, sVals, pxVals, pyVals
        ) ?: return null

        // Compute mean pairwise distance for scale-invariant regularization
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

        // Smooth regularization scaled to average control-point spacing
        val lambda = 0.008 * avgDist * avgDist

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
            // P block
            lhsX[i][n] = 1.0; lhsX[i][n + 1] = eVals[i]; lhsX[i][n + 2] = sVals[i]
            lhsY[i][n] = 1.0; lhsY[i][n + 1] = eVals[i]; lhsY[i][n + 2] = sVals[i]
            // P^T block
            lhsX[n][i] = 1.0; lhsX[n + 1][i] = eVals[i]; lhsX[n + 2][i] = sVals[i]
            lhsY[n][i] = 1.0; lhsY[n + 1][i] = eVals[i]; lhsY[n + 2][i] = sVals[i]
            // RHS
            lhsX[i][dim] = pxVals[i]
            lhsY[i][dim] = pyVals[i]
        }

        val solX = solveLinearSystem(lhsX, dim) ?: return null
        val solY = solveLinearSystem(lhsY, dim) ?: return null

        val wx = DoubleArray(n) { solX[it] }
        val wy = DoubleArray(n) { solY[it] }
        val warp = TpsWarp(
            ctrlE = eVals.copyOf(),
            ctrlS = sVals.copyOf(),
            wx = wx,
            wy = wy,
            ax0 = solX[n],
            ax1 = solX[n + 1],
            ax2 = solX[n + 2],
            ay0 = solY[n],
            ay1 = solY[n + 1],
            ay2 = solY[n + 2]
        )

        // Sanity check: Jacobian determinant at centroid must stay positive (no folding/inversion)
        val jCenter = warp.jacobian(0.0, 0.0)
        val detCenter = jCenter[0] * jCenter[3] - jCenter[1] * jCenter[2]
        if (!detCenter.isFinite() || detCenter <= 1e-12) return null

        val centerScale = sqrt(detCenter)
        val northRotDeg = normalizeDegrees(Math.toDegrees(atan2(-jCenter[1], jCenter[3])))

        return buildTransformWithResiduals(
            points = points,
            projection = projection,
            pageWidthPts = pageWidthPts,
            pageHeightPts = pageHeightPts,
            // Store global affine coefficients as initial guess for inverse & fallback
            m00 = affineBaseline.m00,
            m01 = affineBaseline.m01,
            tx = affineBaseline.tx,
            m10 = affineBaseline.m10,
            m11 = affineBaseline.m11,
            ty = affineBaseline.ty,
            scalePtsPerMeter = centerScale,
            northRotationDegrees = northRotDeg,
            effectiveMode = TransformMode.RUBBER_SHEET,
            tpsWarp = warp
        )
    }

    /**
     * Exact closed-form 2D similarity least squares (Procrustes without reflection):
     *   px = a * e - b * s + tx
     *   py = b * e + a * s + ty
     */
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
            m00 = a,
            m01 = -b,
            tx = tx,
            m10 = b,
            m11 = a,
            ty = ty,
            scalePtsPerMeter = scale,
            northRotationDegrees = northRotDeg,
            effectiveMode = TransformMode.SIMILARITY
        )
    }

    /**
     * 6-DOF ordinary least-squares affine fit via 3x3 normal equations.
     */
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
        var sEE = 0.0
        var sES = 0.0
        var sSS = 0.0
        var sE = 0.0
        var sS = 0.0

        var bX0 = 0.0
        var bX1 = 0.0
        var bX2 = 0.0
        var bY0 = 0.0
        var bY1 = 0.0
        var bY2 = 0.0

        for (i in points.indices) {
            val e = eVals[i]
            val s = sVals[i]
            val px = pxVals[i]
            val py = pyVals[i]

            sEE += e * e
            sES += e * s
            sSS += s * s
            sE += e
            sS += s

            bX0 += e * px
            bX1 += s * px
            bX2 += px
            bY0 += e * py
            bY1 += s * py
            bY2 += py
        }

        val meanE = sE / n
        val meanS = sS / n
        val covEE = sEE / n - meanE * meanE
        val covSS = sSS / n - meanS * meanS
        val covES = sES / n - meanE * meanS
        val covDet = covEE * covSS - covES * covES
        val covTrace = covEE + covSS
        if (covTrace <= 1e-6 || covDet / (covTrace * covTrace) < 1e-3) {
            return null
        }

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

        val m00 = solX[0]
        val m01 = solX[1]
        val tx = solX[2]
        val m10 = solY[0]
        val m11 = solY[1]
        val ty = solY[2]

        val det = m00 * m11 - m01 * m10
        if (!det.isFinite() || det <= 1e-12) return null

        val scale = sqrt(det)
        val northVx = -m01
        val northVy = -m11
        val northRotDeg = normalizeDegrees(Math.toDegrees(atan2(northVx, -northVy)))

        return buildTransformWithResiduals(
            points = points,
            projection = projection,
            pageWidthPts = pageWidthPts,
            pageHeightPts = pageHeightPts,
            m00 = m00,
            m01 = m01,
            tx = tx,
            m10 = m10,
            m11 = m11,
            ty = ty,
            scalePtsPerMeter = scale,
            northRotationDegrees = northRotDeg,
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
        effectiveMode: TransformMode,
        tpsWarp: TpsWarp? = null
    ): MapTransform {
        val residuals = LinkedHashMap<String, Double>(points.size)
        var sumSqMeters = 0.0

        for (pt in points) {
            val enu = projection.toEnu(pt.latitude, pt.longitude)
            val e = enu.eastMeters
            val s = -enu.northMeters
            val (predPx, predPy) = if (tpsWarp != null) {
                tpsWarp.eval(e, s)
            } else {
                (m00 * e + m01 * s + tx) to (m10 * e + m11 * s + ty)
            }
            val actualPx = pt.normX * pageWidthPts
            val actualPy = pt.normY * pageHeightPts
            val errPts = hypot(predPx - actualPx, predPy - actualPy)
            val errMeters = errPts / scalePtsPerMeter
            residuals[pt.id] = errMeters
            sumSqMeters += errMeters * errMeters
        }

        val rmse = sqrt(sumSqMeters / points.size)

        return MapTransform(
            projection = projection,
            pageWidthPts = pageWidthPts,
            pageHeightPts = pageHeightPts,
            m00 = m00,
            m01 = m01,
            tx = tx,
            m10 = m10,
            m11 = m11,
            ty = ty,
            scalePtsPerMeter = scalePtsPerMeter,
            northRotationDegrees = northRotationDegrees,
            rmseMeters = rmse,
            perPointResidualsMeters = residuals,
            effectiveMode = effectiveMode,
            pointCount = points.size,
            tpsWarp = tpsWarp
        )
    }

    /**
     * Gaussian elimination with partial pivoting on an augmented n x (n+1) matrix.
     */
    private fun solveLinearSystem(mat: Array<DoubleArray>, n: Int): DoubleArray? {
        for (col in 0 until n) {
            var pivot = col
            for (row in col + 1 until n) {
                if (abs(mat[row][col]) > abs(mat[pivot][col])) {
                    pivot = row
                }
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
                        for (k in col..n) {
                            mat[row][k] -= factor * mat[col][k]
                        }
                    }
                }
            }
        }
        return DoubleArray(n) { mat[it][n] }
    }

    private fun normalizeDegrees(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0
}
