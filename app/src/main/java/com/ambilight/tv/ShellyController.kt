package com.ambilight.tv

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.pow
import kotlin.math.roundToInt

object ShellyController {
    private const val TAG = "AmbilightShelly"

    /** Intervalle minimal entre deux commandes (100 ms = 10 commandes/s). */
    private const val MIN_COMMAND_INTERVAL_MS = 100L

    /**
     * Délai d'attente de la réponse à une commande. Au-delà, la commande est
     * abandonnée et on passe à la couleur suivante, sans couper la connexion.
     */
    private const val RESPONSE_TIMEOUT_MS = 300L

    /** Nombre de délais dépassés consécutifs avant de rouvrir la connexion. */
    private const val MAX_CONSECUTIVE_TIMEOUTS = 4

    private const val INITIAL_RECONNECT_DELAY_MS = 250L
    private const val MAX_RECONNECT_DELAY_MS = 5_000L

    /**
     * Durées de transition essayées dans l'ordre. La plus courte suit le rythme des
     * commandes; si la Shelly la refuse (erreur -103), on passe à la suivante.
     */
    private val TRANSITION_CANDIDATES_SECONDS = doubleArrayOf(0.1, 0.2, 0.3, 0.5)
    private const val RPC_ERROR_INVALID_ARGUMENT = -103

    /**
     * Exposant appliqué à la luminosité. Les valeurs d'écran sont encodées en gamma
     * (sRGB ≈ 2,2) : un gris à 128 ne représente qu'environ 22 % de lumière.
     * Baisser cette valeur (ex. 1,6) éclaire davantage les scènes sombres.
     */
    internal const val BRIGHTNESS_GAMMA = 2.2

    private data class Target(
        val host: String,
        val componentId: Int,
        val red: Int,
        val green: Int,
        val blue: Int,
        val brightnessPercent: Int,
        val screenIsBlack: Boolean
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ShellyCommand").apply { isDaemon = true }
    }
    private val latestTarget = AtomicReference<Target?>()
    private val workerScheduled = AtomicBoolean(false)
    @Volatile private var configStore: ShellyConfigStore? = null

    // État accédé uniquement depuis le thread ShellyCommand.
    private var commandSocket: ShellyRpcWebSocket? = null
    private var commandSocketHost: String? = null
    private var lastSuccessfulTarget: Target? = null
    private var lastAttemptAtMs = 0L
    private var consecutiveTimeouts = 0
    private var reconnectDelayMs = 0L
    private var reconnectAtMs = 0L
    private var transitionIndex = 0
    private var droppedCommands = 0

    fun sendRgb(
        context: Context,
        red: Int,
        green: Int,
        blue: Int,
        screenIsBlack: Boolean
    ) {
        val settings = configStore ?: ShellyConfigStore(context.applicationContext).also {
            configStore = it
        }
        val host = settings.loadHost()
        val componentId = settings.loadRgbCctComponentId()
        if (host.isBlank() || componentId < 0) return

        val calibrated = ShellyColorCalibration.correct(red, green, blue)
        val sourceMaximumChannel = maxOf(red, green, blue).coerceIn(0, 255)
        val calibratedMaximumChannel = maxOf(
            calibrated.red,
            calibrated.green,
            calibrated.blue
        ).coerceIn(0, 255)
        val brightnessPercent = captureBrightnessPercent(
            sourceMaximumChannel,
            settings.loadCaptureMaxBrightnessPercent()
        )
        val outputIsOff = screenIsBlack || brightnessPercent == null
        val normalizedScale = if (calibratedMaximumChannel == 0) {
            1f
        } else {
            255f / calibratedMaximumChannel
        }
        latestTarget.set(
            Target(
                host = host,
                componentId = componentId,
                red = if (outputIsOff) 0 else {
                    (calibrated.red * normalizedScale).toInt().coerceIn(0, 255)
                },
                green = if (outputIsOff) 0 else {
                    (calibrated.green * normalizedScale).toInt().coerceIn(0, 255)
                },
                blue = if (outputIsOff) 0 else {
                    (calibrated.blue * normalizedScale).toInt().coerceIn(0, 255)
                },
                brightnessPercent = brightnessPercent ?: 1,
                screenIsBlack = outputIsOff
            )
        )
        scheduleWorker()
    }

    /**
     * Convertit la valeur maximale d'un canal écran (encodée en gamma) en
     * luminosité Shelly, proportionnelle à la lumière réellement émise par l'écran.
     */
    internal fun captureBrightnessPercent(
        sourceMaximumChannel: Int,
        maximumBrightnessPercent: Int
    ): Int? {
        val brightnessLimit = maximumBrightnessPercent.coerceIn(0, 100)
        if (brightnessLimit == 0) return null

        val linearLight = (sourceMaximumChannel.coerceIn(0, 255) / 255.0).pow(BRIGHTNESS_GAMMA)
        return (linearLight * brightnessLimit)
            .roundToInt()
            .coerceIn(1, brightnessLimit)
    }

    fun onCaptureStopped() {
        latestTarget.set(null)
        executor.execute {
            closeCommandSocket()
            lastSuccessfulTarget = null
            lastAttemptAtMs = 0L
            consecutiveTimeouts = 0
            reconnectDelayMs = 0L
            reconnectAtMs = 0L
            droppedCommands = 0
        }
    }

    private fun scheduleWorker() {
        if (workerScheduled.compareAndSet(false, true)) {
            executor.execute(::sendLatestTargets)
        }
    }

