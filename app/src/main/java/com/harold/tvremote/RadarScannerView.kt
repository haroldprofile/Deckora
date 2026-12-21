package com.harold.tvremote

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

enum class RadarDeviceKind(val badge: String) {
    WIFI_TV("TV"),
    WIFI_INPUT_PC("PC"),
    WIFI_INPUT_PHONE("Phone"),
    WIFI_DIRECT("P2P"),
    BLUETOOTH("BT");

    fun toDeviceIconKind(): DeviceIconKind = when (this) {
        WIFI_TV -> DeviceIconKind.TV
        WIFI_INPUT_PC -> DeviceIconKind.PC_LAPTOP
        WIFI_INPUT_PHONE -> DeviceIconKind.PHONE
        WIFI_DIRECT -> DeviceIconKind.WIFI_DIRECT
        BLUETOOTH -> DeviceIconKind.BLUETOOTH
    }
}

enum class RadarCategoryFilter(val label: String) {
    ALL("All"),
    WIFI_TV("TVs"),
    PC_INPUT("PC/Input"),
    BLUETOOTH("Bluetooth");

    companion object {
        fun fromName(raw: String?): RadarCategoryFilter =
            values().firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: ALL
    }
}

data class RadarFilterOptions(
    val showPaired: Boolean = true,
    val showAvailable: Boolean = true,
    val categoryFilter: RadarCategoryFilter = RadarCategoryFilter.ALL
)

data class RadarDeviceNode(
    val id: String,
    val label: String,
    val subtitle: String,
    val kind: RadarDeviceKind,
    val address: String,
    val port: Int = 0,
    val isActive: Boolean = false,
    val isPaired: Boolean = false
)

data class RadarPartitionedDevices(
    val paired: List<RadarDeviceNode>,
    val available: List<RadarDeviceNode>,
    val radarNodes: List<RadarDeviceNode>
)

object RadarScannerLogic {
    fun buildNodes(
        wifiTvs: List<FoundTv>,
        inputPeers: List<DiscoveredPcPeer>,
        p2pPeers: List<WifiDirectPeer>,
        btDevices: List<Pair<String, String>>,
        activeHost: String,
        activeBtAddress: String
    ): List<RadarDeviceNode> {
        val nodes = mutableListOf<RadarDeviceNode>()
        wifiTvs.forEach { tv ->
            nodes.add(
                RadarDeviceNode(
                    id = "tv:${tv.host}",
                    label = tv.name.ifBlank { tv.host },
                    subtitle = tv.host,
                    kind = RadarDeviceKind.WIFI_TV,
                    address = tv.host,
                    isActive = activeHost == tv.host
                )
            )
        }
        inputPeers.forEach { peer ->
            val kind = if (peer.role.equals("pc", ignoreCase = true)) {
                RadarDeviceKind.WIFI_INPUT_PC
            } else {
                RadarDeviceKind.WIFI_INPUT_PHONE
            }
            nodes.add(
                RadarDeviceNode(
                    id = "input:${peer.ip}",
                    label = peer.name.ifBlank { peer.ip },
                    subtitle = "${peer.ip}:${peer.inputPort}",
                    kind = kind,
                    address = peer.ip,
                    port = peer.inputPort,
                    isActive = activeHost == peer.ip
                )
            )
        }
        p2pPeers.forEach { p2p ->
            nodes.add(
                RadarDeviceNode(
                    id = "p2p:${p2p.deviceAddress}",
                    label = p2p.deviceName.ifBlank { p2p.deviceAddress },
                    subtitle = if (p2p.isGroupOwner) "Wi-Fi Direct GO" else "Wi-Fi Direct",
                    kind = RadarDeviceKind.WIFI_DIRECT,
                    address = p2p.deviceAddress
                )
            )
        }
        btDevices.forEach { (name, addr) ->
            nodes.add(
                RadarDeviceNode(
                    id = "bt:$addr",
                    label = name.ifBlank { addr },
                    subtitle = addr,
                    kind = RadarDeviceKind.BLUETOOTH,
                    address = addr,
                    isActive = activeBtAddress.equals(addr, ignoreCase = true)
                )
            )
        }
        return nodes
    }

