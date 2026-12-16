package com.harold.tvremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL

class PcToolsProtocolTest {

    @Test
    fun wifiAudioAlignedLengthRoundsDownToStereoFrame() {
        assertEquals(0, WifiAudioConfig.alignedLength(-4))
        assertEquals(0, WifiAudioConfig.alignedLength(0))
        assertEquals(0, WifiAudioConfig.alignedLength(3))
        assertEquals(4, WifiAudioConfig.alignedLength(4))
        assertEquals(1440, WifiAudioConfig.alignedLength(1440))
        assertEquals(1440, WifiAudioConfig.alignedLength(1443))
    }

    @Test
    fun wifiAudioCommandsFormatIpAndFallback() {
        assertEquals(
            "python tools/pc_audio_sender.py <phone-ip> 50005",
            WifiAudioConfig.pythonCommand("")
        )
        assertEquals(
            "python tools/pc_audio_sender.py 192.168.1.42 50005",
            WifiAudioConfig.pythonCommand("192.168.1.42")
        )
        val ff = WifiAudioConfig.ffmpegCommand("192.168.1.42", 50005)
        assertTrue(ff.contains("udp://192.168.1.42:50005"))
        assertTrue(ff.contains("-ar 48000"))
        assertTrue(ff.contains("-ac 2"))
    }

    @Test
    fun mjpegHeadersAndIndexHtmlContainExpectedMarkers() {
        val streamHeader = MjpegHttpServer.streamResponseHeader()
        assertTrue(streamHeader.startsWith("HTTP/1.1 200 OK\r\n"))
        assertTrue(streamHeader.contains("multipart/x-mixed-replace; boundary=frame"))

        val frameHeader = MjpegHttpServer.frameHeader(1234)
        assertTrue(frameHeader.contains("--frame\r\n"))
        assertTrue(frameHeader.contains("Content-Type: image/jpeg\r\n"))
        assertTrue(frameHeader.contains("Content-Length: 1234\r\n\r\n"))

        val html = MjpegHttpServer.indexHtml()
        assertTrue(html.contains("src=\"/video\""))
        assertTrue(html.contains("/api/cmd"))
    }

    @Test
    fun mjpegServerServesIndexAndSnapshotOverLoopback() {
        val freePort = ServerSocket(0).use { it.localPort }
        val server = MjpegHttpServer(port = freePort)
        assertTrue("Server should start on ephemeral port $freePort", server.start())
        try {
            // 1. Index page returns 200 with /video reference
            val indexConn = URL("http://127.0.0.1:$freePort/").openConnection() as HttpURLConnection
            indexConn.connectTimeout = 3000
            indexConn.readTimeout = 3000
            assertEquals(200, indexConn.responseCode)
            val body = indexConn.inputStream.bufferedReader().readText()
            assertTrue(body.contains("/video"))
            indexConn.disconnect()

            // 2. Snapshot before any frame returns 503
            val emptySnap = URL("http://127.0.0.1:$freePort/snapshot").openConnection() as HttpURLConnection
            emptySnap.connectTimeout = 3000
            emptySnap.readTimeout = 3000
            assertEquals(503, emptySnap.responseCode)
            emptySnap.disconnect()

            // 3. Publish a fake JPEG frame and verify /snapshot returns exact bytes
            val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
            server.publishFrame(fakeJpeg)

            val snapConn = URL("http://127.0.0.1:$freePort/snapshot").openConnection() as HttpURLConnection
            snapConn.connectTimeout = 3000
            snapConn.readTimeout = 3000
            assertEquals(200, snapConn.responseCode)
            val received = snapConn.inputStream.readBytes()
            assertArrayEquals(fakeJpeg, received)
            snapConn.disconnect()
        } finally {
            server.stop()
        }
    }

