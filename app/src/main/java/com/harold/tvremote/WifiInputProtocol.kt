package com.harold.tvremote

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object WifiInputConfig {
    const val DEFAULT_PORT = 50007
    const val DEFAULT_FILE_TRANSFER_PORT = 50008
    const val PROTOCOL_VERSION = 1
    const val HEARTBEAT_INTERVAL_MS = 5_000L
    const val CONNECT_TIMEOUT_MS = 4_000
    const val LAN_FAST_TIMEOUT_MS = 1_500
    const val READ_TIMEOUT_MS = 12_000
    const val MAX_DELTA = 4096
    const val MAX_INCOMING_CHARS = 262_144
    const val MAX_ARTWORK_BASE64_CHARS = 65_536
    const val MAX_CLIPBOARD_TEXT_CHARS = 65_536
    const val MAX_CLIPBOARD_IMAGE_BYTES = 144 * 1024
    const val MAX_CLIPBOARD_IMAGE_BASE64_CHARS = 196_608
    const val MAX_FILE_CHUNK_BYTES = 131_072
    const val DEFAULT_FILE_CHUNK_SIZE = 65_536

    const val CAP_CLIPBOARD_TEXT = "clipboard_text"
    const val CAP_CLIPBOARD_IMAGE = "clipboard_image"
    const val CAP_SCREENSHOT_PULL = "screenshot_pull"
    const val CAP_FILE_TRANSFER = "file_transfer"
}

enum class WifiInputTransport(val label: String) {
    LOCAL_WIFI("Local Wi-Fi"),
    WIFI_DIRECT("Wi-Fi Direct")
}

enum class WifiInputTarget(val label: String, val wireName: String) {
    PC("PC (Win / Mac / Linux)", "pc"),
    ANDROID("Android Phone / TV", "android");

    companion object {
        fun fromWireName(raw: String?): WifiInputTarget =
            values().firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) } ?: PC
    }
}

open class WifiInputMessage {
    data class Hello(
        val client: String = "TvRemote",
        val version: Int = WifiInputConfig.PROTOCOL_VERSION,
        val target: WifiInputTarget = WifiInputTarget.PC,
        val pin: String = ""
    ) : WifiInputMessage()

    data class HelloAck(
        val ok: Boolean,
        val name: String = "",
        val platform: String = "",
        val error: String = "",
        val capabilities: List<String> = emptyList()
    ) : WifiInputMessage()

    object Ping : WifiInputMessage()
    object Pong : WifiInputMessage()

    data class Key(val key: RemoteKey, val action: String = "tap") : WifiInputMessage()
    data class PcKeyMsg(val pcKey: PcKey) : WifiInputMessage()
    data class Combo(val modifiers: Int, val usage: Int) : WifiInputMessage()
    data class KeyDown(val modifiers: Int, val usage: Int) : WifiInputMessage()
    object ReleaseAll : WifiInputMessage()
    data class CharInput(val char: String, val modifiers: Int = 0) : WifiInputMessage()
    data class TextInput(val text: String) : WifiInputMessage()
    data class MouseMove(val dx: Int, val dy: Int) : WifiInputMessage()
    data class MouseClick(val buttons: Int) : WifiInputMessage()
    data class MouseDown(val buttons: Int) : WifiInputMessage()
    data class MouseUp(val buttons: Int) : WifiInputMessage()
    data class MouseDrag(val buttons: Int, val dx: Int, val dy: Int) : WifiInputMessage()
    data class MouseScroll(val delta: Int) : WifiInputMessage()

    // ---- R4-R7 Client -> Server messages ----
    data class MediaAction(
        val player: MediaPlayerProfile = MediaPlayerProfile.AUTO,
        val action: String
    ) : WifiInputMessage()

    object GetNowPlaying : WifiInputMessage()

    data class SetVolume(
        val level: Int? = null,
        val muted: Boolean? = null
    ) : WifiInputMessage()

    object GetVolume : WifiInputMessage()

    data class PresentationAction(
        val mode: String = "powerpoint",
        val action: String
    ) : WifiInputMessage()

    data class Spotlight(
        val enabled: Boolean,
        val mode: String = "spotlight",
        val x: Float? = null,
        val y: Float? = null,
        val dx: Float? = null,
        val dy: Float? = null,
        val radius: Int? = null,
        val opacity: Float? = null
    ) : WifiInputMessage()

    object ListPcApps : WifiInputMessage()
    data class LaunchPcApp(val appId: String) : WifiInputMessage()
    data class PowerAction(val action: String, val confirm: Boolean = false) : WifiInputMessage()
    data class AuthResponse(val hmac: String) : WifiInputMessage()

    // ---- R4-R7 Server -> Client messages ----
    data class AuthChallenge(val nonce: String) : WifiInputMessage()

