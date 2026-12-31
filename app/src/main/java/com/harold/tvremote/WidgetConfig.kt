package com.harold.tvremote

import org.json.JSONArray
import org.json.JSONObject

enum class WidgetStyle(val label: String) {
    LIGHT("Light"),
    DARK("Dark"),
    GLASSMORPHISM("Dark");

    companion object {
        val selectableStyles: List<WidgetStyle> = listOf(LIGHT, DARK)
    }
}

enum class WidgetAction(val label: String, val remoteKey: RemoteKey?) {
    POWER("Power", RemoteKey.POWER),
    MUTE("Mute", RemoteKey.MUTE),
    VOL_UP("Vol +", RemoteKey.VOL_UP),
    VOL_DOWN("Vol -", RemoteKey.VOL_DOWN),
    HOME("Home", RemoteKey.HOME),
    BACK("Back", RemoteKey.BACK),
    OK("OK", RemoteKey.OK),
    UP("▲", RemoteKey.UP),
    DOWN("▼", RemoteKey.DOWN),
    LEFT("◀", RemoteKey.LEFT),
    RIGHT("▶", RemoteKey.RIGHT),
    CH_UP("CH +", RemoteKey.CH_UP),
    CH_DOWN("CH -", RemoteKey.CH_DOWN),
    MENU("Menu", RemoteKey.MENU),
    SOURCE("Source", RemoteKey.SOURCE),
    PLAY("Play", RemoteKey.PLAY),
    PAUSE("Pause", RemoteKey.PAUSE),
    TEXT_INPUT("⌨ Text", null);

    companion object {
        val defaultButtons: List<WidgetAction> = listOf(
            POWER, VOL_DOWN, MUTE, VOL_UP, BACK, HOME, OK
        )
        val dpadAndTextButtons: List<WidgetAction> = listOf(
            POWER, UP, TEXT_INPUT,
            LEFT, OK, RIGHT,
            VOL_DOWN, DOWN, VOL_UP,
            BACK, HOME, MUTE
        )
    }
}

data class WidgetConfig(
    val appWidgetId: Int,
    val deviceId: String,
    val style: WidgetStyle = WidgetStyle.DARK,
    val buttons: List<WidgetAction> = WidgetAction.defaultButtons
)

object WidgetConfigCodec {
    fun encode(config: WidgetConfig): String {
        val btnArr = JSONArray()
        val list = config.buttons.ifEmpty { WidgetAction.defaultButtons }
        list.forEach { btnArr.put(it.name) }
        return JSONObject()
            .put("appWidgetId", config.appWidgetId)
            .put("deviceId", config.deviceId)
            .put("style", config.style.name)
            .put("buttons", btnArr)
            .toString()
    }

    fun decode(appWidgetId: Int, raw: String?): WidgetConfig? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return try {
            val obj = JSONObject(text)
            val deviceId = obj.optString("deviceId", "").trim()
            if (deviceId.isEmpty()) return null
            val styleName = obj.optString("style", WidgetStyle.DARK.name)
            val style = WidgetStyle.values().firstOrNull { it.name == styleName } ?: WidgetStyle.DARK
            val btnArr = obj.optJSONArray("buttons")
            val parsedButtons = if (btnArr != null) {
                buildList {
                    for (i in 0 until btnArr.length()) {
                        val name = btnArr.optString(i, "")
                        val act = WidgetAction.values().firstOrNull { it.name == name }
                        if (act != null && act !in this) add(act)
                    }
                }
            } else {
                emptyList()
            }
            WidgetConfig(
                appWidgetId = appWidgetId,
                deviceId = deviceId,
                style = style,
                buttons = parsedButtons.ifEmpty { WidgetAction.defaultButtons }
            )
        } catch (_: Exception) {
            null
        }
    }
}

sealed class WidgetExecutionPlan {
    data class WifiKey(val device: SavedDevice, val key: RemoteKey) : WidgetExecutionPlan()
    data class CustomIrKey(val device: SavedDevice, val button: CustomIrButton) : WidgetExecutionPlan()
    data class OpenKeyboard(val device: SavedDevice?) : WidgetExecutionPlan()
    data class OpenAppPrompt(val reason: String, val device: SavedDevice? = null) : WidgetExecutionPlan()
}