    @Test
    fun pcToolsStateFormatsWebcamUrls() {
        val prevIp = PcToolsState.localIp
        try {
            PcToolsState.localIp = ""
            assertEquals("http://<phone-ip>:8080", PcToolsState.webcamUrl())
            assertEquals("http://<phone-ip>:8080/video", PcToolsState.videoStreamUrl())

            PcToolsState.localIp = "10.0.0.15"
            assertEquals("http://10.0.0.15:8080", PcToolsState.webcamUrl())
            assertEquals("http://10.0.0.15:8080/video", PcToolsState.videoStreamUrl())
        } finally {
            PcToolsState.localIp = prevIp
        }
    }

    @Test
    fun discoveryResponderRepliesToUdpProbeOverLoopback() {
        val freeUdpPort = DatagramSocket(0).use { it.localPort }
        val responder = PcDiscoveryResponder(port = freeUdpPort) {
            PcDiscoveryResponder.buildReplyJson(
                deviceName = "Pixel \"Test\"",
                webcamPort = 8080,
                audioPort = 50005,
                webcamRunning = true,
                speakerRunning = true
            )
        }
        assertTrue(responder.start())
        try {
            DatagramSocket().use { client ->
                client.soTimeout = 3000
                val probe = PcDiscoveryResponder.PROBE_PAYLOAD.toByteArray(Charsets.UTF_8)
                client.send(DatagramPacket(probe, probe.size, InetAddress.getByName("127.0.0.1"), freeUdpPort))
                val buf = ByteArray(512)
                val resp = DatagramPacket(buf, buf.size)
                client.receive(resp)
                val json = String(resp.data, 0, resp.length, Charsets.UTF_8)
                assertTrue(json.contains("\"app\":\"TvRemote\""))
                assertTrue(json.contains("\"webcam\":8080"))
                assertTrue(json.contains("\"audio\":50005"))
                assertTrue(json.contains("\"webcamRunning\":true"))
                assertTrue(json.contains("\"speakerRunning\":true"))
            }
        } finally {
            responder.stop()
        }
    }

    @Test
    fun mjpegServerHandlesWebHubStatusAndCommands() {
        val freePort = ServerSocket(0).use { it.localPort }
        var front = false
        val server = MjpegHttpServer(
            port = freePort,
            onStatusJson = { "{\"front\":$front,\"viewers\":0}" },
            onCommand = { action ->
                if (action == "flip") front = !front
                "{\"front\":$front,\"viewers\":0}"
            }
        )
        assertTrue(server.start())
        try {
            val statusConn = URL("http://127.0.0.1:$freePort/api/status").openConnection() as HttpURLConnection
            assertEquals(200, statusConn.responseCode)
            assertTrue(statusConn.inputStream.bufferedReader().readText().contains("\"front\":false"))
            statusConn.disconnect()

            val cmdConn = URL("http://127.0.0.1:$freePort/api/cmd?action=flip").openConnection() as HttpURLConnection
            cmdConn.requestMethod = "POST"
            assertEquals(200, cmdConn.responseCode)
            assertTrue(cmdConn.inputStream.bufferedReader().readText().contains("\"front\":true"))
            cmdConn.disconnect()
        } finally {
            server.stop()
        }
    }

    @Test
    fun qrCodeEncodesLanUrlsWithSpecFormatAndFinders() {
        assertEquals(0x77C4, QrCode.computeFormatBits(0b01, 0))

        val v2 = QrCode.encode("http://192.168.1.42:8080")
        assertNotNull(v2)
        assertEquals(25, v2!!.size)
        // Top-left finder corners and center must be dark; dark module at (size-8, 8) = (17, 8)
        assertTrue(v2[0, 0])
        assertTrue(v2[3, 3])
        assertTrue(v2[17, 8])

        val v3 = QrCode.encode("http://192.168.100.200:8080/video?stream=hd")
        assertNotNull(v3)
        assertEquals(29, v3!!.size)

        assertNull(QrCode.encode("a".repeat(60)))
    }

