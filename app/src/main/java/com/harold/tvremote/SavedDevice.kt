package com.harold.tvremote

import org.json.JSONArray
import org.json.JSONObject

enum class SavedDeviceType(val label: String) {
    WIFI_TV("Wi-Fi TV"),
    WIFI_INPUT("Wi-Fi Input"),
    BLUETOOTH_HID("Bluetooth HID"),
    CUSTOM_IR("Custom IR")
}

enum class DeviceIconKind(val contentDescription: String) {
    TV("TV device"),
    PC_LAPTOP("PC / Laptop device"),
    PHONE("Phone device"),
    WIFI_DIRECT("Wi-Fi Direct device"),
    BLUETOOTH("Bluetooth device"),
    AIR_CONDITIONER("Air conditioner IR"),
    FAN("Electric fan IR"),
    AUDIO("Audio / Soundbar IR"),
    SET_TOP_BOX("Set-top box IR"),
    PROJECTOR("Projector IR"),
    STREAMING("Streaming box IR"),
    DVD_BLURAY("DVD / Blu-Ray IR"),
    LED_LIGHTING("LED / Lighting IR"),
    CUSTOM_IR("Custom IR remote")
}

data class SavedDevice(
    val id: String,
    val name: String,
    val type: SavedDeviceType,
    val brand: Brand? = null,
    val host: String = "",
    val btAddress: String = "",
    val btMouse: Boolean = false,
    val irRemoteId: String = "",
    val lastUsedMs: Long = 0L,
    val port: Int = WifiInputConfig.DEFAULT_PORT,
    val remoteEndpoint: String = "",
    val inputTarget: WifiInputTarget? = null,
    val applianceCategory: ApplianceCategory? = null
) {
    fun resolveIconKind(customRemote: CustomIrRemote? = null): DeviceIconKind = when (type) {
        SavedDeviceType.WIFI_TV -> DeviceIconKind.TV
        SavedDeviceType.WIFI_INPUT -> when {
            id.startsWith("winput:p2p:") -> DeviceIconKind.WIFI_DIRECT
            inputTarget == WifiInputTarget.ANDROID -> DeviceIconKind.PHONE
            else -> DeviceIconKind.PC_LAPTOP
        }
        SavedDeviceType.BLUETOOTH_HID -> DeviceIconKind.BLUETOOTH
        SavedDeviceType.CUSTOM_IR -> {
            val cat = applianceCategory ?: customRemote?.let { inferApplianceCategory(it.applianceType) }
            when (cat) {
                ApplianceCategory.AIR_CONDITIONER -> DeviceIconKind.AIR_CONDITIONER
                ApplianceCategory.FAN -> DeviceIconKind.FAN
                ApplianceCategory.AUDIO -> DeviceIconKind.AUDIO
                ApplianceCategory.SET_TOP_BOX -> DeviceIconKind.SET_TOP_BOX
                ApplianceCategory.PROJECTOR -> DeviceIconKind.PROJECTOR
                ApplianceCategory.STREAMING -> DeviceIconKind.STREAMING
                ApplianceCategory.DVD_BLURAY -> DeviceIconKind.DVD_BLURAY
                ApplianceCategory.LED_LIGHTING -> DeviceIconKind.LED_LIGHTING
                ApplianceCategory.TV -> DeviceIconKind.TV
                null -> DeviceIconKind.CUSTOM_IR
            }
        }
    }

    companion object {
        fun inferApplianceCategory(rawType: String?): ApplianceCategory? {
            val clean = rawType?.trim().orEmpty()
            if (clean.isEmpty()) return null
            ApplianceCategory.values().firstOrNull {
                it.name.equals(clean, ignoreCase = true) || it.label.equals(clean, ignoreCase = true)
            }?.let { return it }

            val low = clean.lowercase()
            return when {
                low.contains("air") || low == "ac" || low.contains("a/c") || low.contains("hvac") ->
                    ApplianceCategory.AIR_CONDITIONER
                low.contains("fan") -> ApplianceCategory.FAN
                low.contains("audio") || low.contains("sound") || low.contains("speaker") ||
                    low.contains("amp") || low.contains("avr") || low.contains("receiver") ->
                    ApplianceCategory.AUDIO
                low.contains("set-top") || low.contains("set top") || low.contains("stb") ||
                    low.contains("cable") || low.contains("satellite") ->
                    ApplianceCategory.SET_TOP_BOX
                low.contains("projector") -> ApplianceCategory.PROJECTOR
                low.contains("stream") || low.contains("roku") || low.contains("fire") ||
                    low.contains("chromecast") || low.contains("apple tv") ->
                    ApplianceCategory.STREAMING
                low.contains("dvd") || low.contains("blu") || low.contains("disc") ->
                    ApplianceCategory.DVD_BLURAY
                low.contains("led") || low.contains("light") || low.contains("lamp") || low.contains("rgb") ->
                    ApplianceCategory.LED_LIGHTING
                low == "tv" || low.contains("television") || low.contains("smart tv") ->
                    ApplianceCategory.TV
                else -> null
            }
        }

        fun wifiId(brand: Brand, host: String): String =
            "wifi:${brand.name}:${host.trim()}"

        fun wifiInputId(host: String, isWifiDirect: Boolean = false): String =
            if (isWifiDirect) "winput:p2p:${host.trim()}" else "winput:lan:${host.trim()}"

        fun wifiInputRemoteId(remoteEndpoint: String): String =
            "winput:remote:${remoteEndpoint.trim()}"

        fun btId(address: String): String =
            "bt:${address.trim().uppercase()}"

        fun irId(remoteId: String): String =
            "ir:${remoteId.trim()}"
    }
}