object WidgetCommandPlanner {
    fun plan(
        device: SavedDevice?,
        action: WidgetAction,
        customRemote: CustomIrRemote? = null
    ): WidgetExecutionPlan {
        if (action == WidgetAction.TEXT_INPUT) {
            return WidgetExecutionPlan.OpenKeyboard(device)
        }
        if (device == null) {
            return WidgetExecutionPlan.OpenAppPrompt("Save and select a device in Deckora first.")
        }
        return when (device.type) {
            SavedDeviceType.WIFI_TV -> {
                val rk = action.remoteKey ?: return WidgetExecutionPlan.OpenKeyboard(device)
                WidgetExecutionPlan.WifiKey(device, rk)
            }
            SavedDeviceType.WIFI_INPUT -> WidgetExecutionPlan.OpenAppPrompt(
                "Wi-Fi Input requires opening Deckora.",
                device
            )
            SavedDeviceType.BLUETOOTH_HID -> WidgetExecutionPlan.OpenAppPrompt(
                "Bluetooth HID requires opening Deckora to stay connected.",
                device
            )
            SavedDeviceType.CUSTOM_IR -> {
                val buttons = customRemote?.buttons.orEmpty()
                if (buttons.isEmpty()) {
                    WidgetExecutionPlan.OpenAppPrompt(
                        "Add buttons to '${device.name}' in Deckora first.",
                        device
                    )
                } else {
                    val matched = resolveCustomIrButton(buttons, action)
                    WidgetExecutionPlan.CustomIrKey(device, matched)
                }
            }
        }
    }

    fun resolveCustomIrButton(buttons: List<CustomIrButton>, action: WidgetAction): CustomIrButton {
        fun firstMatchingLabel(vararg keywords: String): CustomIrButton? =
            keywords.firstNotNullOfOrNull { kw ->
                buttons.firstOrNull { btn ->
                    btn.label.trim().lowercase().contains(kw)
                }
            }

        val byLabel = when (action) {
            WidgetAction.POWER -> firstMatchingLabel("power", "pwr")
            WidgetAction.MUTE -> firstMatchingLabel("mute")
            WidgetAction.VOL_UP -> firstMatchingLabel("vol +", "vol+", "volume up", "vol up", "+")
            WidgetAction.VOL_DOWN -> firstMatchingLabel("vol -", "vol−", "vol-", "volume down", "vol down", "-")
            WidgetAction.HOME -> firstMatchingLabel("home", "menu")
            WidgetAction.BACK -> firstMatchingLabel("back", "return", "exit")
            WidgetAction.OK -> firstMatchingLabel("ok", "enter", "select")
            WidgetAction.UP -> firstMatchingLabel("up", "▲")
            WidgetAction.DOWN -> firstMatchingLabel("down", "▼")
            WidgetAction.LEFT -> firstMatchingLabel("left", "◀")
            WidgetAction.RIGHT -> firstMatchingLabel("right", "▶")
            WidgetAction.CH_UP -> firstMatchingLabel("ch +", "ch+", "channel up")
            WidgetAction.CH_DOWN -> firstMatchingLabel("ch -", "ch-", "channel down")
            WidgetAction.MENU -> firstMatchingLabel("menu", "settings")
            WidgetAction.SOURCE -> firstMatchingLabel("source", "input", "hdmi")
            WidgetAction.PLAY -> firstMatchingLabel("play")
            WidgetAction.PAUSE -> firstMatchingLabel("pause")
            WidgetAction.TEXT_INPUT -> null
        }
        if (byLabel != null) return byLabel

        val targetRole = when (action) {
            WidgetAction.POWER -> CustomIrButtonRole.POWER
            WidgetAction.MUTE, WidgetAction.VOL_UP, WidgetAction.VOL_DOWN -> CustomIrButtonRole.VOLUME
            WidgetAction.HOME, WidgetAction.BACK, WidgetAction.OK,
            WidgetAction.UP, WidgetAction.DOWN, WidgetAction.LEFT, WidgetAction.RIGHT,
            WidgetAction.CH_UP, WidgetAction.CH_DOWN, WidgetAction.MENU,
            WidgetAction.SOURCE, WidgetAction.PLAY, WidgetAction.PAUSE,
            WidgetAction.TEXT_INPUT -> CustomIrButtonRole.NAV
        }
        val byRole = buttons.firstOrNull { it.role == targetRole }
        if (byRole != null) return byRole

        return buttons[action.ordinal.coerceAtMost(buttons.lastIndex)]
    }
}
