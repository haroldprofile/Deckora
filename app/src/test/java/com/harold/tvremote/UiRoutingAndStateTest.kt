package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiRoutingAndStateTest {

    @Test
    fun allSixAppTabsAndGlobalStatusBarCoordinationAreConsistent() {
        assertEquals(
            listOf("Remote", "Devices", "Touchpad", "Keyboard", "Tools", "Settings"),
            appTabs
        )
        // Remote tab (0) renders hero header -> hide global StatusBar to avoid double header
        assertFalse(shouldShowGlobalStatusBar(tab = 0, isFullScreen = false, irSetupOpen = false))
        // Tabs 1..5 show global StatusBar when not fullscreen and not in IR setup
        for (tab in 1..5) {
            assertTrue(shouldShowGlobalStatusBar(tab = tab, isFullScreen = false, irSetupOpen = false))
            assertFalse(shouldShowGlobalStatusBar(tab = tab, isFullScreen = true, irSetupOpen = false))
            assertFalse(shouldShowGlobalStatusBar(tab = tab, isFullScreen = false, irSetupOpen = true))
        }
    }

    @Test
    fun pcInputUnlocksForBothBluetoothAndWifiInput() {
        assertTrue(RemoteViewModel.supportsPcInputForMode(ConnectionMode.BLUETOOTH))
        assertTrue(RemoteViewModel.supportsPcInputForMode(ConnectionMode.WIFI_INPUT))
        assertFalse(RemoteViewModel.supportsPcInputForMode(ConnectionMode.WIFI))
        assertFalse(RemoteViewModel.supportsPcInputForMode(ConnectionMode.IR))
    }

    @Test
    fun radarScannerBuildsAllDeviceKindsAndMarksActiveNode() {
        val nodes = RadarScannerLogic.buildNodes(
            wifiTvs = listOf(FoundTv("Living Room TV", "192.168.1.20")),
            inputPeers = listOf(
                DiscoveredPcPeer(
                    ip = "192.168.1.50",
                    name = "Desktop PC",
                    webcamPort = 8080,
                    audioPort = 50005,
                    webcamRunning = false,
                    speakerRunning = false,
                    inputPort = 50007,
                    inputRunning = true,
                    role = "pc",
                    platform = "windows"
                ),
                DiscoveredPcPeer(
                    ip = "192.168.49.1",
                    name = "Phone 1",
                    webcamPort = 8080,
                    audioPort = 50005,
                    webcamRunning = false,
                    speakerRunning = true,
                    inputPort = 50007,
                    inputRunning = true,
                    role = "phone",
                    platform = "android"
                )
            ),
            p2pPeers = listOf(WifiDirectPeer("Pixel-P2P", "AA:11:22:33:44:55", isGroupOwner = true)),
            btDevices = listOf("Work Laptop" to "11:22:33:44:55:66"),
            activeHost = "192.168.1.50",
            activeBtAddress = "11:22:33:44:55:66"
        )

        assertEquals(5, nodes.size)
        assertEquals(RadarDeviceKind.WIFI_TV, nodes[0].kind)
        assertFalse(nodes[0].isActive)
        assertEquals(RadarDeviceKind.WIFI_INPUT_PC, nodes[1].kind)
        assertTrue(nodes[1].isActive)
        assertEquals(RadarDeviceKind.WIFI_INPUT_PHONE, nodes[2].kind)
        assertEquals(RadarDeviceKind.WIFI_DIRECT, nodes[3].kind)
        assertEquals(RadarDeviceKind.BLUETOOTH, nodes[4].kind)
        assertTrue(nodes[4].isActive)

        nodes.indices.forEach { idx ->
            val (fx, fy) = RadarScannerLogic.nodePolarOffset(idx, nodes.size)
            assertTrue(fx in -0.85f..0.85f)
            assertTrue(fy in -0.85f..0.85f)
        }
    }

    @Test
    fun rotation180AndAudioBridgeUiStateTransitionsRemainIntact() {
        assertFalse(shouldRotate180(dongleAttached = false, autoRotateEnabled = true))
        assertTrue(shouldRotate180(dongleAttached = true, autoRotateEnabled = true))
        assertFalse(shouldRotate180(dongleAttached = true, autoRotateEnabled = false))

        assertTrue(RemoteViewModel.shouldAutoConnect(ConnectionMode.WIFI_INPUT, "", "", "192.168.49.1"))
        assertFalse(RemoteViewModel.shouldAutoConnect(ConnectionMode.WIFI_INPUT, "192.168.1.10", "", ""))

        assertEquals(
            PlaybackCaptureStatus.REQUIRES_ANDROID_10,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 28,
                hasRecordAudioPermission = true,
                hasProjectionToken = true
            )
        )
        assertEquals(
            PlaybackCaptureStatus.ACTIVE,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 34,
                hasRecordAudioPermission = true,
                hasProjectionToken = true,
                captureActive = true
            )
        )
        assertEquals(
            PlaybackCaptureStatus.APP_CAPTURE_BLOCKED_OR_SILENT,
            AudioCapturePolicy.resolvePlaybackCaptureStatus(
                sdkInt = 34,
                hasRecordAudioPermission = true,
                hasProjectionToken = true,
                captureActive = true,
                sustainedSilence = true
            )
        )
    }
}
