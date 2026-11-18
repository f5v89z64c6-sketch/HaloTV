package com.ambilight.tv

import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * RPC Shelly en UDP : chaque commande part immédiatement, sans attendre la réponse.
 * Les réponses sont lues sur un thread séparé et servent uniquement aux statistiques
 * (débit accepté, pertes, temps de réponse) et à la détection des erreurs RPC.
 */
internal class ShellyRpcUdp(
    host: String,
    port: Int,
    private val onResponse: (requestId: Long, roundTripMs: Long, errorCode: Int?, errorMessage: String?) -> Unit
) : AutoCloseable {
    private val socket = DatagramSocket().apply {
        soTimeout = RECEIVE_POLL_MS
        connect(InetSocketAddress(host, port))
    }
    private val requestIds = AtomicLong()
    private val sentAtMs = ConcurrentHashMap<Long, Long>()
    @Volatile private var running = true
    private val receiver = Thread(::receiveLoop, "ShellyUdpReceive").apply {
        isDaemon = true
        start()
    }

    /** Envoie la commande et retourne son identifiant, sans attendre de réponse. */
    fun send(method: String, params: JSONObject): Long {
        val requestId = requestIds.incrementAndGet()
        val payload = JSONObject()
            .put("id", requestId)
            .put("src", "tvambilight")
            .put("method", method)
            .put("params", params)
            .toString()
            .toByteArray(Charsets.UTF_8)
        sentAtMs[requestId] = SystemClock.elapsedRealtime()
        socket.send(DatagramPacket(payload, payload.size))
        return requestId
    }

    /** Retire et retourne les commandes restées sans réponse depuis plus de [ageMs]. */
    fun expireUnanswered(ageMs: Long): List<Long> {
        val limit = SystemClock.elapsedRealtime() - ageMs
        val expired = ArrayList<Long>()
        val iterator = sentAtMs.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.value < limit) {
                iterator.remove()
                expired.add(entry.key)
            }
        }
        return expired
    }

    private fun receiveLoop() {
        val buffer = ByteArray(RECEIVE_BUFFER_BYTES)
        while (running) {
            try {
                val packet = DatagramPacket(buffer, buffer.size)
                socket.receive(packet)
                val response = JSONObject(String(packet.data, 0, packet.length, Charsets.UTF_8))
                val requestId = response.optLong("id", Long.MIN_VALUE)
                val sentAt = sentAtMs.remove(requestId) ?: continue
                val error = response.optJSONObject("error")
                onResponse(
                    requestId,
                    SystemClock.elapsedRealtime() - sentAt,
                    error?.optInt("code"),
                    error?.optString("message")
                )
            } catch (_: SocketTimeoutException) {
                // Rien reçu pendant la fenêtre d'attente : on reboucle.
            } catch (error: SocketException) {
                if (running) Log.w(TAG, "Réception UDP interrompue", error)
                return
            } catch (error: Exception) {
                Log.w(TAG, "Réponse UDP Shelly illisible", error)
            }
        }
    }

    override fun close() {
        running = false
        socket.close()
        receiver.join(RECEIVE_POLL_MS * 2L)
    }

    private companion object {
        const val TAG = "AmbilightShelly"
        const val RECEIVE_POLL_MS = 200
        const val RECEIVE_BUFFER_BYTES = 2_048
    }
}