    data class NowPlaying(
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
    ) : WifiInputMessage()

    data class VolumeStateMsg(
        val level: Int,
        val muted: Boolean
    ) : WifiInputMessage()

    data class SlideInfoMsg(
        val slideIndex: Int,
        val totalSlides: Int,
        val title: String = "",
        val notes: String = "",
        val inSlideshow: Boolean = false
    ) : WifiInputMessage()

    data class PcAppsMsg(val apps: List<PcAppEntry>) : WifiInputMessage()

    data class SpotlightStateMsg(
        val enabled: Boolean,
        val mode: String = "spotlight",
        val x: Float = 0.5f,
        val y: Float = 0.5f,
        val radius: Int = 110,
        val opacity: Float = 0.65f
    ) : WifiInputMessage()

    data class CommandResultMsg(
        val ok: Boolean,
        val action: String = "",
        val message: String = ""
    ) : WifiInputMessage()

    // ---- R4 Clipboard, Screenshot & File Transfer messages ----
    data class ClipboardSet(
        val mime: String,
        val text: String = "",
        val imageBase64: String = "",
        val sha256: String = ""
    ) : WifiInputMessage()

    data class ClipboardGet(
        val kind: String = "any"
    ) : WifiInputMessage()

    data class ScreenshotGet(
        val source: String = "peer"
    ) : WifiInputMessage()

    data class ClipboardData(
        val ok: Boolean,
        val mime: String = "text/plain",
        val text: String = "",
        val imageBase64: String = "",
        val source: String = "",
        val timestampMs: Long = 0L,
        val error: String = ""
    ) : WifiInputMessage()

    data class FileOffer(
        val transferId: String,
        val fileName: String,
        val mimeType: String = "application/octet-stream",
        val sizeBytes: Long,
        val sha256: String = "",
        val chunkSize: Int = WifiInputConfig.DEFAULT_FILE_CHUNK_SIZE,
        val httpUrl: String = ""
    ) : WifiInputMessage()

    data class FileAccept(
        val transferId: String,
        val accepted: Boolean,
        val streamPort: Int = WifiInputConfig.DEFAULT_FILE_TRANSFER_PORT,
        val reason: String = ""
    ) : WifiInputMessage()

    data class FileChunk(
        val transferId: String,
        val seq: Int,
        val offset: Long,
        val dataBase64: String
    ) : WifiInputMessage()

    data class FileComplete(
        val transferId: String,
        val ok: Boolean,
        val sha256: String = "",
        val error: String = ""
    ) : WifiInputMessage()
}

object WifiInputProtocol {

    const val DEFAULT_PORT = WifiInputConfig.DEFAULT_PORT

    private val VALID_POWER_ACTIONS = setOf(
        "lock", "sleep", "restart", "shutdown", "cancel_shutdown"
    )
    private val VALID_PLAYBACK_STATUS = setOf("playing", "paused", "stopped")
    private val VALID_CLIPBOARD_MIMES = setOf("text/plain", "image/jpeg", "image/png")
    private val VALID_CLIPBOARD_KINDS = setOf("text", "image", "any")
    private val VALID_SCREENSHOT_SOURCES = setOf("pc", "phone", "peer", "any")

    fun sanitizeFileName(raw: String?): String {
        val base = raw.orEmpty()
            .replace('\\', '/')
            .substringAfterLast('/')
            .replace("\u0000", "")
            .trim()
        val cleaned = buildString(base.length) {
            for (ch in base) {
                if (ch.code < 32 || ch in "<>:\"/\\|?*") {
                    append('_')
                } else {
                    append(ch)
                }
            }
        }.trim('.', ' ')
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "deckora_file" else cleaned.take(180)
    }

    private fun cleanBase64(raw: String?): String =
        raw.orEmpty().replace("\r", "").replace("\n", "").trim()

