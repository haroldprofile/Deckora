package com.harold.tvremote

import android.Manifest
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.roundToInt

enum class PcToolsSubTab(val label: String) {
    HUB_QR("Hub & QR"),
    MEDIA_HTPC("Media & HTPC"),
    PRESENTER("Presenter"),
    APPS_POWER("Apps & Power")
}

data class SelectedTransferFile(
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String = "application/octet-stream",
    val stagedId: String = "",
    val cachedFile: File? = null
)

object ArtworkDecodeHelper {
    const val MAX_DECODED_BYTES = 96 * 1024

    fun decodeBase64WithinLimit(
        rawBase64: String,
        maxBytes: Int = MAX_DECODED_BYTES
    ): ByteArray? {
        val clean = rawBase64.trim()
        if (clean.isEmpty()) return null
        val estimatedMaxChars = ((maxBytes + 2) / 3) * 4 + 16
        if (clean.length > estimatedMaxChars) return null
        return try {
            val decoded = Base64.getDecoder().decode(clean)
            if (decoded.isEmpty() || decoded.size > maxBytes) null else decoded
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

class RemoteViewModel(application: Application) : AndroidViewModel(application) {

    private val ctx: Application = application
    private val mainHandler = Handler(Looper.getMainLooper())
    private val store = AppStore(application)
    private val irDbInit = IrDatabase.init(application)
    private var client: TvController? = null

    var ip by mutableStateOf(store.ip)
        private set
    var status by mutableStateOf("Not connected")
        private set
    val apps = mutableStateListOf<TvApp>()
    var tvApps by mutableStateOf<List<TvApp>>(emptyList())
        private set
    var tvAppsMessage by mutableStateOf("")
        private set
    var updateInfo by mutableStateOf<UpdateInfo?>(null)
        private set
    var updateText by mutableStateOf("")
        private set
    var busy by mutableStateOf(false)
        private set
    var showUpdateModal by mutableStateOf(false)
        private set
    var updatingApp by mutableStateOf(false)
        private set
    var fullScreenMode by mutableStateOf(FullScreenMode.NONE)
        private set
    var brand by mutableStateOf(store.brand)
        private set
    var showPairing by mutableStateOf(false)
        private set
    var connectionMode by mutableStateOf(store.connectionMode)
        private set
    val bluetoothMode: Boolean
        get() = connectionMode == ConnectionMode.BLUETOOTH
    val supportsPcInput: Boolean
        get() = supportsPcInputForMode(connectionMode)
    var themeMode by mutableStateOf(store.themeMode)
        private set
    var btAddress by mutableStateOf(store.btAddress)
        private set
    var btMouse by mutableStateOf(store.btMouse)
        private set
    var wifiInputHost by mutableStateOf(store.wifiInputHost)
        private set
    var wifiInputPort by mutableStateOf(store.wifiInputPort)
        private set
    var wifiInputTransport by mutableStateOf(store.wifiInputTransport)
        private set
    var wifiInputTarget by mutableStateOf(store.wifiInputTarget)
        private set
    var wifiInputPin by mutableStateOf(store.wifiInputPin)
        private set
    private val _wifiInputRemoteEndpoint = MutableStateFlow(store.wifiInputRemoteEndpoint)
    val wifiInputRemoteEndpoint: StateFlow<String> = _wifiInputRemoteEndpoint.asStateFlow()

    private val _autoReconnectOnUnlock = MutableStateFlow(store.autoReconnectOnUnlock)
    val autoReconnectOnUnlock: StateFlow<Boolean> = _autoReconnectOnUnlock.asStateFlow()

    private val _pcToolsSubTab = MutableStateFlow(PcToolsSubTab.HUB_QR)
    val pcToolsSubTab: StateFlow<PcToolsSubTab> = _pcToolsSubTab.asStateFlow()

    private val _selectedDeckoraTool = MutableStateFlow<DeckoraTool?>(null)
    val selectedDeckoraTool: StateFlow<DeckoraTool?> = _selectedDeckoraTool.asStateFlow()

    var activeApplianceOption by mutableStateOf(
        store.lastApplianceOption ?: inferInitialApplianceOption(
            store.connectionMode,
            store.irCategory,
            store.wifiInputTarget
        )
    )
        private set

    // ---- R4 Interactive Copy/Paste & Screenshot Sync ----
    private var _clipboardTargetMode by mutableStateOf(ClipboardTargetMode.PHONE_TO_PC)
    val clipboardTargetMode: ClipboardTargetMode
        get() = _clipboardTargetMode
    var clipboardTextDraft by mutableStateOf("")
        private set
    var clipboardSyncing by mutableStateOf(false)
        private set
    var clipboardStatusMessage by mutableStateOf("")
        private set
    var clipboardHistory by mutableStateOf(store.loadClipboardHistory())
    var autoClipboardSync by mutableStateOf(store.loadAutoClipboardSync())
    private val clipboardAutoSyncGuard = ClipboardAutoSyncGuard()
    private val primaryClipChangedListener = android.content.ClipboardManager.OnPrimaryClipChangedListener {
        if (autoClipboardSync) {
            syncPhoneClipboardIfChanged()
        }
    }
    private var clipListenerRegistered = false
        private set
    private var _screenshotSourceMode by mutableStateOf("Both")
    val screenshotSourceMode: String
        get() = _screenshotSourceMode
    var phoneScreenshotBytes by mutableStateOf<ByteArray?>(null)
        private set
    var phoneScreenshotMime by mutableStateOf("image/png")
        private set
    var phoneScreenshotBitmap by mutableStateOf<Bitmap?>(null)
        private set
    var laptopScreenshotBytes by mutableStateOf<ByteArray?>(null)
        private set
    var laptopScreenshotMime by mutableStateOf("image/png")
        private set
    var laptopScreenshotBitmap by mutableStateOf<Bitmap?>(null)
        private set
    val webHubClipboardUrl: String
        get() = PcToolsState.clipboardUrl()

    // ---- R4 Fast File Transfer ----
    var preferredFileTransport by mutableStateOf(store.preferredFileTransport)
        private set
    var transportSnapshot by mutableStateOf(LocalTransportSnapshot())
        private set
    val availableTransports: List<FileTransportType>
        get() = FileTransferTransportSelector.selectOrderedTransports(
            transportSnapshot,
            preferredFileTransport
        )
    private var _selectedTransferFiles by mutableStateOf<List<SelectedTransferFile>>(emptyList())
    val selectedTransferFiles: List<SelectedTransferFile>
        get() = _selectedTransferFiles
    var stagedSharedFiles by mutableStateOf(WebHubFileRegistry.listFiles())
        private set
    var fileTransferInProgress by mutableStateOf(false)
        private set
    var fileTransferProgress by mutableStateOf<Float?>(null)
        private set
    var fileTransferSpeedLabel by mutableStateOf("")
        private set
    var fileTransferActiveTransport by mutableStateOf<FileTransportType?>(null)
        private set
    var fileTransferFallbackNotice by mutableStateOf("")
        private set
    var fileTransferDetail by mutableStateOf("")
        private set
    var fileTransferTargetHost by mutableStateOf("")
        private set
    var fileTransferTargetBtAddress by mutableStateOf(store.btAddress)
        private set
    val webHubFilesUrl: String
        get() = PcToolsState.filesUrl()

    @Volatile
    private var activeFileTransferCancel: AtomicBoolean? = null
    private var clipboardStoreUnsubscribe: (() -> Unit)? = null
    private var fileRegistryUnsubscribe: (() -> Unit)? = null

    // ---- R5 Settings Invite & Share ----
    var isOnlineForInvite by mutableStateOf(NetworkConnectivityChecker.isInternetAvailable(application))
        private set
    var preparingOfflineApk by mutableStateOf(false)
        private set
    var inviteShareStatus by mutableStateOf("")
        private set

    private val _nowPlaying = MutableStateFlow(NowPlayingState())
    val nowPlaying: StateFlow<NowPlayingState> = _nowPlaying.asStateFlow()

    private val _nowPlayingArtworkBitmap = MutableStateFlow<Bitmap?>(null)
    val nowPlayingArtworkBitmap: StateFlow<Bitmap?> = _nowPlayingArtworkBitmap.asStateFlow()

    private val _volumeState = MutableStateFlow(VolumeState())
    val volumeState: StateFlow<VolumeState> = _volumeState.asStateFlow()

    private val _slideInfo = MutableStateFlow(SlideInfoState())
    val slideInfo: StateFlow<SlideInfoState> = _slideInfo.asStateFlow()

    private val _pcApps = MutableStateFlow<List<PcAppEntry>>(emptyList())
    val pcApps: StateFlow<List<PcAppEntry>> = _pcApps.asStateFlow()

    private val _spotlightState = MutableStateFlow(SpotlightState())
    val spotlightState: StateFlow<SpotlightState> = _spotlightState.asStateFlow()

    private val _commandResult = MutableStateFlow<WifiInputMessage.CommandResultMsg?>(null)
    val commandResult: StateFlow<WifiInputMessage.CommandResultMsg?> = _commandResult.asStateFlow()

    private val _selectedMediaProfile = MutableStateFlow(store.selectedMediaProfile)
    val selectedMediaProfile: StateFlow<MediaPlayerProfile> = _selectedMediaProfile.asStateFlow()

    private val _customPcShortcuts = MutableStateFlow(store.loadCustomPcShortcuts())
    val customPcShortcuts: StateFlow<List<CustomPcShortcut>> = _customPcShortcuts.asStateFlow()

    private val _presenterNotes = MutableStateFlow(store.presenterNotes)
    val presenterNotes: StateFlow<String> = _presenterNotes.asStateFlow()

    private val _presenterTargetMinutes = MutableStateFlow(store.presenterTargetMinutes)
    val presenterTargetMinutes: StateFlow<Int> = _presenterTargetMinutes.asStateFlow()

    private val artworkLock = Any()
    private val artworkCache = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > 6
    }

    @Volatile
    private var userDisconnected = false

    @Volatile
    private var lastAutoReconnectAttemptMs = 0L

    private val userPresentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_USER_PRESENT) {
                onDeviceUnlocked()
            }
        }
    }
    private var userPresentReceiverRegistered = false

    var androidInputReceiverPin by mutableStateOf(store.androidInputReceiverPin)
        private set
    var wifiInputDiscoveredPeers by mutableStateOf<List<DiscoveredPcPeer>>(emptyList())
        private set
    var scanningWifiInputPeers by mutableStateOf(false)
        private set
    var wifiDirectState by mutableStateOf(WifiDirectState())
        private set
    private val wifiDirectManager = WifiDirectManager(application)

    // ---- Phone 2 -> Phone 1 Audio Bridge (R2) ----
    var audioBridgeRole by mutableStateOf(AudioBridgeRole.IDLE)
        private set
    var audioInputSource by mutableStateOf(AudioInputSource.MEDIA_SYSTEM)
        private set
    var audioTransport by mutableStateOf(AudioTransport.WIFI)
        private set
    var audioTargetIp by mutableStateOf("")
        private set
    var audioTargetPort by mutableStateOf(WifiAudioConfig.DEFAULT_PORT)
        private set
    var audioTargetBtAddress by mutableStateOf(store.btAddress)
        private set
    var bluetoothAudioSupport by mutableStateOf(BluetoothAudioSupport.inspect(application))
        private set
    var audioBridgeNotice by mutableStateOf("")
        private set
    val supportsPlaybackCapture: Boolean
        get() = AudioCapturePolicy.supportsPlaybackCapture(Build.VERSION.SDK_INT)
    val playbackCaptureStatus: PlaybackCaptureStatus
        get() = if (!supportsPlaybackCapture) {
            PlaybackCaptureStatus.REQUIRES_ANDROID_10
        } else {
            PcToolsState.playbackCaptureStatus
        }
    /** Currently held HID modifier bitmask (CTRL/SHIFT/ALT/WIN) for latching modifier keys. */
    var activeModifierBits by mutableStateOf(0)
        private set
    /** Mouse cursor sensitivity multiplier applied to move deltas (0.5f - 3.0f). */
    var dpi by mutableStateOf(1.5f)
    /** When true, the left mouse button stays held so dragging across the pad moves/drags content. */
    var dragLock by mutableStateOf(false)
        private set
    /** When true, the entire UI is rotated 180° (upside down). Loaded from and persisted in AppStore. */
    var forceRotate180 by mutableStateOf(store.forceRotate180)
        private set
    /** Flips forceRotate180 and persists the new value to the store. */
    fun toggleForceRotate180() {
        forceRotate180 = !forceRotate180
        store.forceRotate180 = forceRotate180
    }

    /** Packages shown upside down while foreground (see ForceRotateAccessibilityService). */
    private val _forceRotatePackages = mutableStateOf(store.forceRotatePackages)
    val forceRotatePackages: Set<String>
        get() = _forceRotatePackages.value

    // Keep rotation state in sync live (widget taps flip the pref in the background)
    // so the running app applies without a restart.
    private val forceRotatePrefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "force_rotate_180" -> {
                val now = store.forceRotate180
                mainHandler.post {
                    if (forceRotate180 != now) forceRotate180 = now
                }
            }
            "force_rotate_packages" -> {
                val now = store.forceRotatePackages
                mainHandler.post {
                    if (_forceRotatePackages.value != now) _forceRotatePackages.value = now
                }
            }
        }
    }

    init {
        store.addForceRotateListener(forceRotatePrefListener)
    }

    fun updateForceRotatePackages(packages: Set<String>) {
        _forceRotatePackages.value = packages
        store.forceRotatePackages = packages
    }

    fun toggleForceRotatePackage(pkg: String) {
        val next = forceRotatePackages.toMutableSet()
        if (!next.add(pkg)) next.remove(pkg)
        updateForceRotatePackages(next)
    }
    /** True when the Keyboard or Touchpad tab is in full-screen immersive mode. */
    var isFullScreen by mutableStateOf(false)
        private set

    fun toggleFullScreen() {
        isFullScreen = !isFullScreen
    }

    /** True when the Fn function layer is active on the virtual keyboard. */
    var fnLayer by mutableStateOf(false)
        private set
    var pairingError by mutableStateOf("")
        private set

    private val hybridIr = HybridIrTransmitter(application)
    private val irTransmitter: IrTransmitter = hybridIr
    val hasIrHardware: Boolean
        get() = irTransmitter.hasEmitter()
    val hasBuiltInIr: Boolean
        get() = hybridIr.hasBuiltInEmitter()
    var usbIrDiagnostics by mutableStateOf(hybridIr.usb.diagnostics())
        private set
    var usbIrBusy by mutableStateOf(false)
        private set
    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != UsbIrTransmitter.ACTION_USB_IR_PERMISSION) return
            refreshUsbIrStatus()
            if (hybridIr.usb.hasPermission()) {
                connectUsbIrDongle()
            } else {
                notice = "USB permission was denied for the IR dongle."
            }
        }
    }
    private var usbReceiverRegistered = false
    var irCategory by mutableStateOf(store.irCategory)
        private set
    var irProfile by mutableStateOf(resolveIrProfile(store.irCategory, store.irProfileFor(store.irCategory)))
        private set
    var irSetupState by mutableStateOf<IrSetupUiState?>(null)
        private set
    var irBuilderOpen by mutableStateOf(false)
        private set
    var irBuilderInitialRemote by mutableStateOf<CustomIrRemote?>(null)
        private set
    var updateProgress by mutableStateOf<Float?>(null)
        private set
    var acPowerOn by mutableStateOf(false)
        private set
    var acTempC by mutableStateOf(AC_TEMP_DEFAULT)
        private set
    var acMode by mutableStateOf(AcMode.COOL)
        private set
    var acFanSpeed by mutableStateOf(AcFanSpeed.AUTO)
        private set

    var irDongleState by mutableStateOf(IrDongleState())
        private set
    private val _autoRotateOnIrDongle = mutableStateOf(store.autoRotateOnIrDongle)
    val autoRotateOnIrDongle: Boolean
        get() = _autoRotateOnIrDongle.value
    val rotateUi180: Boolean
        get() = shouldRotate180(irDongleState.attached, autoRotateOnIrDongle)

    private val dongleMonitor = AndroidIrDongleMonitor(application) { state ->
        onIrDongleStateChanged(state)
    }

    val customIrRemotes = mutableStateListOf<CustomIrRemote>()
    var selectedCustomIrRemoteId by mutableStateOf(store.selectedCustomIrRemoteId)
        private set
    val selectedCustomIrRemote: CustomIrRemote?
        get() = selectedCustomIrRemoteId?.let { id -> customIrRemotes.firstOrNull { it.id == id } }

    var captureBusy by mutableStateOf(false)
        private set
    var captureStatus by mutableStateOf("")
        private set
    var lastCapturedSignal by mutableStateOf<IrSignal?>(null)
        private set

    private val captureGeneration = AtomicLong(0L)
    private val learningReceiver: IrLearningReceiver =
        AndroidIrLearningReceiver(application) { irDongleState }

    val irLearningSupported: Boolean
        get() = learningReceiver.isLearningSupported()
    val irLearningCapabilityMessage: String
        get() = learningReceiver.capabilityMessage()

    val savedDevices = mutableStateListOf<SavedDevice>()
    var activeSavedDeviceId by mutableStateOf(store.selectedSavedDeviceId)
        private set
    val activeSavedDevice: SavedDevice?
        get() = activeSavedDeviceId?.let { id -> savedDevices.firstOrNull { it.id == id } }

    private val _inAppCardStyle = mutableStateOf(store.inAppCardStyle)
    val inAppCardStyle: WidgetStyle
        get() = _inAppCardStyle.value

    /** Shown when the connected TV cannot do what was asked. Cleared by the next action that works. */
    var notice by mutableStateOf("")
        private set

    val connected: Boolean get() = isStatusConnected(status)

    init {
        apps.addAll(store.loadApps(brand, ip.trim()))
        customIrRemotes.addAll(store.loadCustomIrRemotes())
        if (selectedCustomIrRemoteId != null && customIrRemotes.none { it.id == selectedCustomIrRemoteId }) {
            selectedCustomIrRemoteId = null
            store.selectedCustomIrRemoteId = null
        }
        savedDevices.addAll(store.loadSavedDevices())
        if (activeSavedDeviceId != null && savedDevices.none { it.id == activeSavedDeviceId }) {
            activeSavedDeviceId = null
            store.selectedSavedDeviceId = null
        }
        try {
            ContextCompat.registerReceiver(
                ctx,
                usbPermissionReceiver,
                IntentFilter(UsbIrTransmitter.ACTION_USB_IR_PERMISSION),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            usbReceiverRegistered = true
        } catch (_: RuntimeException) {
            usbReceiverRegistered = false
        }
        try {
            ContextCompat.registerReceiver(
                ctx,
                userPresentReceiver,
                IntentFilter(Intent.ACTION_USER_PRESENT),
                ContextCompat.RECEIVER_EXPORTED
            )
            userPresentReceiverRegistered = true
        } catch (_: RuntimeException) {
            userPresentReceiverRegistered = false
        }
        dongleMonitor.start()
        refreshUsbIrStatus()
        PcToolsState.inputReceiverPin = androidInputReceiverPin
        wifiDirectManager.onStateChanged = { next ->
            mainHandler.post {
                wifiDirectState = next
                refreshFileTransferTransports()
            }
        }
        wifiDirectManager.onTargetIpResolved = { resolvedIp ->
            mainHandler.post {
                if (resolvedIp.isNotBlank()) {
                    updateWifiInputHost(resolvedIp)
                    if (fileTransferTargetHost.isBlank()) {
                        fileTransferTargetHost = resolvedIp
                    }
                    if (audioTransport == AudioTransport.WIFI_DIRECT && audioTargetIp.isBlank()) {
                        audioTargetIp = resolvedIp
                    }
                    if (connectionMode == ConnectionMode.WIFI_INPUT &&
                        wifiInputTransport == WifiInputTransport.WIFI_DIRECT
                    ) {
                        connect()
                    }
                }
            }
        }
        clipboardStoreUnsubscribe = WebHubClipboardStore.addListener { snap ->
            onWebHubClipboardUpdated(snap)
        }
        fileRegistryUnsubscribe = WebHubFileRegistry.addListener { files ->
            mainHandler.post { stagedSharedFiles = files }
        }
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.addPrimaryClipChangedListener(primaryClipChangedListener)
            clipListenerRegistered = true
        } catch (_: Exception) {
        }
        refreshFileTransferTransports()
        refreshInviteConnectivity()
        if (shouldAutoConnect(connectionMode, ip, btAddress, wifiInputHost, _wifiInputRemoteEndpoint.value)) {
            connect()
        }
        checkUpdate(autoInstall = false)
    }

    // ---- connection ----

    fun updateIp(value: String) {
        ip = value
        store.ip = value
        reloadApps()
    }

    private fun reloadApps() {
        apps.clear()
        apps.addAll(store.loadApps(brand, ip.trim()))
        tvApps = emptyList()
        tvAppsMessage = ""
    }

    // ---- network scan ----

    private val scanner = TvScanner(application)
    val found = mutableStateListOf<FoundTv>()
    var scanning by mutableStateOf(false)
        private set
    var scanMessage by mutableStateOf("")
        private set

    fun scan() {
        found.clear()
        scanning = true
        scanMessage = "Looking for ${brand.label} TVs..."
        scanner.start(brand, 8, onFound = { tv ->
            if (found.none { it.host == tv.host }) found.add(tv)
            if (ip.isBlank()) updateIp(tv.host)
        }, onDone = { error ->
            scanning = false
            scanMessage = error
                ?: if (found.isEmpty()) "No ${brand.label} TV found. Check that the phone and TV share the Wi-Fi."
                else "Tap a TV to use its address."
        })
    }

    fun connect() {
        userDisconnected = false
        when (connectionMode) {
            ConnectionMode.BLUETOOTH -> {
                connectBluetooth()
                return
            }
            ConnectionMode.WIFI_INPUT -> {
                connectWifiInput()
                return
            }
            ConnectionMode.IR -> {
                connectIr()
                return
            }
            ConnectionMode.WIFI -> Unit
        }
        notice = ""
        val b = brand
        if (!b.supportsWifi) {
            client?.close()
            client = null
            showPairing = false
            status = "IR mode required"
            notice = irOnlyNotice(b)
            return
        }
        val address = ip.trim()
        if (address.isEmpty()) {
            status = "Enter the TV address in Settings"
            return
        }
        client?.close()
        status = "Connecting..."
        val c = BrandRegistry.controllerFor(b, address, store.tokenFor(b, address))
        if (c == null) {
            client = null
            showPairing = false
            status = "IR mode required"
            notice = irOnlyNotice(b)
            return
        }
        showPairing = false
        c.onStatus = {
            status = it
            if (it == "Paired") {
                showPairing = false
                mainHandler.post { autoSavePairedWifiDevice(b, address) }
            }
        }
        c.onNotice = { notice = it }
        c.onToken = { store.saveToken(b, address, it) }
        (c as? PairingCapable)?.onPairingNeeded = { showPairing = true }
        c.onApps = { list ->
            tvApps = list
            tvAppsMessage = if (list.isEmpty()) "The TV did not return any apps." else ""
        }
        client = c
        c.connect()
    }

    fun selectMode(mode: ConnectionMode) {
        if (mode == connectionMode) return
        disconnect()
        connectionMode = mode
        store.connectionMode = mode
        activeApplianceOption = inferInitialApplianceOption(mode, irCategory, wifiInputTarget)
        notice = ""
        if (mode == ConnectionMode.IR) {
            connect()
        }
    }

    fun selectRemoteAppliance(option: RemoteApplianceOption, preferIrForTv: Boolean = false) {
        val targetCategory = option.irCategory
        val plan = RemoteApplianceSelector.resolveSelection(
            option = option,
            storedProfileIdForCategory = targetCategory?.let { store.irProfileFor(it) },
            currentCustomRemote = selectedCustomIrRemote,
            availableProfiles = targetCategory?.let { IrDatabase.profilesFor(it) }.orEmpty(),
            preferIrForTv = preferIrForTv
        )

        activeApplianceOption = plan.option
        store.lastApplianceOption = plan.option
        if (plan.shouldClearIncompatibleCustomRemote) {
            selectCustomIrRemote(null)
        }
        notice = ""

        when (plan.connectionMode) {
            ConnectionMode.IR -> {
                val category = plan.irCategory ?: ApplianceCategory.TV
                irCategory = category
                store.irCategory = category
                val resolved = resolveIrProfile(category, plan.resolvedProfileId ?: store.irProfileFor(category))
                irProfile = resolved
                store.saveIrProfile(category, resolved.id)
                resetAcState()
                if (connectionMode != ConnectionMode.IR) {
                    disconnect()
                    connectionMode = ConnectionMode.IR
                    store.connectionMode = ConnectionMode.IR
                }
                connect()
            }
            ConnectionMode.WIFI -> {
                if (connectionMode != ConnectionMode.WIFI) {
                    disconnect()
                    connectionMode = ConnectionMode.WIFI
                    store.connectionMode = ConnectionMode.WIFI
                }
                connect()
            }
            ConnectionMode.WIFI_INPUT -> {
                val target = plan.inputTarget ?: WifiInputTarget.PC
                wifiInputTarget = target
                store.wifiInputTarget = target
                if (connectionMode != ConnectionMode.WIFI_INPUT) {
                    disconnect()
                    connectionMode = ConnectionMode.WIFI_INPUT
                    store.connectionMode = ConnectionMode.WIFI_INPUT
                }
                if (wifiInputHost.trim().isNotEmpty() || _wifiInputRemoteEndpoint.value.trim().isNotEmpty()) {
                    connect()
                } else {
                    status = "Enter target IP, remote endpoint, or scan PC QR"
                    notice = "Choose a saved ${target.label} or enter its IP in Devices / Settings."
                }
            }
            ConnectionMode.BLUETOOTH -> {
                if (connectionMode != ConnectionMode.BLUETOOTH) {
                    disconnect()
                    connectionMode = ConnectionMode.BLUETOOTH
                    store.connectionMode = ConnectionMode.BLUETOOTH
                }
                connect()
            }
        }
    }

    fun selectMode(bluetooth: Boolean) =
        selectMode(if (bluetooth) ConnectionMode.BLUETOOTH else ConnectionMode.WIFI)

    fun selectThemeMode(mode: ThemeMode) {
        if (mode == themeMode) return
        themeMode = mode
        store.themeMode = mode
    }

    fun setAutoRotateOnIrDongle(enabled: Boolean) {
        if (enabled == _autoRotateOnIrDongle.value) return
        _autoRotateOnIrDongle.value = enabled
        store.autoRotateOnIrDongle = enabled
    }

    fun onIrDongleStateChanged(state: IrDongleState) {
        irDongleState = state
        refreshUsbIrStatus()
        if (connectionMode == ConnectionMode.IR) {
            connectIr()
        }
    }

    fun refreshUsbIrStatus() {
        usbIrDiagnostics = hybridIr.usb.diagnostics()
    }

    fun connectUsbIrDongle() {
        if (usbIrBusy) return
        usbIrBusy = true
        thread(name = "usb-ir-handshake") {
            val result = hybridIr.usb.testHandshake()
            val diag = hybridIr.usb.diagnostics()
            mainHandler.post {
                usbIrDiagnostics = diag
                usbIrBusy = false
                if (connectionMode == ConnectionMode.IR) {
                    connectIr()
                }
                notice = result
            }
        }
    }

    fun testUsbIrPower() = testIrMatcherAction(IrAction.POWER)

    fun testIrMatcherAction(action: IrAction) {
        thread(name = "usb-ir-test") {
            val controller = (client as? IrBlasterController) ?: IrBlasterController(irTransmitter, irProfile)
            val res = controller.sendAction(action)
            if (res is SendResult.Ok) Haptics.vibrateIrBlast(ctx)
            val diag = hybridIr.usb.diagnostics()
            mainHandler.post {
                usbIrDiagnostics = diag
                notice = when (res) {
                    SendResult.Ok -> "Sent ${irProfile.brand} ${action.label} IR signal."
                    is SendResult.NotSupported -> res.message
                }
            }
        }
    }

    fun stepIrTemplate(delta: Int) {
        val list = IrDatabase.profilesFor(irCategory)
        if (list.isEmpty()) return
        val currentIdx = list.indexOfFirst { it.id == irProfile.id }.coerceAtLeast(0)
        val nextIdx = (currentIdx + delta + list.size) % list.size
        selectIrProfile(list[nextIdx])
    }

    fun openIrSetup(initialCategory: ApplianceCategory? = null) {
        irSetupState = if (initialCategory == null) {
            IrSetupUiState(step = IrSetupStep.CATEGORY, category = irCategory)
        } else {
            IrSetupReducer.selectCategory(IrSetupUiState(), initialCategory)
        }
    }

    fun closeIrSetup() {
        irSetupState = null
    }

    fun selectIrSetupCategory(category: ApplianceCategory) {
        val cur = irSetupState ?: return
        irSetupState = IrSetupReducer.selectCategory(cur, category)
    }

    fun updateIrSetupSearch(query: String) {
        val cur = irSetupState ?: return
        irSetupState = IrSetupReducer.updateBrandSearch(cur, query)
    }

    fun selectIrSetupBrand(brandGroup: String) {
        val cur = irSetupState ?: return
        irSetupState = IrSetupReducer.selectBrand(cur, brandGroup)
    }

    fun stepIrSetupTemplate(delta: Int) {
        val cur = irSetupState ?: return
        irSetupState = IrSetupReducer.stepTemplate(cur, delta)
    }

    fun goBackIrSetup() {
        val cur = irSetupState ?: return
        irSetupState = IrSetupReducer.goBack(cur)
    }

    fun testIrProfileAction(profile: IrProfile, action: IrAction) {
        thread(name = "usb-ir-setup-test") {
            val controller = IrBlasterController(irTransmitter, profile)
            val statefulAcActions = setOf(
                IrAction.POWER,
                IrAction.AC_POWER_TOGGLE,
                IrAction.AC_TEMP_UP,
                IrAction.AC_TEMP_DOWN,
                IrAction.AC_MODE,
                IrAction.AC_FAN
            )
            val res = if (profile.usesStatefulAc && action in statefulAcActions) {
                controller.sendAcState(
                    powerOn = true,
                    tempC = if (action == IrAction.AC_TEMP_UP) 25 else AC_TEMP_DEFAULT,
                    mode = AcMode.COOL,
                    fanSpeed = AcFanSpeed.AUTO
                )
            } else {
                controller.sendAction(action)
            }
            if (res is SendResult.Ok) Haptics.vibrateIrBlast(ctx)
            val diag = hybridIr.usb.diagnostics()
            mainHandler.post {
                usbIrDiagnostics = diag
                notice = when (res) {
                    SendResult.Ok -> "Sent ${profile.brand} ${action.label} IR signal."
                    is SendResult.NotSupported -> res.message
                }
            }
        }
    }

    fun saveMatchedIrTemplate(profile: IrProfile, customName: String? = null): SavedDevice {
        selectIrProfile(profile)
        selectCustomIrRemote(null)
        val remote = IrSetupHelpers.buildCustomIrRemoteForProfile(profile, customName)
        val existingIdx = customIrRemotes.indexOfFirst { it.id == remote.id }
        if (existingIdx >= 0) {
            customIrRemotes[existingIdx] = remote
        } else {
            customIrRemotes.add(remote)
        }
        store.saveCustomIrRemotes(customIrRemotes.toList())
        val saved = saveCustomIrAsDevice(remote, customName)
        activeApplianceOption = RemoteApplianceOption.fromIrCategory(profile.category)
        store.lastApplianceOption = activeApplianceOption
        if (connectionMode != ConnectionMode.IR) {
            disconnect()
            connectionMode = ConnectionMode.IR
            store.connectionMode = ConnectionMode.IR
            connect()
        }
        irSetupState = null
        notice = "Saved ${remote.name} (${profile.description}) to My Devices."
        return saved
    }

    private fun connectIr() {
        client?.close()
        client = null
        showPairing = false
        pairingError = ""
        notice = ""
        val controller = IrBlasterController(irTransmitter, irProfile)
        controller.onStatus = { status = it }
        controller.onNotice = { notice = it }
        client = controller
        controller.connect()
    }

    private fun resetAcState() {
        acPowerOn = false
        acTempC = AC_TEMP_DEFAULT
        acMode = AcMode.COOL
        acFanSpeed = AcFanSpeed.AUTO
    }

    fun selectIrCategory(category: ApplianceCategory) {
        if (category == irCategory) return
        irCategory = category
        store.irCategory = category
        irProfile = resolveIrProfile(category, store.irProfileFor(category))
        resetAcState()
        if (connectionMode == ConnectionMode.IR) {
            activeApplianceOption = RemoteApplianceOption.fromIrCategory(category)
            connect()
        }
    }

    fun selectIrProfile(profile: IrProfile) {
        if (profile.category != irCategory) {
            irCategory = profile.category
            store.irCategory = profile.category
        }
        irProfile = profile
        store.saveIrProfile(irCategory, profile.id)
        resetAcState()
        if (connectionMode == ConnectionMode.IR) {
            activeApplianceOption = RemoteApplianceOption.fromIrCategory(profile.category)
            connect()
        }
    }

    fun switchToIrForBrand(brand: Brand) {
        val targetProfile = tvProfileForBrand(brand)
        irCategory = ApplianceCategory.TV
        store.irCategory = ApplianceCategory.TV
        irProfile = targetProfile
        store.saveIrProfile(ApplianceCategory.TV, targetProfile.id)
        resetAcState()
        if (connectionMode != ConnectionMode.IR) {
            disconnect()
            connectionMode = ConnectionMode.IR
            store.connectionMode = ConnectionMode.IR
        }
        connect()
    }

    fun selectBluetoothDevice(address: String) {
        btAddress = address
        store.btAddress = address
    }

    fun setBluetoothMouse(on: Boolean) {
        btMouse = on
        store.btMouse = on
    }

    /** Registers the HID SDP profile before pairing so Windows/Mac caches this phone as a keyboard/mouse. */
    fun prepareBluetoothHidForPairing() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (BluetoothSupport.problem(ctx) != null) return
        if (client is BluetoothHidController && status == "Paired") return
        client?.close()
        client = null
        val c = BluetoothHidController(ctx, "", btMouse)
        c.onStatus = { status = it }
        c.onNotice = { notice = it }
        client = c
        c.connect()
    }

    private fun connectBluetooth() {
        client?.close()
        client = null
        val problem = BluetoothSupport.problem(ctx)
        if (problem != null) {
            status = problem
            return
        }
        if (btAddress.isBlank()) {
            status = "Choose the TV in the Bluetooth list in Settings"
            return
        }
        status = "Connecting..."
        notice = "Bluetooth mode cannot launch or list apps, and Power or Source may not work."
        val c = BluetoothHidController(ctx, btAddress, btMouse)
        c.onStatus = { status = it }
        c.onNotice = { notice = it }
        client = c
        c.connect()
    }

    // ---- Wi-Fi & Wi-Fi Direct Input (R1) ----

    fun updateWifiInputHost(host: String) {
        wifiInputHost = host
        store.wifiInputHost = host
    }

    fun updateWifiInputPort(port: Int) {
        val safePort = port.coerceIn(1, 65535)
        wifiInputPort = safePort
        store.wifiInputPort = safePort
    }

    fun selectWifiInputTransport(transport: WifiInputTransport) {
        if (transport == wifiInputTransport) return
        wifiInputTransport = transport
        store.wifiInputTransport = transport
    }

    fun selectWifiInputTarget(target: WifiInputTarget) {
        if (target == wifiInputTarget) return
        wifiInputTarget = target
        store.wifiInputTarget = target
        if (connectionMode == ConnectionMode.WIFI_INPUT) {
            activeApplianceOption = if (target == WifiInputTarget.ANDROID) {
                RemoteApplianceOption.ANDROID_DEVICE
            } else {
                RemoteApplianceOption.PC_LAPTOP
            }
        }
    }

    fun updateWifiInputPin(pin: String) {
        wifiInputPin = pin
        store.wifiInputPin = pin
    }

    fun setWifiInputRemoteEndpoint(endpoint: String) {
        val normalized = WifiInputEndpointResolver.normalizeRemoteEndpoint(endpoint)
        _wifiInputRemoteEndpoint.value = normalized
        store.wifiInputRemoteEndpoint = normalized
    }

    fun setAutoReconnectOnUnlock(enabled: Boolean) {
        _autoReconnectOnUnlock.value = enabled
        store.autoReconnectOnUnlock = enabled
    }

    fun setPcToolsSubTab(tab: PcToolsSubTab) {
        _pcToolsSubTab.value = tab
        _selectedDeckoraTool.value = DeckoraTool.fromSubTab(tab)
    }

    fun selectDeckoraTool(tool: DeckoraTool?) {
        _selectedDeckoraTool.value = tool
        if (tool != null) {
            _pcToolsSubTab.value = tool.toSubTab()
        }
    }

    fun applyPairingQrPayload(payload: PcPairingQrPayload) {
        val cleanHost = payload.lanHost.trim()
        val safePort = payload.port.coerceIn(1, 65535)
        val cleanRemote = WifiInputEndpointResolver.normalizeRemoteEndpoint(payload.remoteEndpoint)
        if (cleanHost.isEmpty() && cleanRemote.isEmpty()) return

        wifiInputHost = cleanHost
        store.wifiInputHost = cleanHost
        wifiInputPort = safePort
        store.wifiInputPort = safePort
        wifiInputPin = payload.token.trim()
        store.wifiInputPin = payload.token.trim()
        _wifiInputRemoteEndpoint.value = cleanRemote
        store.wifiInputRemoteEndpoint = cleanRemote
        wifiInputTarget = WifiInputTarget.PC
        store.wifiInputTarget = WifiInputTarget.PC
        wifiInputTransport = WifiInputTransport.LOCAL_WIFI
        store.wifiInputTransport = WifiInputTransport.LOCAL_WIFI

        val deviceId = if (cleanHost.isNotEmpty()) {
            SavedDevice.wifiInputId(cleanHost, false)
        } else {
            SavedDevice.wifiInputRemoteId(cleanRemote)
        }
        val existing = savedDevices.firstOrNull { it.id == deviceId }
        val resolvedName = payload.pcName.trim().ifBlank {
            existing?.name ?: cleanHost.ifBlank { "Remote PC" }
        }
        saveDevice(
            SavedDevice(
                id = deviceId,
                name = resolvedName,
                type = SavedDeviceType.WIFI_INPUT,
                host = cleanHost,
                port = safePort,
                remoteEndpoint = cleanRemote,
                inputTarget = WifiInputTarget.PC,
                lastUsedMs = System.currentTimeMillis()
            )
        )

        connectionMode = ConnectionMode.WIFI_INPUT
        store.connectionMode = ConnectionMode.WIFI_INPUT
        activeApplianceOption = RemoteApplianceOption.PC_LAPTOP
        store.lastApplianceOption = RemoteApplianceOption.PC_LAPTOP
        notice = ""
        connect()
    }

    fun onDeviceUnlocked(nowMs: Long = System.currentTimeMillis()) {
        attemptAutoReconnect(nowMs)
    }

    fun onAppForegrounded(nowMs: Long = System.currentTimeMillis()) {
        attemptAutoReconnect(nowMs)
        if (autoClipboardSync) {
            mainHandler.postDelayed({ syncPhoneClipboardIfChanged() }, 250L)
        }
    }

    private fun attemptAutoReconnect(nowMs: Long) {
        val hasTarget = when (connectionMode) {
            ConnectionMode.WIFI -> brand.supportsWifi && ip.trim().isNotEmpty()
            ConnectionMode.WIFI_INPUT ->
                wifiInputHost.trim().isNotEmpty() || _wifiInputRemoteEndpoint.value.trim().isNotEmpty()
            ConnectionMode.BLUETOOTH -> btAddress.trim().isNotEmpty()
            ConnectionMode.IR -> false
        }
        if (!ReconnectPolicy.shouldReconnectOnUnlock(
                enabled = _autoReconnectOnUnlock.value,
                mode = connectionMode,
                hasTarget = hasTarget,
                currentStatus = status,
                userDisconnected = userDisconnected,
                nowMs = nowMs,
                lastAttemptMs = lastAutoReconnectAttemptMs
            )
        ) {
            return
        }
        lastAutoReconnectAttemptMs = nowMs
        connect()
    }

    // ---- R4-R7 PC Companion Controls ----

    private fun handleNowPlayingUpdate(state: NowPlayingState) {
        val previous = _nowPlaying.value
        val resolvedState = if (state.artworkBase64.isBlank() &&
            state.artworkHash.isNotBlank() &&
            state.artworkHash == previous.artworkHash &&
            previous.artworkBase64.isNotBlank()
        ) {
            state.copy(artworkBase64 = previous.artworkBase64)
        } else {
            state
        }

        mainHandler.post { _nowPlaying.value = resolvedState }

        val hash = resolvedState.artworkHash.trim()
        val statusLower = resolvedState.status.trim().lowercase()
        if (statusLower == "stopped" || (hash.isEmpty() && resolvedState.artworkBase64.isBlank())) {
            mainHandler.post { _nowPlayingArtworkBitmap.value = null }
            return
        }

        val cached = if (hash.isNotEmpty()) {
            synchronized(artworkLock) { artworkCache[hash] }
        } else {
            null
        }
        if (cached != null) {
            mainHandler.post { _nowPlayingArtworkBitmap.value = cached }
            return
        }

        val rawB64 = resolvedState.artworkBase64
        if (rawB64.isBlank()) {
            if (hash != previous.artworkHash) {
                mainHandler.post { _nowPlayingArtworkBitmap.value = null }
            }
            return
        }

        thread(name = "artwork-decode") {
            val bytes = ArtworkDecodeHelper.decodeBase64WithinLimit(rawB64)
            val bmp = if (bytes != null) {
                try {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            if (bmp != null && hash.isNotEmpty()) {
                synchronized(artworkLock) { artworkCache[hash] = bmp }
            }
            mainHandler.post {
                if (_nowPlaying.value.artworkHash.trim() == hash) {
                    _nowPlayingArtworkBitmap.value = bmp
                }
            }
        }
    }

    fun setSelectedMediaProfile(profile: MediaPlayerProfile) {
        _selectedMediaProfile.value = profile
        store.selectedMediaProfile = profile
    }

    fun sendMediaAction(action: String, profile: MediaPlayerProfile = _selectedMediaProfile.value) {
        val wifi = client as? WifiInputController
        if (wifi != null) {
            report(wifi.sendMediaAction(profile, action))
            return
        }
        val bt = client as? BluetoothHidController
        if (bt != null) {
            val mapped = when (action.trim().lowercase()) {
                "play_pause" -> bt.sendKey(RemoteKey.PLAY)
                "mute" -> bt.sendKey(RemoteKey.MUTE)
                "vol_up" -> bt.sendKey(RemoteKey.VOL_UP)
                "vol_down" -> bt.sendKey(RemoteKey.VOL_DOWN)
                "seek_back" -> bt.sendKey(RemoteKey.LEFT)
                "seek_fwd" -> bt.sendKey(RemoteKey.RIGHT)
                else -> SendResult.NotSupported("Connect via Wi-Fi Input for full adaptive media controls.")
            }
            report(mapped)
            return
        }
        notice = "Media remote requires Wi-Fi Input (or Bluetooth) connected to your PC."
    }

    fun requestNowPlaying() {
        val wifi = client as? WifiInputController ?: return
        wifi.requestNowPlaying()
    }

    fun setPcVolume(level: Int? = null, muted: Boolean? = null) {
        val wifi = client as? WifiInputController
        if (wifi == null) {
            if (muted == true || muted == false) {
                key(RemoteKey.MUTE)
            } else {
                notice = "PC Volume slider requires Wi-Fi Input connected to your PC."
            }
            return
        }
        val current = _volumeState.value
        _volumeState.value = current.copy(
            level = level?.coerceIn(0, 100) ?: current.level,
            muted = muted ?: current.muted
        )
        report(wifi.setVolume(level = level, muted = muted))
    }

    fun requestPcVolume() {
        val wifi = client as? WifiInputController ?: return
        wifi.requestVolume()
    }

    fun sendPresentationAction(mode: String, action: String) {
        val wifi = client as? WifiInputController
        if (wifi == null) {
            val pc = client as? PcInputCapable
            if (pc != null) {
                val res = when (action.trim().lowercase()) {
                    "next" -> client?.sendKey(RemoteKey.RIGHT)
                    "prev" -> client?.sendKey(RemoteKey.LEFT)
                    "start" -> pc.sendPcKey(PcKey.F5)
                    "exit" -> pc.sendPcKey(PcKey.ESCAPE)
                    else -> SendResult.NotSupported("Connect via Wi-Fi Input for full presenter controls.")
                }
                report(res)
            } else {
                notice = "Presenter controls require Wi-Fi Input connected to your PC."
            }
            return
        }
        report(wifi.sendPresentationAction(mode, action))
    }

    fun sendSpotlight(
        enabled: Boolean,
        mode: String = _spotlightState.value.mode,
        x: Float? = null,
        y: Float? = null,
        dx: Float? = null,
        dy: Float? = null,
        radius: Int? = null,
        opacity: Float? = null
    ) {
        val prev = _spotlightState.value
        val nextX = when {
            x != null -> x.coerceIn(0f, 1f)
            dx != null -> (prev.x + dx).coerceIn(0f, 1f)
            else -> prev.x
        }
        val nextY = when {
            y != null -> y.coerceIn(0f, 1f)
            dy != null -> (prev.y + dy).coerceIn(0f, 1f)
            else -> prev.y
        }
        val nextRadius = (radius ?: prev.radius).coerceIn(30, 260)
        val nextOpacity = (opacity ?: prev.opacity).coerceIn(0.2f, 0.9f)
        val nextMode = if (mode.equals("laser", ignoreCase = true)) "laser" else "spotlight"
        _spotlightState.value = SpotlightState(
            enabled = enabled,
            mode = nextMode,
            x = nextX,
            y = nextY,
            radius = nextRadius,
            opacity = nextOpacity
        )
        val wifi = client as? WifiInputController
        if (wifi == null) {
            notice = "On-screen spotlight requires Wi-Fi Input connected to your PC."
            return
        }
        report(wifi.sendSpotlight(enabled, nextMode, x, y, dx, dy, radius, opacity))
    }

    fun refreshPcApps() {
        val wifi = client as? WifiInputController
        if (wifi == null) {
            notice = "Remote PC app launcher requires Wi-Fi Input connected to your PC."
            return
        }
        report(wifi.requestPcApps())
    }

    fun launchPcApp(appId: String) {
        val wifi = client as? WifiInputController
        if (wifi == null) {
            notice = "Remote PC app launcher requires Wi-Fi Input connected to your PC."
            return
        }
        report(wifi.launchPcApp(appId))
    }

    fun sendPowerAction(action: String, confirm: Boolean = false) {
        val wifi = client as? WifiInputController
        if (wifi == null) {
            notice = "PC power controls require Wi-Fi Input connected to your PC."
            return
        }
        report(wifi.sendPowerAction(action, confirm))
    }

    fun sendCustomShortcut(shortcut: CustomPcShortcut) {
        val pc = client as? PcInputCapable
        if (pc == null) {
            notice = "Custom shortcuts require Wi-Fi Input or Bluetooth connected to your PC."
            return
        }
        report(pc.sendCombo(shortcut.modifiers, shortcut.usage))
    }

    fun addOrUpdateCustomShortcut(shortcut: CustomPcShortcut) {
        val current = _customPcShortcuts.value.toMutableList()
        val idx = current.indexOfFirst { it.id == shortcut.id }
        if (idx >= 0) {
            current[idx] = shortcut
        } else {
            current.add(shortcut)
        }
        _customPcShortcuts.value = current
        store.saveCustomPcShortcuts(current)
    }

    fun deleteCustomShortcut(id: String) {
        val updated = _customPcShortcuts.value.filterNot { it.id == id }
        _customPcShortcuts.value = updated
        store.saveCustomPcShortcuts(updated)
    }

    fun setPresenterNotes(notes: String) {
        _presenterNotes.value = notes
        store.presenterNotes = notes
    }

    fun setPresenterTargetMinutes(minutes: Int) {
        val clamped = minutes.coerceIn(1, 120)
        _presenterTargetMinutes.value = clamped
        store.presenterTargetMinutes = clamped
    }

    fun updateAndroidInputReceiverPin(pin: String) {
        androidInputReceiverPin = pin
        store.androidInputReceiverPin = pin
        PcToolsState.inputReceiverPin = pin
    }

    fun toggleAndroidInputReceiver(enabled: Boolean) {
        if (enabled) {
            PcWebcamService.startInputReceiver(ctx, androidInputReceiverPin)
        } else {
            PcWebcamService.stopInputReceiver(ctx)
        }
    }

    fun scanWifiInputPeers() {
        if (scanningWifiInputPeers) return
        scanningWifiInputPeers = true
        val localIp = PcToolsState.refreshLocalIp()
        thread(name = "wifi-input-scan") {
            val list = PcDiscoveryResponder.scanPeers(skipLocalIp = localIp)
            mainHandler.post {
                wifiInputDiscoveredPeers = list
                scanningWifiInputPeers = false
            }
        }
    }

    fun wifiDirectMissingPermissions(): List<String> = wifiDirectManager.missingPermissions()

    fun startWifiDirectDiscovery() {
        wifiDirectManager.startDiscovery()
    }

    fun stopWifiDirectDiscovery() {
        wifiDirectManager.stopDiscovery()
    }

    fun createWifiDirectGroup() {
        wifiDirectManager.createGroup()
    }

    fun connectWifiDirectPeer(peer: WifiDirectPeer, isReceiverRole: Boolean = false) {
        wifiDirectManager.connectToPeer(peer, isReceiverRole)
    }

    fun disconnectWifiDirect() {
        wifiDirectManager.disconnect()
    }

    // ---- Phone 2 -> Phone 1 Audio Bridge (R2) ----

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun refreshBluetoothAudioSupport() {
        bluetoothAudioSupport = BluetoothAudioSupport.inspect(ctx)
    }

    fun selectAudioBridgeRole(role: AudioBridgeRole) {
        if (role == audioBridgeRole) return
        if (audioBridgeRole == AudioBridgeRole.SPEAKER_OUTPUT) {
            stopPhone1Speaker()
        } else if (audioBridgeRole == AudioBridgeRole.AUDIO_INPUT) {
            stopPhone2AudioSender()
        }
        audioBridgeRole = role
        audioBridgeNotice = ""
        if (audioTransport == AudioTransport.BLUETOOTH) {
            refreshBluetoothAudioSupport()
        }
    }

    fun selectAudioInputSource(source: AudioInputSource) {
        if (source == audioInputSource) return
        if (PcToolsState.audioSenderRunning) {
            // Release current AudioRecord / MediaProjection cleanly before switching source
            PcWebcamService.stopAudioSender(ctx)
        }
        audioInputSource = source
        PcToolsState.audioInputSource = source
        audioBridgeNotice = when {
            source == AudioInputSource.MEDIA_SYSTEM && !supportsPlaybackCapture ->
                PlaybackCaptureStatus.REQUIRES_ANDROID_10.message
            else -> ""
        }
        if (source == AudioInputSource.MEDIA_SYSTEM && supportsPlaybackCapture) {
            PcToolsState.playbackCaptureStatus = AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = Build.VERSION.SDK_INT,
                hasRecordAudioPermission = hasRecordAudioPermission(),
                hasProjectionToken = false
            )
        }
    }

    fun selectAudioTransport(transport: AudioTransport) {
        if (transport == audioTransport) return
        if (PcToolsState.audioSenderRunning) {
            PcWebcamService.stopAudioSender(ctx)
        }
        if (PcToolsState.speakerRunning || PcToolsState.btSpeakerRunning) {
            stopPhone1Speaker()
        }
        audioTransport = transport
        PcToolsState.audioTransport = transport
        audioBridgeNotice = ""
        if (transport == AudioTransport.WIFI_DIRECT && audioTargetIp.isBlank()) {
            val resolved = WifiDirectLogic.resolveTargetIp(
                groupFormed = wifiDirectState.phase == WifiDirectPhase.CONNECTED,
                isGroupOwner = wifiDirectState.isGroupOwner,
                groupOwnerAddress = wifiDirectState.groupOwnerIp
            )
            if (!resolved.isNullOrBlank()) {
                audioTargetIp = resolved
            }
        } else if (transport == AudioTransport.BLUETOOTH) {
            refreshBluetoothAudioSupport()
        }
    }

    fun updateAudioTargetIp(targetIp: String) {
        audioTargetIp = targetIp
        PcToolsState.audioTargetIp = targetIp.trim()
        if (PcToolsState.audioSenderRunning && audioTransport != AudioTransport.BLUETOOTH) {
            PcWebcamService.updateAudioSenderTarget(ctx, targetIp.trim(), audioTargetPort)
        }
    }

    fun updateAudioTargetPort(port: Int) {
        val safePort = port.coerceIn(1, 65535)
        audioTargetPort = safePort
        if (PcToolsState.audioSenderRunning && audioTransport != AudioTransport.BLUETOOTH) {
            PcWebcamService.updateAudioSenderTarget(ctx, audioTargetIp.trim(), safePort)
        }
    }

    fun updateAudioTargetBtAddress(address: String) {
        audioTargetBtAddress = address
        PcToolsState.audioTargetBtAddress = address.trim()
    }

    fun startPhone1Speaker() {
        audioBridgeRole = AudioBridgeRole.SPEAKER_OUTPUT
        audioBridgeNotice = ""
        if (audioTransport == AudioTransport.BLUETOOTH) {
            refreshBluetoothAudioSupport()
            val err = BluetoothAudioSupport.validateForBridge(ctx)
            if (err != null) {
                audioBridgeNotice = err
                return
            }
            PcWebcamService.stopAudioSender(ctx)
            PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_STOP_SPEAKER)
            PcWebcamService.startBtSpeaker(ctx)
        } else {
            PcWebcamService.stopBtSpeaker(ctx)
            PcWebcamService.stopAudioSender(ctx)
            PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_START_SPEAKER)
        }
    }

    fun stopPhone1Speaker() {
        PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_STOP_SPEAKER)
        PcWebcamService.stopBtSpeaker(ctx)
    }

    fun startPhone2Mic() {
        audioBridgeRole = AudioBridgeRole.AUDIO_INPUT
        audioInputSource = AudioInputSource.MICROPHONE
        if (!hasRecordAudioPermission()) {
            PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.PERMISSION_NEEDED
            audioBridgeNotice = "Allow Microphone (RECORD_AUDIO) permission first."
            return
        }
        val targetIp = audioTargetIp.trim()
        val btAddr = audioTargetBtAddress.trim()
        if (audioTransport == AudioTransport.BLUETOOTH) {
            val err = BluetoothAudioSupport.validateForBridge(ctx, btAddr)
            if (err != null) {
                audioBridgeNotice = err
                return
            }
        } else if (targetIp.isEmpty()) {
            audioBridgeNotice = "Choose or enter Phone 1's IP address first."
            return
        }
        audioBridgeNotice = ""
        PcWebcamService.startMicAudioSender(
            context = ctx,
            targetIp = targetIp,
            targetPort = audioTargetPort,
            transport = audioTransport,
            targetBtAddress = btAddr
        )
    }

    fun startAudioBridgeWithProjection(resultCode: Int, data: Intent) {
        audioBridgeRole = AudioBridgeRole.AUDIO_INPUT
        audioInputSource = AudioInputSource.MEDIA_SYSTEM
        if (!supportsPlaybackCapture) {
            PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.REQUIRES_ANDROID_10
            audioBridgeNotice = PlaybackCaptureStatus.REQUIRES_ANDROID_10.message
            return
        }
        if (!hasRecordAudioPermission()) {
            PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.PERMISSION_DENIED
            audioBridgeNotice = PlaybackCaptureStatus.PERMISSION_DENIED.message
            return
        }
        val targetIp = audioTargetIp.trim()
        val btAddr = audioTargetBtAddress.trim()
        if (audioTransport == AudioTransport.BLUETOOTH) {
            val err = BluetoothAudioSupport.validateForBridge(ctx, btAddr)
            if (err != null) {
                audioBridgeNotice = err
                return
            }
        } else if (targetIp.isEmpty()) {
            audioBridgeNotice = "Choose or enter Phone 1's IP address first."
            return
        }
        audioBridgeNotice = ""
        PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.READY
        PcWebcamService.startPlaybackAudioSender(
            context = ctx,
            resultCode = resultCode,
            data = data,
            targetIp = targetIp,
            targetPort = audioTargetPort,
            transport = audioTransport,
            targetBtAddress = btAddr
        )
    }

    fun stopPhone2AudioSender() {
        PcWebcamService.stopAudioSender(ctx)
    }

    fun onAudioPermissionDenied(forPlaybackCapture: Boolean) {
        if (forPlaybackCapture) {
            PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.PERMISSION_DENIED
            audioBridgeNotice = PlaybackCaptureStatus.PERMISSION_DENIED.message
        } else {
            audioBridgeNotice = "Microphone permission is required to stream audio."
        }
    }

    fun onProjectionConsentDenied() {
        PcToolsState.playbackCaptureStatus = PlaybackCaptureStatus.PERMISSION_DENIED
        audioBridgeNotice = PlaybackCaptureStatus.PERMISSION_DENIED.message
    }

    private fun connectWifiInput() {
        client?.close()
        client = null
        showPairing = false
        pairingError = ""
        notice = ""
        val host = wifiInputHost.trim()
        val remote = _wifiInputRemoteEndpoint.value.trim()
        if (host.isEmpty() && remote.isEmpty()) {
            status = "Enter target IP, remote endpoint, or scan PC QR"
            return
        }
        status = "Connecting..."
        val isP2p = wifiInputTransport == WifiInputTransport.WIFI_DIRECT
        val port = wifiInputPort.coerceIn(1, 65535)
        val c = WifiInputController(
            host = host,
            port = port,
            target = wifiInputTarget,
            pin = wifiInputPin,
            transport = wifiInputTransport,
            remoteEndpoint = remote
        )
        c.activeModifierBits = activeModifierBits
        c.onStatus = { nextStatus ->
            mainHandler.post {
                status = nextStatus
                if (nextStatus == "Paired") {
                    autoSaveWifiInputDevice(host, isP2p, c.connectedHostName, port, remote)
                    if (wifiInputTarget == WifiInputTarget.PC) {
                        c.requestNowPlaying()
                        c.requestVolume()
                        c.requestPcApps()
                    }
                }
            }
        }
        c.onNotice = { msg -> mainHandler.post { notice = msg } }
        c.onNowPlaying = { np -> handleNowPlayingUpdate(np) }
        c.onVolumeState = { vs -> mainHandler.post { _volumeState.value = vs } }
        c.onSlideInfo = { si -> mainHandler.post { _slideInfo.value = si } }
        c.onPcApps = { list -> mainHandler.post { _pcApps.value = list } }
        c.onSpotlightState = { sp -> mainHandler.post { _spotlightState.value = sp } }
        c.onCommandResult = { res -> mainHandler.post { _commandResult.value = res } }
        c.onClipboardData = { data -> handleIncomingClipboardData(data) }
        client = c
        c.connect()
    }

    private fun autoSaveWifiInputDevice(
        host: String,
        isWifiDirect: Boolean,
        remoteName: String,
        port: Int = wifiInputPort,
        remoteEndpoint: String = _wifiInputRemoteEndpoint.value
    ) {
        val cleanHost = host.trim()
        val cleanRemote = remoteEndpoint.trim()
        if (cleanHost.isEmpty() && cleanRemote.isEmpty()) return
        val id = if (cleanHost.isNotEmpty()) {
            SavedDevice.wifiInputId(cleanHost, isWifiDirect)
        } else {
            SavedDevice.wifiInputRemoteId(cleanRemote)
        }
        val existing = savedDevices.firstOrNull { it.id == id }
        val defaultName = remoteName.ifBlank {
            when {
                isWifiDirect -> "Wi-Fi Direct ($cleanHost)"
                cleanHost.isNotEmpty() -> "Wi-Fi Input ($cleanHost)"
                else -> "Remote PC"
            }
        }
        val device = SavedDevice(
            id = id,
            name = existing?.name ?: defaultName,
            type = SavedDeviceType.WIFI_INPUT,
            host = cleanHost,
            port = port.coerceIn(1, 65535),
            remoteEndpoint = cleanRemote,
            inputTarget = wifiInputTarget,
            lastUsedMs = System.currentTimeMillis()
        )
        saveDevice(device)
    }

    fun selectBrand(value: Brand) {
        if (value == brand) return
        disconnect()
        brand = value
        store.brand = value
        found.clear()
        scanMessage = ""
        reloadApps()
    }

    fun submitPairingCode(code: String) {
        pairingError = (client as? PairingCapable)?.submitPairingCode(code) ?: ""
    }

    fun cancelPairing() {
        showPairing = false
        pairingError = ""
        disconnect()
    }

    fun disconnect() {
        userDisconnected = true
        client?.close()
        client = null
        status = "Not connected"
    }

    // ---- remote actions ----

    private fun report(result: SendResult?) {
        notice = (result as? SendResult.NotSupported)?.message ?: ""
    }

    fun key(key: RemoteKey) {
        val c = client
        if (c is IrBlasterController) {
            thread(name = "ir-key") {
                val res = c.sendKey(key)
                if (res is SendResult.Ok) Haptics.vibrateIrBlast(ctx)
                mainHandler.post { report(res) }
            }
        } else {
            report(c?.sendKey(key))
        }
    }

    fun sendShortcut(shortcut: TvShortcut) {
        val c = client
        if (c is IrBlasterController) {
            thread(name = "ir-shortcut") {
                val res = c.sendShortcut(shortcut)
                if (res is SendResult.Ok) Haptics.vibrateIrBlast(ctx)
                mainHandler.post { report(res) }
            }
        } else {
            report(c?.sendShortcut(shortcut))
        }
    }

    fun sendText(text: String) = report(client?.sendText(text))

    fun moveCursor(dx: Int, dy: Int) = report(client?.moveCursor((dx * dpi).roundToInt(), (dy * dpi).roundToInt()))

    fun mouseClick(buttonMask: Int) {
        val pc = client as? PcInputCapable
        if (pc == null) {
            notice = "Mouse clicks require Bluetooth or Wi-Fi Input mode connected to your target."
            return
        }
        report(pc.mouseClick(buttonMask))
    }

    fun mouseScroll(delta: Int) {
        val pc = client as? PcInputCapable
        if (pc == null) {
            notice = "Trackpad scroll requires Bluetooth or Wi-Fi Input mode connected to your target."
            return
        }
        report(pc.mouseScroll(delta))
    }

    fun sendPcKey(key: PcKey) {
        val pc = client as? PcInputCapable
        if (pc == null) {
            notice = "${key.label} requires Bluetooth or Wi-Fi Input mode connected to your target."
            return
        }
        report(pc.sendPcKey(key))
    }

    /** Toggles a latching modifier (Shift / Ctrl / Alt / Win) so it stays held for the next key. */
    fun toggleModifier(key: PcKey) {
        val pc = client as? PcInputCapable
        if (pc == null) {
            notice = "Modifier keys require Bluetooth or Wi-Fi Input mode connected to your target."
            return
        }
        val bit = when (key) {
            PcKey.CTRL -> HidKeyMap.CTRL
            PcKey.SHIFT -> HidKeyMap.SHIFT
            PcKey.ALT -> HidKeyMap.ALT
            PcKey.WIN -> HidKeyMap.META
            else -> return
        }
        activeModifierBits = activeModifierBits xor bit
        (pc as? WifiInputController)?.activeModifierBits = activeModifierBits
        pc.pressKey(bit, 0)
        pc.releaseKeys()
    }

    /** Releases all held modifier keys. */
    fun releaseAllModifiers() {
        activeModifierBits = 0
        val pc = client as? PcInputCapable
        (pc as? WifiInputController)?.activeModifierBits = 0
        pc?.releaseKeys()
    }

    /** Sends a regular key combined with any currently latched modifiers. */
    fun sendKeyWithModifiers(key: PcKey) {
        val pc = client as? PcInputCapable
        if (pc == null) {
            notice = "${key.label} requires Bluetooth or Wi-Fi Input mode connected to your target."
            return
        }
        val action = HidKeyMap.forPcKey(key)
        report(pc.sendCombo(activeModifierBits, action.usage))
    }

    /** Sends a character key combined with any currently latched modifiers (e.g. latched Shift => uppercase). */
    fun sendChar(c: Char) {
        val pc = client as? PcInputCapable
        if (pc == null) {
            notice = "Keyboard input requires Bluetooth or Wi-Fi Input mode connected to your target."
            return
        }
        if (pc is WifiInputController) {
            pc.activeModifierBits = activeModifierBits
            report(pc.sendChar(c))
            return
        }
        if (activeModifierBits != 0) {
            val action = HidKeyMap.forChar(c) ?: return
            report(pc.sendCombo(activeModifierBits or action.modifier, action.usage))
        } else {
            report(pc.sendChar(c))
        }
    }

    fun toggleDragLock() {
        dragLock = !dragLock
        if (!dragLock) {
            val pc = client as? PcInputCapable
            pc?.mouseUp()
        }
    }

    fun toggleFnLayer() {
        fnLayer = !fnLayer
    }

    fun mouseDown(buttonMask: Int) {
        val pc = client as? PcInputCapable
        if (pc == null) {
            notice = "Mouse buttons require Bluetooth or Wi-Fi Input mode connected to your target."
            return
        }
        pc.mouseDown(buttonMask)
    }

    fun mouseUp() {
        val pc = client as? PcInputCapable ?: return
        pc.mouseUp()
    }

    fun mouseDrag(buttonMask: Int, dx: Int, dy: Int) {
        val pc = client as? PcInputCapable ?: return
        pc.mouseDrag(buttonMask, (dx * dpi).roundToInt(), (dy * dpi).roundToInt())
    }

    fun launch(app: TvApp) = report(client?.launchApp(app.id))

    private fun activeIrController(): IrBlasterController? {
        val current = client as? IrBlasterController
        if (current != null) return current
        if (connectionMode == ConnectionMode.IR) {
            connectIr()
            return client as? IrBlasterController
        }
        return null
    }

    fun sendIrAction(action: IrAction) {
        val controller = activeIrController()
        if (controller == null) {
            notice = "Switch Connection mode to IR Blaster first."
            return
        }
        thread(name = "ir-action") {
            val res = controller.sendAction(action)
            if (res is SendResult.Ok) Haptics.vibrateIrBlast(ctx)
            mainHandler.post { report(res) }
        }
    }

    private fun sendCurrentAcState(fallbackAction: IrAction) {
        val controller = activeIrController()
        if (controller == null) {
            notice = "Switch Connection mode to IR Blaster first."
            return
        }
        val stateful = irProfile.usesStatefulAc
        val powerOn = acPowerOn
        val tempC = acTempC
        val mode = acMode
        val fanSpeed = acFanSpeed
        thread(name = "ir-ac") {
            val result = if (stateful) {
                controller.sendAcState(powerOn, tempC, mode, fanSpeed)
            } else {
                controller.sendAction(fallbackAction)
            }
            if (result is SendResult.Ok) Haptics.vibrateIrBlast(ctx)
            mainHandler.post { report(result) }
        }
    }

    fun toggleAcPower() {
        acPowerOn = !acPowerOn
        sendCurrentAcState(IrAction.AC_POWER_TOGGLE)
    }

    fun adjustAcTemp(delta: Int) {
        acTempC = nextAcTemp(acTempC, delta)
        sendCurrentAcState(if (delta >= 0) IrAction.AC_TEMP_UP else IrAction.AC_TEMP_DOWN)
    }

    fun cycleAcMode() {
        acMode = nextAcMode(acMode)
        sendCurrentAcState(IrAction.AC_MODE)
    }

    fun cycleAcFanSpeed() {
        acFanSpeed = nextAcFanSpeed(acFanSpeed)
        sendCurrentAcState(IrAction.AC_FAN)
    }

    // ---- saved devices (My Device panel) ----

    private fun autoSavePairedWifiDevice(targetBrand: Brand, address: String) {
        if (!targetBrand.supportsWifi || address.isEmpty()) return
        val id = SavedDevice.wifiId(targetBrand, address)
        val existing = savedDevices.firstOrNull { it.id == id }
        val device = SavedDevice(
            id = id,
            name = existing?.name ?: "${targetBrand.label} ($address)",
            type = SavedDeviceType.WIFI_TV,
            brand = targetBrand,
            host = address,
            lastUsedMs = System.currentTimeMillis()
        )
        saveDevice(device)
    }

    fun saveCurrentDevice(customName: String? = null): SavedDevice? {
        val cleanName = customName?.trim()?.takeIf { it.isNotEmpty() }
        val now = System.currentTimeMillis()
        val device: SavedDevice? = when (connectionMode) {
            ConnectionMode.WIFI -> {
                val host = ip.trim()
                if (!brand.supportsWifi || host.isEmpty()) {
                    notice = "Enter a Wi-Fi TV brand and IP address in Settings before saving."
                    return null
                }
                val id = SavedDevice.wifiId(brand, host)
                val existing = savedDevices.firstOrNull { it.id == id }
                SavedDevice(
                    id = id,
                    name = cleanName ?: existing?.name ?: "${brand.label} ($host)",
                    type = SavedDeviceType.WIFI_TV,
                    brand = brand,
                    host = host,
                    lastUsedMs = now
                )
            }
            ConnectionMode.WIFI_INPUT -> {
                val host = wifiInputHost.trim()
                val remote = _wifiInputRemoteEndpoint.value.trim()
                if (host.isEmpty() && remote.isEmpty()) {
                    notice = "Enter a target IP or remote endpoint in Settings before saving."
                    return null
                }
                val isP2p = wifiInputTransport == WifiInputTransport.WIFI_DIRECT
                val id = if (host.isNotEmpty()) {
                    SavedDevice.wifiInputId(host, isP2p)
                } else {
                    SavedDevice.wifiInputRemoteId(remote)
                }
                val existing = savedDevices.firstOrNull { it.id == id }
                val defaultLabel = when {
                    isP2p -> "Wi-Fi Direct ($host)"
                    host.isNotEmpty() -> "Wi-Fi Input ($host)"
                    else -> "Remote PC"
                }
                SavedDevice(
                    id = id,
                    name = cleanName ?: existing?.name ?: defaultLabel,
                    type = SavedDeviceType.WIFI_INPUT,
                    host = host,
                    port = wifiInputPort.coerceIn(1, 65535),
                    remoteEndpoint = remote,
                    inputTarget = wifiInputTarget,
                    lastUsedMs = now
                )
            }
            ConnectionMode.BLUETOOTH -> {
                val addr = btAddress.trim()
                if (addr.isEmpty()) {
                    notice = "Choose a Bluetooth TV in Settings before saving."
                    return null
                }
                val id = SavedDevice.btId(addr)
                val existing = savedDevices.firstOrNull { it.id == id }
                SavedDevice(
                    id = id,
                    name = cleanName ?: existing?.name ?: "Bluetooth ($addr)",
                    type = SavedDeviceType.BLUETOOTH_HID,
                    btAddress = addr,
                    btMouse = btMouse,
                    lastUsedMs = now
                )
            }
            ConnectionMode.IR -> {
                val customRemote = selectedCustomIrRemote
                if (customRemote == null) {
                    notice = "Select or build a custom IR remote first to save it in My Devices."
                    return null
                }
                return saveCustomIrAsDevice(customRemote, cleanName)
            }
        }
        if (device != null) {
            saveDevice(device)
            notice = ""
        }
        return device
    }

    fun saveCustomIrAsDevice(remote: CustomIrRemote, customName: String? = null): SavedDevice {
        val id = SavedDevice.irId(remote.id)
        val existing = savedDevices.firstOrNull { it.id == id }
        val inferredCategory = SavedDevice.inferApplianceCategory(remote.applianceType)
        val device = SavedDevice(
            id = id,
            name = customName?.trim()?.takeIf { it.isNotEmpty() } ?: existing?.name ?: remote.name,
            type = SavedDeviceType.CUSTOM_IR,
            irRemoteId = remote.id,
            applianceCategory = inferredCategory,
            lastUsedMs = System.currentTimeMillis()
        )
        saveDevice(device)
        notice = ""
        return device
    }

    fun saveDevice(device: SavedDevice) {
        val updated = SavedDeviceCodec.upsert(savedDevices.toList(), device)
        savedDevices.clear()
        savedDevices.addAll(updated)
        store.saveSavedDevices(updated)
        activeSavedDeviceId = device.id
        store.selectedSavedDeviceId = device.id
        refreshHomeWidgets()
    }

    fun selectAndConnectSavedDevice(device: SavedDevice) {
        val refreshed = device.copy(lastUsedMs = System.currentTimeMillis())
        saveDevice(refreshed)
        when (device.type) {
            SavedDeviceType.WIFI_TV -> {
                val targetBrand = device.brand ?: Brand.GENERIC_ANDROID_TV
                client?.close()
                client = null
                brand = targetBrand
                store.brand = targetBrand
                ip = device.host
                store.ip = device.host
                found.clear()
                scanMessage = ""
                reloadApps()
                connectionMode = ConnectionMode.WIFI
                store.connectionMode = ConnectionMode.WIFI
                activeApplianceOption = RemoteApplianceOption.SMART_TV
                store.lastApplianceOption = RemoteApplianceOption.SMART_TV
                connect()
            }
            SavedDeviceType.WIFI_INPUT -> {
                client?.close()
                client = null
                val isP2p = device.id.startsWith("winput:p2p:")
                val transport = if (isP2p) WifiInputTransport.WIFI_DIRECT else WifiInputTransport.LOCAL_WIFI
                val safePort = device.port.coerceIn(1, 65535)
                val normalizedRemote = WifiInputEndpointResolver.normalizeRemoteEndpoint(device.remoteEndpoint)
                val restoredTarget = when {
                    device.inputTarget == WifiInputTarget.ANDROID -> WifiInputTarget.ANDROID
                    device.inputTarget == WifiInputTarget.PC -> WifiInputTarget.PC
                    isP2p && device.name.contains("phone", ignoreCase = true) -> WifiInputTarget.ANDROID
                    else -> WifiInputTarget.PC
                }
                wifiInputHost = device.host
                store.wifiInputHost = device.host
                wifiInputPort = safePort
                store.wifiInputPort = safePort
                _wifiInputRemoteEndpoint.value = normalizedRemote
                store.wifiInputRemoteEndpoint = normalizedRemote
                wifiInputTransport = transport
                store.wifiInputTransport = transport
                wifiInputTarget = restoredTarget
                store.wifiInputTarget = restoredTarget
                connectionMode = ConnectionMode.WIFI_INPUT
                store.connectionMode = ConnectionMode.WIFI_INPUT
                activeApplianceOption = if (restoredTarget == WifiInputTarget.ANDROID) {
                    RemoteApplianceOption.ANDROID_DEVICE
                } else {
                    RemoteApplianceOption.PC_LAPTOP
                }
                store.lastApplianceOption = activeApplianceOption
                connect()
            }
            SavedDeviceType.BLUETOOTH_HID -> {
                client?.close()
                client = null
                btAddress = device.btAddress
                store.btAddress = device.btAddress
                btMouse = device.btMouse
                store.btMouse = device.btMouse
                connectionMode = ConnectionMode.BLUETOOTH
                store.connectionMode = ConnectionMode.BLUETOOTH
                activeApplianceOption = RemoteApplianceOption.PC_LAPTOP
                connect()
            }
            SavedDeviceType.CUSTOM_IR -> {
                val customRemote = customIrRemotes.firstOrNull { it.id == device.irRemoteId }
                if (customRemote == null) {
                    notice = "This custom IR remote was deleted."
                    return
                }
                client?.close()
                client = null
                val restoredCat = device.applianceCategory
                    ?: SavedDevice.inferApplianceCategory(customRemote.applianceType)
                    ?: irCategory
                irCategory = restoredCat
                store.irCategory = restoredCat
                irProfile = resolveIrProfile(restoredCat, store.irProfileFor(restoredCat))
                selectCustomIrRemote(device.irRemoteId)
                connectionMode = ConnectionMode.IR
                store.connectionMode = ConnectionMode.IR
                activeApplianceOption = RemoteApplianceOption.fromIrCategory(restoredCat)
                store.lastApplianceOption = activeApplianceOption
                connect()
            }
        }
    }

    fun removeSavedDevice(deviceId: String) {
        savedDevices.removeAll { it.id == deviceId }
        store.saveSavedDevices(savedDevices.toList())
        if (activeSavedDeviceId == deviceId) {
            activeSavedDeviceId = null
            store.selectedSavedDeviceId = null
        }
        refreshHomeWidgets()
    }

    fun setInAppCardStyle(style: WidgetStyle) {
        if (style == _inAppCardStyle.value) return
        _inAppCardStyle.value = style
        store.inAppCardStyle = style
    }

    fun sendQuickCardAction(device: SavedDevice, action: WidgetAction) {
        val customRemote = if (device.type == SavedDeviceType.CUSTOM_IR) {
            customIrRemotes.firstOrNull { it.id == device.irRemoteId }
        } else {
            null
        }
        when (val plan = WidgetCommandPlanner.plan(device, action, customRemote)) {
            is WidgetExecutionPlan.WifiKey -> {
                val matchesCurrent = connectionMode == ConnectionMode.WIFI &&
                    brand == plan.device.brand &&
                    ip.trim() == plan.device.host &&
                    connected
                if (matchesCurrent) {
                    key(plan.key)
                } else {
                    selectAndConnectSavedDevice(plan.device)
                    notice = "Connecting to ${plan.device.name}. Tap ${action.label} again once Paired."
                }
            }
            is WidgetExecutionPlan.CustomIrKey -> {
                sendCustomIrButton(plan.button)
            }
            is WidgetExecutionPlan.OpenKeyboard -> {
                selectAndConnectSavedDevice(device)
                notice = "Open the Keyboard tab to type on ${device.name}."
            }
            is WidgetExecutionPlan.OpenAppPrompt -> {
                if (device.type == SavedDeviceType.BLUETOOTH_HID) {
                    val matchesBt = connectionMode == ConnectionMode.BLUETOOTH &&
                        btAddress == device.btAddress &&
                        connected
                    if (matchesBt) {
                        action.remoteKey?.let { key(it) }
                    } else {
                        selectAndConnectSavedDevice(device)
                        notice = plan.reason
                    }
                } else if (device.type == SavedDeviceType.WIFI_INPUT) {
                    val matchesInput = connectionMode == ConnectionMode.WIFI_INPUT &&
                        wifiInputHost.trim() == device.host &&
                        connected
                    if (matchesInput) {
                        action.remoteKey?.let { key(it) }
                    } else {
                        selectAndConnectSavedDevice(device)
                        notice = plan.reason
                    }
                } else {
                    notice = plan.reason
                }
            }
        }
    }

    private fun refreshHomeWidgets() {
        try {
            TvRemoteWidgetProvider.refreshAll(ctx)
            CustomRemoteWidgetProvider.updateAllWidgets(ctx)
        } catch (_: RuntimeException) {
        }
    }

    // ---- custom & replicated IR remotes ----

    fun saveCustomIrRemote(remote: CustomIrRemote) {
        val idx = customIrRemotes.indexOfFirst { it.id == remote.id }
        if (idx >= 0) {
            customIrRemotes[idx] = remote
        } else {
            customIrRemotes.add(remote)
        }
        store.saveCustomIrRemotes(customIrRemotes.toList())
        selectCustomIrRemote(remote.id)
        refreshHomeWidgets()
    }

    fun deleteCustomIrRemote(remoteId: String) {
        customIrRemotes.removeAll { it.id == remoteId }
        store.saveCustomIrRemotes(customIrRemotes.toList())
        if (selectedCustomIrRemoteId == remoteId) {
            selectCustomIrRemote(null)
        }
        val (remainingDevices, nextActiveId) = SavedDeviceCodec.unlinkCustomIrDevice(
            savedDevices.toList(),
            activeSavedDeviceId,
            remoteId
        )
        if (remainingDevices.size != savedDevices.size || nextActiveId != activeSavedDeviceId) {
            savedDevices.clear()
            savedDevices.addAll(remainingDevices)
            store.saveSavedDevices(remainingDevices)
            activeSavedDeviceId = nextActiveId
            store.selectedSavedDeviceId = nextActiveId
        }
        refreshHomeWidgets()
    }

    fun selectCustomIrRemote(remoteId: String?) {
        val valid = remoteId?.takeIf { id -> customIrRemotes.any { it.id == id } }
        selectedCustomIrRemoteId = valid
        store.selectedCustomIrRemoteId = valid
    }

    fun sendCustomIrSignal(signal: IrSignal) {
        thread(name = "ir-custom") {
            val controller = IrBlasterController(irTransmitter, IrDatabase.defaultProfile(ApplianceCategory.TV))
            val result = controller.sendCustomSignal(signal)
            if (result is SendResult.Ok) Haptics.vibrateIrBlast(ctx)
            mainHandler.post { report(result) }
        }
    }

    fun sendCustomIrButton(button: CustomIrButton) {
        sendCustomIrSignal(IrSignal(button.frequencyHz, button.pattern))
    }

    fun captureIrSignal(timeoutMs: Long = 5_000L) {
        if (captureBusy) return
        val gen = captureGeneration.incrementAndGet()
        captureBusy = true
        captureStatus = "Listening for IR signal..."
        lastCapturedSignal = null
        thread(name = "ir-capture") {
            val result = learningReceiver.captureSignal(timeoutMs)
            mainHandler.post {
                if (captureGeneration.get() != gen) return@post
                when (result) {
                    is IrCaptureResult.Captured -> {
                        lastCapturedSignal = result.signal
                        captureStatus = "Captured ${result.signal.pattern.size} pulses (${result.signal.frequencyHz} Hz) via ${result.sourceLabel}."
                    }
                    is IrCaptureResult.NotSupported -> {
                        captureStatus = result.reason
                    }
                    is IrCaptureResult.Failed -> {
                        captureStatus = result.reason
                    }
                }
                captureBusy = false
            }
        }
    }

    fun cancelIrCapture() {
        val gen = captureGeneration.incrementAndGet()
        learningReceiver.cancelCapture()
        if (Looper.myLooper() == Looper.getMainLooper()) {
            captureBusy = false
            captureStatus = "IR capture cancelled."
        } else {
            mainHandler.post {
                if (captureGeneration.get() == gen) {
                    captureBusy = false
                    captureStatus = "IR capture cancelled."
                }
            }
        }
    }

    fun consumeCapturedSignal() {
        lastCapturedSignal = null
    }

    fun openIrBuilder(initialRemote: CustomIrRemote? = null) {
        irBuilderInitialRemote = initialRemote
        irBuilderOpen = true
    }

    fun closeIrBuilder() {
        if (captureBusy) cancelIrCapture()
        irBuilderOpen = false
        irBuilderInitialRemote = null
    }

    fun saveCustomIrDraft(remote: CustomIrRemote?) {
        if (remote == null) {
            store.saveCustomIrDraft(null)
        } else {
            try {
                store.saveCustomIrDraft(CustomIrCodec.exportRemote(remote))
            } catch (_: Exception) {
            }
        }
    }

    fun loadCustomIrDraft(): CustomIrRemote? {
        val raw = store.loadCustomIrDraft() ?: return null
        return CustomIrCodec.importRemotes(raw).getOrNull()?.firstOrNull()
    }

    fun exportCustomIrRemote(remote: CustomIrRemote): String =
        CustomIrCodec.exportRemote(remote)

    fun importCustomIrRemotes(rawJson: String): Result<List<CustomIrRemote>> {
        val result = CustomIrCodec.importRemotes(rawJson)
        result.onSuccess { imported ->
            imported.forEach { remote ->
                val idx = customIrRemotes.indexOfFirst { it.id == remote.id }
                if (idx >= 0) customIrRemotes[idx] = remote else customIrRemotes.add(remote)
            }
            store.saveCustomIrRemotes(customIrRemotes.toList())
            selectCustomIrRemote(imported.first().id)
            if (irTransmitter.hasEmitter() && connectionMode != ConnectionMode.IR) {
                selectMode(ConnectionMode.IR)
            }
            refreshHomeWidgets()
        }
        return result
    }

    // ---- registered apps ----

    fun addApp(name: String, id: String) {
        val n = name.trim()
        val i = id.trim()
        if (n.isEmpty() || i.isEmpty()) return
        apps.removeAll { it.id == i }
        apps.add(TvApp(n, i))
        store.saveApps(brand, ip.trim(), apps.toList())
    }

    fun removeApp(app: TvApp) {
        apps.remove(app)
        store.saveApps(brand, ip.trim(), apps.toList())
    }

    fun listAppsOnTv() {
        val c = client
        if (c == null) {
            tvAppsMessage = "Connect to the TV first."
        } else {
            when (val r = c.listApps()) {
                is SendResult.NotSupported -> tvAppsMessage = r.message
                SendResult.Ok -> tvAppsMessage = "Asking the TV..."
            }
        }
    }

    // ---- updates ----

    fun currentVersion(): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
    } catch (e: Exception) {
        "0"
    }

    fun setFullScreen(mode: FullScreenMode) {
        fullScreenMode = mode
    }

    fun dismissUpdateModal() {
        if (updatingApp) {
            cancelUpdateDownload()
        }
        showUpdateModal = false
    }

    fun cancelUpdateDownload() {
        Updater.cancelDownload()
        updatingApp = false
        busy = false
        updateProgress = null
        updateText = "Update cancelled."
    }

    fun checkUpdate(autoInstall: Boolean = true) {
        busy = true
        updateText = "Checking for updates..."
        thread {
            var shouldAutoInstall = false
            try {
                val info = Updater.fetchLatest()
                val current = currentVersion()
                if (info == null) {
                    updateInfo = null
                    updateText = "No release found. The repository must be public."
                } else if (Updater.isNewer(info.version, current)) {
                    updateInfo = info
                    updateText = "Downloading and installing version ${info.version}..."
                    showUpdateModal = true
                    shouldAutoInstall = autoInstall
                } else {
                    updateInfo = null
                    updateText = "You are up to date ($current)."
                }
            } catch (e: Exception) {
                updateText = "Could not check: ${e.message}"
            }
            if (shouldAutoInstall) {
                mainHandler.post { installUpdate() }
            } else {
                busy = false
            }
        }
    }

    fun installUpdate() {
        val info = updateInfo ?: return
        showUpdateModal = true
        updatingApp = true
        busy = true
        updateProgress = null
        updateText = "Downloading and installing the update"
        thread {
            try {
                val file = Updater.download(ctx, info.apkUrl) { frac ->
                    mainHandler.post {
                        updateProgress = frac
                        if (frac != null) {
                            updateText = "Downloading and installing the update (${(frac * 100).toInt()}%)"
                        }
                    }
                }
                val started = Updater.install(ctx, file)
                mainHandler.post {
                    updateText = if (started) {
                        "Confirm the system update prompt if shown. Deckora will close briefly while Android applies the update."
                    } else {
                        "Allow installs from Deckora in the screen that opened, then tap Install again."
                    }
                }
            } catch (_: java.util.concurrent.CancellationException) {
                mainHandler.post { updateText = "Update cancelled." }
            } catch (e: Exception) {
                mainHandler.post { updateText = "Update failed: ${e.message}" }
            } finally {
                mainHandler.post {
                    updatingApp = false
                    busy = false
                    updateProgress = null
                }
            }
        }
    }

    // ---- R4 Interactive Copy/Paste & Screenshot Sync ----

    private fun ensureWebHubStarted(): String {
        PcToolsState.refreshLocalIp(ctx)
        if (!PcToolsState.webHubRunning) {
            PcWebcamService.startWebHub(ctx)
        }
        return PcToolsState.clipboardUrl()
    }

    private fun appendClipboardHistory(text: String, source: String, timestampMs: Long = System.currentTimeMillis()) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val existing = clipboardHistory.filterNot { it.text == clean && it.source == source }
        val updated = (listOf(
            ClipboardHistoryItem(
                id = UUID.randomUUID().toString().replace("-", "").take(12),
                text = clean.take(4096),
                source = source.ifBlank { "Phone" },
                timestampMs = timestampMs
            )
        ) + existing).take(20)
        clipboardHistory = updated
        store.saveClipboardHistory(updated)
    }

    private fun decodeBoundedBitmap(bytes: ByteArray, maxDimension: Int = 1920): Bitmap? {
        if (bytes.isEmpty()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > maxDimension || bounds.outHeight / sampleSize > maxDimension) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize.coerceAtLeast(1) }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun onWebHubClipboardUpdated(snap: WebHubClipboardStore.Snapshot) {
        if (snap.source == "Phone") return
        val srcLabel = snap.source.ifBlank { "Web Hub" }
        if (snap.hasText) {
            clipboardAutoSyncGuard.recordExternalText(snap.text)
            mainHandler.post {
                clipboardTextDraft = snap.text
                appendClipboardHistory(snap.text, srcLabel, snap.timestampMs)
                if (autoClipboardSync) {
                    AndroidClipboardBridge.writeText(ctx, "Deckora", snap.text)
                }
                clipboardStatusMessage = "Received text from $srcLabel."
                clipboardSyncing = false
            }
        } else if (snap.hasImage) {
            val imgCopy = snap.imageBytes.copyOf()
            clipboardAutoSyncGuard.recordExternalBytes(imgCopy)
            thread(name = "webhub-shot-decode") {
                val bmp = decodeBoundedBitmap(imgCopy)
                if (autoClipboardSync) {
                    AndroidClipboardBridge.writeImageBytes(ctx, imgCopy, snap.mime)
                }
                mainHandler.post {
                    laptopScreenshotBytes = imgCopy
                    laptopScreenshotMime = snap.mime
                    laptopScreenshotBitmap = bmp
                    clipboardStatusMessage = "Received screenshot from $srcLabel (${imgCopy.size / 1024} KB)."
                    clipboardSyncing = false
                }
            }
        }
    }

    private fun handleIncomingClipboardData(data: WifiInputMessage.ClipboardData) {
        if (!data.ok) {
            mainHandler.post {
                clipboardSyncing = false
                if (data.error.isNotBlank()) {
                    clipboardStatusMessage = data.error
                }
            }
            return
        }
        val src = data.source.ifBlank { "Peer" }
        if (data.mime.startsWith("image/") && data.imageBase64.isNotBlank()) {
            thread(name = "peer-shot-decode") {
                val bytes = ClipboardImageCodec.decodeBase64(data.imageBase64)
                val bmp = bytes?.let { decodeBoundedBitmap(it) }
                if (bytes != null && bytes.isNotEmpty()) {
                    clipboardAutoSyncGuard.recordExternalBytes(bytes)
                    if (autoClipboardSync) {
                        AndroidClipboardBridge.writeImageBytes(ctx, bytes, data.mime)
                    }
                }
                mainHandler.post {
                    clipboardSyncing = false
                    if (bytes != null && bytes.isNotEmpty()) {
                        laptopScreenshotBytes = bytes
                        laptopScreenshotMime = data.mime
                        laptopScreenshotBitmap = bmp
                        WebHubClipboardStore.setImage(bytes, data.mime, src)
                        clipboardStatusMessage = "Synced screenshot from $src (${bytes.size / 1024} KB)."
                    } else {
                        clipboardStatusMessage = "Received empty or invalid screenshot from $src."
                    }
                }
            }
        } else if (data.text.isNotEmpty()) {
            clipboardAutoSyncGuard.recordExternalText(data.text)
            mainHandler.post {
                clipboardSyncing = false
                clipboardTextDraft = data.text
                appendClipboardHistory(data.text, src, if (data.timestampMs > 0L) data.timestampMs else System.currentTimeMillis())
                AndroidClipboardBridge.writeText(ctx, "Deckora", data.text)
                WebHubClipboardStore.setText(data.text, src)
                clipboardStatusMessage = "Synced clipboard text from $src."
            }
        } else {
            mainHandler.post {
                clipboardSyncing = false
                clipboardStatusMessage = "Target clipboard is empty."
            }
        }
    }

    fun updateAutoClipboardSync(enabled: Boolean) {
        autoClipboardSync = enabled
        store.saveAutoClipboardSync(enabled)
        if (enabled) {
            syncPhoneClipboardIfChanged()
        }
    }

    fun syncPhoneClipboardIfChanged() {
        if (!autoClipboardSync) return
        val wifi = client as? WifiInputController
        val peerConnected = wifi?.isConnected == true
        if (!peerConnected && !PcToolsState.webHubRunning) return

        val text = AndroidClipboardBridge.readText(ctx).getOrNull()?.take(WifiInputConfig.MAX_CLIPBOARD_TEXT_CHARS)
        if (!text.isNullOrEmpty() && clipboardAutoSyncGuard.shouldSyncText(text)) {
            clipboardTextDraft = text
            WebHubClipboardStore.setText(text, "Phone")
            appendClipboardHistory(text, "Phone")
            if (peerConnected && wifi != null && WifiInputConfig.CAP_CLIPBOARD_TEXT in wifi.peerCapabilities) {
                wifi.sendClipboardSet(
                    mime = "text/plain",
                    text = text,
                    sha256 = ClipboardImageCodec.sha256Hex(text.toByteArray(Charsets.UTF_8))
                )
                clipboardStatusMessage = "Auto-synced copied text to PC."
            }
            return
        }

        val imgBytes = AndroidClipboardBridge.readImageBytes(ctx)
        if (imgBytes != null && imgBytes.isNotEmpty() && clipboardAutoSyncGuard.shouldSyncBytes(imgBytes)) {
            thread(name = "auto-clip-img-push") {
                val bmp = decodeBoundedBitmap(imgBytes)
                val compressed = bmp?.let { ClipboardImageCodec.compressBitmapForNdjson(it) } ?: imgBytes
                WebHubClipboardStore.setImage(imgBytes, "image/png", "Phone")
                if (peerConnected && wifi != null &&
                    WifiInputConfig.CAP_CLIPBOARD_IMAGE in wifi.peerCapabilities &&
                    ClipboardSyncPlanner.isWithinNdjsonImageLimit(compressed.size)
                ) {
                    val b64 = java.util.Base64.getEncoder().encodeToString(compressed)
                    if (b64.length <= WifiInputConfig.MAX_CLIPBOARD_IMAGE_BASE64_CHARS) {
                        wifi.sendClipboardSet(
                            mime = if (compressed === imgBytes) "image/png" else "image/jpeg",
                            imageBase64 = b64,
                            sha256 = ClipboardImageCodec.sha256Hex(compressed)
                        )
                    }
                }
                mainHandler.post {
                    phoneScreenshotBytes = imgBytes
                    phoneScreenshotMime = "image/png"
                    phoneScreenshotBitmap = bmp
                    clipboardStatusMessage = "Auto-synced copied image to PC."
                }
            }
        }
    }

    fun setClipboardTargetMode(mode: ClipboardTargetMode) {
        _clipboardTargetMode = mode
        clipboardStatusMessage = ""
        if (mode == ClipboardTargetMode.WEB_HUB) {
            val url = ensureWebHubStarted()
            clipboardStatusMessage = "Web Hub bridge active at $url"
        }
    }

    fun updateClipboardTextDraft(text: String) {
        clipboardTextDraft = text
    }

    fun pasteFromPhoneClipboard() {
        val textRes = AndroidClipboardBridge.readText(ctx)
        val text = textRes.getOrNull()
        if (!text.isNullOrEmpty()) {
            clipboardTextDraft = text
            clipboardStatusMessage = "Pasted from phone clipboard."
            return
        }
        val imgBytes = AndroidClipboardBridge.readImageBytes(ctx)
        if (imgBytes != null && imgBytes.isNotEmpty()) {
            clipboardSyncing = true
            thread(name = "phone-clip-img") {
                val bmp = decodeBoundedBitmap(imgBytes)
                mainHandler.post {
                    clipboardSyncing = false
                    phoneScreenshotBytes = imgBytes
                    phoneScreenshotMime = "image/png"
                    phoneScreenshotBitmap = bmp
                    clipboardStatusMessage = "Loaded screenshot from phone clipboard (${imgBytes.size / 1024} KB)."
                }
            }
            return
        }
        clipboardStatusMessage = textRes.exceptionOrNull()?.message ?: "Phone clipboard is empty."
    }

    fun copyDraftToPhoneClipboard(text: String = clipboardTextDraft) {
        val clean = text.take(WifiInputConfig.MAX_CLIPBOARD_TEXT_CHARS)
        if (clean.isBlank()) {
            clipboardStatusMessage = "Enter or pull text first."
            return
        }
        if (AndroidClipboardBridge.writeText(ctx, "Deckora", clean)) {
            appendClipboardHistory(clean, "Phone")
            clipboardStatusMessage = "Copied to phone clipboard."
        } else {
            clipboardStatusMessage = "Could not copy to phone clipboard."
        }
    }

    fun sendClipboardTextToTarget(text: String = clipboardTextDraft) {
        val clean = text.take(WifiInputConfig.MAX_CLIPBOARD_TEXT_CHARS)
        if (clean.isEmpty()) {
            clipboardStatusMessage = "Enter text to send first."
            return
        }
        clipboardSyncing = true
        val hubUrl = ensureWebHubStarted()
        WebHubClipboardStore.setText(clean, "Phone")
        AndroidClipboardBridge.writeText(ctx, "Deckora", clean)
        appendClipboardHistory(clean, "Phone")

        if (clipboardTargetMode == ClipboardTargetMode.WEB_HUB) {
            clipboardSyncing = false
            clipboardStatusMessage = "Staged text on Web Hub ($hubUrl) & phone clipboard."
            return
        }

        val wifi = client as? WifiInputController
        val bt = client as? BluetoothHidController
        val peerConnected = wifi?.isConnected == true
        val caps = wifi?.peerCapabilities.orEmpty()
        val btConnected = bt != null && connected

        when (val plan = ClipboardSyncPlanner.planPushText(clean, peerConnected, caps, btConnected, hubUrl)) {
            is ClipboardPushPlan.SendProtocolClipboard -> {
                val res = wifi?.sendClipboardSet(
                    mime = plan.message.mime,
                    text = plan.message.text,
                    imageBase64 = plan.message.imageBase64,
                    sha256 = plan.message.sha256
                )
                clipboardSyncing = false
                clipboardStatusMessage = if (res is SendResult.NotSupported) {
                    "${res.message} Staged at $hubUrl"
                } else {
                    "Synced text to target & Web Hub."
                }
            }
            is ClipboardPushPlan.FallbackTextAndWebHub -> {
                val res = wifi?.sendText(plan.text)
                clipboardSyncing = false
                clipboardStatusMessage = if (res is SendResult.NotSupported) {
                    "${res.message} Staged at $hubUrl"
                } else {
                    "Copied to Phone + Web Hub ($hubUrl) & typed on target."
                }
            }
            is ClipboardPushPlan.FallbackBluetoothText -> {
                val res = bt?.sendText(plan.text)
                clipboardSyncing = false
                clipboardStatusMessage = if (res is SendResult.NotSupported) {
                    "${res.message} Staged at $hubUrl"
                } else {
                    "Typed via Bluetooth HID & staged on Web Hub ($hubUrl)."
                }
            }
            is ClipboardPushPlan.StageWebHubOnly -> {
                clipboardSyncing = false
                clipboardStatusMessage = plan.reason
            }
        }
    }

    fun pullClipboardFromTarget() {
        val hubUrl = ensureWebHubStarted()
        if (clipboardTargetMode == ClipboardTargetMode.WEB_HUB) {
            val snap = WebHubClipboardStore.snapshot()
            if (snap.hasText) {
                clipboardTextDraft = snap.text
                appendClipboardHistory(snap.text, snap.source.ifBlank { "Web Hub" }, snap.timestampMs)
                clipboardStatusMessage = "Loaded text from Web Hub."
            } else {
                clipboardStatusMessage = "Open $hubUrl in your browser and paste text to send it here."
            }
            return
        }

        val wifi = client as? WifiInputController
        val peerConnected = wifi?.isConnected == true
        val caps = wifi?.peerCapabilities.orEmpty()

        when (val plan = ClipboardSyncPlanner.planPullText(peerConnected, caps, hubUrl)) {
            is ClipboardPullPlan.RequestProtocol -> {
                clipboardSyncing = true
                clipboardStatusMessage = "Pulling clipboard from target..."
                thread(name = "clipboard-pull") {
                    try {
                        val data = wifi!!.pullClipboard(plan.kind)
                        handleIncomingClipboardData(data)
                    } catch (e: Exception) {
                        mainHandler.post {
                            clipboardSyncing = false
                            clipboardStatusMessage = e.message ?: "Failed to pull clipboard."
                        }
                    }
                }
            }
            is ClipboardPullPlan.FallbackToWebHub -> {
                val snap = WebHubClipboardStore.snapshot()
                if (snap.hasText && snap.source != "Phone") {
                    clipboardTextDraft = snap.text
                    clipboardStatusMessage = "Loaded text from ${snap.source.ifBlank { "Web Hub" }}."
                } else {
                    clipboardSyncing = false
                    clipboardStatusMessage = plan.reason
                }
            }
        }
    }

    fun setScreenshotSourceMode(mode: String) {
        _screenshotSourceMode = mode
    }

    fun setPhoneScreenshotFromUri(uri: Uri) {
        clipboardSyncing = true
        clipboardStatusMessage = "Loading phone screenshot..."
        thread(name = "load-phone-shot") {
            try {
                val rawMime = ctx.contentResolver.getType(uri)?.trim()?.lowercase().orEmpty()
                val mime = if (rawMime == "image/jpeg" || rawMime == "image/jpg") "image/jpeg" else "image/png"
                val rawBytes = ctx.contentResolver.openInputStream(uri)?.use { inp ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > WebHubClipboardStore.MAX_HTTP_CLIPBOARD_BYTES) {
                            throw IllegalArgumentException("Image exceeds 8 MB limit.")
                        }
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: ByteArray(0)
                if (rawBytes.isEmpty()) {
                    mainHandler.post {
                        clipboardSyncing = false
                        clipboardStatusMessage = "Selected image is empty."
                    }
                    return@thread
                }
                val bmp = decodeBoundedBitmap(rawBytes)
                mainHandler.post {
                    clipboardSyncing = false
                    phoneScreenshotBytes = rawBytes
                    phoneScreenshotMime = mime
                    phoneScreenshotBitmap = bmp
                    clipboardStatusMessage = "Loaded phone screenshot (${rawBytes.size / 1024} KB)."
                }
            } catch (e: Exception) {
                mainHandler.post {
                    clipboardSyncing = false
                    clipboardStatusMessage = e.message ?: "Could not read selected image."
                }
            }
        }
    }

    fun pullLaptopScreenshot() {
        val hubUrl = ensureWebHubStarted()
        if (clipboardTargetMode == ClipboardTargetMode.WEB_HUB) {
            val snap = WebHubClipboardStore.snapshot()
            if (snap.hasImage) {
                clipboardSyncing = true
                val copy = snap.imageBytes.copyOf()
                thread(name = "hub-shot-load") {
                    val bmp = decodeBoundedBitmap(copy)
                    mainHandler.post {
                        clipboardSyncing = false
                        laptopScreenshotBytes = copy
                        laptopScreenshotMime = snap.mime
                        laptopScreenshotBitmap = bmp
                        clipboardStatusMessage = "Loaded screenshot from Web Hub (${copy.size / 1024} KB)."
                    }
                }
            } else {
                clipboardStatusMessage = "Open $hubUrl on your laptop and press Ctrl+V to paste a screenshot."
            }
            return
        }

        val wifi = client as? WifiInputController
        val peerConnected = wifi?.isConnected == true
        val caps = wifi?.peerCapabilities.orEmpty()

        when (val plan = ClipboardSyncPlanner.planPullScreenshot("pc", peerConnected, caps, hubUrl)) {
            is ClipboardPullPlan.RequestProtocol -> {
                clipboardSyncing = true
                clipboardStatusMessage = "Pulling screenshot from target..."
                thread(name = "screenshot-pull") {
                    try {
                        val data = wifi!!.pullScreenshot("pc")
                        handleIncomingClipboardData(data)
                    } catch (e: Exception) {
                        mainHandler.post {
                            clipboardSyncing = false
                            clipboardStatusMessage = e.message ?: "Failed to pull screenshot."
                        }
                    }
                }
            }
            is ClipboardPullPlan.FallbackToWebHub -> {
                val snap = WebHubClipboardStore.snapshot()
                if (snap.hasImage) {
                    val copy = snap.imageBytes.copyOf()
                    thread(name = "hub-shot-fallback") {
                        val bmp = decodeBoundedBitmap(copy)
                        mainHandler.post {
                            clipboardSyncing = false
                            laptopScreenshotBytes = copy
                            laptopScreenshotMime = snap.mime
                            laptopScreenshotBitmap = bmp
                            clipboardStatusMessage = "Loaded screenshot from Web Hub (${copy.size / 1024} KB)."
                        }
                    }
                } else {
                    clipboardSyncing = false
                    clipboardStatusMessage = plan.reason
                }
            }
        }
    }

    fun triggerPcSnip() {
        val hubUrl = ensureWebHubStarted()
        val pc = client as? PcInputCapable
        if (pc == null) {
            clipboardStatusMessage = "Connect Wi-Fi Input or Bluetooth HID to trigger Win+Shift+S, or paste via Web Hub ($hubUrl)."
            return
        }
        val res = pc.sendPcKey(PcKey.WIN_SHIFT_S)
        clipboardStatusMessage = if (res is SendResult.NotSupported) {
            res.message
        } else {
            "Triggered Win+Shift+S on PC. Press Ctrl+V on $hubUrl (or tap Pull Laptop Shot) to receive it."
        }
    }

    private data class ScreenshotSelectionSnapshot(
        val phoneBytes: ByteArray?,
        val phoneMime: String,
        val laptopBytes: ByteArray?,
        val laptopMime: String
    )

    private fun captureScreenshotSnapshot(): ScreenshotSelectionSnapshot =
        ScreenshotSelectionSnapshot(
            phoneBytes = phoneScreenshotBytes,
            phoneMime = phoneScreenshotMime,
            laptopBytes = laptopScreenshotBytes,
            laptopMime = laptopScreenshotMime
        )

    private fun hasScreenshotForSource(source: String, snapshot: ScreenshotSelectionSnapshot): Boolean =
        when (source.trim().lowercase()) {
            "phone", "from phone" -> snapshot.phoneBytes?.isNotEmpty() == true
            "laptop", "pc", "from laptop" -> snapshot.laptopBytes?.isNotEmpty() == true
            else -> snapshot.phoneBytes?.isNotEmpty() == true || snapshot.laptopBytes?.isNotEmpty() == true
        }

    /** Worker-thread only: decodes/scales/combines bitmaps off the UI thread from immutable byte snapshots. */
    private fun resolveScreenshotBytesAndMime(
        source: String,
        snapshot: ScreenshotSelectionSnapshot
    ): Pair<ByteArray, String>? {
        val norm = source.trim().lowercase()
        return when (norm) {
            "phone", "from phone" -> snapshot.phoneBytes?.takeIf { it.isNotEmpty() }?.let { it to snapshot.phoneMime }
            "laptop", "pc", "from laptop" -> snapshot.laptopBytes?.takeIf { it.isNotEmpty() }?.let { it to snapshot.laptopMime }
            else -> {
                val pBytes = snapshot.phoneBytes?.takeIf { it.isNotEmpty() }
                val lBytes = snapshot.laptopBytes?.takeIf { it.isNotEmpty() }
                if (pBytes != null && lBytes != null) {
                    val pBmp = decodeBoundedBitmap(pBytes, maxDimension = 1440)
                    val lBmp = decodeBoundedBitmap(lBytes, maxDimension = 1440)
                    if (pBmp != null && lBmp != null) {
                        var pScaled: Bitmap? = null
                        var lScaled: Bitmap? = null
                        var combined: Bitmap? = null
                        try {
                            val targetW = maxOf(pBmp.width, lBmp.width).coerceIn(1, 1440)
                            val pH = ((pBmp.height.toFloat() / pBmp.width.coerceAtLeast(1)) * targetW).roundToInt().coerceAtLeast(1)
                            val lH = ((lBmp.height.toFloat() / lBmp.width.coerceAtLeast(1)) * targetW).roundToInt().coerceAtLeast(1)
                            combined = Bitmap.createBitmap(targetW, pH + lH, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(combined)
                            pScaled = Bitmap.createScaledBitmap(pBmp, targetW, pH, true)
                            lScaled = Bitmap.createScaledBitmap(lBmp, targetW, lH, true)
                            canvas.drawBitmap(pScaled, 0f, 0f, null)
                            canvas.drawBitmap(lScaled, 0f, pH.toFloat(), null)
                            ClipboardImageCodec.encodePngBytes(combined) to "image/png"
                        } finally {
                            if (pScaled != null && pScaled !== pBmp && !pScaled.isRecycled) pScaled.recycle()
                            if (lScaled != null && lScaled !== lBmp && !lScaled.isRecycled) lScaled.recycle()
                            if (!pBmp.isRecycled) pBmp.recycle()
                            if (!lBmp.isRecycled) lBmp.recycle()
                            if (combined != null && !combined.isRecycled) combined.recycle()
                        }
                    } else {
                        if (pBmp != null && !pBmp.isRecycled) pBmp.recycle()
                        if (lBmp != null && !lBmp.isRecycled) lBmp.recycle()
                        pBytes.let { it to snapshot.phoneMime }
                    }
                } else {
                    pBytes?.let { it to snapshot.phoneMime }
                        ?: lBytes?.let { it to snapshot.laptopMime }
                }
            }
        }
    }

    fun sendScreenshotToTarget(source: String = screenshotSourceMode) {
        val snapshot = captureScreenshotSnapshot()
        if (!hasScreenshotForSource(source, snapshot)) {
            clipboardStatusMessage = "Select or pull a screenshot first."
            return
        }
        clipboardSyncing = true
        clipboardStatusMessage = "Syncing screenshot..."
        val hubUrl = ensureWebHubStarted()
        thread(name = "screenshot-send") {
            try {
                val resolved = resolveScreenshotBytesAndMime(source, snapshot)
                if (resolved == null || resolved.first.isEmpty()) {
                    mainHandler.post {
                        clipboardSyncing = false
                        clipboardStatusMessage = "Select or pull a screenshot first."
                    }
                    return@thread
                }
                val (rawBytes, rawMime) = resolved
                WebHubClipboardStore.setImage(rawBytes, rawMime, "Phone")
                var wireBytes = rawBytes
                var wireMime = rawMime
                if (!ClipboardSyncPlanner.isWithinNdjsonImageLimit(rawBytes.size)) {
                    val bmp = decodeBoundedBitmap(rawBytes, maxDimension = 1280)
                    val compressed = bmp?.let {
                        try {
                            ClipboardImageCodec.compressBitmapForNdjson(it)
                        } finally {
                            if (!it.isRecycled) it.recycle()
                        }
                    }
                    if (compressed != null && compressed.isNotEmpty()) {
                        wireBytes = compressed
                        wireMime = "image/jpeg"
                    }
                }

                val wifi = client as? WifiInputController
                val peerConnected = wifi?.isConnected == true
                val caps = wifi?.peerCapabilities.orEmpty()
                val plan = ClipboardSyncPlanner.planPushImage(wireBytes, wireMime, peerConnected, caps, hubUrl)
                val statusMsg = when (plan) {
                    is ClipboardPushPlan.SendProtocolClipboard -> {
                        val res = wifi?.sendClipboardSet(
                            mime = plan.message.mime,
                            text = plan.message.text,
                            imageBase64 = plan.message.imageBase64,
                            sha256 = plan.message.sha256
                        )
                        if (res is SendResult.NotSupported) {
                            "${res.message} Full-res staged on Web Hub ($hubUrl)."
                        } else {
                            "Sent screenshot (${wireBytes.size / 1024} KB) to target & staged on Web Hub."
                        }
                    }
                    is ClipboardPushPlan.FallbackTextAndWebHub -> plan.reason
                    is ClipboardPushPlan.FallbackBluetoothText -> plan.reason
                    is ClipboardPushPlan.StageWebHubOnly -> plan.reason
                }
                mainHandler.post {
                    clipboardSyncing = false
                    clipboardStatusMessage = statusMsg
                }
            } catch (e: Exception) {
                mainHandler.post {
                    clipboardSyncing = false
                    clipboardStatusMessage = e.message ?: "Failed to sync screenshot."
                }
            }
        }
    }

    fun copyScreenshotToPhoneClipboard(source: String = screenshotSourceMode) {
        val snapshot = captureScreenshotSnapshot()
        if (!hasScreenshotForSource(source, snapshot)) {
            clipboardStatusMessage = "No screenshot available to copy."
            return
        }
        clipboardSyncing = true
        thread(name = "copy-shot-phone") {
            try {
                val resolved = resolveScreenshotBytesAndMime(source, snapshot)
                if (resolved == null || resolved.first.isEmpty()) {
                    mainHandler.post {
                        clipboardSyncing = false
                        clipboardStatusMessage = "No screenshot available to copy."
                    }
                    return@thread
                }
                val (bytes, mime) = resolved
                val ok = AndroidClipboardBridge.writeImageBytes(ctx, bytes, mime)
                mainHandler.post {
                    clipboardSyncing = false
                    clipboardStatusMessage = if (ok) {
                        "Copied screenshot to phone clipboard."
                    } else {
                        "Could not copy screenshot to phone clipboard."
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    clipboardSyncing = false
                    clipboardStatusMessage = e.message ?: "Could not copy screenshot to phone clipboard."
                }
            }
        }
    }

    fun saveScreenshot(
        source: String = screenshotSourceMode,
        onSafFallbackNeeded: ((ByteArray, String) -> Unit)? = null
    ) {
        val snapshot = captureScreenshotSnapshot()
        if (!hasScreenshotForSource(source, snapshot)) {
            clipboardStatusMessage = "No screenshot available to save."
            return
        }
        clipboardSyncing = true
        thread(name = "save-screenshot") {
            try {
                val resolved = resolveScreenshotBytesAndMime(source, snapshot)
                if (resolved == null || resolved.first.isEmpty()) {
                    mainHandler.post {
                        clipboardSyncing = false
                        clipboardStatusMessage = "No screenshot available to save."
                    }
                    return@thread
                }
                val (bytes, mime) = resolved
                val res = ScreenshotStorageHelper.saveImageToPictures(
                    context = ctx,
                    bytes = bytes,
                    displayName = "Deckora-${System.currentTimeMillis()}",
                    mimeType = mime
                )
                mainHandler.post {
                    clipboardSyncing = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && res.isSuccess) {
                        clipboardStatusMessage = "Saved screenshot to Pictures/Deckora."
                    } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && onSafFallbackNeeded != null) {
                        onSafFallbackNeeded(bytes, mime)
                    } else if (res.isSuccess) {
                        clipboardStatusMessage = "Saved screenshot to shared cache."
                    } else if (onSafFallbackNeeded != null) {
                        onSafFallbackNeeded(bytes, mime)
                    } else {
                        clipboardStatusMessage = res.exceptionOrNull()?.message ?: "Could not save screenshot."
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    clipboardSyncing = false
                    clipboardStatusMessage = e.message ?: "Could not save screenshot."
                }
            }
        }
    }

    fun writeScreenshotToSafUri(uri: Uri, bytes: ByteArray) {
        clipboardSyncing = true
        thread(name = "saf-save-shot") {
            val err = try {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("Could not open destination stream.")
                null
            } catch (e: Exception) {
                e.message ?: "Failed to save screenshot."
            }
            mainHandler.post {
                clipboardSyncing = false
                clipboardStatusMessage = err ?: "Saved screenshot."
            }
        }
    }

    // ---- R4 Fast File Transfer ----

    fun refreshFileTransferTransports() {
        val btAddr = fileTransferTargetBtAddress.ifBlank { btAddress }
        val wdState = wifiDirectState
        thread(name = "refresh-ft-transports") {
            val snap = FileTransferTransportSelector.inspectSnapshot(
                context = ctx,
                wifiDirectState = wdState,
                btTargetAddress = btAddr
            )
            mainHandler.post {
                transportSnapshot = snap
            }
        }
    }

    fun selectPreferredFileTransport(transport: FileTransportType?) {
        preferredFileTransport = transport
        store.preferredFileTransport = transport
    }

    fun updateFileTransferTargetHost(host: String) {
        fileTransferTargetHost = host
    }

    fun updateFileTransferTargetBtAddress(address: String) {
        fileTransferTargetBtAddress = address
        refreshFileTransferTransports()
    }

    fun ensureFileReceiverAndHubRunning() {
        PcToolsState.refreshLocalIp(ctx)
        PcWebcamService.startWebHub(ctx)
        PcWebcamService.startFileReceiver(ctx)
        refreshFileTransferTransports()
    }

    private fun queryUriMeta(uri: Uri): Triple<String, Long, String> {
        var name = "deckora_file"
        var size = 0L
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        val raw = c.getString(nameIdx)
                        if (!raw.isNullOrBlank()) name = raw
                    }
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                        size = c.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                }
            }
        } catch (_: Exception) {
        }
        val mime = ctx.contentResolver.getType(uri)?.trim().orEmpty().ifEmpty { "application/octet-stream" }
        return Triple(FileTransferProtocol.sanitizeFileName(name), size, mime)
    }

    private fun stageUriToOutgoingCache(uri: Uri, fileName: String, mimeType: String): SelectedTransferFile? {
        val outDir = File(ctx.cacheDir, "shared/outgoing").apply { mkdirs() }
        val destFile = FileTransferProtocol.uniqueDestinationFile(outDir, fileName)
        if (!FileTransferProtocol.isPathInsideDir(outDir, destFile)) return null
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { inp ->
                FileOutputStream(destFile).use { fos ->
                    inp.copyTo(fos, bufferSize = FileTransferProtocol.STREAM_BUFFER_BYTES)
                }
            } ?: return null
            val staged = WebHubFileRegistry.stageFile(
                file = destFile,
                baseDir = outDir,
                fileName = fileName,
                mimeType = mimeType,
                isReceived = false
            )
            SelectedTransferFile(
                uri = uri,
                name = staged.fileName,
                sizeBytes = staged.sizeBytes,
                mimeType = staged.mimeType,
                stagedId = staged.id,
                cachedFile = destFile
            )
        } catch (_: Exception) {
            destFile.delete()
            null
        }
    }

    fun setSelectedTransferFiles(uris: List<Uri>) {
        if (uris.isEmpty()) {
            _selectedTransferFiles = emptyList()
            fileTransferDetail = ""
            return
        }
        fileTransferDetail = "Staging ${uris.size} file(s)..."
        PcToolsState.refreshLocalIp(ctx)
        if (!PcToolsState.webHubRunning) {
            PcWebcamService.startWebHub(ctx)
        }
        thread(name = "stage-transfer-files") {
            val resolved = mutableListOf<SelectedTransferFile>()
            uris.forEach { uri ->
                val (name, _, mime) = queryUriMeta(uri)
                val staged = stageUriToOutgoingCache(uri, name, mime)
                if (staged != null) {
                    resolved.add(staged)
                }
            }
            mainHandler.post {
                _selectedTransferFiles = resolved
                fileTransferDetail = if (resolved.isEmpty()) {
                    "Could not read selected file(s)."
                } else {
                    "Ready: ${resolved.size} file(s) staged (Web Hub: ${PcToolsState.filesUrl()})."
                }
            }
        }
    }

    fun clearSelectedTransferFiles() {
        _selectedTransferFiles.forEach { item ->
            if (item.stagedId.isNotEmpty()) {
                WebHubFileRegistry.remove(item.stagedId)
            }
        }
        _selectedTransferFiles = emptyList()
        fileTransferDetail = ""
    }

    fun cancelFileTransfer() {
        activeFileTransferCancel?.set(true)
        fileTransferInProgress = false
        fileTransferProgress = null
        fileTransferSpeedLabel = ""
        fileTransferDetail = "Transfer cancelled."
    }

    fun sendSelectedFiles(
        targetHostOverride: String = "",
        btAddressOverride: String = "",
        onBluetoothOppFallback: ((Intent) -> Unit)? = null
    ) {
        val items = selectedTransferFiles
        if (items.isEmpty()) {
            fileTransferDetail = "Pick one or more files first."
            return
        }
        if (fileTransferInProgress) return

        val cancelFlag = AtomicBoolean(false)
        activeFileTransferCancel = cancelFlag
        fileTransferInProgress = true
        fileTransferProgress = 0f
        fileTransferSpeedLabel = ""
        fileTransferActiveTransport = null
        fileTransferFallbackNotice = ""
        fileTransferDetail = "Inspecting local transports..."

        PcToolsState.refreshLocalIp(ctx)
        if (!PcToolsState.webHubRunning) {
            PcWebcamService.startWebHub(ctx)
        }

        val btOverrideClean = btAddressOverride.trim()
        val effectiveBtAddr = btOverrideClean.ifEmpty {
            fileTransferTargetBtAddress.trim().ifEmpty { btAddress.trim() }
        }
        val explicitHost = targetHostOverride.trim()
            .ifEmpty { fileTransferTargetHost.trim() }
            .ifEmpty { if (connectionMode == ConnectionMode.WIFI_INPUT) wifiInputHost.trim() else "" }
        val wdState = wifiDirectState
        val pref = preferredFileTransport
        val wifiController = client as? WifiInputController

        thread(name = "fast-file-send") {
            try {
                val snap = FileTransferTransportSelector.inspectSnapshot(
                    context = ctx,
                    wifiDirectState = wdState,
                    btTargetAddress = effectiveBtAddr
                )
                mainHandler.post { transportSnapshot = snap }

                val resolvedHost = explicitHost.ifEmpty {
                    if (snap.wifiDirectConnected) snap.wifiDirectIp else ""
                }
                val canNdjsonOffer = wifiController?.isConnected == true &&
                    wifiController.hasCapability(WifiInputConfig.CAP_FILE_TRANSFER)

                if (resolvedHost.isEmpty() && !canNdjsonOffer && snap.bluetoothPairedTargetAddress.isBlank()) {
                    mainHandler.post {
                        fileTransferInProgress = false
                        fileTransferProgress = null
                        fileTransferDetail = "Staged on Web Hub (${PcToolsState.filesUrl()}). Enter target phone IP, pair Bluetooth, or open link on PC."
                    }
                    return@thread
                }

                val totalFiles = items.size
                var sentCount = 0
                for ((index, item) in items.withIndex()) {
                    if (cancelFlag.get()) break
                    val localFile = item.cachedFile?.takeIf { it.isFile }
                        ?: stageUriToOutgoingCache(item.uri, item.name, item.mimeType)?.cachedFile
                    if (localFile == null || !localFile.isFile) {
                        mainHandler.post {
                            fileTransferDetail = "Skipped unreadable file: ${item.name}"
                        }
                        continue
                    }

                    val result = if (resolvedHost.isNotEmpty() || snap.bluetoothPairedTargetAddress.isNotBlank()) {
                        FileTransferClient.sendWithFallback(
                            context = ctx,
                            snapshot = snap,
                            preferred = pref,
                            targetHost = resolvedHost,
                            tcpPort = FileTransferProtocol.DEFAULT_PORT,
                            file = localFile,
                            fileName = item.name,
                            mimeType = item.mimeType,
                            cancelled = cancelFlag,
                            onAttemptFallback = { failedTransport, err ->
                                mainHandler.post {
                                    fileTransferFallbackNotice = "${failedTransport.label} failed ($err); trying fallback..."
                                }
                            },
                            onProgress = { prog ->
                                val overall = ((index + prog.fraction) / totalFiles.toFloat()).coerceIn(0f, 1f)
                                mainHandler.post {
                                    fileTransferProgress = overall
                                    fileTransferSpeedLabel = formatTransferSpeed(prog.speedBytesPerSec)
                                    fileTransferDetail = "Sending ${item.name} (${index + 1}/$totalFiles) via ${prog.transportLabel}"
                                }
                            }
                        )
                    } else {
                        FileTransferResult(
                            ok = false,
                            fileName = item.name,
                            error = "No direct socket host available"
                        )
                    }

                    val finalResult = if (!result.ok && !cancelFlag.get() && canNdjsonOffer && wifiController != null) {
                        sendFileViaWifiInputNdjson(
                            wifi = wifiController,
                            file = localFile,
                            fileName = item.name,
                            mimeType = item.mimeType,
                            stagedId = item.stagedId,
                            fileIndex = index,
                            totalFiles = totalFiles,
                            cancelled = cancelFlag
                        )
                    } else {
                        result
                    }

                    if (finalResult.ok) {
                        sentCount++
                        mainHandler.post {
                            fileTransferActiveTransport = finalResult.usedTransport
                            fileTransferDetail = "Sent ${item.name} via ${finalResult.usedTransport?.label ?: "Wi-Fi Input"}"
                        }
                    } else if (!cancelFlag.get() && onBluetoothOppFallback != null && snap.bluetoothAvailable && snap.bluetoothEnabled) {
                        val contentUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", localFile)
                        val oppIntent = FileTransferClient.buildBluetoothOppShareIntent(ctx, contentUri, item.mimeType)
                        mainHandler.post {
                            fileTransferFallbackNotice = "Direct transfer failed (${finalResult.error}); opening Bluetooth OPP share."
                            onBluetoothOppFallback(oppIntent)
                        }
                    } else if (!cancelFlag.get()) {
                        mainHandler.post {
                            fileTransferDetail = "Failed ${item.name}: ${finalResult.error}. Web Hub fallback: ${PcToolsState.filesUrl()}"
                        }
                    }
                }

                mainHandler.post {
                    fileTransferInProgress = false
                    if (!cancelFlag.get() && sentCount == totalFiles) {
                        fileTransferProgress = 1f
                        fileTransferDetail = "Sent $sentCount file(s) successfully."
                    } else if (cancelFlag.get()) {
                        fileTransferProgress = null
                        fileTransferDetail = "Transfer cancelled."
                    }
                }
            } finally {
                if (activeFileTransferCancel === cancelFlag) {
                    activeFileTransferCancel = null
                }
            }
        }
    }

    private fun sendFileViaWifiInputNdjson(
        wifi: WifiInputController,
        file: File,
        fileName: String,
        mimeType: String,
        stagedId: String,
        fileIndex: Int,
        totalFiles: Int,
        cancelled: AtomicBoolean
    ): FileTransferResult {
        val transferId = UUID.randomUUID().toString().replace("-", "").take(12)
        val totalBytes = file.length()
        if (totalBytes > 32L * 1024L * 1024L) {
            return FileTransferResult(
                ok = false,
                transferId = transferId,
                fileName = fileName,
                error = "File too large for NDJSON relay; use Web Hub /files."
            )
        }
        val sha = FileTransferProtocol.sha256Hex(file)
        val httpUrl = if (stagedId.isNotEmpty()) "${PcToolsState.webcamUrl()}/download/file?id=$stagedId" else ""
        val chunkSize = WifiInputConfig.DEFAULT_FILE_CHUNK_SIZE
        val accept = wifi.awaitFileAccept(transferId, timeoutMs = 5_000L) {
            wifi.sendFileOffer(
                WifiInputMessage.FileOffer(
                    transferId = transferId,
                    fileName = fileName,
                    mimeType = mimeType,
                    sizeBytes = totalBytes,
                    sha256 = sha,
                    chunkSize = chunkSize,
                    httpUrl = httpUrl
                )
            )
        }
        if (accept == null || !accept.accepted) {
            return FileTransferResult(
                ok = false,
                transferId = transferId,
                fileName = fileName,
                error = accept?.reason?.ifBlank { "Peer rejected file offer" } ?: "Peer did not accept file offer"
            )
        }

        val buf = ByteArray(chunkSize)
        var seq = 0
        var offset = 0L
        val startNs = System.nanoTime()
        file.inputStream().use { inp ->
            while (true) {
                if (cancelled.get()) {
                    return FileTransferResult(ok = false, transferId = transferId, fileName = fileName, bytesTransferred = offset, error = "Transfer cancelled")
                }
                val n = inp.read(buf)
                if (n <= 0) break
                val slice = if (n == buf.size) buf else buf.copyOf(n)
                val b64 = Base64.getEncoder().encodeToString(slice)
                val sendRes = wifi.sendFileChunk(
                    WifiInputMessage.FileChunk(
                        transferId = transferId,
                        seq = seq++,
                        offset = offset,
                        dataBase64 = b64
                    )
                )
                if (sendRes is SendResult.NotSupported) {
                    return FileTransferResult(ok = false, transferId = transferId, fileName = fileName, bytesTransferred = offset, error = sendRes.message)
                }
                offset += n
                val elapsedSec = ((System.nanoTime() - startNs).coerceAtLeast(1L)) / 1_000_000_000.0
                val speed = (offset / elapsedSec).toLong().coerceAtLeast(0L)
                val frac = if (totalBytes > 0L) (offset.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 1f
                val overall = ((fileIndex + frac) / totalFiles.toFloat()).coerceIn(0f, 1f)
                mainHandler.post {
                    fileTransferProgress = overall
                    fileTransferSpeedLabel = formatTransferSpeed(speed)
                    fileTransferDetail = "Sending $fileName (${fileIndex + 1}/$totalFiles) via Wi-Fi Input"
                }
            }
        }
        wifi.sendFileComplete(WifiInputMessage.FileComplete(transferId = transferId, ok = true, sha256 = sha))
        val complete = wifi.awaitFileComplete(transferId, timeoutMs = 15_000L)
        return if (complete?.ok == true) {
            FileTransferResult(
                ok = true,
                transferId = transferId,
                fileName = fileName,
                bytesTransferred = offset,
                sha256 = complete.sha256.ifBlank { sha },
                usedTransport = FileTransportType.LAN_WIFI
            )
        } else {
            FileTransferResult(
                ok = false,
                transferId = transferId,
                fileName = fileName,
                bytesTransferred = offset,
                error = complete?.error?.ifBlank { "Peer did not confirm file completion" } ?: "Timed out waiting for file completion"
            )
        }
    }

    // ---- R5 Settings Invite & Share ----

    fun refreshInviteConnectivity() {
        isOnlineForInvite = NetworkConnectivityChecker.isInternetAvailable(ctx)
    }

    fun currentInviteSharePlan(): InviteSharePlan {
        refreshInviteConnectivity()
        return InviteSharePlanner.plan(isOnlineForInvite, currentVersion())
    }

    fun buildOnlineInviteShareIntent(): Intent {
        val plan = InviteSharePlanner.plan(isInternetAvailable = true, appVersion = currentVersion())
        return ApkShareHelper.buildOnlineShareIntent(plan.shareMessage)
    }

    fun buildOpenReleasesIntent(): Intent =
        ApkShareHelper.buildOpenReleasesIntent()

    fun prepareOfflineApkShare(onIntentReady: (Intent?) -> Unit) {
        if (preparingOfflineApk) return
        preparingOfflineApk = true
        inviteShareStatus = "Preparing Deckora APK for offline transfer..."
        PcToolsState.refreshLocalIp(ctx)
        if (!PcToolsState.webHubRunning) {
            PcWebcamService.startWebHub(ctx)
        }
        viewModelScope.launch {
            val shareIntent = withContext(Dispatchers.IO) {
                val apkFile = ApkShareHelper.prepareApkForSharing(ctx, currentVersion())
                if (apkFile != null) {
                    val uri = ApkShareHelper.getApkContentUri(ctx, apkFile)
                    ApkShareHelper.buildOfflineShareIntent(ctx, uri, preferBluetooth = true)
                } else {
                    null
                }
            }
            preparingOfflineApk = false
            inviteShareStatus = if (shareIntent != null) {
                "APK ready for Bluetooth or local HTTP (${PcToolsState.webcamUrl()}/download/deckora.apk)."
            } else {
                "Could not export APK; share ${PcToolsState.webcamUrl()}/download/deckora.apk over local Wi-Fi."
            }
            onIntentReady(shareIntent)
        }
    }

    override fun onCleared() {
        if (clipListenerRegistered) {
            try {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                cm?.removePrimaryClipChangedListener(primaryClipChangedListener)
            } catch (_: Exception) {
            }
            clipListenerRegistered = false
        }
        clipboardStoreUnsubscribe?.invoke()
        clipboardStoreUnsubscribe = null
        fileRegistryUnsubscribe?.invoke()
        fileRegistryUnsubscribe = null
        activeFileTransferCancel?.set(true)
        store.removeForceRotateListener(forceRotatePrefListener)
        if (usbReceiverRegistered) {
            try {
                ctx.unregisterReceiver(usbPermissionReceiver)
            } catch (_: RuntimeException) {
            }
            usbReceiverRegistered = false
        }
        if (userPresentReceiverRegistered) {
            try {
                ctx.unregisterReceiver(userPresentReceiver)
            } catch (_: RuntimeException) {
            }
            userPresentReceiverRegistered = false
        }
        learningReceiver.cancelCapture()
        dongleMonitor.stop()
        wifiDirectManager.unregister()
        scanner.stop()
        client?.close()
    }

    companion object {
        fun resolveIrProfile(category: ApplianceCategory, savedProfileId: String?): IrProfile =
            savedProfileId?.let { IrDatabase.findProfile(it) }
                ?.takeIf { it.category == category }
                ?: IrDatabase.defaultProfile(category)

        fun tvProfileForBrand(brand: Brand): IrProfile =
            IrDatabase.profilesFor(ApplianceCategory.TV).firstOrNull {
                it.id == brand.irBrandId || it.id == "tv_${brand.irBrandId}"
            } ?: IrDatabase.defaultProfile(ApplianceCategory.TV)

        fun isStatusConnected(status: String): Boolean =
            status == "Paired" || status == "IR ready"

        fun supportsPcInputForMode(mode: ConnectionMode): Boolean =
            mode == ConnectionMode.BLUETOOTH || mode == ConnectionMode.WIFI_INPUT

        fun shouldAutoConnect(
            mode: ConnectionMode,
            ip: String,
            btAddress: String,
            wifiInputHost: String = "",
            wifiInputRemoteEndpoint: String = ""
        ): Boolean = when (mode) {
            ConnectionMode.WIFI -> ip.isNotBlank()
            ConnectionMode.WIFI_INPUT -> wifiInputHost.isNotBlank() || wifiInputRemoteEndpoint.isNotBlank()
            ConnectionMode.BLUETOOTH -> btAddress.isNotBlank()
            ConnectionMode.IR -> true
        }

        fun nextAcTemp(current: Int, delta: Int): Int =
            (current + delta).coerceIn(AC_TEMP_MIN, AC_TEMP_MAX)

        fun nextAcMode(current: AcMode): AcMode {
            val values = AcMode.values()
            return values[(current.ordinal + 1) % values.size]
        }

        fun nextAcFanSpeed(current: AcFanSpeed): AcFanSpeed {
            val values = AcFanSpeed.values()
            return values[(current.ordinal + 1) % values.size]
        }

        fun irOnlyNotice(brand: Brand): String =
            "${brand.label} uses IR Blaster mode. Switch Connection mode to IR Blaster (or choose Android / Google TV for Android models)."

        fun wifiConnectError(brand: Brand, address: String): Pair<String, String>? = when {
            !brand.supportsWifi -> "IR mode required" to irOnlyNotice(brand)
            address.trim().isEmpty() -> "Enter the TV address in Settings" to ""
            else -> null
        }

        fun inferInitialApplianceOption(
            mode: ConnectionMode,
            irCategory: ApplianceCategory,
            wifiInputTarget: WifiInputTarget
        ): RemoteApplianceOption = when (mode) {
            ConnectionMode.WIFI -> RemoteApplianceOption.SMART_TV
            ConnectionMode.WIFI_INPUT -> if (wifiInputTarget == WifiInputTarget.ANDROID) {
                RemoteApplianceOption.ANDROID_DEVICE
            } else {
                RemoteApplianceOption.PC_LAPTOP
            }
            ConnectionMode.BLUETOOTH -> RemoteApplianceOption.PC_LAPTOP
            ConnectionMode.IR -> RemoteApplianceOption.fromIrCategory(irCategory)
        }

        fun formatTransferSpeed(bytesPerSec: Long): String = when {
            bytesPerSec <= 0L -> ""
            bytesPerSec >= 1024L * 1024L -> "%.1f MB/s".format(bytesPerSec / (1024.0 * 1024.0))
            bytesPerSec >= 1024L -> "${bytesPerSec / 1024L} KB/s"
            else -> "$bytesPerSec B/s"
        }
    }
}
