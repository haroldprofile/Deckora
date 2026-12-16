package com.harold.tvremote

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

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
