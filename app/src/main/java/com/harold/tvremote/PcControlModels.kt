package com.harold.tvremote

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import kotlin.math.abs

enum class FullScreenMode {
    NONE,
    KEYBOARD,
    KEYBOARD_TOUCHPAD,
    TOUCHPAD
}

enum class BtScanStep {
    READY_TO_SCAN,
    REQUEST_PERMISSIONS,
    REQUEST_ENABLE_BT,
    UNSUPPORTED_NO_ADAPTER
}

object BluetoothEnableFlow {
    fun planScan(
        btPresent: Boolean,
        missingPerms: List<String>,
        btEnabled: Boolean
    ): BtScanStep = when {
        !btPresent -> BtScanStep.UNSUPPORTED_NO_ADAPTER
        missingPerms.isNotEmpty() -> BtScanStep.REQUEST_PERMISSIONS
        !btEnabled -> BtScanStep.REQUEST_ENABLE_BT
        else -> BtScanStep.READY_TO_SCAN
    }
}

data class BluetoothDiscoveredDevice(
    val name: String,
    val address: String,
    val rssi: Int? = null,
    val bonded: Boolean = false
)

data class BluetoothScanState(
    val scanning: Boolean = false,
    val pairedDevices: List<BluetoothDiscoveredDevice> = emptyList(),
    val availableDevices: List<BluetoothDiscoveredDevice> = emptyList(),
    val statusMessage: String = "",
    val btEnabled: Boolean = false
)

enum class MediaPlayerProfile(val label: String, val wireName: String) {
    AUTO("Auto", "auto"),
    YOUTUBE("YouTube", "youtube"),
    NETFLIX("Netflix", "netflix"),
    VLC("VLC", "vlc"),
    SPOTIFY("Spotify", "spotify"),
    GENERIC("Generic", "generic");

    companion object {
        fun fromWireName(raw: String?): MediaPlayerProfile =
            values().firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: AUTO
    }
}

data class NowPlayingState(
    val player: String = "generic",
    val appName: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val status: String = "stopped",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val artworkHash: String = "",
    val artworkMime: String = "",
    val artworkBase64: String = ""
)

data class VolumeState(
    val level: Int = 50,
    val muted: Boolean = false
)

data class SlideInfoState(
    val slideIndex: Int = 0,
    val totalSlides: Int = 0,
    val title: String = "",
    val notes: String = "",
    val inSlideshow: Boolean = false
)

data class PcAppEntry(
    val id: String,
    val name: String,
    val category: String = "",
    val source: String = ""
)

data class SpotlightState(
    val enabled: Boolean = false,
    val mode: String = "spotlight",
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val radius: Int = 110,
    val opacity: Float = 0.65f
)

data class PresenterTimerState(
    val running: Boolean = false,
    val elapsedSeconds: Int = 0,
    val targetMinutes: Int = 10
) {
    val safeTargetMinutes: Int
        get() = targetMinutes.coerceIn(1, 120)

    val targetSeconds: Int
        get() = safeTargetMinutes * 60

    val remainingSeconds: Int
        get() = targetSeconds - elapsedSeconds

    val isOvertime: Boolean
        get() = elapsedSeconds > targetSeconds

    val formattedElapsed: String
        get() {
            val s = elapsedSeconds.coerceAtLeast(0)
            return "%02d:%02d".format(s / 60, s % 60)
        }

    val formattedRemaining: String
        get() {
            val rem = remainingSeconds
            val a = abs(rem)
            val sign = if (rem < 0) "-" else ""
            return "%s%02d:%02d".format(sign, a / 60, a % 60)
        }

    fun start(): PresenterTimerState = copy(running = true)

    fun pause(): PresenterTimerState = copy(running = false)

    fun reset(): PresenterTimerState = copy(running = false, elapsedSeconds = 0)

    fun tick(seconds: Int = 1): PresenterTimerState =
        if (!running || seconds <= 0) this else copy(elapsedSeconds = elapsedSeconds + seconds)

    fun withTargetMinutes(minutes: Int): PresenterTimerState =
        copy(targetMinutes = minutes.coerceIn(1, 120))
}

