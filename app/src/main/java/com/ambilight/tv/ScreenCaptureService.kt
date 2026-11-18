package com.ambilight.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.util.Log
import kotlin.math.pow
import kotlin.math.roundToInt

private data class Rgb(val red: Int, val green: Int, val blue: Int)

/** Teinte pondérée vers les pixels lumineux, et moyenne simple pour la luminosité. */
private data class ZoneColor(val hueColor: Rgb, val average: Rgb)

class ScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var workerThread: HandlerThread? = null
    private var frameCount = 0L
    private var intervalFrames = 0
    private var intervalStartMs = 0L
    private var stopped = false
    private val captureLock = Any()
    private var cachedTopBarHeight = 0
    private var cachedBottomBarHeight = 0
    private var frameBytes: ByteArray? = null
    private var analysisStartNs = 0L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection révoquée ou arrêtée par le système")
            stopCapture()
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (projection != null) return START_NOT_STICKY
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, createNotification())
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        @Suppress("DEPRECATION")
        val resultData = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(metrics)
            // Écran virtuel réduit : le GPU fait la mise à l'échelle, le CPU n'analyse
            // plus que 160×90 pixels au lieu de 1920×1080.
            val width = CAPTURE_WIDTH
            val height = (CAPTURE_WIDTH.toLong() * metrics.heightPixels / metrics.widthPixels)
                .toInt()
                .coerceAtLeast(1)
            val density = (metrics.densityDpi.toLong() * CAPTURE_WIDTH / metrics.widthPixels)
                .toInt()
                .coerceAtLeast(1)

            workerThread = HandlerThread("AmbilightCapture").apply { start() }
            val handler = Handler(workerThread!!.looper)
            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader!!.setOnImageAvailableListener({ reader ->
                synchronized(captureLock) {
                    val image = reader.acquireLatestImage() ?: return@synchronized
                    try {
                        if (!stopped) {
                            analysisStartNs = System.nanoTime()
                            analyze(image)
                        }
                    } finally {
                        image.close()
                    }
                }
            }, handler)

            projection!!.registerCallback(projectionCallback, handler)
            virtualDisplay = projection!!.createVirtualDisplay(
                "TVAmbilightCapture",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader!!.surface,
                null,
                handler
            )
            isRunning = true
            Log.i(
                TAG,
                "Capture démarrée : écran ${metrics.widthPixels}x${metrics.heightPixels}, " +
                    "analyse en ${width}x${height}"
            )
        } catch (error: Exception) {
            Log.e(TAG, "Échec du démarrage de la capture", error)
            stopCapture()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun analyze(image: Image) {
        val plane = image.planes[0]
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height

        // Copie en un bloc de la petite image (≈ 57 Ko) au lieu d'un accès par pixel.
        val buffer = plane.buffer
        buffer.rewind()
        val byteCount = buffer.remaining()
        val pixels = frameBytes?.takeIf { it.size >= byteCount }
            ?: ByteArray(byteCount).also { frameBytes = it }
        buffer.get(pixels, 0, byteCount)

        fun channel(offset: Int): Int = pixels[offset].toInt() and 0xFF

        fun isBlackBarRow(y: Int): Boolean {
            val rowOffset = y * rowStride
            var nearBlackSamples = 0
            for (x in 0 until width) {
                val offset = rowOffset + x * pixelStride
                if (channel(offset) <= BLACK_CHANNEL_THRESHOLD &&
                    channel(offset + 1) <= BLACK_CHANNEL_THRESHOLD &&
                    channel(offset + 2) <= BLACK_CHANNEL_THRESHOLD
                ) {
                    nearBlackSamples++
                }
            }
            return nearBlackSamples * 100 >= width * BLACK_ROW_PERCENT
        }

        fun hasBrightContent(): Boolean {
            var brightSamples = 0
            var samples = 0
            for (row in 0 until LAYOUT_SAMPLE_ROWS) {
                val y = ((row * 2 + 1) * height) / (LAYOUT_SAMPLE_ROWS * 2)
                val rowOffset = y * rowStride
                for (column in 0 until LAYOUT_SAMPLE_COLUMNS) {
                    val x = ((column * 2 + 1) * width) / (LAYOUT_SAMPLE_COLUMNS * 2)
                    val offset = rowOffset + x * pixelStride
                    if (maxOf(channel(offset), channel(offset + 1), channel(offset + 2)) >
                        LAYOUT_BRIGHT_CHANNEL_THRESHOLD
                    ) {
                        brightSamples++
                    }
                    samples++
                }
            }
            return samples > 0 && brightSamples * 100 >= samples * BRIGHT_CONTENT_PERCENT
        }

        // Détection des bandes noires (letterbox) : inchangée sur le principe,
        // seuils exprimés en proportion de la hauteur de l'image réduite.
        val minimumBarHeight = (height / 100).coerceAtLeast(MIN_BAR_ROWS)
        val maximumBarHeight = height / 5
        val brightContent = hasBrightContent()
        val topEdgeIsBar = isBlackBarRow(0)
        val bottomEdgeIsBar = isBlackBarRow(height - 1)

        if (brightContent) {
            if (cachedTopBarHeight > 0 || cachedBottomBarHeight > 0) {
                if (!topEdgeIsBar && !bottomEdgeIsBar) {
                    cachedTopBarHeight = 0
                    cachedBottomBarHeight = 0
                    Log.i(TAG, "Image lumineuse sans bandes : cache des bandes effacé")
                }
            } else if (topEdgeIsBar || bottomEdgeIsBar) {
                var detectedTop = 0
                while (detectedTop < maximumBarHeight && isBlackBarRow(detectedTop)) {
                    detectedTop++
                }
                var detectedBottom = 0
                while (detectedBottom < maximumBarHeight &&
                    isBlackBarRow(height - 1 - detectedBottom)
                ) {
                    detectedBottom++
                }
                cachedTopBarHeight = detectedTop.takeIf { it >= minimumBarHeight } ?: 0
                cachedBottomBarHeight = detectedBottom.takeIf { it >= minimumBarHeight } ?: 0
                if (cachedTopBarHeight > 0 || cachedBottomBarHeight > 0) {
                    Log.i(
                        TAG,
                        "Bandes noires détectées : haut=$cachedTopBarHeight, bas=$cachedBottomBarHeight " +
                            "lignes sur $height"
                    )
                }
            }
        }

        val contentTop = cachedTopBarHeight
        val contentBottom = height - cachedBottomBarHeight
        val upperContentHalfBottom = contentTop + (contentBottom - contentTop) / 2

        // Calculs en lumière linéaire (et non sur les valeurs sRGB), puis ré-encodage sRGB.
        // - teinte : moyenne pondérée par la luminance de chaque pixel (puissance
        //   BRIGHT_PIXEL_WEIGHT_POWER), pour privilégier les zones lumineuses ;
        // - luminosité : moyenne simple de toute la zone (rendu global de la scène).
        fun analyzeZone(top: Int, bottom: Int): ZoneColor {
            var redTotal = 0f
            var greenTotal = 0f
            var blueTotal = 0f
            var weightedRed = 0f
            var weightedGreen = 0f
            var weightedBlue = 0f
            var weightTotal = 0f
            var count = 0
            val startY = top.coerceIn(contentTop, contentBottom)
            val endY = bottom.coerceIn(contentTop, contentBottom)
            for (y in startY until endY) {
                val rowOffset = y * rowStride
                for (x in 0 until width) {
                    val offset = rowOffset + x * pixelStride
                    val red = SRGB_TO_LINEAR[channel(offset)]
                    val green = SRGB_TO_LINEAR[channel(offset + 1)]
                    val blue = SRGB_TO_LINEAR[channel(offset + 2)]
                    redTotal += red
                    greenTotal += green
                    blueTotal += blue
                    val luminance = 0.2126f * red + 0.7152f * green + 0.0722f * blue
                    var weight = luminance
                    repeat(BRIGHT_PIXEL_WEIGHT_POWER - 1) { weight *= luminance }
                    weightedRed += red * weight
                    weightedGreen += green * weight
                    weightedBlue += blue * weight
                    weightTotal += weight
                    count++
                }
            }
            if (count == 0) return ZoneColor(Rgb(0, 0, 0), Rgb(0, 0, 0))
            val average = Rgb(
                linearToSrgb(redTotal / count),
                linearToSrgb(greenTotal / count),
                linearToSrgb(blueTotal / count)
            )
            val hueColor = if (weightTotal > 0f) {
                Rgb(
                    linearToSrgb(weightedRed / weightTotal),
                    linearToSrgb(weightedGreen / weightTotal),
                    linearToSrgb(weightedBlue / weightTotal)
                )
            } else {
                average
            }
            return ZoneColor(hueColor, average)
        }

        var blackSampleCount = 0
        fun isEntireContentBlack(): Boolean {
            for (row in 0 until BLACK_SCREEN_SAMPLE_ROWS) {
                val y = contentTop +
                    ((row * 2 + 1) * (contentBottom - contentTop)) / (BLACK_SCREEN_SAMPLE_ROWS * 2)
                val rowOffset = y * rowStride
                for (column in 0 until BLACK_SCREEN_SAMPLE_COLUMNS) {
                    val x = ((column * 2 + 1) * width) / (BLACK_SCREEN_SAMPLE_COLUMNS * 2)
                    val offset = rowOffset + x * pixelStride
                    if (channel(offset) == 0 && channel(offset + 1) == 0 && channel(offset + 2) == 0) {
                        blackSampleCount++
                    }
                }
            }
            return blackSampleCount >= BLACK_SCREEN_MIN_BLACK_SAMPLES
        }

        // Plus de lissage côté application : la transition de l'ampoule, calée sur
        // l'intervalle entre commandes, assure seule la douceur des changements.
        val blackScreenDetected = isEntireContentBlack()
        val zone = if (blackScreenDetected) {
            ZoneColor(Rgb(0, 0, 0), Rgb(0, 0, 0))
        } else {
            analyzeZone(contentTop, upperContentHalfBottom)
        }
        val topColor = zone.hueColor
        val average = zone.average
        ShellyController.sendRgb(
            this,
            topColor.red,
            topColor.green,
            topColor.blue,
            brightnessLevel = maxOf(average.red, average.green, average.blue),
            screenIsBlack = blackScreenDetected
        )

        frameCount++
        intervalFrames++
        val now = System.currentTimeMillis()
        if (intervalStartMs == 0L) intervalStartMs = now
        val elapsed = now - intervalStartMs
        if (elapsed >= 1_000L) {
            val fps = intervalFrames * 1000f / elapsed
            Log.i(
                TAG,
                "image=" + width + "x" + height +
                    ", teinte=(" + topColor.red + "," + topColor.green + "," + topColor.blue + ")" +
                    ", moyenne=(" + average.red + "," + average.green + "," + average.blue + ")" +
                    ", écran noir=" + blackScreenDetected +
                    ", points noirs=$blackSampleCount/$BLACK_SCREEN_SAMPLE_COUNT" +
                    ", bandes haut/bas=" + cachedTopBarHeight + "/" + cachedBottomBarHeight +
                    " lignes, analyse=" + (System.nanoTime() - analysisStartNs) / 1_000 + "µs" +
                    ", fps=" + "%.2f".format(java.util.Locale.US, fps) + ", total=" + frameCount
            )
            intervalFrames = 0
            intervalStartMs = now
        }
    }

    private fun linearToSrgb(linear: Float): Int {
        val value = if (linear <= 0.0031308f) {
            linear * 12.92f
        } else {
            1.055f * linear.toDouble().pow(1.0 / 2.4).toFloat() - 0.055f
        }
        return (value * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun createNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Capture d'écran Ambilight",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Capture d'écran active pour le test Ambilight" }
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
        @Suppress("DEPRECATION")
        return Notification.Builder(this)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Capture Ambilight active")
            .setContentText("Analyse des couleurs de l'écran")
            .setOngoing(true)
            .setWhen(System.currentTimeMillis())
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) setChannelId(CHANNEL_ID)
            }
            .build()
    }

    private fun stopCapture() {
        synchronized(captureLock) {
            if (stopped) return
            stopped = true
            isRunning = false
            ShellyController.onCaptureStopped()
            virtualDisplay?.release()
            virtualDisplay = null
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
            imageReader = null
            projection?.unregisterCallback(projectionCallback)
            projection?.stop()
            projection = null
            workerThread?.quitSafely()
            workerThread = null
            Log.i(TAG, "Capture arrêtée, total=$frameCount")
        }
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val EXTRA_RESULT_CODE = "projection_result_code"
        const val EXTRA_RESULT_DATA = "projection_result_data"
        const val TAG = "AmbilightCapture"
        private const val CHANNEL_ID = "ambilight_capture"
        private const val NOTIFICATION_ID = 2601
        private const val BLACK_CHANNEL_THRESHOLD = 22
        private const val BLACK_ROW_PERCENT = 98
        private const val BLACK_SCREEN_SAMPLE_COLUMNS = 32
        private const val BLACK_SCREEN_SAMPLE_ROWS = 18
        private const val BLACK_SCREEN_SAMPLE_COUNT =
            BLACK_SCREEN_SAMPLE_COLUMNS * BLACK_SCREEN_SAMPLE_ROWS
        private const val BLACK_SCREEN_MIN_BLACK_SAMPLES = 560
        private const val CAPTURE_WIDTH = 160
        private const val MIN_BAR_ROWS = 2
        /**
         * Poids des pixels lumineux dans le calcul de la teinte : 1 = proportionnel à
         * la luminance, 2 = au carré (zones claires nettement prioritaires). Minimum 1.
         */
        private const val BRIGHT_PIXEL_WEIGHT_POWER = 2
        private val SRGB_TO_LINEAR = FloatArray(256) { index ->
            val value = index / 255.0
            (if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)).toFloat()
        }
        private const val LAYOUT_BRIGHT_CHANNEL_THRESHOLD = 121
        private const val LAYOUT_SAMPLE_COLUMNS = 16
        private const val LAYOUT_SAMPLE_ROWS = 9
        private const val BRIGHT_CONTENT_PERCENT = 5
        @Volatile var isRunning = false
            private set
    }
}
