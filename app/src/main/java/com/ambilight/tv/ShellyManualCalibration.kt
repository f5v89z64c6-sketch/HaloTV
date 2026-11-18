package com.ambilight.tv

internal data class ShellyCalibrationSample(
    val number: Int,
    val name: String,
    val red: Int,
    val green: Int,
    val blue: Int
)

internal object ShellyManualCalibration {
    val samples = listOf(
        ShellyCalibrationSample(1, "Rouge", 255, 0, 0),
        ShellyCalibrationSample(2, "Orange", 255, 128, 0),
        ShellyCalibrationSample(3, "Jaune", 255, 255, 0),
        ShellyCalibrationSample(4, "Jaune-vert", 128, 255, 0),
        ShellyCalibrationSample(5, "Vert", 0, 255, 0),
        ShellyCalibrationSample(6, "Vert-cyan", 0, 255, 128),
        ShellyCalibrationSample(7, "Cyan", 0, 255, 255),
        ShellyCalibrationSample(8, "Bleu-cyan", 0, 128, 255),
        ShellyCalibrationSample(9, "Bleu", 0, 0, 255),
        ShellyCalibrationSample(10, "Violet", 128, 0, 255),
        ShellyCalibrationSample(11, "Magenta", 255, 0, 255),
        ShellyCalibrationSample(12, "Rose", 255, 0, 128)
    )
}