data class CustomPcShortcut(
    val id: String,
    val label: String,
    val modifiers: Int,
    val usage: Int,
    val keyLabel: String,
    val category: String = "Custom",
    val isBuiltIn: Boolean = false
)

object DefaultPcShortcuts {
    val presets: List<CustomPcShortcut> = listOf(
        // Productivity
        CustomPcShortcut("builtin_copy", "Copy", HidKeyMap.CTRL, 0x06, "C", "Productivity", isBuiltIn = true),
        CustomPcShortcut("builtin_paste", "Paste", HidKeyMap.CTRL, 0x19, "V", "Productivity", isBuiltIn = true),
        CustomPcShortcut("builtin_cut", "Cut", HidKeyMap.CTRL, 0x1B, "X", "Productivity", isBuiltIn = true),
        CustomPcShortcut("builtin_undo", "Undo", HidKeyMap.CTRL, 0x1D, "Z", "Productivity", isBuiltIn = true),
        CustomPcShortcut("builtin_redo", "Redo", HidKeyMap.CTRL, 0x1C, "Y", "Productivity", isBuiltIn = true),
        CustomPcShortcut("builtin_select_all", "Select All", HidKeyMap.CTRL, 0x04, "A", "Productivity", isBuiltIn = true),
        CustomPcShortcut("builtin_save", "Save", HidKeyMap.CTRL, 0x16, "S", "Productivity", isBuiltIn = true),
        CustomPcShortcut("builtin_find", "Find", HidKeyMap.CTRL, 0x09, "F", "Productivity", isBuiltIn = true),
        // Window
        CustomPcShortcut("builtin_alt_tab", "Switch App", HidKeyMap.ALT, 0x2B, "Tab", "Window", isBuiltIn = true),
        CustomPcShortcut("builtin_alt_f4", "Close App", HidKeyMap.ALT, 0x3D, "F4", "Window", isBuiltIn = true),
        CustomPcShortcut("builtin_win_d", "Desktop", HidKeyMap.META, 0x07, "D", "Window", isBuiltIn = true),
        CustomPcShortcut("builtin_win_l", "Lock PC", HidKeyMap.META, 0x0F, "L", "Window", isBuiltIn = true),
        CustomPcShortcut("builtin_task_mgr", "Task Manager", HidKeyMap.CTRL or HidKeyMap.SHIFT, 0x29, "Esc", "Window", isBuiltIn = true),
        CustomPcShortcut("builtin_snip", "Screenshot", HidKeyMap.META or HidKeyMap.SHIFT, 0x16, "S", "Window", isBuiltIn = true),
        // Browser
        CustomPcShortcut("builtin_new_tab", "New Tab", HidKeyMap.CTRL, 0x17, "T", "Browser", isBuiltIn = true),
        CustomPcShortcut("builtin_close_tab", "Close Tab", HidKeyMap.CTRL, 0x1A, "W", "Browser", isBuiltIn = true),
        CustomPcShortcut("builtin_reopen_tab", "Reopen Tab", HidKeyMap.CTRL or HidKeyMap.SHIFT, 0x17, "T", "Browser", isBuiltIn = true),
        CustomPcShortcut("builtin_address_bar", "Address Bar", HidKeyMap.CTRL, 0x0F, "L", "Browser", isBuiltIn = true),
        CustomPcShortcut("builtin_zoom_in", "Zoom In", HidKeyMap.CTRL, 0x2E, "=", "Browser", isBuiltIn = true),
        CustomPcShortcut("builtin_zoom_out", "Zoom Out", HidKeyMap.CTRL, 0x2D, "-", "Browser", isBuiltIn = true)
    )
}

