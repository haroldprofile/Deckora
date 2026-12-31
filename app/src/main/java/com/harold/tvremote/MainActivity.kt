package com.harold.tvremote

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_OPEN_KEYBOARD = "com.harold.tvremote.EXTRA_OPEN_KEYBOARD"
        const val EXTRA_TARGET_DEVICE_ID = "com.harold.tvremote.EXTRA_TARGET_DEVICE_ID"
    }

    private val pendingSharedRemoteRaw = mutableStateOf<String?>(null)
    private val pendingOpenKeyboardDeviceId = mutableStateOf<String?>(null)
    private val pendingOpenKeyboardNonce = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        handleIncomingRemoteIntent(intent)
        setContent {
            val vm: RemoteViewModel = viewModel()
            val systemDark = isSystemInDarkTheme()
            val useDark = resolveDarkTheme(vm.themeMode, systemDark)
            DeckoraTheme(darkTheme = useDark) {
                val view = LocalView.current
                val barColor = BgTop.toArgb()
                if (!view.isInEditMode) {
                    SideEffect {
                        val activity = view.context as? Activity
                        if (activity != null) {
                            val window = activity.window
                            window.statusBarColor = barColor
                            window.navigationBarColor = barColor
                            val controller = WindowCompat.getInsetsController(window, view)
                            controller.isAppearanceLightStatusBars = !useDark
                            controller.isAppearanceLightNavigationBars = !useDark
                        }
                    }
                }
                TvRemoteApp(
                    vm = vm,
                    incomingRemoteRaw = pendingSharedRemoteRaw.value,
                    onConsumeIncomingRemote = { pendingSharedRemoteRaw.value = null },
                    openKeyboardNonce = pendingOpenKeyboardNonce.value,
                    openKeyboardDeviceId = pendingOpenKeyboardDeviceId.value
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingRemoteIntent(intent)
    }

    private fun handleIncomingRemoteIntent(incoming: Intent?) {
        val raw = CustomIrFileShare.extractSharedRemoteContent(this, incoming)
        if (!raw.isNullOrBlank()) {
            pendingSharedRemoteRaw.value = raw
        }
        if (incoming?.getBooleanExtra(EXTRA_OPEN_KEYBOARD, false) == true) {
            pendingOpenKeyboardDeviceId.value = incoming.getStringExtra(EXTRA_TARGET_DEVICE_ID)
            pendingOpenKeyboardNonce.value += 1
        }
    }
}

val LocalRotateUi180 = compositionLocalOf { false }

// Remote, Touchpad, and Tools lead the primary navigation sequence.
internal val appTabs = listOf(
    "Remote",
    "Touchpad",
    "Tools",
    "Apps"
)

internal enum class BackDismissTarget {
    QR_SCANNER,
    IR_SETUP,
    OVERLAY,
    FULL_SCREEN,
    NONE
}

internal fun resolveBackDismissTarget(
    showQrScanner: Boolean,
    irSetupOpen: Boolean,
    activeOverlay: String,
    fullScreenMode: FullScreenMode
): BackDismissTarget = when {
    showQrScanner -> BackDismissTarget.QR_SCANNER
    irSetupOpen -> BackDismissTarget.IR_SETUP
    activeOverlay.isNotEmpty() -> BackDismissTarget.OVERLAY
    fullScreenMode != FullScreenMode.NONE -> BackDismissTarget.FULL_SCREEN
    else -> BackDismissTarget.NONE
}

internal fun shouldAutoExitRemoteFullScreen(
    fullScreenMode: FullScreenMode,
    tab: Int,
    activeOverlay: String,
    irSetupOpen: Boolean
): Boolean = fullScreenMode == FullScreenMode.REMOTE &&
    (tab != 0 || activeOverlay.isNotEmpty() || irSetupOpen)

internal fun shouldShowGlobalStatusBar(tab: Int, isFullScreen: Boolean, irSetupOpen: Boolean): Boolean =
    tab >= 0 && !isFullScreen && !irSetupOpen

@Composable
fun DeckoraTopTabStripContent(
    tabs: List<String>,
    selectedIndex: Int,
    onSelectTab: (Int) -> Unit
) {
    DeckoraTopTabStrip(
        tabs = tabs,
        selectedIndex = selectedIndex,
        onSelect = onSelectTab
    ) { index, tint ->
        NavTabIcon(index = index, tint = tint)
    }
}

@Composable
fun TvRemoteApp(
    vm: RemoteViewModel = viewModel(),
    incomingRemoteRaw: String? = null,
    onConsumeIncomingRemote: () -> Unit = {},
    openKeyboardNonce: Int = 0,
    openKeyboardDeviceId: String? = null
) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var activeOverlay by rememberSaveable { mutableStateOf("") } // "", "devices", "settings"
    var touchpadSubMode by rememberSaveable { mutableStateOf(0) } // 0 = Touchpad, 1 = Keyboard

    LaunchedEffect(openKeyboardNonce) {
        if (openKeyboardNonce > 0) {
            if (!openKeyboardDeviceId.isNullOrBlank()) {
                vm.savedDevices.firstOrNull { it.id == openKeyboardDeviceId }?.let { dev ->
                    vm.selectAndConnectSavedDevice(dev)
                }
            }
            activeOverlay = ""
            touchpadSubMode = 1
            tab = 1
        }
    }
    var showQrScanner by remember { mutableStateOf(false) }
    var pendingPreviewRemotes by remember { mutableStateOf<List<CustomIrRemote>?>(null) }
    var pendingImportError by remember { mutableStateOf<String?>(null) }
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current

    if (incomingRemoteRaw != null) {
        val parsed = remember(incomingRemoteRaw) {
            CustomIrFileShare.parseIncomingRemotes(incomingRemoteRaw)
        }
        SideEffect {
            parsed.onSuccess { list ->
                pendingPreviewRemotes = list
                pendingImportError = null
            }.onFailure { err ->
                pendingPreviewRemotes = null
                pendingImportError = err.message ?: "Could not parse shared Deckora remote."
            }
            onConsumeIncomingRemote()
        }
    }

    val isFullScreen = vm.fullScreenMode != FullScreenMode.NONE
    val landscapeFullScreen = isLandscapeFullScreenMode(vm.fullScreenMode)
    val landscapeRotate180 = isLandscapeRotation180Active(
        mode = vm.fullScreenMode,
        forceRotate180 = vm.forceRotate180,
        rotateUi180 = vm.rotateUi180
    )

    // Exit full-screen Remote automatically when navigating away or opening an overlay / IR wizard.
    LaunchedEffect(vm.fullScreenMode, tab, activeOverlay, vm.irSetupState) {
        if (shouldAutoExitRemoteFullScreen(
                fullScreenMode = vm.fullScreenMode,
                tab = tab,
                activeOverlay = activeOverlay,
                irSetupOpen = vm.irSetupState != null
            )
        ) {
            vm.setFullScreen(FullScreenMode.NONE)
        }
    }

    // BackHandler precedence: showQrScanner -> irSetupState -> activeOverlay -> fullScreenMode
    BackHandler(
        enabled = vm.fullScreenMode != FullScreenMode.NONE &&
            !showQrScanner &&
            vm.irSetupState == null &&
            activeOverlay.isEmpty()
    ) {
        vm.setFullScreen(FullScreenMode.NONE)
    }

    BackHandler(
        enabled = activeOverlay.isNotEmpty() && !showQrScanner && vm.irSetupState == null
    ) {
        activeOverlay = ""
    }

    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.onAppForegrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    SideEffect {
        val activity = view.context as? Activity
        if (activity == null) return@SideEffect
        val targetOrientation = when {
            landscapeFullScreen -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            vm.fullScreenMode == FullScreenMode.REMOTE ||
                vm.fullScreenMode == FullScreenMode.TOUCHPAD -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            vm.forceRotate180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            vm.rotateUi180 -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (activity.requestedOrientation != targetOrientation) {
            activity.requestedOrientation = targetOrientation
        }
        val controller = WindowCompat.getInsetsController(activity.window, view)
        if (isFullScreen) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    CompositionLocalProvider(LocalRotateUi180 provides false) {
        GlassScaffoldBackground {
            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    if (!isFullScreen) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(BgTop)
                                .statusBarsPadding()
                        ) {
                            if (activeOverlay.isNotEmpty() && vm.irSetupState == null && !vm.irBuilderOpen) {
                                OverlayTopBar(
                                    title = if (activeOverlay == "devices") "Devices & Radar" else "Settings",
                                    onBack = { activeOverlay = "" }
                                )
                            } else if (shouldShowGlobalStatusBar(tab, isFullScreen, vm.irSetupState != null || vm.irBuilderOpen)) {
                                StatusBar(
                                    vm = vm,
                                    onSwitchDevice = { activeOverlay = "devices" },
                                    onCycleTheme = { vm.selectThemeMode(nextThemeMode(vm.themeMode)) },
                                    onOpenSettings = { activeOverlay = "settings" }
                                )
                                DeckoraTopTabStripContent(
                                    tabs = appTabs,
                                    selectedIndex = tab,
                                    onSelectTab = { nextTab ->
                                        if (vm.fullScreenMode == FullScreenMode.REMOTE && nextTab != 0) {
                                            vm.setFullScreen(FullScreenMode.NONE)
                                        }
                                        tab = nextTab
                                    }
                                )
                                HorizontalDivider(
                                    thickness = 0.8.dp,
                                    color = BorderSubtle,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                            if (vm.notice.isNotEmpty()) {
                                NoticeBanner(notice = vm.notice)
                            }
                        }
                    }
                }
            ) { padding ->
                if (vm.showPairing) PairingDialog(vm)
                if (vm.showUpdateModal && (vm.updateInfo != null || vm.updatingApp)) {
                    UpdateModalDialog(vm)
                }
                if (showQrScanner) {
                    QrScannerOverlay(
                        onParsed = { payload ->
                            showQrScanner = false
                            vm.applyPairingQrPayload(payload)
                        },
                        onDismiss = { showQrScanner = false },
                        onCustomIrQr = { rawQr ->
                            showQrScanner = false
                            CustomIrQrCodec.decodeFromQrPayload(rawQr)
                                .onSuccess { list ->
                                    pendingPreviewRemotes = list
                                    pendingImportError = null
                                }
                                .onFailure { err ->
                                    pendingImportError = err.message ?: "Invalid Deckora IR QR code."
                                }
                        }
                    )
                }
                if (!pendingPreviewRemotes.isNullOrEmpty() || pendingImportError != null) {
                    val list = pendingPreviewRemotes.orEmpty()
                    AlertDialog(
                        onDismissRequest = {
                            pendingPreviewRemotes = null
                            pendingImportError = null
                        },
                        modifier = Modifier.border(1.dp, BorderSubtle, RoundedCornerShape(28.dp)),
                        containerColor = PanelElevated,
                        shape = RoundedCornerShape(28.dp),
                        title = {
                            Text(
                                text = if (list.isNotEmpty()) "Import Custom Remote" else "Import Failed",
                                color = TextMain,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (list.isNotEmpty()) {
                                    list.forEach { remote ->
                                        Text(
                                            text = "${remote.name} (${remote.applianceType}) · ${remote.buttons.size} buttons",
                                            color = TextMain,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        text = "Tap Import to add this remote and switch to IR control.",
                                        color = TextDim,
                                        fontSize = 12.sp
                                    )
                                } else {
                                    Text(
                                        text = pendingImportError.orEmpty(),
                                        color = DangerText,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            if (list.isNotEmpty()) {
                                Key3D(
                                    label = "Import",
                                    modifier = Modifier.width(108.dp),
                                    base = Accent,
                                    faceHeight = 48.dp,
                                    fontSize = 14.sp
                                ) {
                                    val json = CustomIrCodec.exportRemotes(list)
                                    vm.importCustomIrRemotes(json)
                                    pendingPreviewRemotes = null
                                    pendingImportError = null
                                    tab = 0
                                    activeOverlay = ""
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                pendingPreviewRemotes = null
                                pendingImportError = null
                            }) {
                                Text("Close", color = TextDim)
                            }
                        }
                    )
                }
                Box(
                    modifier = Modifier
                        .padding(padding)
                        .then(if (isFullScreen) Modifier else Modifier.navigationBarsPadding())
                        .fillMaxSize()
                        .then(
                            if (landscapeRotate180) {
                                Modifier.graphicsLayer { rotationZ = 180f }
                            } else {
                                Modifier
                            }
                        ),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val contentModifier = if (isFullScreen || tab == 0) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .fillMaxSize()
                            .widthIn(max = 840.dp)
                    }
                    Box(modifier = contentModifier) {
                        when {
                            vm.fullScreenMode == FullScreenMode.REMOTE -> RemoteTab(
                                vm = vm,
                                onOpenDevices = {
                                    vm.setFullScreen(FullScreenMode.NONE)
                                    activeOverlay = "devices"
                                },
                                onOpenSettings = {
                                    vm.setFullScreen(FullScreenMode.NONE)
                                    activeOverlay = "settings"
                                },
                                onOpenTools = {
                                    vm.setFullScreen(FullScreenMode.NONE)
                                    tab = 2
                                },
                                onOpenKeyboard = {
                                    vm.setFullScreen(FullScreenMode.NONE)
                                    touchpadSubMode = 1
                                    tab = 1
                                },
                                onScanPcQr = {
                                    vm.setFullScreen(FullScreenMode.NONE)
                                    showQrScanner = true
                                }
                            )
                            vm.fullScreenMode == FullScreenMode.KEYBOARD -> FullScreenKeyboardJoystick(vm)
                            vm.fullScreenMode == FullScreenMode.KEYBOARD_TOUCHPAD -> FullScreenKeyboardTouchpad(vm)
                            vm.fullScreenMode == FullScreenMode.TOUCHPAD -> FullScreenTouchpad(vm)
                            vm.irSetupState != null -> IrSetupScreen(vm)
                            vm.irBuilderOpen -> IrReplicateScreen(
                                vm = vm,
                                initialRemote = vm.irBuilderInitialRemote,
                                onClose = { vm.closeIrBuilder() }
                            )
                            activeOverlay == "devices" -> MyDevicePanel(
                                vm = vm,
                                onScanPcQr = { showQrScanner = true }
                            )
                            activeOverlay == "settings" -> SettingsTab(vm)
                            else -> when (tab) {
                                0 -> RemoteTab(
                                    vm = vm,
                                    onOpenDevices = { activeOverlay = "devices" },
                                    onOpenSettings = { activeOverlay = "settings" },
                                    onOpenTools = { tab = 2 },
                                    onOpenKeyboard = {
                                        touchpadSubMode = 1
                                        tab = 1
                                    },
                                    onScanPcQr = { showQrScanner = true }
                                )
                                1 -> Column(modifier = Modifier.fillMaxSize()) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Key3D(
                                            label = "Touchpad",
                                            modifier = Modifier.weight(1f),
                                            base = if (touchpadSubMode == 0) Accent else KeyBase,
                                            faceHeight = 48.dp,
                                            fontSize = 13.sp
                                        ) { touchpadSubMode = 0 }
                                        Key3D(
                                            label = "Keyboard",
                                            modifier = Modifier.weight(1f),
                                            base = if (touchpadSubMode == 1) Accent else KeyBase,
                                            faceHeight = 48.dp,
                                            fontSize = 13.sp
                                        ) { touchpadSubMode = 1 }
                                    }
                                    Box(modifier = Modifier.weight(1f)) {
                                        if (touchpadSubMode == 0) TouchpadTab(vm) else KeyboardTab(vm)
                                    }
                                }
                                2 -> PcToolsTab(vm)
                                else -> AppsTab(
                                    vm = vm,
                                    onOpenSettings = { activeOverlay = "settings" },
                                    onOpenDevices = { activeOverlay = "devices" }
                                )
                            }
                        }

                        // Floating notice remains visible even in full-screen Remote / full-screen modes.
                        if (isFullScreen && vm.notice.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .statusBarsPadding()
                                    .padding(top = 64.dp)
                            ) {
                                NoticeBanner(notice = vm.notice)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NoticeBanner(notice: String, modifier: Modifier = Modifier) {
    val noticeShape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .background(PanelElevated, noticeShape)
            .border(1.dp, Warn, noticeShape)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Text(
            text = notice,
            color = Warn,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UpdateModalDialog(vm: RemoteViewModel) {
    val info = vm.updateInfo
    val installing = vm.updatingApp
    val palette = LocalTvPalette.current
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { vm.dismissUpdateModal() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.bgTop)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            // Top back arrow bar (Meld-style)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable { vm.dismissUpdateModal() },
                    contentAlignment = Alignment.Center
                ) {
                    GlassIconBack(tint = palette.textMain, modifier = Modifier.size(22.dp))
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = if (installing) "Installing the update" else "Update available",
                    color = palette.textMain,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 36.sp
                )

                // Wavy progress indicator + status caption
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val progress = vm.updateProgress
                    if (installing) {
                        if (progress != null) {
                            androidx.compose.material3.LinearWavyProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                                color = palette.accent,
                                trackColor = palette.keyBase
                            )
                        } else {
                            androidx.compose.material3.LinearWavyProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = palette.accent,
                                trackColor = palette.keyBase
                            )
                        }
                    }
                    val caption = vm.updateText.ifBlank {
                        "Confirm the system update prompt if shown. Deckora will close briefly while Android applies the update."
                    }
                    Text(
                        text = caption,
                        color = if (caption.startsWith("Update failed")) palette.dangerText else palette.textDim,
                        fontSize = 13.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Bento metadata cards: Version (full width) + Update size & Date (side by side)
                if (info != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 6.dp, bottomEnd = 6.dp))
                                .background(palette.primaryContainer)
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Deckora version",
                                color = palette.onPrimaryContainer.copy(alpha = 0.85f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = info.version,
                                color = palette.onPrimaryContainer,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 24.dp, bottomEnd = 6.dp))
                                    .background(palette.panelElevated)
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Update size",
                                    color = palette.textDim,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = Updater.formatUpdateSize(info.sizeBytes),
                                    color = palette.textMain,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 6.dp, bottomEnd = 24.dp))
                                    .background(palette.panelElevated)
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Date",
                                    color = palette.textDim,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = info.publishedDate.ifBlank { "Latest" },
                                    color = palette.textMain,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Changelog section
                Text(
                    text = "Changelog",
                    color = palette.textMain,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
                UpdateChangelogContent(
                    notes = info?.notes.orEmpty().ifBlank { "Bug fixes and performance improvements." },
                    palette = palette
                )

                Spacer(modifier = Modifier.height(12.dp))
            }

            // Bottom full-width pill action button (Cancel while downloading/installing, Install when ready)
            val pillShape = RoundedCornerShape(50)
            if (installing) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(pillShape)
                        .background(palette.bgTop, pillShape)
                        .border(1.5.dp, palette.borderSubtle, pillShape)
                        .clickable { vm.cancelUpdateDownload() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Cancel",
                        color = palette.textMain,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            } else if (info != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(pillShape)
                        .background(palette.accent, pillShape)
                        .clickable { vm.installUpdate() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Install",
                        color = palette.onAccent,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateChangelogContent(notes: String, palette: TvPalette) {
    val lines = remember(notes) { notes.replace("\r\n", "\n").lines() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        lines.forEach { raw ->
            val trimmed = raw.trim()
            when {
                trimmed.isEmpty() -> Spacer(modifier = Modifier.height(2.dp))
                trimmed.startsWith("### ") -> Text(
                    text = trimmed.removePrefix("### ").trim(),
                    color = palette.textMain,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                trimmed.startsWith("## ") || trimmed.startsWith("# ") -> Text(
                    text = trimmed.trimStart('#').trim(),
                    color = palette.textMain,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    val body = trimmed.drop(2).trim()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("•", color = palette.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = body.replace("**", "").replace("`", ""),
                            color = palette.textMain,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                else -> Text(
                    text = trimmed.replace("**", "").replace("`", ""),
                    color = palette.textDim,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            }
        }
    }
}

@Composable
fun PairingDialog(vm: RemoteViewModel) {
    var code by remember { mutableStateOf("") }
    val rotate180 = LocalRotateUi180.current
    AlertDialog(
        onDismissRequest = { vm.cancelPairing() },
        modifier = Modifier
            .graphicsLayer { rotationZ = if (rotate180) 180f else 0f }
            .border(1.dp, BorderSubtle, RoundedCornerShape(24.dp)),
        containerColor = PanelElevated,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Pair with the TV", color = TextMain, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("Type the 6-character code now shown on the TV screen.", color = TextDim, fontSize = 14.sp)
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.take(6).uppercase() },
                    singleLine = true,
                    label = { Text("Code") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                )
                if (vm.pairingError.isNotEmpty()) {
                    Text(
                        text = vm.pairingError,
                        color = DangerText,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        },
        confirmButton = {
            Key3D(
                label = "Pair",
                modifier = Modifier.width(96.dp),
                base = Accent,
                faceHeight = 48.dp,
                fontSize = 13.sp
            ) { vm.submitPairingCode(code) }
        },
        dismissButton = {
            TextButton(onClick = { vm.cancelPairing() }) {
                Text("Cancel", color = TextDim)
            }
        }
    )
}

@Composable
private fun OverlayTopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Key3D(
            label = "← Back",
            modifier = Modifier.width(96.dp),
            base = KeyBase,
            faceHeight = 48.dp,
            fontSize = 13.sp,
            onClick = onBack
        )
        Text(
            text = title,
            color = TextMain,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
fun StatusBar(
    vm: RemoteViewModel,
    onSwitchDevice: () -> Unit = { vm.connect() },
    onCycleTheme: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val palette = LocalTvPalette.current
    val deviceChipTitle = when (vm.connectionMode) {
        ConnectionMode.WIFI -> "${vm.brand.label} · Wi-Fi"
        ConnectionMode.WIFI_INPUT -> "${vm.wifiInputTarget.label} · ${vm.wifiInputTransport.label}"
        ConnectionMode.BLUETOOTH -> "Bluetooth HID"
        ConnectionMode.IR -> vm.selectedCustomIrRemote?.name ?: "${vm.irProfile.brand} · IR"
    }
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.98f else 1f,
        animationSpec = tween(durationMillis = 150),
        label = "statusPillScale"
    )
    val pillShape = RoundedCornerShape(50)
    val pressBlend = if (palette.isDark) Color.White else palette.textMain
    val fillColor = if (pressed) lerp(palette.panel, pressBlend, 0.08f) else palette.panel
    val isConnectingOrScanning = vm.scanning ||
        vm.scanningWifiInputPeers ||
        isActiveConnectionStatus(vm.status, vm.connected)
    val statusText = when {
        isActiveConnectionStatus(vm.status, vm.connected) -> vm.status
        vm.scanning || vm.scanningWifiInputPeers -> "Scanning..."
        else -> vm.status
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(pillShape)
                .background(fillColor, pillShape)
                .border(1.dp, if (pressed) palette.accent else palette.borderSubtle, pillShape)
                .semantics {
                    contentDescription = "Active device: $deviceChipTitle, $statusText. Tap to switch"
                }
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.Button,
                    onClick = onSwitchDevice
                )
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = deviceChipTitle,
                    color = TextMain,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                DeckoraConnectingBadge(
                    status = statusText,
                    connected = vm.connected,
                    isActive = isConnectingOrScanning
                )
            }
            GlassIconChevronRight(tint = TextDim, modifier = Modifier.size(14.dp))
        }
        GlassCircleButton(
            onClick = onCycleTheme,
            size = 48.dp,
            contentDescription = "Theme: ${vm.themeMode.label}. Tap to switch"
        ) { tint ->
            ThemeModeIcon(mode = vm.themeMode, tint = tint)
        }
        GlassCircleButton(
            onClick = onOpenSettings,
            size = 48.dp,
            contentDescription = "Settings"
        ) { tint ->
            NavTabIcon(index = 99, tint = tint)
        }
    }
}

@Composable
private fun NavTabIcon(index: Int, tint: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        when (index) {
            0 -> {
                // Remote
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.23f, h * 0.08f),
                    size = Size(w * 0.54f, h * 0.84f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    style = stroke
                )
                drawCircle(color = tint, radius = 1.4.dp.toPx(), center = Offset(w * 0.50f, h * 0.25f))
                drawLine(tint, Offset(w * 0.36f, h * 0.54f), Offset(w * 0.64f, h * 0.54f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.40f), Offset(w * 0.50f, h * 0.68f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
            }
            1 -> {
                // Touchpad
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.10f, h * 0.14f),
                    size = Size(w * 0.80f, h * 0.72f),
                    cornerRadius = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx()),
                    style = stroke
                )
                drawLine(tint, Offset(w * 0.10f, h * 0.66f), Offset(w * 0.90f, h * 0.66f), strokeWidth = 1.5.dp.toPx())
                drawLine(tint, Offset(w * 0.50f, h * 0.66f), Offset(w * 0.50f, h * 0.86f), strokeWidth = 1.5.dp.toPx())
                val cursor = Path().apply {
                    moveTo(w * 0.36f, h * 0.25f)
                    lineTo(w * 0.36f, h * 0.54f)
                    lineTo(w * 0.45f, h * 0.47f)
                    lineTo(w * 0.55f, h * 0.57f)
                    lineTo(w * 0.61f, h * 0.51f)
                    lineTo(w * 0.51f, h * 0.41f)
                    lineTo(w * 0.60f, h * 0.39f)
                    close()
                }
                drawPath(path = cursor, color = tint)
            }
            2 -> {
                // Tools (webcam / hub lens)
                val c = Offset(w * 0.50f, h * 0.42f)
                drawCircle(color = tint, radius = w * 0.30f, center = c, style = stroke)
                drawCircle(color = tint, radius = w * 0.12f, center = c)
                drawLine(tint, Offset(w * 0.50f, h * 0.72f), Offset(w * 0.50f, h * 0.86f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.28f, h * 0.86f), Offset(w * 0.72f, h * 0.86f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
            }
            3 -> {
                // Apps (2x2 rounded grid)
                val cell = w * 0.34f
                val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                drawRoundRect(tint, Offset(w * 0.10f, h * 0.10f), Size(cell, cell), r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.56f, h * 0.10f), Size(cell, cell), r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.10f, h * 0.56f), Size(cell, cell), r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.56f, h * 0.56f), Size(cell, cell), r, style = stroke)
            }
            else -> {
                // Settings gear
                val c = Offset(w * 0.5f, h * 0.5f)
                drawCircle(color = tint, radius = w * 0.14f, center = c, style = stroke)
                drawCircle(color = tint, radius = w * 0.32f, center = c, style = stroke)
                for (i in 0 until 8) {
                    val angle = i * (Math.PI / 4.0)
                    val sx = (c.x + Math.cos(angle) * (w * 0.31f)).toFloat()
                    val sy = (c.y + Math.sin(angle) * (w * 0.31f)).toFloat()
                    val ex = (c.x + Math.cos(angle) * (w * 0.42f)).toFloat()
                    val ey = (c.y + Math.sin(angle) * (w * 0.42f)).toFloat()
                    drawLine(tint, Offset(sx, sy), Offset(ex, ey), strokeWidth = 2.0.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }
    }
}
