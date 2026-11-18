package com.ambilight.tv

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/** La Shelly n'a pas répondu à temps, mais la connexion est toujours ouverte. */
internal class ShellyRpcTimeoutException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

/** La Shelly a répondu par une erreur RPC (la connexion reste utilisable). */
internal class ShellyRpcErrorException(val code: Int, message: String) : IOException(message)

internal class ShellyRpcWebSocket(address: String) : AutoCloseable {
    private val client = OkHttpClient.Builder()
        .connectTimeout(RPC_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    private val opened = java.util.concurrent.CountDownLatch(1)
    private val closed = java.util.concurrent.CountDownLatch(1)
    private val requestIds = AtomicLong()
    private val pending = ConcurrentHashMap<Long, CompletableFuture<JSONObject>>()
    @Volatile private var failure: IOException? = null

    /** Vrai lorsque la connexion est réellement coupée et doit être rouverte. */
    val isBroken: Boolean
        get() = failure != null
    private val socket: WebSocket
    var connectionLatencyMilliseconds: Long = 0L
        private set

    init {
        val connectionStarted = android.os.SystemClock.elapsedRealtime()
        val request = Request.Builder()
            .url(ShellyApi.websocketUrl(address))
            .build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.countDown()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val response = try {
                    JSONObject(text)
                } catch (error: Exception) {
                    fail(IOException("réponse WebSocket Shelly invalide", error))
                    return
                }
                val requestId = response.optLong("id", Long.MIN_VALUE)
                pending[requestId]?.complete(response)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                fail(IOException("réponse binaire inattendue du WebSocket Shelly"))
            }

            override fun onFailure(
                webSocket: WebSocket,
                t: Throwable,
                response: Response?
            ) {
                fail(IOException("WebSocket Shelly interrompu: ${t.message}", t))
                opened.countDown()
                closed.countDown()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                fail(IOException("WebSocket Shelly fermé ($code): $reason"))
                closed.countDown()
            }
        })
        if (!opened.await(RPC_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            socket.cancel()
            closeClient()
            throw IOException("délai dépassé à l’ouverture du WebSocket Shelly")
        }
        failure?.let {
            socket.cancel()
            closeClient()
            throw it
        }
        connectionLatencyMilliseconds =
            android.os.SystemClock.elapsedRealtime() - connectionStarted
    }

    @Synchronized
    fun call(
        method: String,
        params: JSONObject,
        timeoutMilliseconds: Long = RPC_TIMEOUT_SECONDS * 1_000L
    ): JSONObject {
        failure?.let { throw it }
        val requestId = requestIds.incrementAndGet()
        val responseFuture = CompletableFuture<JSONObject>()
        pending[requestId] = responseFuture
        val request = JSONObject()
            .put("id", requestId)
            .put("src", "tvambilight")
            .put("method", method)
            .put("params", params)
        try {
            if (!socket.send(request.toString())) {
                throw IOException("envoi RPC refusé par le WebSocket Shelly")
            }
            val response = try {
                responseFuture.get(timeoutMilliseconds, TimeUnit.MILLISECONDS)
            } catch (error: TimeoutException) {
                throw ShellyRpcTimeoutException(
                    "pas de réponse en ${timeoutMilliseconds}ms pour $method",
                    error
                )
            } catch (error: java.util.concurrent.ExecutionException) {
                throw (error.cause as? IOException) ?: IOException(
                    "échec RPC WebSocket pour $method",
                    error.cause
                )
            }
            if (response.has("error")) {
                val rpcError = response.optJSONObject("error")
                throw ShellyRpcErrorException(
                    rpcError?.optInt("code") ?: 0,
                    "erreur RPC Shelly ${rpcError?.optInt("code") ?: ""}: " +
                        (rpcError?.optString("message") ?: response.toString())
                )
            }
            return response.optJSONObject("result") ?: JSONObject()
        } finally {
            pending.remove(requestId)
        }
    }

    override fun close() {
        socket.close(1000, "RPC session complete")
        if (!closed.await(CLOSE_WAIT_MILLISECONDS, TimeUnit.MILLISECONDS)) {
            socket.cancel()
        }
        closeClient()
    }

    private fun fail(error: IOException) {
        failure = error
        pending.values.forEach { it.completeExceptionally(error) }
    }

    private fun closeClient() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private companion object {
        const val RPC_TIMEOUT_SECONDS = 3L
        const val CLOSE_WAIT_MILLISECONDS = 250L
    }
}
