package com.harold.tvremote

import org.json.JSONObject

object WifiInputConfig {
    const val DEFAULT_PORT = 50007
    const val PROTOCOL_VERSION = 1
    const val HEARTBEAT_INTERVAL_MS = 5_000L
    const val CONNECT_TIMEOUT_MS = 4_000
    const val READ_TIMEOUT_MS = 12_000
    const val MAX_DELTA = 4096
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

sealed class WifiInputMessage {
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
        val error: String = ""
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
}

object WifiInputProtocol {

    private fun clampDelta(v: Int): Int = v.coerceIn(-WifiInputConfig.MAX_DELTA, WifiInputConfig.MAX_DELTA)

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
        }
        return obj.toString()
    }

    fun encodeLine(message: WifiInputMessage): String = encode(message) + "\n"

    fun parse(line: String?): WifiInputMessage? {
        val text = line?.trim().orEmpty()
        if (text.isEmpty()) return null
        return try {
            val obj = JSONObject(text)
            when (obj.optString("type", "").trim()) {
                "hello" -> WifiInputMessage.Hello(
                    client = obj.optString("client", "TvRemote"),
                    version = obj.optInt("version", WifiInputConfig.PROTOCOL_VERSION),
                    target = WifiInputTarget.fromWireName(obj.optString("target", "pc")),
                    pin = obj.optString("pin", "")
                )
                "hello_ack" -> WifiInputMessage.HelloAck(
                    ok = obj.optBoolean("ok", false),
                    name = obj.optString("name", ""),
                    platform = obj.optString("platform", ""),
                    error = obj.optString("error", "")
                )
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
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }
}
