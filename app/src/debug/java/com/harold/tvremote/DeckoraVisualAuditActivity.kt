package com.harold.tvremote

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Debug-only visual audit harness rendering stateless M4A/M4B screens in Light & Dark modes.
 * Launch via:
 *   adb shell am start -n com.harold.deckora/com.harold.tvremote.DeckoraVisualAuditActivity \
 *       --es screen <key> --ez dark <true|false>
 */
class DeckoraVisualAuditActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val screen = intent?.getStringExtra("screen")?.trim()?.lowercase() ?: "remote_normal"
        val dark = intent?.getBooleanExtra("dark", true) ?: true

        setContent {
            DeckoraTheme(darkTheme = dark) {
                val view = LocalView.current
                val barColor = BgTop.toArgb()
                val isFullScreen = screen == "remote_fullscreen"
                if (!view.isInEditMode) {
                    SideEffect {
                        val activity = view.context as? Activity
                        if (activity != null) {
                            activity.window.statusBarColor = barColor
                            activity.window.navigationBarColor = barColor
                            val controller = WindowCompat.getInsetsController(activity.window, view)
                            controller.isAppearanceLightStatusBars = !dark
                            controller.isAppearanceLightNavigationBars = !dark
                            if (isFullScreen) {
                                controller.systemBarsBehavior =
                                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                                controller.hide(WindowInsetsCompat.Type.systemBars())
                            } else {
                                controller.show(WindowInsetsCompat.Type.systemBars())
                            }
                        }
                    }
                }

                CompositionLocalProvider(LocalRotateUi180 provides false) {
                    VisualAuditContent(screen = screen)
                }
            }
        }
    }
}

