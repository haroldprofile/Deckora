package com.harold.tvremote

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Dual-transport NDJSON client (LAN/remote raw TCP + remote WebSocket) for controlling a PC
 * or another Android device running TvRemote.
 */
class WifiInputController(
    private val host: String,
    private val port: Int = WifiInputConfig.DEFAULT_PORT,
    private val target: WifiInputTarget = WifiInputTarget.PC,
    private val pin: String = "",
    private val transport: WifiInputTransport = WifiInputTransport.LOCAL_WIFI,
    private val remoteEndpoint: String = ""
) : TvController, PcInputCapable {

    override var onStatus: ((String) -> Unit)? = null
    override var onApps: ((List<TvApp>) -> Unit)? = null
    override var onNotice: ((String) -> Unit)? = null
    override var onToken: ((String) -> Unit)? = null

    var onNowPlaying: ((NowPlayingState) -> Unit)? = null
    var onVolumeState: ((VolumeState) -> Unit)? = null
    var onSlideInfo: ((SlideInfoState) -> Unit)? = null
    var onPcApps: ((List<PcAppEntry>) -> Unit)? = null
    var onSpotlightState: ((SpotlightState) -> Unit)? = null
    var onCommandResult: ((WifiInputMessage.CommandResultMsg) -> Unit)? = null

    @Volatile
    var activeModifierBits: Int = 0

    @Volatile
    var connectedPlatform: String = ""
        private set

    @Volatile
    var connectedHostName: String = ""
        private set

    private val writeExecutor = Executors.newSingleThreadExecutor()
    private val resourceLock = Any()

    @Volatile
    private var heartbeatExecutor: ScheduledExecutorService? = null

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var okHttpClient: OkHttpClient? = null

    private val linked = AtomicBoolean(false)
    private val connectionGen = AtomicLong(0L)

    @Volatile
    private var closed = false

    private sealed class CandidateOutcome {
        object Connected : CandidateOutcome()
        data class AuthFailed(val message: String) : CandidateOutcome()
        data class TransportError(val message: String) : CandidateOutcome()
    }

    override fun connect() {
        if (closed || writeExecutor.isShutdown) {
            onStatus?.invoke("Disconnected")
            return
        }
        val candidates = WifiInputEndpointResolver.buildCandidateChain(host, port, remoteEndpoint)
        if (candidates.isEmpty()) {
            onStatus?.invoke("Enter the target IP address in Settings")
            return
        }
        onStatus?.invoke("Connecting...")
        try {
            writeExecutor.execute {
                if (closed) return@execute
                val gen = connectionGen.incrementAndGet()
                linked.set(false)
                closeResources()
                var lastError = "Connection failed"
                for (index in candidates.indices) {
                    if (closed || connectionGen.get() != gen) return@execute
                    val candidate = candidates[index]
                    val hasFallback = index < candidates.lastIndex
                    val outcome = when (candidate) {
                        is EndpointCandidate.LanTcp -> {
                            val timeout = if (hasFallback) {
                                WifiInputConfig.LAN_FAST_TIMEOUT_MS
                            } else {
                                WifiInputConfig.CONNECT_TIMEOUT_MS
                            }
                            connectTcp(candidate.host, candidate.port, timeout, sendPlainPin = true, gen = gen)
                        }
                        is EndpointCandidate.RemoteTcp -> {
                            connectTcp(
                                candidate.host,
                                candidate.port,
                                WifiInputConfig.CONNECT_TIMEOUT_MS,
                                sendPlainPin = false,
                                gen = gen
                            )
                        }
                        is EndpointCandidate.RemoteWs -> {
                            connectWebSocket(candidate.url, gen)
                        }
                    }

                    when (outcome) {
                        CandidateOutcome.Connected -> return@execute
                        is CandidateOutcome.AuthFailed -> {
                            closeResources(gen)
                            if (!closed && connectionGen.get() == gen) {
                                onStatus?.invoke("Failed: ${outcome.message}")
                                onNotice?.invoke(outcome.message)
                            }
                            return@execute
                        }
                        is CandidateOutcome.TransportError -> {
                            lastError = outcome.message
                            closeResources(gen)
                        }
                    }
                }

                if (!closed && connectionGen.get() == gen) {
                    val targetDesc = candidates.joinToString(" -> ") {
                        when (it) {
                            is EndpointCandidate.LanTcp -> "${it.host}:${it.port}"
                            is EndpointCandidate.RemoteTcp -> "${it.host}:${it.port}"
                            is EndpointCandidate.RemoteWs -> it.url
                        }
                    }
                    onStatus?.invoke("Failed: $lastError")
                    onNotice?.invoke("Could not connect to $targetDesc (${transport.label}): $lastError")
                }
            }
        } catch (_: RejectedExecutionException) {
            onStatus?.invoke("Disconnected")
        }
    }

    private fun connectTcp(
        targetHost: String,
        targetPort: Int,
        connectTimeoutMs: Int,
        sendPlainPin: Boolean,
        gen: Long
    ): CandidateOutcome {
        return try {
            val sock = Socket()
            sock.tcpNoDelay = true
            sock.soTimeout = WifiInputConfig.CONNECT_TIMEOUT_MS
            sock.connect(InetSocketAddress(targetHost, targetPort), connectTimeoutMs)
            sock.soTimeout = WifiInputConfig.READ_TIMEOUT_MS

            val out = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
            val inp = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))

            synchronized(resourceLock) {
                if (closed || connectionGen.get() != gen) {
                    try { sock.close() } catch (_: Exception) {}
                    return CandidateOutcome.TransportError("Closed")
                }
                socket = sock
                writer = out
            }

            val hello = WifiInputProtocol.encodeLine(
                WifiInputMessage.Hello(
                    target = target,
                    pin = if (sendPlainPin) pin.trim() else ""
                )
            )
            out.write(hello)
            out.flush()

            var handshakeSteps = 0
            while (!closed && connectionGen.get() == gen && handshakeSteps < 4) {
                handshakeSteps++
                val line = inp.readLine() ?: return CandidateOutcome.TransportError(
                    "Target closed connection before completing handshake."
                )
                if (line.length > WifiInputConfig.MAX_INCOMING_CHARS) {
                    return CandidateOutcome.TransportError("Handshake response exceeded maximum frame size.")
                }
                when (val msg = WifiInputProtocol.parse(line)) {
                    is WifiInputMessage.AuthChallenge -> {
                        val cleanPin = pin.trim()
                        if (cleanPin.isEmpty()) {
                            return CandidateOutcome.AuthFailed("Pairing token/PIN is required.")
                        }
                        val hmac = WifiInputProtocol.hmacSha256Hex(cleanPin, msg.nonce)
                        out.write(WifiInputProtocol.encodeLine(WifiInputMessage.AuthResponse(hmac)))
                        out.flush()
                    }
                    is WifiInputMessage.HelloAck -> {
                        if (!msg.ok) {
                            val err = msg.error.takeIf { it.isNotBlank() }
                                ?: "Target did not accept Wi-Fi Input handshake."
                            return CandidateOutcome.AuthFailed(err)
                        }
                        synchronized(resourceLock) {
                            if (closed || connectionGen.get() != gen) {
                                return CandidateOutcome.TransportError("Closed")
                            }
                            connectedHostName = msg.name
                            connectedPlatform = msg.platform
                            linked.set(true)
                            startHeartbeat()
                        }
                        onStatus?.invoke("Paired")
                        startReaderThread(inp, gen)
                        return CandidateOutcome.Connected
                    }
                    else -> {
                        return CandidateOutcome.AuthFailed("Target did not accept Wi-Fi Input handshake.")
                    }
                }
            }
            CandidateOutcome.TransportError("Handshake did not complete.")
        } catch (e: Exception) {
            CandidateOutcome.TransportError(e.message ?: "Connection failed")
        }
    }

    private fun connectWebSocket(wsUrl: String, gen: Long): CandidateOutcome {
        val handshakeLatch = CountDownLatch(1)
        val outcome = AtomicReference<CandidateOutcome>(
            CandidateOutcome.TransportError("Timed out waiting for WebSocket hello_ack.")
        )

        val client = OkHttpClient.Builder()
            .connectTimeout(WifiInputConfig.CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

        synchronized(resourceLock) {
            if (closed || connectionGen.get() != gen) {
                try { client.dispatcher.executorService.shutdownNow() } catch (_: Exception) {}
                try { client.connectionPool.evictAll() } catch (_: Exception) {}
                return CandidateOutcome.TransportError("Closed")
            }
            okHttpClient = client
        }

        val request = try {
            Request.Builder().url(wsUrl).build()
        } catch (e: Exception) {
            return CandidateOutcome.TransportError(e.message ?: "Invalid WebSocket URL")
        }

        val listener = object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                synchronized(resourceLock) {
                    if (closed || connectionGen.get() != gen) {
                        ws.cancel()
                        handshakeLatch.countDown()
                        return
                    }
                    webSocket = ws
                }
                val hello = WifiInputProtocol.encode(
                    WifiInputMessage.Hello(
                        target = target,
                        pin = ""
                    )
                )
                ws.send(hello)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (closed || connectionGen.get() != gen || text.length > WifiInputConfig.MAX_INCOMING_CHARS) return
                val msg = WifiInputProtocol.parse(text) ?: return
                if (!linked.get()) {
                    when (msg) {
                        is WifiInputMessage.AuthChallenge -> {
                            val cleanPin = pin.trim()
                            if (cleanPin.isEmpty()) {
                                outcome.set(CandidateOutcome.AuthFailed("Pairing token/PIN is required."))
                                handshakeLatch.countDown()
                                ws.close(1008, "Pairing token required")
                                return
                            }
                            val hmac = WifiInputProtocol.hmacSha256Hex(cleanPin, msg.nonce)
                            ws.send(WifiInputProtocol.encode(WifiInputMessage.AuthResponse(hmac)))
                        }
                        is WifiInputMessage.HelloAck -> {
                            if (!msg.ok) {
                                val err = msg.error.takeIf { it.isNotBlank() }
                                    ?: "Target did not accept Wi-Fi Input handshake."
                                outcome.set(CandidateOutcome.AuthFailed(err))
                                handshakeLatch.countDown()
                            } else {
                                synchronized(resourceLock) {
                                    if (closed || connectionGen.get() != gen) {
                                        ws.cancel()
                                        handshakeLatch.countDown()
                                        return
                                    }
                                    connectedHostName = msg.name
                                    connectedPlatform = msg.platform
                                    linked.set(true)
                                    startHeartbeat()
                                }
                                outcome.set(CandidateOutcome.Connected)
                                handshakeLatch.countDown()
                                onStatus?.invoke("Paired")
                            }
                        }
                        else -> {
                            outcome.set(CandidateOutcome.AuthFailed("Target did not accept Wi-Fi Input handshake."))
                            handshakeLatch.countDown()
                        }
                    }
                } else {
                    dispatchIncomingMessage(msg)
                }
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (connectionGen.get() != gen) {
                    handshakeLatch.countDown()
                    return
                }
                if (!linked.get()) {
                    val current = outcome.get()
                    if (current !is CandidateOutcome.AuthFailed && current !is CandidateOutcome.Connected) {
                        outcome.set(
                            CandidateOutcome.TransportError(
                                reason.ifBlank { "WebSocket closed ($code)" }
                            )
                        )
                    }
                    handshakeLatch.countDown()
                } else {
                    val wasLinked = linked.compareAndSet(true, false)
                    closeResources(gen)
                    if (!closed && wasLinked && connectionGen.get() == gen) {
                        onNotice?.invoke("Wi-Fi Input connection closed.")
                        onStatus?.invoke("Disconnected")
                    }
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (connectionGen.get() != gen) {
                    handshakeLatch.countDown()
                    return
                }
                val msg = t.message ?: "WebSocket connection failed"
                if (!linked.get()) {
                    if (outcome.get() !is CandidateOutcome.AuthFailed) {
                        outcome.set(CandidateOutcome.TransportError(msg))
                    }
                    handshakeLatch.countDown()
                } else {
                    val wasLinked = linked.compareAndSet(true, false)
                    closeResources(gen)
                    if (!closed && wasLinked && connectionGen.get() == gen) {
                        onNotice?.invoke("Wi-Fi Input connection closed: $msg")
                        onStatus?.invoke("Disconnected")
                    }
                }
            }
        }

        val ws = client.newWebSocket(request, listener)
        synchronized(resourceLock) {
            if (closed || connectionGen.get() != gen) {
                ws.cancel()
                return CandidateOutcome.TransportError("Closed")
            }
            webSocket = ws
        }

        val completed = try {
            handshakeLatch.await(WifiInputConfig.CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            false
        }

        if (!completed && outcome.get() !is CandidateOutcome.Connected) {
            outcome.set(CandidateOutcome.TransportError("Timed out waiting for WebSocket hello_ack."))
        }
        return outcome.get()
    }

    private fun startHeartbeat() {
        synchronized(resourceLock) {
            if (closed) return
            heartbeatExecutor?.shutdownNow()
            val sched = Executors.newSingleThreadScheduledExecutor()
            heartbeatExecutor = sched
            sched.scheduleAtFixedRate({
                if (linked.get() && !closed) {
                    enqueueMessage(WifiInputMessage.Ping)
                }
            }, WifiInputConfig.HEARTBEAT_INTERVAL_MS, WifiInputConfig.HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun startReaderThread(reader: BufferedReader, gen: Long) {
        val t = Thread({
            try {
                while (!closed && linked.get() && connectionGen.get() == gen) {
                    val line = try {
                        reader.readLine()
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    }
                    if (line == null) break
                    if (line.length > WifiInputConfig.MAX_INCOMING_CHARS) continue
                    val msg = WifiInputProtocol.parse(line) ?: continue
                    dispatchIncomingMessage(msg)
                }
            } catch (_: Exception) {
            } finally {
                val sameGen = connectionGen.get() == gen
                val wasLinked = if (sameGen) linked.compareAndSet(true, false) else false
                closeResources(gen)
                if (!closed && sameGen && wasLinked) {
                    onNotice?.invoke("Wi-Fi Input connection closed.")
                    onStatus?.invoke("Disconnected")
                }
            }
        }, "wifi-input-reader")
        t.isDaemon = true
        t.start()
    }

    private fun dispatchIncomingMessage(msg: WifiInputMessage) {
        when (msg) {
            is WifiInputMessage.NowPlaying -> onNowPlaying?.invoke(
                NowPlayingState(
                    player = msg.player,
                    appName = msg.appName,
                    title = msg.title,
                    artist = msg.artist,
                    album = msg.album,
                    status = msg.status,
                    positionMs = msg.positionMs,
                    durationMs = msg.durationMs,
                    artworkHash = msg.artworkHash,
                    artworkMime = msg.artworkMime,
                    artworkBase64 = msg.artworkBase64
                )
            )
            is WifiInputMessage.VolumeStateMsg -> onVolumeState?.invoke(
                VolumeState(level = msg.level, muted = msg.muted)
            )
            is WifiInputMessage.SlideInfoMsg -> onSlideInfo?.invoke(
                SlideInfoState(
                    slideIndex = msg.slideIndex,
                    totalSlides = msg.totalSlides,
                    title = msg.title,
                    notes = msg.notes,
                    inSlideshow = msg.inSlideshow
                )
            )
            is WifiInputMessage.PcAppsMsg -> onPcApps?.invoke(msg.apps)
            is WifiInputMessage.SpotlightStateMsg -> onSpotlightState?.invoke(
                SpotlightState(
                    enabled = msg.enabled,
                    mode = msg.mode,
                    x = msg.x,
                    y = msg.y,
                    radius = msg.radius,
                    opacity = msg.opacity
                )
            )
            is WifiInputMessage.CommandResultMsg -> onCommandResult?.invoke(msg)
            else -> Unit
        }
    }

    private fun notConnected(): SendResult.NotSupported? =
        if (linked.get()) null else SendResult.NotSupported("Not connected over Wi-Fi Input yet.")

    private fun enqueueMessage(message: WifiInputMessage) {
        if (closed || !linked.get() || writeExecutor.isShutdown) return
        val json = WifiInputProtocol.encode(message)
        try {
            writeExecutor.execute {
                if (!linked.get() || closed) return@execute
                try {
                    val w = writer
                    val ws = webSocket
                    if (w != null) {
                        w.write(json + "\n")
                        w.flush()
                    } else if (ws != null) {
                        if (!ws.send(json)) {
                            throw IllegalStateException("WebSocket send failed")
                        }
                    }
                } catch (e: Exception) {
                    val wasLinked = linked.compareAndSet(true, false)
                    closeResources()
                    if (!closed && wasLinked) {
                        onNotice?.invoke("Wi-Fi Input write failed: ${e.message ?: "disconnected"}")
                        onStatus?.invoke("Disconnected")
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            // Concurrent close() shut down writeExecutor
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
        if (!linked.get()) return
        enqueueMessage(WifiInputMessage.KeyDown(modifier, usage))
    }

    override fun releaseKeys() {
        if (!linked.get()) return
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
        if (!linked.get()) return
        enqueueMessage(WifiInputMessage.MouseDown(buttonMask))
    }

    override fun mouseUp() {
        if (!linked.get()) return
        enqueueMessage(WifiInputMessage.MouseUp(0))
    }

    override fun mouseDrag(buttonMask: Int, dx: Int, dy: Int) {
        if (!linked.get()) return
        if (dx == 0 && dy == 0) return
        enqueueMessage(WifiInputMessage.MouseDrag(buttonMask, dx, dy))
    }

    // ---- R4-R7 High-level PC Companion Helpers ----

    fun sendMediaAction(player: MediaPlayerProfile, action: String): SendResult {
        notConnected()?.let { return it }
        if (action.isBlank()) return SendResult.Ok
        enqueueMessage(WifiInputMessage.MediaAction(player, action.trim()))
        return SendResult.Ok
    }

    fun requestNowPlaying(): SendResult {
        notConnected()?.let { return it }
        enqueueMessage(WifiInputMessage.GetNowPlaying)
        return SendResult.Ok
    }

    fun setVolume(level: Int? = null, muted: Boolean? = null): SendResult {
        notConnected()?.let { return it }
        if (level == null && muted == null) return SendResult.Ok
        enqueueMessage(WifiInputMessage.SetVolume(level?.coerceIn(0, 100), muted))
        return SendResult.Ok
    }

    fun requestVolume(): SendResult {
        notConnected()?.let { return it }
        enqueueMessage(WifiInputMessage.GetVolume)
        return SendResult.Ok
    }

    fun sendPresentationAction(mode: String, action: String): SendResult {
        notConnected()?.let { return it }
        if (action.isBlank()) return SendResult.Ok
        enqueueMessage(WifiInputMessage.PresentationAction(mode, action.trim()))
        return SendResult.Ok
    }

    fun sendSpotlight(
        enabled: Boolean,
        mode: String = "spotlight",
        x: Float? = null,
        y: Float? = null,
        dx: Float? = null,
        dy: Float? = null,
        radius: Int? = null,
        opacity: Float? = null
    ): SendResult {
        notConnected()?.let { return it }
        enqueueMessage(
            WifiInputMessage.Spotlight(
                enabled = enabled,
                mode = mode,
                x = x,
                y = y,
                dx = dx,
                dy = dy,
                radius = radius,
                opacity = opacity
            )
        )
        return SendResult.Ok
    }

    fun requestPcApps(): SendResult {
        notConnected()?.let { return it }
        enqueueMessage(WifiInputMessage.ListPcApps)
        return SendResult.Ok
    }

    fun launchPcApp(appId: String): SendResult {
        notConnected()?.let { return it }
        if (appId.isBlank()) return SendResult.NotSupported("App ID cannot be blank.")
        enqueueMessage(WifiInputMessage.LaunchPcApp(appId.trim()))
        return SendResult.Ok
    }

    fun sendPowerAction(action: String, confirm: Boolean = false): SendResult {
        notConnected()?.let { return it }
        enqueueMessage(WifiInputMessage.PowerAction(action.trim().lowercase(), confirm))
        return SendResult.Ok
    }

    override fun launchApp(target: String) =
        SendResult.NotSupported("Wi-Fi Input mode cannot launch TV apps. Use Wi-Fi mode for that.")

    override fun listApps() =
        SendResult.NotSupported("Wi-Fi Input mode cannot list TV apps. Use Wi-Fi mode for that.")

    private fun closeResources(expectedGen: Long? = null) {
        val clientToClose: OkHttpClient?
        synchronized(resourceLock) {
            if (expectedGen != null && connectionGen.get() != expectedGen) return
            heartbeatExecutor?.shutdownNow()
            heartbeatExecutor = null
            try { writer?.close() } catch (_: Exception) {}
            writer = null
            try { socket?.close() } catch (_: Exception) {}
            socket = null
            try { webSocket?.close(1000, "closed") } catch (_: Exception) {}
            try { webSocket?.cancel() } catch (_: Exception) {}
            webSocket = null
            clientToClose = okHttpClient
            okHttpClient = null
        }
        if (clientToClose != null) {
            try { clientToClose.dispatcher.cancelAll() } catch (_: Exception) {}
            try { clientToClose.dispatcher.executorService.shutdownNow() } catch (_: Exception) {}
            try { clientToClose.connectionPool.evictAll() } catch (_: Exception) {}
        }
    }

    override fun close() {
        closed = true
        connectionGen.incrementAndGet()
        linked.set(false)
        closeResources()
        writeExecutor.shutdownNow()
    }
}
