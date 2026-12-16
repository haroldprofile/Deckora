package com.harold.tvremote

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class DiscoveredPcPeer(
    val ip: String,
    val name: String,
    val webcamPort: Int,
    val audioPort: Int,
    val webcamRunning: Boolean,
    val speakerRunning: Boolean,
    val inputPort: Int = WifiInputConfig.DEFAULT_PORT,
    val inputRunning: Boolean = false,
    val role: String = "phone",
    val platform: String = "android"
)

/**
 * Tiny zero-config UDP LAN / Wi-Fi Direct discovery responder so PC companions and other
 * TvRemote phones can find this device automatically without typing an IP address.
 */
class PcDiscoveryResponder(
    val port: Int = DISCOVERY_PORT,
    private val replyProvider: () -> String
) {
    companion object {
        const val DISCOVERY_PORT = 50006
        const val PROBE_PAYLOAD = "TVREMOTE_DISCOVER"

        fun buildReplyJson(
            deviceName: String,
            webcamPort: Int = MjpegHttpServer.DEFAULT_PORT,
            audioPort: Int = WifiAudioConfig.DEFAULT_PORT,
            webcamRunning: Boolean,
            speakerRunning: Boolean,
            inputPort: Int = WifiInputConfig.DEFAULT_PORT,
            inputRunning: Boolean = false,
            role: String = "phone",
            platform: String = "android"
        ): String {
            val safeName = deviceName
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .ifBlank { "Android Phone" }
            val safeRole = role.replace("\"", "").ifBlank { "phone" }
            val safePlatform = platform.replace("\"", "").ifBlank { "android" }
            return "{\"app\":\"TvRemote\"," +
                "\"name\":\"$safeName\"," +
                "\"webcam\":$webcamPort," +
                "\"audio\":$audioPort," +
                "\"webcamRunning\":$webcamRunning," +
                "\"speakerRunning\":$speakerRunning," +
                "\"inputPort\":$inputPort," +
                "\"inputRunning\":$inputRunning," +
                "\"role\":\"$safeRole\"," +
                "\"platform\":\"$safePlatform\"}"
        }

        fun parseReplyJson(ip: String, json: String): DiscoveredPcPeer? {
            return try {
                val obj = JSONObject(json)
                if (obj.optString("app") != "TvRemote") return null
                DiscoveredPcPeer(
                    ip = ip,
                    name = obj.optString("name", "Android Phone").ifBlank { "Android Phone" },
                    webcamPort = obj.optInt("webcam", MjpegHttpServer.DEFAULT_PORT),
                    audioPort = obj.optInt("audio", WifiAudioConfig.DEFAULT_PORT),
                    webcamRunning = obj.optBoolean("webcamRunning", false),
                    speakerRunning = obj.optBoolean("speakerRunning", false),
                    inputPort = obj.optInt("inputPort", WifiInputConfig.DEFAULT_PORT),
                    inputRunning = obj.optBoolean("inputRunning", false),
                    role = obj.optString("role", "phone").ifBlank { "phone" },
                    platform = obj.optString("platform", "android").ifBlank { "android" }
                )
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Returns broadcast addresses to probe: [targetHost] plus directed IPv4 subnet broadcasts
         * (e.g. 192.168.49.255 for Wi-Fi Direct P2P interfaces) when [targetHost] is 255.255.255.255.
         */
        internal fun collectBroadcastTargets(targetHost: String): List<InetAddress> {
            val targets = LinkedHashSet<InetAddress>()
            try {
                targets.add(InetAddress.getByName(targetHost))
            } catch (_: Exception) {
            }
            if (targetHost == "255.255.255.255") {
                try {
                    val ifaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                    for (iface in ifaces) {
                        if (!iface.isUp || iface.isLoopback) continue
                        for (addr in iface.interfaceAddresses) {
                            val bcast = addr.broadcast
                            if (bcast is Inet4Address) {
                                targets.add(bcast)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            return targets.toList()
        }

        /** Broadcasts a discovery probe on Wi-Fi and Wi-Fi Direct subnets and returns all responding peers. */
        fun scanPeers(
            timeoutMs: Int = 1400,
            targetHost: String = "255.255.255.255",
            port: Int = DISCOVERY_PORT,
            skipLocalIp: String = ""
        ): List<DiscoveredPcPeer> {
            val found = LinkedHashMap<String, DiscoveredPcPeer>()
            val probe = PROBE_PAYLOAD.toByteArray(Charsets.UTF_8)
            var sock: DatagramSocket? = null
            try {
                sock = DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 300
                }
                val broadcastTargets = collectBroadcastTargets(targetHost)
                broadcastTargets.forEach { targetAddr ->
                    try {
                        sock.send(DatagramPacket(probe, probe.size, targetAddr, port))
                    } catch (_: Exception) {
                    }
                }

                val deadline = System.currentTimeMillis() + timeoutMs
                val buf = ByteArray(1024)
                val packet = DatagramPacket(buf, buf.size)
                while (System.currentTimeMillis() < deadline) {
                    try {
                        packet.length = buf.size
                        sock.receive(packet)
                        val senderIp = packet.address.hostAddress.orEmpty()
                        if (skipLocalIp.isNotEmpty() && senderIp == skipLocalIp) continue
                        val json = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val peer = parseReplyJson(senderIp, json)
                        if (peer != null) {
                            found[peer.ip] = peer
                        }
                    } catch (_: SocketTimeoutException) {
                        // Keep listening until deadline
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { sock?.close() } catch (_: Exception) {}
            }
            return found.values.toList()
        }
    }

    private val running = AtomicBoolean(false)

    @Volatile
    private var socket: DatagramSocket? = null

    val isRunning: Boolean get() = running.get()

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            val sock = DatagramSocket(port).apply {
                reuseAddress = true
                broadcast = true
            }
            socket = sock
            thread(name = "pc-discovery-udp") {
                val buf = ByteArray(256)
                val packet = DatagramPacket(buf, buf.size)
                try {
                    while (running.get()) {
                        packet.length = buf.size
                        sock.receive(packet)
                        val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        if (msg.startsWith(PROBE_PAYLOAD)) {
                            val reply = replyProvider().toByteArray(Charsets.UTF_8)
                            val out = DatagramPacket(reply, reply.size, packet.address, packet.port)
                            sock.send(out)
                        }
                    }
                } catch (_: SocketException) {
                    // Closed on stop()
                } catch (_: Exception) {
                }
            }
            true
        } catch (_: Exception) {
            running.set(false)
            false
        }
    }

    fun stop() {
        running.set(false)
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
    }
}
