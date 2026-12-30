package com.pdfmapgps.data

import com.pdfmapgps.model.CalibrationPoint
import com.pdfmapgps.model.TransformMode

/**
 * Curated online PDF map preset for Quinta da Regaleira (Sintra, Portugal).
 * Landmark coordinates are verified against OpenStreetMap WGS84 data and matched to
 * the official 2019 visitor PDF map (regaleira_mapa2019.pdf).
 */
object RegaleiraPreset {
    const val NAME = "Quinta da Regaleira (Sintra)"
    const val PDF_URL = "https://www.regaleira.pt/media/9247/regaleira_mapa2019.pdf"
    val RECOMMENDED_MODE = TransformMode.RUBBER_SHEET

    /**
     * 8 well-distributed landmarks spanning perimeter + center of the estate.
     * Users can keep these starter anchors, refine them on-site with "I am here",
     * or clear them to calibrate from scratch.
     */
    fun starterCalibrationPoints(): List<CalibrationPoint> = listOf(
        CalibrationPoint(
            id = "reg_entrada",
            label = "Entrada (Main Gate)",
            normX = 0.915,
            normY = 0.535,
            latitude = 38.795895,
            longitude = -9.397324,
            accuracyMeters = 4f
        ),
        CalibrationPoint(
            id = "reg_palacio",
            label = "Palácio da Regaleira",
            normX = 0.625,
            normY = 0.835,
            latitude = 38.796328,
            longitude = -9.396103,
            accuracyMeters = 4f
        ),
        CalibrationPoint(
            id = "reg_loggia",
            label = "Loggia de Pisões",
            normX = 0.075,
            normY = 0.745,
            latitude = 38.795357,
            longitude = -9.394835,
            accuracyMeters = 4f
        ),
        CalibrationPoint(
            id = "reg_aquario",
            label = "Gruta do Aquário",
            normX = 0.095,
            normY = 0.375,
            latitude = 38.794425,
            longitude = -9.395523,
            accuracyMeters = 4f
        ),
        CalibrationPoint(
            id = "reg_virgem",
            label = "Gruta da Virgem",
            normX = 0.275,
            normY = 0.105,
            latitude = 38.793944,
            longitude = -9.396566,
            accuracyMeters = 4f
        ),
        CalibrationPoint(
            id = "reg_poco",
            label = "Poço Iniciático",
            normX = 0.520,
            normY = 0.215,
            latitude = 38.794534,
            longitude = -9.396905,
            accuracyMeters = 4f
        ),
        CalibrationPoint(
            id = "reg_oficina",
            label = "Oficina das Artes",
            normX = 0.765,
            normY = 0.375,
            latitude = 38.795288,
            longitude = -9.397253,
            accuracyMeters = 4f
        ),
        CalibrationPoint(
            id = "reg_torre",
            label = "Torre da Regaleira",
            normX = 0.395,
            normY = 0.570,
            latitude = 38.795371,
            longitude = -9.395940,
            accuracyMeters = 4f
        )
    )

    fun matchesUrl(url: String): Boolean =
        url.trim().contains("regaleira_mapa2019.pdf", ignoreCase = true)
}
