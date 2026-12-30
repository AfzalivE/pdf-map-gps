package com.pdfmapgps.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.pdfmapgps.data.RenderedPdfPage
import com.pdfmapgps.data.SampleMapGenerator
import com.pdfmapgps.geo.CalibrationResult
import com.pdfmapgps.geo.LocalTangentProjection
import com.pdfmapgps.geo.MapCalibrator
import com.pdfmapgps.model.CalibrationPoint
import com.pdfmapgps.model.GpsFix
import com.pdfmapgps.model.NormalizedPoint
import com.pdfmapgps.model.PageCalibration
import com.pdfmapgps.model.PdfMapDocument
import com.pdfmapgps.model.TransformMode
import com.pdfmapgps.ui.library.LibraryScreenContent
import com.pdfmapgps.ui.library.LibraryUiState
import com.pdfmapgps.ui.map.CalibrationSheetContent
import com.pdfmapgps.ui.map.MapScreenContent
import com.pdfmapgps.ui.map.MapUiState
import com.pdfmapgps.ui.theme.PdfMapGpsTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream

/**
 * Renders real Jetpack Compose screenshots of the app's core screens using Robolectric's
 * native Skia graphics engine into docs/screenshots/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi")
class AppScreenshotTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val outputDir: File by lazy {
        // Resolve repo root/docs/screenshots (Gradle runs with CWD = app/)
        val root = File(System.getProperty("user.dir") ?: ".").let { cwd ->
            if (cwd.name == "app") cwd.parentFile else cwd
        }
        File(root, "docs/screenshots").apply { mkdirs() }
    }

    private fun saveScreenshot(filename: String, content: @Composable () -> Unit) {
        composeRule.setContent {
            PdfMapGpsTheme(darkTheme = false) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    content()
                }
            }
        }
        composeRule.waitForIdle()
        ShadowLooper.idleMainLooper()

        val decorView = composeRule.activity.window.decorView
        val width = decorView.width.coerceAtLeast(1)
        val height = decorView.height.coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        decorView.draw(canvas)

        val outFile = File(outputDir, filename)
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
    }

    private fun sampleRenderedPage(): RenderedPdfPage {
        val bmp = SampleMapGenerator.renderSampleBitmap(widthPx = 1224, heightPx = 1584)
        return RenderedPdfPage(
            bitmap = bmp,
            pageIndex = 0,
            pageCount = 1,
            pageWidthPts = 612,
            pageHeightPts = 792
        )
    }

    private fun sampleCalibrationPoints(): List<CalibrationPoint> {
        val proj = LocalTangentProjection(
            SampleMapGenerator.DEMO_ORIGIN_LAT,
            SampleMapGenerator.DEMO_ORIGIN_LON
        )
        // Scale: 2.0 PDF pts per meter, center of park map = (306, 396)
        fun makePoint(id: String, label: String, px: Double, py: Double, noiseM: Double = 0.0): CalibrationPoint {
            val eastM = (px - 306.0) / 2.0 + noiseM
            val northM = (396.0 - py) / 2.0 - noiseM * 0.6
            val ll = proj.fromEnu(eastM, northM)
            return CalibrationPoint(
                id = id,
                label = label,
                normX = px / 612.0,
                normY = py / 792.0,
                latitude = ll.latitude,
                longitude = ll.longitude,
                accuracyMeters = 4.2f
            )
        }
        return listOf(
            makePoint("p1", "Trailhead & Parking", 155.0, 635.0, noiseM = 0.0),
            makePoint("p2", "Eagle Lookout (245m)", 390.0, 225.0, noiseM = 1.4),
            makePoint("p3", "Cedar Footbridge", 395.0, 465.0, noiseM = -1.1)
        )
    }

    @Test
    fun capture01_LibraryScreen() {
        val thumb = SampleMapGenerator.renderSampleBitmap(widthPx = 306, heightPx = 396)
        val calPoints = sampleCalibrationPoints()
        val docs = listOf(
            PdfMapDocument(
                id = "cedar",
                name = "Cedar Creek Park Trail Map",
                fileName = "cedar.pdf",
                pageCount = 1,
                pageCalibrations = mapOf(0 to PageCalibration(0, calPoints))
            ),
            PdfMapDocument(
                id = "seymour",
                name = "Mt. Seymour Backcountry Topo",
                fileName = "seymour.pdf",
                pageCount = 3,
                pageCalibrations = mapOf(0 to PageCalibration(0, calPoints.take(1)))
            ),
            PdfMapDocument(
                id = "campus",
                name = "University Campus Walking Map",
                fileName = "campus.pdf",
                pageCount = 2
            )
        )
        saveScreenshot("01_library.png") {
            LibraryScreenContent(
                state = LibraryUiState(
                    maps = docs,
                    thumbnails = mapOf("cedar" to thumb)
                ),
                onRequestImportPdf = {},
                onCreateSampleMap = {},
                onOpenMap = {},
                onRenameMap = { _, _ -> },
                onDeleteMap = {},
                onClearMessage = {}
            )
        }
    }

    @Test
    fun capture02_CalibrationPickMode() {
        val page = sampleRenderedPage()
        val firstPoint = sampleCalibrationPoints().take(1)
        val doc = PdfMapDocument(
            id = "cedar",
            name = "Cedar Creek Park Trail Map",
            fileName = "cedar.pdf",
            pageCount = 1,
            pageCalibrations = mapOf(0 to PageCalibration(0, firstPoint))
        )
        val calResult = MapCalibrator.solve(firstPoint, 612.0, 792.0)

        saveScreenshot("02_calibrate_pick.png") {
            MapScreenContent(
                state = MapUiState(
                    document = doc,
                    renderedPage = page,
                    isLoadingPage = false,
                    hasLocationPermission = true,
                    currentGps = GpsFix(
                        latitude = 49.30255,
                        longitude = -123.14045,
                        accuracyMeters = 3.8f
                    ),
                    calibrationPoints = firstPoint,
                    calibrationResult = calResult,
                    distanceFromFirstAnchorMeters = 148.0,
                    isPickingCalibrationPoint = true
                )
            )
        }
    }

    @Test
    fun capture03_LiveGpsTracking() {
        val page = sampleRenderedPage()
        val points = sampleCalibrationPoints()
        val doc = PdfMapDocument(
            id = "cedar",
            name = "Cedar Creek Park Trail Map",
            fileName = "cedar.pdf",
            pageCount = 1,
            pageCalibrations = mapOf(0 to PageCalibration(0, points))
        )
        val calResult = MapCalibrator.solve(points, 612.0, 792.0) as CalibrationResult.Solved

        val trail = listOf(
            NormalizedPoint(155.0 / 612.0, 635.0 / 792.0),
            NormalizedPoint(138.0 / 612.0, 560.0 / 792.0),
            NormalizedPoint(142.0 / 612.0, 480.0 / 792.0),
            NormalizedPoint(170.0 / 612.0, 405.0 / 792.0),
            NormalizedPoint(215.0 / 612.0, 320.0 / 792.0),
            NormalizedPoint(275.0 / 612.0, 245.0 / 792.0),
            NormalizedPoint(345.0 / 612.0, 215.0 / 792.0)
        )
        val currentPos = trail.last()

        saveScreenshot("03_live_gps_tracking.png") {
            MapScreenContent(
                state = MapUiState(
                    document = doc,
                    renderedPage = page,
                    isLoadingPage = false,
                    hasLocationPermission = true,
                    currentGps = GpsFix(
                        latitude = 49.30332,
                        longitude = -123.14115,
                        accuracyMeters = 6.5f,
                        bearingDegrees = 68f
                    ),
                    calibrationPoints = points,
                    calibrationResult = calResult,
                    userMapPosition = currentPos,
                    userAccuracyPdfPts = calResult.transform.metersToPdfPoints(12.0),
                    userHeadingOnMapDegrees = 68f,
                    isFollowingGps = false,
                    showBreadcrumbTrack = true,
                    breadcrumbTrack = trail
                )
            )
        }
    }

    @Test
    fun capture04_CalibrationSheet() {
        val page = sampleRenderedPage()
        val points = sampleCalibrationPoints()
        val doc = PdfMapDocument(
            id = "cedar",
            name = "Cedar Creek Park Trail Map",
            fileName = "cedar.pdf",
            pageCount = 1,
            pageCalibrations = mapOf(0 to PageCalibration(0, points))
        )
        val calResult = MapCalibrator.solve(points, 612.0, 792.0) as CalibrationResult.Solved

        saveScreenshot("04_calibration_sheet.png") {
            Box(modifier = Modifier.fillMaxSize()) {
                MapScreenContent(
                    state = MapUiState(
                        document = doc,
                        renderedPage = page,
                        isLoadingPage = false,
                        hasLocationPermission = true,
                        calibrationPoints = points,
                        calibrationResult = calResult,
                        userMapPosition = NormalizedPoint(345.0 / 612.0, 215.0 / 792.0),
                        userAccuracyPdfPts = calResult.transform.metersToPdfPoints(12.0),
                        userHeadingOnMapDegrees = 68f
                    )
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.36f))
                )
                Surface(
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                ) {
                    CalibrationSheetContent(
                        points = points,
                        calibrationResult = calResult,
                        transformMode = TransformMode.SIMILARITY,
                        onSelectPoint = {},
                        onDeletePoint = {},
                        onClearAll = {},
                        onSelectTransformMode = {}
                    )
                }
            }
        }
    }

    @Test
    fun capture05_RegaleiraLiveGps() {
        val regaleiraPngPath = System.getProperty("regaleiraPagePng")
            ?: "/home/antigravity/.gemini/jetski/brain/v1/default/jetski_remote_agents_3p_devbox/8d2399f0-c1e6-4543-99be-31a49a900168/scratch/regaleira_page-1.png"
        val pngFile = File(regaleiraPngPath)
        if (!pngFile.exists()) return

        val bmp = android.graphics.BitmapFactory.decodeFile(pngFile.absolutePath) ?: return
        val page = RenderedPdfPage(
            bitmap = bmp,
            pageIndex = 0,
            pageCount = 1,
            pageWidthPts = 601,
            pageHeightPts = 850
        )
        val points = com.pdfmapgps.data.RegaleiraPreset.starterCalibrationPoints()
        val doc = PdfMapDocument(
            id = "regaleira",
            name = com.pdfmapgps.data.RegaleiraPreset.NAME,
            fileName = "regaleira.pdf",
            pageCount = 1,
            pageCalibrations = mapOf(
                0 to PageCalibration(0, points, TransformMode.RUBBER_SHEET)
            )
        )
        val calResult = MapCalibrator.solve(
            points = points,
            pageWidthPts = 601.44,
            pageHeightPts = 850.32,
            requestedMode = TransformMode.RUBBER_SHEET
        ) as CalibrationResult.Solved

        // Real GPS walk through Quinta da Regaleira: Entrada -> Palácio -> Capela -> Torre -> Lago da Cascata -> Portal dos Guardiães
        val walkCoords = listOf(
            38.795895 to -9.397324, // Entrada
            38.796102 to -9.396600, // Casa da Renascença
            38.796328 to -9.396103, // Palácio
            38.795822 to -9.396192, // Capela
            38.795605 to -9.396243, // Estufa
            38.795371 to -9.395940, // Torre da Regaleira
            38.794823 to -9.396226, // Lago da Cascata
            38.794751 to -9.396783  // Portal dos Guardiães (heading toward Poço Iniciático)
        )
        val trail = walkCoords.map { (lat, lon) -> calResult.transform.gpsToNormalized(lat, lon) }
        val currentLat = 38.794751
        val currentLon = -9.396783
        val headingToPocoTrue = LocalTangentProjection.bearingDegrees(
            currentLat, currentLon,
            38.794534, -9.396905
        ).toFloat()

        saveScreenshot("05_regaleira_live_gps.png") {
            MapScreenContent(
                state = MapUiState(
                    document = doc,
                    renderedPage = page,
                    isLoadingPage = false,
                    hasLocationPermission = true,
                    currentGps = GpsFix(
                        latitude = currentLat,
                        longitude = currentLon,
                        accuracyMeters = 6.0f,
                        bearingDegrees = headingToPocoTrue
                    ),
                    calibrationPoints = points,
                    transformMode = TransformMode.RUBBER_SHEET,
                    calibrationResult = calResult,
                    userMapPosition = trail.last(),
                    userAccuracyPdfPts = calResult.transform.metersToPdfPoints(8.0, currentLat, currentLon),
                    userHeadingOnMapDegrees = calResult.transform.trueBearingToMapAngleDegrees(
                        headingToPocoTrue,
                        currentLat,
                        currentLon
                    ),
                    isFollowingGps = false,
                    showBreadcrumbTrack = true,
                    breadcrumbTrack = trail
                )
            )
        }
    }
}