object CustomShortcutCodec {
    fun encode(list: List<CustomPcShortcut>): String {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("label", s.label)
                    .put("modifiers", s.modifiers and 0x0F)
                    .put("usage", s.usage and 0xFF)
                    .put("keyLabel", s.keyLabel)
                    .put("category", s.category)
                    .put("isBuiltIn", s.isBuiltIn)
            )
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<CustomPcShortcut> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(text)
            val result = mutableListOf<CustomPcShortcut>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val label = obj.optString("label", "").trim()
                val usage = obj.optInt("usage", -1)
                if (id.isEmpty() || label.isEmpty() || usage !in 0..255) continue
                val modifiers = obj.optInt("modifiers", 0) and 0x0F
                val keyLabel = obj.optString("keyLabel", "").trim().ifEmpty { "Key" }
                val category = obj.optString("category", "Custom").trim().ifEmpty { "Custom" }
                val isBuiltIn = obj.optBoolean("isBuiltIn", false)
                result.add(
                    CustomPcShortcut(
                        id = id,
                        label = label,
                        modifiers = modifiers,
                        usage = usage,
                        keyLabel = keyLabel,
                        category = category,
                        isBuiltIn = isBuiltIn
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }
}

data class PcPairingQrPayload(
    val lanHost: String = "",
    val port: Int = WifiInputConfig.DEFAULT_PORT,
    val token: String = "",
    val pcName: String = "",
    val remoteEndpoint: String = "",
    val version: Int = 1
) {
    fun redactedSummary(): String {
        val namePart = pcName.ifBlank { "PC" }
        val lanPart = if (lanHost.isNotBlank()) "$lanHost:$port" else "(no LAN IP)"
        val remotePart = if (remoteEndpoint.isNotBlank()) " + remote" else ""
        return "$namePart @ $lanPart$remotePart"
    }
}

object PcPairingQrCodec {
    private val TOKEN_REGEX = Regex("^[A-Za-z0-9_-]{4,32}$")

    fun isValidToken(token: String): Boolean = TOKEN_REGEX.matches(token.trim())

    fun encode(payload: PcPairingQrPayload): String {
        val parts = mutableListOf<String>()
        fun addParam(k: String, v: String) {
            parts.add("$k=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}")
        }
        addParam("v", payload.version.toString())
        if (payload.lanHost.isNotBlank()) addParam("h", payload.lanHost.trim())
        addParam("p", payload.port.coerceIn(1, 65535).toString())
        if (payload.token.isNotBlank()) addParam("t", payload.token.trim())
        if (payload.pcName.isNotBlank()) addParam("n", payload.pcName.trim())
        if (payload.remoteEndpoint.isNotBlank()) {
            addParam("r", WifiInputEndpointResolver.normalizeRemoteEndpoint(payload.remoteEndpoint))
        }
        return "tvremote://pair?${parts.joinToString("&")}"
    }

    fun parse(raw: String?): PcPairingQrPayload? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return try {
            val uri = URI(text)
            if (!"tvremote".equals(uri.scheme, ignoreCase = true)) return null
            if (!"pair".equals(uri.host, ignoreCase = true)) return null
            val rawQuery = uri.rawQuery ?: return null
            val params = mutableMapOf<String, String>()
            rawQuery.split("&").forEach { pair ->
                if (pair.isEmpty()) return@forEach
                val idx = pair.indexOf('=')
                val k = if (idx >= 0) pair.substring(0, idx) else pair
                val v = if (idx >= 0) pair.substring(idx + 1) else ""
                val decodedKey = URLDecoder.decode(k, StandardCharsets.UTF_8.name()).trim()
                val decodedVal = URLDecoder.decode(v, StandardCharsets.UTF_8.name()).trim()
                if (decodedKey.isNotEmpty()) {
                    params[decodedKey] = decodedVal
                }
            }

            val vRaw = params["v"].orEmpty()
            val version = vRaw.toIntOrNull() ?: return null
            if (version != 1) return null

            val portRaw = params["p"].orEmpty()
            val port = if (portRaw.isEmpty()) {
                WifiInputConfig.DEFAULT_PORT
            } else {
                val parsed = portRaw.toIntOrNull() ?: return null
                if (parsed !in 1..65535) return null
                parsed
            }

            val lanHost = params["h"].orEmpty().trim()
            val rawRemote = params["r"].orEmpty().trim()
            val remote = WifiInputEndpointResolver.normalizeRemoteEndpoint(rawRemote)
            if (remote.isNotEmpty()) {
                val allowedScheme = remote.startsWith("wss://", ignoreCase = true) ||
                    remote.startsWith("ws://", ignoreCase = true) ||
                    remote.startsWith("tcp://", ignoreCase = true)
                if (!allowedScheme) return null
            }

            if (lanHost.isEmpty() && remote.isEmpty()) return null

            val token = params["t"].orEmpty().trim()
            if (!isValidToken(token)) return null

            val pcName = params["n"].orEmpty().trim()

            PcPairingQrPayload(
                lanHost = lanHost,
                port = port,
                token = token,
                pcName = pcName,
                remoteEndpoint = remote,
                version = version
            )
        } catch (_: Exception) {
            null
        }
    }
}

