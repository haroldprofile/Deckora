package com.harold.tvremote

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

interface InputEventSink {
    fun onRemoteKey(key: RemoteKey, action: String)
    fun onPcKey(key: PcKey)
    fun onCombo(modifiers: Int, usage: Int)
    fun onKeyDown(modifiers: Int, usage: Int)
    fun onReleaseAll()
    fun onChar(ch: String, modifiers: Int)
    fun onText(text: String)
    fun onMouseMove(dx: Int, dy: Int)
    fun onMouseClick(buttons: Int)
    fun onMouseDown(buttons: Int)
    fun onMouseUp(buttons: Int)
    fun onMouseDrag(buttons: Int, dx: Int, dy: Int)
    fun onMouseScroll(delta: Int)
}

sealed class DecodedHidInput {
    data class TextChar(val ch: Char) : DecodedHidInput()
    data class Special(val key: PcKey) : DecodedHidInput()
    data class Nav(val key: RemoteKey) : DecodedHidInput()
    data class EditAction(val name: String) : DecodedHidInput() // COPY, PASTE, CUT, SELECT_ALL
}

/**
 * Pure-JVM reverse decoder from USB HID usages + modifier bitmask to logical actions/characters.
 */
object HidUsageDecoder {
    private const val PUNCTUATION = "-=[]\\;'`,./"
    private val punctuationUsages = intArrayOf(0x2D, 0x2E, 0x2F, 0x30, 0x31, 0x33, 0x34, 0x35, 0x36, 0x37, 0x38)
    private const val SHIFTED = "_+{}|:\"~<>?"
    private const val SHIFTED_DIGITS = "!@#$%^&*("

    fun decode(modifiers: Int, usage: Int): DecodedHidInput? {
        val hasCtrl = (modifiers and HidKeyMap.CTRL) != 0
        val hasShift = (modifiers and HidKeyMap.SHIFT) != 0
        val hasAlt = (modifiers and HidKeyMap.ALT) != 0
        val hasMeta = (modifiers and HidKeyMap.META) != 0

        if (hasCtrl && !hasAlt && !hasMeta) {
            when (usage) {
                0x04 -> return DecodedHidInput.EditAction("SELECT_ALL")
                0x06 -> return DecodedHidInput.EditAction("COPY")
                0x19 -> return DecodedHidInput.EditAction("PASTE")
                0x1B -> return DecodedHidInput.EditAction("CUT")
            }
        }

        when (usage) {
            0x28 -> return DecodedHidInput.Nav(RemoteKey.ENTER)
            0x29 -> return DecodedHidInput.Special(PcKey.ESCAPE)
            0x2A -> return DecodedHidInput.Special(PcKey.BACKSPACE)
            0x2B -> return DecodedHidInput.Special(PcKey.TAB)
            0x2C -> return DecodedHidInput.TextChar(' ')
            0x4B -> return DecodedHidInput.Special(PcKey.PAGE_UP)
            0x4C -> return DecodedHidInput.Special(PcKey.DELETE)
            0x4E -> return DecodedHidInput.Special(PcKey.PAGE_DOWN)
            0x4F -> return DecodedHidInput.Nav(RemoteKey.RIGHT)
            0x50 -> return DecodedHidInput.Nav(RemoteKey.LEFT)
            0x51 -> return DecodedHidInput.Nav(RemoteKey.DOWN)
            0x52 -> return DecodedHidInput.Nav(RemoteKey.UP)
            0x65 -> return DecodedHidInput.Nav(RemoteKey.MENU)
        }

        if (usage in 0x04..0x1D) {
            val base = ('a'.code + (usage - 0x04)).toChar()
            return DecodedHidInput.TextChar(if (hasShift) base.uppercaseChar() else base)
        }
        if (usage in 0x1E..0x26) {
            val idx = usage - 0x1E
            val ch = if (hasShift) SHIFTED_DIGITS[idx] else ('1'.code + idx).toChar()
            return DecodedHidInput.TextChar(ch)
        }
        if (usage == 0x27) {
            return DecodedHidInput.TextChar(if (hasShift) ')' else '0')
        }
        val pIdx = punctuationUsages.indexOf(usage)
        if (pIdx >= 0) {
            return DecodedHidInput.TextChar(if (hasShift) SHIFTED[pIdx] else PUNCTUATION[pIdx])
        }
        return null
    }
}

/**
 * TCP NDJSON server running on Android (inside PcWebcamService) so another phone or PC
 * can remotely control this Android device over Wi-Fi or Wi-Fi Direct.
 */
