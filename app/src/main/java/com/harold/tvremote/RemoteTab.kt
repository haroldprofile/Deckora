package com.harold.tvremote

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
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
    var showAppliancePicker by remember { mutableStateOf(false) }

    if (showAppliancePicker) {
        AppliancePickerDialog(
            selectedOption = vm.activeApplianceOption,
            onSelectOption = { option ->
                vm.selectRemoteAppliance(option)
                showAppliancePicker = false
            },
            onOpenIrWizard = {
                showAppliancePicker = false
                vm.openIrSetup(vm.irCategory)
            },
            onOpenSavedDevices = {
                showAppliancePicker = false
                onOpenDevices()
            },
            onOpenCustomIr = {
                showAppliancePicker = false
                vm.openIrBuilder(vm.selectedCustomIrRemote)
            },
            onDismiss = { showAppliancePicker = false }
        )
    }

    if (showModeDialog) {
        val rotate180 = LocalRotateUi180.current
        AlertDialog(
            onDismissRequest = { showModeDialog = false },
            modifier = Modifier
                .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
                .border(1.dp, BorderSubtle, RoundedCornerShape(24.dp)),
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
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) {
                            vm.selectMode(mode)
                            showModeDialog = false
                        }
                    }
                    Key3D(
                        label = "Choose Appliance (+)",
                        modifier = Modifier.fillMaxWidth(),
                        base = SecondaryAccent,
                        faceHeight = 48.dp,
                        fontSize = 13.sp
                    ) {
                        showModeDialog = false
                        showAppliancePicker = true
                    }
                    Key3D(
                        label = "Open Radar Device Scanner",
                        modifier = Modifier.fillMaxWidth(),
                        faceHeight = 48.dp,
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

    val activeCustomRemote = if (vm.connectionMode == ConnectionMode.IR) vm.selectedCustomIrRemote else null
    val isNonTvIrAppliance = vm.connectionMode == ConnectionMode.IR && vm.irCategory != ApplianceCategory.TV
    val useAppliancePanelOnly = activeCustomRemote != null || isNonTvIrAppliance
    val isFullScreen = vm.fullScreenMode == FullScreenMode.REMOTE

    val targetLabel = when (vm.connectionMode) {
        ConnectionMode.WIFI -> "${vm.brand.label} · Wi-Fi"
        ConnectionMode.WIFI_INPUT -> "${vm.wifiInputTarget.label} · ${vm.wifiInputTransport.label}"
        ConnectionMode.BLUETOOTH -> "Bluetooth HID"
        ConnectionMode.IR -> activeCustomRemote?.name ?: "${vm.irProfile.brand} · ${vm.irCategory.label}"
    }
    val applianceBanner = when {
        activeCustomRemote != null -> "${activeCustomRemote.applianceType} · Custom IR"
        vm.connectionMode == ConnectionMode.IR -> "${vm.irCategory.label} · IR"
        else -> vm.activeApplianceOption.title
    }

    RemoteTabContent(
        isFullScreen = isFullScreen,
        status = vm.status,
        targetLabel = targetLabel,
        showPower = !useAppliancePanelOnly,
        showMute = !useAppliancePanelOnly,
        applianceBanner = applianceBanner,
        onOpenAppliancePicker = { showAppliancePicker = true },
        onToggleFullScreen = {
            vm.setFullScreen(if (isFullScreen) FullScreenMode.NONE else FullScreenMode.REMOTE)
        },
        onPower = { vm.key(RemoteKey.POWER) },
        onMute = { vm.key(RemoteKey.MUTE) },
        onNav = { key -> vm.key(key) },
        onMedia = { key -> vm.key(key) },
        appliancePanel = {
            if (vm.connectionMode == ConnectionMode.IR) {
                IrHeaderCard(vm)
            }
            if (activeCustomRemote != null) {
                CustomIrRemoteGrid(vm, activeCustomRemote)
            } else if (isNonTvIrAppliance) {
                IrAppliancePanel(vm)
            }
        },
        onOpenModePicker = { showModeDialog = true },
        onOpenKeyboard = onOpenKeyboard,
        useAppliancePanelOnly = useAppliancePanelOnly,
        extraTopContent = {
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
                        UpdateProgressIndicator(vm.updateText, vm.updateProgress)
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Key3D(
                        label = "Media & HTPC",
                        modifier = Modifier.width(120.dp),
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
                        modifier = Modifier.width(100.dp),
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
                        modifier = Modifier.width(108.dp),
                        base = SecondaryAccent,
                        faceHeight = 48.dp,
                        shape = RoundedCornerShape(12.dp),
                        fontSize = 12.sp
                    ) {
                        onScanPcQr()
                    }
                }
            }
        },
        extraBottomContent = {
            if (!useAppliancePanelOnly) {
                AdvancedControlsCard(vm)
            }
        }
    )
}

