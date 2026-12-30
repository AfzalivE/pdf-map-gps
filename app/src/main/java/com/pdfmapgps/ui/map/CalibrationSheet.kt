package com.pdfmapgps.ui.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pdfmapgps.geo.CalibrationResult
import com.pdfmapgps.geo.DegenerateReason
import com.pdfmapgps.model.CalibrationPoint
import com.pdfmapgps.model.TransformMode
import com.pdfmapgps.ui.theme.ForestGreen
import com.pdfmapgps.ui.theme.Terracotta
import com.pdfmapgps.ui.theme.WarningAmber
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalibrationSheet(
    points: List<CalibrationPoint>,
    calibrationResult: CalibrationResult,
    transformMode: TransformMode,
    onDismiss: () -> Unit,
    onSelectPoint: (CalibrationPoint) -> Unit,
    onDeletePoint: (String) -> Unit,
    onClearAll: () -> Unit,
    onSelectTransformMode: (TransformMode) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        CalibrationSheetContent(
            points = points,
            calibrationResult = calibrationResult,
            transformMode = transformMode,
            onSelectPoint = onSelectPoint,
            onDeletePoint = onDeletePoint,
            onClearAll = onClearAll,
            onSelectTransformMode = onSelectTransformMode
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CalibrationSheetContent(
    points: List<CalibrationPoint>,
    calibrationResult: CalibrationResult,
    transformMode: TransformMode,
    onSelectPoint: (CalibrationPoint) -> Unit,
    onDeletePoint: (String) -> Unit,
    onClearAll: () -> Unit,
    onSelectTransformMode: (TransformMode) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp)
    ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Calibration Points (${points.size})",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                if (points.isNotEmpty()) {
                    TextButton(onClick = onClearAll) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Clear all", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            CalibrationSummaryCard(calibrationResult = calibrationResult)

            if (points.size >= 3) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Transform Fit Model",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FilterChip(
                        selected = transformMode == TransformMode.SIMILARITY,
                        onClick = { onSelectTransformMode(TransformMode.SIMILARITY) },
                        label = { Text("Similarity") }
                    )
                    FilterChip(
                        selected = transformMode == TransformMode.AFFINE,
                        onClick = { onSelectTransformMode(TransformMode.AFFINE) },
                        label = { Text("Affine (Oblique)") }
                    )
                    if (points.size >= 4) {
                        FilterChip(
                            selected = transformMode == TransformMode.PERSPECTIVE,
                            onClick = { onSelectTransformMode(TransformMode.PERSPECTIVE) },
                            label = { Text("Perspective") }
                        )
                        FilterChip(
                            selected = transformMode == TransformMode.RUBBER_SHEET,
                            onClick = { onSelectTransformMode(TransformMode.RUBBER_SHEET) },
                            label = { Text("Rubber-Sheet") }
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider()

            if (points.isEmpty()) {
                Text(
                    text = "No calibration points yet. Tap \"I am here\" on the map to place Point #1 at your current GPS position, then move to another landmark and add Point #2.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 20.dp)
                )
            } else {
                val residuals = (calibrationResult as? CalibrationResult.Solved)
                    ?.transform
                    ?.perPointResidualsMeters
                    ?: emptyMap()

                LazyColumn(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(points, key = { _, pt -> pt.id }) { idx, point ->
                        CalibrationPointRow(
                            index = idx + 1,
                            point = point,
                            residualMeters = residuals[point.id],
                            onClick = { onSelectPoint(point) },
                            onDelete = { onDeletePoint(point.id) }
                        )
                        if (idx < points.lastIndex) {
                            HorizontalDivider()
                        }
                    }
                }
            }
        }
}

@Composable
private fun CalibrationSummaryCard(calibrationResult: CalibrationResult) {
    val (bgColor, title, detail) = when (calibrationResult) {
        is CalibrationResult.Solved -> {
            val t = calibrationResult.transform
            val scaleDenom = t.approximatePaperScaleDenominator.roundToInt()
            val scaleLabel = if (scaleDenom in 10..10_000_000) {
                String.format(Locale.US, "≈ 1:%,d", scaleDenom)
            } else {
                String.format(Locale.US, "%.2f m/pt", t.metersPerPdfPoint)
            }
            val roundedNorth = ((t.northRotationDegrees.roundToInt() % 360) + 360) % 360
            val northLabel = "${roundedNorth}°"
            val tiltPart = if (t.obliqueTiltDegrees >= 8.0) {
                "  •  Tilt ~${t.obliqueTiltDegrees.roundToInt()}°"
            } else {
                ""
            }
            val errLabel = if (t.pointCount >= 3) {
                String.format(Locale.US, "RMSE ±%.1f m", t.rmseMeters)
            } else {
                "Exact 2-pt fit (add 3rd to verify)"
            }
            val modeLabel = when (t.effectiveMode) {
                TransformMode.SIMILARITY -> "Similarity"
                TransformMode.AFFINE -> "Affine · Oblique"
                TransformMode.PERSPECTIVE -> "Perspective"
                TransformMode.RUBBER_SHEET -> "Rubber-Sheet"
            }
            Triple(
                ForestGreen.copy(alpha = 0.12f),
                "Calibrated ($modeLabel)",
                "Scale $scaleLabel  •  North $northLabel$tiltPart  •  $errLabel"
            )
        }
        is CalibrationResult.SingleAnchor -> Triple(
            WarningAmber.copy(alpha = 0.14f),
            "1 of 2 points placed",
            "Move at least 15–20 m away to another recognizable spot on the PDF and add Point #2."
        )
        is CalibrationResult.Degenerate -> {
            val msg = when (calibrationResult.reason) {
                DegenerateReason.GPS_POINTS_TOO_CLOSE ->
                    "Your GPS calibration points are too close together (< 1 m). Walk further before setting the next point."
                DegenerateReason.MAP_POINTS_TOO_CLOSE ->
                    "Your selected spots on the PDF are too close together. Pick distinct landmarks."
                DegenerateReason.INVALID_PAGE_SIZE,
                DegenerateReason.SINGULAR_TRANSFORM ->
                    "Could not solve a valid map transform from these points. Try removing a point and adding a well-spaced landmark."
            }
            Triple(
                MaterialTheme.colorScheme.errorContainer,
                "Calibration needs spacing",
                msg
            )
        }
        CalibrationResult.Uncalibrated -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            "Uncalibrated",
            "Place 2+ \"I am here\" points to link this PDF to real-world GPS."
        )
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CalibrationPointRow(
    index: Int,
    point: CalibrationPoint,
    residualMeters: Double?,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = Terracotta,
            modifier = Modifier.size(30.dp)
        ) {
            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = index.toString(),
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = point.label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = String.format(
                    Locale.US,
                    "%.5f, %.5f  (GPS ±%.0f m)",
                    point.latitude,
                    point.longitude,
                    point.accuracyMeters
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (residualMeters != null) {
                Text(
                    text = String.format(Locale.US, "Fit residual: %.1f m", residualMeters),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (residualMeters > 15.0) WarningAmber else ForestGreen
                )
            }
        }
        IconButton(onClick = onDelete) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "Remove point",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
