package com.harold.tvremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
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
        assertTrue(html.contains("<img src=\"/video\""))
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
}
