package com.harold.tvremote

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager

data class UsbIrDiagnostics(
    val attached: Boolean = false,
    val deviceName: String = "",
    val vendorIdHex: String = "",
    val productIdHex: String = "",
    val hasPermission: Boolean = false,
    val statusText: String = "No USB IR dongle attached"
)

/**
 * Transmits IR signals over an attached USB OTG IR blaster dongle (ElkSmart / Ocrustar VID 0x045C
 * and compatible vendor-specific bulk USB IR dongles) using Android's UsbManager.
 */
class UsbIrTransmitter(private val context: Context) : IrTransmitter {

    companion object {
        const val ACTION_USB_IR_PERMISSION = "com.harold.tvremote.USB_IR_PERMISSION"
        private const val HANDSHAKE_TIMEOUT_MS = 250
        private const val TRANSFER_TIMEOUT_MS = 500
        private const val LOCK_WAIT_MS = 300L
        private const val STALE_DRAIN_TIMEOUT_MS = 20
        private const val POST_ACK_SETTLE_MS = 5L
        private const val POST_ACK_DRAIN_TIMEOUT_MS = 30
        private const val INTER_FRAME_PACING_MS = 2L
    }

    @Volatile
    private var lastErrorMessage: String? = null

    @Volatile
    private var lastHandshakeNote: String = ""

    private val usbManager: UsbManager?
        get() = try {
            context.getSystemService(Context.USB_SERVICE) as? UsbManager
        } catch (_: RuntimeException) {
            null
        }

    fun findUsbIrDevice(): UsbDevice? {
        val mgr = usbManager ?: return null
        val devices = try {
            mgr.deviceList?.values.orEmpty()
        } catch (_: RuntimeException) {
            emptyList()
        }
        return devices.firstOrNull { d ->
            IrDonglePolicy.isSupportedUsbIrDevice(d.vendorId, d.productId, d.deviceClass, d.productName)
        }
    }

    override fun hasEmitter(): Boolean = findUsbIrDevice() != null

    override fun lastError(): String? = lastErrorMessage

    fun hasPermission(): Boolean {
        val mgr = usbManager ?: return false
        val device = findUsbIrDevice() ?: return false
        return try {
            mgr.hasPermission(device)
        } catch (_: RuntimeException) {
            false
        }
    }

