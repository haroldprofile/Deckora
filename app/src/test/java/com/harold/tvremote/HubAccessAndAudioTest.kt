package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

class HubAccessAndAudioTest {

    @Test
    fun hubAccessControllerEnforcesPublicPrivatePinViewOnlyAndBlock() {
        val ac = HubAccessController(initialMode = HubAccessMode.PUBLIC, initialPin = "482910")
        assertEquals("Windows · Edge", HubAccessController.parseDeviceLabel("Mozilla/5.0 (Windows NT 10.0) Edg/130.0"))
        assertEquals("Android · Chrome", HubAccessController.parseDeviceLabel("Mozilla/5.0 (Linux; Android 14) Chrome/129.0"))

        // Public mode grants full access automatically
        assertTrue(ac.canView("192.168.1.5", "Windows"))
        assertTrue(ac.canControl("192.168.1.5"))

        // Switch to Private mode -> new client starts PENDING
        ac.setMode(HubAccessMode.PRIVATE)
        assertFalse(ac.canView("192.168.1.9", "Android"))
        assertEquals(ClientPermission.PENDING, ac.permissionOf("192.168.1.9"))

        // Wrong PIN fails; right PIN unlocks FULL_ACCESS
        assertFalse(ac.submitPin("192.168.1.9", "Android", "000000"))
        assertTrue(ac.submitPin("192.168.1.9", "Android", "482910"))
        assertTrue(ac.canView("192.168.1.9"))
        assertTrue(ac.canControl("192.168.1.9"))

        // Downgrade to VIEW_ONLY -> can view, cannot control
        ac.setPermission("192.168.1.9", ClientPermission.VIEW_ONLY)
        assertTrue(ac.canView("192.168.1.9"))
        assertFalse(ac.canControl("192.168.1.9"))

        // Block -> cannot view, cannot control, PIN cannot override block
        ac.setPermission("192.168.1.9", ClientPermission.BLOCKED)
        assertFalse(ac.canView("192.168.1.9"))
        assertFalse(ac.submitPin("192.168.1.9", "Android", "482910"))
    }

    @Test
    fun mjpegServerEnforcesPrivatePinViewOnlyAndBlockedOverLoopback() {
        val ac = HubAccessController(initialMode = HubAccessMode.PRIVATE, initialPin = "654321")
        val freePort = ServerSocket(0).use { it.localPort }
        val server = MjpegHttpServer(port = freePort, accessController = ac)
        assertTrue(server.start())
        try {
            // 1. Unapproved client gets Private Access Gate on / and 403 on /api/cmd
            val gateConn = URL("http://127.0.0.1:$freePort/").openConnection() as HttpURLConnection
            assertEquals(200, gateConn.responseCode)
            val gateHtml = gateConn.inputStream.bufferedReader().readText()
            assertTrue(gateHtml.contains("Private Deckora Hub"))
            gateConn.disconnect()

            val cmdBlocked = URL("http://127.0.0.1:$freePort/api/cmd?action=flip").openConnection() as HttpURLConnection
            cmdBlocked.requestMethod = "POST"
            assertEquals(403, cmdBlocked.responseCode)
            cmdBlocked.disconnect()

            // 2. Unlock via PIN -> /api/cmd succeeds
            val authConn = URL("http://127.0.0.1:$freePort/api/auth?pin=654321").openConnection() as HttpURLConnection
            authConn.requestMethod = "POST"
            assertEquals(200, authConn.responseCode)
            authConn.disconnect()

            val cmdOk = URL("http://127.0.0.1:$freePort/api/cmd?action=flip").openConnection() as HttpURLConnection
            cmdOk.requestMethod = "POST"
            assertEquals(200, cmdOk.responseCode)
            cmdOk.disconnect()

            // 3. Downgrade to VIEW_ONLY -> /api/status 200, /api/cmd 403
            ac.setPermission("127.0.0.1", ClientPermission.VIEW_ONLY)
            val statusOk = URL("http://127.0.0.1:$freePort/api/status").openConnection() as HttpURLConnection
            assertEquals(200, statusOk.responseCode)
            assertTrue(statusOk.inputStream.bufferedReader().readText().contains("VIEW_ONLY"))
            statusOk.disconnect()

            val cmdViewOnly = URL("http://127.0.0.1:$freePort/api/cmd?action=torch").openConnection() as HttpURLConnection
            cmdViewOnly.requestMethod = "POST"
            assertEquals(403, cmdViewOnly.responseCode)
            cmdViewOnly.disconnect()

            // 4. Block -> / returns 403
            ac.setPermission("127.0.0.1", ClientPermission.BLOCKED)
            val blockedConn = URL("http://127.0.0.1:$freePort/").openConnection() as HttpURLConnection
            assertEquals(403, blockedConn.responseCode)
            blockedConn.disconnect()
        } finally {
            server.stop()
        }
    }

    @Test
    fun webcamAudioWavHeaderAndFixedBatLaunchersAndRecordingHtmlAreValid() {
        val wav = WebcamAudioStreamer.buildStreamingWavHeader()
        assertEquals(44, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))

        val speakerBat = MjpegHttpServer.downloadableSpeakerBat("192.168.1.42")
        val webcamBat = MjpegHttpServer.downloadableWebcamBat("192.168.1.42")
        assertTrue(speakerBat.contains("###PY_START###"))
        assertTrue(webcamBat.contains("###PY_START###"))
        assertFalse("Speaker .bat must not use multiline powershell @' hang", speakerBat.contains("powershell -NoProfile -Command \"@'"))
        assertFalse("Webcam .bat must not use multiline powershell @' hang", webcamBat.contains("powershell -NoProfile -Command \"@'"))

        val html = MjpegHttpServer.indexHtml()
        assertTrue(html.contains("toggleAudio()"))
        assertTrue(html.contains("toggleRecord()"))
        assertTrue(html.contains("MediaRecorder"))
        assertTrue(html.contains("/audio"))
    }
}
