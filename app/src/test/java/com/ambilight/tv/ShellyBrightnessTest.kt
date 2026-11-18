package com.ambilight.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShellyBrightnessTest {
    @Test
    fun capsFullBrightnessAtSelectedMaximum() {
        assertEquals(30, ShellyController.captureBrightnessPercent(255, 30) ?: -1)
    }

    @Test
    fun midGreyGivesAboutAFifthOfTheRangeInLinearLight() {
        // 128/255 encodé sRGB ≈ 22 % de lumière réelle.
        assertEquals(11, ShellyController.captureBrightnessPercent(128, 50) ?: -1)
    }

    @Test
    fun darkFilmSceneIsNoLongerOverLit() {
        // Cas réel des logs : maximum 79 donnait 30 %, la lumière réelle est ≈ 8 %.
        assertEquals(8, ShellyController.captureBrightnessPercent(79, 100) ?: -1)
    }

    @Test
    fun veryDarkSourceKeepsMinimumBrightness() {
        assertEquals(1, ShellyController.captureBrightnessPercent(51, 50) ?: -1)
        assertEquals(1, ShellyController.captureBrightnessPercent(1, 100) ?: -1)
    }

    @Test
    fun zeroMaximumTurnsCaptureOutputOff() {
        assertNull(ShellyController.captureBrightnessPercent(255, 0))
    }
}
