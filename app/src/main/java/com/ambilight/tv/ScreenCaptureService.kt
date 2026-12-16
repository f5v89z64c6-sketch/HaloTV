package com.ambilight.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.os.PowerManager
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
    private var displayWidth = 0
    private var displayHeight = 0
    private var displayDensity = 0
    private var workerThread: HandlerThread? = null
    private var frameCount = 0L
    private var intervalFrames = 0
    private var intervalStartMs = 0L
    private var stopped = false
    private val captureLock = Any()
    private var cachedTopBarHeight = 0
    private var cachedBottomBarHeight = 0
    private var frameBytes: ByteArray? = null
    private var captureHandler: Handler? = null
    private val settings by lazy { ShellyConfigStore(applicationContext) }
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
            // Pas d'écoute à chaque image : on lit la plus récente à la cadence de
            // l'ampoule (voir pollFrame). Entre deux lectures, les 2 tampons restent
            // occupés et le système saute les recopies de l'écran (4K HDR comprise),
            // au lieu de les refaire à chaque image du film. Approche reprise de
            // hyperion-android-reborn (HyperionScreenEncoder).
            captureHandler = handler

            projection!!.registerCallback(projectionCallback, handler)
            displayWidth = width
            displayHeight = height
            displayDensity = density
            createDisplay()
            handler.post(pollFrame)
            isRunning = true
            registerPowerReceiver()
            startVideoDetection()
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

    /** Largeur de la vidéo affichée (0 = aucune vidéo ou détection indisponible). */
    @Volatile private var videoWidth = 0
    /** Vidéo protégée (DRM) en lecture : invisible pour la capture (image noire). */
    @Volatile private var protectedVideoPlaying = false
    private var videoDetection: java.util.concurrent.ScheduledExecutorService? = null

    /**
     * Toutes les 3 s, regarde si une vidéo 4K est affichée (voir [VideoFormatDetector]).
     * Sans la permission DUMP, rien ne change : la capture suit l'ampoule.
     */
    private fun startVideoDetection() {
        val detector = VideoFormatDetector()
        if (!VideoFormatDetector.hasPermission(this)) {
            Log.i(TAG, "Détection 4K / DRM inactive (permission DUMP non accordée)")
            return
        }
        videoDetection = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "AmbilightVideoDetect").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }.also { executor ->
            executor.scheduleWithFixedDelay({
                val video = detector.currentVideo() ?: VideoInfo(0, false)
                if (video.protected != protectedVideoPlaying) {
                    protectedVideoPlaying = video.protected
                    Log.i(
                        TAG,
                        if (video.protected) {
                            "Vidéo protégée (DRM) détectée : capture en pause, blanc chaud à " +
                                settings.loadDrmBrightnessPercent() + " %"
                        } else {
                            "Fin de vidéo protégée : reprise de la capture"
                        }
                    )
                }
                val width = video.width
                val was4k = videoWidth >= VIDEO_4K_MIN_WIDTH
                val is4k = width >= VIDEO_4K_MIN_WIDTH
                videoWidth = width
                if (is4k != was4k) {
                    Log.i(
                        TAG,
                        if (is4k) {
                            "Vidéo 4K détectée (largeur $width) : capture à " +
                                settings.loadCapture4kFps() + "/s (0 = pause)"
                        } else {
                            "Fin de vidéo 4K : capture calée sur l’ampoule"
                        }
                    )
                }
            }, 0L, VIDEO_DETECTION_PERIOD_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    /** Crée l'écran virtuel qui reçoit la recopie (réduite) de l'écran. */
    private fun createDisplay() {
        val reader = imageReader ?: return
        virtualDisplay = projection?.createVirtualDisplay(
            "TVAmbilightCapture",
            displayWidth,
            displayHeight,
            displayDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            captureHandler
        )
    }

    private val pollFrame: Runnable = object : Runnable {
        override fun run() {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val protectedVideo = protectedVideoPlaying
            val playing4k = videoWidth >= VIDEO_4K_MIN_WIDTH
            // Vidéo DRM : la capture ne verrait qu'une image noire, on la met en pause
            // (comme le mode « pause » 4K) et l'ampoule passe en blanc chaud fixe.
            val fps4k = when {
                protectedVideo -> 0
                playing4k -> settings.loadCapture4kFps()
                else -> -1
            }
            if (protectedVideo) {
                ShellyController.sendWhite(
                    this@ScreenCaptureService,
                    settings.loadDrmWhiteKelvin(),
                    settings.loadDrmBrightnessPercent()
                )
            }
            synchronized(captureLock) {
                if (stopped) return
                // Vidéo 4K et réglage « pause » : l'écran virtuel est supprimé (le
                // système n'a plus aucun second écran à composer), puis recréé ensuite.
                if (fps4k == 0) {
                    if (virtualDisplay != null) {
                        virtualDisplay?.release()
                        virtualDisplay = null
                        Log.i(TAG, "Capture en pause (vidéo 4K ou protégée) : écran virtuel supprimé")
                    }
                } else if (virtualDisplay == null) {
                    createDisplay()
                    Log.i(TAG, "Reprise de la capture : écran virtuel recréé")
                }
                val image = if (fps4k == 0) null else try {
                    imageReader?.acquireLatestImage()
                } catch (error: IllegalStateException) {
                    null
                }
                if (image != null) {
                    try {
                        analysisStartNs = System.nanoTime()
                        analyze(image)
                    } finally {
                        image.close()
                    }
                }
            }
            val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
            val intervalMs = when {
                fps4k == 0 -> PAUSED_POLL_MS
                fps4k > 0 -> 1_000L / fps4k
                else -> ShellyController.currentCommandIntervalMs()
            }
            val delayMs = (intervalMs - elapsed).coerceAtLeast(1L)
            captureHandler?.postDelayed(this, delayMs)
        }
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
        // - teinte : moyenne pondérée par l'intensité et la saturation de chaque pixel
        //   (puissance réglable, 0 = moyenne simple), pour privilégier les couleurs vives ;
        // - luminosité : moyenne de la zone (rendu global de la scène).
        // Les deux suivent un dégradé vertical réglable : poids 1 en haut de l'image,
        // décroissant jusqu'au milieu de l'écran (bas de la zone analysée).
        val weightPower = settings.loadBrightPixelWeightPower()
        val middleRowWeight = 1f - TOP_EDGE_PRIORITY_STEP * settings.loadTopEdgePriority()
        fun analyzeZone(top: Int, bottom: Int): ZoneColor {
            var redTotal = 0f
            var greenTotal = 0f
            var blueTotal = 0f
            var weightedRed = 0f
            var weightedGreen = 0f
            var weightedBlue = 0f
            var weightTotal = 0f
            var rowWeightTotal = 0f
            val startY = top.coerceIn(contentTop, contentBottom)
            val endY = bottom.coerceIn(contentTop, contentBottom)
            val lastRow = (endY - 1 - startY).coerceAtLeast(1)
            for (y in startY until endY) {
                val rowOffset = y * rowStride
                val rowWeight = 1f - (1f - middleRowWeight) * (y - startY) / lastRow
                for (x in 0 until width) {
                    val offset = rowOffset + x * pixelStride
                    val red = SRGB_TO_LINEAR[channel(offset)]
                    val green = SRGB_TO_LINEAR[channel(offset + 1)]
                    val blue = SRGB_TO_LINEAR[channel(offset + 2)]
                    redTotal += red * rowWeight
                    greenTotal += green * rowWeight
                    blueTotal += blue * rowWeight
                    // Poids = intensité (canal le plus fort) ^ puissance × saturation.
                    // Pas la luminance : elle écrase le bleu (7 % du poids d'un blanc),
                    // si bien qu'1 % de texte blanc l'emportait sur un écran bleu à 99 %.
                    // La saturation fait aussi primer les couleurs franches sur les gris.
                    var weight = rowWeight
                    if (weightPower > 0) {
                        val maximum = maxOf(red, green, blue)
                        val minimum = minOf(red, green, blue)
                        repeat(weightPower) { weight *= maximum }
                        val saturation = if (maximum > 0f) (maximum - minimum) / maximum else 0f
                        weight *= NEUTRAL_PIXEL_WEIGHT + (1f - NEUTRAL_PIXEL_WEIGHT) * saturation
                    }
                    weightedRed += red * weight
                    weightedGreen += green * weight
                    weightedBlue += blue * weight
                    weightTotal += weight
                    rowWeightTotal += rowWeight
                }
            }
            if (rowWeightTotal <= 0f) return ZoneColor(Rgb(0, 0, 0), Rgb(0, 0, 0))
            val average = Rgb(
                linearToSrgb(redTotal / rowWeightTotal),
                linearToSrgb(greenTotal / rowWeightTotal),
                linearToSrgb(blueTotal / rowWeightTotal)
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
        // Image quasi noire (moyenne ≤ BLACK_AVERAGE_MAX) : éteinte aussi, sinon les
        // quelques points restants (logo, sous-titre) imposaient leur couleur et
        // l'ampoule clignotait de teintes vives sur un écran noir.
        val analyzedZone = if (isEntireContentBlack()) null else analyzeZone(contentTop, upperContentHalfBottom)
        val blackScreenDetected = analyzedZone == null ||
            maxOf(analyzedZone.average.red, analyzedZone.average.green, analyzedZone.average.blue) <= BLACK_AVERAGE_MAX
        val zone = if (blackScreenDetected) {
            ZoneColor(Rgb(0, 0, 0), Rgb(0, 0, 0))
        } else {
            analyzedZone!!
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

    /**
     * Mise en veille (écran éteint) ou extinction de la TV : arrêt propre de la capture
     * et restauration immédiate de l'ampoule. Un verrou de réveil de quelques secondes
     * empêche l'appareil de s'endormir avant que la commande de restauration parte.
     */
    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val reason = when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> "mise en veille de la TV"
                Intent.ACTION_SHUTDOWN -> "extinction de la TV"
                else -> return
            }
            Log.i(TAG, "Arrêt automatique : $reason")
            (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TVAmbilight:restore")
                .acquire(RESTORE_WAKE_LOCK_MS)
            stopCapture(fastRestore = true)
            stopSelf()
        }
    }
    private var powerReceiverRegistered = false

    private fun registerPowerReceiver() {
        if (powerReceiverRegistered) return
        registerReceiver(
            powerReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SHUTDOWN)
            }
        )
        powerReceiverRegistered = true
    }

    private fun stopCapture(fastRestore: Boolean = false) {
        synchronized(captureLock) {
            if (stopped) return
            stopped = true
            isRunning = false
            if (powerReceiverRegistered) {
                runCatching { unregisterReceiver(powerReceiver) }
                powerReceiverRegistered = false
            }
            ShellyController.onCaptureStopped(fastRestore)
            videoDetection?.shutdownNow()
            videoDetection = null
            captureHandler?.removeCallbacks(pollFrame)
            captureHandler = null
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
        /** Moyenne (sRGB 0..255, canal le plus fort) en dessous de laquelle l'image compte comme noire. */
        private const val BLACK_AVERAGE_MAX = 4
        /** Poids d'un pixel gris ou blanc relativement à une couleur pleinement saturée. */
        private const val NEUTRAL_PIXEL_WEIGHT = 0.25f
        /** Baisse du poids des lignes du milieu de l'écran par niveau de « priorité au haut ». */
        private const val TOP_EDGE_PRIORITY_STEP = 0.2f
        private const val CAPTURE_WIDTH = 160
        /** Largeur à partir de laquelle une vidéo est considérée comme 4K. */
        private const val VIDEO_4K_MIN_WIDTH = 2560
        private const val VIDEO_DETECTION_PERIOD_MS = 3_000L
        private const val PAUSED_POLL_MS = 500L
        private const val RESTORE_WAKE_LOCK_MS = 5_000L
        private const val MIN_BAR_ROWS = 2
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
