package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn

data class LocalNetworkSnapshot(
    val tailscaleIp: String?,
    val tailscaleInterfaceName: String?,
    val localLanIp: String?,
    val vpnTransportActive: Boolean,
) {
    val isTailscaleReady: Boolean
        get() = tailscaleIp != null

    val primaryReachableIp: String
        get() = tailscaleIp ?: localLanIp ?: "127.0.0.1"
}

object TailscaleInterfaceScanner {

    /**
     * Checks whether an IPv4 address belongs to Tailscale's CGNAT range 100.64.0.0/10
     * (100.64.0.0 through 100.127.255.255).
     */
    fun isTailscaleCgnatIp(ip: String): Boolean {
        val parts = ip.split(".")
        if (parts.size != 4) return false
        val first = parts[0].toIntOrNull() ?: return false
        val second = parts[1].toIntOrNull() ?: return false
        return first == 100 && second in 64..127
    }

    fun observeNetworkChanges(context: Context): Flow<LocalNetworkSnapshot> = callbackFlow {
        val appContext = context.applicationContext
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        trySend(scan(appContext))

        if (cm == null) {
            close()
            return@callbackFlow
        }

        val request = NetworkRequest.Builder()
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(scan(appContext))
            }

            override fun onLost(network: Network) {
                trySend(scan(appContext))
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                trySend(scan(appContext))
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                trySend(scan(appContext))
            }
        }

        val registered = runCatching {
            cm.registerNetworkCallback(request, callback)
            true
        }.getOrDefault(false)

        awaitClose {
            if (registered) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun scan(context: Context): LocalNetworkSnapshot {
        var tailscaleIp: String? = null
        var tailscaleIface: String? = null
        var localLanIp: String? = null

        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val ifaceName = iface.name.orEmpty()
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val hostAddr = addr.hostAddress ?: continue
                        if (isTailscaleCgnatIp(hostAddr)) {
                            tailscaleIp = hostAddr
                            tailscaleIface = ifaceName
                        } else if (localLanIp == null && !hostAddr.startsWith("169.254.")) {
                            localLanIp = hostAddr
                        }
                    }
                }
            }
        }

        val vpnActive = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val network = cm?.activeNetwork
            val caps = cm?.getNetworkCapabilities(network)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }.getOrDefault(false)

        return LocalNetworkSnapshot(
            tailscaleIp = tailscaleIp,
            tailscaleInterfaceName = tailscaleIface,
            localLanIp = localLanIp,
            vpnTransportActive = vpnActive,
        )
    }
}
