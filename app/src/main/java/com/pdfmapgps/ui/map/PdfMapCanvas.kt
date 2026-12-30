package com.pdfmapgps.ui.map

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.pdfmapgps.data.RenderedPdfPage
import com.pdfmapgps.data.RenderedPdfTile
import com.pdfmapgps.model.AccuracyEllipse
import com.pdfmapgps.model.CalibrationPoint
import com.pdfmapgps.model.NormalizedPoint
import com.pdfmapgps.ui.theme.GpsBlue
import com.pdfmapgps.ui.theme.Terracotta
import kotlinx.coroutines.delay
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Holds zoom & pan viewport state for the interactive 2D PDF map and provides exact
 * bidirectional coordinate conversion between screen pixels and normalized PDF coordinates [0, 1].
 */
@Stable
class PdfViewportState {
    var zoom by mutableFloatStateOf(1f)
        private set
    var pan by mutableStateOf(Offset.Zero)
        private set
    var viewportSize by mutableStateOf(IntSize.Zero)
        internal set

    private var pageAspectRatio: Float = 1f

    internal fun updatePageAspectRatio(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            pageAspectRatio = width.toFloat() / height.toFloat()
        }
    }

    /**
     * Size of the PDF page in screen pixels when zoom == 1f (aspect-fit inside viewport).
     */
    fun basePageSizePx(): Size {
        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        if (vw <= 0f || vh <= 0f) return Size.Zero
        val viewAspect = vw / vh
        return if (pageAspectRatio > viewAspect) {
            Size(vw, vw / pageAspectRatio)
        } else {
            Size(vh * pageAspectRatio, vh)
        }
    }

    fun normalizedToScreen(normX: Double, normY: Double): Offset {
        val base = basePageSizePx()
        val cx = viewportSize.width / 2f
        val cy = viewportSize.height / 2f
        val rx = (normX.toFloat() - 0.5f) * base.width
        val ry = (normY.toFloat() - 0.5f) * base.height
        return Offset(
            x = cx + pan.x + rx * zoom,
            y = cy + pan.y + ry * zoom
        )
    }

    fun screenToNormalized(screenPos: Offset): NormalizedPoint? {
        val base = basePageSizePx()
        if (base.width <= 0f || base.height <= 0f) return null
        val cx = viewportSize.width / 2f
        val cy = viewportSize.height / 2f
        val nx = 0.5 + (screenPos.x - cx - pan.x) / (base.width * zoom)
        val ny = 0.5 + (screenPos.y - cy - pan.y) / (base.height * zoom)
        return NormalizedPoint(nx, ny)
    }

    /**
     * Returns the normalized PDF coordinate currently under the viewport center (crosshair reticle).
     */
    fun crosshairNormalizedPoint(): NormalizedPoint? {
        if (viewportSize.width <= 0 || viewportSize.height <= 0) return null
        return screenToNormalized(
            Offset(viewportSize.width / 2f, viewportSize.height / 2f)
        )
    }

    fun centerOn(normX: Double, normY: Double, minZoom: Float? = null) {
        val base = basePageSizePx()
        if (base.width <= 0f || base.height <= 0f) return
        if (minZoom != null && zoom < minZoom) {
            zoom = minZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        }
        val targetPan = Offset(
            x = -((normX.toFloat() - 0.5f) * base.width * zoom),
            y = -((normY.toFloat() - 0.5f) * base.height * zoom)
        )
        pan = clampPan(targetPan, zoom)
    }

    fun resetFit() {
        zoom = 1f
        pan = Offset.Zero
    }

    fun applyTransformGesture(centroid: Offset, panChange: Offset, zoomChange: Float) {
        val vw = viewportSize.width.toFloat()
        val vh = viewportSize.height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        val oldZoom = zoom
        val newZoom = (oldZoom * zoomChange).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val actualFactor = newZoom / oldZoom

        val center = Offset(vw / 2f, vh / 2f)
        val cRel = centroid - center
        val rawPan = cRel + (pan - cRel) * actualFactor + panChange

        zoom = newZoom
        pan = clampPan(rawPan, newZoom)
    }

    fun doubleTapZoomAt(tapOffset: Offset) {
        val targetZoom = if (zoom < 2.2f) 3.0f else 1f
        if (targetZoom == 1f) {
            resetFit()
        } else {
            applyTransformGesture(
                centroid = tapOffset,
                panChange = Offset.Zero,
                zoomChange = targetZoom / zoom
            )
        }
    }

    private fun clampPan(candidate: Offset, targetZoom: Float): Offset {
        val base = basePageSizePx()
        if (base.width <= 0f || base.height <= 0f) return Offset.Zero
        // Allow panning freely so any edge of the PDF can be brought under the center crosshair
        val maxPanX = (base.width * targetZoom) * 0.55f
        val maxPanY = (base.height * targetZoom) * 0.55f
        return Offset(
            x = candidate.x.coerceIn(-maxPanX, maxPanX),
            y = candidate.y.coerceIn(-maxPanY, maxPanY)
        )
    }

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 12f
    }
}