    private fun decodeBoundedBase64(raw: String?, maxDecodedBytes: Int): ByteArray? {
        val clean = cleanBase64(raw)
        if (clean.isEmpty()) return ByteArray(0)
        val maxChars = ((maxDecodedBytes + 2) / 3) * 4 + 16
        if (clean.length > maxChars) return null
        return try {
            val decoded = Base64.getDecoder().decode(clean)
            if (decoded.size > maxDecodedBytes) null else decoded
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun normalizeClipboardKind(raw: String?): String {
        val k = raw?.trim()?.lowercase().orEmpty()
        return if (k in VALID_CLIPBOARD_KINDS) k else "any"
    }

    private fun normalizeScreenshotSource(raw: String?): String {
        val s = raw?.trim()?.lowercase().orEmpty()
        return if (s in VALID_SCREENSHOT_SOURCES) s else "peer"
    }

    private fun clampDelta(v: Int): Int = v.coerceIn(-WifiInputConfig.MAX_DELTA, WifiInputConfig.MAX_DELTA)

    private fun clampUnitFloat(v: Float): Float =
        if (!v.isFinite()) 0.5f else v.coerceIn(0f, 1f)

    private fun clampDeltaFloat(v: Float): Float =
        if (!v.isFinite()) 0f else v.coerceIn(-1f, 1f)

    private fun clampOpacity(v: Float): Float =
        if (!v.isFinite()) 0.65f else v.coerceIn(0.2f, 0.9f)

    private fun clampRadius(v: Int): Int = v.coerceIn(30, 260)

    private fun normalizeSpotlightMode(raw: String?): String =
        if (raw?.trim().equals("laser", ignoreCase = true)) "laser" else "spotlight"

    private fun normalizePresentationMode(raw: String?): String =
        if (raw?.trim().equals("browser", ignoreCase = true)) "browser" else "powerpoint"

    private fun sanitizeArtworkBase64(raw: String?): String {
        val clean = raw.orEmpty().replace("\r", "").replace("\n", "").trim()
        return if (clean.length > WifiInputConfig.MAX_ARTWORK_BASE64_CHARS) "" else clean
    }

    fun hmacSha256Hex(secret: String, nonce: String): String {
        require(secret.isNotEmpty()) { "Pairing token/PIN cannot be empty." }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(nonce.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun encode(message: WifiInputMessage): String {
        val obj = JSONObject()
        when (message) {
            is WifiInputMessage.Hello -> {
                obj.put("type", "hello")
                    .put("client", message.client)
                    .put("version", message.version)
                    .put("target", message.target.wireName)
                    .put("pin", message.pin)
            }
            is WifiInputMessage.HelloAck -> {
                obj.put("type", "hello_ack")
                    .put("ok", message.ok)
                    .put("name", message.name)
                    .put("platform", message.platform)
                    .put("error", message.error)
                if (message.capabilities.isNotEmpty()) {
                    val arr = JSONArray()
                    message.capabilities
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .forEach { arr.put(it) }
                    if (arr.length() > 0) {
                        obj.put("capabilities", arr)
                    }
                }
            }
            WifiInputMessage.Ping -> obj.put("type", "ping")
            WifiInputMessage.Pong -> obj.put("type", "pong")
            is WifiInputMessage.Key -> {
                obj.put("type", "key")
                    .put("key", message.key.name)
                    .put("action", message.action)
            }
            is WifiInputMessage.PcKeyMsg -> {
                obj.put("type", "pc_key")
                    .put("pcKey", message.pcKey.name)
            }
            is WifiInputMessage.Combo -> {
                obj.put("type", "combo")
                    .put("modifiers", message.modifiers and 0x0F)
                    .put("usage", message.usage and 0xFF)
            }
            is WifiInputMessage.KeyDown -> {
                obj.put("type", "key_down")
                    .put("modifiers", message.modifiers and 0x0F)
                    .put("usage", message.usage and 0xFF)
            }
            WifiInputMessage.ReleaseAll -> obj.put("type", "release_all")
            is WifiInputMessage.CharInput -> {
                obj.put("type", "char")
                    .put("char", message.char)
                    .put("modifiers", message.modifiers and 0x0F)
            }
            is WifiInputMessage.TextInput -> {
                obj.put("type", "text")
                    .put("text", message.text)
            }
            is WifiInputMessage.MouseMove -> {
                obj.put("type", "mouse_move")
                    .put("dx", clampDelta(message.dx))
                    .put("dy", clampDelta(message.dy))
            }
            is WifiInputMessage.MouseClick -> {
                obj.put("type", "mouse_click")
                    .put("buttons", message.buttons and 0x07)
            }
            is WifiInputMessage.MouseDown -> {
                obj.put("type", "mouse_down")
                    .put("buttons", message.buttons and 0x07)
            }
            is WifiInputMessage.MouseUp -> {
                obj.put("type", "mouse_up")
                    .put("buttons", message.buttons and 0x07)
            }
            is WifiInputMessage.MouseDrag -> {
                obj.put("type", "mouse_drag")
                    .put("buttons", message.buttons and 0x07)
                    .put("dx", clampDelta(message.dx))
                    .put("dy", clampDelta(message.dy))
            }
            is WifiInputMessage.MouseScroll -> {
                obj.put("type", "mouse_scroll")
                    .put("delta", clampDelta(message.delta))
            }
            is WifiInputMessage.MediaAction -> {
                obj.put("type", "media_action")
                    .put("player", message.player.wireName)
                    .put("action", message.action.trim())
            }
            WifiInputMessage.GetNowPlaying -> obj.put("type", "get_now_playing")
            is WifiInputMessage.SetVolume -> {
                obj.put("type", "set_volume")
                message.level?.let { obj.put("level", it.coerceIn(0, 100)) }
                message.muted?.let { obj.put("muted", it) }
            }
            WifiInputMessage.GetVolume -> obj.put("type", "get_volume")
            is WifiInputMessage.PresentationAction -> {
                obj.put("type", "presentation_action")
                    .put("mode", normalizePresentationMode(message.mode))
                    .put("action", message.action.trim())
            }
            is WifiInputMessage.Spotlight -> {
                obj.put("type", "spotlight")
                    .put("enabled", message.enabled)
                    .put("mode", normalizeSpotlightMode(message.mode))
                message.x?.let { obj.put("x", clampUnitFloat(it).toDouble()) }
                message.y?.let { obj.put("y", clampUnitFloat(it).toDouble()) }
                message.dx?.let { obj.put("dx", clampDeltaFloat(it).toDouble()) }
                message.dy?.let { obj.put("dy", clampDeltaFloat(it).toDouble()) }
                message.radius?.let { obj.put("radius", clampRadius(it)) }
                message.opacity?.let { obj.put("opacity", clampOpacity(it).toDouble()) }
            }
            WifiInputMessage.ListPcApps -> obj.put("type", "list_pc_apps")
            is WifiInputMessage.LaunchPcApp -> {
                obj.put("type", "launch_pc_app")
                    .put("appId", message.appId.trim())
            }
            is WifiInputMessage.PowerAction -> {
                obj.put("type", "power_action")
                    .put("action", message.action.trim().lowercase())
                    .put("confirm", message.confirm)
            }
            is WifiInputMessage.AuthResponse -> {
                obj.put("type", "auth_response")
                    .put("hmac", message.hmac.trim())
            }
            is WifiInputMessage.AuthChallenge -> {
                obj.put("type", "auth_challenge")
                    .put("nonce", message.nonce.trim())
            }
            is WifiInputMessage.NowPlaying -> {
                val normStatus = message.status.trim().lowercase().let {
                    if (it in VALID_PLAYBACK_STATUS) it else "stopped"
                }
                obj.put("type", "now_playing")
                    .put("player", message.player.trim().ifEmpty { "generic" })
                    .put("appName", message.appName)
                    .put("title", message.title)
                    .put("artist", message.artist)
                    .put("album", message.album)
                    .put("status", normStatus)
                    .put("positionMs", message.positionMs.coerceAtLeast(0L))
                    .put("durationMs", message.durationMs.coerceAtLeast(0L))
                    .put("artworkHash", message.artworkHash)
                    .put("artworkMime", message.artworkMime)
                val cleanArt = sanitizeArtworkBase64(message.artworkBase64)
                if (cleanArt.isNotEmpty()) {
                    obj.put("artworkBase64", cleanArt)
                }
            }
            is WifiInputMessage.VolumeStateMsg -> {
                obj.put("type", "volume_state")
                    .put("level", message.level.coerceIn(0, 100))
                    .put("muted", message.muted)
            }
            is WifiInputMessage.SlideInfoMsg -> {
                obj.put("type", "slide_info")
                    .put("slideIndex", message.slideIndex.coerceAtLeast(0))
                    .put("totalSlides", message.totalSlides.coerceAtLeast(0))
                    .put("title", message.title)
                    .put("notes", message.notes)
                    .put("inSlideshow", message.inSlideshow)
            }
            is WifiInputMessage.PcAppsMsg -> {
                val arr = JSONArray()
                message.apps.forEach { app ->
                    val entry = JSONObject()
                        .put("id", app.id)
                        .put("name", app.name)
                        .put("category", app.category)
                    if (app.source.isNotEmpty()) {
                        entry.put("source", app.source)
                    }
                    arr.put(entry)
                }
                obj.put("type", "pc_apps")
                    .put("apps", arr)
            }
            is WifiInputMessage.SpotlightStateMsg -> {
                obj.put("type", "spotlight_state")
                    .put("enabled", message.enabled)
                    .put("mode", normalizeSpotlightMode(message.mode))
                    .put("x", clampUnitFloat(message.x).toDouble())
                    .put("y", clampUnitFloat(message.y).toDouble())
                    .put("radius", clampRadius(message.radius))
                    .put("opacity", clampOpacity(message.opacity).toDouble())
            }
            is WifiInputMessage.CommandResultMsg -> {
                obj.put("type", "command_result")
                    .put("ok", message.ok)
                    .put("action", message.action)
                    .put("message", message.message)
            }
            is WifiInputMessage.ClipboardSet -> {
                val mime = message.mime.trim().lowercase().let {
                    if (it in VALID_CLIPBOARD_MIMES) it else "text/plain"
                }
                val cleanImg = cleanBase64(message.imageBase64)
                val boundedImg = if (cleanImg.length <= WifiInputConfig.MAX_CLIPBOARD_IMAGE_BASE64_CHARS) cleanImg else ""
                obj.put("type", "clipboard_set")
                    .put("mime", mime)
                    .put("text", message.text.take(WifiInputConfig.MAX_CLIPBOARD_TEXT_CHARS))
                    .put("imageBase64", boundedImg)
                    .put("sha256", message.sha256.trim())
            }
            is WifiInputMessage.ClipboardGet -> {
                obj.put("type", "clipboard_get")
                    .put("kind", normalizeClipboardKind(message.kind))
            }
            is WifiInputMessage.ScreenshotGet -> {
                obj.put("type", "screenshot_get")
                    .put("source", normalizeScreenshotSource(message.source))
            }
            is WifiInputMessage.ClipboardData -> {
                val mime = message.mime.trim().lowercase().ifEmpty { "text/plain" }
                val cleanImg = cleanBase64(message.imageBase64)
                val boundedImg = if (cleanImg.length <= WifiInputConfig.MAX_CLIPBOARD_IMAGE_BASE64_CHARS) cleanImg else ""
                obj.put("type", "clipboard_data")
                    .put("ok", message.ok)
                    .put("mime", mime)
                    .put("text", message.text.take(WifiInputConfig.MAX_CLIPBOARD_TEXT_CHARS))
                    .put("imageBase64", boundedImg)
                    .put("source", message.source.trim())
                    .put("timestampMs", message.timestampMs.coerceAtLeast(0L))
                    .put("error", message.error)
            }
            is WifiInputMessage.FileOffer -> {
                obj.put("type", "file_offer")
                    .put("transferId", message.transferId.trim())
                    .put("fileName", sanitizeFileName(message.fileName))
                    .put("mimeType", message.mimeType.trim().ifEmpty { "application/octet-stream" })
                    .put("sizeBytes", message.sizeBytes.coerceAtLeast(0L))
                    .put("sha256", message.sha256.trim())
                    .put("chunkSize", message.chunkSize.coerceIn(1, WifiInputConfig.MAX_FILE_CHUNK_BYTES))
                    .put("httpUrl", message.httpUrl.trim())
            }
            is WifiInputMessage.FileAccept -> {
                val safePort = if (message.accepted) {
                    message.streamPort.coerceIn(1, 65535)
                } else {
                    message.streamPort.coerceIn(0, 65535)
                }
                obj.put("type", "file_accept")
                    .put("transferId", message.transferId.trim())
                    .put("accepted", message.accepted)
                    .put("streamPort", safePort)
                    .put("reason", message.reason)
            }
            is WifiInputMessage.FileChunk -> {
                val cleanData = cleanBase64(message.dataBase64)
                obj.put("type", "file_chunk")
                    .put("transferId", message.transferId.trim())
                    .put("seq", message.seq.coerceAtLeast(0))
                    .put("offset", message.offset.coerceAtLeast(0L))
                    .put("dataBase64", cleanData)
            }
            is WifiInputMessage.FileComplete -> {
                obj.put("type", "file_complete")
                    .put("transferId", message.transferId.trim())
                    .put("ok", message.ok)
                    .put("sha256", message.sha256.trim())
                    .put("error", message.error)
            }
        }
        return obj.toString()
    }

    fun encodeLine(message: WifiInputMessage): String = encode(message) + "\n"

    fun parse(line: String?): WifiInputMessage? {
        val text = line?.trim().orEmpty()
        if (text.isEmpty() || text.length > WifiInputConfig.MAX_INCOMING_CHARS) return null
        return try {
            val obj = JSONObject(text)
            when (obj.optString("type", "").trim()) {
                "hello" -> WifiInputMessage.Hello(
                    client = obj.optString("client", "TvRemote"),
                    version = obj.optInt("version", WifiInputConfig.PROTOCOL_VERSION),
                    target = WifiInputTarget.fromWireName(obj.optString("target", "pc")),
                    pin = obj.optString("pin", "")
                )
                "hello_ack" -> {
                    val capsArr = obj.optJSONArray("capabilities")
                    val caps = if (capsArr != null) {
                        val list = mutableListOf<String>()
                        for (i in 0 until capsArr.length()) {
                            val cap = capsArr.optString(i, "").trim()
                            if (cap.isNotEmpty() && cap !in list) {
                                list.add(cap)
                            }
                        }
                        list
                    } else {
                        emptyList()
                    }
                    WifiInputMessage.HelloAck(
                        ok = obj.optBoolean("ok", false),
                        name = obj.optString("name", ""),
                        platform = obj.optString("platform", ""),
                        error = obj.optString("error", ""),
                        capabilities = caps
                    )
                }
                "ping" -> WifiInputMessage.Ping
                "pong" -> WifiInputMessage.Pong
                "key" -> {
                    val keyName = obj.optString("key", "").trim()
                    val remoteKey = RemoteKey.values().firstOrNull { it.name == keyName } ?: return null
                    val action = obj.optString("action", "tap").ifBlank { "tap" }
                    WifiInputMessage.Key(remoteKey, action)
                }
                "pc_key" -> {
                    val pcKeyName = obj.optString("pcKey", "").trim()
                    val pcKey = PcKey.values().firstOrNull { it.name == pcKeyName } ?: return null
                    WifiInputMessage.PcKeyMsg(pcKey)
                }
                "combo" -> {
                    if (!obj.has("modifiers") && !obj.has("usage")) return null
                    WifiInputMessage.Combo(
                        modifiers = obj.optInt("modifiers", 0) and 0x0F,
                        usage = obj.optInt("usage", 0) and 0xFF
                    )
                }
                "key_down" -> {
                    if (!obj.has("modifiers") && !obj.has("usage")) return null
                    WifiInputMessage.KeyDown(
                        modifiers = obj.optInt("modifiers", 0) and 0x0F,
                        usage = obj.optInt("usage", 0) and 0xFF
                    )
                }
                "release_all" -> WifiInputMessage.ReleaseAll
                "char" -> {
                    val ch = obj.optString("char", "")
                    if (ch.isEmpty()) return null
                    WifiInputMessage.CharInput(
                        char = ch.take(1),
                        modifiers = obj.optInt("modifiers", 0) and 0x0F
                    )
                }
                "text" -> {
                    if (!obj.has("text")) return null
                    WifiInputMessage.TextInput(obj.optString("text", ""))
                }
                "mouse_move" -> WifiInputMessage.MouseMove(
                    dx = clampDelta(obj.optInt("dx", 0)),
                    dy = clampDelta(obj.optInt("dy", 0))
                )
                "mouse_click" -> WifiInputMessage.MouseClick(
                    buttons = obj.optInt("buttons", HidKeyMap.MOUSE_LEFT) and 0x07
                )
                "mouse_down" -> WifiInputMessage.MouseDown(
                    buttons = obj.optInt("buttons", HidKeyMap.MOUSE_LEFT) and 0x07
                )
                "mouse_up" -> WifiInputMessage.MouseUp(
                    buttons = obj.optInt("buttons", 0) and 0x07
                )
                "mouse_drag" -> WifiInputMessage.MouseDrag(
                    buttons = obj.optInt("buttons", HidKeyMap.MOUSE_LEFT) and 0x07,
                    dx = clampDelta(obj.optInt("dx", 0)),
                    dy = clampDelta(obj.optInt("dy", 0))
                )
                "mouse_scroll" -> WifiInputMessage.MouseScroll(
                    delta = clampDelta(obj.optInt("delta", 0))
                )
                "media_action" -> {
                    val action = obj.optString("action", "").trim()
                    if (action.isEmpty()) return null
                    WifiInputMessage.MediaAction(
                        player = MediaPlayerProfile.fromWireName(obj.optString("player", "auto")),
                        action = action
                    )
                }
                "get_now_playing" -> WifiInputMessage.GetNowPlaying
                "set_volume" -> {
                    val hasLevel = obj.has("level") && !obj.isNull("level")
                    val hasMuted = obj.has("muted") && !obj.isNull("muted")
                    if (!hasLevel && !hasMuted) return null
                    WifiInputMessage.SetVolume(
                        level = if (hasLevel) obj.optInt("level", 50).coerceIn(0, 100) else null,
                        muted = if (hasMuted) obj.optBoolean("muted", false) else null
                    )
                }
                "get_volume" -> WifiInputMessage.GetVolume
                "presentation_action" -> {
                    val action = obj.optString("action", "").trim()
                    if (action.isEmpty()) return null
                    WifiInputMessage.PresentationAction(
                        mode = normalizePresentationMode(obj.optString("mode", "powerpoint")),
                        action = action
                    )
                }
                "spotlight" -> {
                    val x = if (obj.has("x") && !obj.isNull("x")) clampUnitFloat(obj.optDouble("x", 0.5).toFloat()) else null
                    val y = if (obj.has("y") && !obj.isNull("y")) clampUnitFloat(obj.optDouble("y", 0.5).toFloat()) else null
                    val dx = if (obj.has("dx") && !obj.isNull("dx")) clampDeltaFloat(obj.optDouble("dx", 0.0).toFloat()) else null
                    val dy = if (obj.has("dy") && !obj.isNull("dy")) clampDeltaFloat(obj.optDouble("dy", 0.0).toFloat()) else null
                    val radius = if (obj.has("radius") && !obj.isNull("radius")) clampRadius(obj.optInt("radius", 110)) else null
                    val opacity = if (obj.has("opacity") && !obj.isNull("opacity")) clampOpacity(obj.optDouble("opacity", 0.65).toFloat()) else null
                    WifiInputMessage.Spotlight(
                        enabled = obj.optBoolean("enabled", false),
                        mode = normalizeSpotlightMode(obj.optString("mode", "spotlight")),
                        x = x,
                        y = y,
                        dx = dx,
                        dy = dy,
                        radius = radius,
                        opacity = opacity
                    )
                }
                "list_pc_apps" -> WifiInputMessage.ListPcApps
                "launch_pc_app" -> {
                    val appId = obj.optString("appId", "").trim()
                    if (appId.isEmpty()) return null
                    WifiInputMessage.LaunchPcApp(appId)
                }
                "power_action" -> {
                    val action = obj.optString("action", "").trim().lowercase()
                    if (action !in VALID_POWER_ACTIONS) return null
                    WifiInputMessage.PowerAction(
                        action = action,
                        confirm = obj.optBoolean("confirm", false)
                    )
                }
                "auth_response" -> {
                    val hmac = obj.optString("hmac", "").trim()
                    if (hmac.isEmpty()) return null
                    WifiInputMessage.AuthResponse(hmac)
                }
                "auth_challenge" -> {
                    val nonce = obj.optString("nonce", "").trim()
                    if (nonce.isEmpty()) return null
                    WifiInputMessage.AuthChallenge(nonce)
                }
                "now_playing" -> {
                    val rawStatus = obj.optString("status", "stopped").trim().lowercase()
                    val status = if (rawStatus in VALID_PLAYBACK_STATUS) rawStatus else "stopped"
                    WifiInputMessage.NowPlaying(
                        player = obj.optString("player", "generic").trim().ifEmpty { "generic" },
                        appName = obj.optString("appName", ""),
                        title = obj.optString("title", ""),
                        artist = obj.optString("artist", ""),
                        album = obj.optString("album", ""),
                        status = status,
                        positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                        durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
                        artworkHash = obj.optString("artworkHash", ""),
                        artworkMime = obj.optString("artworkMime", ""),
                        artworkBase64 = sanitizeArtworkBase64(obj.optString("artworkBase64", ""))
                    )
                }
                "volume_state" -> WifiInputMessage.VolumeStateMsg(
                    level = obj.optInt("level", 50).coerceIn(0, 100),
                    muted = obj.optBoolean("muted", false)
                )
                "slide_info" -> WifiInputMessage.SlideInfoMsg(
                    slideIndex = obj.optInt("slideIndex", 0).coerceAtLeast(0),
                    totalSlides = obj.optInt("totalSlides", 0).coerceAtLeast(0),
                    title = obj.optString("title", ""),
                    notes = obj.optString("notes", ""),
                    inSlideshow = obj.optBoolean("inSlideshow", false)
                )
                "pc_apps" -> {
                    val arr = obj.optJSONArray("apps") ?: JSONArray()
                    val list = mutableListOf<PcAppEntry>()
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val id = item.optString("id", "").trim()
                        val name = item.optString("name", "").trim()
                        if (id.isEmpty() || name.isEmpty()) continue
                        list.add(
                            PcAppEntry(
                                id = id,
                                name = name,
                                category = item.optString("category", "").trim(),
                                source = item.optString("source", "").trim()
                            )
                        )
                    }
                    WifiInputMessage.PcAppsMsg(list)
                }
                "spotlight_state" -> WifiInputMessage.SpotlightStateMsg(
                    enabled = obj.optBoolean("enabled", false),
                    mode = normalizeSpotlightMode(obj.optString("mode", "spotlight")),
                    x = clampUnitFloat(obj.optDouble("x", 0.5).toFloat()),
                    y = clampUnitFloat(obj.optDouble("y", 0.5).toFloat()),
                    radius = clampRadius(obj.optInt("radius", 110)),
                    opacity = clampOpacity(obj.optDouble("opacity", 0.65).toFloat())
                )
                "command_result" -> WifiInputMessage.CommandResultMsg(
                    ok = obj.optBoolean("ok", false),
                    action = obj.optString("action", ""),
                    message = obj.optString("message", "")
                )
                "clipboard_set" -> {
                    val mime = obj.optString("mime", "").trim().lowercase()
                    if (mime !in VALID_CLIPBOARD_MIMES) return null
                    val text = obj.optString("text", "")
                    if (text.length > WifiInputConfig.MAX_CLIPBOARD_TEXT_CHARS) return null
                    val cleanImg = cleanBase64(obj.optString("imageBase64", ""))
                    if (cleanImg.length > WifiInputConfig.MAX_CLIPBOARD_IMAGE_BASE64_CHARS) return null
                    if (cleanImg.isNotEmpty() && decodeBoundedBase64(cleanImg, WifiInputConfig.MAX_CLIPBOARD_IMAGE_BYTES) == null) {
                        return null
                    }
                    WifiInputMessage.ClipboardSet(
                        mime = mime,
                        text = text,
                        imageBase64 = cleanImg,
                        sha256 = obj.optString("sha256", "").trim()
                    )
                }
                "clipboard_get" -> WifiInputMessage.ClipboardGet(
                    kind = normalizeClipboardKind(obj.optString("kind", "any"))
                )
                "screenshot_get" -> WifiInputMessage.ScreenshotGet(
                    source = normalizeScreenshotSource(obj.optString("source", "peer"))
                )
                "clipboard_data" -> {
                    val ok = obj.optBoolean("ok", false)
                    val mime = obj.optString("mime", "text/plain").trim().lowercase().ifEmpty { "text/plain" }
                    val text = obj.optString("text", "")
                    if (text.length > WifiInputConfig.MAX_CLIPBOARD_TEXT_CHARS) return null
                    val cleanImg = cleanBase64(obj.optString("imageBase64", ""))
                    if (cleanImg.length > WifiInputConfig.MAX_CLIPBOARD_IMAGE_BASE64_CHARS) return null
                    if (cleanImg.isNotEmpty() && decodeBoundedBase64(cleanImg, WifiInputConfig.MAX_CLIPBOARD_IMAGE_BYTES) == null) {
                        return null
                    }
                    WifiInputMessage.ClipboardData(
                        ok = ok,
                        mime = mime,
                        text = text,
                        imageBase64 = cleanImg,
                        source = obj.optString("source", "").trim(),
                        timestampMs = obj.optLong("timestampMs", 0L).coerceAtLeast(0L),
                        error = obj.optString("error", "")
                    )
                }
                "file_offer" -> {
                    val transferId = obj.optString("transferId", "").trim()
                    if (transferId.isEmpty()) return null
                    val rawName = obj.optString("fileName", "").trim()
                    if (rawName.isEmpty()) return null
                    val sizeBytes = obj.optLong("sizeBytes", -1L)
                    if (sizeBytes < 0L) return null
                    val chunkSize = obj.optInt("chunkSize", WifiInputConfig.DEFAULT_FILE_CHUNK_SIZE)
                        .coerceIn(1, WifiInputConfig.MAX_FILE_CHUNK_BYTES)
                    WifiInputMessage.FileOffer(
                        transferId = transferId,
                        fileName = sanitizeFileName(rawName),
                        mimeType = obj.optString("mimeType", "application/octet-stream").trim().ifEmpty { "application/octet-stream" },
                        sizeBytes = sizeBytes,
                        sha256 = obj.optString("sha256", "").trim(),
                        chunkSize = chunkSize,
                        httpUrl = obj.optString("httpUrl", "").trim()
                    )
                }
                "file_accept" -> {
                    val transferId = obj.optString("transferId", "").trim()
                    if (transferId.isEmpty()) return null
                    val accepted = obj.optBoolean("accepted", false)
                    val rawPort = obj.optInt("streamPort", WifiInputConfig.DEFAULT_FILE_TRANSFER_PORT)
                    val safePort = if (accepted) rawPort.coerceIn(1, 65535) else rawPort.coerceIn(0, 65535)
                    WifiInputMessage.FileAccept(
                        transferId = transferId,
                        accepted = accepted,
                        streamPort = safePort,
                        reason = obj.optString("reason", "")
                    )
                }
                "file_chunk" -> {
                    val transferId = obj.optString("transferId", "").trim()
                    if (transferId.isEmpty()) return null
                    val seq = obj.optInt("seq", -1)
                    val offset = obj.optLong("offset", -1L)
                    if (seq < 0 || offset < 0L) return null
                    val cleanData = cleanBase64(obj.optString("dataBase64", ""))
                    if (cleanData.isEmpty()) return null
                    if (decodeBoundedBase64(cleanData, WifiInputConfig.MAX_FILE_CHUNK_BYTES) == null) return null
                    WifiInputMessage.FileChunk(
                        transferId = transferId,
                        seq = seq,
                        offset = offset,
                        dataBase64 = cleanData
                    )
                }
                "file_complete" -> {
                    val transferId = obj.optString("transferId", "").trim()
                    if (transferId.isEmpty()) return null
                    WifiInputMessage.FileComplete(
                        transferId = transferId,
                        ok = obj.optBoolean("ok", false),
                        sha256 = obj.optString("sha256", "").trim(),
                        error = obj.optString("error", "")
                    )
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }
}
