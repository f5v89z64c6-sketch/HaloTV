package com.ambilight.tv

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.regex.Pattern

data class ShellyDeviceInfo(
    val id: String,
    val model: String?,
    val generation: Int?,
    val firmwareVersion: String?,
    val authenticationEnabled: Boolean?,
    val rgbCctComponentId: Int
)

object ShellyApi {
    /** Port du RPC UDP s'il est activé sur la Shelly (Sys.GetConfig → rpc_udp), sinon null. */
    fun getUdpRpcPort(address: String): Int? {
        val config = requestJson(address, "/rpc/Sys.GetConfig")
        val rpcUdp = config.optJSONObject("rpc_udp") ?: return null
        if (rpcUdp.isNull("listen_port")) return null
        return rpcUdp.optInt("listen_port", 0).takeIf { it in 1..65535 }
    }

    /** État courant de la lumière (RGBCCT.GetStatus) : output, mode, brightness, rgb, ct… */
    fun getLightStatus(address: String, componentId: Int): JSONObject =
        requestJson(
            address,
            "/rpc/RGBCCT.GetStatus",
            "POST",
            JSONObject().put("id", componentId).toString()
        )

    /**
     * Paramètres RGBCCT.Set qui remettent la lumière dans l'état [status] lu par
     * [getLightStatus] : éteinte, ou allumée avec son mode (rgb / cct), sa couleur ou
     * sa température et sa luminosité.
     */
    internal fun restoreParams(
        componentId: Int,
        status: JSONObject,
        transitionDurationSeconds: Double
    ): JSONObject {
        val params = JSONObject().put("id", componentId)
        if (!status.optBoolean("output", false)) {
            return params.put("on", false)
        }
        params.put("on", true)
            .put("transition_duration", transitionDurationSeconds)
        if (status.has("brightness")) params.put("brightness", status.getInt("brightness"))
        when (status.optString("mode")) {
            "cct" -> {
                params.put("mode", "cct")
                if (status.has("ct")) params.put("ct", status.getInt("ct"))
            }
            "rgb" -> {
                params.put("mode", "rgb")
                status.optJSONArray("rgb")?.let { params.put("rgb", it) }
            }
            else -> {
                // Mode inconnu : on remet au moins couleur et température si présentes.
                status.optJSONArray("rgb")?.let { params.put("rgb", it) }
                if (status.has("ct")) params.put("ct", status.getInt("ct"))
            }
        }
        return params
    }

    fun setLight(address: String, params: JSONObject) {
        requestSuccessful(address, "/rpc/RGBCCT.Set", "POST", params.toString())
    }

    /** Nom d'hôte ou IP seul, sans schéma ni port HTTP. */
    fun hostName(address: String): String = deviceInfoUri(address).host

    fun getDeviceInfo(address: String): ShellyDeviceInfo {
        val deviceInfo = requestJson(address, "/rpc/Shelly.GetDeviceInfo")
        val status = requestJson(address, "/rpc/Shelly.GetStatus")
        val componentId = findRgbCctComponentId(status)
            ?: throw IOException("aucun composant RGBCCT trouvé dans l’état Shelly")
        val id = deviceInfo.optString("id").takeIf(String::isNotBlank)
            ?: throw IOException("la réponse ne contient pas l’identifiant Shelly")

        return ShellyDeviceInfo(
            id = id,
            model = deviceInfo.optString("model").takeIf(String::isNotBlank),
            generation = deviceInfo.optInt("gen").takeIf { deviceInfo.has("gen") },
            firmwareVersion = deviceInfo.optString("ver").takeIf(String::isNotBlank)
                ?: deviceInfo.optString("fw_id").takeIf(String::isNotBlank),
            authenticationEnabled = deviceInfo.optBoolean("auth_en").takeIf {
                deviceInfo.has("auth_en")
            },
            rgbCctComponentId = componentId
        )
    }

    fun setRgb(
        address: String,
        componentId: Int,
        red: Int,
        green: Int,
        blue: Int,
        brightnessPercent: Int,
        screenIsBlack: Boolean,
        transitionDurationSeconds: Double? = TRANSITION_DURATION_SECONDS
    ) {
        require(componentId >= 0) { "identifiant de composant RGBCCT invalide" }
        requestSuccessful(
            address,
            "/rpc/RGBCCT.Set",
            "POST",
            rgbSetParams(
                componentId,
                red,
                green,
                blue,
                brightnessPercent,
                screenIsBlack,
                transitionDurationSeconds
            ).toString()
        )
    }

    fun setCct(
        address: String,
        componentId: Int,
        temperatureKelvin: Int,
        brightnessPercent: Int
    ) {
        require(componentId >= 0) { "identifiant de composant RGBCCT invalide" }
        require(temperatureKelvin in MIN_CCT_KELVIN..MAX_CCT_KELVIN) {
            "température CCT hors plage"
        }
        val params = JSONObject()
            .put("id", componentId)
            .put("on", true)
            .put("mode", "cct")
            .put("ct", temperatureKelvin)
            .put("brightness", brightnessPercent.coerceIn(1, 100))

        requestSuccessful(address, "/rpc/RGBCCT.Set", "POST", params.toString())
    }

    private fun findRgbCctComponentId(status: JSONObject): Int? {
        val componentPattern = Pattern.compile("^rgbcct:(\\d+)$")
        val keys = status.keys()
        while (keys.hasNext()) {
            val match = componentPattern.matcher(keys.next())
            if (match.matches()) return match.group(1)?.toIntOrNull()
        }
        return null
    }

