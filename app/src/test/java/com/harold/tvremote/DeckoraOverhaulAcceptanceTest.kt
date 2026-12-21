package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeckoraOverhaulAcceptanceTest {

    private fun readSource(relativePath: String): String {
        val candidates = listOf(
            File("src/main/java/com/harold/tvremote/$relativePath"),
            File("app/src/main/java/com/harold/tvremote/$relativePath")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File("").absolutePath}")
        return file.readText()
    }

    @Test
    fun topTabSequenceAndFullScreenRemoteStateInvariants() {
        assertEquals(listOf("Remote", "Touchpad", "Tools", "Apps"), appTabs)

        // FullScreenMode.REMOTE hides global chrome without forcing landscape orientation or 180° flip
        assertFalse(shouldShowGlobalStatusBar(tab = 0, isFullScreen = true, irSetupOpen = false))
        assertFalse(isLandscapeFullScreenMode(FullScreenMode.REMOTE))
        assertFalse(isLandscapeRotation180Active(FullScreenMode.REMOTE, forceRotate180 = true, rotateUi180 = true))

        // BackHandler precedence: QR_SCANNER > IR_SETUP > OVERLAY > FULL_SCREEN > NONE
        assertEquals(
            BackDismissTarget.QR_SCANNER,
            resolveBackDismissTarget(true, true, "settings", FullScreenMode.REMOTE)
        )
        assertEquals(
            BackDismissTarget.IR_SETUP,
            resolveBackDismissTarget(false, true, "devices", FullScreenMode.REMOTE)
        )
        assertEquals(
            BackDismissTarget.OVERLAY,
            resolveBackDismissTarget(false, false, "devices", FullScreenMode.REMOTE)
        )
        assertEquals(
            BackDismissTarget.FULL_SCREEN,
            resolveBackDismissTarget(false, false, "", FullScreenMode.REMOTE)
        )
        assertEquals(
            BackDismissTarget.NONE,
            resolveBackDismissTarget(false, false, "", FullScreenMode.NONE)
        )

        // Auto-exit full-screen Remote when leaving tab 0 or opening overlay / IR setup
        assertFalse(shouldAutoExitRemoteFullScreen(FullScreenMode.REMOTE, tab = 0, activeOverlay = "", irSetupOpen = false))
        assertTrue(shouldAutoExitRemoteFullScreen(FullScreenMode.REMOTE, tab = 1, activeOverlay = "", irSetupOpen = false))
        assertTrue(shouldAutoExitRemoteFullScreen(FullScreenMode.REMOTE, tab = 2, activeOverlay = "", irSetupOpen = false))
        assertTrue(shouldAutoExitRemoteFullScreen(FullScreenMode.REMOTE, tab = 0, activeOverlay = "devices", irSetupOpen = false))
        assertTrue(shouldAutoExitRemoteFullScreen(FullScreenMode.REMOTE, tab = 0, activeOverlay = "", irSetupOpen = true))
        assertFalse(shouldAutoExitRemoteFullScreen(FullScreenMode.NONE, tab = 2, activeOverlay = "settings", irSetupOpen = true))
    }

    @Test
    fun deckoraToolMappingAndTestTagsMatchSpec() {
        assertEquals(8, DeckoraTool.values().size)
        assertEquals(PcToolsSubTab.MEDIA_HTPC, DeckoraTool.MEDIA_HTPC.toSubTab())
        assertEquals(PcToolsSubTab.PRESENTER, DeckoraTool.PRESENTER.toSubTab())
        assertEquals(PcToolsSubTab.APPS_POWER, DeckoraTool.APPS_POWER.toSubTab())
        assertEquals(PcToolsSubTab.HUB_QR, DeckoraTool.CLIPBOARD_SYNC.toSubTab())
        assertEquals(PcToolsSubTab.HUB_QR, DeckoraTool.FILE_TRANSFER.toSubTab())

        assertEquals(DeckoraTool.WEBCAM_HUB, DeckoraTool.fromSubTab(PcToolsSubTab.HUB_QR))
        assertEquals(DeckoraTool.MEDIA_HTPC, DeckoraTool.fromSubTab(PcToolsSubTab.MEDIA_HTPC))
        assertEquals(DeckoraTool.PRESENTER, DeckoraTool.fromSubTab(PcToolsSubTab.PRESENTER))
        assertEquals(DeckoraTool.APPS_POWER, DeckoraTool.fromSubTab(PcToolsSubTab.APPS_POWER))

        assertEquals("deckora_tab_", DeckoraTestTags.TOP_TAB_PREFIX)
        assertEquals("remote_add_appliance", DeckoraTestTags.REMOTE_ADD_APPLIANCE)
        assertEquals("remote_fullscreen_toggle", DeckoraTestTags.REMOTE_FULLSCREEN_TOGGLE)
        assertEquals("remote_fullscreen_exit", DeckoraTestTags.REMOTE_FULLSCREEN_EXIT)
        assertEquals("appliance_picker_dialog", DeckoraTestTags.APPLIANCE_PICKER_DIALOG)
        assertEquals("appliance_option_", DeckoraTestTags.APPLIANCE_OPTION_PREFIX)
        assertEquals("saved_device_icon_", DeckoraTestTags.SAVED_DEVICE_ICON_PREFIX)
        assertEquals("saved_device_card_", DeckoraTestTags.SAVED_DEVICE_CARD_PREFIX)
        assertEquals("tools_grid", DeckoraTestTags.TOOLS_GRID)
        assertEquals("tools_card_", DeckoraTestTags.TOOLS_CARD_PREFIX)
        assertEquals("tools_back_button", DeckoraTestTags.TOOLS_BACK_BUTTON)
        assertEquals("clipboard_panel", DeckoraTestTags.CLIPBOARD_PANEL)
        assertEquals("file_transfer_panel", DeckoraTestTags.FILE_TRANSFER_PANEL)
        assertEquals("settings_invite_share", DeckoraTestTags.SETTINGS_INVITE_SHARE)
        assertEquals("deckora_progress_banner", DeckoraTestTags.PROGRESS_BANNER)
        assertEquals("deckora_connecting_indicator", DeckoraTestTags.CONNECTING_INDICATOR)
    }

    @Test
    fun activeConnectionStatusHelperDetectsInFlightStates() {
        assertTrue(isActiveConnectionStatus("Connecting...", connected = false))
        assertTrue(isActiveConnectionStatus("Scanning peers", connected = false))
        assertTrue(isActiveConnectionStatus("Syncing clipboard", connected = false))
        assertFalse(isActiveConnectionStatus("Connecting...", connected = true))
        assertFalse(isActiveConnectionStatus("Paired", connected = true))
        assertFalse(isActiveConnectionStatus("Disconnected", connected = false))
    }

    @Test
    fun overhaulUiScreensExposeExpectedTestTagsAndStatelessContracts() {
        val mainSrc = readSource("MainActivity.kt")
        assertTrue(mainSrc.contains("fun DeckoraTopTabStripContent("))
        assertTrue(mainSrc.contains("vm.fullScreenMode == FullScreenMode.REMOTE -> RemoteTab("))

        val remoteSrc = readSource("RemoteTab.kt")
        assertTrue(remoteSrc.contains("fun RemoteTabContent("))
        assertTrue(remoteSrc.contains("DeckoraTestTags.REMOTE_ADD_APPLIANCE"))
        assertTrue(remoteSrc.contains("DeckoraTestTags.REMOTE_FULLSCREEN_TOGGLE"))
        assertTrue(remoteSrc.contains("DeckoraTestTags.REMOTE_FULLSCREEN_EXIT"))

        val pickerSrc = readSource("AppliancePickerDialog.kt")
        assertTrue(pickerSrc.contains("fun AppliancePickerDialogContent("))
        assertTrue(pickerSrc.contains("DeckoraTestTags.APPLIANCE_PICKER_DIALOG"))

        val devicesSrc = readSource("MyDevicePanel.kt")
        assertTrue(devicesSrc.contains("fun SavedDevicesListContent("))
        assertTrue(devicesSrc.contains("DeckoraTestTags.SAVED_DEVICE_ICON_PREFIX"))
        assertTrue(devicesSrc.contains("DeckoraTestTags.SAVED_DEVICE_CARD_PREFIX"))

        val toolsSrc = readSource("PcToolsTab.kt")
        assertTrue(toolsSrc.contains("fun ToolsHomeGridContent("))
        assertTrue(toolsSrc.contains("DeckoraTestTags.TOOLS_GRID"))
        assertTrue(toolsSrc.contains("DeckoraTestTags.TOOLS_BACK_BUTTON"))

        val clipSrc = readSource("ClipboardTransferPanel.kt")
        assertTrue(clipSrc.contains("fun ClipboardTransferPanelContent("))
        assertTrue(clipSrc.contains("DeckoraTestTags.CLIPBOARD_PANEL"))

        val fileSrc = readSource("FileTransferPanel.kt")
        assertTrue(fileSrc.contains("fun FileTransferPanelContent("))
        assertTrue(fileSrc.contains("DeckoraTestTags.FILE_TRANSFER_PANEL"))

        val settingsSrc = readSource("SettingsTab.kt")
        assertTrue(settingsSrc.contains("fun SettingsInviteShareContent("))
        assertTrue(settingsSrc.contains("DeckoraTestTags.SETTINGS_INVITE_SHARE"))
    }
}
