package com.pdfmapgps.geo

import com.pdfmapgps.model.CalibrationPoint
import com.pdfmapgps.model.LatLon
import com.pdfmapgps.model.NormalizedPoint
import com.pdfmapgps.model.TransformMode
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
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
 * Solved 2D georeferencing transform mapping WGS84 (lat, lon) <-> normalized PDF coordinates (normX, normY).
 *
 * Internally operates in isotropic PDF points (px = normX * pageWidthPts, py = normY * pageHeightPts)
 * with screen-aligned ENU coordinates (e = eastMeters, s = -northMeters):
 *   px = m00 * e + m01 * s + tx
 *   py = m10 * e + m11 * s + ty
 *
 * For a standard North-up map with scale k (PDF points per meter):
 *   m00 = k, m01 = 0, m10 = 0, m11 = k, northRotationDegrees = 0°.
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
    val pointCount: Int
) {
    val metersPerPdfPoint: Double
        get() = if (scalePtsPerMeter > 1e-12) 1.0 / scalePtsPerMeter else 0.0

    /**
     * Approximate map scale denominator assuming standard PDF 72 points per inch (2834.6457 pts/m on paper).
     * E.g., 10000.0 means roughly 1:10,000 paper scale.
     */
    val approximatePaperScaleDenominator: Double
        get() = if (scalePtsPerMeter > 1e-12) PDF_POINTS_PER_PAPER_METER / scalePtsPerMeter else 0.0

    fun gpsToPdfPoints(lat: Double, lon: Double): Pair<Double, Double> {
        val enu = projection.toEnu(lat, lon)
        val e = enu.eastMeters
        val s = -enu.northMeters
        val px = m00 * e + m01 * s + tx
        val py = m10 * e + m11 * s + ty
        return px to py
    }

    fun gpsToNormalized(lat: Double, lon: Double): NormalizedPoint {
        val (px, py) = gpsToPdfPoints(lat, lon)
        return NormalizedPoint(
            x = px / pageWidthPts,
            y = py / pageHeightPts
        )
    }

    fun normalizedToGps(normX: Double, normY: Double): LatLon? {
        val det = m00 * m11 - m01 * m10
        if (abs(det) < 1e-15) return null
        val dx = normX * pageWidthPts - tx
        val dy = normY * pageHeightPts - ty
        val e = (m11 * dx - m01 * dy) / det
        val s = (-m10 * dx + m00 * dy) / det
        return projection.fromEnu(eastMeters = e, northMeters = -s)
    }

    /**
     * Converts a ground radius in meters (such as GPS horizontal accuracy) to PDF points.
     */
    fun metersToPdfPoints(meters: Double): Double = meters * scalePtsPerMeter

    /**
     * Converts a true compass bearing (degrees CW from True North) to screen/PDF angle
     * (degrees CW from top-of-page).
     */
    fun trueBearingToMapAngleDegrees(trueBearingDegrees: Float): Float {
        return (((trueBearingDegrees + northRotationDegrees) % 360.0) + 360.0).toFloat() % 360f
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

        // Use centroid of GPS points as local tangent plane origin
        val originLat = points.map { it.latitude }.average()
        val originLon = points.map { it.longitude }.average()
        val projection = LocalTangentProjection(originLat, originLon)

        // Screen-aligned ENU coordinates: (e = East, s = -North)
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

        // Try affine if requested and >= 3 points; gracefully fall back to similarity if nearly collinear
        if (requestedMode == TransformMode.AFFINE && points.size >= 3) {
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
     * Exact closed-form 2D similarity least squares (Procrustes without reflection):
     *   px = a * e - b * s + tx
     *   py = b * e + a * s + ty
     * where a = scale * cos(theta), b = scale * sin(theta).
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
     * 6-DOF ordinary least-squares affine fit via 3x3 normal equations:
     *   px = m00 * e + m01 * s + tx
     *   py = m10 * e + m11 * s + ty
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

        // Check non-collinearity via covariance determinant of (e, s)
        val meanE = sE / n
        val meanS = sS / n
        val covEE = sEE / n - meanE * meanE
        val covSS = sSS / n - meanS * meanS
        val covES = sES / n - meanE * meanS
        val covDet = covEE * covSS - covES * covES
        val covTrace = covEE + covSS
        // Require reasonable 2D spread (points not nearly collinear)
        if (covTrace <= 1e-6 || covDet / (covTrace * covTrace) < 1e-3) {
            return null
        }

        val solX = solve3x3(
            sEE, sES, sE,
            sES, sSS, sS,
            sE, sS, n,
            bX0, bX1, bX2
        ) ?: return null

        val solY = solve3x3(
            sEE, sES, sE,
            sES, sSS, sS,
            sE, sS, n,
            bY0, bY1, bY2
        ) ?: return null

        val m00 = solX[0]
        val m01 = solX[1]
        val tx = solX[2]
        val m10 = solY[0]
        val m11 = solY[1]
        val ty = solY[2]

        val det = m00 * m11 - m01 * m10
        // Reject degenerate or mirror-inverted transforms
        if (!det.isFinite() || det <= 1e-12) return null

        val scale = sqrt(det)
        // North vector in (e, s) is (0, -1), mapped to (-m01, -m11) on PDF.
        // Screen-up is (0, -1), clockwise angle from (0, -1) to (vx, vy) is atan2(vx, -vy).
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
        effectiveMode: TransformMode
    ): MapTransform {
        val residuals = LinkedHashMap<String, Double>(points.size)
        var sumSqMeters = 0.0

        for (pt in points) {
            val enu = projection.toEnu(pt.latitude, pt.longitude)
            val predPx = m00 * enu.eastMeters + m01 * (-enu.northMeters) + tx
            val predPy = m10 * enu.eastMeters + m11 * (-enu.northMeters) + ty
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
            pointCount = points.size
        )
    }

    private fun solve3x3(
        a00: Double, a01: Double, a02: Double,
        a10: Double, a11: Double, a12: Double,
        a20: Double, a21: Double, a22: Double,
        b0: Double, b1: Double, b2: Double
    ): DoubleArray? {
        val mat = arrayOf(
            doubleArrayOf(a00, a01, a02, b0),
            doubleArrayOf(a10, a11, a12, b1),
            doubleArrayOf(a20, a21, a22, b2)
        )

        for (col in 0 until 3) {
            var pivot = col
            for (row in col + 1 until 3) {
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
            for (k in col until 4) mat[col][k] /= div
            for (row in 0 until 3) {
                if (row != col) {
                    val factor = mat[row][col]
                    for (k in col until 4) {
                        mat[row][k] -= factor * mat[col][k]
                    }
                }
            }
        }
        return doubleArrayOf(mat[0][3], mat[1][3], mat[2][3])
    }

    private fun normalizeDegrees(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0
}
