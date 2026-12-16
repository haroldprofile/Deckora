package com.harold.tvremote

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * TCP NDJSON client for controlling a PC (Windows/macOS/Linux companion) or another Android
 * device running TvRemote over local Wi-Fi or Wi-Fi Direct.
 */
class WifiInputController(
    private val host: String,
    private val port: Int = WifiInputConfig.DEFAULT_PORT,
    private val target: WifiInputTarget = WifiInputTarget.PC,
    private val pin: String = "",
    private val transport: WifiInputTransport = WifiInputTransport.LOCAL_WIFI
) : TvController, PcInputCapable {

    override var onStatus: ((String) -> Unit)? = null
    override var onApps: ((List<TvApp>) -> Unit)? = null
    override var onNotice: ((String) -> Unit)? = null
    override var onToken: ((String) -> Unit)? = null

    @Volatile
    var activeModifierBits: Int = 0

    @Volatile
    var connectedPlatform: String = ""
        private set

    @Volatile
    var connectedHostName: String = ""
        private set

    private val writeExecutor = Executors.newSingleThreadExecutor()
    private var heartbeatExecutor: ScheduledExecutorService? = null

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var linked = false

    @Volatile
    private var closed = false

    override fun connect() {
        closed = false
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            onStatus?.invoke("Enter the target IP address in Settings")
            return
        }
        onStatus?.invoke("Connecting...")
        writeExecutor.execute {
            if (closed) return@execute
            try {
                val sock = Socket()
                sock.tcpNoDelay = true
                sock.soTimeout = WifiInputConfig.CONNECT_TIMEOUT_MS
                sock.connect(InetSocketAddress(cleanHost, port), WifiInputConfig.CONNECT_TIMEOUT_MS)
                sock.soTimeout = WifiInputConfig.READ_TIMEOUT_MS

                val out = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                val inp = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))

                socket = sock
                writer = out

                val hello = WifiInputProtocol.encodeLine(
                    WifiInputMessage.Hello(
                        target = target,
                        pin = pin.trim()
                    )
                )
                out.write(hello)
                out.flush()

                val ackLine = inp.readLine()
                val ack = WifiInputProtocol.parse(ackLine) as? WifiInputMessage.HelloAck
                if (ack == null || !ack.ok) {
                    val err = ack?.error?.takeIf { it.isNotBlank() }
                        ?: "Target did not accept Wi-Fi Input handshake."
                    closeResources()
                    if (!closed) {
                        onStatus?.invoke("Failed: $err")
                        onNotice?.invoke(err)
                    }
                    return@execute
                }

                connectedHostName = ack.name
                connectedPlatform = ack.platform
                linked = true
                onStatus?.invoke("Paired")
                startHeartbeat()
                startReaderThread(inp)
            } catch (e: Exception) {
                closeResources()
                if (!closed) {
                    val msg = e.message ?: "Connection failed"
                    onStatus?.invoke("Failed: $msg")
                    onNotice?.invoke("Could not connect to $cleanHost:$port (${transport.label}): $msg")
                }
            }
        }
    }

    private fun startHeartbeat() {
        heartbeatExecutor?.shutdownNow()
        val sched = Executors.newSingleThreadScheduledExecutor()
        heartbeatExecutor = sched
        sched.scheduleAtFixedRate({
            if (linked && !closed) {
                enqueueMessage(WifiInputMessage.Ping)
            }
        }, WifiInputConfig.HEARTBEAT_INTERVAL_MS, WifiInputConfig.HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS)
    }

    private fun startReaderThread(reader: BufferedReader) {
        val t = Thread({
            try {
                while (!closed && linked) {
                    val line = try {
                        reader.readLine()
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    }
                    if (line == null) break
                    WifiInputProtocol.parse(line) // Consume pong / future acks safely
                }
            } catch (_: Exception) {
            } finally {
                val wasLinked = linked
                linked = false
                closeResources()
                if (!closed && wasLinked) {
                    onStatus?.invoke("Disconnected")
                    onNotice?.invoke("Wi-Fi Input connection closed.")
                }
            }
        }, "wifi-input-reader")
        t.isDaemon = true
        t.start()
    }

    private fun notConnected(): SendResult.NotSupported? =
        if (linked) null else SendResult.NotSupported("Not connected over Wi-Fi Input yet.")

    private fun enqueueMessage(message: WifiInputMessage) {
        val line = WifiInputProtocol.encodeLine(message)
        writeExecutor.execute {
            if (!linked || closed) return@execute
            try {
                val w = writer ?: return@execute
                w.write(line)
                w.flush()
            } catch (e: Exception) {
                val wasLinked = linked
                linked = false
                closeResources()
                if (!closed && wasLinked) {
                    onStatus?.invoke("Disconnected")
                    onNotice?.invoke("Wi-Fi Input write failed: ${e.message ?: "disconnected"}")
                }
            }
        }
    }

    override fun sendKey(key: RemoteKey): SendResult {
        notConnected()?.let { return it }
        enqueueMessage(WifiInputMessage.Key(key))
        return SendResult.Ok
    }

    override fun sendShortcut(shortcut: TvShortcut): SendResult {
        notConnected()?.let { return it }
        return SendResult.NotSupported("Wi-Fi Input cannot send TV shortcut ${shortcut.label}.")
    }

    override fun sendText(text: String): SendResult {
        notConnected()?.let { return it }
        if (text.isEmpty()) return SendResult.Ok
        enqueueMessage(WifiInputMessage.TextInput(text))
        return SendResult.Ok
    }

    override fun moveCursor(dx: Int, dy: Int): SendResult {
        notConnected()?.let { return it }
        if (dx == 0 && dy == 0) return SendResult.Ok
        enqueueMessage(WifiInputMessage.MouseMove(dx, dy))
        return SendResult.Ok
    }

    override fun sendPcKey(key: PcKey): SendResult {
        notConnected()?.let { return it }
        enqueueMessage(WifiInputMessage.PcKeyMsg(key))
        return SendResult.Ok
    }

    override fun sendCombo(modifier: Int, usage: Int): SendResult {
        notConnected()?.let { return it }
        enqueueMessage(WifiInputMessage.Combo(modifier, usage))
        return SendResult.Ok
    }

    override fun sendChar(c: Char): SendResult = sendChar(c, activeModifierBits)

    fun sendChar(c: Char, modifiers: Int): SendResult {
        notConnected()?.let { return it }
        enqueueMessage(WifiInputMessage.CharInput(c.toString(), modifiers))
        return SendResult.Ok
    }

    override fun pressKey(modifier: Int, usage: Int) {
        if (!linked) return
        enqueueMessage(WifiInputMessage.KeyDown(modifier, usage))
    }

    override fun releaseKeys() {
        if (!linked) return
        enqueueMessage(WifiInputMessage.ReleaseAll)
    }

    override fun mouseClick(buttonMask: Int): SendResult {
        notConnected()?.let { return it }
        enqueueMessage(WifiInputMessage.MouseClick(buttonMask))
        return SendResult.Ok
    }

    override fun mouseScroll(delta: Int): SendResult {
        notConnected()?.let { return it }
        if (delta == 0) return SendResult.Ok
        enqueueMessage(WifiInputMessage.MouseScroll(delta))
        return SendResult.Ok
    }

    override fun mouseDown(buttonMask: Int) {
        if (!linked) return
        enqueueMessage(WifiInputMessage.MouseDown(buttonMask))
    }

    override fun mouseUp() {
        if (!linked) return
        enqueueMessage(WifiInputMessage.MouseUp(0))
    }

    override fun mouseDrag(buttonMask: Int, dx: Int, dy: Int) {
        if (!linked) return
        if (dx == 0 && dy == 0) return
        enqueueMessage(WifiInputMessage.MouseDrag(buttonMask, dx, dy))
    }

    override fun launchApp(target: String) =
        SendResult.NotSupported("Wi-Fi Input mode cannot launch TV apps. Use Wi-Fi mode for that.")

    override fun listApps() =
        SendResult.NotSupported("Wi-Fi Input mode cannot list TV apps. Use Wi-Fi mode for that.")

    private fun closeResources() {
        heartbeatExecutor?.shutdownNow()
        heartbeatExecutor = null
        try { writer?.close() } catch (_: Exception) {}
        writer = null
        try { socket?.close() } catch (_: Exception) {}
        socket = null
    }

    override fun close() {
        closed = true
        linked = false
        closeResources()
        writeExecutor.shutdownNow()
    }
}
