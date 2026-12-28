package com.harold.tvremote

import android.content.Context
import android.hardware.ConsumerIrManager

interface IrTransmitter {
    fun hasEmitter(): Boolean
    fun transmit(frequencyHz: Int, pattern: IntArray): Boolean
    fun lastError(): String? = null
}

/**
 * Sanitizes raw / learned IR signals for Android's built-in [ConsumerIrManager] HAL
 * (especially Xiaomi / MIUI / HyperOS emitters, which reject odd-length patterns,
 * carrier frequencies outside hardware ranges, extreme pulse gaps, or >2s total duration).
 */
object ConsumerIrSanitizer {
    const val MIN_PULSE_US = 20
    const val MAX_PULSE_US = 100_000
    const val TRAILING_SPACE_US = 20_000
    const val MAX_TOTAL_DURATION_US = 1_900_000L

    fun sanitize(
        frequencyHz: Int,
        pattern: IntArray,
        supportedRanges: List<IntRange> = emptyList()
    ): IrSignal {
        val clampedFreq = clampFrequency(frequencyHz, supportedRanges)
        if (pattern.isEmpty()) return IrSignal(clampedFreq, intArrayOf())

        val out = ArrayList<Int>(pattern.size + 1)
        var totalUs = 0L
        var i = 0
        while (i < pattern.size) {
            val mark = pattern[i].coerceIn(MIN_PULSE_US, MAX_PULSE_US)
            val space = if (i + 1 < pattern.size) {
                pattern[i + 1].coerceIn(MIN_PULSE_US, MAX_PULSE_US)
            } else {
                TRAILING_SPACE_US
            }
            val pairUs = mark.toLong() + space.toLong()
            if (out.isNotEmpty() && totalUs + pairUs > MAX_TOTAL_DURATION_US) {
                break
            }
            out.add(mark)
            out.add(space)
            totalUs += pairUs
            i += 2
        }
        return IrSignal(clampedFreq, out.toIntArray())
    }

    fun clampFrequency(frequencyHz: Int, supportedRanges: List<IntRange>): Int {
        val base = frequencyHz.coerceIn(20_000, 60_000)
        if (supportedRanges.isEmpty()) return base
        if (supportedRanges.any { base in it }) return base
        var best = base
        var bestDist = Int.MAX_VALUE
        for (range in supportedRanges) {
            val candidate = base.coerceIn(range.first, range.last)
            val dist = kotlin.math.abs(candidate - base)
            if (dist < bestDist) {
                bestDist = dist
                best = candidate
            }
        }
        return best
    }
}

class AndroidIrTransmitter(context: Context) : IrTransmitter {
    private val manager: ConsumerIrManager? = try {
        context.getSystemService(Context.CONSUMER_IR_SERVICE) as? ConsumerIrManager
    } catch (_: RuntimeException) {
        null
    }

    @Volatile
    private var lastErr: String? = null

    override fun lastError(): String? = lastErr

    override fun hasEmitter(): Boolean = try {
        manager?.hasIrEmitter() == true
    } catch (_: SecurityException) {
        false
    } catch (_: RuntimeException) {
        false
    }

    override fun transmit(frequencyHz: Int, pattern: IntArray): Boolean {
        lastErr = null
        return try {
            val mgr = manager ?: run {
                lastErr = "Built-in IR service unavailable."
                return false
            }
            if (!hasEmitter()) {
                lastErr = "This phone has no built-in IR emitter."
                return false
            }
            val ranges = try {
                mgr.carrierFrequencies?.map { it.minFrequency..it.maxFrequency }.orEmpty()
            } catch (_: RuntimeException) {
                emptyList()
            }
            val safe = ConsumerIrSanitizer.sanitize(frequencyHz, pattern, ranges)
            if (safe.pattern.isEmpty()) {
                lastErr = "IR pattern is empty after sanitization."
                return false
            }
            mgr.transmit(safe.frequencyHz, safe.pattern)
            true
        } catch (e: SecurityException) {
            lastErr = "IR permission denied: ${e.message ?: "TRANSMIT_IR"}"
            false
        } catch (e: RuntimeException) {
            lastErr = "Built-in IR transmit failed: ${e.message ?: e.javaClass.simpleName}"
            false
        }
    }
}

