package com.ambilight.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ShellyManualCalibrationTest {
    @Test
    fun providesTwelveNumberedChromaticSamplesWithoutWhiteOrGray() {
        val samples = ShellyManualCalibration.samples

        assertEquals((1..12).toList(), samples.map { it.number })
        assertEquals(12, samples.size)
        assertFalse(
            samples.any {
                it.red == it.green && it.green == it.blue
            }
        )
    }
}
