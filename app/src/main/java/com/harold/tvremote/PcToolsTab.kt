package com.harold.tvremote

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread

/**
 * PC Tools tab:
 * 1) Wi-Fi PC Webcam (Camera2 + HTTP MJPEG server inside a Foreground Service so it keeps
 *    streaming in the background and while the phone screen is locked).
 * 2) Wi-Fi Speaker (low-latency 48 kHz stereo UDP PCM receiver for PC -> Phone audio).
 */
@Composable
fun PcToolsTab(vm: RemoteViewModel) {
    val ctx = LocalContext.current
    var copiedMessage by remember { mutableStateOf("") }
    var showQr by remember { mutableStateOf(false) }
    var peers by remember { mutableStateOf<List<DiscoveredPcPeer>>(emptyList()) }
    var scanningPeers by remember { mutableStateOf(false) }
    var manualPeerIp by remember { mutableStateOf("") }
    var watchingPeer by remember { mutableStateOf<DiscoveredPcPeer?>(null) }
    var micSender by remember { mutableStateOf<WifiAudioSender?>(null) }
    var micTargetIp by remember { mutableStateOf<String?>(null) }
    var micPackets by remember { mutableStateOf(0L) }
    var pendingMicPeer by remember { mutableStateOf<DiscoveredPcPeer?>(null) }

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

    DisposableEffect(Unit) {
        onDispose {
            micSender?.stop()
            micSender = null
            micTargetIp = null
        }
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
        PcToolsState.refreshLocalIp()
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
    val phoneIp = PcToolsState.localIp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (copiedMessage.isNotEmpty() || PcToolsState.statusMessage.isNotEmpty()) {
            val bannerShape = RoundedCornerShape(14.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PanelElevated, bannerShape)
                    .border(1.dp, BorderSubtle, bannerShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = copiedMessage.ifEmpty { PcToolsState.statusMessage },
                    color = Accent,
                    fontSize = 12.sp
                )
            }
        }

        if (webcamOn || speakerOn) {
            val autoShape = RoundedCornerShape(14.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(PanelElevated, autoShape)
                    .border(1.dp, Accent.copy(alpha = 0.45f), autoShape)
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

        // ----- Card 1: Wi-Fi PC Webcam (Background / Lock-Screen Capable) -----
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
                    text = if (webcamOn) "LIVE · ${PcToolsState.viewerCount}" else "OFF",
                    tone = if (webcamOn) Good else KeyBase
                )
            }
            Text(
                text = "Streams Camera2 MJPEG over Wi-Fi inside a Foreground Service, so it keeps running in the background or when you lock your phone (Android keeps the camera indicator & notification visible).",
                color = TextDim,
                fontSize = 12.sp
            )

            // Camera options: Front/Back + 480p/720p + Torch
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Key3D(
                    label = if (PcToolsState.frontCamera) "Front cam" else "Back cam",
                    modifier = Modifier.weight(1f),
                    base = if (PcToolsState.frontCamera) Accent else KeyBase,
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) {
                    PcToolsState.frontCamera = !PcToolsState.frontCamera
                    if (PcToolsState.frontCamera) PcToolsState.torchOn = false
                    if (webcamOn) PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_UPDATE_CAMERA)
                }
                Key3D(
                    label = if (PcToolsState.hd720p) "720p HD" else "480p SD",
                    modifier = Modifier.weight(1f),
                    base = if (PcToolsState.hd720p) Accent else KeyBase,
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) {
                    PcToolsState.hd720p = !PcToolsState.hd720p
                    if (webcamOn) PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_UPDATE_CAMERA)
                }
                Key3D(
                    label = if (PcToolsState.torchOn) "Torch ON" else "Torch",
                    modifier = Modifier.weight(1f),
                    base = if (PcToolsState.torchOn) Warn else KeyBase,
                    faceHeight = 40.dp,
                    fontSize = 12.sp
                ) {
                    if (!PcToolsState.frontCamera) {
                        PcToolsState.torchOn = !PcToolsState.torchOn
                        if (webcamOn) PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_UPDATE_CAMERA)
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
                    Key3D("Copy URL", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                        copyText("Webcam URL", PcToolsState.webcamUrl())
                    }
                    Key3D("Copy /video", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                        copyText("MJPEG URL", PcToolsState.videoStreamUrl())
                    }
                    Key3D(
                        label = if (showQr) "Hide QR" else "Show QR",
                        modifier = Modifier.weight(1f),
                        base = if (showQr) Accent else KeyBase,
                        faceHeight = 38.dp,
                        fontSize = 12.sp
                    ) {
                        showQr = !showQr
                    }
                }
                if (showQr && phoneIp.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        QrCodeBox(
                            content = PcToolsState.webcamUrl(),
                            modifier = Modifier.size(164.dp)
                        )
                    }
                }
            }
        }

        // ----- Card 2: Wi-Fi Speaker (PC -> Phone Low-Latency Audio) -----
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
                text = "Standard Android blocks native Bluetooth speaker (A2DP Sink) mode on phones, so TvRemote receives 48 kHz stereo PCM audio over Wi-Fi instead. (Phone → Windows 11 PC audio already works via Windows Bluetooth settings.)",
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
                    "Open ${PcToolsState.webcamUrl()} in your PC browser and click \"Download 1-Click PC Speaker (.bat)\" — then double-click it. No repo or IP typing needed.",
                    color = TextDim,
                    fontSize = 11.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Key3D("Copy Hub URL", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                        copyText("PC Hub URL", PcToolsState.webcamUrl())
                    }
                    Key3D("Copy Python cmd", Modifier.weight(1f), faceHeight = 38.dp, fontSize = 12.sp) {
                        copyText("Python command", WifiAudioConfig.pythonCommand(phoneIp))
                    }
                }
            }
        }

        // ----- Card 3: Android-to-Android Receiver (Camera Viewer) & Mic Intercom -----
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
                text = "Watch another Android phone's TvRemote camera or stream your microphone to another phone's Wi-Fi Speaker — no external files needed.",
                color = TextDim,
                fontSize = 12.sp
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Key3D(
                    label = if (scanningPeers) "Scanning Wi-Fi..." else "Scan Wi-Fi for phones",
                    modifier = Modifier.weight(1f),
                    base = Accent,
                    faceHeight = 42.dp,
                    fontSize = 12.sp
                ) {
                    if (scanningPeers) return@Key3D
                    scanningPeers = true
                    copiedMessage = "Scanning Wi-Fi for TvRemote phones..."
                    thread(name = "peer-scan") {
                        val list = PcDiscoveryResponder.scanPeers(skipLocalIp = phoneIp)
                        peers = list
                        scanningPeers = false
                        copiedMessage = if (list.isEmpty()) {
                            "No other TvRemote phones found. Start Webcam or Speaker on the other phone first."
                        } else {
                            "Found ${list.size} TvRemote phone(s) on Wi-Fi."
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
                Key3D("Connect", faceHeight = 44.dp, fontSize = 12.sp) {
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
                            faceHeight = 38.dp,
                            fontSize = 12.sp
                        ) {
                            watchingPeer = if (watchingPeer?.ip == peer.ip) null else peer
                        }
                        Key3D(
                            label = if (isMicActive) "Stop mic" else "Send mic",
                            modifier = Modifier.weight(1f),
                            base = if (isMicActive) Danger else KeyBase,
                            faceHeight = 38.dp,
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

        if (webcamOn || speakerOn) {
            Key3D("Stop all background PC tools", Modifier.fillMaxWidth(), base = Danger, faceHeight = 44.dp, fontSize = 13.sp) {
                PcWebcamService.sendAction(ctx, PcWebcamService.ACTION_STOP_ALL)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}
