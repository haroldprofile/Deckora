package com.harold.tvremote

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlin.concurrent.thread

/**
 * Tools tab:
 * - Tools Home Grid (2-column clickable cards for all 8 Deckora tools)
 * - Copy & Paste + Screenshot Sync
 * - Fast File Send (LAN, Hotspot, Wi-Fi Direct, Bluetooth, Web Hub)
 * - Media & HTPC, Presenter, Apps & Power
 * - Webcam & QR, Phone Speaker Audio Bridge, Android Input Receiver & Other Phones
 */
@Composable
fun PcToolsTab(vm: RemoteViewModel) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val selectedTool by vm.selectedDeckoraTool.collectAsState()
    var copiedMessage by remember { mutableStateOf("") }
    var showTopQr by remember { mutableStateOf(false) }
    var showCompanionQrDialog by remember { mutableStateOf(false) }
    var companionQrExeMode by rememberSaveable { mutableStateOf(true) }
    var showQr by remember { mutableStateOf(false) }
    var qrModePair by rememberSaveable { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    var peers by remember { mutableStateOf<List<DiscoveredPcPeer>>(emptyList()) }
    var scanningPeers by remember { mutableStateOf(false) }
    var manualPeerIp by remember { mutableStateOf("") }
    var watchingPeer by remember { mutableStateOf<DiscoveredPcPeer?>(null) }
    var micSender by remember { mutableStateOf<WifiAudioSender?>(null) }
    var micTargetIp by remember { mutableStateOf<String?>(null) }
    var micPackets by remember { mutableStateOf(0L) }
    var pendingMicPeer by remember { mutableStateOf<DiscoveredPcPeer?>(null) }
    var pendingBridgeAction by remember { mutableStateOf<AudioInputSource?>(null) }

    if (showQrScanner) {
        QrScannerOverlay(
            onParsed = { payload ->
                showQrScanner = false
                vm.applyPairingQrPayload(payload)
            },
            onDismiss = { showQrScanner = false }
        )
    }

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasMicPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    DisposableEffect(ctx, lifecycleOwner) {
        val unregisterNet = WifiNetworkResolver.observeNetworkChanges(ctx) { resolved ->
            PcToolsState.updateLocalIpSafely(resolved)
        }
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                PcToolsState.refreshLocalIp(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        onDispose {
            unregisterNet()
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            micSender?.stop()
            micSender = null
            micTargetIp = null
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            vm.startAudioBridgeWithProjection(result.resultCode, data)
        } else {
            vm.onProjectionConsentDenied()
        }
    }

    fun launchMediaProjectionConsent() {
        if (!vm.supportsPlaybackCapture) {
            vm.selectAudioInputSource(AudioInputSource.MEDIA_SYSTEM)
            return
        }
        val mgr = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
        if (mgr == null) {
            copiedMessage = "MediaProjection service is unavailable on this device."
            return
        }
        mediaProjectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    val audioBridgePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasMicPerm = results[Manifest.permission.RECORD_AUDIO] == true || vm.hasRecordAudioPermission()
        val action = pendingBridgeAction
        pendingBridgeAction = null
        if (!hasMicPerm) {
            vm.onAudioPermissionDenied(forPlaybackCapture = action == AudioInputSource.MEDIA_SYSTEM)
            return@rememberLauncherForActivityResult
        }
        when (action) {
            AudioInputSource.MICROPHONE -> vm.startPhone2Mic()
            AudioInputSource.MEDIA_SYSTEM -> launchMediaProjectionConsent()
            null -> Unit
        }
    }

    val btAudioPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.refreshBluetoothAudioSupport()
    }

    fun startMicToPeer(peer: DiscoveredPcPeer) {
        micSender?.stop()
        val tx = WifiAudioSender(
            targetIp = peer.ip,
            targetPort = peer.audioPort,
            onStats = { count, active ->
                micPackets = count
                if (!active) {
                    micTargetIp = null
                    micSender = null
                }
            },
            onError = { err -> copiedMessage = err }
        )
        if (tx.start()) {
            micSender = tx
            micTargetIp = peer.ip
            copiedMessage = "Streaming mic audio to ${peer.name} (${peer.ip})..."
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPerm = granted
        val target = pendingMicPeer
        pendingMicPeer = null
        if (granted && target != null) {
            startMicToPeer(target)
        } else if (!granted) {
            copiedMessage = "Allow Microphone permission to use Intercom."
        }
    }

    LaunchedEffect(Unit) {
        PcToolsState.refreshLocalIp(ctx)
        vm.refreshBluetoothAudioSupport()
        vm.refreshFileTransferTransports()
        if (PcToolsState.availableCameras.isEmpty()) {
            PcWebcamService.refreshCameraCatalog(ctx)
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasCameraPerm = results[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (hasCameraPerm) {
            PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_START_WEBCAM)
        }
    }

    fun copyText(label: String, value: String) {
        try {
            val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cb?.setPrimaryClip(ClipData.newPlainText(label, value))
            copiedMessage = "Copied $label to clipboard."
        } catch (_: Exception) {
            copiedMessage = "Could not copy $label."
        }
    }

    val webcamOn = PcToolsState.webcamRunning
    val speakerOn = PcToolsState.speakerRunning
    val btSpeakerOn = PcToolsState.btSpeakerRunning
    val senderOn = PcToolsState.audioSenderRunning
    val receiverOn = PcToolsState.inputReceiverRunning
    val phoneIp = PcToolsState.localIp
    val pcLinked = vm.connectionMode == ConnectionMode.WIFI_INPUT && vm.connected

    val statusByTool = mapOf(
        DeckoraTool.CLIPBOARD_SYNC to when {
            vm.clipboardSyncing -> "SYNCING"
            vm.laptopScreenshotBytes != null || vm.phoneScreenshotBytes != null -> "SHOT READY"
            vm.clipboardTextDraft.isNotBlank() -> "TEXT READY"
            else -> "BRIDGE"
        },
        DeckoraTool.FILE_TRANSFER to when {
            vm.fileTransferInProgress -> "SENDING"
            vm.availableTransports.isNotEmpty() -> vm.availableTransports.first().label.uppercase()
            else -> "WEB HUB"
        },
        DeckoraTool.MEDIA_HTPC to if (pcLinked) "LINKED" else "READY",
        DeckoraTool.PRESENTER to if (pcLinked) "LINKED" else "READY",
        DeckoraTool.APPS_POWER to if (pcLinked) "LINKED" else "READY",
        DeckoraTool.WEBCAM_HUB to if (webcamOn) "LIVE ${PcToolsState.webcamFps}FPS" else if (phoneIp.isNotBlank()) "READY" else "NO IP",
        DeckoraTool.AUDIO_BRIDGE to when {
            senderOn -> "SENDING"
            speakerOn || btSpeakerOn -> "SPEAKER ON"
            else -> "READY"
        },
        DeckoraTool.INPUT_RECEIVER to if (receiverOn) "LISTENING" else if (peers.isNotEmpty()) "${peers.size} FOUND" else "READY"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        val bannerMsg = copiedMessage.ifEmpty {
            vm.audioBridgeNotice.ifEmpty { PcToolsState.statusMessage }
        }
        if (bannerMsg.isNotEmpty()) {
            val bannerShape = RoundedCornerShape(16.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PanelElevated, bannerShape)
                    .border(1.dp, BorderSubtle, bannerShape)
                    .padding(horizontal = 12.dp, vertical = 9.dp)
            ) {
                Text(
                    text = bannerMsg,
                    color = if (vm.audioBridgeNotice.isNotEmpty()) Warn else AccentText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        val currentTool = selectedTool
        if (currentTool == null) {
            // ----- Tools Home Grid (2 columns, 8 clickable cards) -----
            ToolsHomeGridContent(
                selectedTool = null,
                statusByTool = statusByTool,
                onSelectTool = { vm.selectDeckoraTool(it) }
            )

            if (webcamOn || speakerOn || btSpeakerOn || senderOn || receiverOn || PcToolsState.webHubRunning || PcToolsState.fileReceiverRunning) {
                Key3D("Stop all background PC tools", Modifier.fillMaxWidth(), base = Danger, faceHeight = 48.dp, fontSize = 13.sp) {
                    PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_STOP_ALL)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            return@Column
        }

        // ----- Sticky Back Header + Quick-Jump Strip -----
        val deckShape = RoundedCornerShape(18.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(deckShape)
                .background(Panel, deckShape)
                .border(1.dp, BorderSubtle, deckShape)
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Key3D(
                label = "← Tools",
                modifier = Modifier
                    .width(96.dp)
                    .testTag(DeckoraTestTags.TOOLS_BACK_BUTTON),
                base = KeyBase,
                faceHeight = 48.dp,
                shape = RoundedCornerShape(12.dp),
                fontSize = 12.sp
            ) {
                vm.selectDeckoraTool(null)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DeckoraTool.values().forEach { tool ->
                    val selected = currentTool == tool
                    Key3D(
                        label = tool.title,
                        modifier = Modifier.width(116.dp),
                        base = if (selected) Accent else KeyBase,
                        faceHeight = 48.dp,
                        shape = RoundedCornerShape(12.dp),
                        fontSize = 11.sp
                    ) {
                        vm.selectDeckoraTool(tool)
                    }
                }
            }
        }

        // ----- Detail Content for Selected Tool -----
        when (currentTool) {
            DeckoraTool.CLIPBOARD_SYNC -> ClipboardTransferPanel(vm)
            DeckoraTool.FILE_TRANSFER -> FileTransferPanel(vm)
            DeckoraTool.MEDIA_HTPC -> MediaHtpcPanel(vm)
            DeckoraTool.PRESENTER -> PresenterPanel(vm)
            DeckoraTool.APPS_POWER -> AppsPowerShortcutsPanel(vm)
            DeckoraTool.WEBCAM_HUB -> {
                // Quick PC Companion QR Pair Card
                Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp, elevated = true) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Quick PC Companion Pairing",
                                color = TextMain,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (phoneIp.isNotBlank()) {
                                    "Phone Wi-Fi IP: $phoneIp · Zero-account QR setup"
                                } else {
                                    "Scan the PC receiver QR to connect over LAN or tunnel"
                                },
                                color = if (phoneIp.isNotBlank()) Good else TextDim,
                                fontSize = 12.sp
                            )
                        }
                        Key3D(
                            label = "Refresh IP",
                            modifier = Modifier.width(96.dp),
                            faceHeight = 48.dp,
                            fontSize = 11.sp
                        ) {
                            PcToolsState.refreshLocalIp(ctx)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Key3D(
                            label = "Scan PC QR",
                            modifier = Modifier.weight(1f),
                            base = Accent,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) {
                            showQrScanner = true
                        }
                        Key3D(
                            label = if (showTopQr) "Hide Hub QR" else "Show Hub QR",
                            modifier = Modifier.weight(1f),
                            base = if (showTopQr) Accent else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) {
                            PcToolsState.refreshLocalIp(ctx)
                            showTopQr = !showTopQr
                        }
                    }
                    if (showTopQr) {
                        HubQrInlinePanel(
                            phoneIp = phoneIp,
                            qrModePair = qrModePair,
                            onSelectPairMode = { qrModePair = it },
                            onRefreshIp = { PcToolsState.refreshLocalIp(ctx) }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Key3D(
                            label = "Send Companion (BT)",
                            modifier = Modifier.weight(1.2f),
                            base = SecondaryAccent,
                            faceHeight = 48.dp,
                            fontSize = 12.sp
                        ) {
                            val intent = PcCompanionBundle.createBluetoothShareIntent(ctx)
                            if (intent != null) {
                                try {
                                    ctx.startActivity(Intent.createChooser(intent, "Send Deckora PC Companion via Bluetooth"))
                                } catch (e: RuntimeException) {
                                    copiedMessage = "Could not open share sheet: ${e.message}"
                                }
                            } else {
                                copiedMessage = "Could not package pc-companion.zip."
                            }
                        }
                        Key3D(
                            label = "Companion QR / Link",
                            modifier = Modifier.weight(1f),
                            base = KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 11.sp
                        ) {
                            PcToolsState.refreshLocalIp(ctx)
                            showCompanionQrDialog = true
                        }
                    }
                    if (showCompanionQrDialog) {
                        val dlUrl = PcCompanionBundle.downloadQrUrl(phoneIp, preferExeRelease = companionQrExeMode)
                        val qrMat = remember(dlUrl) { QrCode.encodeMatrix(dlUrl, maxVersion = 10) }
                        AlertDialog(
                            onDismissRequest = { showCompanionQrDialog = false },
                            containerColor = PanelElevated,
                            shape = RoundedCornerShape(28.dp),
                            title = { Text("Get Deckora Companion", color = TextMain, fontWeight = FontWeight.Bold) },
                            text = {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Key3D(
                                            label = "Windows (.exe)",
                                            modifier = Modifier.weight(1f),
                                            base = if (companionQrExeMode) Accent else KeyBase,
                                            faceHeight = 48.dp,
                                            fontSize = 11.sp
                                        ) { companionQrExeMode = true }
                                        Key3D(
                                            label = "Offline LAN (.zip)",
                                            modifier = Modifier.weight(1f),
                                            base = if (!companionQrExeMode) Accent else KeyBase,
                                            faceHeight = 48.dp,
                                            fontSize = 11.sp
                                        ) { companionQrExeMode = false }
                                    }
                                    if (qrMat != null) {
                                        Box(
                                            modifier = Modifier
                                                .size(210.dp)
                                                .background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(16.dp))
                                                .padding(10.dp)
                                        ) {
                                            Canvas(modifier = Modifier.fillMaxSize()) {
                                                val cell = size.minDimension / qrMat.size
                                                for (y in 0 until qrMat.size) {
                                                    for (x in 0 until qrMat.size) {
                                                        if (qrMat.get(x, y)) {
                                                            drawRect(
                                                                color = androidx.compose.ui.graphics.Color.Black,
                                                                topLeft = Offset(x * cell, y * cell),
                                                                size = Size(cell + 0.5f, cell + 0.5f)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    Text(
                                        text = dlUrl,
                                        color = TextDim,
                                        fontSize = 11.sp
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Key3D(
                                            label = "Share Link",
                                            modifier = Modifier.weight(1f),
                                            base = Accent,
                                            faceHeight = 44.dp,
                                            fontSize = 12.sp
                                        ) {
                                            try {
                                                val share = PcCompanionBundle.createCompanionLinkShareIntent(dlUrl)
                                                ctx.startActivity(Intent.createChooser(share, "Share Deckora Companion Link"))
                                            } catch (e: RuntimeException) {
                                                copiedMessage = "Could not share link: ${e.message}"
                                            }
                                        }
                                        Key3D(
                                            label = "Copy Link",
                                            modifier = Modifier.weight(1f),
                                            base = KeyBase,
                                            faceHeight = 44.dp,
                                            fontSize = 12.sp
                                        ) {
                                            copyText("Deckora Companion link", dlUrl)
                                        }
                                    }
                                }
                            },
                            confirmButton = {
                                TextButton(onClick = { showCompanionQrDialog = false }) {
                                    Text("Done", color = AccentText, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        )
                    }
                }

                if (webcamOn || speakerOn) {
                    val autoShape = RoundedCornerShape(14.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PanelElevated, autoShape)
                            .border(1.dp, Accent, autoShape)
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(modifier = Modifier.size(8.dp).background(Good, CircleShape))
                        Text(
                            text = "Auto-discovery active — double-click Start-TvRemote-PC.bat on Windows (no IP needed).",
                            color = TextMain,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Wi-Fi PC Webcam Card
                Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .background(if (webcamOn) Good else TextDim, CircleShape)
                        )
                        Text(
                            text = "Wi-Fi PC Webcam",
                            color = TextMain,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Badge3D(
                            text = if (webcamOn) "${PcToolsState.webcamFps} FPS" else PcToolsState.currentResolutionLabel(),
                            tone = if (webcamOn && PcToolsState.webcamFps > 0) Accent else KeyBase
                        )
                        Badge3D(
                            text = if (webcamOn) "LIVE · ${PcToolsState.viewerCount}" else "OFF",
                            tone = if (webcamOn) Good else KeyBase
                        )
                    }
                    Text(
                        text = "Streams Camera2 MJPEG over Wi-Fi inside a Foreground Service, so it keeps running in the background or when you lock your phone.",
                        color = TextDim,
                        fontSize = 12.sp
                    )

                    val controlDeckShape = RoundedCornerShape(14.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PanelElevated, controlDeckShape)
                            .border(1.dp, BorderSubtle, controlDeckShape)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Lens · ${PcToolsState.currentCameraLabel()}",
                                color = TextDim,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (!PcToolsState.frontCamera) {
                                Key3D(
                                    label = if (PcToolsState.torchOn) "Torch ON" else "Torch",
                                    modifier = Modifier.width(92.dp),
                                    base = if (PcToolsState.torchOn) Warn else KeyBase,
                                    faceHeight = 48.dp,
                                    shape = RoundedCornerShape(10.dp),
                                    fontSize = 11.sp
                                ) {
                                    PcToolsState.torchOn = !PcToolsState.torchOn
                                    if (webcamOn) PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_UPDATE_CAMERA)
                                }
                            }
                        }
                        val cameras = PcToolsState.availableCameras
                        if (cameras.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                cameras.forEach { cam ->
                                    val selected = cam.cameraId == PcToolsState.webcamCameraId ||
                                        (PcToolsState.webcamCameraId.isBlank() && cam.isFront == PcToolsState.frontCamera)
                                    Key3D(
                                        label = cam.label,
                                        modifier = Modifier.width(92.dp),
                                        base = if (selected) Accent else KeyBase,
                                        faceHeight = 48.dp,
                                        shape = RoundedCornerShape(10.dp),
                                        fontSize = 11.sp
                                    ) {
                                        PcToolsState.selectCamera(cam)
                                        if (webcamOn) PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_UPDATE_CAMERA)
                                    }
                                }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Key3D(
                                    label = "Back cam",
                                    modifier = Modifier.weight(1f),
                                    base = if (!PcToolsState.frontCamera) Accent else KeyBase,
                                    faceHeight = 48.dp,
                                    shape = RoundedCornerShape(10.dp),
                                    fontSize = 12.sp
                                ) {
                                    PcToolsState.frontCamera = false
                                    if (webcamOn) PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_UPDATE_CAMERA)
                                }
                                Key3D(
                                    label = "Front cam",
                                    modifier = Modifier.weight(1f),
                                    base = if (PcToolsState.frontCamera) Accent else KeyBase,
                                    faceHeight = 48.dp,
                                    shape = RoundedCornerShape(10.dp),
                                    fontSize = 12.sp
                                ) {
                                    PcToolsState.frontCamera = true
                                    PcToolsState.torchOn = false
                                    if (webcamOn) PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_UPDATE_CAMERA)
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PanelElevated, controlDeckShape)
                            .border(1.dp, BorderSubtle, controlDeckShape)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Resolution · ${PcToolsState.webcamWidth}×${PcToolsState.webcamHeight}",
                            color = TextDim,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PcToolsState.availableResolutions.forEach { res ->
                                val selected = res.width == PcToolsState.webcamWidth && res.height == PcToolsState.webcamHeight
                                Key3D(
                                    label = res.label,
                                    modifier = Modifier.weight(1f),
                                    base = if (selected) Accent else KeyBase,
                                    faceHeight = 48.dp,
                                    shape = RoundedCornerShape(10.dp),
                                    fontSize = 11.sp
                                ) {
                                    PcToolsState.selectResolution(res)
                                    if (webcamOn) PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_UPDATE_CAMERA)
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PanelElevated, controlDeckShape)
                            .border(1.dp, BorderSubtle, controlDeckShape)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Rotation · ${PcToolsState.webcamRotationMode.label}",
                            color = TextDim,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            WebcamRotationMode.values().forEach { mode ->
                                val selected = PcToolsState.webcamRotationMode == mode
                                Key3D(
                                    label = mode.label,
                                    modifier = Modifier.weight(1f),
                                    base = if (selected) Accent else KeyBase,
                                    faceHeight = 48.dp,
                                    shape = RoundedCornerShape(10.dp),
                                    fontSize = 11.sp
                                ) {
                                    PcToolsState.webcamRotationMode = mode
                                }
                            }
                        }
                    }

                    Key3D(
                        label = if (PcToolsState.webcamAudioEnabled) "Camera Mic Audio: ON (/audio)" else "Camera Mic Audio: OFF",
                        modifier = Modifier.fillMaxWidth(),
                        base = if (PcToolsState.webcamAudioEnabled) SecondaryAccent else KeyBase,
                        faceHeight = 48.dp,
                        fontSize = 13.sp
                    ) {
                        val next = !PcToolsState.webcamAudioEnabled
                        if (next && ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            PcToolsState.webcamAudioEnabled = true
                        } else {
                            PcToolsState.webcamAudioEnabled = next
                            if (webcamOn) {
                                PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_UPDATE_WEBCAM_AUDIO)
                            }
                        }
                    }

                    Key3D(
                        label = if (webcamOn) "Stop PC Webcam" else "Start PC Webcam",
                        modifier = Modifier.fillMaxWidth(),
                        base = if (webcamOn) Danger else Accent,
                        faceHeight = 48.dp,
                        fontSize = 14.sp
                    ) {
                        copiedMessage = ""
                        if (webcamOn) {
                            PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_STOP_WEBCAM)
                        } else {
                            val needed = mutableListOf<String>()
                            if (!hasCameraPerm) needed.add(Manifest.permission.CAMERA)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                            ) {
                                needed.add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            if (needed.isNotEmpty()) {
                                permLauncher.launch(needed.toTypedArray())
                            } else {
                                PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_START_WEBCAM)
                            }
                        }
                    }

                    val boxShape = RoundedCornerShape(14.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PanelElevated, boxShape)
                            .border(1.dp, BorderSubtle, boxShape)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("Browser URL: ${PcToolsState.webcamUrl()}", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("OBS / MJPEG URL: ${PcToolsState.videoStreamUrl()}", color = TextDim, fontSize = 12.sp)
                        Text(
                            "For Zoom / Teams / Meet: add the MJPEG URL as a Media Source in OBS Studio, then click Start Virtual Camera.",
                            color = TextDim,
                            fontSize = 11.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Key3D("Copy URL", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) {
                                copyText("Webcam URL", PcToolsState.webcamUrl())
                            }
                            Key3D("Copy /video", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) {
                                copyText("MJPEG URL", PcToolsState.videoStreamUrl())
                            }
                            Key3D(
                                label = if (showQr) "Hide QR" else "Show QR",
                                modifier = Modifier.weight(1f),
                                base = if (showQr) Accent else KeyBase,
                                faceHeight = 48.dp,
                                fontSize = 12.sp
                            ) {
                                PcToolsState.refreshLocalIp(ctx)
                                showQr = !showQr
                            }
                        }
                        if (showQr) {
                            HubQrInlinePanel(
                                phoneIp = phoneIp,
                                qrModePair = qrModePair,
                                onSelectPairMode = { qrModePair = it },
                                onRefreshIp = { PcToolsState.refreshLocalIp(ctx) }
                            )
                        }
                    }

                    // Hub Access Control
                    val accessShape = RoundedCornerShape(14.dp)
                    val accessMode = PcToolsState.hubAccessMode
                    val hubClients = PcToolsState.connectedHubClients
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PanelElevated, accessShape)
                            .border(1.dp, BorderSubtle, accessShape)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Hub Access & Connected Devices", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Badge3D(
                                text = "${accessMode.label} · ${hubClients.size}",
                                tone = if (accessMode == HubAccessMode.PRIVATE) SecondaryAccent else Accent
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Key3D(
                                label = "Public (Open)",
                                modifier = Modifier.weight(1f),
                                base = if (accessMode == HubAccessMode.PUBLIC) Accent else KeyBase,
                                faceHeight = 48.dp,
                                fontSize = 12.sp
                            ) { PcToolsState.setAccessMode(HubAccessMode.PUBLIC) }
                            Key3D(
                                label = "Private (PIN / Approve)",
                                modifier = Modifier.weight(1f),
                                base = if (accessMode == HubAccessMode.PRIVATE) SecondaryAccent else KeyBase,
                                faceHeight = 48.dp,
                                fontSize = 12.sp
                            ) { PcToolsState.setAccessMode(HubAccessMode.PRIVATE) }
                        }
                        if (accessMode == HubAccessMode.PRIVATE) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Access PIN: ${PcToolsState.hubAccessPin}",
                                    color = AccentText,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f)
                                )
                                Key3D("New PIN", Modifier.width(104.dp), base = KeyBase, faceHeight = 48.dp, fontSize = 12.sp) {
                                    PcToolsState.regenerateAccessPin()
                                }
                            }
                        }
                        if (hubClients.isEmpty()) {
                            Text("No devices connected to the Web Hub yet.", color = TextDim, fontSize = 11.sp)
                        } else {
                            hubClients.forEach { client ->
                                val rowShape = RoundedCornerShape(12.dp)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Panel, rowShape)
                                        .border(
                                            1.dp,
                                            if (client.permission == ClientPermission.PENDING) Warn else BorderSubtle,
                                            rowShape
                                        )
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(client.deviceLabel, color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Text(client.ip, color = TextDim, fontSize = 11.sp)
                                        }
                                        Badge3D(
                                            text = client.permission.label,
                                            tone = when (client.permission) {
                                                ClientPermission.FULL_ACCESS -> Good
                                                ClientPermission.VIEW_ONLY -> SecondaryAccent
                                                ClientPermission.PENDING -> Warn
                                                ClientPermission.BLOCKED -> Danger
                                            }
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Key3D(
                                            label = "Full",
                                            modifier = Modifier.weight(1f),
                                            base = if (client.permission == ClientPermission.FULL_ACCESS) Accent else KeyBase,
                                            faceHeight = 48.dp,
                                            fontSize = 12.sp
                                        ) { PcToolsState.setClientPermission(client.ip, ClientPermission.FULL_ACCESS) }
                                        Key3D(
                                            label = "View only",
                                            modifier = Modifier.weight(1f),
                                            base = if (client.permission == ClientPermission.VIEW_ONLY) SecondaryAccent else KeyBase,
                                            faceHeight = 48.dp,
                                            fontSize = 12.sp
                                        ) { PcToolsState.setClientPermission(client.ip, ClientPermission.VIEW_ONLY) }
                                        Key3D(
                                            label = "Block",
                                            modifier = Modifier.weight(1f),
                                            base = if (client.permission == ClientPermission.BLOCKED) Danger else KeyBase,
                                            faceHeight = 48.dp,
                                            fontSize = 12.sp
                                        ) { PcToolsState.setClientPermission(client.ip, ClientPermission.BLOCKED) }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            DeckoraTool.AUDIO_BRIDGE -> {
                // Phone Speaker Audio Bridge
                Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp, elevated = true) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val bridgeLive = speakerOn || btSpeakerOn || senderOn
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .background(if (bridgeLive) Good else TextDim, CircleShape)
                        )
                        Text(
                            text = "Phone Speaker Audio Bridge",
                            color = TextMain,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Badge3D(
                            text = when {
                                senderOn -> "SENDING"
                                speakerOn || btSpeakerOn -> "SPEAKER ON"
                                else -> "READY"
                            },
                            tone = if (bridgeLive) Good else TextDim
                        )
                    }
                    Text(
                        text = "Route Phone 2's playing media/system audio or microphone to Phone 1's speaker over Wi-Fi, Wi-Fi Direct, or Bluetooth.",
                        color = TextDim,
                        fontSize = 12.sp
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Key3D(
                            label = "Phone 1 (Output)",
                            modifier = Modifier.weight(1f),
                            base = if (vm.audioBridgeRole == AudioBridgeRole.SPEAKER_OUTPUT) Accent else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 12.sp
                        ) { vm.selectAudioBridgeRole(AudioBridgeRole.SPEAKER_OUTPUT) }
                        Key3D(
                            label = "Phone 2 (Input)",
                            modifier = Modifier.weight(1f),
                            base = if (vm.audioBridgeRole == AudioBridgeRole.AUDIO_INPUT) Accent else KeyBase,
                            faceHeight = 48.dp,
                            fontSize = 12.sp
                        ) { vm.selectAudioBridgeRole(AudioBridgeRole.AUDIO_INPUT) }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AudioTransport.values().forEach { tr ->
                            Key3D(
                                label = tr.label,
                                modifier = Modifier.weight(1f),
                                base = if (vm.audioTransport == tr) Accent else KeyBase,
                                faceHeight = 48.dp,
                                fontSize = 12.sp
                            ) { vm.selectAudioTransport(tr) }
                        }
                    }

                    if (vm.audioTransport == AudioTransport.BLUETOOTH) {
                        val btInfo = vm.bluetoothAudioSupport
                        val infoShape = RoundedCornerShape(14.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(PanelElevated, infoShape)
                                .border(1.dp, BorderSubtle, infoShape)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(btInfo.statusText.ifBlank { "Checking Bluetooth audio..." }, color = TextMain, fontSize = 12.sp)
                            Text(btInfo.a2dpSinkUnsupportedReason, color = TextDim, fontSize = 11.sp)
                            if (!btInfo.hasConnectPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                Key3D("Grant Bluetooth Permission", Modifier.fillMaxWidth(), base = Accent, faceHeight = 48.dp, fontSize = 12.sp) {
                                    btAudioPermLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
                                }
                            }
                            if (vm.audioBridgeRole == AudioBridgeRole.AUDIO_INPUT && btInfo.bondedDevices.isNotEmpty()) {
                                Text("Select paired Phone 1:", color = TextDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                btInfo.bondedDevices.forEach { dev ->
                                    val selected = vm.audioTargetBtAddress.equals(dev.address, ignoreCase = true)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) PrimaryContainer else Panel)
                                            .border(1.dp, if (selected) Accent else BorderSubtle, RoundedCornerShape(10.dp))
                                            .clickable { vm.updateAudioTargetBtAddress(dev.address) }
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            dev.name,
                                            color = if (selected) OnPrimaryContainer else TextMain,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            dev.address,
                                            color = if (selected) OnPrimaryContainer else TextDim,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (vm.audioBridgeRole == AudioBridgeRole.SPEAKER_OUTPUT || vm.audioBridgeRole == AudioBridgeRole.IDLE) {
                        val listening = if (vm.audioTransport == AudioTransport.BLUETOOTH) btSpeakerOn else speakerOn
                        Key3D(
                            label = if (listening) "Stop Phone 1 Speaker" else "Start Phone 1 Speaker (${vm.audioTransport.label})",
                            modifier = Modifier.fillMaxWidth(),
                            base = if (listening) Danger else Accent,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) {
                            if (listening) vm.stopPhone1Speaker() else vm.startPhone1Speaker()
                        }
                        if (listening) {
                            val rxCount = if (vm.audioTransport == AudioTransport.BLUETOOTH) {
                                PcToolsState.btSpeakerPackets
                            } else {
                                PcToolsState.audioPackets
                            }
                            val targetDesc = if (vm.audioTransport == AudioTransport.BLUETOOTH) {
                                "Bluetooth RFCOMM Bridge"
                            } else {
                                "${phoneIp.ifBlank { "<phone-ip>" }}:${WifiAudioConfig.DEFAULT_PORT}"
                            }
                            Text(
                                text = "Phone 1 Speaker active on $targetDesc · Packets: $rxCount",
                                color = Good,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    if (vm.audioBridgeRole == AudioBridgeRole.AUDIO_INPUT) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Key3D(
                                label = "Media / System",
                                modifier = Modifier.weight(1f),
                                base = if (vm.audioInputSource == AudioInputSource.MEDIA_SYSTEM) Accent else KeyBase,
                                faceHeight = 48.dp,
                                fontSize = 12.sp
                            ) { vm.selectAudioInputSource(AudioInputSource.MEDIA_SYSTEM) }
                            Key3D(
                                label = "Microphone",
                                modifier = Modifier.weight(1f),
                                base = if (vm.audioInputSource == AudioInputSource.MICROPHONE) Accent else KeyBase,
                                faceHeight = 48.dp,
                                fontSize = 12.sp
                            ) { vm.selectAudioInputSource(AudioInputSource.MICROPHONE) }
                        }

                        if (vm.audioTransport != AudioTransport.BLUETOOTH) {
                            OutlinedTextField(
                                value = vm.audioTargetIp,
                                onValueChange = { vm.updateAudioTargetIp(it) },
                                label = { Text("Phone 1 Speaker IP address") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (peers.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    peers.take(3).forEach { peer ->
                                        Key3D(
                                            label = peer.name.take(14),
                                            modifier = Modifier.weight(1f),
                                            base = if (vm.audioTargetIp == peer.ip) Accent else KeyBase,
                                            faceHeight = 48.dp,
                                            fontSize = 11.sp
                                        ) { vm.updateAudioTargetIp(peer.ip) }
                                    }
                                }
                            }
                        }

                        val capStatus = vm.playbackCaptureStatus
                        if (vm.audioInputSource == AudioInputSource.MEDIA_SYSTEM &&
                            (capStatus == PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT ||
                                capStatus == PlaybackCaptureStatus.REQUIRES_ANDROID_10 ||
                                capStatus == PlaybackCaptureStatus.PERMISSION_DENIED ||
                                capStatus == PlaybackCaptureStatus.PROJECTION_STOPPED)
                        ) {
                            val warnShape = RoundedCornerShape(14.dp)
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(PanelElevated, warnShape)
                                    .border(1.dp, Warn, warnShape)
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(capStatus.message, color = TextMain, fontSize = 12.sp)
                                Key3D(
                                    label = "Switch to Microphone instead",
                                    modifier = Modifier.fillMaxWidth(),
                                    faceHeight = 48.dp,
                                    fontSize = 12.sp
                                ) { vm.selectAudioInputSource(AudioInputSource.MICROPHONE) }
                            }
                        }

                        Key3D(
                            label = if (senderOn) {
                                "Stop Audio Stream (${PcToolsState.audioSentPackets} pkts)"
                            } else if (vm.audioInputSource == AudioInputSource.MEDIA_SYSTEM) {
                                "Start Media / System Audio"
                            } else {
                                "Start Microphone Stream"
                            },
                            modifier = Modifier.fillMaxWidth(),
                            base = if (senderOn) Danger else Accent,
                            faceHeight = 48.dp,
                            fontSize = 13.sp
                        ) {
                            if (senderOn) {
                                vm.stopPhone2AudioSender()
                            } else {
                                val needed = mutableListOf<String>()
                                if (!vm.hasRecordAudioPermission()) needed.add(Manifest.permission.RECORD_AUDIO)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    needed.add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                if (vm.audioInputSource == AudioInputSource.MICROPHONE) {
                                    if (needed.isNotEmpty()) {
                                        pendingBridgeAction = AudioInputSource.MICROPHONE
                                        audioBridgePermLauncher.launch(needed.toTypedArray())
                                    } else {
                                        vm.startPhone2Mic()
                                    }
                                } else {
                                    if (!vm.supportsPlaybackCapture) {
                                        vm.selectAudioInputSource(AudioInputSource.MEDIA_SYSTEM)
                                    } else if (needed.isNotEmpty()) {
                                        pendingBridgeAction = AudioInputSource.MEDIA_SYSTEM
                                        audioBridgePermLauncher.launch(needed.toTypedArray())
                                    } else {
                                        launchMediaProjectionConsent()
                                    }
                                }
                            }
                        }
                    }
                }

                // Wi-Fi Speaker (PC -> Phone)
                Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .background(if (speakerOn) Good else TextDim, CircleShape)
                        )
                        Text(
                            text = "Wi-Fi Speaker (PC → Phone)",
                            color = TextMain,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Badge3D(
                            text = if (speakerOn) "UDP ${WifiAudioConfig.DEFAULT_PORT}" else "OFF",
                            tone = if (speakerOn) Good else KeyBase
                        )
                    }
                    Text(
                        text = "Receives 48 kHz stereo PCM audio from your PC over Wi-Fi (UDP ${WifiAudioConfig.DEFAULT_PORT}).",
                        color = TextDim,
                        fontSize = 12.sp
                    )

                    Key3D(
                        label = if (speakerOn) "Stop Wi-Fi Speaker" else "Start Wi-Fi Speaker",
                        modifier = Modifier.fillMaxWidth(),
                        base = if (speakerOn) Danger else Accent,
                        faceHeight = 48.dp,
                        fontSize = 14.sp
                    ) {
                        copiedMessage = ""
                        if (speakerOn) {
                            PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_STOP_SPEAKER)
                        } else {
                            PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_START_SPEAKER)
                        }
                    }

                    if (speakerOn) {
                        Text(
                            text = "Listening on ${phoneIp.ifBlank { "<phone-ip>" }}:${WifiAudioConfig.DEFAULT_PORT} · Packets received: ${PcToolsState.audioPackets}",
                            color = Good,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    val boxShape = RoundedCornerShape(14.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PanelElevated, boxShape)
                            .border(1.dp, BorderSubtle, boxShape)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text("1-Click Windows Setup (Zero Extra Files):", color = TextMain, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Open ${PcToolsState.webcamUrl()} in your PC browser and click \"Download 1-Click PC Speaker (.bat)\" — then double-click it.",
                            color = TextDim,
                            fontSize = 11.sp
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Key3D("Copy Hub URL", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) {
                                copyText("PC Hub URL", PcToolsState.webcamUrl())
                            }
                            Key3D("Copy Python cmd", Modifier.weight(1f), faceHeight = 48.dp, fontSize = 12.sp) {
                                copyText("Python command", WifiAudioConfig.pythonCommand(phoneIp))
                            }
                        }
                    }
                }
            }

            DeckoraTool.INPUT_RECEIVER -> {
                // Android Input Receiver
                val isAccessibilityOn = RemoteInputAccessibilityService.isEnabled(ctx)
                var accessibilityOn by remember(receiverOn, isAccessibilityOn) { mutableStateOf(isAccessibilityOn) }
                DisposableEffect(lifecycleOwner, ctx) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            accessibilityOn = RemoteInputAccessibilityService.isEnabled(ctx)
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }
                Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp, elevated = true) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .background(if (receiverOn) Good else TextDim, CircleShape)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Android Input Receiver",
                                color = TextMain,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (receiverOn) {
                                    "Listening on ${phoneIp.ifBlank { "<ip>" }}:${PcToolsState.inputReceiverPort}"
                                } else {
                                    "Let another Deckora phone control this phone via Wi-Fi / Wi-Fi Direct"
                                },
                                color = TextDim,
                                fontSize = 12.sp
                            )
                        }
                        Switch(
                            checked = receiverOn,
                            onCheckedChange = { vm.toggleAndroidInputReceiver(it) }
                        )
                    }
                    OutlinedTextField(
                        value = vm.androidInputReceiverPin,
                        onValueChange = { vm.updateAndroidInputReceiverPin(it.take(8)) },
                        label = { Text("Receiver pairing PIN (optional)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!accessibilityOn) {
                        Key3D(
                            label = "Enable Remote Input Accessibility Service",
                            modifier = Modifier.fillMaxWidth(),
                            faceHeight = 48.dp,
                            fontSize = 12.sp
                        ) {
                            ctx.startActivity(
                                Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    } else {
                        Text("Remote Input Accessibility Service is active.", color = Good, fontSize = 12.sp)
                    }
                }

                // Other Phones (Camera Viewer & Mic Intercom)
                Card3D(modifier = Modifier.fillMaxWidth(), cornerRadius = 24.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .background(if (watchingPeer != null || micTargetIp != null) Good else TextDim, CircleShape)
                        )
                        Text(
                            text = "Other Phones (Viewer & Intercom)",
                            color = TextMain,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Badge3D(
                            text = when {
                                micTargetIp != null -> "MIC LIVE"
                                watchingPeer != null -> "VIEWING"
                                else -> "${peers.size} FOUND"
                            },
                            tone = if (watchingPeer != null || micTargetIp != null) Good else KeyBase
                        )
                    }
                    Text(
                        text = "Watch another Android phone's Deckora camera or stream your microphone to another phone's Wi-Fi Speaker.",
                        color = TextDim,
                        fontSize = 12.sp
                    )

                    DeckoraAnimatedProgressBanner(
                        title = "Scanning Wi-Fi for Deckora phones",
                        detail = "Broadcasting discovery probe across your local subnet...",
                        active = scanningPeers
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Key3D(
                            label = if (scanningPeers) "Scanning Wi-Fi..." else "Scan Wi-Fi for phones",
                            modifier = Modifier.weight(1f),
                            base = Accent,
                            faceHeight = 48.dp,
                            fontSize = 12.sp
                        ) {
                            if (scanningPeers) return@Key3D
                            scanningPeers = true
                            copiedMessage = "Scanning Wi-Fi for Deckora phones..."
                            thread(name = "peer-scan") {
                                val list = PcDiscoveryResponder.scanPeers(skipLocalIp = phoneIp)
                                peers = list
                                scanningPeers = false
                                copiedMessage = if (list.isEmpty()) {
                                    "No other Deckora phones found. Start Webcam or Speaker on the other phone first."
                                } else {
                                    "Found ${list.size} Deckora phone(s) on Wi-Fi."
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = manualPeerIp,
                            onValueChange = { manualPeerIp = it },
                            label = { Text("Or enter phone IP", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Key3D("Connect", modifier = Modifier.width(96.dp), faceHeight = 48.dp, fontSize = 12.sp) {
                            val ip = manualPeerIp.trim()
                            if (ip.isNotEmpty()) {
                                val manual = DiscoveredPcPeer(
                                    ip = ip,
                                    name = ip,
                                    webcamPort = MjpegHttpServer.DEFAULT_PORT,
                                    audioPort = WifiAudioConfig.DEFAULT_PORT,
                                    webcamRunning = true,
                                    speakerRunning = true
                                )
                                if (peers.none { it.ip == ip }) {
                                    peers = listOf(manual) + peers
                                }
                                if (vm.audioBridgeRole == AudioBridgeRole.AUDIO_INPUT && vm.audioTargetIp.isBlank()) {
                                    vm.updateAudioTargetIp(ip)
                                }
                                manualPeerIp = ""
                            }
                        }
                    }

                    val activeView = watchingPeer
                    if (activeView != null) {
                        MjpegCameraViewer(
                            peerName = activeView.name,
                            peerIp = activeView.ip,
                            webcamPort = activeView.webcamPort,
                            onClose = { watchingPeer = null }
                        )
                    }

                    if (micTargetIp != null) {
                        Text(
                            text = "Mic Intercom active -> $micTargetIp · Packets sent: $micPackets",
                            color = Good,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    peers.forEach { peer ->
                        val isMicActive = micTargetIp == peer.ip
                        val peerShape = RoundedCornerShape(14.dp)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(PanelElevated, peerShape)
                                .border(1.dp, BorderSubtle, peerShape)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(peer.name, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${peer.ip} · ${if (peer.webcamRunning) "Cam ON" else "Cam off"} · ${if (peer.speakerRunning) "Speaker ON" else "Speaker off"}",
                                        color = TextDim,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Key3D(
                                    label = if (watchingPeer?.ip == peer.ip) "Hide camera" else "Watch camera",
                                    modifier = Modifier.weight(1f),
                                    base = if (watchingPeer?.ip == peer.ip) Danger else Accent,
                                    faceHeight = 48.dp,
                                    fontSize = 12.sp
                                ) {
                                    watchingPeer = if (watchingPeer?.ip == peer.ip) null else peer
                                }
                                Key3D(
                                    label = if (isMicActive) "Stop mic" else "Send mic",
                                    modifier = Modifier.weight(1f),
                                    base = if (isMicActive) Danger else KeyBase,
                                    faceHeight = 48.dp,
                                    fontSize = 12.sp
                                ) {
                                    if (isMicActive) {
                                        micSender?.stop()
                                        micSender = null
                                        micTargetIp = null
                                        copiedMessage = "Mic Intercom stopped."
                                    } else if (hasMicPerm) {
                                        startMicToPeer(peer)
                                    } else {
                                        pendingMicPeer = peer
                                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (webcamOn || speakerOn || btSpeakerOn || senderOn || receiverOn || PcToolsState.webHubRunning || PcToolsState.fileReceiverRunning) {
            Key3D("Stop all background PC tools", Modifier.fillMaxWidth(), base = Danger, faceHeight = 48.dp, fontSize = 13.sp) {
                PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_STOP_ALL)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
fun ToolsHomeGridContent(
    selectedTool: DeckoraTool?,
    statusByTool: Map<DeckoraTool, String>,
    onSelectTool: (DeckoraTool) -> Unit
) {
    val palette = LocalTvPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(DeckoraTestTags.TOOLS_GRID),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Deckora Tools",
            color = palette.textMain,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Tap any tool card to sync clipboards, send files fast, control PC media, present slides, or bridge camera and audio.",
            color = palette.textDim,
            fontSize = 12.sp
        )

        DeckoraTool.values().toList().chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                pair.forEach { tool ->
                    val active = selectedTool == tool
                    val badgeText = statusByTool[tool].orEmpty().ifBlank { "READY" }
                    val shape = RoundedCornerShape(20.dp)
                    val bgColor = if (active) palette.primaryContainer else palette.panel
                    val borderColor = if (active) palette.accent else palette.borderSubtle
                    val titleColor = if (active) palette.onPrimaryContainer else palette.textMain
                    val subColor = if (active) palette.onPrimaryContainer else palette.textDim
                    val isLive = badgeText.contains("LIVE", ignoreCase = true) ||
                        badgeText.contains("SENDING", ignoreCase = true) ||
                        badgeText.contains("LINKED", ignoreCase = true) ||
                        badgeText.contains("SYNCING", ignoreCase = true) ||
                        badgeText.contains("ON", ignoreCase = true)

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 124.dp)
                            .testTag("${DeckoraTestTags.TOOLS_CARD_PREFIX}${tool.id}")
                            .clip(shape)
                            .background(bgColor, shape)
                            .border(if (active) 1.5.dp else 1.dp, borderColor, shape)
                            .clickable(role = Role.Button) { onSelectTool(tool) }
                            .padding(14.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(palette.panelElevated, RoundedCornerShape(12.dp))
                                    .border(1.dp, palette.borderSubtle, RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                DeckoraToolIcon(
                                    tool = tool,
                                    tint = palette.accent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Badge3D(
                                text = badgeText,
                                tone = if (isLive) palette.good else palette.accent
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = tool.title,
                                color = titleColor,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = tool.subtitle,
                                color = subColor,
                                fontSize = 11.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (pair.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun DeckoraToolIcon(
    tool: DeckoraTool,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (tool) {
            DeckoraTool.CLIPBOARD_SYNC -> {
                drawRoundRect(tint, Offset(w * 0.20f, h * 0.20f), Size(w * 0.60f, h * 0.68f), CornerRadius(3.dp.toPx(), 3.dp.toPx()), style = stroke)
                drawRoundRect(tint, Offset(w * 0.34f, h * 0.12f), Size(w * 0.32f, h * 0.14f), CornerRadius(2.dp.toPx(), 2.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.33f, h * 0.45f), Offset(w * 0.67f, h * 0.45f), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.33f, h * 0.62f), Offset(w * 0.60f, h * 0.62f), 1.8.dp.toPx(), StrokeCap.Round)
            }
            DeckoraTool.FILE_TRANSFER -> {
                val arrow = Path().apply {
                    moveTo(w * 0.22f, h * 0.36f)
                    lineTo(w * 0.78f, h * 0.36f)
                    moveTo(w * 0.60f, h * 0.20f)
                    lineTo(w * 0.78f, h * 0.36f)
                    lineTo(w * 0.60f, h * 0.52f)
                    moveTo(w * 0.78f, h * 0.66f)
                    lineTo(w * 0.22f, h * 0.66f)
                    moveTo(w * 0.40f, h * 0.50f)
                    lineTo(w * 0.22f, h * 0.66f)
                    lineTo(w * 0.40f, h * 0.82f)
                }
                drawPath(arrow, color = tint, style = stroke)
            }
            DeckoraTool.MEDIA_HTPC -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.18f), Size(w * 0.72f, h * 0.64f), CornerRadius(4.dp.toPx(), 4.dp.toPx()), style = stroke)
                val play = Path().apply {
                    moveTo(w * 0.40f, h * 0.34f)
                    lineTo(w * 0.66f, h * 0.50f)
                    lineTo(w * 0.40f, h * 0.66f)
                    close()
                }
                drawPath(play, color = tint)
            }
            DeckoraTool.PRESENTER -> {
                drawRoundRect(tint, Offset(w * 0.14f, h * 0.18f), Size(w * 0.72f, h * 0.48f), CornerRadius(3.dp.toPx(), 3.dp.toPx()), style = stroke)
                drawLine(tint, Offset(w * 0.50f, h * 0.66f), Offset(w * 0.32f, h * 0.86f), 1.9.dp.toPx(), StrokeCap.Round)
                drawLine(tint, Offset(w * 0.50f, h * 0.66f), Offset(w * 0.68f, h * 0.86f), 1.9.dp.toPx(), StrokeCap.Round)
            }
            DeckoraTool.APPS_POWER -> {
                val cell = w * 0.28f
                val r = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.16f), Size(cell, cell), r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.56f, h * 0.16f), Size(cell, cell), r, style = stroke)
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.56f), Size(cell, cell), r, style = stroke)
                drawCircle(tint, radius = w * 0.14f, center = Offset(w * 0.70f, h * 0.70f), style = stroke)
            }
            DeckoraTool.WEBCAM_HUB -> {
                val c = Offset(w * 0.50f, h * 0.44f)
                drawCircle(tint, radius = w * 0.28f, center = c, style = stroke)
                drawCircle(tint, radius = w * 0.11f, center = c)
                drawLine(tint, Offset(w * 0.30f, h * 0.84f), Offset(w * 0.70f, h * 0.84f), 2.dp.toPx(), StrokeCap.Round)
            }
            DeckoraTool.AUDIO_BRIDGE -> {
                drawRoundRect(tint, Offset(w * 0.20f, h * 0.14f), Size(w * 0.60f, h * 0.72f), CornerRadius(4.dp.toPx(), 4.dp.toPx()), style = stroke)
                drawCircle(tint, radius = w * 0.16f, center = Offset(w * 0.50f, h * 0.58f), style = stroke)
                drawCircle(tint, radius = 2.dp.toPx(), center = Offset(w * 0.50f, h * 0.30f))
            }
            DeckoraTool.INPUT_RECEIVER -> {
                drawRoundRect(tint, Offset(w * 0.16f, h * 0.14f), Size(w * 0.44f, h * 0.72f), CornerRadius(3.dp.toPx(), 3.dp.toPx()), style = stroke)
                drawRoundRect(tint, Offset(w * 0.48f, h * 0.26f), Size(w * 0.38f, h * 0.60f), CornerRadius(3.dp.toPx(), 3.dp.toPx()), style = stroke)
            }
        }
    }
}

@Composable
private fun HubQrInlinePanel(
    phoneIp: String,
    qrModePair: Boolean,
    onSelectPairMode: (Boolean) -> Unit,
    onRefreshIp: () -> Unit
) {
    val qrPanelShape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .background(PanelElevated, qrPanelShape)
            .border(1.dp, BorderSubtle, qrPanelShape)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (phoneIp.isNotBlank()) {
            val qrUrl = if (qrModePair) {
                "${PcToolsState.webcamUrl()}/pair"
            } else {
                PcToolsState.webcamUrl()
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Key3D(
                    label = "Hub / Webcam",
                    modifier = Modifier.weight(1f),
                    base = if (!qrModePair) Accent else KeyBase,
                    faceHeight = 48.dp,
                    fontSize = 11.sp
                ) { onSelectPairMode(false) }
                Key3D(
                    label = "PC Quick Setup",
                    modifier = Modifier.weight(1f),
                    base = if (qrModePair) Accent else KeyBase,
                    faceHeight = 48.dp,
                    fontSize = 11.sp
                ) { onSelectPairMode(true) }
            }
            Text(
                text = "Wi-Fi IP: $phoneIp",
                color = Good,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = qrUrl,
                color = TextMain,
                fontSize = 12.sp
            )
            QrCodeBox(
                content = qrUrl,
                modifier = Modifier.size(172.dp)
            )
        } else {
            Text(
                text = "No active Wi-Fi or hotspot IP detected",
                color = Warn,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "Connect to Wi-Fi or enable your phone hotspot, then tap Refresh IP.",
                color = TextDim,
                fontSize = 11.sp
            )
            Key3D(
                label = "Refresh IP",
                modifier = Modifier.fillMaxWidth(),
                base = Accent,
                faceHeight = 48.dp,
                fontSize = 12.sp
            ) {
                onRefreshIp()
            }
        }
    }
}