    private fun sendLatestTargets() {
        try {
            while (true) {
                var target = latestTarget.getAndSet(null) ?: break
                if (target == lastSuccessfulTarget) continue

                val now = SystemClock.elapsedRealtime()
                val waitMs = maxOf(
                    MIN_COMMAND_INTERVAL_MS - (now - lastAttemptAtMs),
                    reconnectAtMs - now
                )
                if (waitMs > 0L) {
                    try {
                        Thread.sleep(waitMs)
                    } catch (error: InterruptedException) {
                        Thread.currentThread().interrupt()
                        Log.w(TAG, "Interrompu avant l’envoi de la dernière couleur", error)
                        return
                    }
                    target = latestTarget.getAndSet(null) ?: target
                    if (target == lastSuccessfulTarget) continue
                }

                lastAttemptAtMs = SystemClock.elapsedRealtime()
                sendTarget(target)
            }
        } finally {
            workerScheduled.set(false)
            if (latestTarget.get() != null) scheduleWorker()
        }
    }

    private fun sendTarget(target: Target) {
        val transitionSeconds = TRANSITION_CANDIDATES_SECONDS[transitionIndex]
        val socket = try {
            getCommandSocket(target.host)
        } catch (error: Exception) {
            onConnectionLost(target, "Connexion WebSocket impossible", error)
            return
        }

        try {
            socket.call(
                "RGBCCT.Set",
                ShellyApi.rgbSetParams(
                    target.componentId,
                    target.red,
                    target.green,
                    target.blue,
                    target.brightnessPercent,
                    target.screenIsBlack,
                    transitionDurationSeconds = transitionSeconds
                ),
                timeoutMilliseconds = RESPONSE_TIMEOUT_MS
            )
            lastSuccessfulTarget = target
            consecutiveTimeouts = 0
            reconnectDelayMs = 0L
            reconnectAtMs = 0L
            if (droppedCommands > 0) {
                Log.i(TAG, "Shelly de nouveau réactive après $droppedCommands commande(s) sans réponse")
                droppedCommands = 0
            }
            Log.d(
                TAG,
                if (target.screenIsBlack) {
                    "RGB off accepté par la Shelly"
                } else {
                    "RGB (${target.red},${target.green},${target.blue}) " +
                        "à ${target.brightnessPercent}% accepté par la Shelly"
                }
            )
        } catch (error: ShellyRpcTimeoutException) {
            // Réponse en retard : on n'attend pas, la couleur suivante partira au
            // prochain créneau. La connexion n'est rouverte qu'après plusieurs échecs.
            lastSuccessfulTarget = null
            consecutiveTimeouts++
            droppedCommands++
            requeueIfIdle(target)
            if (socket.isBroken || consecutiveTimeouts >= MAX_CONSECUTIVE_TIMEOUTS) {
                onConnectionLost(
                    target,
                    "$consecutiveTimeouts réponse(s) manquante(s) d’affilée",
                    error
                )
            } else {
                Log.w(TAG, "Commande sans réponse en ${RESPONSE_TIMEOUT_MS}ms, on continue")
            }
        } catch (error: ShellyRpcErrorException) {
            lastSuccessfulTarget = null
            if (error.code == RPC_ERROR_INVALID_ARGUMENT &&
                transitionIndex < TRANSITION_CANDIDATES_SECONDS.lastIndex
            ) {
                transitionIndex++
                Log.w(
                    TAG,
                    "Transition de ${transitionSeconds}s refusée par la Shelly; " +
                        "essai avec ${TRANSITION_CANDIDATES_SECONDS[transitionIndex]}s",
                    error
                )
                requeueIfIdle(target)
            } else {
                Log.e(TAG, "Commande RGB refusée par la Shelly", error)
            }
        } catch (error: Exception) {
            onConnectionLost(target, "Connexion WebSocket interrompue", error)
        }
    }

    private fun onConnectionLost(target: Target, reason: String, error: Exception) {
        closeCommandSocket()
        lastSuccessfulTarget = null
        consecutiveTimeouts = 0
        reconnectDelayMs = if (reconnectDelayMs == 0L) {
            INITIAL_RECONNECT_DELAY_MS
        } else {
            (reconnectDelayMs * 2).coerceAtMost(MAX_RECONNECT_DELAY_MS)
        }
        reconnectAtMs = SystemClock.elapsedRealtime() + reconnectDelayMs
        requeueIfIdle(target)
        Log.e(TAG, "$reason; reconnexion dans ${reconnectDelayMs}ms", error)
    }

    /** Remet la cible en file si aucune couleur plus récente n'est arrivée entre-temps. */
    private fun requeueIfIdle(target: Target) {
        latestTarget.compareAndSet(null, target)
    }

    private fun getCommandSocket(host: String): ShellyRpcWebSocket {
        if (commandSocketHost != host || commandSocket?.isBroken == true) closeCommandSocket()
        return commandSocket ?: ShellyRpcWebSocket(host).also {
            commandSocket = it
            commandSocketHost = host
            Log.i(TAG, "WebSocket Shelly connecté en ${it.connectionLatencyMilliseconds}ms")
        }
    }

    private fun closeCommandSocket() {
        val socket = commandSocket
        commandSocket = null
        commandSocketHost = null
        if (socket != null) {
            try {
                socket.close()
            } catch (error: Exception) {
                Log.w(TAG, "Échec de fermeture du WebSocket Shelly", error)
            }
        }
    }
}