    fun requestPermission(): Boolean {
        val mgr = usbManager ?: return false
        val device = findUsbIrDevice() ?: return false
        return try {
            val intent = Intent(ACTION_USB_IR_PERMISSION).setPackage(context.packageName)
            val pi = PendingIntent.getBroadcast(
                context,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            mgr.requestPermission(device, pi)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    fun diagnostics(): UsbIrDiagnostics {
        val device = findUsbIrDevice() ?: return UsbIrDiagnostics()
        val permitted = hasPermission()
        val vid = "0x%04X".format(device.vendorId)
        val pid = "0x%04X".format(device.productId)
        val name = device.productName?.takeIf { it.isNotBlank() } ?: "USB IR Dongle"
        val status = when {
            !permitted -> "USB permission needed (tap Connect USB IR)"
            lastHandshakeNote.isNotEmpty() -> lastHandshakeNote
            else -> "USB IR connected ($vid:$pid)"
        }
        return UsbIrDiagnostics(
            attached = true,
            deviceName = name,
            vendorIdHex = vid,
            productIdHex = pid,
            hasPermission = permitted,
            statusText = status
        )
    }

    /**
     * Opens the attached USB IR dongle and runs the ElkSmart 0xFCx4 -> ID -> 0xFAx4 handshake.
     * If USB permission has not been granted yet, triggers the Android USB permission dialog.
     */
    fun testHandshake(): String {
        val mgr = usbManager ?: return "USB host service unavailable on this phone."
        val device = findUsbIrDevice() ?: return "No USB IR dongle detected."
        if (!mgr.hasPermission(device)) {
            requestPermission()
            val msg = "Allow USB permission for ${device.productName ?: "USB IR Dongle"}, then tap again."
            lastErrorMessage = msg
            lastHandshakeNote = "Waiting for USB permission"
            return msg
        }
        if (!ElkSmartUsbLock.tryAcquireForOperation(LOCK_WAIT_MS)) {
            val msg = ElkSmartUsbLock.BUSY_CAPTURING_MESSAGE
            lastErrorMessage = msg
            return msg
        }
        var connection: UsbDeviceConnection? = null
        var claimed: UsbInterface? = null
        return try {
            connection = mgr.openDevice(device)
                ?: return "Could not open USB IR dongle.".also { lastErrorMessage = it; lastHandshakeNote = it }
            val endpoints = findBulkEndpoints(device)
                ?: return "No USB bulk OUT endpoint found on this dongle.".also { lastErrorMessage = it; lastHandshakeNote = it }
            claimed = endpoints.iface
            if (!connection.claimInterface(claimed, true)) {
                return "Could not claim USB interface (close Ocrustar if it is holding the dongle)."
                    .also { lastErrorMessage = it; lastHandshakeNote = it }
            }
            val outcome = performHandshake(connection, endpoints.outEp, endpoints.inEp, device.productId)
            val note = if (outcome.ack) {
                val rev = outcome.deviceInfo?.revisionLabel ?: "D226 / ET219i"
                "Handshake OK ($rev) — ready"
            } else {
                "Connected (no handshake reply; will still attempt transmit)"
            }
            lastErrorMessage = null
            lastHandshakeNote = note
            note
        } catch (e: RuntimeException) {
            val msg = "USB IR error: ${e.message ?: e.javaClass.simpleName}"
            lastErrorMessage = msg
            lastHandshakeNote = msg
            msg
        } finally {
            releaseQuietly(connection, claimed)
            ElkSmartUsbLock.releaseOperation()
        }
    }

    override fun transmit(frequencyHz: Int, pattern: IntArray): Boolean {
        if (pattern.isEmpty()) {
            lastErrorMessage = "IR pattern cannot be empty"
            return false
        }
        val mgr = usbManager ?: run {
            lastErrorMessage = "USB host service is unavailable."
            return false
        }
        val device = findUsbIrDevice() ?: run {
            lastErrorMessage = "No USB IR dongle detected."
            return false
        }
        if (!mgr.hasPermission(device)) {
            requestPermission()
            lastErrorMessage = "Grant USB permission for the IR dongle and tap again."
            lastHandshakeNote = "Waiting for USB permission"
            return false
        }
        if (!ElkSmartUsbLock.tryAcquireForOperation(LOCK_WAIT_MS)) {
            lastErrorMessage = ElkSmartUsbLock.BUSY_CAPTURING_MESSAGE
            return false
        }

        var connection: UsbDeviceConnection? = null
        var claimed: UsbInterface? = null
        return try {
            connection = mgr.openDevice(device) ?: run {
                lastErrorMessage = "Could not open the USB IR dongle."
                return false
            }
            val endpoints = findBulkEndpoints(device) ?: run {
                lastErrorMessage = "USB IR dongle has no usable bulk OUT endpoint."
                return false
            }
            claimed = endpoints.iface
            if (!connection.claimInterface(claimed, true)) {
                lastErrorMessage = "Could not claim USB IR dongle (close Ocrustar if open)."
                return false
            }

            val outcome = performHandshake(connection, endpoints.outEp, endpoints.inEp, device.productId)
            val deviceType = outcome.deviceInfo?.deviceType
                ?: if (device.vendorId == ElkSmartUsbProtocol.ELKSMART_VID) {
                    ElkSmartDeviceType.D226
                } else {
                    ElkSmartDeviceType.D552
                }
            if (outcome.ack) {
                val rev = outcome.deviceInfo?.revisionLabel ?: deviceType.displayName
                lastHandshakeNote = "Handshake OK ($rev) — ready"
            } else {
                lastHandshakeNote = "Dongle did not acknowledge the handshake; sent anyway"
            }

            val frames = ElkSmartUsbProtocol.buildTransmitFrames(frequencyHz, pattern, deviceType)
            for (idx in frames.indices) {
                val frame = frames[idx]
                val written = connection.bulkTransfer(endpoints.outEp, frame, frame.size, TRANSFER_TIMEOUT_MS)
                if (written != frame.size) {
                    lastErrorMessage = if (written < 0) {
                        "USB IR write failed (code $written)."
                    } else {
                        "USB IR short write ($written/${frame.size} bytes)."
                    }
                    return false
                }
                if (frames.size > 1 && idx < frames.lastIndex) {
                    try {
                        Thread.sleep(INTER_FRAME_PACING_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                }
            }
            // Drain any brief post-transmit completion byte so the next press gets a clean handshake.
            endpoints.inEp?.let { inEp ->
                val ackBuf = ByteArray(maxOf(64, inEp.maxPacketSize))
                connection.bulkTransfer(inEp, ackBuf, ackBuf.size, 120)
            }
            lastErrorMessage = null
            true
        } catch (e: IllegalArgumentException) {
            lastErrorMessage = e.message ?: "Invalid IR pattern."
            false
        } catch (e: SecurityException) {
            lastErrorMessage = "USB permission denied for the IR dongle."
            false
        } catch (e: RuntimeException) {
            lastErrorMessage = "USB IR transmit failed: ${e.message ?: e.javaClass.simpleName}"
            false
        } finally {
            releaseQuietly(connection, claimed)
            ElkSmartUsbLock.releaseOperation()
        }
    }

    private data class BulkEndpoints(
        val iface: UsbInterface,
        val outEp: UsbEndpoint,
        val inEp: UsbEndpoint?,
        val priority: Int
    )

    private data class HandshakeOutcome(
        val ack: Boolean,
        val deviceInfo: ElkSmartDeviceInfo?
    )

    private fun findBulkEndpoints(device: UsbDevice): BulkEndpoints? {
        var best: BulkEndpoints? = null
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            var bulkOut: UsbEndpoint? = null
            var bulkIn: UsbEndpoint? = null
            var intOut: UsbEndpoint? = null
            var intIn: UsbEndpoint? = null

            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                when (ep.type) {
                    UsbConstants.USB_ENDPOINT_XFER_BULK -> {
                        if (ep.direction == UsbConstants.USB_DIR_OUT && bulkOut == null) bulkOut = ep
                        if (ep.direction == UsbConstants.USB_DIR_IN && bulkIn == null) bulkIn = ep
                    }
                    UsbConstants.USB_ENDPOINT_XFER_INT -> {
                        if (ep.direction == UsbConstants.USB_DIR_OUT && intOut == null) intOut = ep
                        if (ep.direction == UsbConstants.USB_DIR_IN && intIn == null) intIn = ep
                    }
                }
            }

            val candidate = when {
                bulkOut != null && bulkIn != null -> BulkEndpoints(iface, bulkOut, bulkIn, priority = 1)
                bulkOut != null -> BulkEndpoints(iface, bulkOut, intIn, priority = 2)
                intOut != null && intIn != null -> BulkEndpoints(iface, intOut, intIn, priority = 3)
                intOut != null -> BulkEndpoints(iface, intOut, null, priority = 4)
                else -> null
            }

            if (candidate != null && (best == null || candidate.priority < best.priority)) {
                best = candidate
                if (best.priority == 1) break
            }
        }
        return best
    }

    private fun drainStaleIn(connection: UsbDeviceConnection, inEp: UsbEndpoint?) {
        if (inEp == null) return
        val drainBuf = ByteArray(maxOf(64, inEp.maxPacketSize))
        repeat(3) {
            val read = connection.bulkTransfer(inEp, drainBuf, drainBuf.size, STALE_DRAIN_TIMEOUT_MS)
            if (read <= 0) return
        }
    }

    /**
     * Full 3-step ElkSmart handshake:
     * 0) Drain up to 3 stale IN packets (20 ms timeout)
     * 1) Host sends FC FC FC FC
     * 2) Dongle replies with valid FCx4 [typeHi typeLo] or FAx4; parse ElkSmartDeviceInfo
     * 3) Host sends FA FA FA FA, waits 5 ms, and drains optional post-ACK status (30 ms).
     */
    private fun performHandshake(
        connection: UsbDeviceConnection,
        outEp: UsbEndpoint,
        inEp: UsbEndpoint?,
        productId: Int
    ): HandshakeOutcome {
        drainStaleIn(connection, inEp)
        val req = ElkSmartUsbProtocol.HANDSHAKE_REQUEST
        val ack = ElkSmartUsbProtocol.HANDSHAKE_ACK
        repeat(3) {
            val sent = connection.bulkTransfer(outEp, req, req.size, HANDSHAKE_TIMEOUT_MS)
            if (sent < 0) return HandshakeOutcome(ack = false, deviceInfo = null)
            if (inEp != null) {
                val buf = ByteArray(maxOf(64, inEp.maxPacketSize))
                val read = connection.bulkTransfer(inEp, buf, buf.size, HANDSHAKE_TIMEOUT_MS)
                if (read >= 4 && ElkSmartUsbProtocol.isHandshakeAck(buf, read)) {
                    val info = ElkSmartUsbProtocol.parseHandshakeResponse(buf, read, productId)
                    connection.bulkTransfer(outEp, ack, ack.size, HANDSHAKE_TIMEOUT_MS)
                    try {
                        Thread.sleep(POST_ACK_SETTLE_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                    val postBuf = ByteArray(maxOf(64, inEp.maxPacketSize))
                    connection.bulkTransfer(inEp, postBuf, postBuf.size, POST_ACK_DRAIN_TIMEOUT_MS)
                    return HandshakeOutcome(ack = true, deviceInfo = info)
                }
            } else {
                connection.bulkTransfer(outEp, ack, ack.size, HANDSHAKE_TIMEOUT_MS)
                try {
                    Thread.sleep(POST_ACK_SETTLE_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                val info = ElkSmartDeviceInfo(
                    deviceType = ElkSmartDeviceType.D226,
                    rawTypeId = if (productId == 0x02AA) 0x02AA else null,
                    revisionLabel = if (productId == 0x02AA) "D226 / ET219i (PID 0x02AA)" else ElkSmartDeviceType.D226.displayName
                )
                return HandshakeOutcome(ack = true, deviceInfo = info)
            }
        }
        return HandshakeOutcome(ack = false, deviceInfo = null)
    }

    private fun releaseQuietly(connection: UsbDeviceConnection?, iface: UsbInterface?) {
        if (connection != null && iface != null) {
            try {
                connection.releaseInterface(iface)
            } catch (_: RuntimeException) {
            }
        }
        try {
            connection?.close()
        } catch (_: RuntimeException) {
        }
    }
}

/**
 * Uses the phone's built-in ConsumerIrManager when present, and seamlessly uses an attached
 * USB OTG IR blaster dongle (ElkSmart / Ocrustar) when the phone has no built-in emitter.
 */
class HybridIrTransmitter(context: Context) : IrTransmitter {
    private val builtIn = AndroidIrTransmitter(context)
    val usb = UsbIrTransmitter(context)

    override fun hasEmitter(): Boolean = builtIn.hasEmitter() || usb.hasEmitter()

    fun hasBuiltInEmitter(): Boolean = builtIn.hasEmitter()

    override fun lastError(): String? = builtIn.lastError() ?: usb.lastError()

    override fun transmit(frequencyHz: Int, pattern: IntArray): Boolean {
        if (builtIn.hasEmitter()) {
            return builtIn.transmit(frequencyHz, pattern)
        }
        if (usb.hasEmitter()) {
            return usb.transmit(frequencyHz, pattern)
        }
        return false
    }
}
