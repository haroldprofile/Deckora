package com.harold.tvremote

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class TvApp(val name: String, val id: String)

/** Saves the TV address, pairing tokens and the list of registered apps on the phone. */
class AppStore(context: Context) {
    private val prefs = context.getSharedPreferences("tvremote", Context.MODE_PRIVATE)

    var ip: String
        get() = prefs.getString("ip", "") ?: ""
        set(value) {
            prefs.edit().putString("ip", value).apply()
        }

    var connectionMode: ConnectionMode
        get() = resolveConnectionMode(
            prefs.getString("connection_mode", null),
            prefs.getBoolean("bt_mode", false)
        )
        set(value) {
            prefs.edit()
                .putString("connection_mode", value.name)
                .putBoolean("bt_mode", value == ConnectionMode.BLUETOOTH)
                .apply()
        }

    var bluetoothMode: Boolean
        get() = connectionMode == ConnectionMode.BLUETOOTH
        set(value) {
            connectionMode = if (value) ConnectionMode.BLUETOOTH else ConnectionMode.WIFI
        }

    var themeMode: ThemeMode
        get() = ThemeMode.values().firstOrNull { it.name == prefs.getString("theme_mode", null) }
            ?: ThemeMode.SYSTEM
        set(value) {
            prefs.edit().putString("theme_mode", value.name).apply()
        }

    var autoRotateOnIrDongle: Boolean
        get() = prefs.getBoolean("auto_rotate_ir_dongle", true)
        set(value) {
            prefs.edit().putBoolean("auto_rotate_ir_dongle", value).apply()
        }

    var forceRotate180: Boolean
        get() = prefs.getBoolean("force_rotate_180", false)
        set(value) {
            prefs.edit().putBoolean("force_rotate_180", value).apply()
        }

    /** True when [listener] should be notified of rotation-pref changes. */
    fun addForceRotateListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun removeForceRotateListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    /** Packages that should be shown upside down (180°) while in the foreground. */
    var forceRotatePackages: Set<String>
        get() = prefs.getStringSet("force_rotate_packages", emptySet()) ?: emptySet()
        set(value) {
            prefs.edit().putStringSet("force_rotate_packages", value).apply()
        }

    var irCategory: ApplianceCategory
        get() = ApplianceCategory.values().firstOrNull { it.name == prefs.getString("ir_category", null) }
            ?: ApplianceCategory.TV
        set(value) {
            prefs.edit().putString("ir_category", value.name).apply()
        }

    fun irProfileFor(category: ApplianceCategory): String? =
        prefs.getString("ir_profile_${category.name}", null)

    fun saveIrProfile(category: ApplianceCategory, profileId: String) {
        prefs.edit().putString("ir_profile_${category.name}", profileId).apply()
    }

    var btAddress: String
        get() = prefs.getString("bt_address", "") ?: ""
        set(value) {
            prefs.edit().putString("bt_address", value).apply()
        }

    var btMouse: Boolean
        get() = prefs.getBoolean("bt_mouse", true)
        set(value) {
            prefs.edit().putBoolean("bt_mouse", value).apply()
        }

    var wifiInputHost: String
        get() = prefs.getString("wifi_input_host", "") ?: ""
        set(value) {
            prefs.edit().putString("wifi_input_host", value).apply()
        }

    var wifiInputPort: Int
        get() = prefs.getInt("wifi_input_port", WifiInputConfig.DEFAULT_PORT)
        set(value) {
            prefs.edit().putInt("wifi_input_port", value).apply()
        }

    var wifiInputTransport: WifiInputTransport
        get() = WifiInputTransport.values().firstOrNull { it.name == prefs.getString("wifi_input_transport", null) }
            ?: WifiInputTransport.LOCAL_WIFI
        set(value) {
            prefs.edit().putString("wifi_input_transport", value.name).apply()
        }

    var wifiInputTarget: WifiInputTarget
        get() = WifiInputTarget.values().firstOrNull { it.name == prefs.getString("wifi_input_target", null) }
            ?: WifiInputTarget.PC
        set(value) {
            prefs.edit().putString("wifi_input_target", value.name).apply()
        }

    var wifiInputPin: String
        get() = prefs.getString("wifi_input_pin", "") ?: ""
        set(value) {
            prefs.edit().putString("wifi_input_pin", value).apply()
        }

    var wifiInputRemoteEndpoint: String
        get() = prefs.getString("wifi_input_remote_endpoint", "") ?: ""
        set(value) {
            prefs.edit().putString("wifi_input_remote_endpoint", value.trim()).apply()
        }

    var autoReconnectOnUnlock: Boolean
        get() = prefs.getBoolean("auto_reconnect_unlock", true)
        set(value) {
            prefs.edit().putBoolean("auto_reconnect_unlock", value).apply()
        }

