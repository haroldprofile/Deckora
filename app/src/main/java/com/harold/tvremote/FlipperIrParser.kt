package com.harold.tvremote

import java.util.Locale
import java.util.UUID

/**
 * Pure-JVM parser for Flipper Zero `.ir` (`Filetype: IR signals file`, `Version: 1`) files
 * from CC0-1.0 Flipper-IRDB and user-supplied remotes.
 */
object FlipperIrParser {

    const val MAX_RAW_PULSES = 512
    const val MIN_FREQ_HZ = 20_000
    const val MAX_FREQ_HZ = 60_000

    data class FlipperSignal(
        val name: String,
        val spec: IrFrameSpec
    )

    fun parse(rawText: String): Result<List<FlipperSignal>> = runCatching {
        val cleaned = rawText.removePrefix("\uFEFF")
        val lines = cleaned.lineSequence().toList()
        var filetype: String? = null
        var version: String? = null

        val blocks = mutableListOf<MutableMap<String, String>>()
        var current = linkedMapOf<String, String>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                if (current.isNotEmpty()) {
                    blocks.add(current)
                    current = linkedMapOf()
                }
                continue
            }
            if (line.startsWith("#")) {
                if (current.isNotEmpty()) {
                    blocks.add(current)
                    current = linkedMapOf()
                }
                continue
            }
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) continue
            val key = line.substring(0, colonIdx).trim().lowercase(Locale.ROOT)
            val value = line.substring(colonIdx + 1).trim()
            when (key) {
                "filetype" -> filetype = value
                "version" -> version = value
                "name" -> {
                    if (current.containsKey("name")) {
                        blocks.add(current)
                        current = linkedMapOf()
                    }
                    current["name"] = value
                }
                else -> current[key] = value
            }
        }
        if (current.isNotEmpty()) {
            blocks.add(current)
        }

        require(filetype.equals("IR signals file", ignoreCase = true)) {
            "Not a Flipper IR signals file (Filetype: $filetype)."
        }
        require(version == null || version == "1") {
            "Unsupported Flipper IR file version: $version"
        }

        val parsed = ArrayList<FlipperSignal>(blocks.size)
        for (block in blocks) {
            parseBlock(block)?.let { parsed.add(it) }
        }
        require(parsed.isNotEmpty()) {
            "No valid IR signals found in Flipper .ir file."
        }
        parsed
    }

    fun parseOrThrow(rawText: String): List<FlipperSignal> = parse(rawText).getOrThrow()

    private fun parseBlock(block: Map<String, String>): FlipperSignal? {
        val name = block["name"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val type = block["type"]?.trim()?.lowercase(Locale.ROOT) ?: return null
        val spec: IrFrameSpec = when (type) {
            "parsed" -> {
                val protocol = block["protocol"]?.trim() ?: return null
                val addrBytes = parseFourHexBytes(block["address"]) ?: return null
                val cmdBytes = parseFourHexBytes(block["command"]) ?: return null
                mapParsedProtocol(protocol, addrBytes, cmdBytes) ?: return null
            }
            "raw" -> {
                val freq = block["frequency"]?.trim()?.toIntOrNull() ?: return null
                if (freq !in MIN_FREQ_HZ..MAX_FREQ_HZ) return null
                val dataStr = block["data"]?.trim() ?: return null
                val tokens = dataStr.split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (tokens.isEmpty()) return null
                val parsedValues = IntArray(tokens.size)
                for (i in tokens.indices) {
                    val v = tokens[i].toIntOrNull() ?: return null
                    parsedValues[i] = v
                }
                var end = parsedValues.size
                while (end > 0 && parsedValues[end - 1] == 0) {
                    end--
                }
                if (end <= 0) return null
                for (i in 0 until end) {
                    if (parsedValues[i] <= 0) return null
                }
                val cappedLen = minOf(end, MAX_RAW_PULSES)
                IrFrameSpec.Raw(freq, parsedValues.copyOf(cappedLen))
            }
            else -> return null
        }
        return FlipperSignal(name = name, spec = spec)
    }

    internal fun parseFourHexBytes(raw: String?): IntArray? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val tokens = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.size != 4) return null
        val bytes = IntArray(4)
        for (i in 0..3) {
            val v = tokens[i].toIntOrNull(16) ?: return null
            if (v !in 0..0xFF) return null
            bytes[i] = v
        }
        return bytes
    }

    private fun mapParsedProtocol(
        protocol: String,
        addr: IntArray,
        cmd: IntArray
    ): IrFrameSpec? {
        return when (protocol.trim().lowercase(Locale.ROOT)) {
            "nec" -> IrFrameSpec.Standard(
                encoding = IrEncoding.NEC,
                address = addr[0] and 0xFF,
                command = cmd[0] and 0xFF
            )
            "necext" -> {
                val addr16 = (addr[0] and 0xFF) or ((addr[1] and 0xFF) shl 8)
                val cmd0 = cmd[0] and 0xFF
                val cmd1 = cmd[1] and 0xFF
                if (cmd1 == 0 || cmd1 == (cmd0.inv() and 0xFF)) {
                    IrFrameSpec.Standard(
                        encoding = IrEncoding.NEC_EXT,
                        address = addr16,
                        command = cmd0
                    )
                } else {
                    IrFrameSpec.Standard(
                        encoding = IrEncoding.NEC_EXT16,
                        address = addr16,
                        command = cmd0 or (cmd1 shl 8)
                    )
                }
            }
            "nec42" -> {
                val addr13 = ((addr[0] and 0xFF) or ((addr[1] and 0xFF) shl 8)) and 0x1FFF
                IrFrameSpec.Standard(
                    encoding = IrEncoding.NEC42,
                    address = addr13,
                    command = cmd[0] and 0xFF
                )
            }
            "nec42ext" -> {
                val addr26 = ((addr[0] and 0xFF) or
                    ((addr[1] and 0xFF) shl 8) or
                    ((addr[2] and 0xFF) shl 16) or
                    ((addr[3] and 0xFF) shl 24)) and 0x3FFFFFF
                val cmd16 = (cmd[0] and 0xFF) or ((cmd[1] and 0xFF) shl 8)
                IrFrameSpec.Standard(
                    encoding = IrEncoding.NEC42_EXT,
                    address = addr26,
                    command = cmd16
                )
            }
            "samsung32" -> IrFrameSpec.Standard(
                encoding = IrEncoding.SAMSUNG32,
                address = addr[0] and 0xFF,
                command = cmd[0] and 0xFF
            )
            "rc5" -> IrFrameSpec.Standard(
                encoding = IrEncoding.RC5,
                address = addr[0] and 0x1F,
                command = cmd[0] and 0x3F
            )
            "rc5x" -> IrFrameSpec.Standard(
                encoding = IrEncoding.RC5X,
                address = addr[0] and 0x1F,
                command = cmd[0] and 0x7F
            )
            "rc6" -> IrFrameSpec.Standard(
                encoding = IrEncoding.RC6,
                address = addr[0] and 0xFF,
                command = cmd[0] and 0xFF
            )
            "sirc" -> IrFrameSpec.Standard(
                encoding = IrEncoding.SONY_SIRC_12,
                address = addr[0] and 0x1F,
                command = cmd[0] and 0x7F
            )
            "sirc15" -> IrFrameSpec.Standard(
                encoding = IrEncoding.SONY_SIRC_15,
                address = addr[0] and 0xFF,
                command = cmd[0] and 0x7F
            )
            "sirc20" -> {
                val addr13 = ((addr[0] and 0xFF) or ((addr[1] and 0xFF) shl 8)) and 0x1FFF
                IrFrameSpec.Standard(
                    encoding = IrEncoding.SONY_SIRC_20,
                    address = addr13,
                    command = cmd[0] and 0x7F
                )
            }
            "pioneer" -> IrFrameSpec.Standard(
                encoding = IrEncoding.PIONEER,
                address = addr[0] and 0xFF,
                command = cmd[0] and 0xFF
            )
            "rca" -> IrFrameSpec.Standard(
                encoding = IrEncoding.RCA_38,
                address = addr[0] and 0x0F,
                command = cmd[0] and 0xFF
            )
            "kaseikyo" -> encodeKaseikyoBytes(addr, cmd)
            else -> null
        }
    }

    /**
     * Encodes Flipper Zero's 4-byte Kaseikyo `address` and `command` into a 48-bit Kaseikyo
     * `IrFrameSpec.Raw(37_000, pattern)` (`3456, 1728` leader, 6 LSB bytes, `432` stop),
     * preserving arbitrary vendor/subdevice bytes (Denon, Sharp, Fujitsu, JVC, Panasonic).
     */
    fun encodeKaseikyoBytes(addrBytes: IntArray, cmdBytes: IntArray): IrFrameSpec.Raw {
        require(addrBytes.size >= 4 && cmdBytes.size >= 4) {
            "Kaseikyo requires 4 address bytes and 4 command bytes."
        }
        val b0 = addrBytes[1] and 0xFF
        val b1 = addrBytes[2] and 0xFF
        val vendorParity = ((b0 and 0x0F) xor ((b0 ushr 4) and 0x0F) xor
            (b1 and 0x0F) xor ((b1 ushr 4) and 0x0F)) and 0x0F
        val b2 = (addrBytes[0] and 0xF0) or vendorParity
        val cmd10 = (cmdBytes[0] and 0xFF) or ((cmdBytes[1] and 0x03) shl 8)
        val b3 = (addrBytes[0] and 0x0F) or ((cmd10 and 0x0F) shl 4)
        val b4 = ((addrBytes[3] and 0x03) shl 6) or ((cmd10 ushr 4) and 0x3F)
        val b5 = (b2 xor b3 xor b4) and 0xFF

        val frame = ArrayList<Int>(2 + 48 * 2 + 1).apply {
            add(3456)
            add(1728)
            for (b in intArrayOf(b0, b1, b2, b3, b4, b5)) {
                for (bit in 0..7) {
                    add(432)
                    add(if (((b ushr bit) and 1) == 1) 1296 else 432)
                }
            }
            add(432)
        }.toIntArray()
        return IrFrameSpec.Raw(37_000, frame)
    }

    fun normalizeAction(buttonName: String, category: ApplianceCategory? = null): IrAction? {
        val raw = buttonName.trim()
        if (raw.isEmpty()) return null
        val lower = raw.lowercase(Locale.ROOT)
        val slug = lower.replace(Regex("[^a-z0-9]+"), "_").trim('_')

        // Direct symbol checks before punctuation stripping
        when (lower) {
            "vol+", "vol +", "v+" -> return IrAction.VOL_UP
            "vol-", "vol -", "v-" -> return IrAction.VOL_DOWN
            "ch+", "cha+", "channel +", "p+" -> return IrAction.CH_UP
            "ch-", "cha-", "channel -", "p-" -> return IrAction.CH_DOWN
            "temp+", "temp-up", "temp up" -> return IrAction.AC_TEMP_UP
            "temp-", "temp-dn", "temp dn", "temp dwn" -> return IrAction.AC_TEMP_DOWN
            "bright+", "bright +" -> return IrAction.BRIGHTNESS_UP
            "bright-", "bright -" -> return IrAction.BRIGHTNESS_DOWN
            "mode+" -> return when (category) {
                ApplianceCategory.FAN -> IrAction.FAN_MODE
                ApplianceCategory.AIR_CONDITIONER -> IrAction.AC_MODE
                else -> IrAction.LED_MODE
            }
            "speed+" -> return if (category == ApplianceCategory.AIR_CONDITIONER) {
                IrAction.AC_FAN
            } else {
                IrAction.FAN_SPEED
            }
        }

        return when (slug) {
            "power", "power_on", "pwr", "on_off", "on", "poweron",
            "receiver_pwr", "dvd_power", "yamaha_power", "power_receiver" -> when (category) {
                ApplianceCategory.AIR_CONDITIONER -> IrAction.AC_POWER_TOGGLE
                ApplianceCategory.FAN -> IrAction.FAN_POWER
                else -> IrAction.POWER
            }

            "vol_up", "vol_u", "v_up", "volume_up", "vol_plus", "volup",
            "v_max", "vol_max", "up_volume" -> IrAction.VOL_UP

            "vol_dn", "vol_down", "vol_d", "v_dn", "v_down", "volume_down",
            "vol_minus", "vol_dwn", "voldn", "voldown", "v_min", "vol_min",
            "down_volume" -> IrAction.VOL_DOWN

            "mute", "muting" -> IrAction.MUTE

            "ch_up", "ch_next", "cha_up", "channel_up", "c_up", "up_channel" -> IrAction.CH_UP
            "ch_dn", "ch_down", "ch_prev", "cha_dn", "channel_down", "c_down", "down_channel" -> IrAction.CH_DOWN

            "up", "dpad_up", "up_dpad", "d_pad_up", "up_arrow", "arrow_up" -> IrAction.UP
            "down", "dpad_down", "down_dpad", "d_pad_down", "down_arrow", "arrow_down", "dwn" -> IrAction.DOWN
            "left", "dpad_left", "left_dpad", "d_pad_left", "left_arrow", "arrow_left" -> IrAction.LEFT
            "right", "dpad_right", "right_dpad", "d_pad_right", "right_arrow", "arrow_right" -> IrAction.RIGHT
            "ok", "select", "enter", "center", "click_enter", "enter_dpad",
            "select_enter", "center_enter", "mode_enter" -> IrAction.OK

            "back", "return", "exit", "esc", "back_arrow" -> IrAction.BACK
            "home", "home_menu", "smart_hub", "homee", "home_exit", "xfinity" -> IrAction.HOME
            "tv" -> if (category == ApplianceCategory.STREAMING) IrAction.HOME else null
            "menu", "top_menu", "popup_menu", "disc_menu", "disk_menu",
            "settings", "setup", "dvd_menu", "topmenu" -> IrAction.MENU

            "source", "sources", "input", "inputs", "souce", "hdmi",
            "hdmi_1", "hdmi1", "input_sel", "comp", "video" -> IrAction.SOURCE

            "info", "display", "status" -> IrAction.INFO
            "play", "play_pause", "play_pa" -> IrAction.PLAY
            "pause", "pause_step" -> IrAction.PAUSE
            "stop" -> IrAction.STOP
            "rewind", "rew", "fast_ba", "backward", "scan_back", "rr", "rwd", "reverse" -> IrAction.REWIND
            "fast_forward", "ff", "ffwd", "fwd", "fast_fo", "forward", "scan_fwd" -> IrAction.FAST_FORWARD
            "prev", "previous", "skip_back", "track_back", "chpter_back", "skipback" -> IrAction.PREV
            "next", "skip_fwd", "skip_forward", "track_fwd", "chptr_next" -> IrAction.NEXT
            "eject", "open_close" -> IrAction.EJECT

            "temp_up", "temp_u", "temp_plus" -> IrAction.AC_TEMP_UP
            "temp_dn", "temp_down", "temp_dwn", "temp_minus" -> IrAction.AC_TEMP_DOWN
            "swing", "vane_oscilate", "swing_up", "swing_start", "louvers",
            "oscillate", "oscilate", "osc", "oscillation", "rotate", "turn" -> {
                if (category == ApplianceCategory.FAN) IrAction.FAN_OSCILLATE else IrAction.AC_SWING
            }
            "fan", "fan_speed" -> {
                if (category == ApplianceCategory.FAN) IrAction.FAN_SPEED else IrAction.AC_FAN
            }
            "speed", "speed_up", "fan_up", "speed1", "fan_1speed" -> IrAction.FAN_SPEED
            "timer", "timer_on", "timer_24h" -> {
                if (category == ApplianceCategory.FAN) IrAction.FAN_TIMER else IrAction.AC_TIMER
            }
            "mode" -> when (category) {
                ApplianceCategory.FAN -> IrAction.FAN_MODE
                ApplianceCategory.LED_LIGHTING -> IrAction.LED_MODE
                else -> IrAction.AC_MODE
            }

            "bright_up", "brightness_up", "bright_u", "brighter", "led_up",
            "dimmer_up", "up_light", "light_up", "lighhter" -> IrAction.BRIGHTNESS_UP

            "bright_down", "bright_dn", "brightness_down", "brightness_dn",
            "brighter_dn", "darker", "dimmer", "led_down", "dimmer_down",
            "down_light", "light_down", "dim" -> IrAction.BRIGHTNESS_DOWN

            "red", "r" -> IrAction.LED_RED
            "green", "g" -> IrAction.LED_GREEN
            "blue", "b" -> IrAction.LED_BLUE
            "white", "w" -> IrAction.LED_WHITE
            "led_mode", "flash", "auto", "fade", "fade3", "fade7",
            "strobe", "smooth", "jump", "jump3", "music", "step" -> IrAction.LED_MODE

            "0" -> IrAction.DIGIT_0
            "1" -> IrAction.DIGIT_1
            "2" -> IrAction.DIGIT_2
            "3" -> IrAction.DIGIT_3
            "4" -> IrAction.DIGIT_4
            "5" -> IrAction.DIGIT_5
            "6" -> IrAction.DIGIT_6
            "7" -> IrAction.DIGIT_7
            "8" -> IrAction.DIGIT_8
            "9" -> IrAction.DIGIT_9
            else -> null
        }
    }

    fun toIrProfile(
        id: String,
        brand: String,
        category: ApplianceCategory,
        description: String,
        signals: List<FlipperSignal>
    ): IrProfile {
        val actions = LinkedHashMap<IrAction, IrFrameSpec>()
        val usedEncoded = HashSet<IrSignal>()
        for (sig in signals) {
            val action = normalizeAction(sig.name, category) ?: continue
            if (actions.containsKey(action)) continue
            val encoded = try {
                IrProtocol.encode(sig.spec, toggle = false)
            } catch (_: IllegalArgumentException) {
                continue
            }
            if (!usedEncoded.add(encoded)) continue
            actions[action] = sig.spec
        }
        return IrProfile(
            id = id,
            brand = brand,
            category = category,
            description = description,
            actions = actions,
            acProtocol = null
        )
    }

    fun toCustomIrRemote(
        name: String,
        rawText: String,
        applianceType: String = "Custom",
        columns: Int = 3,
        remoteId: String = "flipper_${UUID.randomUUID()}"
    ): Result<CustomIrRemote> = parse(rawText).map { signals ->
        toCustomIrRemote(
            name = name,
            signals = signals,
            applianceType = applianceType,
            columns = columns,
            remoteId = remoteId
        )
    }

    fun toCustomIrRemote(
        name: String,
        signals: List<FlipperSignal>,
        applianceType: String = "Custom",
        columns: Int = 3,
        remoteId: String = "flipper_${UUID.randomUUID()}"
    ): CustomIrRemote {
        val cleanName = name.trim().ifEmpty { "Flipper IR Remote" }
        val cleanType = applianceType.trim().ifEmpty { "Custom" }
        val safeCols = columns.coerceIn(1, 4)
        val buttons = ArrayList<CustomIrButton>(signals.size)
        val usedIds = HashSet<String>()
        signals.forEachIndexed { idx, sig ->
            val encoded = try {
                IrProtocol.encode(sig.spec, toggle = false)
            } catch (_: IllegalArgumentException) {
                return@forEachIndexed
            }
            val action = normalizeAction(sig.name)
            val baseId = "${remoteId}_btn_${idx}_${sig.name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_')}"
            var uniqueId = baseId
            var suffix = 1
            while (!usedIds.add(uniqueId)) {
                uniqueId = "${baseId}_${suffix++}"
            }
            buttons.add(
                CustomIrButton(
                    id = uniqueId,
                    label = sig.name.replace('_', ' ').trim().ifEmpty { "Button ${idx + 1}" },
                    frequencyHz = encoded.frequencyHz,
                    pattern = encoded.pattern,
                    role = roleForButton(sig.name, action)
                )
            )
        }
        return CustomIrRemote(
            id = remoteId,
            name = cleanName,
            applianceType = cleanType,
            columns = safeCols,
            buttons = buttons
        )
    }

    private fun roleForButton(rawName: String, action: IrAction?): CustomIrButtonRole = when (action) {
        IrAction.POWER,
        IrAction.AC_POWER_TOGGLE,
        IrAction.FAN_POWER -> CustomIrButtonRole.POWER
        IrAction.UP,
        IrAction.DOWN,
        IrAction.LEFT,
        IrAction.RIGHT,
        IrAction.OK,
        IrAction.BACK,
        IrAction.HOME,
        IrAction.MENU -> CustomIrButtonRole.NAV
        IrAction.VOL_UP,
        IrAction.VOL_DOWN,
        IrAction.MUTE -> CustomIrButtonRole.VOLUME
        IrAction.CH_UP,
        IrAction.CH_DOWN -> CustomIrButtonRole.CHANNEL
        IrAction.PLAY,
        IrAction.PAUSE,
        IrAction.STOP,
        IrAction.PREV,
        IrAction.NEXT,
        IrAction.EJECT,
        IrAction.REWIND,
        IrAction.FAST_FORWARD -> CustomIrButtonRole.MEDIA
        else -> {
            val lower = rawName.lowercase(Locale.ROOT)
            when {
                lower.contains("power") || lower == "off" || lower == "on" -> CustomIrButtonRole.POWER
                lower.contains("vol") || lower.contains("mute") -> CustomIrButtonRole.VOLUME
                lower.contains("ch") -> CustomIrButtonRole.CHANNEL
                else -> CustomIrButtonRole.CUSTOM
            }
        }
    }
}