    private fun request(
        address: String,
        path: String,
        method: String = "GET",
        body: String? = null
    ): HttpURLConnection {
        val uri = deviceRpcUri(address, path)
        val connection = uri.toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = REQUEST_TIMEOUT_MS
        connection.readTimeout = REQUEST_TIMEOUT_MS
        connection.useCaches = false
        connection.setRequestProperty("Accept", "application/json")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
        }
        try {
            if (body != null) {
                connection.outputStream.bufferedWriter(Charsets.UTF_8).use { writer ->
                    writer.write(body)
                }
            }
            return connection
        } catch (error: Exception) {
            connection.disconnect()
            throw error
        }
    }

    private fun requestJson(
        address: String,
        path: String,
        method: String = "GET",
        body: String? = null
    ): JSONObject {
        val connection = request(address, path, method, body)
        try {
            return readJsonResponse(connection)
        } finally {
            connection.disconnect()
        }
    }

    private fun requestSuccessful(
        address: String,
        path: String,
        method: String,
        body: String
    ) {
        val connection = request(address, path, method, body)
        try {
            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                throw IOException(httpErrorMessage(connection, statusCode))
            }
            val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                it.readText()
            }
            validateSuccessfulRpcResponse(response)
        } finally {
            connection.disconnect()
        }
    }

    internal fun validateSuccessfulRpcResponse(response: String) {
        val trimmedResponse = response.trim()
        if (trimmedResponse.isEmpty() || trimmedResponse == "null") return

        val json = try {
            JSONObject(trimmedResponse)
        } catch (error: Exception) {
            throw IOException("réponse RPC Shelly invalide", error)
        }
        if (json.has("error")) {
            val rpcError = json.optJSONObject("error")
            throw IOException(
                "erreur RPC Shelly ${rpcError?.optInt("code") ?: ""}: " +
                    (rpcError?.optString("message") ?: trimmedResponse)
            )
        }
    }

    private fun readJsonResponse(connection: HttpURLConnection): JSONObject {
        val statusCode = connection.responseCode
        if (statusCode !in 200..299) {
            throw IOException(httpErrorMessage(connection, statusCode))
        }
        val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use {
            it.readText()
        }
        val json = try {
            JSONObject(response)
        } catch (error: Exception) {
            throw IOException("réponse Shelly invalide", error)
        }
        if (json.has("error")) {
            val rpcError = json.optJSONObject("error")
            throw IOException(
                "erreur RPC Shelly ${rpcError?.optInt("code") ?: ""}: " +
                    (rpcError?.optString("message") ?: response)
            )
        }
        return json
    }

    private fun httpErrorMessage(connection: HttpURLConnection, statusCode: Int): String {
        val errorBody = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use {
            it.readText()
        }
        val rpcError = errorBody?.let {
            runCatching { JSONObject(it) }.getOrNull()
        }
        val rpcCode = rpcError?.optInt("code")
        val rpcMessage = rpcError?.optString("message")?.takeIf(String::isNotBlank)

        return when {
            statusCode == HttpURLConnection.HTTP_UNAUTHORIZED ->
                "HTTP 401 : l’authentification Shelly est activée"
            rpcMessage != null -> "erreur Shelly ${rpcCode ?: ""}: $rpcMessage"
            else -> "réponse HTTP $statusCode"
        }
    }

    private fun deviceInfoUri(address: String): URI {
        val input = address.trim()
        require(input.isNotEmpty()) { "adresse IP requise" }
        val uri = try {
            URI(if (input.contains("://")) input else "http://$input")
        } catch (error: Exception) {
            throw IllegalArgumentException("adresse invalide", error)
        }
        require(uri.scheme.equals("http", ignoreCase = true) && !uri.host.isNullOrBlank()) {
            "utilise une adresse IP ou un nom d’hôte HTTP"
        }
        require(
            uri.rawUserInfo == null &&
                (uri.rawPath.isNullOrEmpty() || uri.rawPath == "/")
        ) { "saisis uniquement l’adresse et éventuellement le port" }
        require(uri.rawQuery == null && uri.rawFragment == null) {
            "saisis uniquement l’adresse et éventuellement le port"
        }
        require(uri.port == -1 || uri.port in 1..65535) { "port invalide" }

        return URI(
            "http",
            null,
            uri.host,
            uri.port,
            "/",
            null,
            null
        )
    }

    private fun deviceRpcUri(address: String, path: String): URI {
        require(path.startsWith("/rpc/")) { "chemin RPC Shelly invalide" }
        val base = deviceInfoUri(address)
        return URI(
            "http",
            null,
            base.host,
            base.port,
            path,
            null,
            null
        )
    }

    internal fun websocketUrl(address: String): String {
        val base = deviceInfoUri(address)
        return URI("ws", null, base.host, base.port, "/rpc", null, null).toString()
    }

    internal fun rgbSetParams(
        componentId: Int,
        red: Int,
        green: Int,
        blue: Int,
        brightnessPercent: Int,
        screenIsBlack: Boolean,
        transitionDurationSeconds: Double?
    ): JSONObject {
        val params = JSONObject().put("id", componentId)
        if (screenIsBlack) {
            params.put("on", false)
        } else {
            params.put("on", true)
                .put("mode", "rgb")
                .put(
                    "rgb",
                    org.json.JSONArray()
                        .put(red.coerceIn(0, 255))
                        .put(green.coerceIn(0, 255))
                        .put(blue.coerceIn(0, 255))
                )
                .put("brightness", brightnessPercent.coerceIn(1, 100))
            transitionDurationSeconds?.let {
                params.put("transition_duration", it)
            }
        }
        return params
    }

    private const val REQUEST_TIMEOUT_MS = 3_000
    private const val TRANSITION_DURATION_SECONDS = 0.5
    private const val MIN_CCT_KELVIN = 2_700
    private const val MAX_CCT_KELVIN = 6_500
}
