package com.harold.tvremote

import android.annotation.SuppressLint
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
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
    BLUETOOTH("BT")
}

data class RadarDeviceNode(
    val id: String,
    val label: String,
    val subtitle: String,
    val kind: RadarDeviceKind,
    val address: String,
    val port: Int = 0,
    val isActive: Boolean = false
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
 * Reference Image 2 (middle) animated Radar Device Scanner with concentric rings,
 * rotating [DpadGlow] sector sweep, clickable discovered device nodes, `"Device searching"`
 * progress bar, Wi-Fi Direct peer connect, and manual IP connect.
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

    var manualIp by remember { mutableStateOf("") }
    var btRefresh by remember { mutableStateOf(0) }
    val p2pPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.startWifiDirectDiscovery()
    }

    val btPairs = remember(btRefresh, vm.btAddress) {
        BluetoothSupport.pairedDevices(ctx).map { (it.name ?: it.address) to it.address }
    }
    val nodes = remember(
        vm.found.toList(),
        vm.wifiInputDiscoveredPeers,
        vm.wifiDirectState.peers,
        btPairs,
        vm.ip,
        vm.wifiInputHost,
        vm.btAddress
    ) {
        val activeHost = if (vm.connectionMode == ConnectionMode.WIFI_INPUT) vm.wifiInputHost else vm.ip
        RadarScannerLogic.buildNodes(
            wifiTvs = vm.found.toList(),
            inputPeers = vm.wifiInputDiscoveredPeers,
            p2pPeers = vm.wifiDirectState.peers,
            btDevices = btPairs,
            activeHost = activeHost.trim(),
            activeBtAddress = vm.btAddress
        )
    }

    val isSearching = vm.scanning ||
        vm.scanningWifiInputPeers ||
        vm.wifiDirectState.phase == WifiDirectPhase.DISCOVERING ||
        vm.wifiDirectState.phase == WifiDirectPhase.CONNECTING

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
    val searchBarFraction by transition.animateFloat(
        initialValue = 0.20f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "radarProgress"
    )

    fun triggerFullScan() {
        btRefresh++
        vm.scan()
        vm.scanWifiInputPeers()
        val missingP2p = vm.wifiDirectMissingPermissions()
        if (missingP2p.isEmpty()) {
            vm.startWifiDirectDiscovery()
        }
    }

    fun activateNode(node: RadarDeviceNode) {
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
                vm.selectMode(ConnectionMode.BLUETOOTH)
                vm.selectBluetoothDevice(node.address)
                vm.connect()
                onDeviceConnected?.invoke()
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
                    text = if (nodes.isEmpty()) "Radar Device Scanner" else "Devices Found (${nodes.size})",
                    color = TextMain,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when {
                        isSearching -> "Scanning Wi-Fi TVs, PCs, Phones & Wi-Fi Direct..."
                        nodes.isNotEmpty() -> "Tap any radar node below to connect"
                        else -> "Tap Scan to discover nearby TVs, PCs & phones"
                    },
                    color = TextDim,
                    fontSize = 12.sp
                )
            }
            Badge3D(
                text = if (isSearching) "SCANNING" else "${nodes.size} READY",
                tone = if (isSearching) glow else Good
            )
        }

        // Animated Radar Canvas + clickable floating nodes
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(250.dp),
            contentAlignment = Alignment.Center
        ) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            val wPx = with(density) { maxWidth.toPx() }
            val hPx = with(density) { maxHeight.toPx() }
            val radiusPx = minOf(wPx, hPx) * 0.44f

            Canvas(modifier = Modifier.fillMaxSize()) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val maxR = minOf(size.width, size.height) * 0.44f

                // Outer glow aura
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glow.copy(alpha = if (isDark) 0.16f else 0.10f), Color.Transparent),
                        center = c,
                        radius = maxR * 1.15f
                    ),
                    radius = maxR * 1.15f,
                    center = c
                )

                // Rotating radar sweep sector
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

                // Concentric dashed/solid radar rings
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

                // Crosshair axes
                val axisColor = borderColor.copy(alpha = if (isDark) 0.25f else 0.55f)
                drawLine(axisColor, Offset(c.x - maxR, c.y), Offset(c.x + maxR, c.y), 1.dp.toPx())
                drawLine(axisColor, Offset(c.x, c.y - maxR), Offset(c.x, c.y + maxR), 1.dp.toPx())

                // 12 radial tick marks on outer perimeter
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

            // Central Device Hub Icon
            GlassCircleButton(
                onClick = { triggerFullScan() },
                size = 54.dp,
                glowColor = glow,
                accentFill = true,
                contentDescription = "Scan for devices"
            ) { tint ->
                GlassIconCast(tint = tint, modifier = Modifier.size(22.dp))
            }

            // Floating clickable device nodes (up to 6 on the rings so UI stays spacious)
            val radarRingNodes = nodes.take(6)
            radarRingNodes.forEachIndexed { idx, node ->
                val (fx, fy) = RadarScannerLogic.nodePolarOffset(idx, radarRingNodes.size)
                val dx = (fx * radiusPx).roundToInt()
                val dy = (fy * radiusPx).roundToInt()
                val nodeShape = RoundedCornerShape(50)
                Row(
                    modifier = Modifier
                        .offset { IntOffset(dx, dy) }
                        .clip(nodeShape)
                        .background(
                            Brush.verticalGradient(listOf(GlassSurfaceElevated, Panel)),
                            nodeShape
                        )
                        .border(
                            width = if (node.isActive) 1.5.dp else 1.dp,
                            color = if (node.isActive) glow else GlassBorder,
                            shape = nodeShape
                        )
                        .clickable { activateNode(node) }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(if (node.isActive) Good else glow, CircleShape)
                    )
                    Text(
                        text = "${node.kind.badge} · ${node.label}",
                        color = TextMain,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 96.dp)
                    )
                }
            }
        }

        // "Device searching" glowing progress bar (matching Ref 2 middle bottom)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isSearching) "Device searching..." else "Ready to scan",
                    color = TextMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
                if (vm.wifiDirectState.statusText.isNotBlank() && vm.wifiDirectState.phase != WifiDirectPhase.IDLE) {
                    Text(
                        text = vm.wifiDirectState.statusText,
                        color = TextDim,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 180.dp)
                    )
                }
            }
            val barFillFrac = if (isSearching) searchBarFraction else if (nodes.isNotEmpty()) 1f else 0.14f
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(RoundedCornerShape(50))
            ) {
                drawRoundRect(
                    color = borderColor.copy(alpha = if (isDark) 0.25f else 0.45f),
                    size = size,
                    cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                )
                drawRoundRect(
                    brush = Brush.horizontalGradient(listOf(palette.accent, glow)),
                    size = Size(size.width * barFillFrac, size.height),
                    cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                )
            }
        }

        // Action buttons: Scan All + Wi-Fi Direct P2P
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Key3D(
                label = if (isSearching) "Scanning..." else "Scan nearby",
                modifier = Modifier.weight(1.2f),
                base = Accent,
                faceHeight = 42.dp,
                fontSize = 13.sp
            ) {
                triggerFullScan()
            }
            Key3D(
                label = "Wi-Fi Direct",
                modifier = Modifier.weight(1f),
                faceHeight = 42.dp,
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

        // Clickable list for >6 devices or quick IP/BT selection
        if (nodes.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                nodes.forEach { node ->
                    val rowShape = RoundedCornerShape(14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(rowShape)
                            .background(GlassSurface, rowShape)
                            .border(1.dp, if (node.isActive) glow else BorderSubtle, rowShape)
                            .clickable { activateNode(node) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Badge3D(text = node.kind.badge, tone = if (node.isActive) Good else Accent)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(node.label, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(node.subtitle, color = TextDim, fontSize = 11.sp)
                        }
                        Text(
                            text = if (node.isActive) "Active" else "Connect",
                            color = if (node.isActive) Good else glow,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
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
                faceHeight = 46.dp,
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
