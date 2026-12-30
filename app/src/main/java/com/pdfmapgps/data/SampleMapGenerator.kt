package com.pdfmapgps.data

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream

/**
 * Generates a crisp vector sample trail map PDF on-device so users can immediately try
 * pan/zoom, multi-point "I am here" calibration, and simulated GPS walking.
 */
object SampleMapGenerator {

    // Reference geographic bounds for the demo walk simulator on the sample map
    // (roughly a 400m x 520m park area)
    const val DEMO_ORIGIN_LAT = 49.3017
    const val DEMO_ORIGIN_LON = -123.1417

    fun generateSampleParkPdf(outputFile: File) {
        val pageWidth = 612  // 8.5 in at 72 dpi
        val pageHeight = 792 // 11 in at 72 dpi

        val document = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, 1).create()
        val page = document.startPage(pageInfo)
        drawParkMap(page.canvas, pageWidth.toFloat(), pageHeight.toFloat())
        document.finishPage(page)

        outputFile.parentFile?.mkdirs()
        FileOutputStream(outputFile).use { fos ->
            document.writeTo(fos)
        }
        document.close()
    }

    fun renderSampleBitmap(widthPx: Int = 1224, heightPx: Int = 1584): android.graphics.Bitmap {
        val bmp = android.graphics.Bitmap.createBitmap(
            widthPx,
            heightPx,
            android.graphics.Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bmp)
        canvas.scale(widthPx / 612f, heightPx / 792f)
        drawParkMap(canvas, 612f, 792f)
        return bmp
    }

    private fun drawParkMap(canvas: Canvas, w: Float, h: Float) {
        // Warm topographic paper background
        canvas.drawColor(Color.parseColor("#F7F5EC"))

        // Subtle coordinate grid
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E3DFCE")
            strokeWidth = 0.8f
        }
        var x = 48f
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridPaint)
            x += 48f
        }
        var y = 48f
        while (y < h) {
            canvas.drawLine(0f, y, w, y, gridPaint)
            y += 48f
        }

        // Park forest boundary
        val forestPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DDEBD2")
            style = Paint.Style.FILL
        }
        val forestPath = Path().apply {
            moveTo(65f, 115f)
            cubicTo(190f, 70f, 440f, 80f, 545f, 140f)
            cubicTo(575f, 290f, 565f, 540f, 520f, 675f)
            cubicTo(395f, 725f, 175f, 710f, 80f, 650f)
            cubicTo(45f, 490f, 40f, 260f, 65f, 115f)
            close()
        }
        canvas.drawPath(forestPath, forestPaint)

        // Elevated ridge contour rings
        val contourPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C2D6B5")
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
        }
        canvas.drawOval(RectF(270f, 145f, 495f, 330f), contourPaint)
        canvas.drawOval(RectF(315f, 178f, 455f, 295f), contourPaint)
        canvas.drawOval(RectF(355f, 205f, 420f, 265f), contourPaint)

        // Meadow clearing
        val meadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EAF2C9")
            style = Paint.Style.FILL
        }
        canvas.drawOval(RectF(110f, 355f, 285f, 505f), meadowPaint)

        // Winding creek
        val creekPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#7AB8D6")
            style = Paint.Style.STROKE
            strokeWidth = 14f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val creekPath = Path().apply {
            moveTo(560f, 360f)
            cubicTo(460f, 380f, 390f, 450f, 315f, 470f)
            cubicTo(220f, 495f, 180f, 575f, 60f, 605f)
        }
        canvas.drawPath(creekPath, creekPaint)

        val creekHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A7D5EA")
            style = Paint.Style.STROKE
            strokeWidth = 4f
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawPath(creekPath, creekHighlight)

        // Main loop trail (dashed terracotta)
        val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C85A32")
            style = Paint.Style.STROKE
            strokeWidth = 3.6f
            pathEffect = DashPathEffect(floatArrayOf(10f, 6f), 0f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val loopPath = Path().apply {
            moveTo(155f, 635f) // Trailhead South
            cubicTo(120f, 535f, 135f, 420f, 195f, 330f) // West Meadow
            cubicTo(255f, 240f, 325f, 180f, 390f, 225f) // Ridge Lookout
            cubicTo(475f, 285f, 475f, 425f, 395f, 465f) // Creek Bridge
            cubicTo(325f, 505f, 275f, 610f, 155f, 635f) // Back to Trailhead
            close()
        }
        canvas.drawPath(loopPath, trailPaint)

        // Parking Lot box near Trailhead
        val parkingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#9DA8AE")
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(RectF(110f, 650f, 200f, 692f), 8f, 8f, parkingPaint)

        // Landmarks
        drawLandmark(canvas, 155f, 635f, "Trailhead & Parking", "#1E5F74")
        drawLandmark(canvas, 195f, 395f, "Sunlit Meadow", "#386641")
        drawLandmark(canvas, 390f, 225f, "Eagle Lookout (245m)", "#9B2226")
        drawLandmark(canvas, 395f, 465f, "Cedar Footbridge", "#0A9396")
        drawLandmark(canvas, 280f, 570f, "Picnic Shelter", "#BC6C25")

        // Header banner
        val headerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#183A37")
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(RectF(36f, 28f, w - 36f, 84f), 10f, 10f, headerBg)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C7E1D8")
            textSize = 10.5f
        }
        canvas.drawText("CEDAR CREEK PARK — TRAIL MAP", 56f, 55f, titlePaint)
        canvas.drawText(
            "Sample 2D PDF Map  •  Tap 'I am here' at 2+ landmarks to calibrate GPS",
            56f,
            72f,
            subtitlePaint
        )

        // Compass Rose (North Up)
        drawCompassRose(canvas, w - 82f, 140f)

        // Scale bar at bottom right
        drawScaleBar(canvas, w - 185f, h - 62f)
    }

    private fun drawLandmark(canvas: Canvas, cx: Float, cy: Float, label: String, colorHex: String) {
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(colorHex)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, 8f, ringPaint)
        canvas.drawCircle(cx, cy, 5.5f, dotPaint)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2933")
            textSize = 11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val textBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E6FFFFFF")
            style = Paint.Style.FILL
        }
        val tw = labelPaint.measureText(label)
        val rect = RectF(cx + 11f, cy - 10f, cx + 21f + tw, cy + 7f)
        canvas.drawRoundRect(rect, 4f, 4f, textBg)
        canvas.drawText(label, cx + 16f, cy + 2f, labelPaint)
    }

    private fun drawCompassRose(canvas: Canvas, cx: Float, cy: Float) {
        val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F0FFFFFF")
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#183A37")
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        canvas.drawCircle(cx, cy, 24f, circlePaint)
        canvas.drawCircle(cx, cy, 24f, borderPaint)

        val northArrow = Path().apply {
            moveTo(cx, cy - 18f)
            lineTo(cx - 5.5f, cy)
            lineTo(cx + 5.5f, cy)
            close()
        }
        val northPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C85A32")
            style = Paint.Style.FILL
        }
        canvas.drawPath(northArrow, northPaint)

        val southArrow = Path().apply {
            moveTo(cx, cy + 18f)
            lineTo(cx - 5.5f, cy)
            lineTo(cx + 5.5f, cy)
            close()
        }
        val southPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            style = Paint.Style.FILL
        }
        canvas.drawPath(southArrow, southPaint)

        val nText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#183A37")
            textSize = 10f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("N", cx, cy - 28f, nText)
    }

    private fun drawScaleBar(canvas: Canvas, x: Float, y: Float) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E6FFFFFF")
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(RectF(x - 10f, y - 16f, x + 135f, y + 18f), 6f, 6f, bg)

        val barDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2933")
            style = Paint.Style.FILL
        }
        val barLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2933")
            style = Paint.Style.STROKE
            strokeWidth = 1f
        }
        canvas.drawRect(x, y, x + 60f, y + 7f, barDark)
        canvas.drawRect(x + 60f, y, x + 120f, y + 7f, barLight)
        canvas.drawRect(x, y, x + 120f, y + 7f, stroke)

        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1F2933")
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("0", x - 2f, y - 4f, text)
        canvas.drawText("50m", x + 50f, y - 4f, text)
        canvas.drawText("100m", x + 106f, y - 4f, text)
    }
}
