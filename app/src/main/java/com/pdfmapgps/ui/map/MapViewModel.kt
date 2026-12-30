package com.pdfmapgps.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pdfmapgps.data.MapRepository
import com.pdfmapgps.data.PdfPageRenderer
import com.pdfmapgps.data.RenderedPdfPage
import com.pdfmapgps.data.RenderedPdfTile
import com.pdfmapgps.geo.CalibrationResult
import com.pdfmapgps.geo.LocalTangentProjection
import com.pdfmapgps.geo.MapCalibrator
import com.pdfmapgps.location.CompassTracker
import com.pdfmapgps.location.LocationTracker
import com.pdfmapgps.model.AccuracyEllipse
import com.pdfmapgps.model.CalibrationPoint
import com.pdfmapgps.model.GpsFix
import com.pdfmapgps.model.LatLon
import com.pdfmapgps.model.NormalizedPoint
import com.pdfmapgps.model.PdfMapDocument
import com.pdfmapgps.model.TransformMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class MapUiState(
    val document: PdfMapDocument? = null,
    val currentPageIndex: Int = 0,
    val renderedPage: RenderedPdfPage? = null,
    val renderedTile: RenderedPdfTile? = null,
    val isLoadingPage: Boolean = true,
    val errorMessage: String? = null,
    val hasLocationPermission: Boolean = false,
    val isSimulatedGps: Boolean = false,
    val currentGps: GpsFix? = null,
    val compassAzimuthDegrees: Float? = null,
    val calibrationPoints: List<CalibrationPoint> = emptyList(),
    val transformMode: TransformMode = TransformMode.SIMILARITY,
    val calibrationResult: CalibrationResult = CalibrationResult.Uncalibrated,
    val distanceFromFirstAnchorMeters: Double? = null,
    val userMapPosition: NormalizedPoint? = null,
    val userAccuracyEllipse: AccuracyEllipse? = null,
    val userHeadingOnMapDegrees: Float? = null,
    val isPickingCalibrationPoint: Boolean = false,
    val isFollowingGps: Boolean = false,
    val showBreadcrumbTrack: Boolean = true,
    val breadcrumbTrack: List<NormalizedPoint> = emptyList(),
    val showCalibrationSheet: Boolean = false,
    val snackbarMessage: String? = null
)

