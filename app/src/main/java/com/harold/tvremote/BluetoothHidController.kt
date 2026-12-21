package com.harold.tvremote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    /** Runtime permissions required for scanning/discovering nearby classic Bluetooth devices. */
    fun missingScanPermissions(ctx: Context): List<String> {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return required.filter {
            ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
        }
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
        if (problem(ctx) != null) {
            emptyList()
        } else {
            try {
                adapter(ctx)?.bondedDevices.orEmpty().sortedBy {
                    try { it.name ?: it.address } catch (_: SecurityException) { it.address }
                }
            } catch (_: SecurityException) {
                emptyList()
            }
        }
}

object BluetoothDiscoveryLogic {
    fun normalizeMac(address: String): String = address.trim().uppercase()

    /**
     * Deduplicates discovered Bluetooth devices by normalized uppercase MAC address,
     * preserves non-blank names / latest RSSI, and excludes any already-bonded device.
     */
    fun mergeAndFilterAvailable(
        discovered: List<BluetoothDiscoveredDevice>,
        bondedAddresses: Set<String>
    ): List<BluetoothDiscoveredDevice> {
        val normalizedBonded = bondedAddresses.map(::normalizeMac).filter { it.isNotEmpty() }.toSet()
        val dedup = linkedMapOf<String, BluetoothDiscoveredDevice>()
        discovered.forEach { dev ->
            val mac = normalizeMac(dev.address)
            if (mac.isEmpty() || mac in normalizedBonded || dev.bonded) return@forEach
            val cleanName = dev.name.trim()
            val prev = dedup[mac]
            if (prev == null) {
                dedup[mac] = dev.copy(
                    name = cleanName.ifEmpty { mac },
                    address = mac,
                    bonded = false
                )
            } else {
                val mergedName = when {
                    cleanName.isNotEmpty() && !cleanName.equals(mac, ignoreCase = true) -> cleanName
                    prev.name.isNotBlank() -> prev.name
                    else -> mac
                }
                val mergedRssi = dev.rssi ?: prev.rssi
                dedup[mac] = prev.copy(
                    name = mergedName,
                    address = mac,
                    rssi = mergedRssi,
                    bonded = false
                )
            }
        }
        return dedup.values.sortedWith(
            compareByDescending<BluetoothDiscoveredDevice> { !it.name.equals(it.address, ignoreCase = true) }
                .thenByDescending { it.rssi ?: Int.MIN_VALUE }
                .thenBy { it.name.lowercase() }
                .thenBy { it.address }
        )
    }
}

/**
 * Self-contained classic Bluetooth discovery + bonding controller usable by both
 * [RadarScannerView] and [BluetoothSection].
 */
@SuppressLint("MissingPermission")
class BluetoothDiscoveryController(context: Context) {
    private val appContext: Context = context.applicationContext ?: context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? = BluetoothSupport.adapter(appContext)
    private val discoveredRaw = linkedMapOf<String, BluetoothDiscoveredDevice>()

    private val _state = MutableStateFlow(
        BluetoothScanState(
            scanning = false,
            pairedDevices = readPairedDevices(),
            availableDevices = emptyList(),
            statusMessage = "",
            btEnabled = isAdapterEnabled()
        )
    )
    val state: StateFlow<BluetoothScanState> = _state.asStateFlow()

    var onDeviceBonded: ((String) -> Unit)? = null

