package com.pdfmapgps.model

import kotlinx.serialization.Serializable

/**
 * Geographic coordinates in WGS84 decimal degrees.
 */
@Serializable
data class LatLon(
    val latitude: Double,
    val longitude: Double
)

/**
 * Normalized position on a PDF page where (0, 0) is top-left and (1, 1) is bottom-right.
 */
@Serializable
data class NormalizedPoint(
    val x: Double,
    val y: Double
) {
    val isWithinBounds: Boolean
        get() = x in 0.0..1.0 && y in 0.0..1.0
}

/**
 * Live GPS reading from device location services or the built-in walk simulator.
 */
data class GpsFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val bearingDegrees: Float? = null,
    val speedMetersPerSecond: Float? = null,
    val timestampMillis: Long = System.currentTimeMillis(),
    val isSimulated: Boolean = false
) {
    fun toLatLon(): LatLon = LatLon(latitude, longitude)
}

/**
 * Transform model used to fit GPS coordinates to the 2D PDF plane.
 */
@Serializable
enum class TransformMode {
    /** Uniform scale + rotation + translation (2+ points). Best for strict top-down maps. */
    SIMILARITY,

    /** Full 6-DOF affine transform (3+ non-collinear points). Best for parallel oblique / axonometric maps. */
    AFFINE,

    /** 8-DOF projective homography (4+ points). Best for perspective-camera bird's-eye maps. */
    PERSPECTIVE,

    /** Regularized Thin-Plate Spline warp (4+ points). Best for artistically curved/warped maps. */
    RUBBER_SHEET
}

/**
 * Projected 2D GPS ground accuracy ellipse in isotropic PDF points.
 * For top-down maps majorRadiusPts == minorRadiusPts (a circle); for oblique maps the ellipse
 * is foreshortened and tilted to match the map's viewing angle.
 */
data class AccuracyEllipse(
    val majorRadiusPts: Double,
    val minorRadiusPts: Double,
    /** Clockwise rotation of the semi-major axis in degrees from the +X screen axis. */
    val rotationDegrees: Float
)

/**
 * A user-placed "I am here" calibration control point binding a spot on a PDF page to a GPS fix.
 */
@Serializable
data class CalibrationPoint(
    val id: String,
    val label: String,
    val normX: Double,
    val normY: Double,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float = 5f,
    val createdAtMillis: Long = System.currentTimeMillis()
)

/**
 * Calibration state stored per page of a PDF map.
 */
@Serializable
data class PageCalibration(
    val pageIndex: Int,
    val points: List<CalibrationPoint> = emptyList(),
    val transformMode: TransformMode = TransformMode.SIMILARITY
)

/**
 * Persistent metadata for an imported PDF map.
 */
@Serializable
data class PdfMapDocument(
    val id: String,
    val name: String,
    val fileName: String,
    val pageCount: Int,
    val lastOpenedPage: Int = 0,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val pageCalibrations: Map<Int, PageCalibration> = emptyMap()
) {
    fun calibrationForPage(pageIndex: Int): PageCalibration =
        pageCalibrations[pageIndex] ?: PageCalibration(pageIndex = pageIndex)

    fun totalCalibrationPoints(): Int =
        pageCalibrations.values.sumOf { it.points.size }
}