@Composable
fun RemoteTabContent(
    isFullScreen: Boolean,
    status: String,
    targetLabel: String,
    showPower: Boolean,
    showMute: Boolean,
    applianceBanner: String,
    onOpenAppliancePicker: () -> Unit,
    onToggleFullScreen: () -> Unit,
    onPower: () -> Unit,
    onMute: () -> Unit,
    onNav: (RemoteKey) -> Unit,
    onMedia: (RemoteKey) -> Unit,
    appliancePanel: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onOpenModePicker: () -> Unit = onOpenAppliancePicker,
    onOpenKeyboard: () -> Unit = {},
    useAppliancePanelOnly: Boolean = false,
    extraTopContent: (@Composable () -> Unit)? = null,
    extraBottomContent: (@Composable () -> Unit)? = null
) {
    val palette = LocalTvPalette.current
    val fullScreenInsetsMod = if (isFullScreen) {
        Modifier
            .statusBarsPadding()
            .navigationBarsPadding()
    } else {
        Modifier
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(palette.bgTop)
            .then(fullScreenInsetsMod)
    ) {
        val screenHeight = maxHeight
        val isLandscape = maxWidth > maxHeight
        val isCompactHeight = screenHeight < 560.dp

        if (isLandscape && !useAppliancePanelOnly) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isFullScreen) {
                    FullScreenRemoteTopBar(
                        targetLabel = targetLabel,
                        status = status,
                        onOpenAppliancePicker = onOpenAppliancePicker,
                        onExitFullScreen = onToggleFullScreen
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (!isFullScreen) {
                            RemoteCompactHeader(
                                targetLabel = targetLabel,
                                applianceBanner = applianceBanner,
                                showPower = showPower,
                                showMute = showMute,
                                onOpenModePicker = onOpenModePicker,
                                onOpenAppliancePicker = onOpenAppliancePicker,
                                onEnterFullScreen = onToggleFullScreen,
                                onPower = onPower,
                                onMute = onMute
                            )
                        } else if (showPower || showMute) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (showPower) {
                                    Key3D("Power", Modifier.weight(1f), base = palette.danger, faceHeight = 48.dp, fontSize = 13.sp) {
                                        onPower()
                                    }
                                }
                                if (showMute) {
                                    Key3D("Mute", Modifier.weight(1f), base = palette.keyBase, faceHeight = 48.dp, fontSize = 13.sp) {
                                        onMute()
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Key3D("Back", Modifier.weight(1f), base = palette.panelElevated, faceHeight = 56.dp, fontSize = 15.sp) {
                                onNav(RemoteKey.BACK)
                            }
                            Key3D("Home", Modifier.weight(1f), base = palette.panelElevated, faceHeight = 56.dp, fontSize = 15.sp) {
                                onNav(RemoteKey.HOME)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Key3D("Menu", Modifier.weight(1f), base = palette.keyBase, faceHeight = 48.dp, fontSize = 13.sp) {
                                onNav(RemoteKey.MENU)
                            }
                            Key3D("Source", Modifier.weight(1f), base = palette.keyBase, faceHeight = 48.dp, fontSize = 13.sp) {
                                onNav(RemoteKey.SOURCE)
                            }
                            Key3D("Keyboard", Modifier.weight(1f), base = palette.secondary, faceHeight = 48.dp, fontSize = 13.sp) {
                                onOpenKeyboard()
                            }
                        }
                        MediaTransportBar(onMedia = onMedia)
                    }

                    Row(
                        modifier = Modifier.weight(1.1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GlassVerticalRocker(
                            label = "Vol",
                            onUp = { onNav(RemoteKey.VOL_UP) },
                            onDown = { onNav(RemoteKey.VOL_DOWN) },
                            modifier = Modifier.width(64.dp),
                            height = 196.dp
                        )
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            GlowingCircularDPad(
                                onUp = { onNav(RemoteKey.UP) },
                                onDown = { onNav(RemoteKey.DOWN) },
                                onLeft = { onNav(RemoteKey.LEFT) },
                                onRight = { onNav(RemoteKey.RIGHT) },
                                onOk = { onNav(RemoteKey.OK) },
                                size = 196.dp
                            )
                        }
                        GlassVerticalRocker(
                            label = "Ch",
                            onUp = { onNav(RemoteKey.CH_UP) },
                            onDown = { onNav(RemoteKey.CH_DOWN) },
                            modifier = Modifier.width(64.dp),
                            height = 196.dp
                        )
                    }
                }
            }
            return@BoxWithConstraints
        }

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 560.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = 16.dp,
                        vertical = if (isFullScreen) 10.dp else 8.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(if (isFullScreen) 14.dp else 12.dp)
            ) {
                if (isFullScreen) {
                    FullScreenRemoteTopBar(
                        targetLabel = targetLabel,
                        status = status,
                        onOpenAppliancePicker = onOpenAppliancePicker,
                        onExitFullScreen = onToggleFullScreen
                    )
                    if (showPower || showMute || applianceBanner.isNotBlank()) {
                        RemoteQuickControlsRow(
                            applianceBanner = applianceBanner,
                            showPower = showPower,
                            showMute = showMute,
                            onOpenAppliancePicker = onOpenAppliancePicker,
                            onPower = onPower,
                            onMute = onMute
                        )
                    }
                } else {
                    RemoteCompactHeader(
                        targetLabel = targetLabel,
                        applianceBanner = applianceBanner,
                        showPower = showPower,
                        showMute = showMute,
                        onOpenModePicker = onOpenModePicker,
                        onOpenAppliancePicker = onOpenAppliancePicker,
                        onEnterFullScreen = onToggleFullScreen,
                        onPower = onPower,
                        onMute = onMute
                    )
                }

                extraTopContent?.invoke()

                appliancePanel()

                if (!useAppliancePanelOnly) {
                    if (!isCompactHeight && !isFullScreen) {
                        Spacer(modifier = Modifier.height((screenHeight * 0.03f).coerceIn(4.dp, 20.dp)))
                    }

                    // ----- Main Ergonomic Cluster: Solid Vol Rocker + Solid Circular D-Pad + Solid Ch Rocker -----
                    val dpadSize = when {
                        isFullScreen && !isCompactHeight -> 224.dp
                        isCompactHeight -> 184.dp
                        else -> 212.dp
                    }
                    val rockerHeight = if (isFullScreen && !isCompactHeight) 216.dp else 204.dp

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        GlassVerticalRocker(
                            label = "Vol",
                            onUp = { onNav(RemoteKey.VOL_UP) },
                            onDown = { onNav(RemoteKey.VOL_DOWN) },
                            modifier = Modifier.width(64.dp),
                            height = rockerHeight
                        )

                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            GlowingCircularDPad(
                                onUp = { onNav(RemoteKey.UP) },
                                onDown = { onNav(RemoteKey.DOWN) },
                                onLeft = { onNav(RemoteKey.LEFT) },
                                onRight = { onNav(RemoteKey.RIGHT) },
                                onOk = { onNav(RemoteKey.OK) },
                                size = dpadSize
                            )
                        }

                        GlassVerticalRocker(
                            label = "Ch",
                            onUp = { onNav(RemoteKey.CH_UP) },
                            onDown = { onNav(RemoteKey.CH_DOWN) },
                            modifier = Modifier.width(64.dp),
                            height = rockerHeight
                        )
                    }

                    // ----- Primary Thumb-Zone Navigation Row (Back / Home) -----
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Key3D("Back", Modifier.weight(1f), base = palette.panelElevated, faceHeight = 56.dp, fontSize = 15.sp) {
                            onNav(RemoteKey.BACK)
                        }
                        Key3D("Home", Modifier.weight(1f), base = palette.panelElevated, faceHeight = 56.dp, fontSize = 15.sp) {
                            onNav(RemoteKey.HOME)
                        }
                    }

                    // ----- Secondary Controls (Menu, Source, Keyboard) >= 48dp -----
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Key3D("Menu", Modifier.weight(1f), base = palette.keyBase, faceHeight = 48.dp, fontSize = 13.sp) {
                            onNav(RemoteKey.MENU)
                        }
                        Key3D("Source", Modifier.weight(1f), base = palette.keyBase, faceHeight = 48.dp, fontSize = 13.sp) {
                            onNav(RemoteKey.SOURCE)
                        }
                        Key3D("Keyboard", Modifier.weight(1f), base = palette.secondary, faceHeight = 48.dp, fontSize = 13.sp) {
                            onOpenKeyboard()
                        }
                    }

                    MediaTransportBar(onMedia = onMedia)
                }

                extraBottomContent?.invoke()

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