    fun matchesCategory(kind: RadarDeviceKind, filter: RadarCategoryFilter): Boolean = when (filter) {
        RadarCategoryFilter.ALL -> true
        RadarCategoryFilter.WIFI_TV -> kind == RadarDeviceKind.WIFI_TV
        RadarCategoryFilter.PC_INPUT -> kind == RadarDeviceKind.WIFI_INPUT_PC ||
            kind == RadarDeviceKind.WIFI_INPUT_PHONE ||
            kind == RadarDeviceKind.WIFI_DIRECT
        RadarCategoryFilter.BLUETOOTH -> kind == RadarDeviceKind.BLUETOOTH
    }

    fun partitionDevices(
        wifiTvs: List<FoundTv>,
        inputPeers: List<DiscoveredPcPeer>,
        p2pPeers: List<WifiDirectPeer>,
        pairedBtDevices: List<BluetoothDiscoveredDevice>,
        availableBtDevices: List<BluetoothDiscoveredDevice>,
        savedDevices: List<SavedDevice> = emptyList(),
        activeHost: String = "",
        activeBtAddress: String = "",
        options: RadarFilterOptions = RadarFilterOptions()
    ): RadarPartitionedDevices {
        val cleanActiveHost = activeHost.trim()
        val cleanActiveBt = BluetoothDiscoveryLogic.normalizeMac(activeBtAddress)

        val pairedAll = mutableListOf<RadarDeviceNode>()
        val pairedWifiTvHosts = mutableSetOf<String>()
        val pairedInputHosts = mutableSetOf<String>()
        val pairedBtMacs = mutableSetOf<String>()

        pairedBtDevices.forEach { bt ->
            val mac = BluetoothDiscoveryLogic.normalizeMac(bt.address)
            if (mac.isEmpty() || !pairedBtMacs.add(mac)) return@forEach
            pairedAll.add(
                RadarDeviceNode(
                    id = "bt:$mac",
                    label = bt.name.ifBlank { mac },
                    subtitle = mac,
                    kind = RadarDeviceKind.BLUETOOTH,
                    address = mac,
                    isActive = cleanActiveBt == mac,
                    isPaired = true
                )
            )
        }

        savedDevices.forEach { saved ->
            when (saved.type) {
                SavedDeviceType.WIFI_TV -> {
                    val host = saved.host.trim()
                    if (host.isNotEmpty() && pairedWifiTvHosts.add(host)) {
                        pairedAll.add(
                            RadarDeviceNode(
                                id = "saved:${saved.id}",
                                label = saved.name.ifBlank { host },
                                subtitle = "${saved.brand?.label ?: "Wi-Fi TV"} · $host",
                                kind = RadarDeviceKind.WIFI_TV,
                                address = host,
                                isActive = cleanActiveHost == host,
                                isPaired = true
                            )
                        )
                    }
                }
                SavedDeviceType.WIFI_INPUT -> {
                    val host = saved.host.trim().ifEmpty { saved.remoteEndpoint.trim() }
                    if (host.isNotEmpty() && pairedInputHosts.add(host)) {
                        val isP2p = saved.id.startsWith("winput:p2p:")
                        val kind = when {
                            isP2p -> RadarDeviceKind.WIFI_DIRECT
                            saved.inputTarget == WifiInputTarget.ANDROID -> RadarDeviceKind.WIFI_INPUT_PHONE
                            else -> RadarDeviceKind.WIFI_INPUT_PC
                        }
                        val sub = when {
                            isP2p -> "Wi-Fi Direct · $host"
                            saved.inputTarget == WifiInputTarget.ANDROID ->
                                "Phone · ${saved.host.ifBlank { saved.remoteEndpoint }}"
                            saved.host.isNotBlank() -> "${saved.host.trim()}:${saved.port}"
                            else -> saved.remoteEndpoint.trim()
                        }
                        pairedAll.add(
                            RadarDeviceNode(
                                id = "saved:${saved.id}",
                                label = saved.name.ifBlank { host },
                                subtitle = sub,
                                kind = kind,
                                address = host,
                                port = saved.port,
                                isActive = cleanActiveHost == host,
                                isPaired = true
                            )
                        )
                    }
                }
                SavedDeviceType.BLUETOOTH_HID -> {
                    val mac = BluetoothDiscoveryLogic.normalizeMac(saved.btAddress)
                    if (mac.isNotEmpty() && pairedBtMacs.add(mac)) {
                        pairedAll.add(
                            RadarDeviceNode(
                                id = "bt:$mac",
                                label = saved.name.ifBlank { mac },
                                subtitle = mac,
                                kind = RadarDeviceKind.BLUETOOTH,
                                address = mac,
                                isActive = cleanActiveBt == mac,
                                isPaired = true
                            )
                        )
                    }
                }
                SavedDeviceType.CUSTOM_IR -> Unit
            }
        }

        val availableAll = mutableListOf<RadarDeviceNode>()
        val seenAvailableTvHosts = mutableSetOf<String>()
        wifiTvs.forEach { tv ->
            val host = tv.host.trim()
            if (host.isEmpty() || host in pairedWifiTvHosts || !seenAvailableTvHosts.add(host)) return@forEach
            availableAll.add(
                RadarDeviceNode(
                    id = "tv:$host",
                    label = tv.name.ifBlank { host },
                    subtitle = host,
                    kind = RadarDeviceKind.WIFI_TV,
                    address = host,
                    isActive = cleanActiveHost == host,
                    isPaired = false
                )
            )
        }

        val seenAvailableInputHosts = mutableSetOf<String>()
        inputPeers.forEach { peer ->
            val host = peer.ip.trim()
            if (host.isEmpty() || host in pairedInputHosts || !seenAvailableInputHosts.add(host)) return@forEach
            val kind = if (peer.role.equals("pc", ignoreCase = true)) {
                RadarDeviceKind.WIFI_INPUT_PC
            } else {
                RadarDeviceKind.WIFI_INPUT_PHONE
            }
            availableAll.add(
                RadarDeviceNode(
                    id = "input:$host",
                    label = peer.name.ifBlank { host },
                    subtitle = "$host:${peer.inputPort}",
                    kind = kind,
                    address = host,
                    port = peer.inputPort,
                    isActive = cleanActiveHost == host,
                    isPaired = false
                )
            )
        }

        val seenP2pMacs = mutableSetOf<String>()
        p2pPeers.forEach { p2p ->
            val mac = BluetoothDiscoveryLogic.normalizeMac(p2p.deviceAddress)
            if (mac.isEmpty() || !seenP2pMacs.add(mac)) return@forEach
            availableAll.add(
                RadarDeviceNode(
                    id = "p2p:${p2p.deviceAddress}",
                    label = p2p.deviceName.ifBlank { p2p.deviceAddress },
                    subtitle = if (p2p.isGroupOwner) "Wi-Fi Direct GO" else "Wi-Fi Direct",
                    kind = RadarDeviceKind.WIFI_DIRECT,
                    address = p2p.deviceAddress,
                    isPaired = false
                )
            )
        }

        BluetoothDiscoveryLogic.mergeAndFilterAvailable(availableBtDevices, pairedBtMacs).forEach { bt ->
            val mac = BluetoothDiscoveryLogic.normalizeMac(bt.address)
            availableAll.add(
                RadarDeviceNode(
                    id = "bt:$mac",
                    label = bt.name.ifBlank { mac },
                    subtitle = if (bt.rssi != null) "$mac · ${bt.rssi} dBm" else mac,
                    kind = RadarDeviceKind.BLUETOOTH,
                    address = mac,
                    isActive = false,
                    isPaired = false
                )
            )
        }

        val pairedFiltered = if (options.showPaired) {
            pairedAll.filter { matchesCategory(it.kind, options.categoryFilter) }
        } else {
            emptyList()
        }
        val availableFiltered = if (options.showAvailable) {
            availableAll.filter { matchesCategory(it.kind, options.categoryFilter) }
        } else {
            emptyList()
        }
        val radarNodes = pairedFiltered + availableFiltered

        return RadarPartitionedDevices(
            paired = pairedFiltered,
            available = availableFiltered,
            radarNodes = radarNodes
        )
    }

