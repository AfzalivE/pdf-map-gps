package com.pdfmapgps.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.pdfmapgps.model.CalibrationPoint
import com.pdfmapgps.model.PageCalibration
import com.pdfmapgps.model.PdfMapDocument
import com.pdfmapgps.model.TransformMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Local persistent storage for imported PDF maps and their per-page calibration control points.
 * PDFs are copied into app-private storage so they remain reliably accessible offline.
 */
class MapRepository(private val context: Context) {

    private val mapsDir = File(context.filesDir, "maps").apply { mkdirs() }
    private val catalogFile = File(mapsDir, "catalog.json")
    private val mutex = Mutex()

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _maps = MutableStateFlow<List<PdfMapDocument>>(emptyList())
    val maps: StateFlow<List<PdfMapDocument>> = _maps.asStateFlow()

    suspend fun loadCatalog() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!catalogFile.exists()) {
                _maps.value = emptyList()
                return@withLock
            }
            val parsed = runCatching {
                json.decodeFromString<List<PdfMapDocument>>(catalogFile.readText())
            }.getOrDefault(emptyList())
            // Filter out any entries whose backing PDF file was removed
            val valid = parsed.filter { pdfFileFor(it.fileName).exists() }
                .sortedByDescending { it.createdAtMillis }
            _maps.value = valid
        }
    }

    fun pdfFileFor(fileName: String): File = File(mapsDir, fileName)

    fun pdfFileFor(map: PdfMapDocument): File = pdfFileFor(map.fileName)

    fun getMapById(id: String): PdfMapDocument? = _maps.value.firstOrNull { it.id == id }

    /**
     * Imports a user-selected PDF URI into private app storage and adds it to the catalog.
     */
    suspend fun importPdf(uri: Uri): Result<PdfMapDocument> = withContext(Dispatchers.IO) {
        runCatching {
            val id = UUID.randomUUID().toString()
            val fileName = "$id.pdf"
            val destFile = pdfFileFor(fileName)

            val displayName = resolveDisplayName(uri)
                ?.removeSuffix(".pdf")
                ?.removeSuffix(".PDF")
                ?.takeIf { it.isNotBlank() }
                ?: "PDF Map"

            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: error("Could not open selected PDF file")

            val pageCount = try {
                PdfPageRenderer.getPageCount(destFile)
            } catch (e: Exception) {
                destFile.delete()
                throw IllegalArgumentException("Selected file is not a valid PDF", e)
            }

            if (pageCount <= 0) {
                destFile.delete()
                error("PDF has no pages")
            }

            val doc = PdfMapDocument(
                id = id,
                name = displayName,
                fileName = fileName,
                pageCount = pageCount,
                lastOpenedPage = 0,
                createdAtMillis = System.currentTimeMillis()
            )

            mutateCatalog { current -> listOf(doc) + current }
            doc
        }
    }

    /**
     * Downloads a PDF directly from an HTTP(S) URL into app-private storage with streaming
     * progress reporting, redirect handling, and PDF validation.
     */
    suspend fun importPdfFromUrl(
        urlString: String,
        customName: String? = null,
        initialPoints: List<CalibrationPoint> = emptyList(),
        initialMode: TransformMode = TransformMode.SIMILARITY,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<PdfMapDocument> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedUrl = urlString.trim()
            require(
                trimmedUrl.startsWith("https://", ignoreCase = true) ||
                    trimmedUrl.startsWith("http://", ignoreCase = true)
            ) {
                "Please enter a valid http:// or https:// PDF URL"
            }

            val id = UUID.randomUUID().toString()
            val fileName = "$id.pdf"
            val destFile = pdfFileFor(fileName)

            try {
                var currentUrl = trimmedUrl
                var redirects = 0
                var connection: java.net.HttpURLConnection? = null

                while (redirects < 6) {
                    val conn = (java.net.URL(currentUrl).openConnection() as java.net.HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 25_000
                        readTimeout = 60_000
                        setRequestProperty("User-Agent", "Mozilla/5.0 (Android; PdfMapGps/1.0)")
                        setRequestProperty("Accept", "application/pdf,*/*")
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val location = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (location.isNullOrBlank()) error("Redirect without Location header")
                        currentUrl = java.net.URL(java.net.URL(currentUrl), location).toString()
                        redirects++
                        continue
                    }
                    if (code !in 200..299) {
                        conn.disconnect()
                        error("Server returned HTTP $code")
                    }
                    connection = conn
                    break
                }

                val activeConn = connection ?: error("Too many redirects while downloading PDF")
                try {
                    val totalBytes = activeConn.contentLengthLong
                    var bytesRead = 0L
                    var headerChecked = false

                    activeConn.inputStream.use { input ->
                        destFile.outputStream().use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                if (!headerChecked) {
                                    headerChecked = true
                                    val prefix = String(buffer, 0, minOf(read, 16), Charsets.US_ASCII)
                                    if (!prefix.contains("%PDF-")) {
                                        error("Downloaded URL is not a PDF file")
                                    }
                                }
                                output.write(buffer, 0, read)
                                bytesRead += read
                                onProgress(bytesRead, totalBytes)
                            }
                        }
                    }
                } finally {
                    activeConn.disconnect()
                }

                val pageCount = try {
                    PdfPageRenderer.getPageCount(destFile)
                } catch (e: Exception) {
                    throw IllegalArgumentException("Downloaded file could not be opened as a PDF", e)
                }

                if (pageCount <= 0) error("Downloaded PDF has no pages")

                val derivedName = customName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: Uri.parse(trimmedUrl).lastPathSegment
                        ?.substringAfterLast('/')
                        ?.removeSuffix(".pdf")
                        ?.removeSuffix(".PDF")
                        ?.replace('_', ' ')
                        ?.replace('-', ' ')
                        ?.takeIf { it.isNotBlank() }
                    ?: "Downloaded PDF Map"

                val initialCal = if (initialPoints.isNotEmpty()) {
                    mapOf(
                        0 to PageCalibration(
                            pageIndex = 0,
                            points = initialPoints,
                            transformMode = initialMode
                        )
                    )
                } else {
                    emptyMap()
                }

                val doc = PdfMapDocument(
                    id = id,
                    name = derivedName,
                    fileName = fileName,
                    pageCount = pageCount,
                    lastOpenedPage = 0,
                    createdAtMillis = System.currentTimeMillis(),
                    pageCalibrations = initialCal
                )

                mutateCatalog { current -> listOf(doc) + current }
                doc
            } catch (e: Exception) {
                destFile.delete()
                throw e
            }
        }
    }

    /**
     * Generates and adds the built-in Cedar Creek Park sample PDF map.
     */
    suspend fun createSampleMap(): Result<PdfMapDocument> = withContext(Dispatchers.IO) {
        runCatching {
            val id = UUID.randomUUID().toString()
            val fileName = "$id.pdf"
            val destFile = pdfFileFor(fileName)

            SampleMapGenerator.generateSampleParkPdf(destFile)
            val pageCount = PdfPageRenderer.getPageCount(destFile)

            val doc = PdfMapDocument(
                id = id,
                name = "Cedar Creek Park (Sample)",
                fileName = fileName,
                pageCount = pageCount,
                lastOpenedPage = 0,
                createdAtMillis = System.currentTimeMillis()
            )

            mutateCatalog { current -> listOf(doc) + current }
            doc
        }
    }

    suspend fun addCalibrationPoint(
        mapId: String,
        pageIndex: Int,
        point: CalibrationPoint
    ) = updatePageCalibration(mapId, pageIndex) { existing ->
        existing.copy(points = existing.points + point)
    }

    suspend fun removeCalibrationPoint(
        mapId: String,
        pageIndex: Int,
        pointId: String
    ) = updatePageCalibration(mapId, pageIndex) { existing ->
        existing.copy(points = existing.points.filterNot { it.id == pointId })
    }

    suspend fun clearCalibrationPoints(
        mapId: String,
        pageIndex: Int
    ) = updatePageCalibration(mapId, pageIndex) { existing ->
        existing.copy(points = emptyList())
    }

    suspend fun setTransformMode(
        mapId: String,
        pageIndex: Int,
        mode: TransformMode
    ) = updatePageCalibration(mapId, pageIndex) { existing ->
        existing.copy(transformMode = mode)
    }

    suspend fun setLastOpenedPage(mapId: String, pageIndex: Int) {
        mutateCatalog { list ->
            list.map { doc ->
                if (doc.id == mapId) doc.copy(lastOpenedPage = pageIndex) else doc
            }
        }
    }

    suspend fun renameMap(mapId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        mutateCatalog { list ->
            list.map { doc ->
                if (doc.id == mapId) doc.copy(name = trimmed) else doc
            }
        }
    }

    suspend fun deleteMap(mapId: String) = withContext(Dispatchers.IO) {
        var fileToDelete: File? = null
        mutateCatalog { list ->
            val target = list.firstOrNull { it.id == mapId }
            if (target != null) {
                fileToDelete = pdfFileFor(target)
            }
            list.filterNot { it.id == mapId }
        }
        fileToDelete?.delete()
    }

    private suspend fun updatePageCalibration(
        mapId: String,
        pageIndex: Int,
        transform: (PageCalibration) -> PageCalibration
    ) {
        mutateCatalog { list ->
            list.map { doc ->
                if (doc.id != mapId) {
                    doc
                } else {
                    val currentCal = doc.calibrationForPage(pageIndex)
                    val updatedCal = transform(currentCal)
                    val newMap = doc.pageCalibrations.toMutableMap().apply {
                        put(pageIndex, updatedCal)
                    }
                    doc.copy(pageCalibrations = newMap)
                }
            }
        }
    }

    private suspend fun mutateCatalog(
        transform: (List<PdfMapDocument>) -> List<PdfMapDocument>
    ) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val updated = transform(_maps.value)
            val tmpFile = File(mapsDir, "catalog.json.tmp")
            tmpFile.writeText(json.encodeToString(updated))
            if (!tmpFile.renameTo(catalogFile)) {
                catalogFile.writeText(json.encodeToString(updated))
                tmpFile.delete()
            }
            _maps.value = updated
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        val cursor = context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )
        cursor?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return it.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