    @Test
    fun mjpegServerServesDownloadableOneClickSpeakerBat() {
        val freePort = ServerSocket(0).use { it.localPort }
        val server = MjpegHttpServer(port = freePort)
        assertTrue(server.start())
        try {
            val conn = URL("http://127.0.0.1:$freePort/download/speaker.bat").openConnection() as HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            assertEquals(200, conn.responseCode)
            val disp = conn.getHeaderField("Content-Disposition") ?: ""
            assertTrue(disp.contains("TvRemote-Speaker.bat"))
            val body = conn.inputStream.bufferedReader().readText()
            assertTrue(body.contains("@echo off"))
            assertTrue(body.contains("TVREMOTE_DISCOVER"))
            assertTrue(body.contains("pyaudiowpatch"))
            conn.disconnect()
        } finally {
            server.stop()
        }
    }

    @Test
    fun scanPeersDiscoversResponderOverLoopback() {
        val freeUdpPort = DatagramSocket(0).use { it.localPort }
        val responder = PcDiscoveryResponder(port = freeUdpPort) {
            PcDiscoveryResponder.buildReplyJson(
                deviceName = "Bedroom Phone",
                webcamPort = 8080,
                audioPort = 50005,
                webcamRunning = true,
                speakerRunning = false
            )
        }
        assertTrue(responder.start())
        try {
            val peers = PcDiscoveryResponder.scanPeers(
                timeoutMs = 700,
                targetHost = "127.0.0.1",
                port = freeUdpPort
            )
            assertEquals(1, peers.size)
            assertEquals("127.0.0.1", peers[0].ip)
            assertEquals("Bedroom Phone", peers[0].name)
            assertTrue(peers[0].webcamRunning)
        } finally {
            responder.stop()
        }
    }

    @Test
    fun wifiAudioSenderMonoToStereoDuplicatesSamples() {
        val mono = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55) // odd trailing byte ignored
        val stereo = WifiAudioSender.monoToStereoPcm16(mono, mono.size)
        assertArrayEquals(
            byteArrayOf(0x11, 0x22, 0x11, 0x22, 0x33, 0x44, 0x33, 0x44),
            stereo
        )
    }

    @Test
    fun mjpegViewerParsesMultipartContentLength() {
        val raw = "--frame\r\nContent-Type: image/jpeg\r\nContent-Length: 4321\r\n\r\nBODY"
        val stream = BufferedInputStream(ByteArrayInputStream(raw.toByteArray(Charsets.US_ASCII)))
        assertEquals(4321, readNextPartContentLength(stream))
    }

    @Test
    fun selectBestLanIpv4PrefersWifiOverCellularAndVpn() {
        val mixed = listOf(
            "rmnet_data0" to "10.132.144.160",
            "tun0" to "10.8.0.2",
            "wlan0" to "192.168.1.42"
        )
        assertEquals("192.168.1.42", PcToolsState.selectBestLanIpv4(mixed))

        val p2pOnly = listOf(
            "ccmni0" to "10.99.0.5",
            "p2p-wlan0-0" to "192.168.49.1"
        )
        assertEquals("192.168.49.1", PcToolsState.selectBestLanIpv4(p2pOnly))

        val hotspot = listOf(
            "rmnet_data1" to "10.132.144.160",
            "swlan0" to "192.168.43.1"
        )
        assertEquals("192.168.43.1", PcToolsState.selectBestLanIpv4(hotspot))
    }

    @Test
    fun mjpegServerServesDownloadableOneClickWebcamBat() {
        val freePort = ServerSocket(0).use { it.localPort }
        val server = MjpegHttpServer(port = freePort)
        assertTrue(server.start())
        try {
            val conn = URL("http://127.0.0.1:$freePort/download/webcam.bat").openConnection() as HttpURLConnection
            conn.connectTimeout = 3000
            conn.readTimeout = 3000
            assertEquals(200, conn.responseCode)
            val disp = conn.getHeaderField("Content-Disposition") ?: ""
            assertTrue(disp.contains("TvRemote-Webcam.bat"))
            val body = conn.inputStream.bufferedReader().readText()
            assertTrue(body.contains("@echo off"))
            assertTrue(body.contains("TVREMOTE_DISCOVER"))
            assertTrue(body.contains("pyvirtualcam"))
            conn.disconnect()
        } finally {
            server.stop()
        }
    }
}