@Composable
private fun VisualAuditContent(screen: String) {
    val palette = LocalTvPalette.current
    val isFullScreen = screen == "remote_fullscreen"
    val selectedTab = when (screen) {
        "tools_grid", "clipboard_tool", "file_transfer", "progress_states" -> 2
        else -> 0
    }

    GlassScaffoldBackground {
        if (isFullScreen) {
            RemoteTabContent(
                isFullScreen = true,
                status = "Paired",
                targetLabel = "Living Room TCL · Wi-Fi",
                showPower = true,
                showMute = true,
                applianceBanner = "Smart TV",
                onOpenAppliancePicker = {},
                onToggleFullScreen = {},
                onPower = {},
                onMute = {},
                onNav = { _: RemoteKey -> },
                onMedia = { _: RemoteKey -> },
                appliancePanel = {}
            )
            return@GlassScaffoldBackground
        }

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BgTop)
                        .statusBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Living Room TCL · Wi-Fi",
                                color = palette.textMain,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            DeckoraConnectingBadge(
                                status = if (screen == "progress_states") "Connecting..." else "Paired",
                                connected = screen != "progress_states"
                            )
                        }
                        Badge3D(
                            text = if (palette.isDark) "DARK" else "LIGHT",
                            tone = palette.accent
                        )
                    }
                    DeckoraTopTabStripContent(
                        tabs = appTabs,
                        selectedIndex = selectedTab,
                        onSelectTab = {}
                    )
                    HorizontalDivider(
                        thickness = 0.8.dp,
                        color = BorderSubtle,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .padding(padding)
                    .navigationBarsPadding()
                    .fillMaxSize()
            ) {
                when (screen) {
                    "remote_normal" -> RemoteTabContent(
                        isFullScreen = false,
                        status = "Paired",
                        targetLabel = "Living Room TCL · Wi-Fi",
                        showPower = true,
                        showMute = true,
                        applianceBanner = "Smart TV",
                        onOpenAppliancePicker = {},
                        onToggleFullScreen = {},
                        onPower = {},
                        onMute = {},
                        onNav = { _: RemoteKey -> },
                        onMedia = { _: RemoteKey -> },
                        appliancePanel = {}
                    )

                    "appliance_picker" -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        AppliancePickerDialogContent(
                            selectedOption = RemoteApplianceOption.AIR_CONDITIONER,
                            onSelectOption = {},
                            onOpenIrWizard = {},
                            onOpenSavedDevices = {},
                            onDismiss = {}
                        )
                    }

                    "saved_devices" -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Saved Devices",
                            color = palette.textMain,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        SavedDevicesListContent(
                            devices = rememberSampleAuditDevices(),
                            activeDeviceId = "wifi:TCL_GOOGLE_TV:192.168.1.50",
                            onSelectDevice = {},
                            onDeleteDevice = {},
                            customRemotes = listOf(
                                CustomIrRemote(
                                    id = "daikin_ac",
                                    name = "Bedroom AC",
                                    applianceType = "Air Conditioner",
                                    buttons = listOf(
                                        CustomIrButton("p", "Power", 38_000, intArrayOf(9000, 4500))
                                    )
                                )
                            )
                        )
                    }

                    "tools_grid" -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        ToolsHomeGridContent(
                            selectedTool = DeckoraTool.CLIPBOARD_SYNC,
                            statusByTool = mapOf(
                                DeckoraTool.CLIPBOARD_SYNC to "SHOT READY",
                                DeckoraTool.FILE_TRANSFER to "LAN WI-FI",
                                DeckoraTool.MEDIA_HTPC to "LINKED",
                                DeckoraTool.PRESENTER to "READY",
                                DeckoraTool.APPS_POWER to "READY",
                                DeckoraTool.WEBCAM_HUB to "LIVE 24FPS",
                                DeckoraTool.AUDIO_BRIDGE to "SPEAKER ON",
                                DeckoraTool.INPUT_RECEIVER to "LISTENING"
                            ),
                            onSelectTool = {}
                        )
                    }

                    "clipboard_tool" -> {
                        val phoneBmp = remember { makeAuditBitmap(0xFF0E7490.toInt(), "PHONE") }
                        val laptopBmp = remember { makeAuditBitmap(0xFF4F46E5.toInt(), "LAPTOP") }
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(16.dp)
                        ) {
                            ClipboardTransferPanelContent(
                                modeLabel = "Phone <-> PC",
                                syncInProgress = true,
                                textDraft = "ssh harold@192.168.1.42 -p 2222",
                                peerStatus = "Connected to Workstation PC (192.168.1.42).",
                                hasPhoneScreenshot = true,
                                hasLaptopScreenshot = true,
                                screenshotMode = "Both",
                                onTextChange = {},
                                onSendText = {},
                                onPullText = {},
                                onCaptureScreenshot = {},
                                onSaveScreenshot = {},
                                phoneBitmap = phoneBmp,
                                laptopBitmap = laptopBmp,
                                webHubUrl = "http://192.168.1.18:8080/clipboard"
                            )
                        }
                    }

                    "file_transfer" -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        FileTransferPanelContent(
                            selectedTransport = null,
                            availableTransports = listOf(
                                FileTransportType.LAN_WIFI,
                                FileTransportType.HOTSPOT,
                                FileTransportType.WIFI_DIRECT,
                                FileTransportType.BLUETOOTH
                            ),
                            transferInProgress = true,
                            transferProgress = 0.64f,
                            transferDetail = "12.8 MB / 20.0 MB via LAN Wi-Fi",
                            selectedFileName = "Deckora_Demo_Clip.mp4 (20.0 MB)",
                            onSelectTransport = {},
                            onPickFile = {},
                            onSendFile = {},
                            onCancelTransfer = {},
                            speedLabel = "18.4 MB/s",
                            fallbackNotice = "",
                            activeTransportLabel = "LAN Wi-Fi"
                        )
                    }

                    "settings_invite" -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        SettingsInviteShareContent(
                            isOnline = true,
                            appVersion = "1.7.0",
                            preparingOfflineApk = false,
                            onInviteOrShare = {},
                            onLocalWifiApkShare = {},
                            onOpenReleases = {},
                            statusNote = "Online mode: shares GitHub Releases link"
                        )
                        SettingsInviteShareContent(
                            isOnline = false,
                            appVersion = "1.7.0",
                            preparingOfflineApk = false,
                            onInviteOrShare = {},
                            onLocalWifiApkShare = {},
                            onOpenReleases = {},
                            statusNote = "Offline mode: shares installed APK via Bluetooth"
                        )
                    }

                    "progress_states" -> Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "Animated Progress & Connection States",
                            color = palette.textMain,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.panel, RoundedCornerShape(16.dp))
                                .border(1.dp, palette.borderSubtle, RoundedCornerShape(16.dp))
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DeckoraConnectingBadge(status = "Connecting...", connected = false)
                            DeckoraConnectingBadge(status = "Scanning peers...", connected = false)
                            DeckoraConnectingBadge(status = "Paired", connected = true)
                        }
                        DeckoraAnimatedProgressBanner(
                            title = "Scanning local Wi-Fi & Wi-Fi Direct",
                            detail = "Looking for Deckora TVs, PCs, and nearby phones...",
                            active = true,
                            progress = null
                        )
                        DeckoraAnimatedProgressBanner(
                            title = "Syncing laptop screenshot",
                            detail = "Receiving compressed payload via Web Hub bridge",
                            active = true,
                            progress = 0.45f,
                            accent = palette.secondary
                        )
                        DeckoraTransferProgressCard(
                            title = "Presentation_Deck_v7.pdf",
                            transportLabel = "LAN Wi-Fi",
                            progress = 0.68f,
                            detail = "13.6 MB / 20.0 MB",
                            active = true,
                            speedLabel = "21.2 MB/s",
                            fallbackNotice = "Auto-selected fastest transport (LAN > Hotspot > P2P > BT)",
                            onCancel = {}
                        )
                    }

                    else -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Unknown audit screen: $screen",
                            color = palette.danger,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