class AndroidInputReceiver(
    val port: Int = WifiInputConfig.DEFAULT_PORT,
    private val deviceNameProvider: () -> String = { "Android Device" },
    private val pinProvider: () -> String = { "" },
    private val sinkProvider: () -> InputEventSink?,
    private val onNotice: (String) -> Unit = {},
    private val onError: (String) -> Unit = {},
    private val capabilitiesProvider: () -> List<String> = { DEFAULT_CAPABILITIES },
    private val onClipboardSet: ((WifiInputMessage.ClipboardSet) -> WifiInputMessage.CommandResultMsg)? = null,
    private val onClipboardGet: ((WifiInputMessage.ClipboardGet) -> WifiInputMessage.ClipboardData)? = null,
    private val onScreenshotGet: ((WifiInputMessage.ScreenshotGet) -> WifiInputMessage.ClipboardData)? = null,
    private val onFileOffer: ((WifiInputMessage.FileOffer) -> WifiInputMessage.FileAccept)? = null,
    private val onFileChunk: ((WifiInputMessage.FileChunk) -> Unit)? = null,
    private val onFileComplete: ((WifiInputMessage.FileComplete) -> WifiInputMessage.FileComplete?)? = null,
    private val onTransferAborted: ((String) -> Unit)? = null
) {
    companion object {
        val DEFAULT_CAPABILITIES: List<String> = listOf(
            WifiInputConfig.CAP_CLIPBOARD_TEXT,
            WifiInputConfig.CAP_CLIPBOARD_IMAGE,
            WifiInputConfig.CAP_FILE_TRANSFER
        )
    }
    private val running = AtomicBoolean(false)

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    var actualPort: Int = port
        private set

    private val clientSockets = CopyOnWriteArrayList<Socket>()

    val isRunning: Boolean get() = running.get()

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        return try {
            val srv = ServerSocket(port).apply {
                reuseAddress = true
            }
            serverSocket = srv
            actualPort = srv.localPort
            thread(name = "android-input-rx") {
                try {
                    while (running.get()) {
                        val client = srv.accept()
                        client.tcpNoDelay = true
                        clientSockets.add(client)
                        thread(name = "android-input-client") {
                            handleClient(client)
                        }
                    }
                } catch (_: Exception) {
                }
            }
            true
        } catch (e: Exception) {
            running.set(false)
            onError("Could not start Android Input Receiver on port $port: ${e.message}")
            false
        }
    }

    private fun handleClient(client: Socket) {
        val activeTransferIds = linkedSetOf<String>()
        try {
            client.soTimeout = 15_000
            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
            val writer = BufferedWriter(OutputStreamWriter(client.getOutputStream(), Charsets.UTF_8))

            val firstLine = reader.readLine() ?: return
            val hello = WifiInputProtocol.parse(firstLine) as? WifiInputMessage.Hello
            if (hello == null) {
                writer.write(
                    WifiInputProtocol.encodeLine(
                        WifiInputMessage.HelloAck(
                            ok = false,
                            name = deviceNameProvider(),
                            platform = "android",
                            error = "Expected hello handshake"
                        )
                    )
                )
                writer.flush()
                return
            }

            val expectedPin = pinProvider().trim()
            if (expectedPin.isNotEmpty() && hello.pin.trim() != expectedPin) {
                writer.write(
                    WifiInputProtocol.encodeLine(
                        WifiInputMessage.HelloAck(
                            ok = false,
                            name = deviceNameProvider(),
                            platform = "android",
                            error = "Invalid PIN"
                        )
                    )
                )
                writer.flush()
                onNotice("Rejected Wi-Fi Input client: wrong PIN.")
                return
            }

            writer.write(
                WifiInputProtocol.encodeLine(
                    WifiInputMessage.HelloAck(
                        ok = true,
                        name = deviceNameProvider(),
                        platform = "android",
                        error = "",
                        capabilities = capabilitiesProvider()
                    )
                )
            )
            writer.flush()

            var warnedAccessibility = false
            while (running.get()) {
                val line = try {
                    reader.readLine()
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } ?: break
                val msg = WifiInputProtocol.parse(line) ?: continue
                if (msg is WifiInputMessage.Ping) {
                    writer.write(WifiInputProtocol.encodeLine(WifiInputMessage.Pong))
                    writer.flush()
                    continue
                }
                if (handleExtendedMessage(msg, writer, activeTransferIds)) {
                    continue
                }
                val sink = sinkProvider()
                if (sink == null) {
                    if (!warnedAccessibility) {
                        warnedAccessibility = true
                        onNotice("Enable 'Deckora input receiver' in Android Accessibility settings to receive remote control.")
                    }
                    continue
                }
                warnedAccessibility = false
                dispatchMessage(sink, msg)
            }
        } catch (_: Exception) {
        } finally {
            activeTransferIds.forEach { tid ->
                try { onTransferAborted?.invoke(tid) } catch (_: Exception) {}
            }
            activeTransferIds.clear()
            clientSockets.remove(client)
            try { client.close() } catch (_: Exception) {}
        }
    }

    private fun handleExtendedMessage(
        msg: WifiInputMessage,
        writer: BufferedWriter,
        activeTransferIds: MutableSet<String>
    ): Boolean {
        when (msg) {
            is WifiInputMessage.ClipboardSet -> {
                val result = onClipboardSet?.invoke(msg) ?: WifiInputMessage.CommandResultMsg(
                    ok = false,
                    action = "clipboard_set",
                    message = "Clipboard receiver not configured on this device."
                )
                writer.write(WifiInputProtocol.encodeLine(result))
                writer.flush()
                return true
            }
            is WifiInputMessage.ClipboardGet -> {
                val data = onClipboardGet?.invoke(msg) ?: WifiInputMessage.ClipboardData(
                    ok = false,
                    error = AndroidClipboardBridge.BACKGROUND_CLIPBOARD_ERROR
                )
                writer.write(WifiInputProtocol.encodeLine(data))
                writer.flush()
                return true
            }
            is WifiInputMessage.ScreenshotGet -> {
                val data = onScreenshotGet?.invoke(msg) ?: WifiInputMessage.ClipboardData(
                    ok = false,
                    error = "No screenshot available on target phone yet."
                )
                writer.write(WifiInputProtocol.encodeLine(data))
                writer.flush()
                return true
            }
            is WifiInputMessage.FileOffer -> {
                val sanitized = msg.copy(fileName = WifiInputProtocol.sanitizeFileName(msg.fileName))
                val accept = onFileOffer?.invoke(sanitized) ?: WifiInputMessage.FileAccept(
                    transferId = sanitized.transferId,
                    accepted = false,
                    streamPort = 0,
                    reason = "File transfer receiver is not enabled on target device."
                )
                if (accept.accepted) {
                    activeTransferIds.add(sanitized.transferId)
                }
                writer.write(WifiInputProtocol.encodeLine(accept))
                writer.flush()
                return true
            }
            is WifiInputMessage.FileChunk -> {
                onFileChunk?.invoke(msg)
                return true
            }
            is WifiInputMessage.FileComplete -> {
                activeTransferIds.remove(msg.transferId)
                val ack = onFileComplete?.invoke(msg) ?: WifiInputMessage.FileComplete(
                    transferId = msg.transferId,
                    ok = msg.ok,
                    sha256 = msg.sha256,
                    error = msg.error
                )
                writer.write(WifiInputProtocol.encodeLine(ack))
                writer.flush()
                return true
            }
            else -> return false
        }
    }

    internal fun dispatchMessage(sink: InputEventSink, msg: WifiInputMessage) {
        when (msg) {
            is WifiInputMessage.Key -> sink.onRemoteKey(msg.key, msg.action)
            is WifiInputMessage.PcKeyMsg -> sink.onPcKey(msg.pcKey)
            is WifiInputMessage.Combo -> sink.onCombo(msg.modifiers, msg.usage)
            is WifiInputMessage.KeyDown -> sink.onKeyDown(msg.modifiers, msg.usage)
            WifiInputMessage.ReleaseAll -> sink.onReleaseAll()
            is WifiInputMessage.CharInput -> sink.onChar(msg.char, msg.modifiers)
            is WifiInputMessage.TextInput -> sink.onText(msg.text)
            is WifiInputMessage.MouseMove -> sink.onMouseMove(msg.dx, msg.dy)
            is WifiInputMessage.MouseClick -> sink.onMouseClick(msg.buttons)
            is WifiInputMessage.MouseDown -> sink.onMouseDown(msg.buttons)
            is WifiInputMessage.MouseUp -> sink.onMouseUp(msg.buttons)
            is WifiInputMessage.MouseDrag -> sink.onMouseDrag(msg.buttons, msg.dx, msg.dy)
            is WifiInputMessage.MouseScroll -> sink.onMouseScroll(msg.delta)
            is WifiInputMessage.Hello,
            is WifiInputMessage.HelloAck,
            WifiInputMessage.Ping,
            WifiInputMessage.Pong -> Unit
        }
    }

    fun stop() {
        running.set(false)
        clientSockets.forEach { sock ->
            try { sock.close() } catch (_: Exception) {}
        }
        clientSockets.clear()
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }
}
