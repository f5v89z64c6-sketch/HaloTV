package com.ambilight.tv

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Envoie la couleur courante à la Shelly.
 *
 * Transport préféré : RPC UDP (activé sur l'ampoule via Sys.SetConfig rpc_udp). Les
 * commandes partent sans attendre de réponse ; la cadence s'ajuste toute seule selon
 * le taux de réponses reçues, pour trouver le maximum que l'ampoule accepte.
 * Repli : WebSocket avec attente de réponse, si l'UDP n'est pas activé.
 */
object ShellyController {
    private const val TAG = "AmbilightShelly"

    // --- WebSocket (repli) ---
    /** Intervalle entre deux commandes en WebSocket (100 ms = 10 commandes/s). */
    private const val WEBSOCKET_COMMAND_INTERVAL_MS = 100L
    /** Délai d'attente d'une réponse WebSocket avant de passer à la couleur suivante. */
    private const val RESPONSE_TIMEOUT_MS = 300L
    /** Nombre de délais dépassés consécutifs avant de rouvrir la connexion WebSocket. */
    private const val MAX_CONSECUTIVE_TIMEOUTS = 4
    private const val INITIAL_RECONNECT_DELAY_MS = 250L
    private const val MAX_RECONNECT_DELAY_MS = 5_000L

    // --- UDP ---
    /**
     * Intervalle de départ, plancher et plafond de la cadence UDP adaptative.
     * Mesuré sur la Multicolor Bulb Gen3 : ≈ 12 commandes/s soutenues ; au-delà,
     * l'ampoule met les commandes en file (réponse 300-600 ms) puis en perd.
     */
    private const val UDP_START_INTERVAL_MS = 80L
    private const val UDP_MIN_INTERVAL_MS = 65L
    private const val UDP_MAX_INTERVAL_MS = 150L
    /**
     * Temps de réponse moyen au-delà duquel on considère que l'ampoule sature
     * (au repos ≈ 28 ms). Ralentir dès ce signal évite la file d'attente, donc le
     * retard visible de la lumière, bien avant que des commandes soient perdues.
     */
    private const val UDP_CONGESTION_ROUND_TRIP_MS = 70L
    /** En dessous de ce temps de réponse moyen, l'ampoule a de la marge : on accélère. */
    private const val UDP_FAST_ROUND_TRIP_MS = 45L
    /** Pas d'accélération par seconde sans saturation. */
    private const val UDP_SPEEDUP_STEP_MS = 5L
    /** Une commande sans réponse après ce délai est comptée comme perdue. */
    private const val UDP_LOSS_TIMEOUT_MS = 500L
    private const val UDP_TICK_MS = 250L

    /**
     * Durées de transition essayées dans l'ordre. La Shelly Multicolor Bulb Gen3
     * impose 0,5 s minimum (erreur -103 en dessous) : la liste reste adaptative au
     * cas où un futur firmware accepte moins.
     */
    private val TRANSITION_CANDIDATES_SECONDS = doubleArrayOf(0.1, 0.2, 0.3, 0.5)
    private const val RPC_ERROR_INVALID_ARGUMENT = -103

    /**
     * Exposant par défaut appliqué à la luminosité (réglable dans les paramètres).
     * Les valeurs d'écran sont encodées en gamma (sRGB ≈ 2,2) : un gris à 128 ne
     * représente qu'environ 22 % de lumière. Une valeur plus basse éclaire davantage
     * les scènes sombres.
     */
    internal const val DEFAULT_BRIGHTNESS_GAMMA = 2.2

    /** État de l'ampoule lu juste avant la première commande de la capture. */
    private data class SavedLightState(
        val host: String,
        val componentId: Int,
        val status: org.json.JSONObject
    )

    /** Attente avant restauration : laisse l'ampoule vider sa file de commandes UDP. */
    private const val RESTORE_DELAY_MS = 700L
    private const val RESTORE_TRANSITION_SECONDS = 1.0
    /** Attente minimale avant restauration lors d'une mise en veille. */
    private const val FAST_RESTORE_DELAY_MS = 150L

    private data class Target(
        val host: String,
        val componentId: Int,
        val red: Int,
        val green: Int,
        val blue: Int,
        val brightnessPercent: Int,
        val screenIsBlack: Boolean,
        /** > 0 : blanc fixe à cette température (mode CCT) au lieu d'une couleur RGB. */
        val whiteKelvin: Int = 0
    )

    private fun commandParams(target: Target, transitionSeconds: Double): org.json.JSONObject =
        if (target.whiteKelvin > 0 && !target.screenIsBlack) {
            ShellyApi.cctSetParams(
                target.componentId,
                target.whiteKelvin,
                target.brightnessPercent,
                transitionSeconds
            )
        } else {
            ShellyApi.rgbSetParams(
                target.componentId,
                target.red,
                target.green,
                target.blue,
                target.brightnessPercent,
                target.screenIsBlack,
                transitionDurationSeconds = transitionSeconds
            )
        }

    /**
     * Éclairage fixe en blanc (ex. pendant une vidéo protégée par DRM, invisible pour
     * la capture). Luminosité 0 = ampoule éteinte.
     */
    fun sendWhite(context: Context, temperatureKelvin: Int, brightnessPercent: Int) {
        val settings = configStore ?: ShellyConfigStore(context.applicationContext).also {
            configStore = it
        }
        val host = settings.loadHost()
        val componentId = settings.loadRgbCctComponentId()
        if (host.isBlank() || componentId < 0) return
        latestTarget.set(
            Target(
                host = host,
                componentId = componentId,
                red = 0,
                green = 0,
                blue = 0,
                brightnessPercent = brightnessPercent.coerceIn(1, 100),
                screenIsBlack = brightnessPercent <= 0,
                whiteKelvin = temperatureKelvin
            )
        )
        scheduleWorker()
    }

    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "ShellyCommand").apply { isDaemon = true }
    }
    private val latestTarget = AtomicReference<Target?>()
    private val workerScheduled = AtomicBoolean(false)
    @Volatile private var configStore: ShellyConfigStore? = null

    // État accédé uniquement depuis le thread ShellyCommand.
    private var lastSuccessfulTarget: Target? = null
    private var lastAttemptAtMs = 0L
    private var transitionIndex = 0
    private var resolvedHost: String? = null
    private var savedLightState: SavedLightState? = null
    @Volatile private var udpPort: Int? = null

    private var commandSocket: ShellyRpcWebSocket? = null
    private var commandSocketHost: String? = null
    private var consecutiveTimeouts = 0
    private var reconnectDelayMs = 0L
    private var reconnectAtMs = 0L
    private var droppedCommands = 0

    private var udp: ShellyRpcUdp? = null
    private var udpTick: ScheduledFuture<*>? = null
    @Volatile private var udpIntervalMs = UDP_START_INTERVAL_MS
    private val udpPendingTargets = HashMap<Long, Target>()
    private var lastSentTarget: Target? = null
    private var lastSentId = 0L
    private var statsStartMs = 0L
    private var statsSent = 0
    private var statsAcked = 0
    private var statsLost = 0
    private var statsErrors = 0
    private var statsRoundTripTotalMs = 0L
    private var statsRoundTripMaxMs = 0L

    /**
     * @param red, green, blue couleur à reproduire (seule la teinte et la saturation
     * comptent : elle est renormalisée après calibration).
     * @param brightnessLevel niveau 0..255 (encodé sRGB) qui fixe la luminosité.
     */
    fun sendRgb(
        context: Context,
        red: Int,
        green: Int,
        blue: Int,
        brightnessLevel: Int,
        screenIsBlack: Boolean
    ) {
        val settings = configStore ?: ShellyConfigStore(context.applicationContext).also {
            configStore = it
        }
        val host = settings.loadHost()
        val componentId = settings.loadRgbCctComponentId()
        if (host.isBlank() || componentId < 0) return

        val calibrated = ShellyColorCalibration.correct(
            red,
            green,
            blue,
            saturationGain = settings.loadSaturationGainTenths() / 10f
        )
        val calibratedMaximumChannel = maxOf(
            calibrated.red,
            calibrated.green,
            calibrated.blue
        ).coerceIn(0, 255)
        val brightnessPercent = captureBrightnessPercent(
            brightnessLevel,
            settings.loadCaptureMaxBrightnessPercent(),
            gamma = settings.loadBrightnessGammaTenths() / 10.0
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
     * Intervalle actuel entre deux commandes envoyées à l'ampoule : la capture s'y cale
     * pour ne lire l'écran qu'au rythme où l'ampoule peut suivre.
     */
    fun currentCommandIntervalMs(): Long =
        if (udpPort != null) udpIntervalMs else WEBSOCKET_COMMAND_INTERVAL_MS

    /**
     * Convertit un niveau écran (encodé en gamma) en luminosité Shelly,
     * proportionnelle à la lumière réellement émise par l'écran.
     */
    internal fun captureBrightnessPercent(
        sourceMaximumChannel: Int,
        maximumBrightnessPercent: Int,
        gamma: Double = DEFAULT_BRIGHTNESS_GAMMA
    ): Int? {
        val brightnessLimit = maximumBrightnessPercent.coerceIn(0, 100)
        if (brightnessLimit == 0) return null

        val linearLight = (sourceMaximumChannel.coerceIn(0, 255) / 255.0).pow(gamma)
        return (linearLight * brightnessLimit)
            .roundToInt()
            .coerceIn(1, brightnessLimit)
    }

    /**
     * @param fastRestore restauration sans attendre (mise en veille / extinction : il
     * reste peu de temps avant que le Wi-Fi ou l'appareil ne s'arrête).
     */
    fun onCaptureStopped(fastRestore: Boolean = false) {
        latestTarget.set(null)
        executor.execute {
            closeCommandSocket()
            closeUdp()
            lastSuccessfulTarget = null
            lastAttemptAtMs = 0L
            consecutiveTimeouts = 0
            reconnectDelayMs = 0L
            reconnectAtMs = 0L
            droppedCommands = 0
            resolvedHost = null
            udpPort = null
            restoreLightState(if (fastRestore) FAST_RESTORE_DELAY_MS else RESTORE_DELAY_MS)
        }
    }

    /**
     * Lit et mémorise l'état de l'ampoule avant que la capture ne la pilote.
     * L'état est aussi enregistré sur disque : si l'app est tuée en pleine capture,
     * il sera réappliqué au lancement suivant (voir [restorePendingLightState]).
     */
    private fun saveLightState(host: String, componentId: Int) {
        if (savedLightState?.host == host) return
        val store = configStore
        // Un état d'origine jamais restauré (app tuée) reste la référence : l'ampoule
        // affiche encore une couleur de film, qu'il ne faut pas prendre pour l'original.
        val pending = store?.loadPendingLightRestore()
        if (pending != null && pending.host == host && pending.componentId == componentId) {
            savedLightState = runCatching {
                SavedLightState(host, componentId, org.json.JSONObject(pending.statusJson))
            }.getOrNull()
            if (savedLightState != null) {
                Log.i(TAG, "État d’origine non restauré retrouvé, conservé : ${pending.statusJson}")
                return
            }
        }
        savedLightState = try {
            val status = ShellyApi.getLightStatus(host, componentId)
            Log.i(TAG, "État de l’ampoule mémorisé avant capture : $status")
            store?.savePendingLightRestore(host, componentId, status.toString())
            SavedLightState(host, componentId, status)
        } catch (error: Exception) {
            Log.w(TAG, "Impossible de lire l’état de l’ampoule; pas de restauration à l’arrêt", error)
            null
        }
    }

    /**
     * Au lancement de l'app : si un état d'origine n'a jamais été restauré (app tuée
     * pendant une capture), le réappliquer. Sans effet si une capture tourne.
     */
    fun restorePendingLightState(context: Context) {
        val store = configStore ?: ShellyConfigStore(context.applicationContext).also {
            configStore = it
        }
        executor.execute {
            if (resolvedHost != null || savedLightState != null) return@execute
            val pending = store.loadPendingLightRestore() ?: return@execute
            Log.i(TAG, "Capture précédente interrompue sans restauration : remise de l’ampoule")
            savedLightState = runCatching {
                SavedLightState(
                    pending.host,
                    pending.componentId,
                    org.json.JSONObject(pending.statusJson)
                )
            }.getOrNull()
            if (savedLightState == null) {
                store.clearPendingLightRestore()
                return@execute
            }
            restoreLightState(delayMs = 0L)
        }
    }

    /** Remet l'ampoule dans l'état mémorisé au démarrage de la capture. */
    private fun restoreLightState(delayMs: Long = RESTORE_DELAY_MS) {
        val saved = savedLightState ?: return
        savedLightState = null
        if (delayMs > 0L) {
            try {
                Thread.sleep(delayMs)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        val params = ShellyApi.restoreParams(
            saved.componentId,
            saved.status,
            RESTORE_TRANSITION_SECONDS
        )
        repeat(2) { attempt ->
            try {
                ShellyApi.setLight(saved.host, params)
                configStore?.clearPendingLightRestore()
                Log.i(TAG, "Ampoule remise dans son état d’avant capture : $params")
                return
            } catch (error: Exception) {
                Log.w(TAG, "Restauration de l’ampoule échouée (essai ${attempt + 1}/2)", error)
            }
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
                resolveTransport(target.host)
                saveLightState(target.host, target.componentId)
                if (isAlreadyDelivered(target)) continue

                val now = SystemClock.elapsedRealtime()
                val intervalMs = if (udpPort != null) udpIntervalMs else WEBSOCKET_COMMAND_INTERVAL_MS
                val waitMs = maxOf(intervalMs - (now - lastAttemptAtMs), reconnectAtMs - now)
                if (waitMs > 0L) {
                    try {
                        Thread.sleep(waitMs)
                    } catch (error: InterruptedException) {
                        Thread.currentThread().interrupt()
                        Log.w(TAG, "Interrompu avant l’envoi de la dernière couleur", error)
                        return
                    }
                    target = latestTarget.getAndSet(null) ?: target
                    if (isAlreadyDelivered(target)) continue
                }

                lastAttemptAtMs = SystemClock.elapsedRealtime()
                if (udpPort != null) sendTargetUdp(target) else sendTargetWebSocket(target)
            }
        } finally {
            workerScheduled.set(false)
            if (latestTarget.get() != null) scheduleWorker()
        }
    }

    private fun isAlreadyDelivered(target: Target): Boolean =
        target == lastSuccessfulTarget ||
            (udpPort != null && target == lastSentTarget && lastSentId in udpPendingTargets)

    /** Détermine une fois par capture si l'UDP est activé sur l'ampoule. */
    private fun resolveTransport(host: String) {
        if (resolvedHost == host) return
        closeUdp()
        closeCommandSocket()
        resolvedHost = host
        udpPort = try {
            ShellyApi.getUdpRpcPort(host)
        } catch (error: Exception) {
            Log.w(TAG, "Lecture de la config UDP impossible, repli WebSocket", error)
            null
        }
        if (udpPort != null) {
            Log.i(TAG, "Transport UDP (port $udpPort), cadence de départ ${udpIntervalMs}ms")
        } else {
            Log.i(TAG, "RPC UDP non activé sur la Shelly : transport WebSocket")
        }
    }

    // ---------------------------------------------------------------- UDP

    private fun sendTargetUdp(target: Target) {
        val client = try {
            getUdp(target.host)
        } catch (error: Exception) {
            Log.e(TAG, "Ouverture UDP impossible, repli WebSocket", error)
            udpPort = null
            requeueIfIdle(target)
            return
        }
        try {
            val requestId = client.send(
                "RGBCCT.Set",
                commandParams(target, TRANSITION_CANDIDATES_SECONDS[transitionIndex])
            )
            udpPendingTargets[requestId] = target
            lastSentTarget = target
            lastSentId = requestId
            statsSent++
        } catch (error: Exception) {
            Log.e(TAG, "Envoi UDP échoué", error)
            closeUdp()
            requeueIfIdle(target)
        }
    }

    private fun getUdp(host: String): ShellyRpcUdp {
        udp?.let { return it }
        val port = udpPort ?: error("port UDP inconnu")
        val client = ShellyRpcUdp(ShellyApi.hostName(host), port) { id, roundTripMs, code, message ->
            executor.execute { onUdpResponse(id, roundTripMs, code, message) }
        }
        udp = client
        udpIntervalMs = UDP_START_INTERVAL_MS
        resetUdpStats()
        udpTick = executor.scheduleWithFixedDelay(
            ::onUdpTick,
            UDP_TICK_MS,
            UDP_TICK_MS,
            TimeUnit.MILLISECONDS
        )
        return client
    }

    private fun onUdpResponse(requestId: Long, roundTripMs: Long, errorCode: Int?, errorMessage: String?) {
        val target = udpPendingTargets.remove(requestId) ?: return
        if (errorCode != null) {
            statsErrors++
            if (errorCode == RPC_ERROR_INVALID_ARGUMENT &&
                transitionIndex < TRANSITION_CANDIDATES_SECONDS.lastIndex
            ) {
                transitionIndex++
                Log.w(
                    TAG,
                    "Transition refusée par la Shelly ($errorMessage); " +
                        "essai avec ${TRANSITION_CANDIDATES_SECONDS[transitionIndex]}s"
                )
                requeueIfIdle(target)
                scheduleWorker()
            } else {
                Log.e(TAG, "Commande UDP refusée par la Shelly : $errorCode $errorMessage")
            }
            return
        }
        statsAcked++
        statsRoundTripTotalMs += roundTripMs
        if (roundTripMs > statsRoundTripMaxMs) statsRoundTripMaxMs = roundTripMs
        // Ne pas « reculer » : une réponse tardive à une ancienne commande ne doit pas
        // faire croire que la couleur actuelle est déjà appliquée.
        if (requestId == lastSentId) lastSuccessfulTarget = target
    }

    private fun onUdpTick() {
        val client = udp ?: return
        for (id in client.expireUnanswered(UDP_LOSS_TIMEOUT_MS)) {
            val target = udpPendingTargets.remove(id) ?: continue
            statsLost++
            // Dernière couleur perdue et image fixe : on la renvoie, sinon l'ampoule
            // resterait sur une couleur périmée tant que l'écran ne change pas.
            if (id == lastSentId) {
                requeueIfIdle(target)
                scheduleWorker()
            }
        }

        val now = SystemClock.elapsedRealtime()
        val elapsedMs = now - statsStartMs
        if (elapsedMs < 1_000L) return
        if (statsSent > 0) {
            val lossPercent = statsLost * 100 / statsSent
            val previousInterval = udpIntervalMs
            val averageRoundTrip = if (statsAcked > 0) statsRoundTripTotalMs / statsAcked else -1
            // Seul le temps de réponse sert de signal : quand l'ampoule sature, ses
            // réponses s'allongent (file d'attente). Les pertes avec réponses rapides
            // sont des micro-coupures Wi-Fi : ralentir n'y change rien, la dernière
            // couleur perdue est simplement renvoyée.
            val congested = averageRoundTrip > UDP_CONGESTION_ROUND_TRIP_MS
            if (congested) {
                udpIntervalMs = (udpIntervalMs * 5 / 4).coerceAtMost(UDP_MAX_INTERVAL_MS)
            } else if (statsAcked >= 3 && averageRoundTrip in 0..UDP_FAST_ROUND_TRIP_MS) {
                udpIntervalMs = (udpIntervalMs - UDP_SPEEDUP_STEP_MS).coerceAtLeast(UDP_MIN_INTERVAL_MS)
            }
            Log.i(
                TAG,
                "UDP : envoyées=$statsSent/s, acceptées=$statsAcked, perdues=$statsLost " +
                    "($lossPercent%), erreurs=$statsErrors, réponse moy=${averageRoundTrip}ms " +
                    "max=${statsRoundTripMaxMs}ms, intervalle ${previousInterval}→${udpIntervalMs}ms"
            )
        }
        resetUdpStats()
    }

    private fun resetUdpStats() {
        statsStartMs = SystemClock.elapsedRealtime()
        statsSent = 0
        statsAcked = 0
        statsLost = 0
        statsErrors = 0
        statsRoundTripTotalMs = 0L
        statsRoundTripMaxMs = 0L
    }

    private fun closeUdp() {
        udpTick?.cancel(false)
        udpTick = null
        udp?.let {
            try {
                it.close()
            } catch (error: Exception) {
                Log.w(TAG, "Échec de fermeture UDP", error)
            }
        }
        udp = null
        udpPendingTargets.clear()
        lastSentTarget = null
        lastSentId = 0L
    }

    // ---------------------------------------------------------------- WebSocket (repli)

    private fun sendTargetWebSocket(target: Target) {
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
                commandParams(target, transitionSeconds),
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
