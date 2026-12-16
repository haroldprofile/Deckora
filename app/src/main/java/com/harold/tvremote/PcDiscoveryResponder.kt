package com.harold.tvremote

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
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
    val speakerRunning: Boolean
)

/**
 * Tiny zero-config UDP LAN discovery responder so the Windows PC companion can find
 * this phone automatically without the user ever typing an IP address.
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
            speakerRunning: Boolean
        ): String {
            val safeName = deviceName
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .ifBlank { "Android Phone" }
            return "{\"app\":\"TvRemote\"," +
                "\"name\":\"$safeName\"," +
                "\"webcam\":$webcamPort," +
                "\"audio\":$audioPort," +
                "\"webcamRunning\":$webcamRunning," +
                "\"speakerRunning\":$speakerRunning}"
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
                    speakerRunning = obj.optBoolean("speakerRunning", false)
                )
            } catch (_: Exception) {
                null
            }
        }

        /** Broadcasts a discovery probe on Wi-Fi and returns all responding TvRemote phones. */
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
                val targetAddr = InetAddress.getByName(targetHost)
                sock.send(DatagramPacket(probe, probe.size, targetAddr, port))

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