    fun loadCustomPcShortcuts(): List<CustomPcShortcut> =
        CustomShortcutCodec.decode(prefs.getString("custom_pc_shortcuts", null))

    fun saveCustomPcShortcuts(shortcuts: List<CustomPcShortcut>) {
        if (shortcuts.isEmpty()) {
            prefs.edit().remove("custom_pc_shortcuts").apply()
        } else {
            prefs.edit().putString("custom_pc_shortcuts", CustomShortcutCodec.encode(shortcuts)).apply()
        }
    }

    var presenterNotes: String
        get() = prefs.getString("presenter_notes", "") ?: ""
        set(value) {
            prefs.edit().putString("presenter_notes", value).apply()
        }

    var presenterTargetMinutes: Int
        get() = prefs.getInt("presenter_target_minutes", 10).coerceIn(1, 120)
        set(value) {
            prefs.edit().putInt("presenter_target_minutes", value.coerceIn(1, 120)).apply()
        }

    var selectedMediaProfile: MediaPlayerProfile
        get() = MediaPlayerProfile.fromWireName(prefs.getString("selected_media_profile", null))
        set(value) {
            prefs.edit().putString("selected_media_profile", value.wireName).apply()
        }

    var radarShowPaired: Boolean
        get() = prefs.getBoolean("radar_show_paired", true)
        set(value) {
            prefs.edit().putBoolean("radar_show_paired", value).apply()
        }

    var radarShowAvailable: Boolean
        get() = prefs.getBoolean("radar_show_available", true)
        set(value) {
            prefs.edit().putBoolean("radar_show_available", value).apply()
        }

    var radarCategoryFilter: String
        get() = prefs.getString("radar_category_filter", "ALL") ?: "ALL"
        set(value) {
            prefs.edit().putString("radar_category_filter", value).apply()
        }

    var androidInputReceiverPin: String
        get() = prefs.getString("android_input_receiver_pin", "") ?: ""
        set(value) {
            prefs.edit().putString("android_input_receiver_pin", value).apply()
        }

    var brand: Brand
        get() = Brand.values().firstOrNull { it.name == prefs.getString("brand", null) } ?: Brand.SAMSUNG
        set(value) {
            prefs.edit().putString("brand", value.name).apply()
        }

    // Samsung keeps its old key so existing pairings survive. Google TV stores the client certificate here.
    private fun tokenKey(brand: Brand, ip: String) =
        if (brand == Brand.SAMSUNG) "token_$ip" else "token_${brand.name}_$ip"

    fun tokenFor(brand: Brand, ip: String): String? = prefs.getString(tokenKey(brand, ip), null)

    fun saveToken(brand: Brand, ip: String, token: String) {
        prefs.edit().putString(tokenKey(brand, ip), token).apply()
    }

    fun forgetToken(brand: Brand, ip: String) {
        prefs.edit().remove(tokenKey(brand, ip)).apply()
    }

    // Apps are kept per brand and per TV address. Samsung falls back to the old single list.
    private fun appsKey(brand: Brand, ip: String) = "apps_${brand.name}_$ip"

