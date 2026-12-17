package com.harold.tvremote

import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class PcProtocolExtensionsTest {

    @Test
    fun roundTripAllNewClientAndServerMessages() {
        val messages = listOf(
            WifiInputMessage.MediaAction(MediaPlayerProfile.YOUTUBE, "seek_fwd"),
            WifiInputMessage.MediaAction(MediaPlayerProfile.SPOTIFY, "like"),
            WifiInputMessage.GetNowPlaying,
            WifiInputMessage.SetVolume(level = 72, muted = false),
            WifiInputMessage.SetVolume(level = null, muted = true),
            WifiInputMessage.GetVolume,
            WifiInputMessage.PresentationAction(mode = "powerpoint", action = "next"),
            WifiInputMessage.PresentationAction(mode = "browser", action = "black_screen"),
            WifiInputMessage.Spotlight(
                enabled = true,
                mode = "laser",
                x = 0.42f,
                y = 0.77f,
                dx = -0.15f,
                dy = 0.25f,
                radius = 120,
                opacity = 0.65f
            ),
            WifiInputMessage.ListPcApps,
            WifiInputMessage.LaunchPcApp("vlc"),
            WifiInputMessage.PowerAction("restart", confirm = true),
            WifiInputMessage.AuthResponse("0123456789abcdef"),
            WifiInputMessage.AuthChallenge("nonce-abc-123"),
            WifiInputMessage.NowPlaying(
                player = "spotify",
                appName = "Spotify",
                title = "Midnight City",
                artist = "M83",
                album = "Hurry Up, We're Dreaming",
                status = "playing",
                positionMs = 45_000L,
                durationMs = 243_000L,
                artworkHash = "deadbeef01234567",
                artworkMime = "image/jpeg",
                artworkBase64 = "AQIDBA=="
            ),
            WifiInputMessage.VolumeStateMsg(level = 64, muted = false),
            WifiInputMessage.SlideInfoMsg(
                slideIndex = 4,
                totalSlides = 18,
                title = "Architecture",
                notes = "Explain dual transport",
                inSlideshow = true
            ),
            WifiInputMessage.PcAppsMsg(
                listOf(
                    PcAppEntry("notepad", "Notepad", "Utilities", "builtin"),
                    PcAppEntry("vlc", "VLC Media Player", "Media", "start_menu")
                )
            ),
            WifiInputMessage.SpotlightStateMsg(
                enabled = true,
                mode = "spotlight",
                x = 0.5f,
                y = 0.5f,
                radius = 140,
                opacity = 0.7f
            ),
            WifiInputMessage.CommandResultMsg(
                ok = true,
                action = "launch_pc_app",
                message = "Launched VLC"
            )
        )

        messages.forEach { msg ->
            val encoded = WifiInputProtocol.encode(msg)
            assertFalse("Single-line JSON must not contain \\n: $encoded", encoded.contains('\n'))
            assertFalse("Single-line JSON must not contain \\r: $encoded", encoded.contains('\r'))
            val parsed = WifiInputProtocol.parse(encoded)
            assertEquals("Failed round-trip for $msg", msg, parsed)
        }
    }

    @Test
    fun protocolClampsInvalidBoundsAndIgnoresUnknownOrOversizedLines() {
        val clampedVol = WifiInputProtocol.parse(
            WifiInputProtocol.encode(WifiInputMessage.SetVolume(level = 999, muted = false))
        ) as WifiInputMessage.SetVolume
        assertEquals(100, clampedVol.level)

        val clampedNegVol = WifiInputProtocol.parse(
            WifiInputProtocol.encode(WifiInputMessage.VolumeStateMsg(level = -25, muted = true))
        ) as WifiInputMessage.VolumeStateMsg
        assertEquals(0, clampedNegVol.level)
        assertTrue(clampedNegVol.muted)

        val clampedSpotlight = WifiInputProtocol.parse(
            WifiInputProtocol.encode(
                WifiInputMessage.Spotlight(
                    enabled = true,
                    mode = "invalid",
                    x = 2.5f,
                    y = -1.2f,
                    dx = 5f,
                    dy = -5f,
                    radius = 900,
                    opacity = 0.05f
                )
            )
        ) as WifiInputMessage.Spotlight
        assertEquals("spotlight", clampedSpotlight.mode)
        assertEquals(1.0f, clampedSpotlight.x!!, 0.0001f)
        assertEquals(0.0f, clampedSpotlight.y!!, 0.0001f)
        assertEquals(1.0f, clampedSpotlight.dx!!, 0.0001f)
        assertEquals(-1.0f, clampedSpotlight.dy!!, 0.0001f)
        assertEquals(260, clampedSpotlight.radius)
        assertEquals(0.2f, clampedSpotlight.opacity!!, 0.0001f)

        val artWithNewlines = WifiInputProtocol.parse(
            WifiInputProtocol.encode(
                WifiInputMessage.NowPlaying(
                    title = "Track",
                    status = "bogus_status",
                    positionMs = -10L,
                    durationMs = -5L,
                    artworkBase64 = "AB\nCD\rEF"
                )
            )
        ) as WifiInputMessage.NowPlaying
        assertEquals("stopped", artWithNewlines.status)
        assertEquals(0L, artWithNewlines.positionMs)
        assertEquals(0L, artWithNewlines.durationMs)
        assertEquals("ABCDEF", artWithNewlines.artworkBase64)

        // Oversized artwork (> 65536 chars) is safely dropped while metadata remains intact
        val hugeArtJson = """{"type":"now_playing","title":"Big","status":"playing","artworkBase64":"${"A".repeat(70_000)}"}"""
        val hugeArtParsed = WifiInputProtocol.parse(hugeArtJson) as WifiInputMessage.NowPlaying
        assertEquals("Big", hugeArtParsed.title)
        assertEquals("", hugeArtParsed.artworkBase64)

        // Unknown / malformed / oversized lines safely return null
        assertNull(WifiInputProtocol.parse("""{"type":"future_message_v99","foo":1}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"set_volume"}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"power_action","action":"rm_rf"}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"launch_pc_app","appId":"   "}"""))
        assertNull(WifiInputProtocol.parse("""{"type":"media_action","player":"vlc","action":""}"""))
        assertNull(WifiInputProtocol.parse("{\"type\":\"ping\",\"pad\":\"${"x".repeat(WifiInputConfig.MAX_INCOMING_CHARS)}\"}"))
    }

    @Test
    fun pairingQrCodecRoundTripsAndRejectsMalformedOrInvalidTokens() {
        val payload = PcPairingQrPayload(
            lanHost = "192.168.1.42",
            port = 50007,
            token = "AbC_123-xyz9",
            pcName = "Harold Desk PC",
            remoteEndpoint = "https://amber-sky.trycloudflare.com/ws?room=42"
        )
        val uri = PcPairingQrCodec.encode(payload)
        assertTrue(uri.startsWith("tvremote://pair?"))
        assertTrue(payload.redactedSummary().contains("Harold Desk PC"))
        assertFalse(payload.redactedSummary().contains(payload.token))

        val parsed = PcPairingQrCodec.parse(uri)
        assertNotNull(parsed)
        assertEquals("192.168.1.42", parsed!!.lanHost)
        assertEquals(50007, parsed.port)
        assertEquals("AbC_123-xyz9", parsed.token)
        assertEquals("Harold Desk PC", parsed.pcName)
        assertEquals("wss://amber-sky.trycloudflare.com/ws?room=42", parsed.remoteEndpoint)

        // Remote-only pairing URI without LAN host is valid
        val remoteOnlyUri = "tvremote://pair?v=1&p=50007&t=tok_9988&n=Workstation&r=https%3A%2F%2Frelay.example%2Fws%3Frole%3Dclient%26room%3Dr1"
        val remoteOnly = PcPairingQrCodec.parse(remoteOnlyUri)
        assertNotNull(remoteOnly)
        assertEquals("", remoteOnly!!.lanHost)
        assertEquals("wss://relay.example/ws?role=client&room=r1", remoteOnly.remoteEndpoint)

        // Invalid / malformed URIs rejected
        assertNull(PcPairingQrCodec.parse(null))
        assertNull(PcPairingQrCodec.parse(""))
        assertNull(PcPairingQrCodec.parse("http://pair?v=1&h=192.168.1.1&t=abcd1234"))
        assertNull(PcPairingQrCodec.parse("tvremote://other?v=1&h=192.168.1.1&t=abcd1234"))
        assertNull(PcPairingQrCodec.parse("tvremote://pair?v=2&h=192.168.1.1&t=abcd1234"))
        assertNull(PcPairingQrCodec.parse("tvremote://pair?v=1&t=abcd1234")) // neither h nor r
        assertNull(PcPairingQrCodec.parse("tvremote://pair?v=1&h=192.168.1.1&p=99999&t=abcd1234"))
        assertNull(PcPairingQrCodec.parse("tvremote://pair?v=1&h=192.168.1.1&t=abc")) // token too short
        assertNull(PcPairingQrCodec.parse("tvremote://pair?v=1&h=192.168.1.1&t=bad+token%21")) // non-URL-safe token
        assertNull(PcPairingQrCodec.parse("tvremote://pair?v=1&r=javascript:alert(1)&t=abcd1234"))
    }

    @Test
    fun endpointResolverNormalizesSchemesAndOrdersLanBeforeRemote() {
        assertEquals("wss://host.example/ws", WifiInputEndpointResolver.normalizeRemoteEndpoint("https://host.example/ws"))
        assertEquals("ws://100.64.0.1:50007", WifiInputEndpointResolver.normalizeRemoteEndpoint("HTTP://100.64.0.1:50007"))

        val both = WifiInputEndpointResolver.buildCandidateChain(
            lanHost = "192.168.1.10",
            lanPort = 50007,
            remoteEndpoint = "https://abc.trycloudflare.com"
        )
        assertEquals(
            listOf(
                EndpointCandidate.LanTcp("192.168.1.10", 50007),
                EndpointCandidate.RemoteWs("wss://abc.trycloudflare.com")
            ),
            both
        )

        val remoteOnlyWs = WifiInputEndpointResolver.buildCandidateChain(
            lanHost = "  ",
            lanPort = 50007,
            remoteEndpoint = "http://relay.local:8765/ws?role=client&room=1"
        )
        assertEquals(
            listOf(EndpointCandidate.RemoteWs("ws://relay.local:8765/ws?role=client&room=1")),
            remoteOnlyWs
        )

        val tcpUri = WifiInputEndpointResolver.buildCandidateChain(
            lanHost = "192.168.1.10",
            lanPort = 50007,
            remoteEndpoint = "tcp://203.0.113.5:50009"
        )
        assertEquals(
            listOf(
                EndpointCandidate.LanTcp("192.168.1.10", 50007),
                EndpointCandidate.RemoteTcp("203.0.113.5", 50009)
            ),
            tcpUri
        )

        assertTrue(WifiInputEndpointResolver.buildCandidateChain("", 50007, "").isEmpty())
    }

    @Test
    fun savedDeviceCodecSupportsRemoteEndpointAndLegacyJson() {
        val legacyJson = """[{"id":"winput:lan:192.168.1.50","name":"Old PC","type":"WIFI_INPUT","host":"192.168.1.50","lastUsedMs":10}]"""
        val legacyDecoded = SavedDeviceCodec.decode(legacyJson)
        assertEquals(1, legacyDecoded.size)
        assertEquals(WifiInputConfig.DEFAULT_PORT, legacyDecoded[0].port)
        assertEquals("", legacyDecoded[0].remoteEndpoint)

        val remoteOnly = SavedDevice(
            id = SavedDevice.wifiInputRemoteId("wss://tunnel.example"),
            name = "Cloud PC",
            type = SavedDeviceType.WIFI_INPUT,
            host = "",
            port = 50011,
            remoteEndpoint = "wss://tunnel.example",
            lastUsedMs = 42L
        )
        val roundTrip = SavedDeviceCodec.decode(SavedDeviceCodec.encode(listOf(remoteOnly)))
        assertEquals(listOf(remoteOnly), roundTrip)

        val emptyBoth = """[{"id":"winput:bad","name":"Invalid","type":"WIFI_INPUT","host":"","remoteEndpoint":""}]"""
        assertTrue(SavedDeviceCodec.decode(emptyBoth).isEmpty())
    }

    @Test
    fun presenterTimerCustomShortcutsAndReconnectPolicyWorkAccurately() {
        // PresenterTimerState
        var timer = PresenterTimerState(targetMinutes = 1)
        assertEquals("00:00", timer.formattedElapsed)
        assertEquals(60, timer.remainingSeconds)
        assertFalse(timer.isOvertime)

        timer = timer.tick(10) // ignored while paused
        assertEquals(0, timer.elapsedSeconds)

        timer = timer.start().tick(45)
        assertEquals("00:45", timer.formattedElapsed)
        assertEquals(15, timer.remainingSeconds)
        assertFalse(timer.isOvertime)

        timer = timer.tick(25) // 70s > 60s
        assertEquals("01:10", timer.formattedElapsed)
        assertEquals(-10, timer.remainingSeconds)
        assertEquals("-00:10", timer.formattedRemaining)
        assertTrue(timer.isOvertime)

        timer = timer.pause().reset()
        assertFalse(timer.running)
        assertEquals(0, timer.elapsedSeconds)

        // CustomShortcutCodec + DefaultPcShortcuts
        assertTrue(DefaultPcShortcuts.presets.size >= 15)
        val custom = listOf(
            CustomPcShortcut("c1", "DevTools", HidKeyMap.CTRL or HidKeyMap.SHIFT, 0x0C, "I", "Browser", false)
        )
        assertEquals(custom, CustomShortcutCodec.decode(CustomShortcutCodec.encode(custom)))
        assertTrue(CustomShortcutCodec.decode("""[{"id":"","label":"bad","usage":4}]""").isEmpty())

        // ReconnectPolicy
        assertTrue(
            ReconnectPolicy.shouldReconnectOnUnlock(
                enabled = true,
                mode = ConnectionMode.WIFI_INPUT,
                hasTarget = true,
                currentStatus = "Disconnected",
                userDisconnected = false,
                nowMs = 5_000L,
                lastAttemptMs = 1_000L
            )
        )
        assertFalse(
            ReconnectPolicy.shouldReconnectOnUnlock(
                enabled = true,
                mode = ConnectionMode.IR,
                hasTarget = true,
                currentStatus = "Not connected",
                userDisconnected = false,
                nowMs = 5_000L,
                lastAttemptMs = 0L
            )
        )
        assertFalse(
            ReconnectPolicy.shouldReconnectOnUnlock(
                enabled = true,
                mode = ConnectionMode.WIFI,
                hasTarget = true,
                currentStatus = "Disconnected",
                userDisconnected = true,
                nowMs = 5_000L,
                lastAttemptMs = 0L
            )
        )
        assertFalse(
            ReconnectPolicy.shouldReconnectOnUnlock(
                enabled = true,
                mode = ConnectionMode.WIFI_INPUT,
                hasTarget = true,
                currentStatus = "Paired",
                userDisconnected = false,
                nowMs = 5_000L,
                lastAttemptMs = 0L
            )
        )
        assertFalse(
            ReconnectPolicy.shouldReconnectOnUnlock(
                enabled = true,
                mode = ConnectionMode.WIFI_INPUT,
                hasTarget = true,
                currentStatus = "Connecting...",
                userDisconnected = false,
                nowMs = 5_000L,
                lastAttemptMs = 0L
            )
        )
        assertFalse(
            ReconnectPolicy.shouldReconnectOnUnlock(
                enabled = true,
                mode = ConnectionMode.WIFI_INPUT,
                hasTarget = true,
                currentStatus = "Disconnected",
                userDisconnected = false,
                nowMs = 2_500L,
                lastAttemptMs = 1_000L,
                cooldownMs = 2_000L
            )
        )
    }

    @Test
    fun wifiInputControllerWebSocketFallbackChallengeAuthPushCallbacksAndCleanClose() {
        val secretToken = "SecretToken_42"
        val nonce = "nonce-hex-9988"
        val expectedHmac = WifiInputProtocol.hmacSha256Hex(secretToken, nonce)

        val serverReceived = LinkedBlockingQueue<WifiInputMessage>()
        val server = MockWebServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = WifiInputProtocol.parse(text) ?: return
                serverReceived.add(msg)
                when (msg) {
                    is WifiInputMessage.Hello -> {
                        assertEquals("Remote Hello must not transmit raw token", "", msg.pin)
                        webSocket.send(WifiInputProtocol.encode(WifiInputMessage.AuthChallenge(nonce)))
                    }
                    is WifiInputMessage.AuthResponse -> {
                        val ok = msg.hmac == expectedHmac
                        webSocket.send(
                            WifiInputProtocol.encode(
                                WifiInputMessage.HelloAck(
                                    ok = ok,
                                    name = "Remote-PC",
                                    platform = "windows",
                                    error = if (ok) "" else "Bad HMAC"
                                )
                            )
                        )
                        if (ok) {
                            webSocket.send(
                                WifiInputProtocol.encode(
                                    WifiInputMessage.NowPlaying(
                                        player = "youtube",
                                        appName = "Chrome",
                                        title = "Kotlin Conf",
                                        artist = "JetBrains",
                                        status = "playing",
                                        artworkHash = "abc123"
                                    )
                                )
                            )
                            webSocket.send(
                                WifiInputProtocol.encode(
                                    WifiInputMessage.VolumeStateMsg(level = 78, muted = false)
                                )
                            )
                            webSocket.send(
                                WifiInputProtocol.encode(
                                    WifiInputMessage.SlideInfoMsg(2, 10, "Intro", "Speak slowly", true)
                                )
                            )
                            webSocket.send(
                                WifiInputProtocol.encode(
                                    WifiInputMessage.PcAppsMsg(listOf(PcAppEntry("vlc", "VLC", "Media")))
                                )
                            )
                            webSocket.send(
                                WifiInputProtocol.encode(
                                    WifiInputMessage.SpotlightStateMsg(true, "laser", 0.3f, 0.4f, 80, 0.5f)
                                )
                            )
                            webSocket.send(
                                WifiInputProtocol.encode(
                                    WifiInputMessage.CommandResultMsg(true, "launch_pc_app", "OK")
                                )
                            )
                        }
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }))
        server.start()

        // Closed TCP port forces immediate LAN failure -> WebSocket fallback
        val closedLanPort = ServerSocket(0).use { it.localPort }
        val wsUrl = server.url("/ws").toString() // http://localhost:... -> normalized to ws://

        val pairedLatch = CountDownLatch(1)
        val nowPlayingLatch = CountDownLatch(1)
        val volumeLatch = CountDownLatch(1)
        val slideLatch = CountDownLatch(1)
        val appsLatch = CountDownLatch(1)
        val spotlightLatch = CountDownLatch(1)
        val cmdResultLatch = CountDownLatch(1)

        var receivedNowPlaying: NowPlayingState? = null
        var receivedVolume: VolumeState? = null
        var receivedSlide: SlideInfoState? = null
        var receivedApps: List<PcAppEntry> = emptyList()
        var receivedSpotlight: SpotlightState? = null
        var receivedCmdResult: WifiInputMessage.CommandResultMsg? = null

        val controller = WifiInputController(
            host = "127.0.0.1",
            port = closedLanPort,
            target = WifiInputTarget.PC,
            pin = secretToken,
            transport = WifiInputTransport.LOCAL_WIFI,
            remoteEndpoint = wsUrl
        ).apply {
            onStatus = { if (it == "Paired") pairedLatch.countDown() }
            onNowPlaying = {
                receivedNowPlaying = it
                nowPlayingLatch.countDown()
            }
            onVolumeState = {
                receivedVolume = it
                volumeLatch.countDown()
            }
            onSlideInfo = {
                receivedSlide = it
                slideLatch.countDown()
            }
            onPcApps = {
                receivedApps = it
                appsLatch.countDown()
            }
            onSpotlightState = {
                receivedSpotlight = it
                spotlightLatch.countDown()
            }
            onCommandResult = {
                receivedCmdResult = it
                cmdResultLatch.countDown()
            }
        }

        try {
            controller.connect()
            assertTrue("Should fall back to WS and pair via HMAC challenge", pairedLatch.await(5, TimeUnit.SECONDS))
            assertEquals("Remote-PC", controller.connectedHostName)
            assertEquals("windows", controller.connectedPlatform)

            assertTrue(nowPlayingLatch.await(3, TimeUnit.SECONDS))
            assertEquals("Kotlin Conf", receivedNowPlaying?.title)
            assertEquals("youtube", receivedNowPlaying?.player)

            assertTrue(volumeLatch.await(3, TimeUnit.SECONDS))
            assertEquals(VolumeState(78, false), receivedVolume)

            assertTrue(slideLatch.await(3, TimeUnit.SECONDS))
            assertEquals(2, receivedSlide?.slideIndex)
            assertEquals("Speak slowly", receivedSlide?.notes)

            assertTrue(appsLatch.await(3, TimeUnit.SECONDS))
            assertEquals(listOf(PcAppEntry("vlc", "VLC", "Media")), receivedApps)

            assertTrue(spotlightLatch.await(3, TimeUnit.SECONDS))
            assertEquals("laser", receivedSpotlight?.mode)

            assertTrue(cmdResultLatch.await(3, TimeUnit.SECONDS))
            assertTrue(receivedCmdResult?.ok == true)

            // Client -> Server commands over WebSocket
            assertEquals(SendResult.Ok, controller.sendMediaAction(MediaPlayerProfile.YOUTUBE, "fullscreen"))
            assertEquals(SendResult.Ok, controller.setVolume(level = 55, muted = false))
            assertEquals(SendResult.Ok, controller.sendPowerAction("lock", confirm = true))

            val sentByClient = mutableListOf<WifiInputMessage>()
            val deadline = System.currentTimeMillis() + 3_000
            while (System.currentTimeMillis() < deadline && sentByClient.size < 5) {
                val m = serverReceived.poll(200, TimeUnit.MILLISECONDS)
                if (m != null) sentByClient.add(m)
            }
            assertTrue(sentByClient.any { it == WifiInputMessage.MediaAction(MediaPlayerProfile.YOUTUBE, "fullscreen") })
            assertTrue(sentByClient.any { it == WifiInputMessage.SetVolume(55, false) })
            assertTrue(sentByClient.any { it == WifiInputMessage.PowerAction("lock", true) })
        } finally {
            controller.close()
            server.shutdown()
        }
    }

    @Test
    fun emptyPinOnAuthChallengeFailsImmediatelyWithoutThrowing() {
        var thrown: IllegalArgumentException? = null
        try {
            WifiInputProtocol.hmacSha256Hex("", "nonce-1")
        } catch (e: IllegalArgumentException) {
            thrown = e
        }
        assertNotNull(thrown)
        assertTrue(thrown!!.message!!.contains("Pairing token/PIN"))

        val server = MockWebServer()
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = WifiInputProtocol.parse(text) ?: return
                if (msg is WifiInputMessage.Hello) {
                    webSocket.send(WifiInputProtocol.encode(WifiInputMessage.AuthChallenge("nonce-empty-pin")))
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }
        }))
        server.start()

        val failedLatch = CountDownLatch(1)
        val statuses = LinkedBlockingQueue<String>()
        val notices = LinkedBlockingQueue<String>()
        val controller = WifiInputController(
            host = "",
            port = WifiInputConfig.DEFAULT_PORT,
            target = WifiInputTarget.PC,
            pin = "   ",
            remoteEndpoint = server.url("/ws").toString()
        ).apply {
            onStatus = {
                statuses.add(it)
                if (it.startsWith("Failed:")) failedLatch.countDown()
            }
            onNotice = { notices.add(it) }
        }

        try {
            val startMs = System.currentTimeMillis()
            controller.connect()
            assertTrue(
                "Empty PIN on auth_challenge must fail immediately without waiting for timeout",
                failedLatch.await(2, TimeUnit.SECONDS)
            )
            val elapsed = System.currentTimeMillis() - startMs
            assertTrue("Expected fast auth failure (<2500ms), took ${elapsed}ms", elapsed < 2_500L)
            assertTrue(statuses.any { it.contains("Pairing token/PIN is required") })
            assertTrue(notices.any { it.contains("Pairing token/PIN is required") })
        } finally {
            controller.close()
            server.shutdown()
        }
    }

    @Test
    fun postCloseConnectAndRapidDoubleConnectBehaveCleanly() {
        // 1. Calling connect() after close() must not emit "Connecting..."
        val closedController = WifiInputController(
            host = "127.0.0.1",
            port = WifiInputConfig.DEFAULT_PORT
        )
        val postCloseStatuses = mutableListOf<String>()
        closedController.onStatus = { postCloseStatuses.add(it) }
        closedController.close()
        closedController.connect()
        assertFalse(
            "connect() after close() must not stick on Connecting...",
            postCloseStatuses.contains("Connecting...")
        )
        assertEquals(listOf("Disconnected"), postCloseStatuses)

        // 2. Rapid double connect() tears down prior resources cleanly and pairs on latest connection
        val server = MockWebServer()
        repeat(2) { idx ->
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val msg = WifiInputProtocol.parse(text) ?: return
                    if (msg is WifiInputMessage.Hello) {
                        webSocket.send(
                            WifiInputProtocol.encode(
                                WifiInputMessage.HelloAck(
                                    ok = true,
                                    name = "PC-$idx",
                                    platform = "windows"
                                )
                            )
                        )
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }
            }))
        }
        server.start()

        val pairedCount = CountDownLatch(2)
        val statuses = LinkedBlockingQueue<String>()
        val controller = WifiInputController(
            host = "",
            port = WifiInputConfig.DEFAULT_PORT,
            target = WifiInputTarget.PC,
            pin = "token123",
            remoteEndpoint = server.url("/ws").toString()
        ).apply {
            onStatus = {
                statuses.add(it)
                if (it == "Paired") pairedCount.countDown()
            }
        }

        try {
            controller.connect()
            controller.connect()
            assertTrue("Both serialized connect() calls should pair cleanly", pairedCount.await(5, TimeUnit.SECONDS))
            assertEquals("PC-1", controller.connectedHostName)
            assertEquals(SendResult.Ok, controller.requestNowPlaying())
            assertFalse(
                "Prior teardown must not emit spurious Disconnected after second connect()",
                statuses.contains("Disconnected")
            )
        } finally {
            controller.close()
            server.shutdown()
        }
    }
}
