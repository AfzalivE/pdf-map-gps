package com.pdfmapgps.ui.map

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pdfmapgps.geo.CalibrationResult
import com.pdfmapgps.model.TransformMode
import com.pdfmapgps.ui.theme.ForestGreen
import com.pdfmapgps.ui.theme.GpsBlue
import com.pdfmapgps.ui.theme.Terracotta
import com.pdfmapgps.ui.theme.WarningAmber
import java.util.Locale

@Composable
fun MapScreen(
    viewModel: MapViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        viewModel.onLocationPermissionChanged(granted)
    }

    // Check & request location permission on entry
    LaunchedEffect(Unit) {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (fine || coarse) {
            viewModel.onLocationPermissionChanged(true)
        } else {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    MapScreenContent(
        state = state,
        onBack = onBack,
        onRequestPermission = {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        },
        onSelectPage = viewModel::selectPage,
        onToggleSimulatedGps = viewModel::toggleSimulatedGps,
        onToggleBreadcrumbTrack = viewModel::toggleBreadcrumbTrack,
        onClearBreadcrumbTrack = viewModel::clearBreadcrumbTrack,
        onStartPickingCalibrationPoint = viewModel::startPickingCalibrationPoint,
        onCancelPickingCalibrationPoint = viewModel::cancelPickingCalibrationPoint,
        onConfirmCalibrationPoint = { nx, ny -> viewModel.confirmCalibrationPoint(nx, ny) },
        onDeleteCalibrationPoint = viewModel::deleteCalibrationPoint,
        onClearCalibrationPoints = viewModel::clearCalibrationPoints,
        onSelectTransformMode = viewModel::setTransformMode,
        onToggleFollowGps = viewModel::toggleFollowGps,
        onDisableFollowGps = viewModel::disableFollowGps,
        onSetCalibrationSheetVisible = viewModel::setCalibrationSheetVisible,
        onClearSnackbar = viewModel::clearSnackbar,
        onRequestViewportTile = viewModel::requestViewportTile,
        onClearViewportTile = viewModel::clearViewportTile
    )
}

@Composable
fun MapScreenContent(
    state: MapUiState,
    onBack: () -> Unit = {},
    onRequestPermission: () -> Unit = {},
    onSelectPage: (Int) -> Unit = {},
    onToggleSimulatedGps: () -> Unit = {},
    onToggleBreadcrumbTrack: () -> Unit = {},
    onClearBreadcrumbTrack: () -> Unit = {},
    onStartPickingCalibrationPoint: () -> Unit = {},
    onCancelPickingCalibrationPoint: () -> Unit = {},
    onConfirmCalibrationPoint: (Double, Double) -> Unit = { _, _ -> },
    onDeleteCalibrationPoint: (String) -> Unit = {},
    onClearCalibrationPoints: () -> Unit = {},
    onSelectTransformMode: (TransformMode) -> Unit = {},
    onToggleFollowGps: () -> Unit = {},
    onDisableFollowGps: () -> Unit = {},
    onSetCalibrationSheetVisible: (Boolean) -> Unit = {},
    onClearSnackbar: () -> Unit = {},
    onRequestViewportTile: ((Double, Double, Double, Double) -> Unit)? = null,
    onClearViewportTile: (() -> Unit)? = null,
    viewportState: PdfViewportState = rememberPdfViewportState()
) {
    val snackbarHostState = remember { SnackbarHostState() }

    var menuExpanded by remember { mutableStateOf(false) }
    var pageMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        onClearSnackbar()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Main PDF canvas or loading/error state
        when {
            state.renderedPage != null -> {
                PdfMapCanvas(
                    renderedPage = state.renderedPage,
                    viewportState = viewportState,
                    calibrationPoints = state.calibrationPoints,
                    userPosition = state.userMapPosition,
                    userAccuracyEllipse = state.userAccuracyEllipse,
                    userHeadingOnMapDegrees = state.userHeadingOnMapDegrees,
                    breadcrumbTrack = state.breadcrumbTrack,
                    showBreadcrumbTrack = state.showBreadcrumbTrack,
                    isPickingCalibrationPoint = state.isPickingCalibrationPoint,
                    isFollowingGps = state.isFollowingGps,
                    onUserPanInteraction = onDisableFollowGps,
                    renderedTile = state.renderedTile,
                    onRequestViewportTile = onRequestViewportTile,
                    onClearViewportTile = onClearViewportTile,
                    modifier = Modifier.fillMaxSize()
                )
            }
            state.isLoadingPage -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
            else -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = state.errorMessage ?: "Unable to open PDF",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        // Top Floating App Bar + Calibration Guidance Banner
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                shadowElevation = 4.dp,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSetCalibrationSheetVisible(true) }
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = state.document?.name ?: "PDF Map",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        CalibrationSubtitleRow(
                            calibrationResult = state.calibrationResult,
                            isSimulated = state.isSimulatedGps
                        )
                    }

                    // Page switcher chip for multi-page PDFs
                    val pageCount = state.document?.pageCount ?: 1
                    if (pageCount > 1) {
                        Box {
                            FilledTonalIconButton(onClick = { pageMenuExpanded = true }) {
                                Icon(Icons.Default.Layers, contentDescription = "Switch PDF page")
                            }
                            DropdownMenu(
                                expanded = pageMenuExpanded,
                                onDismissRequest = { pageMenuExpanded = false }
                            ) {
                                for (p in 0 until pageCount) {
                                    DropdownMenuItem(
                                        text = {
                                            val pts = state.document?.calibrationForPage(p)?.points?.size ?: 0
                                            val suffix = if (pts > 0) " ($pts pts)" else ""
                                            Text("Page ${p + 1}$suffix")
                                        },
                                        onClick = {
                                            pageMenuExpanded = false
                                            onSelectPage(p)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    IconButton(onClick = { onSetCalibrationSheetVisible(true) }) {
                        Icon(Icons.Default.Tune, contentDescription = "Calibration points")
                    }

                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Options")
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (state.isSimulatedGps) "Stop Demo Walk GPS"
                                        else "Demo Walk GPS (Test Mode)"
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Filled.DirectionsWalk, contentDescription = null)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onToggleSimulatedGps()
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (state.showBreadcrumbTrack) "Hide Breadcrumb Trail"
                                        else "Show Breadcrumb Trail"
                                    )
                                },
                                leadingIcon = {
                                    Icon(Icons.Default.Route, contentDescription = null)
                                },
                                onClick = {
                                    menuExpanded = false
                                    onToggleBreadcrumbTrack()
                                }
                            )
                            if (state.breadcrumbTrack.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("Clear Breadcrumb Trail") },
                                    leadingIcon = {
                                        Icon(Icons.Default.Close, contentDescription = null)
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onClearBreadcrumbTrack()
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Contextual status / guidance pill
            StatusGuidanceBanner(
                state = state,
                onRequestPermission = onRequestPermission,
                onEnableDemoWalk = onToggleSimulatedGps
            )
        }

        // Right-side floating controls (North Compass, Reset Fit, Follow GPS)
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val solvedTransform = (state.calibrationResult as? CalibrationResult.Solved)?.transform
            if (solvedTransform != null) {
                Surface(
                    shape = CircleShape,
                    shadowElevation = 4.dp,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Navigation,
                            contentDescription = "Map North direction",
                            tint = Terracotta,
                            modifier = Modifier
                                .size(22.dp)
                                .rotate(solvedTransform.northRotationDegrees.toFloat())
                        )
                    }
                }
            }

            SmallFloatingActionButton(
                onClick = {
                    onDisableFollowGps()
                    viewportState.resetFit()
                },
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Icon(Icons.Default.CenterFocusStrong, contentDescription = "Fit map to screen")
            }

            FloatingActionButton(
                onClick = {
                    val pos = state.userMapPosition
                    if (!state.isFollowingGps && pos != null && pos.isWithinBounds) {
                        viewportState.centerOn(pos.x, pos.y, minZoom = 2.0f)
                    }
                    onToggleFollowGps()
                },
                containerColor = if (state.isFollowingGps) GpsBlue else MaterialTheme.colorScheme.surface,
                contentColor = if (state.isFollowingGps) Color.White else MaterialTheme.colorScheme.onSurface
            ) {
                Icon(
                    imageVector = if (state.isFollowingGps) Icons.Default.GpsFixed else Icons.Default.MyLocation,
                    contentDescription = "Follow GPS"
                )
            }
        }

        // Bottom Calibration CTA / Pick Mode Bar + Snackbar
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SnackbarHost(hostState = snackbarHostState)

            AnimatedVisibility(visible = state.isPickingCalibrationPoint) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    shadowElevation = 6.dp,
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Pan, zoom, or tap to align the crosshair with where you are standing",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        val fix = state.currentGps
                        Text(
                            text = if (fix != null) {
                                val src = if (fix.isSimulated) "Demo GPS" else "GPS"
                                String.format(
                                    Locale.US,
                                    "$src ±%.1f m  •  %.5f, %.5f",
                                    fix.accuracyMeters,
                                    fix.latitude,
                                    fix.longitude
                                )
                            } else {
                                "Acquiring GPS signal..."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (fix != null) ForestGreen else WarningAmber
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onCancelPickingCalibrationPoint,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Cancel")
                            }
                            Button(
                                onClick = {
                                    val target = viewportState.crosshairNormalizedPoint()
                                    if (target != null) {
                                        onConfirmCalibrationPoint(target.x, target.y)
                                    }
                                },
                                enabled = state.currentGps != null,
                                colors = ButtonDefaults.buttonColors(containerColor = Terracotta),
                                modifier = Modifier.weight(1.4f)
                            ) {
                                Icon(Icons.Default.Check, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Set Point #${state.calibrationPoints.size + 1}")
                            }
                        }
                    }
                }
            }

            if (!state.isPickingCalibrationPoint) {
                val ctaLabel = when (state.calibrationPoints.size) {
                    0 -> "I Am Here — Set Point #1"
                    1 -> "I Am Here — Set Point #2"
                    else -> "Add Calibration Point (#${state.calibrationPoints.size + 1})"
                }
                ExtendedFloatingActionButton(
                    onClick = onStartPickingCalibrationPoint,
                    containerColor = Terracotta,
                    contentColor = Color.White,
                    icon = { Icon(Icons.Default.AddLocationAlt, contentDescription = null) },
                    text = { Text(ctaLabel, fontWeight = FontWeight.SemiBold) }
                )
            }
        }
    }

    if (state.showCalibrationSheet) {
        CalibrationSheet(
            points = state.calibrationPoints,
            calibrationResult = state.calibrationResult,
            transformMode = state.transformMode,
            onDismiss = { onSetCalibrationSheetVisible(false) },
            onSelectPoint = { pt ->
                onDisableFollowGps()
                onSetCalibrationSheetVisible(false)
                viewportState.centerOn(pt.normX, pt.normY, minZoom = 2.5f)
            },
            onDeletePoint = onDeleteCalibrationPoint,
            onClearAll = onClearCalibrationPoints,
            onSelectTransformMode = onSelectTransformMode
        )
    }
}