    fun loadApps(brand: Brand, ip: String): List<TvApp> {
        val raw = prefs.getString(appsKey(brand, ip), null)
            ?: (if (brand == Brand.SAMSUNG) prefs.getString("apps", null) else null)
            ?: return defaultApps(brand)
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).map {
                val o = array.getJSONObject(it)
                TvApp(o.getString("name"), o.getString("id"))
            }
        } catch (e: Exception) {
            defaultApps(brand)
        }
    }

    fun saveApps(brand: Brand, ip: String, list: List<TvApp>) {
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("name", it.name).put("id", it.id)) }
        prefs.edit().putString(appsKey(brand, ip), array.toString()).apply()
    }

    fun loadCustomIrRemotes(): List<CustomIrRemote> {
        val raw = prefs.getString("custom_ir_remotes", null) ?: return emptyList()
        return CustomIrCodec.importRemotes(raw).getOrDefault(emptyList())
    }

    fun saveCustomIrRemotes(remotes: List<CustomIrRemote>) {
        if (remotes.isEmpty()) {
            prefs.edit().remove("custom_ir_remotes").apply()
        } else {
            prefs.edit().putString("custom_ir_remotes", CustomIrCodec.exportRemotes(remotes)).apply()
        }
    }

    var selectedCustomIrRemoteId: String?
        get() = prefs.getString("selected_custom_ir_remote_id", null)
        set(value) {
            prefs.edit().apply {
                if (value == null) remove("selected_custom_ir_remote_id")
                else putString("selected_custom_ir_remote_id", value)
            }.apply()
        }

    fun loadSavedDevices(): List<SavedDevice> =
        SavedDeviceCodec.decode(prefs.getString("saved_devices", null))

    fun saveSavedDevices(list: List<SavedDevice>) {
        if (list.isEmpty()) {
            prefs.edit().remove("saved_devices").apply()
        } else {
            prefs.edit().putString("saved_devices", SavedDeviceCodec.encode(list)).apply()
        }
    }

    var selectedSavedDeviceId: String?
        get() = prefs.getString("selected_saved_device_id", null)
        set(value) {
            prefs.edit().apply {
                if (value == null) remove("selected_saved_device_id")
                else putString("selected_saved_device_id", value)
            }.apply()
        }

    var lastApplianceOption: RemoteApplianceOption?
        get() {
            val raw = prefs.getString("last_appliance_option", null)?.trim() ?: return null
            return RemoteApplianceOption.values().firstOrNull { it.name == raw }
        }
        set(value) {
            prefs.edit().apply {
                if (value == null) remove("last_appliance_option")
                else putString("last_appliance_option", value.name)
            }.apply()
        }

    var preferredFileTransport: FileTransportType?
        get() {
            val raw = prefs.getString("preferred_file_transport", null)?.trim() ?: return null
            return FileTransportType.values().firstOrNull { it.name == raw }
        }
        set(value) {
            prefs.edit().apply {
                if (value == null) remove("preferred_file_transport")
                else putString("preferred_file_transport", value.name)
            }.apply()
        }

    fun loadClipboardHistory(): List<ClipboardHistoryItem> =
        ClipboardHistoryCodec.decode(prefs.getString("clipboard_history", null))

    fun saveClipboardHistory(items: List<ClipboardHistoryItem>) {
        if (items.isEmpty()) {
            prefs.edit().remove("clipboard_history").apply()
        } else {
            prefs.edit().putString("clipboard_history", ClipboardHistoryCodec.encode(items)).apply()
        }
    }

    fun loadAutoClipboardSync(): Boolean =
        prefs.getBoolean("auto_clipboard_sync", true)

    fun saveAutoClipboardSync(enabled: Boolean) {
        prefs.edit().putBoolean("auto_clipboard_sync", enabled).apply()
    }

    var inAppCardStyle: WidgetStyle
        get() = WidgetStyle.values().firstOrNull { it.name == prefs.getString("in_app_card_style", null) }
            ?: WidgetStyle.DARK
        set(value) {
            prefs.edit().putString("in_app_card_style", value.name).apply()
        }

    fun saveWidgetConfig(config: WidgetConfig) {
        prefs.edit().putString("widget_config_${config.appWidgetId}", WidgetConfigCodec.encode(config)).apply()
    }

    fun loadWidgetConfig(appWidgetId: Int): WidgetConfig? =
        WidgetConfigCodec.decode(appWidgetId, prefs.getString("widget_config_$appWidgetId", null))

    fun deleteWidgetConfig(appWidgetId: Int) {
        prefs.edit().remove("widget_config_$appWidgetId").apply()
    }

    fun saveCustomRemoteWidgetConfig(config: WidgetConfig) {
        prefs.edit().putString("custom_widget_config_${config.appWidgetId}", WidgetConfigCodec.encode(config)).apply()
    }

    fun loadCustomRemoteWidgetConfig(appWidgetId: Int): WidgetConfig? =
        WidgetConfigCodec.decode(appWidgetId, prefs.getString("custom_widget_config_$appWidgetId", null))

    fun removeCustomRemoteWidgetConfig(appWidgetId: Int) {
        prefs.edit().remove("custom_widget_config_$appWidgetId").apply()
    }

    fun saveCustomIrDraft(rawJson: String?) {
        val edit = prefs.edit()
        if (rawJson.isNullOrBlank()) edit.remove("custom_ir_draft") else edit.putString("custom_ir_draft", rawJson)
        edit.apply()
    }

    fun loadCustomIrDraft(): String? = prefs.getString("custom_ir_draft", null)

    companion object {
        fun resolveConnectionMode(storedMode: String?, legacyBtMode: Boolean): ConnectionMode =
            ConnectionMode.values().firstOrNull { it.name == storedMode }
                ?: if (legacyBtMode) ConnectionMode.BLUETOOTH else ConnectionMode.WIFI

        fun defaultApps(brand: Brand): List<TvApp> = when (brand.protocol) {
            BrandProtocol.SAMSUNG_TIZEN -> listOf(
                TvApp("YouTube", "111299001912"),
                TvApp("Netflix", "3201907018807")
            )
            BrandProtocol.ANDROID_TV_V2 -> listOf(
                TvApp("YouTube", "com.google.android.youtube.tv"),
                TvApp("Netflix", "com.netflix.ninja")
            )
            BrandProtocol.IR_ONLY -> emptyList()
        }
    }
}
