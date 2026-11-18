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

    private companion object {
        const val PREFERENCES_NAME = "shelly_local_settings"
        const val KEY_HOST = "host"
        const val KEY_RGB_CCT_COMPONENT_ID = "rgb_cct_component_id"
        const val KEY_CAPTURE_MAX_BRIGHTNESS_PERCENT = "capture_max_brightness_percent"
        const val DEFAULT_CAPTURE_MAX_BRIGHTNESS_PERCENT = 100
    }
}
