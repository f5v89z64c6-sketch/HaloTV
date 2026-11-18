package com.ambilight.tv

import android.content.Context

class ShellyConfigStore(context: Context) {
    private val preferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun loadHost(): String = preferences.getString(KEY_HOST, "").orEmpty()

    fun loadRgbCctComponentId(): Int = preferences.getInt(KEY_RGB_CCT_COMPONENT_ID, -1)

    fun loadCaptureMaxBrightnessPercent(): Int {
        val savedValue = preferences.getInt(
            KEY_CAPTURE_MAX_BRIGHTNESS_PERCENT,
            DEFAULT_CAPTURE_MAX_BRIGHTNESS_PERCENT
        ).coerceIn(0, 100)
        return ((savedValue + 5) / 10) * 10
    }

    /** Gain de saturation, en dixièmes (10 = ×1,0). */
    fun loadSaturationGainTenths(): Int =
        preferences.getInt(KEY_SATURATION_GAIN_TENTHS, DEFAULT_SATURATION_GAIN_TENTHS)
            .coerceIn(SATURATION_GAIN_TENTHS_RANGE)

    fun saveSaturationGainTenths(value: Int) {
        preferences.edit()
            .putInt(KEY_SATURATION_GAIN_TENTHS, value.coerceIn(SATURATION_GAIN_TENTHS_RANGE))
            .apply()
    }

    /** Priorité aux zones claires pour la teinte : puissance de la luminance (0 = aucune). */
    fun loadBrightPixelWeightPower(): Int =
        preferences.getInt(KEY_BRIGHT_PIXEL_WEIGHT_POWER, DEFAULT_BRIGHT_PIXEL_WEIGHT_POWER)
            .coerceIn(BRIGHT_PIXEL_WEIGHT_POWER_RANGE)

    fun saveBrightPixelWeightPower(value: Int) {
        preferences.edit()
            .putInt(KEY_BRIGHT_PIXEL_WEIGHT_POWER, value.coerceIn(BRIGHT_PIXEL_WEIGHT_POWER_RANGE))
            .apply()
    }

    /** Gamma appliqué à la luminosité, en dixièmes (22 = 2,2). */
    fun loadBrightnessGammaTenths(): Int =
        preferences.getInt(KEY_BRIGHTNESS_GAMMA_TENTHS, DEFAULT_BRIGHTNESS_GAMMA_TENTHS)
            .coerceIn(BRIGHTNESS_GAMMA_TENTHS_RANGE)

    fun saveBrightnessGammaTenths(value: Int) {
        preferences.edit()
            .putInt(KEY_BRIGHTNESS_GAMMA_TENTHS, value.coerceIn(BRIGHTNESS_GAMMA_TENTHS_RANGE))
            .apply()
    }

    /** Remet les réglages de rendu (y compris la luminosité maximale) aux valeurs par défaut. */
    fun resetRenderingSettings() {
        preferences.edit()
            .remove(KEY_CAPTURE_MAX_BRIGHTNESS_PERCENT)
            .remove(KEY_SATURATION_GAIN_TENTHS)
            .remove(KEY_BRIGHT_PIXEL_WEIGHT_POWER)
            .remove(KEY_BRIGHTNESS_GAMMA_TENTHS)
            .apply()
    }

    fun saveHost(host: String) {
        val normalizedHost = host.trim()
        if (loadHost() != normalizedHost) {
            preferences.edit()
                .putString(KEY_HOST, normalizedHost)
                .remove(KEY_RGB_CCT_COMPONENT_ID)
                .apply()
        }
    }

    fun saveRgbCctComponentId(componentId: Int) {
        require(componentId >= 0)
        preferences.edit().putInt(KEY_RGB_CCT_COMPONENT_ID, componentId).apply()
    }

    fun clearRgbCctComponentId() {
        preferences.edit().remove(KEY_RGB_CCT_COMPONENT_ID).apply()
    }

    fun saveCaptureMaxBrightnessPercent(percent: Int) {
        require(percent in 0..100 && percent % 10 == 0)
        preferences.edit().putInt(KEY_CAPTURE_MAX_BRIGHTNESS_PERCENT, percent).apply()
    }

    companion object {
        const val DEFAULT_SATURATION_GAIN_TENTHS = 10
        val SATURATION_GAIN_TENTHS_RANGE = 5..20
        const val DEFAULT_BRIGHT_PIXEL_WEIGHT_POWER = 2
        val BRIGHT_PIXEL_WEIGHT_POWER_RANGE = 0..4
        const val DEFAULT_BRIGHTNESS_GAMMA_TENTHS = 22
        val BRIGHTNESS_GAMMA_TENTHS_RANGE = 10..30
        private const val KEY_SATURATION_GAIN_TENTHS = "saturation_gain_tenths"
        private const val KEY_BRIGHT_PIXEL_WEIGHT_POWER = "bright_pixel_weight_power"
        private const val KEY_BRIGHTNESS_GAMMA_TENTHS = "brightness_gamma_tenths"
        private const val PREFERENCES_NAME = "shelly_local_settings"
        private const val KEY_HOST = "host"
        private const val KEY_RGB_CCT_COMPONENT_ID = "rgb_cct_component_id"
        private const val KEY_CAPTURE_MAX_BRIGHTNESS_PERCENT = "capture_max_brightness_percent"
        private const val DEFAULT_CAPTURE_MAX_BRIGHTNESS_PERCENT = 100
    }
}