/**
 * 360dp-safe 2-row compact Remote header:
 * Row 1: Target/Mode pill + `+` Appliance Picker + Full-Screen toggle (all >= 48dp)
 * Row 2: Power + Mute + active appliance badge (when shown)
 */
@Composable
private fun RemoteCompactHeader(
    targetLabel: String,
    applianceBanner: String,
    showPower: Boolean,
    showMute: Boolean,
    onOpenModePicker: () -> Unit,
    onOpenAppliancePicker: () -> Unit,
    onEnterFullScreen: () -> Unit,
    onPower: () -> Unit,
    onMute: () -> Unit
) {
    val palette = LocalTvPalette.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Key3D(
                label = targetLabel,
                modifier = Modifier.weight(1f),
                base = palette.panelElevated,
                faceHeight = 48.dp,
                fontSize = 13.sp,
                onClick = onOpenModePicker
            )
            GlassCircleButton(
                onClick = onOpenAppliancePicker,
                modifier = Modifier.testTag(DeckoraTestTags.REMOTE_ADD_APPLIANCE),
                size = 48.dp,
                glowColor = palette.accent,
                accentFill = true,
                contentDescription = "Choose appliance to control"
            ) { tint ->
                RemoteIconPlus(tint = tint, modifier = Modifier.size(20.dp))
            }
            GlassCircleButton(
                onClick = onEnterFullScreen,
                modifier = Modifier.testTag(DeckoraTestTags.REMOTE_FULLSCREEN_TOGGLE),
                size = 48.dp,
                contentDescription = "Enter full-screen remote"
            ) { tint ->
                RemoteIconExpand(tint = tint, modifier = Modifier.size(20.dp))
            }
        }

        if (showPower || showMute || applianceBanner.isNotBlank()) {
            RemoteQuickControlsRow(
                applianceBanner = applianceBanner,
                showPower = showPower,
                showMute = showMute,
                onOpenAppliancePicker = onOpenAppliancePicker,
                onPower = onPower,
                onMute = onMute
            )
        }
    }
}

