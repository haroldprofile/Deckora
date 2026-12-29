package com.harold.tvremote

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.roundToInt

enum class CustomIrButtonRole(val label: String) {
    POWER("Power"),
    NAV("Navigation"),
    VOLUME("Volume"),
    CHANNEL("Channel"),
    MEDIA("Media"),
    CUSTOM("Custom")
}

data class CustomIrButton(
    val id: String,
    val label: String,
    val frequencyHz: Int,
    val pattern: IntArray,
    val role: CustomIrButtonRole = CustomIrButtonRole.CUSTOM,
    val size: CustomIrButtonSize = CustomIrButtonSize.MEDIUM,
    val shape: CustomIrButtonShape = CustomIrButtonShape.ROUNDED,
    val iconId: String? = null,
    val colorRole: CustomIrButtonColor = CustomIrButtonColor.NEUTRAL
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CustomIrButton) return false
        return id == other.id &&
            label == other.label &&
            frequencyHz == other.frequencyHz &&
            pattern.contentEquals(other.pattern) &&
            role == other.role &&
            size == other.size &&
            shape == other.shape &&
            iconId == other.iconId &&
            colorRole == other.colorRole
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + label.hashCode()
        result = 31 * result + frequencyHz
        result = 31 * result + pattern.contentHashCode()
        result = 31 * result + role.hashCode()
        result = 31 * result + size.hashCode()
        result = 31 * result + shape.hashCode()
        result = 31 * result + (iconId?.hashCode() ?: 0)
        result = 31 * result + colorRole.hashCode()
        return result
    }
}

data class CustomIrRemote(
    val id: String,
    val name: String,
    val applianceType: String = "Custom",
    val columns: Int = 3,
    val buttons: List<CustomIrButton>
)

object IrSignalParser {
    private const val MIN_FREQ_HZ = 20_000
    private const val MAX_FREQ_HZ = 60_000
    private const val PRONTO_TIMEBASE = 0.241246

    fun parseMicrosecondPattern(text: String): Result<IntArray> = runCatching {
        val tokens = text.trim()
            .split(Regex("[\\s,;]+"))
            .filter { it.isNotEmpty() }
        require(tokens.isNotEmpty()) { "Enter at least one microsecond timing duration." }
        val values = IntArray(tokens.size) { idx ->
            val v = tokens[idx].toIntOrNull()
                ?: throw IllegalArgumentException("Invalid timing value: '${tokens[idx]}'")
            require(v > 0) { "All IR durations must be positive integers." }
            v
        }
        values
    }

    fun parseProntoHex(text: String): Result<IrSignal> = runCatching {
        val tokens = text.trim()
            .split(Regex("[\\s,;]+"))
            .filter { it.isNotEmpty() }
        require(tokens.size >= 6) { "Pronto Hex is too short." }
        val words = IntArray(tokens.size) { idx ->
            val token = tokens[idx]
            if (token.startsWith("-") || token.startsWith("+")) {
                throw IllegalArgumentException("Invalid Pronto Hex word: '$token'")
            }
            val parsed = token.toIntOrNull(16)
                ?: throw IllegalArgumentException("Invalid Pronto Hex word: '$token'")
            require(parsed in 0..0xFFFF) { "Pronto Hex word out of 16-bit range: '$token'" }
            parsed
        }
        require(words[0] == 0) { "Only learned raw Pronto Hex (starting with 0000) is supported." }
        val divider = words[1]
        require(divider > 0) { "Invalid Pronto carrier divider." }
        val frequencyHz = (1_000_000.0 / (divider * PRONTO_TIMEBASE)).roundToInt()
        require(frequencyHz in MIN_FREQ_HZ..MAX_FREQ_HZ) {
            "Carrier frequency $frequencyHz Hz out of range ($MIN_FREQ_HZ..$MAX_FREQ_HZ Hz)."
        }
        val seq1Pairs = words[2].toLong()
        val seq2Pairs = words[3].toLong()
        val expectedDataWordsLong = (seq1Pairs + seq2Pairs) * 2L
        val remainingWords = (words.size - 4).toLong()
        require(expectedDataWordsLong > 0L && remainingWords >= expectedDataWordsLong) {
            "Pronto Hex burst count does not match provided words."
        }
        val expectedDataWords = expectedDataWordsLong.toInt()
        val pattern = IntArray(expectedDataWords) { idx ->
            val count = words[4 + idx]
            require(count > 0) { "Pronto Hex burst durations must be positive." }
            maxOf(1, (count * 1_000_000.0 / frequencyHz).roundToInt())
        }
        IrSignal(frequencyHz, pattern)
    }

    fun fromStandardProtocol(
        encoding: IrEncoding,
        address: Int,
        command: Int,
        repeats: Int = 1
    ): IrSignal = IrProtocol.encode(IrFrameSpec.Standard(encoding, address, command, repeats))
}

object CustomIrCodec {
    const val SCHEMA_VERSION = 1
    private const val MIN_FREQ_HZ = 20_000
    private const val MAX_FREQ_HZ = 60_000

    fun exportRemote(remote: CustomIrRemote): String {
        val root = JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("remote", remoteToJson(remote))
        return root.toString(2)
    }

