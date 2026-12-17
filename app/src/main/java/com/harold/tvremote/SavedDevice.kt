package com.harold.tvremote

import org.json.JSONArray
import org.json.JSONObject

enum class SavedDeviceType(val label: String) {
    WIFI_TV("Wi-Fi TV"),
    WIFI_INPUT("Wi-Fi Input"),
    BLUETOOTH_HID("Bluetooth HID"),
    CUSTOM_IR("Custom IR")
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
    val remoteEndpoint: String = ""
) {
    companion object {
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
                        remoteEndpoint = remoteEndpoint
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
