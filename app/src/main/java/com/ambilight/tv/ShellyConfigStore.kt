package com.ambilight.tv

import android.content.Context

data class PendingLightRestore(val host: String, val componentId: Int, val statusJson: String)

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

    /**
     * Priorité au haut de l'écran (0 = aucune) : dégradé vertical sur la zone analysée,
     * poids 1 en haut de l'image, 1 - 0,2 × niveau au milieu.
     */
    fun loadTopEdgePriority(): Int =
        preferences.getInt(KEY_TOP_EDGE_PRIORITY, DEFAULT_TOP_EDGE_PRIORITY)
            .coerceIn(TOP_EDGE_PRIORITY_RANGE)

    fun saveTopEdgePriority(value: Int) {
        preferences.edit()
            .putInt(KEY_TOP_EDGE_PRIORITY, value.coerceIn(TOP_EDGE_PRIORITY_RANGE))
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

    /**
     * État de l'ampoule d'avant capture, gardé jusqu'à sa restauration effective.
     * S'il est encore présent au lancement, c'est que l'app a été tuée en pleine
     * capture (« Forcer l'arrêt », manque de mémoire…) : il reste à le réappliquer.
     */
    fun savePendingLightRestore(host: String, componentId: Int, statusJson: String) {
        // commit() (synchrone) : l'état doit être sur disque avant de piloter l'ampoule.
        preferences.edit()
            .putString(KEY_PENDING_RESTORE_HOST, host)
            .putInt(KEY_PENDING_RESTORE_COMPONENT_ID, componentId)
            .putString(KEY_PENDING_RESTORE_STATUS, statusJson)
            .commit()
    }

    fun loadPendingLightRestore(): PendingLightRestore? {
        val host = preferences.getString(KEY_PENDING_RESTORE_HOST, null) ?: return null
        val status = preferences.getString(KEY_PENDING_RESTORE_STATUS, null) ?: return null
        val componentId = preferences.getInt(KEY_PENDING_RESTORE_COMPONENT_ID, -1)
        if (componentId < 0) return null
        return PendingLightRestore(host, componentId, status)
    }

    fun clearPendingLightRestore() {
        preferences.edit()
            .remove(KEY_PENDING_RESTORE_HOST)
            .remove(KEY_PENDING_RESTORE_COMPONENT_ID)
            .remove(KEY_PENDING_RESTORE_STATUS)
            .commit()
    }

    /**
     * Recopies d'écran par seconde pendant une vidéo 4K (0 = capture en pause).
     * Chaque recopie d'une image 4K HDR coûte cher à la puce graphique de la TV.
     */
    fun loadCapture4kFps(): Int =
        preferences.getInt(KEY_CAPTURE_4K_FPS, DEFAULT_CAPTURE_4K_FPS)
            .coerceIn(CAPTURE_4K_FPS_RANGE)

    fun saveCapture4kFps(value: Int) {
        preferences.edit().putInt(KEY_CAPTURE_4K_FPS, value.coerceIn(CAPTURE_4K_FPS_RANGE)).apply()
    }

    /** Luminosité du blanc chaud pendant une vidéo protégée (DRM), en % (0 = éteinte). */
    fun loadDrmBrightnessPercent(): Int =
        preferences.getInt(KEY_DRM_BRIGHTNESS, DEFAULT_DRM_BRIGHTNESS).coerceIn(0, 100)

    fun saveDrmBrightnessPercent(value: Int) {
        preferences.edit().putInt(KEY_DRM_BRIGHTNESS, value.coerceIn(0, 100)).apply()
    }

    /** Température du blanc pendant une vidéo protégée (DRM), en kelvins. */
    fun loadDrmWhiteKelvin(): Int =
        preferences.getInt(KEY_DRM_WHITE_KELVIN, DEFAULT_DRM_WHITE_KELVIN)
            .coerceIn(DRM_WHITE_KELVIN_RANGE)

    fun saveDrmWhiteKelvin(value: Int) {
        preferences.edit()
            .putInt(KEY_DRM_WHITE_KELVIN, value.coerceIn(DRM_WHITE_KELVIN_RANGE))
            .apply()
    }

    /** Remet les réglages de rendu (y compris la luminosité maximale) aux valeurs par défaut. */
    fun resetRenderingSettings() {
        preferences.edit()
            .remove(KEY_CAPTURE_MAX_BRIGHTNESS_PERCENT)
            .remove(KEY_SATURATION_GAIN_TENTHS)
            .remove(KEY_BRIGHT_PIXEL_WEIGHT_POWER)
            .remove(KEY_TOP_EDGE_PRIORITY)
            .remove(KEY_BRIGHTNESS_GAMMA_TENTHS)
            .remove(KEY_CAPTURE_4K_FPS)
            .remove(KEY_DRM_BRIGHTNESS)
            .remove(KEY_DRM_WHITE_KELVIN)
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
        /**
         * Pause par défaut : testé sur la TCL U49P6046, un film 4K HDR lague dès qu'un
         * écran virtuel de capture existe, même à 2 recopies/s ; seule sa suppression
         * garde le film fluide.
         */
        const val DEFAULT_CAPTURE_4K_FPS = 0
        val CAPTURE_4K_FPS_RANGE = 0..15
        private const val KEY_CAPTURE_4K_FPS = "capture_4k_fps"
        const val DEFAULT_DRM_BRIGHTNESS = 35
        /**
         * Blanc par défaut pendant les vidéos protégées : 5000 K. À faible luminosité
         * (~10 %), les LED de l'ampoule dérivent vers l'orange ; 3000-4000 K y
         * paraissaient orange, 5000 K donne un blanc correct (réglé à l'œil).
         */
        const val DEFAULT_DRM_WHITE_KELVIN = 5_000
        /** Plage de l'ampoule Shelly en mode blanc (CCT). */
        val DRM_WHITE_KELVIN_RANGE = 2_700..6_500
        private const val KEY_DRM_WHITE_KELVIN = "drm_white_kelvin"
        private const val KEY_DRM_BRIGHTNESS = "drm_brightness"
        const val DEFAULT_SATURATION_GAIN_TENTHS = 10
        val SATURATION_GAIN_TENTHS_RANGE = 5..20
        const val DEFAULT_BRIGHT_PIXEL_WEIGHT_POWER = 2
        val BRIGHT_PIXEL_WEIGHT_POWER_RANGE = 0..4
        const val DEFAULT_TOP_EDGE_PRIORITY = 2
        val TOP_EDGE_PRIORITY_RANGE = 0..4
        private const val KEY_TOP_EDGE_PRIORITY = "top_edge_priority"
        const val DEFAULT_BRIGHTNESS_GAMMA_TENTHS = 22
        val BRIGHTNESS_GAMMA_TENTHS_RANGE = 10..30
        private const val KEY_SATURATION_GAIN_TENTHS = "saturation_gain_tenths"
        private const val KEY_BRIGHT_PIXEL_WEIGHT_POWER = "bright_pixel_weight_power"
        private const val KEY_BRIGHTNESS_GAMMA_TENTHS = "brightness_gamma_tenths"
        private const val KEY_PENDING_RESTORE_HOST = "pending_restore_host"
        private const val KEY_PENDING_RESTORE_COMPONENT_ID = "pending_restore_component_id"
        private const val KEY_PENDING_RESTORE_STATUS = "pending_restore_status"
        private const val PREFERENCES_NAME = "shelly_local_settings"
        private const val KEY_HOST = "host"
        private const val KEY_RGB_CCT_COMPONENT_ID = "rgb_cct_component_id"
        private const val KEY_CAPTURE_MAX_BRIGHTNESS_PERCENT = "capture_max_brightness_percent"
        private const val DEFAULT_CAPTURE_MAX_BRIGHTNESS_PERCENT = 100
    }
}