    /** Normalized polar coordinates `(dxFrac, dyFrac)` in `[-0.82, 0.82]` around radar center. */
    fun nodePolarOffset(index: Int, total: Int): Pair<Float, Float> {
        val safeTotal = total.coerceAtLeast(1)
        val angleDeg = -60.0 + (360.0 / safeTotal) * index
        val rad = angleDeg * (PI / 180.0)
        val ringFraction = if (index % 2 == 0) 0.56f else 0.78f
        return (cos(rad).toFloat() * ringFraction) to (sin(rad).toFloat() * ringFraction)
    }
}

/**
 * Animated Radar Device Scanner with concentric rings, rotating [DpadGlow] sector sweep,
 * glassmorphic category & visibility filters, collapsible Paired vs. Available sections,
 * and automated Bluetooth enable + discovery flow.
 */
@SuppressLint("MissingPermission")
@Composable
fun RadarScannerView(
    vm: RemoteViewModel,
    modifier: Modifier = Modifier,
    onDeviceConnected: (() -> Unit)? = null
) {
    val ctx = LocalContext.current
    val palette = LocalTvPalette.current
    val isDark = palette.isDark
    val glow = palette.dpadGlow
    val borderColor = GlassBorder

    val store = remember(ctx) { AppStore(ctx) }
    val btDiscovery = remember(ctx) { BluetoothDiscoveryController(ctx) }
    val btScanState by btDiscovery.state.collectAsState()

    var manualIp by remember { mutableStateOf("") }
    var filterOptions by remember(store) {
        mutableStateOf(
            RadarFilterOptions(
                showPaired = store.radarShowPaired,
                showAvailable = store.radarShowAvailable,
                categoryFilter = RadarCategoryFilter.fromName(store.radarCategoryFilter)
            )
        )
    }
    var pairedExpanded by rememberSaveable { mutableStateOf(false) }
    var availableExpanded by rememberSaveable { mutableStateOf(false) }
    var btNonFatalNotice by remember { mutableStateOf("") }

    fun updateFilterOptions(next: RadarFilterOptions) {
        filterOptions = next
        store.radarShowPaired = next.showPaired
        store.radarShowAvailable = next.showAvailable
        store.radarCategoryFilter = next.categoryFilter.name
    }

    DisposableEffect(btDiscovery) {
        btDiscovery.onDeviceBonded = { bondedAddress ->
            btDiscovery.prepareForConnect()
            vm.selectMode(ConnectionMode.BLUETOOTH)
            vm.selectBluetoothDevice(bondedAddress)
            vm.connect()
            onDeviceConnected?.invoke()
        }
        btDiscovery.refresh()
        onDispose {
            btDiscovery.onDeviceBonded = null
            btDiscovery.dispose()
        }
    }

    val p2pPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.startWifiDirectDiscovery()
    }

    fun startWifiAndP2pScan() {
        vm.scan()
        vm.scanWifiInputPeers()
        val missingP2p = vm.wifiDirectMissingPermissions()
        if (missingP2p.isEmpty()) {
            vm.startWifiDirectDiscovery()
        }
    }

    val btEnableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            btNonFatalNotice = ""
            btDiscovery.startDiscoveryAfterEnable()
        } else {
            btNonFatalNotice = "Bluetooth remained off — scanning Wi-Fi & Wi-Fi Direct devices only."
        }
        startWifiAndP2pScan()
    }

    val btPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        when (btDiscovery.planScan()) {
            BtScanStep.READY_TO_SCAN -> {
                btNonFatalNotice = ""
                btDiscovery.startDiscoveryAfterEnable()
                startWifiAndP2pScan()
            }
            BtScanStep.REQUEST_ENABLE_BT -> {
                btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            }
            BtScanStep.REQUEST_PERMISSIONS -> {
                btNonFatalNotice = "Bluetooth scan permission denied — scanning Wi-Fi & Wi-Fi Direct devices only."
                startWifiAndP2pScan()
            }
            BtScanStep.UNSUPPORTED_NO_ADAPTER -> {
                btNonFatalNotice = "Bluetooth unavailable — scanning Wi-Fi & Wi-Fi Direct devices only."
                startWifiAndP2pScan()
            }
        }
    }

    fun triggerFullScan() {
        availableExpanded = true
        btDiscovery.refresh()
        when (btDiscovery.planScan()) {
            BtScanStep.READY_TO_SCAN -> {
                btNonFatalNotice = ""
                btDiscovery.startDiscoveryAfterEnable()
                startWifiAndP2pScan()
            }
            BtScanStep.REQUEST_PERMISSIONS -> {
                val missing = BluetoothSupport.missingScanPermissions(ctx)
                if (missing.isNotEmpty()) {
                    btPermLauncher.launch(missing.toTypedArray())
                } else {
                    startWifiAndP2pScan()
                }
            }
            BtScanStep.REQUEST_ENABLE_BT -> {
                btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            }
            BtScanStep.UNSUPPORTED_NO_ADAPTER -> {
                btNonFatalNotice = "Bluetooth unavailable — scanning Wi-Fi & Wi-Fi Direct devices only."
                startWifiAndP2pScan()
            }
        }
    }

    val activeHost = if (vm.connectionMode == ConnectionMode.WIFI_INPUT) vm.wifiInputHost else vm.ip
    val partitioned = remember(
        vm.found.toList(),
        vm.wifiInputDiscoveredPeers,
        vm.wifiDirectState.peers,
        btScanState.pairedDevices,
        btScanState.availableDevices,
        vm.savedDevices.toList(),
        activeHost,
        vm.btAddress,
        filterOptions
    ) {
        RadarScannerLogic.partitionDevices(
            wifiTvs = vm.found.toList(),
            inputPeers = vm.wifiInputDiscoveredPeers,
            p2pPeers = vm.wifiDirectState.peers,
            pairedBtDevices = btScanState.pairedDevices,
            availableBtDevices = btScanState.availableDevices,
            savedDevices = vm.savedDevices.toList(),
            activeHost = activeHost,
            activeBtAddress = vm.btAddress,
            options = filterOptions
        )
    }

    val isSearching = vm.scanning ||
        vm.scanningWifiInputPeers ||
        btScanState.scanning ||
        vm.wifiDirectState.phase == WifiDirectPhase.DISCOVERING ||
        vm.wifiDirectState.phase == WifiDirectPhase.CONNECTING

    LaunchedEffect(isSearching, partitioned.available.size) {
        if (isSearching || btScanState.availableDevices.isNotEmpty()) {
            availableExpanded = true
        }
    }

    val transition = rememberInfiniteTransition(label = "radarSweep")
    val sweepAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isSearching) 2200 else 5600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radarAngle"
    )

    fun activateNode(node: RadarDeviceNode) {
        if (node.id.startsWith("saved:")) {
            val savedId = node.id.removePrefix("saved:")
            val saved = vm.savedDevices.firstOrNull { it.id == savedId }
            if (saved != null) {
                if (saved.type == SavedDeviceType.BLUETOOTH_HID) {
                    btDiscovery.prepareForConnect()
                }
                vm.selectAndConnectSavedDevice(saved)
                onDeviceConnected?.invoke()
                return
            }
        }
        when (node.kind) {
            RadarDeviceKind.WIFI_TV -> {
                vm.selectMode(ConnectionMode.WIFI)
                vm.updateIp(node.address)
                vm.connect()
                onDeviceConnected?.invoke()
            }
            RadarDeviceKind.WIFI_INPUT_PC,
            RadarDeviceKind.WIFI_INPUT_PHONE -> {
                vm.selectMode(ConnectionMode.WIFI_INPUT)
                vm.selectWifiInputTransport(WifiInputTransport.LOCAL_WIFI)
                vm.selectWifiInputTarget(
                    if (node.kind == RadarDeviceKind.WIFI_INPUT_PC) WifiInputTarget.PC else WifiInputTarget.ANDROID
                )
                vm.updateWifiInputHost(node.address)
                if (node.port > 0) vm.updateWifiInputPort(node.port)
                vm.connect()
                onDeviceConnected?.invoke()
            }
            RadarDeviceKind.WIFI_DIRECT -> {
                val peer = vm.wifiDirectState.peers.firstOrNull { it.deviceAddress == node.address }
                if (peer != null) {
                    vm.selectMode(ConnectionMode.WIFI_INPUT)
                    vm.selectWifiInputTransport(WifiInputTransport.WIFI_DIRECT)
                    vm.connectWifiDirectPeer(peer, isReceiverRole = false)
                }
            }
            RadarDeviceKind.BLUETOOTH -> {
                if (node.isPaired) {
                    btDiscovery.prepareForConnect()
                    vm.selectMode(ConnectionMode.BLUETOOTH)
                    vm.selectBluetoothDevice(node.address)
                    vm.connect()
                    onDeviceConnected?.invoke()
                } else {
                    btDiscovery.pairDevice(node.address)
                }
            }
        }
    }

    Card3D(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 28.dp,
        elevated = true,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (partitioned.radarNodes.isEmpty()) {
                        "Radar Device Scanner"
                    } else {
                        "Devices Found (${partitioned.radarNodes.size})"
                    },
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when {
                        isSearching -> "Scanning Wi-Fi TVs, PCs, Phones, P2P & Bluetooth..."
                        partitioned.radarNodes.isNotEmpty() -> "Tap any radar node or expand lists below"
                        else -> "Tap Scan to discover nearby TVs, PCs & Bluetooth devices"
                    },
                    color = TextDim,
                    fontSize = 12.sp
                )
            }
            Badge3D(
                text = if (isSearching) "SCANNING" else "${partitioned.radarNodes.size} READY",
                tone = if (isSearching) glow else Good
            )
        }

        // Glassmorphic Category Filter Chips + Paired/Available Visibility Toggles
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RadarCategoryFilter.values().forEach { category ->
                    val selected = filterOptions.categoryFilter == category
                    RadarFilterChip(
                        label = category.label,
                        selected = selected,
                        glowColor = glow
                    ) {
                        updateFilterOptions(filterOptions.copy(categoryFilter = category))
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RadarFilterChip(
                    label = if (filterOptions.showPaired) "Paired: Shown" else "Paired: Hidden",
                    selected = filterOptions.showPaired,
                    glowColor = Good
                ) {
                    updateFilterOptions(filterOptions.copy(showPaired = !filterOptions.showPaired))
                }
                RadarFilterChip(
                    label = if (filterOptions.showAvailable) "Available: Shown" else "Available: Hidden",
                    selected = filterOptions.showAvailable,
                    glowColor = glow
                ) {
                    updateFilterOptions(filterOptions.copy(showAvailable = !filterOptions.showAvailable))
                }
            }
        }

        // Animated Radar Canvas + clickable floating nodes
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp),
            contentAlignment = Alignment.Center
        ) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val wPx = with(density) { maxWidth.toPx() }
            val hPx = with(density) { maxHeight.toPx() }
            val radiusPx = minOf(wPx, hPx) * 0.44f

            Canvas(modifier = Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val maxR = minOf(size.width, size.height) * 0.44f

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glow.copy(alpha = if (isDark) 0.16f else 0.10f), Color.Transparent),
                        center = c,
                        radius = maxR * 1.15f
                    ),
                    radius = maxR * 1.15f,
                    center = c
                )

                rotate(degrees = sweepAngle, pivot = c) {
                    drawCircle(
                        brush = Brush.sweepGradient(
                            0.0f to Color.Transparent,
                            0.72f to Color.Transparent,
                            0.94f to glow.copy(alpha = if (isSearching) 0.34f else 0.16f),
                            1.0f to glow.copy(alpha = if (isSearching) 0.65f else 0.28f),
                            center = c
                        ),
                        radius = maxR,
                        center = c
                    )
                }

                val ringFractions = listOf(0.38f, 0.68f, 0.96f)
                ringFractions.forEachIndexed { idx, frac ->
                    val dash = if (idx == 1) PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f) else null
                    drawCircle(
                        color = if (idx == 2) glow.copy(alpha = 0.42f) else borderColor.copy(alpha = if (isDark) 0.30f else 0.65f),
                        radius = maxR * frac,
                        center = c,
                        style = Stroke(width = 1.2.dp.toPx(), pathEffect = dash)
                    )
                }

                val axisColor = borderColor.copy(alpha = if (isDark) 0.25f else 0.55f)
                drawLine(axisColor, Offset(c.x - maxR, c.y), Offset(c.x + maxR, c.y), 1.dp.toPx())
                drawLine(axisColor, Offset(c.x, c.y - maxR), Offset(c.x, c.y + maxR), 1.dp.toPx())

                for (i in 0 until 12) {
                    val deg = i * 30.0
                    val rad = deg * (PI / 180.0)
                    val rStart = maxR * 0.91f
                    val rEnd = maxR * 1.03f
                    drawLine(
                        color = glow.copy(alpha = if (i % 3 == 0) 0.75f else 0.35f),
                        start = Offset(c.x + (cos(rad) * rStart).toFloat(), c.y + (sin(rad) * rStart).toFloat()),
                        end = Offset(c.x + (cos(rad) * rEnd).toFloat(), c.y + (sin(rad) * rEnd).toFloat()),
                        strokeWidth = if (i % 3 == 0) 2.dp.toPx() else 1.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }

            GlassCircleButton(
                onClick = { triggerFullScan() },
                size = 54.dp,
                glowColor = glow,
                accentFill = true,
                contentDescription = "Scan for devices"
            ) { tint ->
                GlassIconCast(tint = tint, modifier = Modifier.size(22.dp))
            }

            val radarRingNodes = partitioned.radarNodes.take(6)
            radarRingNodes.forEachIndexed { idx, node ->
                val (fx, fy) = RadarScannerLogic.nodePolarOffset(idx, radarRingNodes.size)
                val dx = (fx * radiusPx).roundToInt()
                val dy = (fy * radiusPx).roundToInt()
                val nodeShape = RoundedCornerShape(50)
                val nodeBg = if (node.isActive) palette.primaryContainer else palette.panelElevated
                val nodeBorder = if (node.isActive) palette.accent else palette.borderSubtle
                val nodeText = if (node.isActive) palette.onPrimaryContainer else palette.textMain
                val nodeIconTint = if (node.isActive) palette.onPrimaryContainer else palette.accent
                Row(
                    modifier = Modifier
                        .offset { IntOffset(dx, dy) }
                        .clip(nodeShape)
                        .background(nodeBg, nodeShape)
                        .border(
                            width = if (node.isActive) 1.5.dp else 1.dp,
                            color = nodeBorder,
                            shape = nodeShape
                        )
                        .clickable(role = Role.Button) { activateNode(node) }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    DeviceTypeIcon(
                        kind = node.kind.toDeviceIconKind(),
                        tint = nodeIconTint,
                        modifier = Modifier.size(13.dp),
                        contentDescription = node.kind.toDeviceIconKind().contentDescription
                    )
                    Text(
                        text = node.label,
                        color = nodeText,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 92.dp)
                    )
                }
            }
        }

        // Animated scan progress banner while scanning + non-fatal Bluetooth notice
        val statusHint = when {
            btScanState.statusMessage.isNotBlank() -> btScanState.statusMessage
            vm.wifiDirectState.statusText.isNotBlank() && vm.wifiDirectState.phase != WifiDirectPhase.IDLE ->
                vm.wifiDirectState.statusText
            else -> ""
        }
        DeckoraAnimatedProgressBanner(
            title = "Scanning nearby devices",
            detail = statusHint.ifBlank { "Searching Wi-Fi TVs, PCs, Phones, Wi-Fi Direct & Bluetooth..." },
            active = isSearching,
            progress = null,
            accent = glow
        )
        if (!isSearching && statusHint.isNotBlank()) {
            Text(
                text = statusHint,
                color = palette.textDim,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (btNonFatalNotice.isNotBlank()) {
            Text(
                text = btNonFatalNotice,
                color = palette.warn,
                fontSize = 12.sp
            )
        }

        // Action buttons: Scan All (automated BT enable + Wi-Fi/P2P) + Wi-Fi Direct P2P
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key3D(
                label = if (isSearching) "Scanning..." else "Scan nearby",
                modifier = Modifier.weight(1.2f),
                base = Accent,
                faceHeight = 48.dp,
                fontSize = 13.sp
            ) {
                triggerFullScan()
            }
            Key3D(
                label = "Wi-Fi Direct",
                modifier = Modifier.weight(1f),
                faceHeight = 48.dp,
                fontSize = 12.sp
            ) {
                val missing = vm.wifiDirectMissingPermissions()
                if (missing.isNotEmpty()) {
                    p2pPermLauncher.launch(missing.toTypedArray())
                } else {
                    vm.startWifiDirectDiscovery()
                }
            }
        }

        // Collapsible Paired Devices (N) Section
        if (filterOptions.showPaired) {
            RadarCollapsibleSection(
                title = "Paired Devices (${partitioned.paired.size})",
                subtitle = if (partitioned.paired.isEmpty()) {
                    "No paired or saved devices matching filter"
                } else if (pairedExpanded) {
                    "Tap any paired device to connect"
                } else {
                    "Tap Show to view ${partitioned.paired.size} paired device(s)"
                },
                expanded = pairedExpanded,
                onToggle = { pairedExpanded = !pairedExpanded }
            ) {
                if (partitioned.paired.isEmpty()) {
                    Text(
                        "No paired Bluetooth or saved Wi-Fi devices yet.",
                        color = TextDim,
                        fontSize = 12.sp
                    )
                } else {
                    partitioned.paired.forEach { node ->
                        RadarDeviceRow(
                            node = node,
                            actionLabel = if (node.isActive) "Active" else "Connect",
                            glowColor = glow,
                            onClick = { activateNode(node) }
                        )
                    }
                }
            }
        }

        // Collapsible Available Devices (M) Section
        if (filterOptions.showAvailable) {
            RadarCollapsibleSection(
                title = "Available Devices (${partitioned.available.size})",
                subtitle = when {
                    isSearching && partitioned.available.isEmpty() -> "Searching nearby devices..."
                    partitioned.available.isEmpty() -> "Tap Scan nearby to discover devices"
                    availableExpanded -> "Tap a device to pair or connect"
                    else -> "Tap Show to view ${partitioned.available.size} available device(s)"
                },
                expanded = availableExpanded,
                onToggle = { availableExpanded = !availableExpanded }
            ) {
                if (partitioned.available.isEmpty()) {
                    Text(
                        if (isSearching) "Listening for TVs, PCs, and Bluetooth devices..." else "No new devices discovered yet.",
                        color = TextDim,
                        fontSize = 12.sp
                    )
                } else {
                    partitioned.available.forEach { node ->
                        val actionLabel = when {
                            node.isActive -> "Active"
                            node.kind == RadarDeviceKind.BLUETOOTH -> "Pair"
                            else -> "Connect"
                        }
                        RadarDeviceRow(
                            node = node,
                            actionLabel = actionLabel,
                            glowColor = glow,
                            onClick = { activateNode(node) }
                        )
                    }
                }
            }
        }

        // Manual IP quick connect (works for Wi-Fi TV or Wi-Fi Input)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = manualIp,
                onValueChange = { manualIp = it },
                label = { Text("Manual IP address", fontSize = 12.sp) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.weight(1f)
            )
            Key3D(
                label = "Connect",
                modifier = Modifier.width(96.dp),
                base = Accent,
                faceHeight = 48.dp,
                fontSize = 13.sp
            ) {
                val host = manualIp.trim()
                if (host.isNotEmpty()) {
                    if (vm.connectionMode == ConnectionMode.WIFI_INPUT) {
                        vm.updateWifiInputHost(host)
                    } else {
                        vm.selectMode(ConnectionMode.WIFI)
                        vm.updateIp(host)
                    }
                    vm.connect()
                    manualIp = ""
                    onDeviceConnected?.invoke()
                }
            }
        }
    }
}

