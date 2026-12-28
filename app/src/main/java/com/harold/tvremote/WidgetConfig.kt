package com.harold.tvremote

import org.json.JSONObject

enum class WidgetStyle(val label: String) {
    LIGHT("Light"),
    DARK("Dark"),
    GLASSMORPHISM("Dark");

    companion object {
        val selectableStyles: List<WidgetStyle> = listOf(LIGHT, DARK)
    }
}

enum class WidgetAction(val label: String, val remoteKey: RemoteKey) {
    POWER("Power", RemoteKey.POWER),
    MUTE("Mute", RemoteKey.MUTE),
    VOL_UP("Vol +", RemoteKey.VOL_UP),
    VOL_DOWN("Vol -", RemoteKey.VOL_DOWN),
    HOME("Home", RemoteKey.HOME),
    BACK("Back", RemoteKey.BACK),
    OK("OK", RemoteKey.OK)
}

data class WidgetConfig(
    val appWidgetId: Int,
    val deviceId: String,
    val style: WidgetStyle = WidgetStyle.DARK
)

object WidgetConfigCodec {
    fun encode(config: WidgetConfig): String = JSONObject()
        .put("appWidgetId", config.appWidgetId)
        .put("deviceId", config.deviceId)
        .put("style", config.style.name)
        .toString()

    fun decode(appWidgetId: Int, raw: String?): WidgetConfig? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        return try {
            val obj = JSONObject(text)
            val deviceId = obj.optString("deviceId", "").trim()
            if (deviceId.isEmpty()) return null
            val styleName = obj.optString("style", WidgetStyle.DARK.name)
            val style = WidgetStyle.values().firstOrNull { it.name == styleName } ?: WidgetStyle.DARK
            WidgetConfig(
                appWidgetId = appWidgetId,
                deviceId = deviceId,
                style = style
            )
        } catch (_: Exception) {
            null
        }
    }
}

sealed class WidgetExecutionPlan {
    data class WifiKey(val device: SavedDevice, val key: RemoteKey) : WidgetExecutionPlan()
    data class CustomIrKey(val device: SavedDevice, val button: CustomIrButton) : WidgetExecutionPlan()
    data class OpenAppPrompt(val reason: String, val device: SavedDevice? = null) : WidgetExecutionPlan()
}

object WidgetCommandPlanner {
    fun plan(
        device: SavedDevice?,
        action: WidgetAction,
        customRemote: CustomIrRemote? = null
    ): WidgetExecutionPlan {
        if (device == null) {
            return WidgetExecutionPlan.OpenAppPrompt("Save and select a device in Deckora first.")
        }
        return when (device.type) {
            SavedDeviceType.WIFI_TV -> WidgetExecutionPlan.WifiKey(device, action.remoteKey)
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
        }
        if (byLabel != null) return byLabel

        val targetRole = when (action) {
            WidgetAction.POWER -> CustomIrButtonRole.POWER
            WidgetAction.MUTE, WidgetAction.VOL_UP, WidgetAction.VOL_DOWN -> CustomIrButtonRole.VOLUME
            WidgetAction.HOME, WidgetAction.BACK, WidgetAction.OK -> CustomIrButtonRole.NAV
        }
        val byRole = buttons.firstOrNull { it.role == targetRole }
        if (byRole != null) return byRole

        return buttons[action.ordinal.coerceAtMost(buttons.lastIndex)]
    }
}