object SavedDeviceCodec {
    fun encode(list: List<SavedDevice>): String {
        val arr = JSONArray()
        list.forEach { d ->
            val obj = JSONObject()
                .put("id", d.id)
                .put("name", d.name)
                .put("type", d.type.name)
                .put("host", d.host)
                .put("btAddress", d.btAddress)
                .put("btMouse", d.btMouse)
                .put("irRemoteId", d.irRemoteId)
                .put("lastUsedMs", d.lastUsedMs)
                .put("port", d.port)
                .put("remoteEndpoint", d.remoteEndpoint)
            if (d.brand != null) {
                obj.put("brand", d.brand.name)
            }
            if (d.inputTarget != null) {
                obj.put("inputTarget", d.inputTarget.name)
            }
            if (d.applianceCategory != null) {
                obj.put("applianceCategory", d.applianceCategory.name)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    fun decode(raw: String?): List<SavedDevice> {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(text)
            val result = mutableListOf<SavedDevice>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val name = obj.optString("name", "").trim()
                val typeName = obj.optString("type", "").trim()
                val type = SavedDeviceType.values().firstOrNull { it.name == typeName } ?: continue
                if (id.isEmpty() || name.isEmpty()) continue

                val brandName = obj.optString("brand", "").trim()
                val brand = if (brandName.isEmpty()) {
                    null
                } else {
                    Brand.values().firstOrNull { it.name == brandName }
                }
                val host = obj.optString("host", "").trim()
                val btAddress = obj.optString("btAddress", "").trim()
                val btMouse = obj.optBoolean("btMouse", false)
                val irRemoteId = obj.optString("irRemoteId", "").trim()
                val lastUsedMs = obj.optLong("lastUsedMs", 0L)
                val rawPort = obj.optInt("port", WifiInputConfig.DEFAULT_PORT)
                val port = if (rawPort in 1..65535) rawPort else WifiInputConfig.DEFAULT_PORT
                val remoteEndpoint = obj.optString("remoteEndpoint", "").trim()

                val targetName = obj.optString("inputTarget", "").trim()
                val inputTarget = if (targetName.isEmpty()) {
                    null
                } else {
                    WifiInputTarget.values().firstOrNull { it.name == targetName }
                }

                val categoryName = obj.optString("applianceCategory", "").trim()
                val applianceCategory = if (categoryName.isEmpty()) {
                    null
                } else {
                    ApplianceCategory.values().firstOrNull { it.name == categoryName }
                }

                val valid = when (type) {
                    SavedDeviceType.WIFI_TV -> brand != null && host.isNotEmpty()
                    SavedDeviceType.WIFI_INPUT -> host.isNotEmpty() || remoteEndpoint.isNotEmpty()
                    SavedDeviceType.BLUETOOTH_HID -> btAddress.isNotEmpty()
                    SavedDeviceType.CUSTOM_IR -> irRemoteId.isNotEmpty()
                }
                if (!valid) continue

                result.add(
                    SavedDevice(
                        id = id,
                        name = name,
                        type = type,
                        brand = brand,
                        host = host,
                        btAddress = btAddress,
                        btMouse = btMouse,
                        irRemoteId = irRemoteId,
                        lastUsedMs = lastUsedMs,
                        port = port,
                        remoteEndpoint = remoteEndpoint,
                        inputTarget = inputTarget,
                        applianceCategory = applianceCategory
                    )
                )
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun upsert(list: List<SavedDevice>, device: SavedDevice): List<SavedDevice> {
        val out = list.toMutableList()
        val idx = out.indexOfFirst { it.id == device.id }
        if (idx >= 0) {
            out[idx] = device
        } else {
            out.add(device)
        }
        return out
    }

    fun unlinkCustomIrDevice(
        list: List<SavedDevice>,
        activeId: String?,
        remoteId: String
    ): Pair<List<SavedDevice>, String?> {
        val targetId = SavedDevice.irId(remoteId)
        val filtered = list.filterNot {
            it.type == SavedDeviceType.CUSTOM_IR && (it.irRemoteId == remoteId || it.id == targetId)
        }
        val nextActive = if (activeId != null && filtered.none { it.id == activeId }) null else activeId
        return filtered to nextActive
    }
}