@Composable
private fun CalibrationSubtitleRow(
    calibrationResult: CalibrationResult,
    isSimulated: Boolean
) {
    val (label, color) = when (calibrationResult) {
        is CalibrationResult.Solved -> {
            val t = calibrationResult.transform
            val text = if (t.pointCount >= 3) {
                String.format(Locale.US, "Calibrated · %d pts · ±%.1f m", t.pointCount, t.rmseMeters)
            } else {
                "Calibrated · 2 pts · GPS live"
            }
            text to ForestGreen
        }
        is CalibrationResult.SingleAnchor -> "1/2 points — move & add Point #2" to WarningAmber
        is CalibrationResult.Degenerate -> "Calibration points too close" to MaterialTheme.colorScheme.error
        CalibrationResult.Uncalibrated -> "Uncalibrated — tap I Am Here" to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = if (isSimulated) "[DEMO] $label" else label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatusGuidanceBanner(
    state: MapUiState,
    onRequestPermission: () -> Unit,
    onEnableDemoWalk: () -> Unit
) {
    // Permission missing banner
    if (!state.hasLocationPermission && !state.isSimulatedGps) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            shadowElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.GpsNotFixed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Location permission needed for live GPS",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = onEnableDemoWalk) {
                        Text("Demo", style = MaterialTheme.typography.labelSmall)
                    }
                    Button(onClick = onRequestPermission) {
                        Text("Allow", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        return
    }

    // Distance-walked helper pill when exactly 1 calibration anchor is set
    if (state.calibrationResult is CalibrationResult.SingleAnchor && !state.isPickingCalibrationPoint) {
        val dist = state.distanceFromFirstAnchorMeters
        val ready = dist != null && dist >= 15.0
        val bannerText = when {
            dist == null -> "Anchor #1 locked. Waiting for GPS to measure distance moved..."
            ready -> String.format(
                Locale.US,
                "Moved %.0f m from Point #1 — ready to set Point #2!",
                dist
            )
            else -> String.format(
                Locale.US,
                "Moved %.0f m from Point #1 — walk at least 15 m away for best accuracy",
                dist
            )
        }
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (ready) ForestGreen.copy(alpha = 0.92f) else WarningAmber.copy(alpha = 0.94f),
            shadowElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Explore,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = bannerText,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}
