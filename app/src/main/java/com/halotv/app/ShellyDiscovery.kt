package com.halotv.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import kotlin.coroutines.resume

/** Ampoule trouvée sur le réseau local, déjà vérifiée par l'API Shelly. */
data class DiscoveredShelly(val host: String, val info: ShellyDeviceInfo) {
    /** Libellé : nom donné dans l'app Shelly, sinon identifiant (ex. shellycolorblbg3-70af09f0bee4). */
    val label: String get() = info.name ?: info.id
}

/**
 * Recherche des ampoules Shelly couleur par mDNS / DNS-SD (NsdManager).
 *
 * Les Shelly de 2e génération et plus s'annoncent en `_shelly._tcp` ; on écoute aussi
 * `_http._tcp` (instances nommées « shelly… ») pour les firmwares plus anciens. Chaque
 * appareil trouvé est interrogé : seuls ceux qui exposent un composant RGBCCT sont
 * retenus, ce qui écarte prises, relais et ampoules protégées par mot de passe.
 */
object ShellyDiscovery {
    private const val TAG = "HaloTVDiscovery"
    private val SERVICE_TYPES = listOf("_shelly._tcp.", "_http._tcp.")
    private const val RESOLVE_TIMEOUT_MS = 3_000L

    suspend fun discover(context: Context, durationMs: Long = 6_000L): List<DiscoveredShelly> {
        val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
        val announced = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listeners = SERVICE_TYPES.map { type ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onServiceFound(service: NsdServiceInfo) {
                    announced.trySend(service)
                }
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "Recherche $serviceType impossible (erreur $errorCode)")
                }
                override fun onDiscoveryStarted(serviceType: String) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onServiceLost(service: NsdServiceInfo) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            }
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
                .onFailure { Log.w(TAG, "Recherche $type impossible", it) }
            listener
        }

        val seenServices = HashSet<String>()
        val found = LinkedHashMap<String, DiscoveredShelly>()
        try {
            withTimeoutOrNull(durationMs) {
                for (service in announced) {
                    val isShellyType = service.serviceType.contains("_shelly")
                    if (!isShellyType && !service.serviceName.startsWith("shelly", ignoreCase = true)) {
                        continue
                    }
                    if (!seenServices.add(service.serviceName.lowercase())) continue
                    // NsdManager (Android 8) ne résout qu'un service à la fois : on les
                    // traite donc l'un après l'autre.
                    val host = resolveIpv4(nsd, service) ?: continue
                    if (host in found) continue
                    val info = withContext(Dispatchers.IO) {
                        runCatching { ShellyApi.getDeviceInfo(host) }
                            .onFailure { Log.i(TAG, "$host (${service.serviceName}) écartée : ${it.message}") }
                            .getOrNull()
                    } ?: continue
                    Log.i(TAG, "Ampoule trouvée : $host ${info.model ?: info.id}")
                    found[host] = DiscoveredShelly(host, info)
                }
            }
        } finally {
            announced.close()
            listeners.forEach { listener ->
                runCatching { nsd.stopServiceDiscovery(listener) }
            }
        }
        return found.values.toList()
    }

    private suspend fun resolveIpv4(nsd: NsdManager, service: NsdServiceInfo): String? {
        repeat(3) { attempt ->
            var busy = false
            val resolved = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
                suspendCancellableCoroutine<NsdServiceInfo?> { continuation ->
                    val listener = object : NsdManager.ResolveListener {
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            if (continuation.isActive) continuation.resume(info)
                        }
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            busy = errorCode == NsdManager.FAILURE_ALREADY_ACTIVE
                            if (continuation.isActive) continuation.resume(null)
                        }
                    }
                    runCatching { nsd.resolveService(service, listener) }
                        .onFailure { if (continuation.isActive) continuation.resume(null) }
                }
            }
            val address = resolved?.host
            if (address is Inet4Address) return address.hostAddress
            if (resolved != null || !busy) return null
            delay(200L * (attempt + 1))
        }
        return null
    }
}