class MapViewModel(
    private val mapId: String,
    private val repository: MapRepository,
    private val locationTracker: LocationTracker,
    private val compassTracker: CompassTracker
) : ViewModel() {

    private val _uiState = MutableStateFlow(MapUiState())
    val uiState: StateFlow<MapUiState> = _uiState.asStateFlow()

    private var locationJob: Job? = null
    private var compassJob: Job? = null
    private var tileJob: Job? = null
    private var lastLoadedPageIndex: Int = -1

    init {
        observeMapDocument()
        startCompassTracking()
    }

    private fun observeMapDocument() {
        viewModelScope.launch {
            repository.maps.collect { list ->
                val doc = list.firstOrNull { it.id == mapId }
                if (doc == null) {
                    _uiState.update { it.copy(errorMessage = "Map not found", isLoadingPage = false) }
                    return@collect
                }

                val targetPage = if (lastLoadedPageIndex < 0) {
                    doc.lastOpenedPage.coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
                } else {
                    _uiState.value.currentPageIndex.coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
                }

                val pageCal = doc.calibrationForPage(targetPage)
                _uiState.update { state ->
                    state.copy(
                        document = doc,
                        currentPageIndex = targetPage,
                        calibrationPoints = pageCal.points,
                        transformMode = pageCal.transformMode
                    )
                }

                if (lastLoadedPageIndex != targetPage) {
                    loadPage(doc, targetPage)
                } else {
                    recomputeCalibrationAndPosition()
                }
            }
        }
    }

    private fun loadPage(doc: PdfMapDocument, pageIndex: Int) {
        lastLoadedPageIndex = pageIndex
        tileJob?.cancel()
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingPage = true,
                    renderedTile = null,
                    errorMessage = null,
                    breadcrumbTrack = emptyList()
                )
            }
            runCatching {
                val file = repository.pdfFileFor(doc)
                PdfPageRenderer.renderPage(pdfFile = file, pageIndex = pageIndex, maxDimensionPx = 2200)
            }.onSuccess { rendered ->
                _uiState.update { state ->
                    state.copy(
                        renderedPage = rendered,
                        currentPageIndex = rendered.pageIndex,
                        isLoadingPage = false
                    )
                }
                repository.setLastOpenedPage(doc.id, rendered.pageIndex)
                recomputeCalibrationAndPosition()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isLoadingPage = false,
                        errorMessage = err.message ?: "Unable to render PDF page"
                    )
                }
            }
        }
    }

    fun requestViewportTile(
        normLeft: Double,
        normTop: Double,
        normRight: Double,
        normBottom: Double
    ) {
        val state = _uiState.value
        val doc = state.document ?: return
        val pageIndex = state.currentPageIndex
        tileJob?.cancel()
        tileJob = viewModelScope.launch {
            runCatching {
                val file = repository.pdfFileFor(doc)
                if (!file.exists()) return@runCatching null
                PdfPageRenderer.renderViewportTile(
                    pdfFile = file,
                    pageIndex = pageIndex,
                    normLeft = normLeft,
                    normTop = normTop,
                    normRight = normRight,
                    normBottom = normBottom,
                    maxTileDimPx = 1800
                )
            }.onSuccess { tile ->
                if (tile != null && _uiState.value.currentPageIndex == tile.pageIndex) {
                    _uiState.update { it.copy(renderedTile = tile) }
                }
            }
        }
    }

    fun clearViewportTile() {
        tileJob?.cancel()
        if (_uiState.value.renderedTile != null) {
            _uiState.update { it.copy(renderedTile = null) }
        }
    }

    fun selectPage(pageIndex: Int) {
        val doc = _uiState.value.document ?: return
        val safePage = pageIndex.coerceIn(0, (doc.pageCount - 1).coerceAtLeast(0))
        if (safePage == _uiState.value.currentPageIndex) return

        val pageCal = doc.calibrationForPage(safePage)
        _uiState.update {
            it.copy(
                currentPageIndex = safePage,
                calibrationPoints = pageCal.points,
                transformMode = pageCal.transformMode,
                isPickingCalibrationPoint = false
            )
        }
        loadPage(doc, safePage)
    }

    fun onLocationPermissionChanged(granted: Boolean) {
        val prev = _uiState.value.hasLocationPermission
        _uiState.update { it.copy(hasLocationPermission = granted) }
        if (granted && (!prev || locationJob == null)) {
            restartLocationStream()
        }
    }

    fun toggleSimulatedGps() {
        val next = !_uiState.value.isSimulatedGps
        _uiState.update {
            it.copy(
                isSimulatedGps = next,
                breadcrumbTrack = emptyList(),
                snackbarMessage = if (next) {
                    "Demo Walk GPS enabled — walking along the map"
                } else {
                    "Switched back to live device GPS"
                }
            )
        }
        restartLocationStream()
    }

    private fun restartLocationStream() {
        locationJob?.cancel()
        val state = _uiState.value
        if (!state.isSimulatedGps && !state.hasLocationPermission) return

        locationJob = viewModelScope.launch {
            val flow = if (state.isSimulatedGps) {
                val waypoints = state.calibrationPoints.map { LatLon(it.latitude, it.longitude) }
                locationTracker.simulatedWalkFlow(waypointsLatLon = waypoints)
            } else {
                locationTracker.liveLocationFlow()
            }
            flow.collect { fix ->
                onNewGpsFix(fix)
            }
        }
    }

    private fun startCompassTracking() {
        compassJob?.cancel()
        compassJob = viewModelScope.launch {
            compassTracker.azimuthDegreesFlow().collect { azimuth ->
                _uiState.update { state ->
                    val headingOnMap = computeHeadingOnMap(
                        calibration = state.calibrationResult,
                        compassAzimuth = azimuth,
                        gpsFix = state.currentGps
                    )
                    state.copy(
                        compassAzimuthDegrees = azimuth,
                        userHeadingOnMapDegrees = headingOnMap
                    )
                }
            }
        }
    }

    private fun onNewGpsFix(fix: GpsFix) {
        _uiState.update { state ->
            val updated = state.copy(currentGps = fix)
            applyPositionComputation(updated, appendBreadcrumb = true)
        }
    }

    private fun recomputeCalibrationAndPosition() {
        _uiState.update { state ->
            val rendered = state.renderedPage
            val result = if (rendered != null) {
                MapCalibrator.solve(
                    points = state.calibrationPoints,
                    pageWidthPts = rendered.pageWidthPts.toDouble(),
                    pageHeightPts = rendered.pageHeightPts.toDouble(),
                    requestedMode = state.transformMode
                )
            } else {
                CalibrationResult.Uncalibrated
            }

            val updated = state.copy(calibrationResult = result)
            applyPositionComputation(updated, appendBreadcrumb = false)
        }
    }

    private fun applyPositionComputation(
        state: MapUiState,
        appendBreadcrumb: Boolean
    ): MapUiState {
        val fix = state.currentGps
        val cal = state.calibrationResult

        val distanceFromFirst = if (cal is CalibrationResult.SingleAnchor && fix != null) {
            LocalTangentProjection.distanceMeters(
                cal.anchor.latitude,
                cal.anchor.longitude,
                fix.latitude,
                fix.longitude
            )
        } else {
            null
        }

        if (cal !is CalibrationResult.Solved || fix == null) {
            return state.copy(
                distanceFromFirstAnchorMeters = distanceFromFirst,
                userMapPosition = null,
                userAccuracyEllipse = null,
                userHeadingOnMapDegrees = null
            )
        }

        val transform = cal.transform
        val normPos = transform.gpsToNormalized(fix.latitude, fix.longitude)
        val accuracyEllipse = transform.accuracyEllipsePdfPts(
            accuracyMeters = fix.accuracyMeters.toDouble(),
            lat = fix.latitude,
            lon = fix.longitude
        )
        val heading = computeHeadingOnMap(cal, state.compassAzimuthDegrees, fix)

        val nextTrack = if (appendBreadcrumb && normPos.isWithinBounds) {
            val existing = state.breadcrumbTrack
            val last = existing.lastOrNull()
            val movedEnough = last == null ||
                kotlin.math.hypot(
                    (normPos.x - last.x) * transform.pageWidthPts,
                    (normPos.y - last.y) * transform.pageHeightPts
                ) >= 2.0
            if (movedEnough) (existing + normPos).takeLast(1500) else existing
        } else {
            state.breadcrumbTrack
        }

        return state.copy(
            distanceFromFirstAnchorMeters = null,
            userMapPosition = normPos,
            userAccuracyEllipse = accuracyEllipse,
            userHeadingOnMapDegrees = heading,
            breadcrumbTrack = nextTrack
        )
    }

    private fun computeHeadingOnMap(
        calibration: CalibrationResult,
        compassAzimuth: Float?,
        gpsFix: GpsFix?
    ): Float? {
        if (calibration !is CalibrationResult.Solved) return null
        val trueBearing = when {
            gpsFix?.isSimulated == true && gpsFix.bearingDegrees != null -> gpsFix.bearingDegrees
            (gpsFix?.speedMetersPerSecond ?: 0f) > 1.2f && gpsFix?.bearingDegrees != null -> gpsFix.bearingDegrees
            compassAzimuth != null -> compassAzimuth
            else -> gpsFix?.bearingDegrees
        } ?: return null

        return calibration.transform.trueBearingToMapAngleDegrees(
            trueBearingDegrees = trueBearing,
            lat = gpsFix?.latitude,
            lon = gpsFix?.longitude
        )
    }

    fun startPickingCalibrationPoint() {
        val state = _uiState.value
        if (!state.hasLocationPermission && !state.isSimulatedGps) {
            _uiState.update {
                it.copy(snackbarMessage = "Grant location permission (or enable Demo Walk in menu) to calibrate")
            }
            return
        }
        _uiState.update {
            it.copy(
                isPickingCalibrationPoint = true,
                isFollowingGps = false
            )
        }
    }

    fun cancelPickingCalibrationPoint() {
        _uiState.update { it.copy(isPickingCalibrationPoint = false) }
    }

    fun confirmCalibrationPoint(normX: Double, normY: Double, customLabel: String? = null) {
        val state = _uiState.value
        val fix = state.currentGps
        if (fix == null) {
            _uiState.update {
                it.copy(snackbarMessage = "Waiting for a GPS fix — try again in a moment")
            }
            return
        }

        val clampedX = normX.coerceIn(0.0, 1.0)
        val clampedY = normY.coerceIn(0.0, 1.0)
        val nextNumber = state.calibrationPoints.size + 1
        val label = customLabel?.trim()?.takeIf { it.isNotEmpty() } ?: "Point #$nextNumber"

        val newPoint = CalibrationPoint(
            id = UUID.randomUUID().toString(),
            label = label,
            normX = clampedX,
            normY = clampedY,
            latitude = fix.latitude,
            longitude = fix.longitude,
            accuracyMeters = fix.accuracyMeters
        )

        val willBeCalibrated = state.calibrationPoints.size + 1 >= 2
        viewModelScope.launch {
            repository.addCalibrationPoint(mapId, state.currentPageIndex, newPoint)
            _uiState.update {
                it.copy(
                    isPickingCalibrationPoint = false,
                    isFollowingGps = willBeCalibrated,
                    snackbarMessage = when (nextNumber) {
                        1 -> "Point #1 set! Move to another spot on the map and tap \"Add Point #2\"."
                        2 -> "Map calibrated! Live GPS is now tracking your position."
                        else -> "Point #$nextNumber added — calibration refined."
                    }
                )
            }
        }
    }

    fun deleteCalibrationPoint(pointId: String) {
        val pageIndex = _uiState.value.currentPageIndex
        viewModelScope.launch {
            repository.removeCalibrationPoint(mapId, pageIndex, pointId)
        }
    }

    fun clearCalibrationPoints() {
        val pageIndex = _uiState.value.currentPageIndex
        viewModelScope.launch {
            repository.clearCalibrationPoints(mapId, pageIndex)
            _uiState.update {
                it.copy(
                    isFollowingGps = false,
                    breadcrumbTrack = emptyList(),
                    snackbarMessage = "All calibration points cleared for this page"
                )
            }
        }
    }

    fun setTransformMode(mode: TransformMode) {
        val pageIndex = _uiState.value.currentPageIndex
        viewModelScope.launch {
            repository.setTransformMode(mapId, pageIndex, mode)
        }
    }

    fun toggleFollowGps() {
        val state = _uiState.value
        if (state.calibrationResult !is CalibrationResult.Solved) {
            _uiState.update {
                it.copy(snackbarMessage = "Set at least 2 calibration points to follow GPS")
            }
            return
        }
        _uiState.update { it.copy(isFollowingGps = !it.isFollowingGps) }
    }

    fun disableFollowGps() {
        if (_uiState.value.isFollowingGps) {
            _uiState.update { it.copy(isFollowingGps = false) }
        }
    }

    fun toggleBreadcrumbTrack() {
        _uiState.update { it.copy(showBreadcrumbTrack = !it.showBreadcrumbTrack) }
    }

    fun clearBreadcrumbTrack() {
        _uiState.update { it.copy(breadcrumbTrack = emptyList()) }
    }

    fun setCalibrationSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(showCalibrationSheet = visible) }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    companion object {
        fun factory(
            mapId: String,
            repository: MapRepository,
            locationTracker: LocationTracker,
            compassTracker: CompassTracker
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return MapViewModel(mapId, repository, locationTracker, compassTracker) as T
            }
        }
    }
}