sealed class EndpointCandidate {
    data class LanTcp(val host: String, val port: Int) : EndpointCandidate()
    data class RemoteWs(val url: String) : EndpointCandidate()
    data class RemoteTcp(val host: String, val port: Int) : EndpointCandidate()
}

object WifiInputEndpointResolver {
    fun normalizeRemoteEndpoint(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("https://", ignoreCase = true) ->
                "wss://" + trimmed.substring("https://".length)
            trimmed.startsWith("http://", ignoreCase = true) ->
                "ws://" + trimmed.substring("http://".length)
            else -> trimmed
        }
    }

    fun buildCandidateChain(
        lanHost: String,
        lanPort: Int = WifiInputConfig.DEFAULT_PORT,
        remoteEndpoint: String = ""
    ): List<EndpointCandidate> {
        val out = mutableListOf<EndpointCandidate>()
        val safePort = if (lanPort in 1..65535) lanPort else WifiInputConfig.DEFAULT_PORT
        val cleanLan = lanHost.trim()
        if (cleanLan.isNotEmpty()) {
            out.add(EndpointCandidate.LanTcp(cleanLan, safePort))
        }

        val remote = normalizeRemoteEndpoint(remoteEndpoint)
        if (remote.isNotEmpty()) {
            when {
                remote.startsWith("ws://", ignoreCase = true) ||
                    remote.startsWith("wss://", ignoreCase = true) -> {
                    out.add(EndpointCandidate.RemoteWs(remote))
                }
                remote.startsWith("tcp://", ignoreCase = true) -> {
                    try {
                        val uri = URI(remote)
                        val host = uri.host?.trim().orEmpty()
                        val port = if (uri.port in 1..65535) uri.port else safePort
                        if (host.isNotEmpty()) {
                            out.add(EndpointCandidate.RemoteTcp(host, port))
                        }
                    } catch (_: Exception) {
                    }
                }
                else -> {
                    val colon = remote.lastIndexOf(':')
                    if (colon > 0 && colon < remote.lastIndex) {
                        val hostPart = remote.substring(0, colon).trim()
                        val portPart = remote.substring(colon + 1).trim().toIntOrNull()
                        if (hostPart.isNotEmpty() && portPart != null && portPart in 1..65535) {
                            out.add(EndpointCandidate.RemoteTcp(hostPart, portPart))
                        } else if (hostPart.isNotEmpty()) {
                            out.add(EndpointCandidate.RemoteTcp(remote, safePort))
                        }
                    } else {
                        out.add(EndpointCandidate.RemoteTcp(remote, safePort))
                    }
                }
            }
        }
        return out
    }
}

object ReconnectPolicy {
    const val DEFAULT_COOLDOWN_MS = 2_000L

    fun isStatusConnected(status: String): Boolean =
        status == "Paired" || status == "IR ready"

    fun shouldReconnectOnUnlock(
        enabled: Boolean,
        mode: ConnectionMode,
        hasTarget: Boolean,
        currentStatus: String,
        userDisconnected: Boolean,
        nowMs: Long,
        lastAttemptMs: Long,
        cooldownMs: Long = DEFAULT_COOLDOWN_MS
    ): Boolean {
        if (!enabled) return false
        if (mode == ConnectionMode.IR) return false
        if (!hasTarget) return false
        if (userDisconnected) return false
        if (isStatusConnected(currentStatus)) return false
        if (currentStatus == "Connecting...") return false
        if (nowMs - lastAttemptMs < cooldownMs) return false
        return true
    }
}
