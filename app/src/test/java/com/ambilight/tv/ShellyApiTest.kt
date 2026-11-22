package com.ambilight.tv

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellyApiTest {
    @Test
    fun acceptsNullRpcResultForSuccessfulCommand() {
        ShellyApi.validateSuccessfulRpcResponse(" null\n")
    }

    @Test
    fun rejectsRpcErrorResponse() {
        val error = try {
            ShellyApi.validateSuccessfulRpcResponse(
                """{"error":{"code":-103,"message":"Invalid transition duration"}}"""
            )
            throw AssertionError("Expected RPC error")
        } catch (error: IOException) {
            error
        }

        assertTrue(error.message.orEmpty().contains("-103"))
    }

    @Test
    fun rgbSetPayloadPreservesCaptureColorBrightnessAndTransition() {
        val params = ShellyApi.rgbSetParams(
            componentId = 0,
            red = 12,
            green = 34,
            blue = 56,
            brightnessPercent = 65,
            screenIsBlack = false,
            transitionDurationSeconds = 0.5
        )

        assertEquals(true, params.getBoolean("on"))
        assertEquals("rgb", params.getString("mode"))
        assertEquals("[12,34,56]", params.getJSONArray("rgb").toString())
        assertEquals(65, params.getInt("brightness"))
        assertEquals(0.5, params.getDouble("transition_duration"), 0.0)
    }

    @Test
    fun cctPayloadSetsWarmWhiteAndClampsTemperature() {
        val params = ShellyApi.cctSetParams(
            componentId = 0,
            temperatureKelvin = 2_000,
            brightnessPercent = 35,
            transitionDurationSeconds = 0.5
        )

        assertEquals(true, params.getBoolean("on"))
        assertEquals("cct", params.getString("mode"))
        assertEquals(2_700, params.getInt("ct"))
        assertEquals(35, params.getInt("brightness"))
    }
}
