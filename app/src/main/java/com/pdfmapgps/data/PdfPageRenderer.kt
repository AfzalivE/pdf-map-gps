package com.pdfmapgps.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

data class RenderedPdfPage(
    val bitmap: Bitmap,
    val pageIndex: Int,
    val pageCount: Int,
    val pageWidthPts: Int,
    val pageHeightPts: Int
)

/**
 * High-resolution zoomed viewport tile covering normalized PDF region [normLeft..normRight, normTop..normBottom].
 */
data class RenderedPdfTile(
    val bitmap: Bitmap,
    val pageIndex: Int,
    val normLeft: Double,
    val normTop: Double,
    val normRight: Double,
    val normBottom: Double
)

/**
 * Thread-safe helper for inspecting and rendering PDF pages and high-res zoomed viewport tiles
 * using Android's native PdfRenderer.
 */
object PdfPageRenderer {
    private val renderMutex = Mutex()

    suspend fun getPageCount(pdfFile: File): Int = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    renderer.pageCount
                }
            }
        }
    }

    suspend fun renderPage(
        pdfFile: File,
        pageIndex: Int,
        maxDimensionPx: Int = 2200
    ): RenderedPdfPage = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount
                    val safeIndex = pageIndex.coerceIn(0, (count - 1).coerceAtLeast(0))
                    renderer.openPage(safeIndex).use { page ->
                        val widthPts = page.width.coerceAtLeast(1)
                        val heightPts = page.height.coerceAtLeast(1)

                        val longestEdge = max(widthPts, heightPts).toFloat()
                        val scale = (maxDimensionPx / longestEdge).coerceIn(0.5f, 4.0f)

                        val bmpWidth = (widthPts * scale).roundToInt().coerceAtLeast(1)
                        val bmpHeight = (heightPts * scale).roundToInt().coerceAtLeast(1)

                        val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)

                        page.render(
                            bitmap,
                            null,
                            null,
                            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                        )

                        RenderedPdfPage(
                            bitmap = bitmap,
                            pageIndex = safeIndex,
                            pageCount = count,
                            pageWidthPts = widthPts,
                            pageHeightPts = heightPts
                        )
                    }
                }
            }
        }
    }

    /**
     * Renders a crisp, memory-safe high-resolution tile for a zoomed-in sub-region of a PDF page.
     * Enables full native 300-DPI clarity on large illustrated/topographic PDFs (like 26 MB maps)
     * without allocating giant full-page bitmaps.
     */
    suspend fun renderViewportTile(
        pdfFile: File,
        pageIndex: Int,
        normLeft: Double,
        normTop: Double,
        normRight: Double,
        normBottom: Double,
        maxTileDimPx: Int = 1800
    ): RenderedPdfTile? = withContext(Dispatchers.IO) {
        val left = normLeft.coerceIn(0.0, 1.0)
        val top = normTop.coerceIn(0.0, 1.0)
        val right = normRight.coerceIn(0.0, 1.0)
        val bottom = normBottom.coerceIn(0.0, 1.0)
        val spanX = right - left
        val spanY = bottom - top
        if (spanX < 0.01 || spanY < 0.01) return@withContext null

        renderMutex.withLock {
            ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val safeIndex = pageIndex.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
                    renderer.openPage(safeIndex).use { page ->
                        val pageW = page.width.toFloat().coerceAtLeast(1f)
                        val pageH = page.height.toFloat().coerceAtLeast(1f)

                        val regionPtsW = (spanX * pageW).toFloat()
                        val regionPtsH = (spanY * pageH).toFloat()

                        val longestRegionPts = max(regionPtsW, regionPtsH).coerceAtLeast(1f)
                        // Cap max upscale factor at 10x PDF points (720 DPI) for speed & clarity
                        val scale = (maxTileDimPx / longestRegionPts).coerceIn(1f, 10f)

                        val tileW = (regionPtsW * scale).roundToInt().coerceIn(1, maxTileDimPx)
                        val tileH = (regionPtsH * scale).roundToInt().coerceIn(1, maxTileDimPx)

                        val bitmap = Bitmap.createBitmap(tileW, tileH, Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)

                        val matrix = Matrix().apply {
                            postTranslate(-(left * pageW).toFloat(), -(top * pageH).toFloat())
                            postScale(scale, scale)
                        }

                        page.render(
                            bitmap,
                            null,
                            matrix,
                            PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
                        )

                        RenderedPdfTile(
                            bitmap = bitmap,
                            pageIndex = safeIndex,
                            normLeft = left,
                            normTop = top,
                            normRight = right,
                            normBottom = bottom
                        )
                    }
                }
            }
        }
    }
}
