package com.harold.tvremote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Resolves the device's best local IPv4 address with explicit priority:
 * Wi-Fi > Hotspot / Ethernet / Wi-Fi Direct > other LAN > Cellular / VPN.
 */
object WifiNetworkResolver {

    internal fun isUsableIpv4(raw: String): Boolean {
        val ip = raw.trim()
        if (ip.isEmpty() || ip == "0.0.0.0" || ip.startsWith("127.") || ip.contains(':')) return false
        val parts = ip.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            val n = part.toIntOrNull() ?: return@all false
            n in 0..255
        }
    }

    private fun isPrivateSiteLocalIpv4(ip: String): Boolean {
        val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 4) return false
        return when (parts[0]) {
            10 -> true
            192 -> parts[1] == 168
            172 -> parts[1] in 16..31
            else -> false
        }
    }

    private fun interfacePriority(rawName: String): Int {
        val name = rawName.trim().lowercase()
        return when {
            name.startsWith("wlan") || name.startsWith("wifi") -> 0
            name.startsWith("swlan") || name.startsWith("ap") -> 1
            name.startsWith("eth") || name.startsWith("p2p") ||
                name.startsWith("rndis") || name.startsWith("usb") ||
                name.startsWith("en") -> 2
            name.startsWith("rmnet") || name.startsWith("ccmni") ||
                name.startsWith("pdp") || name.startsWith("wwan") ||
                name.startsWith("tun") || name.startsWith("tap") ||
                name.startsWith("ppp") || name.startsWith("v4-") ||
                name.startsWith("clat") || name.startsWith("dummy") ||
                name == "lo" -> 4
            else -> 3
        }
    }

    data class TransportLinkSnapshot(
        val isWifi: Boolean,
        val isEthernet: Boolean,
        val isVpn: Boolean,
        val ipv4Addresses: List<String>
    )

    internal fun collectNonVpnLinkCandidates(
        snapshots: List<TransportLinkSnapshot>
    ): Pair<List<String>, List<Pair<String, String>>> {
        val wifiLinkIps = mutableListOf<String>()
        val ethernetPairs = mutableListOf<Pair<String, String>>()
        for (snapshot in snapshots) {
            if (snapshot.isVpn) continue
            if (!snapshot.isWifi && !snapshot.isEthernet) continue
            for (rawIp in snapshot.ipv4Addresses) {
                val ip = rawIp.trim()
                if (!isUsableIpv4(ip)) continue
                if (snapshot.isWifi) {
                    wifiLinkIps.add(ip)
                } else if (snapshot.isEthernet) {
                    ethernetPairs.add("eth" to ip)
                }
            }
        }
        return wifiLinkIps to ethernetPairs
    }

    internal fun selectPreferredIpFromSnapshots(
        snapshots: List<TransportLinkSnapshot>,
        otherInterfaceCandidates: List<Pair<String, String>>
    ): String {
        val (wifiLinkIps, ethernetPairs) = collectNonVpnLinkCandidates(snapshots)
        return selectPreferredIp(wifiLinkIps, ethernetPairs + otherInterfaceCandidates)
    }

    /**
     * Pure-JVM testable selector prioritizing [wifiLinkIps] over [otherInterfaceCandidates]
     * (`interfaceName to ip`), and among interface candidates preferring Wi-Fi / hotspot
     * (`wlan*`, `swlan0`, `ap0`) and Ethernet / P2P over cellular (`rmnet*`, `ccmni*`) or VPN (`tun*`).
     */
    fun selectPreferredIp(
        wifiLinkIps: List<String>,
        otherInterfaceCandidates: List<Pair<String, String>>
    ): String {
        val validWifi = wifiLinkIps
            .map { it.trim() }
            .filter { isUsableIpv4(it) }
        if (validWifi.isNotEmpty()) {
            return validWifi.firstOrNull { isPrivateSiteLocalIpv4(it) } ?: validWifi.first()
        }

        val validCandidates = otherInterfaceCandidates
            .map { it.first to it.second.trim() }
            .filter { isUsableIpv4(it.second) }
        if (validCandidates.isEmpty()) return ""

        return validCandidates
            .minByOrNull { (ifaceName, ip) ->
                interfacePriority(ifaceName) * 2 + if (isPrivateSiteLocalIpv4(ip)) 0 else 1
            }
            ?.second
            .orEmpty()
    }

    fun enumerateIpv4Interfaces(): List<Pair<String, String>> {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val candidates = mutableListOf<Pair<String, String>>()
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.orEmpty().lowercase()
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        val ip = addr.hostAddress.orEmpty()
                        if (isUsableIpv4(ip)) candidates.add(name to ip)
                    }
                }
            }
            candidates
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun intToLittleEndianIpv4(ipInt: Int): String {
        if (ipInt == 0) return ""
        return "${ipInt and 0xff}.${(ipInt ushr 8) and 0xff}.${(ipInt ushr 16) and 0xff}.${(ipInt ushr 24) and 0xff}"
    }

    @Suppress("DEPRECATION")
    fun resolveBestLocalIpv4(
        context: Context,
        fallbackCandidates: () -> List<Pair<String, String>> = { enumerateIpv4Interfaces() }
    ): String {
        val appCtx = context.applicationContext ?: context
        val snapshots = mutableListOf<TransportLinkSnapshot>()

        try {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val orderedNetworks = LinkedHashSet<Network>()
                cm.activeNetwork?.let { orderedNetworks.add(it) }
                try {
                    cm.allNetworks.forEach { orderedNetworks.add(it) }
                } catch (_: Exception) {
                }

                for (network in orderedNetworks) {
                    val caps = try {
                        cm.getNetworkCapabilities(network)
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    val props = try {
                        cm.getLinkProperties(network)
                    } catch (_: Exception) {
                        null
                    } ?: continue

                    val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    val isEth = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    if (!isWifi && !isEth) continue

                    val ipv4s = props.linkAddresses.mapNotNull { linkAddr ->
                        val addr = linkAddr.address
                        if (addr is Inet4Address && !addr.isLoopbackAddress) addr.hostAddress else null
                    }
                    snapshots.add(
                        TransportLinkSnapshot(
                            isWifi = isWifi,
                            isEthernet = isEth,
                            isVpn = false,
                            ipv4Addresses = ipv4s
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }

        val (collectedWifi, ethernetPairs) = collectNonVpnLinkCandidates(snapshots)
        val wifiLinkIps = collectedWifi.toMutableList()

        if (wifiLinkIps.isEmpty()) {
            try {
                val wm = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val ipInt = wm?.connectionInfo?.ipAddress ?: 0
                val legacyIp = intToLittleEndianIpv4(ipInt)
                if (isUsableIpv4(legacyIp)) {
                    wifiLinkIps.add(legacyIp)
                }
            } catch (_: Exception) {
            }
        }

        val otherCandidates = ethernetPairs + fallbackCandidates()
        return selectPreferredIp(wifiLinkIps, otherCandidates)
    }

    /**
     * Observes [ConnectivityManager] network/link changes and posts resolved IPv4 updates onto
     * the main thread. Returns a lambda that unregisters the callback cleanly.
     */
    fun observeNetworkChanges(
        context: Context,
        onIpResolved: (String) -> Unit
    ): () -> Unit {
        val appCtx = context.applicationContext ?: context
        val mainHandler = Handler(Looper.getMainLooper())
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return {}

        fun dispatchUpdate() {
            val resolved = resolveBestLocalIpv4(appCtx)
            mainHandler.post { onIpResolved(resolved) }
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                dispatchUpdate()
            }

            override fun onLost(network: Network) {
                dispatchUpdate()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                dispatchUpdate()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: android.net.LinkProperties) {
                dispatchUpdate()
            }
        }

        try {
            val request = NetworkRequest.Builder().build()
            cm.registerNetworkCallback(request, callback)
        } catch (_: Exception) {
            try {
                cm.registerDefaultNetworkCallback(callback)
            } catch (_: Exception) {
                return {}
            }
        }

        return {
            try {
                cm.unregisterNetworkCallback(callback)
            } catch (_: Exception) {
            }
        }
    }
}