    fun exportRemotes(remotes: List<CustomIrRemote>): String {
        val arr = JSONArray()
        remotes.forEach { arr.put(remoteToJson(it)) }
        val root = JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("remotes", arr)
        return root.toString(2)
    }

    fun importRemotes(rawJson: String): Result<List<CustomIrRemote>> = runCatching {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "JSON input is empty." }
        val root = JSONObject(trimmed)
        if (root.has("schemaVersion")) {
            val rawVersion = root.opt("schemaVersion")
            require(rawVersion is Int && rawVersion == SCHEMA_VERSION) {
                "Unsupported schemaVersion: $rawVersion"
            }
        }
        val remotes = when {
            root.has("remote") -> listOf(jsonToRemote(root.getJSONObject("remote")))
            root.has("remotes") -> {
                val arr = root.getJSONArray("remotes")
                require(arr.length() > 0) { "No remotes found in JSON." }
                List(arr.length()) { idx -> jsonToRemote(arr.getJSONObject(idx)) }
            }
            else -> listOf(jsonToRemote(root))
        }
        require(remotes.isNotEmpty()) { "No remotes found in JSON." }
        remotes
    }

    private fun remoteToJson(remote: CustomIrRemote): JSONObject {
        val buttonsArr = JSONArray()
        remote.buttons.forEach { b ->
            val patternArr = JSONArray()
            b.pattern.forEach { patternArr.put(it) }
            val btnObj = JSONObject()
                .put("id", b.id)
                .put("label", b.label)
                .put("role", b.role.name)
                .put("frequencyHz", b.frequencyHz)
                .put("pattern", patternArr)
            if (b.size != CustomIrButtonSize.MEDIUM) btnObj.put("size", b.size.name)
            if (b.shape != CustomIrButtonShape.ROUNDED) btnObj.put("shape", b.shape.name)
            if (!b.iconId.isNullOrBlank()) btnObj.put("iconId", b.iconId)
            if (b.colorRole != CustomIrButtonColor.NEUTRAL) btnObj.put("colorRole", b.colorRole.name)
            buttonsArr.put(btnObj)
        }
        return JSONObject()
            .put("id", remote.id)
            .put("name", remote.name)
            .put("applianceType", remote.applianceType)
            .put("columns", remote.columns)
            .put("buttons", buttonsArr)
    }

    private fun jsonToRemote(obj: JSONObject): CustomIrRemote {
        val name = obj.optString("name", "").trim()
        require(name.isNotEmpty()) { "Remote name cannot be blank." }
        val columns = if (obj.has("columns")) obj.optInt("columns", -1) else 3
        require(columns in 1..4) { "Columns must be between 1 and 4." }
        val id = obj.optString("id", "").trim().ifEmpty { UUID.randomUUID().toString() }
        val applianceType = obj.optString("applianceType", "Custom").trim().ifEmpty { "Custom" }
        val buttonsJson = obj.optJSONArray("buttons") ?: JSONArray()
        val buttons = List(buttonsJson.length()) { idx ->
            jsonToButton(buttonsJson.getJSONObject(idx))
        }
        return CustomIrRemote(
            id = id,
            name = name,
            applianceType = applianceType,
            columns = columns,
            buttons = buttons
        )
    }

    private fun jsonToButton(obj: JSONObject): CustomIrButton {
        val label = obj.optString("label", "").trim()
        require(label.isNotEmpty()) { "Button label cannot be blank." }
        val frequencyHz = obj.optInt("frequencyHz", -1)
        require(frequencyHz in MIN_FREQ_HZ..MAX_FREQ_HZ) {
            "Button '$label' frequency $frequencyHz Hz out of range ($MIN_FREQ_HZ..$MAX_FREQ_HZ)."
        }
        val patternJson = obj.optJSONArray("pattern")
            ?: throw IllegalArgumentException("Button '$label' is missing IR pattern.")
        require(patternJson.length() > 0) { "Button '$label' IR pattern cannot be empty." }
        val pattern = IntArray(patternJson.length()) { idx ->
            val v = patternJson.optInt(idx, -1)
            require(v > 0) { "Button '$label' IR durations must be positive." }
            v
        }
        val id = obj.optString("id", "").trim().ifEmpty { UUID.randomUUID().toString() }
        val roleName = obj.optString("role", CustomIrButtonRole.CUSTOM.name)
        val role = CustomIrButtonRole.values().firstOrNull { it.name == roleName } ?: CustomIrButtonRole.CUSTOM
        val size = CustomIrButtonSize.values().firstOrNull { it.name == obj.optString("size", "") }
            ?: CustomIrButtonSize.MEDIUM
        val shape = CustomIrButtonShape.values().firstOrNull { it.name == obj.optString("shape", "") }
            ?: CustomIrButtonShape.ROUNDED
        val iconId = obj.optString("iconId", "").trim().takeIf { CustomIrButtonIcons.isValid(it) }
        val colorRole = CustomIrButtonColor.values().firstOrNull { it.name == obj.optString("colorRole", "") }
            ?: CustomIrButtonColor.NEUTRAL
        return CustomIrButton(
            id = id,
            label = label,
            frequencyHz = frequencyHz,
            pattern = pattern,
            role = role,
            size = size,
            shape = shape,
            iconId = iconId,
            colorRole = colorRole
        )
    }
}
