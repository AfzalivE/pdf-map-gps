package com.pdfmapgps

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pdfmapgps.ui.library.LibraryScreen
import com.pdfmapgps.ui.library.LibraryViewModel
import com.pdfmapgps.ui.map.MapScreen
import com.pdfmapgps.ui.map.MapViewModel
import com.pdfmapgps.ui.theme.PdfMapGpsTheme

class MainActivity : ComponentActivity() {

    private var pendingIncomingPdfUri by mutableStateOf<Uri?>(null)
    private var pendingIncomingPdfUrl by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        capturePdfIntent(intent)

        val app = application as PdfMapGpsApp

        setContent {
            PdfMapGpsTheme {
                var activeMapId by remember { mutableStateOf<String?>(null) }

                val libraryViewModel: LibraryViewModel = viewModel(
                    factory = LibraryViewModel.factory(app.mapRepository)
                )

                val pdfPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        libraryViewModel.importPdf(uri) { doc ->
                            activeMapId = doc.id
                        }
                    }
                }

                // Automatically import PDFs opened via "Open with -> PDF Map GPS"
                LaunchedEffect(pendingIncomingPdfUri) {
                    val uri = pendingIncomingPdfUri ?: return@LaunchedEffect
                    pendingIncomingPdfUri = null
                    libraryViewModel.importPdf(uri) { doc ->
                        activeMapId = doc.id
                    }
                }

                // Automatically download PDF URLs shared via "Share -> PDF Map GPS"
                LaunchedEffect(pendingIncomingPdfUrl) {
                    val url = pendingIncomingPdfUrl ?: return@LaunchedEffect
                    pendingIncomingPdfUrl = null
                    activeMapId = null
                    libraryViewModel.importPdfFromUrl(url, useStarterCalibrationIfAvailable = true) { doc ->
                        activeMapId = doc.id
                    }
                }

                val openedId = activeMapId
                if (openedId == null) {
                    LibraryScreen(
                        viewModel = libraryViewModel,
                        onRequestImportPdf = {
                            pdfPickerLauncher.launch(arrayOf("application/pdf"))
                        },
                        onOpenMap = { mapId ->
                            activeMapId = mapId
                        }
                    )
                } else {
                    BackHandler { activeMapId = null }
                    val mapViewModel: MapViewModel = viewModel(
                        key = "map_$openedId",
                        factory = MapViewModel.factory(
                            mapId = openedId,
                            repository = app.mapRepository,
                            locationTracker = app.locationTracker,
                            compassTracker = app.compassTracker
                        )
                    )
                    MapScreen(
                        viewModel = mapViewModel,
                        onBack = { activeMapId = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        capturePdfIntent(intent)
    }

    private fun capturePdfIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_VIEW -> {
                intent.data?.let { uri ->
                    val scheme = uri.scheme?.lowercase()
                    if (scheme == "http" || scheme == "https") {
                        pendingIncomingPdfUrl = uri.toString()
                    } else {
                        pendingIncomingPdfUri = uri
                    }
                }
            }
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!sharedText.isNullOrBlank()) {
                    val match = Regex("""https?://\S+""").find(sharedText)
                    if (match != null) {
                        pendingIncomingPdfUrl = match.value.trimEnd('.', ',', ')', ']')
                    }
                }
            }
        }
    }
}