@Composable
fun rememberPdfViewportState(): PdfViewportState = remember { PdfViewportState() }

@Composable
fun PdfMapCanvas(
    renderedPage: RenderedPdfPage,
    viewportState: PdfViewportState,
    calibrationPoints: List<CalibrationPoint>,
    userPosition: NormalizedPoint?,
    userAccuracyEllipse: AccuracyEllipse?,
    userHeadingOnMapDegrees: Float?,
    breadcrumbTrack: List<NormalizedPoint>,
    showBreadcrumbTrack: Boolean,
    isPickingCalibrationPoint: Boolean,
    isFollowingGps: Boolean,
    onUserPanInteraction: () -> Unit,
    modifier: Modifier = Modifier,
    renderedTile: RenderedPdfTile? = null,
    onRequestViewportTile: ((Double, Double, Double, Double) -> Unit)? = null,
    onClearViewportTile: (() -> Unit)? = null
) {
    val imageBitmap = remember(renderedPage.bitmap) { renderedPage.bitmap.asImageBitmap() }
    val tileImageBitmap = remember(renderedTile?.bitmap) { renderedTile?.bitmap?.asImageBitmap() }
    val bgColor = MaterialTheme.colorScheme.surfaceVariant

    LaunchedEffect(renderedPage.pageWidthPts, renderedPage.pageHeightPts) {
        viewportState.updatePageAspectRatio(renderedPage.pageWidthPts, renderedPage.pageHeightPts)
    }

    // Request a crisp high-DPI tile of the visible region when zoomed in
    LaunchedEffect(
        viewportState.zoom,
        viewportState.pan,
        viewportState.viewportSize,
        renderedPage.pageIndex
    ) {
        if (onRequestViewportTile == null) return@LaunchedEffect
        if (viewportState.zoom < 1.6f) {
            onClearViewportTile?.invoke()
            return@LaunchedEffect
        }
        delay(160L)
        val vw = viewportState.viewportSize.width.toFloat()
        val vh = viewportState.viewportSize.height.toFloat()
        if (vw <= 0f || vh <= 0f) return@LaunchedEffect
        val tl = viewportState.screenToNormalized(Offset(0f, 0f)) ?: return@LaunchedEffect
        val br = viewportState.screenToNormalized(Offset(vw, vh)) ?: return@LaunchedEffect
        // Add 15% overscan margin so subtle pans remain sharp
        val padX = (br.x - tl.x) * 0.15
        val padY = (br.y - tl.y) * 0.15
        onRequestViewportTile(
            (tl.x - padX).coerceIn(0.0, 1.0),
            (tl.y - padY).coerceIn(0.0, 1.0),
            (br.x + padX).coerceIn(0.0, 1.0),
            (br.y + padY).coerceIn(0.0, 1.0)
        )
    }

    // Auto-follow live GPS position when Follow Me is active
    LaunchedEffect(userPosition, isFollowingGps) {
        if (isFollowingGps && userPosition != null && userPosition.isWithinBounds) {
            viewportState.centerOn(userPosition.x, userPosition.y, minZoom = 2.0f)
        }
    }

    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor)
            .onSizeChanged { viewportState.viewportSize = it }
            .pointerInput(isPickingCalibrationPoint) {
                detectTransformGestures { centroid, panChange, zoomChange, _ ->
                    if (panChange != Offset.Zero || zoomChange != 1f) {
                        onUserPanInteraction()
                        viewportState.applyTransformGesture(centroid, panChange, zoomChange)
                    }
                }
            }
            .pointerInput(isPickingCalibrationPoint) {
                detectTapGestures(
                    onDoubleTap = { tapOffset ->
                        onUserPanInteraction()
                        viewportState.doubleTapZoomAt(tapOffset)
                    },
                    onTap = { tapOffset ->
                        if (isPickingCalibrationPoint) {
                            val norm = viewportState.screenToNormalized(tapOffset)
                            if (norm != null) {
                                viewportState.centerOn(
                                    norm.x.coerceIn(0.0, 1.0),
                                    norm.y.coerceIn(0.0, 1.0)
                                )
                            }
                        }
                    }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val base = viewportState.basePageSizePx()
            if (base.width <= 0f || base.height <= 0f) return@Canvas

            val topLeft = viewportState.normalizedToScreen(0.0, 0.0)
            val drawnW = base.width * viewportState.zoom
            val drawnH = base.height * viewportState.zoom

            // Subtle drop shadow behind the PDF sheet
            drawRect(
                color = Color.Black.copy(alpha = 0.14f),
                topLeft = topLeft + Offset(4.dp.toPx(), 6.dp.toPx()),
                size = Size(drawnW, drawnH)
            )

            // Draw the base rendered PDF page
            drawImage(
                image = imageBitmap,
                dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()),
                dstSize = IntSize(drawnW.roundToInt().coerceAtLeast(1), drawnH.roundToInt().coerceAtLeast(1))
            )

            // Overlay the razor-sharp zoomed viewport tile when available
            if (renderedTile != null &&
                tileImageBitmap != null &&
                renderedTile.pageIndex == renderedPage.pageIndex &&
                viewportState.zoom >= 1.5f
            ) {
                val tileTL = viewportState.normalizedToScreen(renderedTile.normLeft, renderedTile.normTop)
                val tileBR = viewportState.normalizedToScreen(renderedTile.normRight, renderedTile.normBottom)
                val tileW = (tileBR.x - tileTL.x).roundToInt().coerceAtLeast(1)
                val tileH = (tileBR.y - tileTL.y).roundToInt().coerceAtLeast(1)
                drawImage(
                    image = tileImageBitmap,
                    dstOffset = IntOffset(tileTL.x.roundToInt(), tileTL.y.roundToInt()),
                    dstSize = IntSize(tileW, tileH)
                )
            }

            // Draw breadcrumb walking track
            if (showBreadcrumbTrack && breadcrumbTrack.size >= 2) {
                val trackPath = Path()
                breadcrumbTrack.forEachIndexed { idx, pt ->
                    val screenPt = viewportState.normalizedToScreen(pt.x, pt.y)
                    if (idx == 0) {
                        trackPath.moveTo(screenPt.x, screenPt.y)
                    } else {
                        trackPath.lineTo(screenPt.x, screenPt.y)
                    }
                }
                drawPath(
                    path = trackPath,
                    color = GpsBlue.copy(alpha = 0.72f),
                    style = Stroke(
                        width = 3.5.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            // Draw calibration anchor pins (#1, #2, ...)
            calibrationPoints.forEachIndexed { index, pt ->
                val pos = viewportState.normalizedToScreen(pt.normX, pt.normY)
                drawCalibrationPin(
                    center = pos,
                    number = index + 1,
                    labelPaint = labelPaint
                )
            }

            // Draw live GPS position overlay (oblique accuracy ellipse + heading cone + pulsing dot)
            if (userPosition != null) {
                val screenPos = viewportState.normalizedToScreen(userPosition.x, userPosition.y)
                val screenPxPerPdfPt = drawnW / renderedPage.pageWidthPts.toFloat().coerceAtLeast(1f)
                val maxHaloPx = min(size.width, size.height) * 0.45f
                val majorPx = ((userAccuracyEllipse?.majorRadiusPts ?: 0.0).toFloat() * screenPxPerPdfPt)
                    .coerceIn(0f, maxHaloPx)
                val minorPx = ((userAccuracyEllipse?.minorRadiusPts ?: 0.0).toFloat() * screenPxPerPdfPt)
                    .coerceIn(0f, maxHaloPx)
                val ellipseRot = userAccuracyEllipse?.rotationDegrees ?: 0f

                val inViewport = screenPos.x in 0f..size.width && screenPos.y in 0f..size.height
                if (inViewport) {
                    drawLiveGpsMarker(
                        center = screenPos,
                        accuracyMajorPx = majorPx,
                        accuracyMinorPx = minorPx,
                        accuracyRotationDeg = ellipseRot,
                        headingOnMapDegrees = userHeadingOnMapDegrees,
                        isWithinPdfBounds = userPosition.isWithinBounds
                    )
                } else {
                    drawOffScreenEdgePointer(target = screenPos)
                }
            }

            // Draw center crosshair reticle when picking a calibration point
            if (isPickingCalibrationPoint) {
                drawCalibrationCrosshair()
            }
        }
    }
}

private fun DrawScope.drawCalibrationPin(
    center: Offset,
    number: Int,
    labelPaint: Paint
) {
    val radius = 12.dp.toPx()

    // Outer white border + terracotta fill
    drawCircle(
        color = Color.Black.copy(alpha = 0.24f),
        radius = radius + 2.dp.toPx(),
        center = center + Offset(0f, 1.5.dp.toPx())
    )
    drawCircle(
        color = Color.White,
        radius = radius + 2.dp.toPx(),
        center = center
    )
    drawCircle(
        color = Terracotta,
        radius = radius,
        center = center
    )

    // Pin number text
    labelPaint.textSize = 11.5.dp.toPx()
    val textY = center.y - (labelPaint.descent() + labelPaint.ascent()) / 2f
    drawContext.canvas.nativeCanvas.drawText(
        number.toString(),
        center.x,
        textY,
        labelPaint
    )
}

private fun DrawScope.drawLiveGpsMarker(
    center: Offset,
    accuracyMajorPx: Float,
    accuracyMinorPx: Float,
    accuracyRotationDeg: Float,
    headingOnMapDegrees: Float?,
    isWithinPdfBounds: Boolean
) {
    val dotColor = if (isWithinPdfBounds) GpsBlue else Color(0xFFE68A00)

    // Translucent GPS accuracy ellipse (circle on top-down maps, foreshortened tilted ellipse on oblique maps)
    if (accuracyMajorPx > 12.dp.toPx() && accuracyMinorPx > 4.dp.toPx()) {
        val ovalTopLeft = Offset(center.x - accuracyMajorPx, center.y - accuracyMinorPx)
        val ovalSize = Size(accuracyMajorPx * 2f, accuracyMinorPx * 2f)
        rotate(degrees = accuracyRotationDeg, pivot = center) {
            drawOval(
                color = dotColor.copy(alpha = 0.14f),
                topLeft = ovalTopLeft,
                size = ovalSize
            )
            drawOval(
                color = dotColor.copy(alpha = 0.35f),
                topLeft = ovalTopLeft,
                size = ovalSize,
                style = Stroke(width = 1.2.dp.toPx())
            )
        }
    }

    // Directional heading cone (rotated clockwise from top-of-page)
    if (headingOnMapDegrees != null) {
        val coneRadius = 42.dp.toPx()
        rotate(degrees = headingOnMapDegrees, pivot = center) {
            drawArc(
                brush = Brush.radialGradient(
                    colors = listOf(
                        dotColor.copy(alpha = 0.45f),
                        dotColor.copy(alpha = 0.0f)
                    ),
                    center = center,
                    radius = coneRadius
                ),
                startAngle = -118f, // Centered on -90° (screen up) with 56° beam width
                sweepAngle = 56f,
                useCenter = true,
                topLeft = Offset(center.x - coneRadius, center.y - coneRadius),
                size = Size(coneRadius * 2f, coneRadius * 2f)
            )
        }
    }

    // Core blue GPS dot with crisp white halo
    val dotRadius = 8.dp.toPx()
    drawCircle(
        color = Color.Black.copy(alpha = 0.25f),
        radius = dotRadius + 3.5.dp.toPx(),
        center = center + Offset(0f, 1.5.dp.toPx())
    )
    drawCircle(
        color = Color.White,
        radius = dotRadius + 3.dp.toPx(),
        center = center
    )
    drawCircle(
        color = dotColor,
        radius = dotRadius,
        center = center
    )
}

private fun DrawScope.drawOffScreenEdgePointer(target: Offset) {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val margin = 32.dp.toPx()
    val dx = target.x - cx
    val dy = target.y - cy
    val angle = atan2(dy, dx)

    val halfW = (size.width / 2f - margin).coerceAtLeast(1f)
    val halfH = (size.height / 2f - margin).coerceAtLeast(1f)
    val scale = min(
        if (dx != 0f) halfW / kotlin.math.abs(dx) else Float.MAX_VALUE,
        if (dy != 0f) halfH / kotlin.math.abs(dy) else Float.MAX_VALUE
    )

    val edgePoint = Offset(cx + dx * scale, cy + dy * scale)
    val arrowSize = 14.dp.toPx()

    drawCircle(
        color = Color.White,
        radius = arrowSize,
        center = edgePoint
    )
    drawCircle(
        color = GpsBlue,
        radius = arrowSize - 2.dp.toPx(),
        center = edgePoint
    )

    // Small directional chevron pointing toward the user's off-screen location
    val tip = Offset(
        edgePoint.x + cos(angle) * (arrowSize - 5.dp.toPx()),
        edgePoint.y + sin(angle) * (arrowSize - 5.dp.toPx())
    )
    val left = Offset(
        edgePoint.x + cos(angle + 2.4f) * (arrowSize - 6.dp.toPx()),
        edgePoint.y + sin(angle + 2.4f) * (arrowSize - 6.dp.toPx())
    )
    val right = Offset(
        edgePoint.x + cos(angle - 2.4f) * (arrowSize - 6.dp.toPx()),
        edgePoint.y + sin(angle - 2.4f) * (arrowSize - 6.dp.toPx())
    )
    val chevron = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(left.x, left.y)
        lineTo(right.x, right.y)
        close()
    }
    drawPath(path = chevron, color = Color.White)
}

private fun DrawScope.drawCalibrationCrosshair() {
    val center = Offset(size.width / 2f, size.height / 2f)
    val outerR = 26.dp.toPx()
    val innerGap = 7.dp.toPx()
    val lineLen = 14.dp.toPx()

    // White outline for visibility on dark or light PDF areas
    drawCircle(
        color = Color.White.copy(alpha = 0.9f),
        radius = outerR,
        center = center,
        style = Stroke(width = 4.dp.toPx())
    )
    drawCircle(
        color = Terracotta,
        radius = outerR,
        center = center,
        style = Stroke(width = 2.dp.toPx())
    )

    val directions = listOf(
        Offset(1f, 0f),
        Offset(-1f, 0f),
        Offset(0f, 1f),
        Offset(0f, -1f)
    )
    directions.forEach { dir ->
        val start = center + dir * innerGap
        val end = center + dir * (outerR + lineLen)
        drawLine(
            color = Color.White.copy(alpha = 0.9f),
            start = start,
            end = end,
            strokeWidth = 4.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = Terracotta,
            start = start,
            end = end,
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }

    drawCircle(
        color = Terracotta,
        radius = 2.5.dp.toPx(),
        center = center
    )
}