@Composable
private fun RemoteQuickControlsRow(
    applianceBanner: String,
    showPower: Boolean,
    showMute: Boolean,
    onOpenAppliancePicker: () -> Unit,
    onPower: () -> Unit,
    onMute: () -> Unit
) {
    val palette = LocalTvPalette.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (showPower) {
            GlassCircleButton(
                onClick = onPower,
                size = 48.dp,
                glowColor = palette.danger,
                contentDescription = "Power"
            ) {
                GlassIconPower(tint = palette.dangerText, modifier = Modifier.size(20.dp))
            }
        }
        if (showMute) {
            Key3D(
                label = "Mute",
                modifier = Modifier.width(88.dp),
                base = palette.panel,
                faceHeight = 48.dp,
                fontSize = 13.sp,
                onClick = onMute
            )
        }
        if (applianceBanner.isNotBlank()) {
            val shape = RoundedCornerShape(14.dp)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .background(palette.panel, shape)
                    .border(1.dp, palette.borderSubtle, shape)
                    .clickable(role = Role.Button, onClick = onOpenAppliancePicker)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = applianceBanner,
                    color = palette.textMain,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                GlassIconChevronRight(tint = palette.textDim, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun FullScreenRemoteTopBar(
    targetLabel: String,
    status: String,
    onOpenAppliancePicker: () -> Unit,
    onExitFullScreen: () -> Unit
) {
    val palette = LocalTvPalette.current
    val pillShape = RoundedCornerShape(16.dp)
    val connected = RemoteViewModel.isStatusConnected(status)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(pillShape)
                .background(palette.panelElevated, pillShape)
                .border(1.dp, palette.borderSubtle, pillShape)
                .clickable(role = Role.Button, onClick = onOpenAppliancePicker)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = targetLabel,
                color = palette.textMain,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            DeckoraConnectingBadge(status = status, connected = connected)
        }
        GlassCircleButton(
            onClick = onOpenAppliancePicker,
            modifier = Modifier.testTag(DeckoraTestTags.REMOTE_ADD_APPLIANCE),
            size = 48.dp,
            glowColor = palette.accent,
            accentFill = true,
            contentDescription = "Choose appliance to control"
        ) { tint ->
            RemoteIconPlus(tint = tint, modifier = Modifier.size(20.dp))
        }
        Key3D(
            label = "Exit Full",
            modifier = Modifier
                .width(96.dp)
                .testTag(DeckoraTestTags.REMOTE_FULLSCREEN_EXIT)
                .semantics { contentDescription = "Exit full-screen remote" },
            base = palette.danger,
            faceHeight = 48.dp,
            fontSize = 12.sp,
            onClick = onExitFullScreen
        )
    }
}

@Composable
private fun MediaTransportBar(onMedia: (RemoteKey) -> Unit) {
    val palette = LocalTvPalette.current
    val pillShape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(pillShape)
            .background(palette.panel, pillShape)
            .border(1.dp, palette.borderSubtle, pillShape)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        MediaTransportPillButton("Rewind", { onMedia(RemoteKey.REWIND) }, Modifier.weight(1f)) { tint ->
            GlassIconRewind(tint)
        }
        MediaTransportPillButton("Play", { onMedia(RemoteKey.PLAY) }, Modifier.weight(1f)) { tint ->
            GlassIconPlay(tint)
        }
        MediaTransportPillButton("Pause", { onMedia(RemoteKey.PAUSE) }, Modifier.weight(1f)) { tint ->
            GlassIconPause(tint)
        }
        MediaTransportPillButton("Fast Forward", { onMedia(RemoteKey.FAST_FORWARD) }, Modifier.weight(1f)) { tint ->
            GlassIconFastForward(tint)
        }
    }
}

