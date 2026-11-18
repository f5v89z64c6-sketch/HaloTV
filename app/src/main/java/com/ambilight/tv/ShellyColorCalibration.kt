package com.ambilight.tv

import kotlin.math.pow
import kotlin.math.roundToInt

internal data class CalibratedRgb(val red: Int, val green: Int, val blue: Int)

/**
 * Correction couleur écran → commande RGB Shelly.
 *
 * Principe : une couleur écran, en lumière linéaire et normalisée par son maximum,
 * se décompose exactement en blanc + couleur pure :
 *     c / max = (1 − s) · blanc + s · pure,   avec s = (max − min) / max.
 * La commande Shelly est obtenue en mélangeant de la même façon la réponse « blanc »
 * mesurée et la réponse chromatique interpolée par teinte entre les 12 points relevés.
 * La saturation et la teinte sont calculées en lumière linéaire (et non sur les valeurs
 * sRGB, qui sous-estiment la saturation des couleurs intermédiaires).
 */
internal object ShellyColorCalibration {
    /**
     * Gain appliqué à la saturation linéaire avant mélange (1,0 = fidèle ; 1,2 rend
     * l'ampoule plus colorée sur les images ternes ; limité à 1).
     */
    private const val SATURATION_GAIN = 1.0f

    // Warm white point previously supplied by the user.
    private val whiteResponse = CalibratedRgb(255, 140, 40)

    private data class ColorResponsePoint(
        val screenColor: CalibratedRgb,
        val shellyColor: CalibratedRgb
    ) {
        val screenHue: Float = linearHueDegrees(
            screenColor.red,
            screenColor.green,
            screenColor.blue
        )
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

        val linearRed = srgbToLinear(input.red)
        val linearGreen = srgbToLinear(input.green)
        val linearBlue = srgbToLinear(input.blue)
        val linearMaximum = maxOf(linearRed, linearGreen, linearBlue)
        val linearMinimum = minOf(linearRed, linearGreen, linearBlue)
        val saturation = ((linearMaximum - linearMinimum) / linearMaximum * SATURATION_GAIN)
            .coerceIn(0f, 1f)
        val hue = linearHueDegrees(input.red, input.green, input.blue)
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

    /** Teinte (0-360°) calculée sur les valeurs en lumière linéaire. */
    private fun linearHueDegrees(red: Int, green: Int, blue: Int): Float {
        val r = srgbToLinear(red)
        val g = srgbToLinear(green)
        val b = srgbToLinear(blue)
        val maximum = maxOf(r, g, b)
        val minimum = minOf(r, g, b)
        val delta = maximum - minimum
        if (delta <= 0f) return 0f

        val hue = when (maximum) {
            r -> 60.0 * (((g - b).toDouble() / delta) % 6.0)
            g -> 60.0 * ((b - r).toDouble() / delta + 2.0)
            else -> 60.0 * ((r - g).toDouble() / delta + 4.0)
        }
        val normalized = hue.toFloat() % 360f
        return if (normalized < 0f) normalized + 360f else normalized
    }

    private fun srgbToLinear(value: Int): Float {
        val v = value.coerceIn(0, 255) / 255.0
        return (if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)).toFloat()
    }

    private fun blend(from: Int, to: Int, amount: Float): Int =
        (from + (to - from) * amount).roundToInt().coerceIn(0, 255)
}