@Composable
private fun RadarFilterChip(
    label: String,
    selected: Boolean,
    glowColor: Color,
    onClick: () -> Unit
) {
    val palette = LocalTvPalette.current
    val shape = RoundedCornerShape(50)
    val bgColor = if (selected) palette.primaryContainer else palette.panelElevated
    val borderColor = if (selected) glowColor else palette.borderSubtle
    val textColor = if (selected) palette.onPrimaryContainer else palette.textMain
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(shape)
            .background(bgColor, shape)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun RadarCollapsibleSection(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    val palette = LocalTvPalette.current
    val containerShape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(containerShape)
            .background(palette.panel, containerShape)
            .border(1.dp, palette.borderSubtle, containerShape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = palette.textMain,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = subtitle,
                    color = palette.textDim,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Key3D(
                label = if (expanded) "Hide ▲" else "Show ▼",
                modifier = Modifier.width(84.dp),
                base = if (expanded) palette.accent else palette.keyBase,
                faceHeight = 48.dp,
                fontSize = 11.sp,
                onClick = onToggle
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun RadarDeviceRow(
    node: RadarDeviceNode,
    actionLabel: String,
    glowColor: Color,
    onClick: () -> Unit
) {
    val palette = LocalTvPalette.current
    val rowShape = RoundedCornerShape(14.dp)
    val iconBadgeShape = RoundedCornerShape(10.dp)
    val iconKind = node.kind.toDeviceIconKind()
    val rowBg = if (node.isActive) palette.primaryContainer else palette.panelElevated
    val rowBorder = if (node.isActive) glowColor else palette.borderSubtle
    val titleColor = if (node.isActive) palette.onPrimaryContainer else palette.textMain
    val subColor = if (node.isActive) palette.onPrimaryContainer.copy(alpha = 0.85f) else palette.textDim
    val iconBg = if (node.isActive) palette.panel else palette.keyBase
    val iconTint = if (node.isActive) palette.accent else palette.accent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(rowShape)
            .background(rowBg, rowShape)
            .border(if (node.isActive) 1.5.dp else 1.dp, rowBorder, rowShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(iconBadgeShape)
                .background(iconBg, iconBadgeShape)
                .border(1.dp, palette.borderSubtle, iconBadgeShape),
            contentAlignment = Alignment.Center
        ) {
            DeviceTypeIcon(
                kind = iconKind,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
                contentDescription = iconKind.contentDescription
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = node.label,
                color = titleColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${node.kind.badge} · ${node.subtitle}",
                color = subColor,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Badge3D(
            text = actionLabel,
            tone = if (node.isActive) palette.good else palette.accent
        )
    }
}