private fun rememberSampleAuditDevices(): List<SavedDevice> = listOf(
    SavedDevice(
        id = "wifi:TCL_GOOGLE_TV:192.168.1.50",
        name = "Living Room TCL",
        type = SavedDeviceType.WIFI_TV,
        brand = Brand.TCL_GOOGLE_TV,
        host = "192.168.1.50",
        lastUsedMs = 1000L
    ),
    SavedDevice(
        id = "winput:lan:192.168.1.42",
        name = "Studio Workstation PC",
        type = SavedDeviceType.WIFI_INPUT,
        host = "192.168.1.42",
        inputTarget = WifiInputTarget.PC,
        lastUsedMs = 900L
    ),
    SavedDevice(
        id = "winput:lan:192.168.1.77",
        name = "Harold Pixel 8",
        type = SavedDeviceType.WIFI_INPUT,
        host = "192.168.1.77",
        inputTarget = WifiInputTarget.ANDROID,
        lastUsedMs = 800L
    ),
    SavedDevice(
        id = "bt:AA:BB:CC:DD:EE:FF",
        name = "Office Bluetooth HID",
        type = SavedDeviceType.BLUETOOTH_HID,
        btAddress = "AA:BB:CC:DD:EE:FF",
        btMouse = true,
        lastUsedMs = 700L
    ),
    SavedDevice(
        id = "ir:daikin_ac",
        name = "Bedroom Daikin AC",
        type = SavedDeviceType.CUSTOM_IR,
        irRemoteId = "daikin_ac",
        applianceCategory = ApplianceCategory.AIR_CONDITIONER,
        lastUsedMs = 600L
    )
)

private fun makeAuditBitmap(bgColor: Int, label: String): Bitmap {
    val bmp = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.drawColor(bgColor)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 36f
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    canvas.drawText(label, 160f, 102f, paint)
    return bmp
}
