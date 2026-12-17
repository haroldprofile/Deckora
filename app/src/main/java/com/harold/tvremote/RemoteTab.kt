package com.harold.tvremote

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun RemoteTab(
    vm: RemoteViewModel,
    onOpenDevices: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenTools: () -> Unit = {},
    onOpenKeyboard: () -> Unit = {},
    onScanPcQr: () -> Unit = {}
) {
    var showModeDialog by remember { mutableStateOf(false) }

    if (showModeDialog) {
        val rotate180 = LocalRotateUi180.current
        AlertDialog(
            onDismissRequest = { showModeDialog = false },
            modifier = Modifier
                .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
                .border(1.dp, GlassBorder, RoundedCornerShape(24.dp)),
            containerColor = PanelElevated,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Control target & mode", color = TextMain, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ConnectionMode.values().forEach { mode ->
                        val active = vm.connectionMode == mode
                        Key3D(
                            label = if (active) "${mode.label} · Active" else mode.label,
                            modifier = Modifier.fillMaxWidth(),
                            base = if (active) Accent else KeyBase,
                            faceHeight = 44.dp,
                            fontSize = 13.sp
                        ) {
                            vm.selectMode(mode)
                            showModeDialog = false
                        }
                    }
                    Key3D(
                        label = "Open Radar Device Scanner",
                        modifier = Modifier.fillMaxWidth(),
                        faceHeight = 42.dp,
                        fontSize = 13.sp
                    ) {
                        showModeDialog = false
                        onOpenDevices()
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showModeDialog = false
                    onOpenSettings()
                }) {
                    Text("Settings", color = AccentText, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showModeDialog = false }) {
                    Text("Close", color = TextDim)
                }
            }
        )
    }

    val statusDotColor = when {
        vm.connected -> Good
        vm.status.startsWith("Failed") ||
            vm.status.startsWith("TV denied") ||
            vm.status.startsWith("No IR") ||
            vm.status == "IR mode required" -> Danger
        else -> Warn
    }

    val pillTitle = when (vm.connectionMode) {
        ConnectionMode.WIFI -> "${vm.brand.label} · Wi-Fi"
        ConnectionMode.WIFI_INPUT -> "${vm.wifiInputTarget.label} · ${vm.wifiInputTransport.label}"
        ConnectionMode.BLUETOOTH -> "Bluetooth HID"
        ConnectionMode.IR -> vm.selectedCustomIrRemote?.name ?: "${vm.irProfile.brand} · IR"
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val screenHeight = maxHeight
        val isLandscape = maxWidth > maxHeight
        val isCompactHeight = screenHeight < 560.dp
        val activeCustomRemote = if (vm.connectionMode == ConnectionMode.IR) vm.selectedCustomIrRemote else null

        if (isLandscape && activeCustomRemote == null && !(vm.connectionMode == ConnectionMode.IR && vm.irCategory != ApplianceCategory.TV)) {
            // ----- Landscape 2-column split layout -----
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GlassCircleButton(
                            onClick = { vm.key(RemoteKey.POWER) },
                            size = 48.dp,
                            glowColor = Danger,
                            contentDescription = "Power"
                        ) {
                            GlassIconPower(tint = DangerText, modifier = Modifier.size(20.dp))
                        }
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            GlassPillSelector(
                                title = pillTitle,
                                subtitle = vm.status,
                                statusColor = statusDotColor,
                                onClick = { showModeDialog = true }
                            )
                        }
                        GlassCircleButton(
                            onClick = onOpenSettings,
                            size = 48.dp,
                            glowColor = SecondaryAccent,
                            contentDescription = "Settings"
                        ) { tint ->
                            GlassIconMenu(tint = tint)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Key3D("Back", Modifier.weight(1f), base = PanelElevated, faceHeight = 64.dp, fontSize = 15.sp) {
                            vm.key(RemoteKey.BACK)
                        }
                        Key3D("Home", Modifier.weight(1f), base = PanelElevated, faceHeight = 64.dp, fontSize = 15.sp) {
                            vm.key(RemoteKey.HOME)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Key3D("Mute", Modifier.weight(1f), base = KeyBase, faceHeight = 48.dp, fontSize = 13.sp) {
                            vm.key(RemoteKey.MUTE)
                        }
                        Key3D("Source", Modifier.weight(1f), base = KeyBase, faceHeight = 48.dp, fontSize = 13.sp) {
                            vm.key(RemoteKey.SOURCE)
                        }
                        Key3D("Keyboard", Modifier.weight(1f), base = SecondaryAccent, faceHeight = 48.dp, fontSize = 13.sp) {
                            onOpenKeyboard()
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Key3D("⏮", Modifier.weight(1f), base = KeyBase, faceHeight = 48.dp) { vm.key(RemoteKey.REWIND) }
                        Key3D("▶", Modifier.weight(1f), base = Accent, faceHeight = 48.dp) { vm.key(RemoteKey.PLAY) }
                        Key3D("⏸", Modifier.weight(1f), base = KeyBase, faceHeight = 48.dp) { vm.key(RemoteKey.PAUSE) }
                        Key3D("⏭", Modifier.weight(1f), base = KeyBase, faceHeight = 48.dp) { vm.key(RemoteKey.FAST_FORWARD) }
                    }
                }

                Row(
                    modifier = Modifier.weight(1.1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassVerticalRocker(
                        label = "Vol",
                        onUp = { vm.key(RemoteKey.VOL_UP) },
                        onDown = { vm.key(RemoteKey.VOL_DOWN) },
                        modifier = Modifier.width(64.dp),
                        height = 196.dp
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        GlowingCircularDPad(
                            onUp = { vm.key(RemoteKey.UP) },
                            onDown = { vm.key(RemoteKey.DOWN) },
                            onLeft = { vm.key(RemoteKey.LEFT) },
                            onRight = { vm.key(RemoteKey.RIGHT) },
                            onOk = { vm.key(RemoteKey.OK) },
                            size = 196.dp
                        )
                    }
                    GlassVerticalRocker(
                        label = "Ch",
                        onUp = { vm.key(RemoteKey.CH_UP) },
                        onDown = { vm.key(RemoteKey.CH_DOWN) },
                        modifier = Modifier.width(64.dp),
                        height = 196.dp
                    )
                }
            }
            return@BoxWithConstraints
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ----- Top Bar: Power + Tappable Status Chip + Settings -----
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                GlassCircleButton(
                    onClick = { vm.key(RemoteKey.POWER) },
                    size = 48.dp,
                    glowColor = Danger,
                    contentDescription = "Power"
                ) {
                    GlassIconPower(tint = DangerText, modifier = Modifier.size(20.dp))
                }

                GlassPillSelector(
                    title = pillTitle,
                    subtitle = vm.status,
                    statusColor = statusDotColor,
                    onClick = { showModeDialog = true }
                )

                GlassCircleButton(
                    onClick = onOpenSettings,
                    size = 48.dp,
                    glowColor = SecondaryAccent,
                    contentDescription = "Settings"
                ) { tint ->
                    GlassIconMenu(tint = tint)
                }
            }

            vm.updateInfo?.let { info ->
                Card3D(
                    cornerRadius = 18.dp,
                    elevated = true,
                    accentBorder = Accent,
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Version ${info.version} is ready",
                            color = TextMain,
                            modifier = Modifier.weight(1f)
                        )
                        Key3D(
                            if (vm.busy) "Updating..." else "Update",
                            Modifier.width(110.dp),
                            base = Accent,
                            faceHeight = 48.dp,
                            fontSize = 14.sp
                        ) { if (!vm.busy) vm.installUpdate() }
                    }
                    AnimatedVisibility(visible = vm.busy) {
                        UpdateProgressIndicator(vm.updateText)
                    }
                }
            }

            if (vm.connectionMode == ConnectionMode.WIFI_INPUT) {
                val quickShape = RoundedCornerShape(16.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(quickShape)
                        .background(Panel, quickShape)
                        .border(1.dp, BorderSubtle, quickShape)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Key3D(
                        label = "Media & HTPC",
                        modifier = Modifier.width(116.dp),
                        base = Accent,
                        faceHeight = 48.dp,
                        shape = RoundedCornerShape(12.dp),
                        fontSize = 12.sp
                    ) {
                        vm.setPcToolsSubTab(PcToolsSubTab.MEDIA_HTPC)
                        onOpenTools()
                    }
                    Key3D(
                        label = "Presenter",
                        modifier = Modifier.width(96.dp),
                        base = KeyBase,
                        faceHeight = 48.dp,
                        shape = RoundedCornerShape(12.dp),
                        fontSize = 12.sp
                    ) {
                        vm.setPcToolsSubTab(PcToolsSubTab.PRESENTER)
                        onOpenTools()
                    }
                    Key3D(
                        label = "Scan PC QR",
                        modifier = Modifier.width(104.dp),
                        base = SecondaryAccent,
                        faceHeight = 48.dp,
                        shape = RoundedCornerShape(12.dp),
                        fontSize = 12.sp
                    ) {
                        onScanPcQr()
                    }
                }
            }

            if (vm.connectionMode == ConnectionMode.IR) {
                IrHeaderCard(vm)
            }

            if (activeCustomRemote != null) {
                CustomIrRemoteGrid(vm, activeCustomRemote)
            } else if (vm.connectionMode == ConnectionMode.IR && vm.irCategory != ApplianceCategory.TV) {
                IrAppliancePanel(vm)
            } else {
                // Upper-third breathing space on tall screens so D-pad, Volume, and Back sit in the lower two-thirds
                if (!isCompactHeight && vm.connectionMode != ConnectionMode.IR && vm.updateInfo == null) {
                    Spacer(modifier = Modifier.height((screenHeight * 0.14f).coerceIn(28.dp, 96.dp)))
                }

                // ----- Main Ergonomic Cluster (Lower Two-Thirds): 64dp Vol + Subtle-3D D-Pad + 64dp Ch -----
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassVerticalRocker(
                        label = "Vol",
                        onUp = { vm.key(RemoteKey.VOL_UP) },
                        onDown = { vm.key(RemoteKey.VOL_DOWN) },
                        modifier = Modifier.width(64.dp),
                        height = 204.dp
                    )

                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        GlowingCircularDPad(
                            onUp = { vm.key(RemoteKey.UP) },
                            onDown = { vm.key(RemoteKey.DOWN) },
                            onLeft = { vm.key(RemoteKey.LEFT) },
                            onRight = { vm.key(RemoteKey.RIGHT) },
                            onOk = { vm.key(RemoteKey.OK) },
                            size = if (isCompactHeight) 184.dp else 212.dp
                        )
                    }

                    GlassVerticalRocker(
                        label = "Ch",
                        onUp = { vm.key(RemoteKey.CH_UP) },
                        onDown = { vm.key(RemoteKey.CH_DOWN) },
                        modifier = Modifier.width(64.dp),
                        height = 204.dp
                    )
                }

                // ----- Main 64dp Back / Home / Mute Row (Lower Thumb Zone) -----
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Key3D("Back", Modifier.weight(1f), base = PanelElevated, faceHeight = 64.dp, fontSize = 15.sp) {
                        vm.key(RemoteKey.BACK)
                    }
                    Key3D("Home", Modifier.weight(1f), base = PanelElevated, faceHeight = 64.dp, fontSize = 15.sp) {
                        vm.key(RemoteKey.HOME)
                    }
                    Key3D("Mute", Modifier.weight(1f), base = PanelElevated, faceHeight = 64.dp, fontSize = 15.sp) {
                        vm.key(RemoteKey.MUTE)
                    }
                }

                // ----- Secondary Controls (Menu, Source, Keyboard, Devices) >= 48dp -----
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Key3D("Menu", Modifier.weight(1f), base = KeyBase, faceHeight = 48.dp, fontSize = 13.sp) {
                        vm.key(RemoteKey.MENU)
                    }
                    Key3D("Source", Modifier.weight(1f), base = KeyBase, faceHeight = 48.dp, fontSize = 13.sp) {
                        vm.key(RemoteKey.SOURCE)
                    }
                    Key3D("Keyboard", Modifier.weight(1f), base = SecondaryAccent, faceHeight = 48.dp, fontSize = 13.sp) {
                        onOpenKeyboard()
                    }
                }

                // ----- Flat Media Transport Capsule (<<, Play, Pause, >>) >= 48dp -----
                val pillShape = RoundedCornerShape(18.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(pillShape)
                        .background(Panel, pillShape)
                        .border(1.dp, BorderSubtle, pillShape)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MediaTransportPillButton("Rewind", { vm.key(RemoteKey.REWIND) }, Modifier.weight(1f)) { tint ->
                        GlassIconRewind(tint)
                    }
                    MediaTransportPillButton("Play", { vm.key(RemoteKey.PLAY) }, Modifier.weight(1f)) { tint ->
                        GlassIconPlay(tint)
                    }
                    MediaTransportPillButton("Pause", { vm.key(RemoteKey.PAUSE) }, Modifier.weight(1f)) { tint ->
                        GlassIconPause(tint)
                    }
                    MediaTransportPillButton("Fast Forward", { vm.key(RemoteKey.FAST_FORWARD) }, Modifier.weight(1f)) { tint ->
                        GlassIconFastForward(tint)
                    }
                }

                AdvancedControlsCard(vm)
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SecondaryCircleAction(
    label: String,
    onClick: () -> Unit,
    icon: @Composable (Color) -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        GlassCircleButton(
            onClick = onClick,
            size = 48.dp,
            contentDescription = label
        ) { tint ->
            icon(tint)
        }
        Text(
            text = label,
            color = TextDim,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MediaTransportPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (Color) -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        icon(TextMain)
    }
}