    private var receiverRegistered = false
    private var pendingDiscoveryAfterEnable = false
    private var pendingBondAddress: String? = null
    private var disposed = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (disposed || intent == null) return
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device = intent.btDeviceExtra() ?: return
                    val mac = BluetoothDiscoveryLogic.normalizeMac(device.address ?: return)
                    if (mac.isEmpty()) return
                    val name = safeDeviceName(device).ifBlank { mac }
                    val rssiShort = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                    val rssi = if (rssiShort != Short.MIN_VALUE) rssiShort.toInt() else null
                    val bonded = isDeviceBonded(device)
                    if (!bonded) {
                        val prev = discoveredRaw[mac]
                        val resolvedName = if (name != mac) name else prev?.name?.ifBlank { mac } ?: mac
                        discoveredRaw[mac] = BluetoothDiscoveredDevice(
                            name = resolvedName,
                            address = mac,
                            rssi = rssi ?: prev?.rssi,
                            bonded = false
                        )
                    }
                    publishState(statusMessage = "Found ${discoveredRaw.size} nearby Bluetooth device(s)")
                }

                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    val count = _state.value.availableDevices.size
                    publishState(
                        scanning = false,
                        statusMessage = if (count == 0) {
                            "Bluetooth scan finished — no new devices found."
                        } else {
                            "Bluetooth scan finished ($count available)."
                        }
                    )
                }

                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    val enabled = btState == BluetoothAdapter.STATE_ON
                    if (enabled && pendingDiscoveryAfterEnable) {
                        pendingDiscoveryAfterEnable = false
                        startDiscoveryInternal()
                    } else if (btState == BluetoothAdapter.STATE_OFF) {
                        pendingDiscoveryAfterEnable = false
                        discoveredRaw.clear()
                        publishState(
                            scanning = false,
                            btEnabled = false,
                            statusMessage = "Bluetooth is off."
                        )
                    } else {
                        publishState(btEnabled = enabled)
                    }
                }

                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = intent.btDeviceExtra() ?: return
                    val mac = BluetoothDiscoveryLogic.normalizeMac(device.address ?: return)
                    val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    val prevBondState = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)
                    val label = safeDeviceName(device).ifBlank { mac }
                    when (bondState) {
                        BluetoothDevice.BOND_BONDING -> {
                            publishState(statusMessage = "Pairing with $label...")
                        }
                        BluetoothDevice.BOND_BONDED -> {
                            discoveredRaw.remove(mac)
                            val wasTarget = pendingBondAddress == mac
                            if (wasTarget) pendingBondAddress = null
                            publishState(statusMessage = "Paired with $label.")
                            if (wasTarget) {
                                onDeviceBonded?.invoke(device.address)
                            }
                        }
                        BluetoothDevice.BOND_NONE -> {
                            val wasTarget = pendingBondAddress == mac
                            if (wasTarget) pendingBondAddress = null
                            val msg = if (prevBondState == BluetoothDevice.BOND_BONDING) {
                                "Bluetooth pairing did not complete for $label."
                            } else {
                                _state.value.statusMessage
                            }
                            publishState(statusMessage = msg)
                        }
                    }
                }
            }
        }
    }

    init {
        registerReceiverIfNeeded()
    }

    fun planScan(): BtScanStep = BluetoothEnableFlow.planScan(
        btPresent = adapter != null,
        missingPerms = BluetoothSupport.missingScanPermissions(appContext),
        btEnabled = isAdapterEnabled()
    )

    fun refresh() {
        if (disposed) return
        publishState(btEnabled = isAdapterEnabled())
    }

    fun startDiscoveryAfterEnable() {
        if (disposed) return
        registerReceiverIfNeeded()
        val a = adapter
        if (a == null) {
            publishState(scanning = false, btEnabled = false, statusMessage = "This phone has no Bluetooth.")
            return
        }
        if (isAdapterEnabled()) {
            pendingDiscoveryAfterEnable = false
            startDiscoveryInternal()
            return
        }
        pendingDiscoveryAfterEnable = true
        publishState(
            scanning = false,
            btEnabled = false,
            statusMessage = "Waiting for Bluetooth to finish turning on..."
        )
        // Poll briefly in case STATE_ON fired between ActivityResult and receiver delivery.
        scheduleEnableCheck(attempt = 0)
    }

    private fun scheduleEnableCheck(attempt: Int) {
        if (disposed || !pendingDiscoveryAfterEnable || attempt >= 12) return
        mainHandler.postDelayed({
            if (disposed || !pendingDiscoveryAfterEnable) return@postDelayed
            if (isAdapterEnabled()) {
                pendingDiscoveryAfterEnable = false
                startDiscoveryInternal()
            } else {
                scheduleEnableCheck(attempt + 1)
            }
        }, 350L)
    }

    private fun startDiscoveryInternal() {
        if (disposed) return
        val step = planScan()
        if (step != BtScanStep.READY_TO_SCAN) {
            publishState(
                scanning = false,
                statusMessage = when (step) {
                    BtScanStep.UNSUPPORTED_NO_ADAPTER -> "This phone has no Bluetooth."
                    BtScanStep.REQUEST_PERMISSIONS -> "Allow Bluetooth scan permission first."
                    BtScanStep.REQUEST_ENABLE_BT -> "Turn Bluetooth on first."
                    BtScanStep.READY_TO_SCAN -> ""
                }
            )
            return
        }
        val a = adapter ?: return
        safeCancelDiscovery(a)
        discoveredRaw.clear()
        val started = try {
            a.startDiscovery()
        } catch (_: SecurityException) {
            publishState(scanning = false, statusMessage = "Missing Bluetooth scan permission.")
            return
        }
        if (started) {
            publishState(
                scanning = true,
                btEnabled = true,
                statusMessage = "Scanning for Bluetooth devices..."
            )
        } else {
            publishState(
                scanning = false,
                btEnabled = true,
                statusMessage = "Could not start Bluetooth discovery."
            )
        }
    }

    fun stopDiscovery() {
        pendingDiscoveryAfterEnable = false
        adapter?.let(::safeCancelDiscovery)
        if (!disposed) {
            publishState(scanning = false)
        }
    }

    fun prepareForConnect() {
        pendingDiscoveryAfterEnable = false
        adapter?.let(::safeCancelDiscovery)
        if (!disposed && _state.value.scanning) {
            publishState(scanning = false)
        }
    }

    fun pairDevice(address: String) {
        if (disposed) return
        val a = adapter ?: return
        val mac = BluetoothDiscoveryLogic.normalizeMac(address)
        if (mac.isEmpty()) return
        safeCancelDiscovery(a)
        try {
            val device = a.getRemoteDevice(mac)
            val label = safeDeviceName(device).ifBlank { mac }
            if (isDeviceBonded(device)) {
                pendingBondAddress = null
                publishState(scanning = false, statusMessage = "Already paired with $label.")
                onDeviceBonded?.invoke(device.address)
                return
            }
            pendingBondAddress = mac
            val started = device.createBond()
            publishState(
                scanning = false,
                statusMessage = if (started) "Pairing with $label..." else "Could not start pairing with $label."
            )
            if (!started) pendingBondAddress = null
        } catch (_: SecurityException) {
            pendingBondAddress = null
            publishState(scanning = false, statusMessage = "Missing Bluetooth connect permission.")
        } catch (_: IllegalArgumentException) {
            pendingBondAddress = null
            publishState(scanning = false, statusMessage = "Invalid Bluetooth address: $mac")
        }
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        pendingDiscoveryAfterEnable = false
        pendingBondAddress = null
        mainHandler.removeCallbacksAndMessages(null)
        adapter?.let(::safeCancelDiscovery)
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(receiver)
            } catch (_: RuntimeException) {
            }
            receiverRegistered = false
        }
    }

    private fun registerReceiverIfNeeded() {
        if (receiverRegistered || disposed) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        try {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
        } catch (_: RuntimeException) {
            receiverRegistered = false
        }
    }

    private fun publishState(
        scanning: Boolean = _state.value.scanning,
        btEnabled: Boolean = isAdapterEnabled(),
        statusMessage: String = _state.value.statusMessage
    ) {
        val paired = readPairedDevices()
        val bondedMacs = paired.map { BluetoothDiscoveryLogic.normalizeMac(it.address) }.toSet()
        val available = BluetoothDiscoveryLogic.mergeAndFilterAvailable(
            discovered = discoveredRaw.values.toList(),
            bondedAddresses = bondedMacs
        )
        _state.value = BluetoothScanState(
            scanning = scanning,
            pairedDevices = paired,
            availableDevices = available,
            statusMessage = statusMessage,
            btEnabled = btEnabled
        )
    }

    private fun readPairedDevices(): List<BluetoothDiscoveredDevice> {
        val a = adapter ?: return emptyList()
        if (!isAdapterEnabled()) return emptyList()
        return try {
            a.bondedDevices.orEmpty()
                .map { d ->
                    val mac = BluetoothDiscoveryLogic.normalizeMac(d.address.orEmpty())
                    val name = safeDeviceName(d).ifBlank { mac }
                    BluetoothDiscoveredDevice(
                        name = name,
                        address = mac,
                        rssi = null,
                        bonded = true
                    )
                }
                .filter { it.address.isNotEmpty() }
                .sortedBy { it.name.lowercase() }
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    private fun isAdapterEnabled(): Boolean = try {
        adapter?.isEnabled == true
    } catch (_: SecurityException) {
        false
    }

    private fun safeDeviceName(device: BluetoothDevice): String = try {
        device.name?.trim().orEmpty()
    } catch (_: SecurityException) {
        ""
    }

    private fun isDeviceBonded(device: BluetoothDevice): Boolean = try {
        device.bondState == BluetoothDevice.BOND_BONDED
    } catch (_: SecurityException) {
        false
    }

    private fun safeCancelDiscovery(adapter: BluetoothAdapter) {
        try {
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
        } catch (_: SecurityException) {
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.btDeviceExtra(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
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
    @Volatile private var registeredOk = false

    private fun postStatus(msg: String) {
        main.post { if (!closed) onStatus?.invoke(msg) }
    }

    /** Step-by-step progress shown as the notice, so a stuck "Connecting..." says where it stopped. */
    private fun step(msg: String) {
        main.post { if (!closed) onNotice?.invoke("Bluetooth HID: $msg") }
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            if (closed) return
            if (registered) registeredOk = true
            step(if (registered) "app registered" else "app NOT registered (another app may hold the HID profile)")
            if (registered) {
                if (address.isBlank()) {
                    postStatus("HID ready — pair from your laptop now")
                } else {
                    main.post { tryLink(0) }
                }
            } else if (!linked) {
                postStatus("Disconnected")
            }
        }

        override fun onConnectionStateChanged(d: BluetoothDevice, state: Int) {
            step("link state $state with ${d.address}")
            if (address.isNotBlank() && !d.address.equals(address, ignoreCase = true)) return
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    device = d
                    linked = true
                    postStatus("Paired")
                }
                BluetoothProfile.STATE_CONNECTING -> postStatus("Connecting...")
                BluetoothProfile.STATE_DISCONNECTED -> {
                    linked = false
                    if (!closed) postStatus("Disconnected")
                }
            }
        }

        override fun onGetReport(d: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            val size = when (id.toInt()) {
                1 -> 8
                2 -> 2
                3 -> 4
                else -> bufferSize.coerceIn(1, 8)
            }
            try {
                hid?.replyReport(d, type, id, ByteArray(size))
            } catch (_: RuntimeException) {
            }
        }

        override fun onSetReport(d: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            try {
                hid?.reportError(d, BluetoothHidDevice.ERROR_RSP_SUCCESS)
            } catch (_: RuntimeException) {
            }
        }

        override fun onSetProtocol(d: BluetoothDevice, protocol: Byte) {
            try {
                hid?.reportError(d, BluetoothHidDevice.ERROR_RSP_SUCCESS)
            } catch (_: RuntimeException) {
            }
        }
    }

    /** Already linked? Mark it. Otherwise ask to connect and retry: the first attempt often fails silently. */
    private fun tryLink(attempt: Int) {
        val h = hid
        val d = device
        if (closed || linked || h == null || d == null) return
        if (h.getConnectionState(d) == BluetoothProfile.STATE_CONNECTED) {
            linked = true
            postStatus("Paired")
            return
        }
        if (attempt >= 5) {
            postStatus(
                "Failed: host did not accept Bluetooth HID. " +
                    "On Windows/Mac: remove this phone in Bluetooth settings, tap 'Make phone discoverable' here, then pair again. " +
                    "On Android: enable 'Input device' for this phone in Bluetooth settings."
            )
            return
        }
        if (attempt > 0) h.disconnect(d)
        val asked = h.connect(d)
        step("asked laptop to connect, try ${attempt + 1}/5 (accepted=$asked)")
        main.postDelayed({ tryLink(attempt + 1) }, 4000)
    }

    private fun registerHidApp(h: BluetoothHidDevice, retriesLeft: Int) {
        if (closed) return
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "TV Remote", "Phone as TV remote", "TvRemote",
            BluetoothHidDevice.SUBCLASS1_COMBO, HidKeyMap.descriptor(withMouse)
        )
        val ok = h.registerApp(sdp, null, null, executor, callback)
        step("registerApp returned $ok (retries left $retriesLeft)")
        if (ok) {
            // Some phones accept the call but never answer.
            main.postDelayed({
                if (!closed && !registeredOk) postStatus(
                    "Failed: Android never confirmed the Bluetooth keyboard. Turn Bluetooth off and on, close other Bluetooth keyboard apps, then connect again."
                )
            }, 8000)
            return
        }
        if (retriesLeft > 0) {
            try { h.unregisterApp() } catch (_: Exception) {}
            main.postDelayed({ registerHidApp(h, retriesLeft - 1) }, 1000)
        } else {
            postStatus(BluetoothSupport.UNSUPPORTED)
        }
    }

    private val proxyListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            val h = proxy as BluetoothHidDevice
            hid = h
            step("HID service ready, registering")
            registerHidApp(h, retriesLeft = 3)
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
            postStatus("Failed: this phone has no Bluetooth.")
            return
        }
        device = if (address.isNotBlank()) a.getRemoteDevice(address) else null
        postStatus(if (address.isNotBlank()) "Connecting..." else "Preparing Bluetooth HID...")
        if (!a.getProfileProxy(ctx, proxyListener, BluetoothProfile.HID_DEVICE)) {
            postStatus(BluetoothSupport.UNSUPPORTED)
            return
        }
        // Phones that block the HID device profile often never answer at all.
        main.postDelayed({ if (hid == null && !closed) postStatus(BluetoothSupport.UNSUPPORTED) }, 6000)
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
        notConnected()?.let { return it }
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
        tap(HidKeyMap.forPcKeyAction(key))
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
