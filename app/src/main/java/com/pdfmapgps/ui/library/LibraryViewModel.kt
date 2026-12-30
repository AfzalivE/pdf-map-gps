package com.pdfmapgps.ui.library

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pdfmapgps.data.MapRepository
import com.pdfmapgps.data.PdfPageRenderer
import com.pdfmapgps.data.RegaleiraPreset
import com.pdfmapgps.model.PdfMapDocument
import com.pdfmapgps.model.TransformMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

data class LibraryUiState(
    val maps: List<PdfMapDocument> = emptyList(),
    val thumbnails: Map<String, Bitmap> = emptyMap(),
    val isBusy: Boolean = false,
    val downloadStatus: String? = null,
    val downloadProgress: Float? = null,
    val message: String? = null
)

class LibraryViewModel(
    private val repository: MapRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.loadCatalog()
        }
        viewModelScope.launch {
            repository.maps.collect { docs ->
                _uiState.update { it.copy(maps = docs) }
                docs.forEach { doc ->
                    if (!_uiState.value.thumbnails.containsKey(doc.id)) {
                        loadThumbnail(doc)
                    }
                }
            }
        }
    }

    private fun loadThumbnail(doc: PdfMapDocument) {
        viewModelScope.launch {
            runCatching {
                val file = repository.pdfFileFor(doc)
                if (file.exists()) {
                    val rendered = PdfPageRenderer.renderPage(
                        pdfFile = file,
                        pageIndex = doc.lastOpenedPage.coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0)),
                        maxDimensionPx = 420
                    )
                    _uiState.update { state ->
                        state.copy(thumbnails = state.thumbnails + (doc.id to rendered.bitmap))
                    }
                }
            }
        }
    }

    fun importPdf(uri: Uri, onImported: (PdfMapDocument) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, downloadStatus = "Importing PDF…", downloadProgress = null, message = null) }
            val result = repository.importPdf(uri)
            _uiState.update { it.copy(isBusy = false, downloadStatus = null, downloadProgress = null) }
            result.onSuccess { doc ->
                onImported(doc)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(message = err.message ?: "Failed to import PDF")
                }
            }
        }
    }

    fun importPdfFromUrl(
        url: String,
        useStarterCalibrationIfAvailable: Boolean = true,
        onImported: (PdfMapDocument) -> Unit
    ) {
        viewModelScope.launch {
            val isRegaleira = RegaleiraPreset.matchesUrl(url)
            val customName = if (isRegaleira) RegaleiraPreset.NAME else null
            val starterPoints = if (isRegaleira && useStarterCalibrationIfAvailable) {
                RegaleiraPreset.starterCalibrationPoints()
            } else {
                emptyList()
            }
            val starterMode = if (isRegaleira && useStarterCalibrationIfAvailable) {
                RegaleiraPreset.RECOMMENDED_MODE
            } else {
                TransformMode.SIMILARITY
            }

            _uiState.update {
                it.copy(
                    isBusy = true,
                    downloadStatus = "Connecting…",
                    downloadProgress = null,
                    message = null
                )
            }

            var lastUpdateMs = 0L
            val result = repository.importPdfFromUrl(
                urlString = url,
                customName = customName,
                initialPoints = starterPoints,
                initialMode = starterMode,
                onProgress = { bytesRead, totalBytes ->
                    val now = System.currentTimeMillis()
                    if (now - lastUpdateMs >= 120L || (totalBytes > 0 && bytesRead >= totalBytes)) {
                        lastUpdateMs = now
                        val readMb = bytesRead / (1024.0 * 1024.0)
                        val status = if (totalBytes > 0) {
                            val totalMb = totalBytes / (1024.0 * 1024.0)
                            String.format(Locale.US, "Downloading PDF… %.1f / %.1f MB", readMb, totalMb)
                        } else {
                            String.format(Locale.US, "Downloading PDF… %.1f MB", readMb)
                        }
                        val progress = if (totalBytes > 0) {
                            (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else {
                            null
                        }
                        _uiState.update {
                            it.copy(downloadStatus = status, downloadProgress = progress)
                        }
                    }
                }
            )

            _uiState.update {
                it.copy(isBusy = false, downloadStatus = null, downloadProgress = null)
            }

            result.onSuccess { doc ->
                onImported(doc)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(message = err.message ?: "Failed to download PDF from URL")
                }
            }
        }
    }

    fun createSampleMap(onCreated: (PdfMapDocument) -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, downloadStatus = "Creating sample map…", downloadProgress = null, message = null) }
            val result = repository.createSampleMap()
            _uiState.update { it.copy(isBusy = false, downloadStatus = null, downloadProgress = null) }
            result.onSuccess { doc ->
                onCreated(doc)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(message = err.message ?: "Failed to create sample map")
                }
            }
        }
    }

    fun renameMap(mapId: String, newName: String) {
        viewModelScope.launch {
            repository.renameMap(mapId, newName)
        }
    }

    fun deleteMap(mapId: String) {
        viewModelScope.launch {
            repository.deleteMap(mapId)
            _uiState.update { state ->
                state.copy(thumbnails = state.thumbnails - mapId)
            }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    companion object {
        fun factory(repository: MapRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return LibraryViewModel(repository) as T
                }
            }
    }
}