@Composable
private fun IrHeaderCard(vm: RemoteViewModel) {
    var showBuilder by remember { mutableStateOf(false) }
    val activeCustom = vm.selectedCustomIrRemote

    if (showBuilder) {
        IrReplicateDialog(
            vm = vm,
            onDismiss = { showBuilder = false },
            initialRemote = activeCustom
        )
    }

    Card3D(
        cornerRadius = 22.dp,
        elevated = true,
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Badge3D(
                    text = if (activeCustom != null) "Custom IR" else vm.irCategory.label,
                    tone = Accent
                )
                Text(
                    text = if (activeCustom != null) {
                        activeCustom.name
                    } else {
                        vm.irProfile.brand
                    },
                    color = TextMain,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (activeCustom != null) {
                        "${activeCustom.applianceType} · ${activeCustom.buttons.size} custom buttons"
                    } else {
                        vm.irProfile.description
                    },
                    color = TextDim,
                    fontSize = 12.sp
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Key3D(
                    label = if (activeCustom != null) "Setup" else "Switch template",
                    modifier = Modifier.width(120.dp),
                    base = Accent,
                    faceHeight = 36.dp,
                    fontSize = 12.sp
                ) { vm.openIrSetup(if (activeCustom != null) null else vm.irCategory) }
                Key3D(
                    label = "Replicate IR",
                    modifier = Modifier.width(120.dp),
                    faceHeight = 34.dp,
                    fontSize = 12.sp
                ) { showBuilder = true }
            }
        }
        if (activeCustom != null) {
            Key3D(
                label = "Switch back to standard IR profiles",
                modifier = Modifier.fillMaxWidth(),
                faceHeight = 36.dp,
                fontSize = 12.sp
            ) { vm.selectCustomIrRemote(null) }
        } else {
            ApplianceCategory.values().toList().chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { category ->
                        Key3D(
                            label = category.label,
                            modifier = Modifier.weight(1f),
                            base = if (vm.irCategory == category) Accent else KeyBase,
                            faceHeight = 36.dp,
                            fontSize = 12.sp
                        ) { vm.selectIrCategory(category) }
                    }
                    repeat(3 - row.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomIrRemoteGrid(vm: RemoteViewModel, remote: CustomIrRemote) {
    val cols = remote.columns.coerceIn(1, 4)
    Card3D(
        cornerRadius = 24.dp,
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (remote.buttons.isEmpty()) {
            Text("No buttons configured yet. Tap Replicate IR to add buttons.", color = TextDim, fontSize = 13.sp)
        } else {
            remote.buttons.chunked(cols).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { button ->
                        Key3D(
                            label = button.label,
                            modifier = Modifier.weight(1f),
                            base = if (button.role == CustomIrButtonRole.POWER) Danger else KeyBase,
                            faceHeight = 50.dp,
                            fontSize = 13.sp
                        ) { vm.sendCustomIrButton(button) }
                    }
                    repeat(cols - row.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun AdvancedControlsCard(vm: RemoteViewModel) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    SectionCardPublic("Advanced controls") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Settings, Wi-Fi, Bluetooth, Info, Guide, Captions & more",
                color = TextDim,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (expanded) "Hide" else "Show",
                color = AccentText,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        if (expanded) {
            TvShortcut.values().toList().chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { shortcut ->
                        Key3D(
                            label = shortcut.label,
                            modifier = Modifier.weight(1f),
                            faceHeight = 42.dp,
                            fontSize = 12.sp
                        ) { vm.sendShortcut(shortcut) }
                    }
                    repeat(3 - row.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
