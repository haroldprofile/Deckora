package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class R4R7AcceptanceTest {

    private fun readSource(fileName: String): String {
        val candidates = listOf(
            File("src/main/java/com/harold/tvremote/$fileName"),
            File("app/src/main/java/com/harold/tvremote/$fileName")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $fileName from ${File("").absolutePath}")
        return file.readText()
    }

    @Test
    fun adaptiveMediaProfilesAndActionsCoverYoutubeNetflixVlcSpotify() {
        assertEquals(MediaPlayerProfile.YOUTUBE, AdaptiveMediaControls.effectiveProfile(MediaPlayerProfile.AUTO, "youtube"))
        assertEquals(MediaPlayerProfile.NETFLIX, AdaptiveMediaControls.effectiveProfile(MediaPlayerProfile.AUTO, "netflix"))
        assertEquals(MediaPlayerProfile.VLC, AdaptiveMediaControls.effectiveProfile(MediaPlayerProfile.AUTO, "vlc"))
        assertEquals(MediaPlayerProfile.SPOTIFY, AdaptiveMediaControls.effectiveProfile(MediaPlayerProfile.AUTO, "spotify"))
        assertEquals(MediaPlayerProfile.GENERIC, AdaptiveMediaControls.effectiveProfile(MediaPlayerProfile.AUTO, "unknown"))
        assertEquals(MediaPlayerProfile.VLC, AdaptiveMediaControls.effectiveProfile(MediaPlayerProfile.VLC, "youtube"))

        val ytActions = AdaptiveMediaControls.actionsFor(MediaPlayerProfile.YOUTUBE).map { it.action }
        assertTrue(ytActions.containsAll(listOf("seek_back", "play_pause", "seek_fwd", "theater", "miniplayer", "captions", "speed_up", "speed_down")))

        val netflixActions = AdaptiveMediaControls.actionsFor(MediaPlayerProfile.NETFLIX).map { it.action }
        assertTrue(netflixActions.containsAll(listOf("seek_back", "play_pause", "seek_fwd", "skip_intro", "fullscreen", "captions", "audio_track")))

        val vlcActions = AdaptiveMediaControls.actionsFor(MediaPlayerProfile.VLC).map { it.action }
        assertTrue(vlcActions.containsAll(listOf("seek_back", "play_pause", "seek_fwd", "captions", "audio_track", "aspect_ratio", "stop")))

        val spotifyActions = AdaptiveMediaControls.actionsFor(MediaPlayerProfile.SPOTIFY).map { it.action }
        assertTrue(spotifyActions.containsAll(listOf("prev", "play_pause", "next", "like", "shuffle", "repeat")))
    }

    @Test
    fun coverArtDecodeEnforces96KbLimitAndRejectsMalformedBase64() {
        assertNull(ArtworkDecodeHelper.decodeBase64WithinLimit(""))
        assertNull(ArtworkDecodeHelper.decodeBase64WithinLimit("not_valid_base64!@#"))

        val validSmall = ByteArray(1024) { (it % 127).toByte() }
        val smallB64 = Base64.getEncoder().encodeToString(validSmall)
        val decodedSmall = ArtworkDecodeHelper.decodeBase64WithinLimit(smallB64)
        assertNotNull(decodedSmall)
        assertEquals(1024, decodedSmall!!.size)

        val exactMax = ByteArray(ArtworkDecodeHelper.MAX_DECODED_BYTES) { 0x42 }
        val exactB64 = Base64.getEncoder().encodeToString(exactMax)
        val decodedExact = ArtworkDecodeHelper.decodeBase64WithinLimit(exactB64)
        assertNotNull(decodedExact)
        assertEquals(ArtworkDecodeHelper.MAX_DECODED_BYTES, decodedExact!!.size)

        val oversized = ByteArray(ArtworkDecodeHelper.MAX_DECODED_BYTES + 1) { 0x42 }
        val oversizedB64 = Base64.getEncoder().encodeToString(oversized)
        assertNull(ArtworkDecodeHelper.decodeBase64WithinLimit(oversizedB64))
    }

    @Test
    fun presenterTimerAndSpotlightClampingBehaveAccurately() {
        var timer = PresenterTimerState(targetMinutes = 0)
        assertEquals(1, timer.safeTargetMinutes)
        timer = timer.withTargetMinutes(999)
        assertEquals(120, timer.safeTargetMinutes)

        timer = PresenterTimerState(targetMinutes = 2).start().tick(90)
        assertEquals("01:30", timer.formattedElapsed)
        assertEquals("00:30", timer.formattedRemaining)
        assertFalse(timer.isOvertime)

        timer = timer.tick(45) // 135s > 120s
        assertEquals("02:15", timer.formattedElapsed)
        assertEquals("-00:15", timer.formattedRemaining)
        assertTrue(timer.isOvertime)

        val paused = timer.pause()
        assertEquals(paused, paused.tick(30))
        val reset = paused.reset()
        assertFalse(reset.running)
        assertEquals(0, reset.elapsedSeconds)

        val spotlightMsg = WifiInputProtocol.parse(
            WifiInputProtocol.encode(
                WifiInputMessage.Spotlight(
                    enabled = true,
                    mode = "LASER",
                    x = -0.5f,
                    y = 1.8f,
                    radius = 10,
                    opacity = 1.5f
                )
            )
        ) as WifiInputMessage.Spotlight
        assertEquals("laser", spotlightMsg.mode)
        assertEquals(0f, spotlightMsg.x!!, 0.0001f)
        assertEquals(1f, spotlightMsg.y!!, 0.0001f)
        assertEquals(30, spotlightMsg.radius)
        assertEquals(0.9f, spotlightMsg.opacity!!, 0.0001f)
    }

    @Test
    fun customShortcutCodecPresetsAndPowerConfirmationGateWork() {
        assertTrue(DefaultPcShortcuts.presets.any { it.id == "builtin_copy" && it.modifiers == HidKeyMap.CTRL })
        assertTrue(DefaultPcShortcuts.presets.any { it.id == "builtin_alt_f4" && it.modifiers == HidKeyMap.ALT })
        assertTrue(DefaultPcShortcuts.presets.any { it.id == "builtin_new_tab" })

        assertEquals("Ctrl+Shift+T", ShortcutKeyCatalog.formatCombo(HidKeyMap.CTRL or HidKeyMap.SHIFT, "T"))
        assertTrue(ShortcutKeyCatalog.keys.any { it.label == "F12" && it.usage == 0x45 })

        val customList = listOf(
            CustomPcShortcut("c_dev", "DevTools", HidKeyMap.CTRL or HidKeyMap.SHIFT, 0x0C, "I", "Custom", false),
            CustomPcShortcut("c_mute", "Win Lock", HidKeyMap.META, 0x0F, "L", "Custom", false)
        )
        assertEquals(customList, CustomShortcutCodec.decode(CustomShortcutCodec.encode(customList)))

        val unconfirmed = WifiInputProtocol.parse(
            WifiInputProtocol.encode(WifiInputMessage.PowerAction("shutdown", confirm = false))
        ) as WifiInputMessage.PowerAction
        assertFalse(unconfirmed.confirm)
        assertEquals("shutdown", unconfirmed.action)

        val confirmed = WifiInputProtocol.parse(
            WifiInputProtocol.encode(WifiInputMessage.PowerAction("cancel_shutdown", confirm = true))
        ) as WifiInputMessage.PowerAction
        assertTrue(confirmed.confirm)
        assertEquals("cancel_shutdown", confirmed.action)
    }

    @Test
    fun endpointResolverAndReconnectPolicyUnlockFlowWorkForRemoteAndLan() {
        assertTrue(
            RemoteViewModel.shouldAutoConnect(
                mode = ConnectionMode.WIFI_INPUT,
                ip = "",
                btAddress = "",
                wifiInputHost = "",
                wifiInputRemoteEndpoint = "wss://demo.trycloudflare.com"
            )
        )
        assertFalse(
            RemoteViewModel.shouldAutoConnect(
                mode = ConnectionMode.WIFI_INPUT,
                ip = "192.168.1.2",
                btAddress = "",
                wifiInputHost = "",
                wifiInputRemoteEndpoint = ""
            )
        )

        val remoteOnlyChain = WifiInputEndpointResolver.buildCandidateChain(
            lanHost = "",
            lanPort = 50007,
            remoteEndpoint = "https://remote-room.example/ws"
        )
        assertEquals(listOf(EndpointCandidate.RemoteWs("wss://remote-room.example/ws")), remoteOnlyChain)

        assertTrue(
            ReconnectPolicy.shouldReconnectOnUnlock(
                enabled = true,
                mode = ConnectionMode.WIFI_INPUT,
                hasTarget = true,
                currentStatus = "Not connected",
                userDisconnected = false,
                nowMs = 10_000L,
                lastAttemptMs = 5_000L
            )
        )
        assertFalse(
            ReconnectPolicy.shouldReconnectOnUnlock(
                enabled = true,
                mode = ConnectionMode.IR,
                hasTarget = true,
                currentStatus = "Not connected",
                userDisconnected = false,
                nowMs = 10_000L,
                lastAttemptMs = 0L
            )
        )
        assertFalse(
            ReconnectPolicy.shouldReconnectOnUnlock(
                enabled = true,
                mode = ConnectionMode.WIFI_INPUT,
                hasTarget = true,
                currentStatus = "Disconnected",
                userDisconnected = true,
                nowMs = 10_000L,
                lastAttemptMs = 0L
            )
        )
    }

    @Test
    fun integrationContractsAndR8ConstraintsArePreserved() {
        val vmSrc = readSource("RemoteViewModel.kt")
        assertTrue(vmSrc.contains("Intent.ACTION_USER_PRESENT"))
        assertTrue(vmSrc.contains("ContextCompat.RECEIVER_EXPORTED"))

        val mainSrc = readSource("MainActivity.kt")
        assertTrue(mainSrc.contains("FullScreenMode.KEYBOARD_TOUCHPAD -> FullScreenKeyboardTouchpad(vm)"))
        assertTrue(mainSrc.contains("vm.onAppForegrounded()"))
        assertEquals(listOf("Remote", "Devices", "Touchpad", "Keyboard", "Tools", "Settings"), appTabs)

        val settingsSrc = readSource("SettingsTab.kt")
        assertTrue(settingsSrc.contains("Harold Trinidad"))
        assertTrue(settingsSrc.contains("Auto-reconnect on unlock"))
        assertTrue(settingsSrc.contains("Remote Endpoint"))

        val toolsSrc = readSource("PcToolsTab.kt")
        assertTrue(toolsSrc.contains("WifiNetworkResolver.observeNetworkChanges"))
        assertTrue(toolsSrc.contains("Lifecycle.Event.ON_RESUME"))
        assertTrue(toolsSrc.contains("No active Wi-Fi or hotspot IP detected"))
    }
}
