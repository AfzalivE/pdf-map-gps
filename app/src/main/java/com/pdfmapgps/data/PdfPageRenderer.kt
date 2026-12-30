package com.pdfmapgps.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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
 * Thread-safe helper for inspecting and rendering PDF pages into crisp white-backed Bitmaps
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
        maxDimensionPx: Int = 2400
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
                        // Fill white first since PDF backgrounds are typically transparent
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
}
