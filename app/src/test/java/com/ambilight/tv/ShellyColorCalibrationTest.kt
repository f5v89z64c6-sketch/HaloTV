package com.ambilight.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class ShellyColorCalibrationTest {
    @Test
    fun mapsMeasuredScreenColorsToManuallySelectedShellyRgbValues() {
        val measuredColors = listOf(
            CalibratedRgb(255, 0, 0) to CalibratedRgb(255, 10, 0),
            CalibratedRgb(255, 128, 0) to CalibratedRgb(255, 55, 0),
            CalibratedRgb(255, 255, 0) to CalibratedRgb(255, 120, 0),
            CalibratedRgb(128, 255, 0) to CalibratedRgb(255, 230, 0),
            CalibratedRgb(0, 255, 0) to CalibratedRgb(220, 255, 0),
            CalibratedRgb(0, 255, 128) to CalibratedRgb(140, 255, 20),
            CalibratedRgb(0, 255, 255) to CalibratedRgb(70, 255, 90),
            CalibratedRgb(0, 128, 255) to CalibratedRgb(20, 200, 255),
            CalibratedRgb(0, 0, 255) to CalibratedRgb(0, 20, 255),
            CalibratedRgb(128, 0, 255) to CalibratedRgb(60, 40, 255),
            CalibratedRgb(255, 0, 255) to CalibratedRgb(255, 30, 120),
            CalibratedRgb(255, 0, 128) to CalibratedRgb(230, 9, 20)
        )

        measuredColors.forEach { (screenColor, shellyColor) ->
            assertEquals(
                shellyColor,
                ShellyColorCalibration.correct(
                    screenColor.red,
                    screenColor.green,
                    screenColor.blue
                )
            )
        }
    }

    @Test
    fun usesPreviouslyMeasuredWarmWhiteForNeutralColors() {
        assertEquals(
            CalibratedRgb(255, 140, 40),
            ShellyColorCalibration.correct(255, 255, 255)
        )
    }

    @Test
    fun usesMeasuredShellyRgbForRoseSample() {
        assertEquals(
            CalibratedRgb(230, 9, 20),
            ShellyColorCalibration.correct(255, 0, 128)
        )
    }

    @Test
    fun blendsPartiallySaturatedColorsWithTheMeasuredWhite() {
        // En lumière linéaire, 64/255 ne vaut que 5 % : ces couleurs sont saturées à
        // 95 % (et non 75 % comme le laissaient croire les valeurs sRGB).
        assertEquals(
            CalibratedRgb(255, 17, 2),
            ShellyColorCalibration.correct(255, 64, 64)
        )
        assertEquals(
            CalibratedRgb(255, 121, 2),
            ShellyColorCalibration.correct(255, 255, 64)
        )
    }

    @Test
    fun paleColorsStayPaleButKeepTheirHue() {
        // Rose pâle : saturation linéaire ≈ 78 %, à mi-chemin entre blanc chaud et rouge.
        val pink = ShellyColorCalibration.correct(255, 128, 128)
        assertEquals(255, pink.red)
        assertEquals(true, pink.green in 30..50)
        assertEquals(true, pink.blue in 5..15)
    }
}