class IrBlasterController(
    private val transmitter: IrTransmitter,
    var profile: IrProfile
) : TvController {

    override var onStatus: ((String) -> Unit)? = null
    override var onApps: ((List<TvApp>) -> Unit)? = null
    override var onNotice: ((String) -> Unit)? = null
    override var onToken: ((String) -> Unit)? = null

    @Volatile
    private var toggleBit = false

    val hasHardware: Boolean
        get() = try {
            transmitter.hasEmitter()
        } catch (_: RuntimeException) {
            false
        }

    override fun connect() {
        onStatus?.invoke(if (hasHardware) "IR ready" else "No IR emitter")
    }

    override fun close() {
        // No persistent session to close for IR transmissions.
    }

    override fun sendKey(key: RemoteKey): SendResult =
        sendAction(IrDatabase.toIrAction(key))

    override fun sendShortcut(shortcut: TvShortcut): SendResult {
        val action = IrDatabase.toIrAction(shortcut)
            ?: return SendResult.NotSupported(
                "IR Blaster mode does not have a ${shortcut.label} shortcut. Open Menu and use the D-Pad instead."
            )
        if (!hasHardware) {
            return SendResult.NotSupported("This phone has no built-in IR blaster.")
        }
        if (profile.actions[action] == null) {
            return SendResult.NotSupported("${shortcut.label} is not available for ${profile.brand} IR.")
        }
        return sendAction(action)
    }

    fun sendAction(action: IrAction): SendResult {
        if (!hasHardware) {
            return SendResult.NotSupported("This phone has no built-in IR blaster.")
        }
        val spec = profile.actions[action]
            ?: return SendResult.NotSupported("${action.label} is not available for ${profile.brand}.")
        val signal = IrProtocol.encode(spec, toggleBit)
        val transmitted = try {
            transmitter.transmit(signal.frequencyHz, signal.pattern)
        } catch (_: RuntimeException) {
            false
        }
        if (!transmitted) {
            return SendResult.NotSupported(transmitter.lastError() ?: "IR transmission failed.")
        }
        if (spec is IrFrameSpec.Standard &&
            (spec.encoding == IrEncoding.RC5 || spec.encoding == IrEncoding.RC6)
        ) {
            toggleBit = !toggleBit
        }
        return SendResult.Ok
    }

    fun sendAcState(
        powerOn: Boolean,
        tempC: Int,
        mode: AcMode,
        fanSpeed: AcFanSpeed
    ): SendResult {
        if (!hasHardware) {
            return SendResult.NotSupported("This phone has no built-in IR blaster.")
        }
        if (!profile.usesStatefulAc) {
            return SendResult.NotSupported("Stateful AC control is not supported for ${profile.brand}.")
        }
        val signal = IrProtocol.buildAcStateSignal(profile.id, powerOn, tempC, mode, fanSpeed)
        val transmitted = try {
            transmitter.transmit(signal.frequencyHz, signal.pattern)
        } catch (_: RuntimeException) {
            false
        }
        return if (transmitted) {
            SendResult.Ok
        } else {
            SendResult.NotSupported(transmitter.lastError() ?: "IR transmission failed.")
        }
    }

    fun sendCustomSignal(signal: IrSignal): SendResult {
        if (!hasHardware) {
            return SendResult.NotSupported("This phone has no built-in IR blaster.")
        }
        val encoded = try {
            IrProtocol.encode(IrFrameSpec.Raw(signal.frequencyHz, signal.pattern))
        } catch (e: IllegalArgumentException) {
            return SendResult.NotSupported(e.message ?: "Invalid IR signal.")
        }
        val transmitted = try {
            transmitter.transmit(encoded.frequencyHz, encoded.pattern)
        } catch (_: RuntimeException) {
            false
        }
        return if (transmitted) {
            SendResult.Ok
        } else {
            SendResult.NotSupported(transmitter.lastError() ?: "IR transmission failed.")
        }
    }

    override fun sendText(text: String): SendResult =
        SendResult.NotSupported("IR mode cannot type text directly. Use the TV keyboard with D-Pad.")

    override fun moveCursor(dx: Int, dy: Int): SendResult =
        SendResult.NotSupported("IR mode has no touchpad cursor. Use Swipe keys mode.")

    override fun launchApp(target: String): SendResult =
        SendResult.NotSupported("IR mode cannot launch apps by ID. Use Home and D-Pad instead.")

    override fun listApps(): SendResult =
        SendResult.NotSupported("IR mode cannot list apps installed on the TV.")
}
