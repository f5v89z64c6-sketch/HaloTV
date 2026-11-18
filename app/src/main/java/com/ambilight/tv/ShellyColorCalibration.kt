package com.ambilight.tv

import kotlin.math.roundToInt

internal data class CalibratedRgb(val red: Int, val green: Int, val blue: Int)

internal object ShellyColorCalibration {
    // Warm white point previously supplied by the user.
    private val whiteResponse = CalibratedRgb(255, 140, 40)

    private data class ColorResponsePoint(
        val screenColor: CalibratedRgb,
        val shellyColor: CalibratedRgb
    ) {
        val screenHue: Float
            get() = hueDegrees(screenColor)
    }

    private val colorResponse = listOf(
        ColorResponsePoint(CalibratedRgb(255, 0, 0), CalibratedRgb(255, 10, 0)),
        ColorResponsePoint(CalibratedRgb(255, 128, 0), CalibratedRgb(255, 55, 0)),
        ColorResponsePoint(CalibratedRgb(255, 255, 0), CalibratedRgb(255, 120, 0)),
        ColorResponsePoint(CalibratedRgb(128, 255, 0), CalibratedRgb(255, 230, 0)),
        ColorResponsePoint(CalibratedRgb(0, 255, 0), CalibratedRgb(220, 255, 0)),
        ColorResponsePoint(CalibratedRgb(0, 255, 128), CalibratedRgb(140, 255, 20)),
        ColorResponsePoint(CalibratedRgb(0, 255, 255), CalibratedRgb(70, 255, 90)),
        ColorResponsePoint(CalibratedRgb(0, 128, 255), CalibratedRgb(20, 200, 255)),
        ColorResponsePoint(CalibratedRgb(0, 0, 255), CalibratedRgb(0, 20, 255)),
        ColorResponsePoint(CalibratedRgb(128, 0, 255), CalibratedRgb(60, 40, 255)),
        ColorResponsePoint(CalibratedRgb(255, 0, 255), CalibratedRgb(255, 30, 120)),
        ColorResponsePoint(CalibratedRgb(255, 0, 128), CalibratedRgb(230, 9, 20))
    )

    fun correct(red: Int, green: Int, blue: Int): CalibratedRgb {
        val input = CalibratedRgb(
            red.coerceIn(0, 255),
            green.coerceIn(0, 255),
            blue.coerceIn(0, 255)
        )
        val maximum = maxOf(input.red, input.green, input.blue)
        if (maximum == 0) return CalibratedRgb(0, 0, 0)

        val minimum = minOf(input.red, input.green, input.blue)
        val saturation = (maximum - minimum) / maximum.toFloat()
        val hue = hueDegrees(input)
        val chromaticResponse = responseForHue(hue)

        return CalibratedRgb(
            red = blend(whiteResponse.red, chromaticResponse.red, saturation),
            green = blend(whiteResponse.green, chromaticResponse.green, saturation),
            blue = blend(whiteResponse.blue, chromaticResponse.blue, saturation)
        )
    }

    private fun responseForHue(hue: Float): CalibratedRgb {
        val adjustedHue = if (hue < colorResponse.first().screenHue) hue + 360f else hue
        for (index in colorResponse.indices) {
            val lower = colorResponse[index]
            val nextIndex = (index + 1) % colorResponse.size
            val upper = colorResponse[nextIndex]
            val lowerHue = lower.screenHue
            val upperHue = if (nextIndex == 0) upper.screenHue + 360f else upper.screenHue
            if (adjustedHue <= upperHue) {
                val fraction = ((adjustedHue - lowerHue) / (upperHue - lowerHue))
                    .coerceIn(0f, 1f)
                return CalibratedRgb(
                    red = blend(lower.shellyColor.red, upper.shellyColor.red, fraction),
                    green = blend(lower.shellyColor.green, upper.shellyColor.green, fraction),
                    blue = blend(lower.shellyColor.blue, upper.shellyColor.blue, fraction)
                )
            }
        }
        return colorResponse.first().shellyColor
    }

    private fun hueDegrees(color: CalibratedRgb): Float {
        val maximum = maxOf(color.red, color.green, color.blue)
        val minimum = minOf(color.red, color.green, color.blue)
        val delta = maximum - minimum
        if (delta == 0) return 0f

        val hue = when (maximum) {
            color.red -> 60.0 * (((color.green - color.blue).toDouble() / delta) % 6.0)
            color.green -> 60.0 * ((color.blue - color.red).toDouble() / delta + 2.0)
            else -> 60.0 * ((color.red - color.green).toDouble() / delta + 4.0)
        }
        val normalized = hue.toFloat() % 360f
        return if (normalized < 0f) normalized + 360f else normalized
    }

    private fun blend(from: Int, to: Int, amount: Float): Int =
        (from + (to - from) * amount).roundToInt().coerceIn(0, 255)
}