@Composable
private fun RemoteIconPlus(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = 2.3.dp.toPx()
        drawLine(tint, Offset(w * 0.50f, h * 0.22f), Offset(w * 0.50f, h * 0.78f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.22f, h * 0.50f), Offset(w * 0.78f, h * 0.50f), sw, StrokeCap.Round)
    }
}

@Composable
private fun RemoteIconExpand(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val topRight = Path().apply {
            moveTo(w * 0.58f, h * 0.20f)
            lineTo(w * 0.80f, h * 0.20f)
            lineTo(w * 0.80f, h * 0.42f)
        }
        val bottomLeft = Path().apply {
            moveTo(w * 0.42f, h * 0.80f)
            lineTo(w * 0.20f, h * 0.80f)
            lineTo(w * 0.20f, h * 0.58f)
        }
        drawPath(topRight, color = tint, style = stroke)
        drawPath(bottomLeft, color = tint, style = stroke)
        drawLine(tint, Offset(w * 0.54f, h * 0.46f), Offset(w * 0.78f, h * 0.22f), 2.dp.toPx(), StrokeCap.Round)
        drawLine(tint, Offset(w * 0.22f, h * 0.78f), Offset(w * 0.46f, h * 0.54f), 2.dp.toPx(), StrokeCap.Round)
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
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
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
    val activeCustom = vm.selectedCustomIrRemote

    Card3D(
        cornerRadius = 20.dp,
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
                    modifier = Modifier.width(124.dp),
                    base = Accent,
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) { vm.openIrSetup(if (activeCustom != null) null else vm.irCategory) }
                Key3D(
                    label = "Replicate IR",
                    modifier = Modifier.width(124.dp),
                    faceHeight = 48.dp,
                    fontSize = 12.sp
                ) { vm.openIrBuilder(activeCustom) }
            }
        }
        if (activeCustom != null) {
            Key3D(
                label = "Switch back to standard IR profiles",
                modifier = Modifier.fillMaxWidth(),
                faceHeight = 48.dp,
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
                            faceHeight = 48.dp,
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
    val palette = LocalTvPalette.current
    val cols = remote.columns.coerceIn(1, 4)
    Card3D(
        cornerRadius = 24.dp,
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (remote.buttons.isEmpty()) {
            Text("No buttons configured yet. Tap Replicate IR to add buttons.", color = TextDim, fontSize = 13.sp)
        } else {
            // Pack buttons into rows respecting WIDE (colSpan = 2)
            val rows = mutableListOf<List<Pair<CustomIrButton, Int>>>()
            var currentRow = mutableListOf<Pair<CustomIrButton, Int>>()
            var used = 0
            remote.buttons.forEach { button ->
                val span = button.size.colSpan.coerceAtMost(cols)
                if (used + span > cols && currentRow.isNotEmpty()) {
                    rows.add(currentRow)
                    currentRow = mutableListOf()
                    used = 0
                }
                currentRow.add(button to span)
                used += span
            }
            if (currentRow.isNotEmpty()) rows.add(currentRow)

            rows.forEach { row ->
                val rowUsed = row.sumOf { it.second }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    row.forEach { (button, span) ->
                        val baseColor = button.colorRole.resolveColor(palette, button.role)
                        val labelColor = resolveKeyLabelColor(baseColor, palette)
                        val shape = button.shape.toComposeShape()
                        val heightDp = button.size.heightDp.dp
                        val validIcon = button.iconId?.takeIf { CustomIrButtonIcons.isValid(it) }
                        if (validIcon != null) {
                            Box(
                                modifier = Modifier
                                    .weight(span.toFloat())
                                    .height(heightDp)
                                    .clip(shape)
                                    .background(baseColor, shape)
                                    .border(1.dp, palette.borderSubtle, shape)
                                    .semantics { contentDescription = button.label }
                                    .clickable(role = Role.Button) { vm.sendCustomIrButton(button) },
                                contentAlignment = Alignment.Center
                            ) {
                                CustomIrVectorIcon(
                                    iconId = validIcon,
                                    tint = labelColor,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        } else {
                            Key3D(
                                label = button.label,
                                modifier = Modifier.weight(span.toFloat()),
                                base = baseColor,
                                faceHeight = heightDp,
                                shape = shape,
                                fontSize = 13.sp
                            ) { vm.sendCustomIrButton(button) }
                        }
                    }
                    if (rowUsed < cols) {
                        Spacer(modifier = Modifier.weight((cols - rowUsed).toFloat()))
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
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { expanded = !expanded },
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
                            faceHeight = 48.dp,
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
