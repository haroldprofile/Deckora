package com.harold.tvremote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

object BluetoothSupport {
    const val UNSUPPORTED = "Failed: this phone does not support acting as a Bluetooth keyboard. " +
        "Some manufacturers block it. Use Wi-Fi mode instead."

    val hidAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    /** Runtime permissions still to be granted. Android 11 and older only need install-time ones. */
    fun missingPermissions(ctx: Context): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyList()
        return listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
            .filter { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED }
    }

    fun adapter(ctx: Context): BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    /** A message when Bluetooth mode cannot start, or null when it can try. */
    fun problem(ctx: Context): String? = when {
        !hidAvailable -> "Bluetooth keyboard mode needs Android 9 or newer."
        adapter(ctx) == null -> "This phone has no Bluetooth."
        missingPermissions(ctx).isNotEmpty() -> "Allow the Bluetooth permission first."
        adapter(ctx)?.isEnabled != true -> "Turn Bluetooth on first."
        else -> null
    }

    @SuppressLint("MissingPermission")
    fun pairedDevices(ctx: Context): List<BluetoothDevice> =
        if (problem(ctx) != null) emptyList() else adapter(ctx)?.bondedDevices.orEmpty().sortedBy { it.name }
}

/** The phone acts as a Bluetooth keyboard (and optional mouse) that the TV sees as an accessory. */
@RequiresApi(Build.VERSION_CODES.P)
@SuppressLint("MissingPermission")
class BluetoothHidController(
    private val ctx: Context,
    private val address: String,
    private val withMouse: Boolean
) : TvController, PcInputCapable {

    override var onStatus: ((String) -> Unit)? = null
    override var onApps: ((List<TvApp>) -> Unit)? = null
    override var onNotice: ((String) -> Unit)? = null
    override var onToken: ((String) -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val adapter = BluetoothSupport.adapter(ctx)
    @Volatile private var hid: BluetoothHidDevice? = null
    @Volatile private var device: BluetoothDevice? = null
    @Volatile private var linked = false
    @Volatile private var closed = false

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (registered) device?.let { hid?.connect(it) }
        }

        override fun onConnectionStateChanged(d: BluetoothDevice, state: Int) {
            if (d.address != address) return
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> { linked = true; onStatus?.invoke("Paired") }
                BluetoothProfile.STATE_CONNECTING -> onStatus?.invoke("Connecting...")
                BluetoothProfile.STATE_DISCONNECTED -> {
                    linked = false
                    if (!closed) onStatus?.invoke("Disconnected")
                }
            }
        }
    }

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            val h = proxy as BluetoothHidDevice
            hid = h
            val sdp = BluetoothHidDeviceAppSdpSettings(
                "TV Remote", "Phone as TV remote", "TvRemote",
                BluetoothHidDevice.SUBCLASS1_COMBO, HidKeyMap.descriptor(withMouse)
            )
            if (!h.registerApp(sdp, null, null, executor, callback)) {
                onStatus?.invoke(BluetoothSupport.UNSUPPORTED)
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null
            linked = false
        }
    }

    override fun connect() {
        closed = false
        val a = adapter
        if (a == null) {
            onStatus?.invoke("Failed: this phone has no Bluetooth.")
            return
        }
        device = a.getRemoteDevice(address)
        onStatus?.invoke("Connecting...")
        if (!a.getProfileProxy(ctx, proxyListener, BluetoothProfile.HID_DEVICE)) {
            onStatus?.invoke(BluetoothSupport.UNSUPPORTED)
            return
        }
        // Phones that block the HID device profile often never answer at all.
        main.postDelayed({ if (hid == null && !closed) onStatus?.invoke(BluetoothSupport.UNSUPPORTED) }, 6000)
    }

    private fun report(id: Int, data: ByteArray) {
        val h = hid
        val d = device
        if (h != null && d != null) executor.execute { h.sendReport(d, id, data) }
    }

    private fun notConnected() = if (linked) null else SendResult.NotSupported("Not connected over Bluetooth yet.")

    private fun tap(action: HidAction) {
        when (action) {
            is HidAction.Keyboard -> {
                report(1, byteArrayOf(action.modifier.toByte(), 0, action.usage.toByte(), 0, 0, 0, 0, 0))
                report(1, ByteArray(8))
            }
            is HidAction.Consumer -> {
                report(2, byteArrayOf((action.usage and 0xFF).toByte(), (action.usage shr 8).toByte()))
                report(2, ByteArray(2))
            }
        }
    }

    /** Presses and holds a keyboard key (modifier bits + usage) without releasing. */
    override fun pressKey(modifier: Int, usage: Int) {
        if (!linked) return
        report(1, byteArrayOf(modifier.toByte(), 0, usage.toByte(), 0, 0, 0, 0, 0))
    }

    /** Releases all currently held keyboard keys. */
    override fun releaseKeys() {
        if (!linked) return
        report(1, ByteArray(8))
    }

    /** Sends a modifier + key combination, then releases everything. */
    override fun sendCombo(modifier: Int, usage: Int): SendResult {
        pressKey(modifier, usage)
        releaseKeys()
        return SendResult.Ok
    }

    override fun sendChar(c: Char): SendResult {
        notConnected()?.let { return it }
        val action = HidKeyMap.forChar(c)
            ?: return SendResult.NotSupported("Some characters cannot be typed over Bluetooth.")
        return sendCombo(action.modifier, action.usage)
    }

    /** Presses and holds a mouse button without releasing. */
    override fun mouseDown(buttonMask: Int) {
        if (!withMouse) return
        if (!linked) return
        report(3, HidKeyMap.mouseReport(buttonMask, 0, 0, 0))
    }

    /** Releases all mouse buttons. */
    override fun mouseUp() {
        if (!withMouse) return
        if (!linked) return
        report(3, HidKeyMap.mouseReport(0, 0, 0, 0))
    }

    /** Moves the cursor while holding the given mouse buttons (drag). */
    override fun mouseDrag(buttonMask: Int, dx: Int, dy: Int) {
        if (!withMouse) return
        if (!linked) return
        report(3, HidKeyMap.mouseReport(buttonMask, dx, dy, 0))
    }

    override fun sendKey(key: RemoteKey): SendResult {
        notConnected()?.let { return it }
        val action = HidKeyMap.forKey(key)
            ?: return SendResult.NotSupported("Bluetooth cannot send ${key.name.lowercase().replaceFirstChar { it.uppercase() }}.")
        tap(action)
        return SendResult.Ok
    }

    override fun sendShortcut(shortcut: TvShortcut): SendResult {
        notConnected()?.let { return it }
        val action = HidKeyMap.forShortcut(shortcut)
            ?: return SendResult.NotSupported(
                "Bluetooth HID mode cannot send ${shortcut.label}. Use Wi-Fi mode or open TV Settings instead."
            )
        tap(action)
        return SendResult.Ok
    }

    override fun sendText(text: String): SendResult {
        notConnected()?.let { return it }
        var skipped = false
        text.forEach { c ->
            val a = HidKeyMap.forChar(c)
            if (a == null) skipped = true else tap(a)
        }
        return if (skipped) SendResult.NotSupported("Some characters cannot be typed over Bluetooth.") else SendResult.Ok
    }

    override fun moveCursor(dx: Int, dy: Int): SendResult {
        if (!withMouse) {
            return SendResult.NotSupported(
                "The Bluetooth mouse is off. Turn it on in Settings and connect again. The arrows mode still works."
            )
        }
        notConnected()?.let { return it }
        report(3, HidKeyMap.mouseReport(0, dx, dy, 0))
        return SendResult.Ok
    }

    override fun mouseClick(buttonMask: Int): SendResult {
        if (!withMouse) {
            return SendResult.NotSupported("The Bluetooth mouse is off. Turn it on in Settings and connect again.")
        }
        notConnected()?.let { return it }
        report(3, HidKeyMap.mouseReport(buttonMask, 0, 0, 0))
        report(3, HidKeyMap.mouseReport(0, 0, 0, 0))
        return SendResult.Ok
    }

    override fun mouseScroll(delta: Int): SendResult {
        if (!withMouse) {
            return SendResult.NotSupported("The Bluetooth mouse is off. Turn it on in Settings and connect again.")
        }
        notConnected()?.let { return it }
        if (delta == 0) return SendResult.Ok
        report(3, HidKeyMap.mouseReport(0, 0, 0, delta))
        return SendResult.Ok
    }

    override fun sendPcKey(key: PcKey): SendResult {
        notConnected()?.let { return it }
        tap(HidKeyMap.forPcKey(key))
        return SendResult.Ok
    }

    override fun launchApp(target: String) =
        SendResult.NotSupported("Bluetooth mode cannot launch apps. Use Wi-Fi mode for that.")

    override fun listApps() =
        SendResult.NotSupported("Bluetooth mode cannot list apps. Use Wi-Fi mode for that.")

    override fun close() {
        closed = true
        main.removeCallbacksAndMessages(null)
        linked = false
        hid?.let {
            try { it.unregisterApp() } catch (e: Exception) { }
            adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it)
        }
        hid = null
    }
}
