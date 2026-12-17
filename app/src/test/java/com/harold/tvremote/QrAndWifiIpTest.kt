package com.harold.tvremote

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

class QrAndWifiIpTest {

    @Test
    fun selectPreferredIpPrioritizesWifiOverCellularAndVpn() {
        val selected = WifiNetworkResolver.selectPreferredIp(
            wifiLinkIps = listOf("192.168.1.55"),
            otherInterfaceCandidates = listOf(
                "rmnet_data0" to "10.132.144.160",
                "tun0" to "10.8.0.2",
                "swlan0" to "192.168.43.1"
            )
        )
        assertEquals("192.168.1.55", selected)
    }

    @Test
    fun selectPreferredIpIgnoresInvalidWifiIpsAndFallsBackToHotspot() {
        val swlanFallback = WifiNetworkResolver.selectPreferredIp(
            wifiLinkIps = listOf("", "127.0.0.1", "0.0.0.0", "fe80::1"),
            otherInterfaceCandidates = listOf(
                "rmnet_data1" to "10.90.0.14",
                "tun0" to "10.8.0.3",
                "swlan0" to "192.168.43.1"
            )
        )
        assertEquals("192.168.43.1", swlanFallback)

        val apFallback = WifiNetworkResolver.selectPreferredIp(
            wifiLinkIps = emptyList(),
            otherInterfaceCandidates = listOf(
                "ccmni0" to "10.77.0.8",
                "ap0" to "192.168.49.1"
            )
        )
        assertEquals("192.168.49.1", apFallback)

        val ethFallback = WifiNetworkResolver.selectPreferredIp(
            wifiLinkIps = emptyList(),
            otherInterfaceCandidates = listOf(
                "rmnet_data0" to "10.10.0.2",
                "eth0" to "192.168.50.10"
            )
        )
        assertEquals("192.168.50.10", ethFallback)

        assertEquals(
            "",
            WifiNetworkResolver.selectPreferredIp(emptyList(), emptyList())
        )
    }

    @Test
    fun selectPreferredIpFromSnapshotsExcludesVpnEvenWhenMarkedWifi() {
        val selectedWithRealWifi = WifiNetworkResolver.selectPreferredIpFromSnapshots(
            snapshots = listOf(
                WifiNetworkResolver.TransportLinkSnapshot(
                    isWifi = true,
                    isEthernet = false,
                    isVpn = true,
                    ipv4Addresses = listOf("10.8.0.2")
                ),
                WifiNetworkResolver.TransportLinkSnapshot(
                    isWifi = true,
                    isEthernet = false,
                    isVpn = false,
                    ipv4Addresses = listOf("192.168.1.42")
                )
            ),
            otherInterfaceCandidates = listOf("tun0" to "10.8.0.2", "rmnet_data0" to "10.132.0.5")
        )
        assertEquals("192.168.1.42", selectedWithRealWifi)

        val selectedHotspotWhenOnlyVpnSnapshot = WifiNetworkResolver.selectPreferredIpFromSnapshots(
            snapshots = listOf(
                WifiNetworkResolver.TransportLinkSnapshot(
                    isWifi = true,
                    isEthernet = false,
                    isVpn = true,
                    ipv4Addresses = listOf("10.8.0.2")
                )
            ),
            otherInterfaceCandidates = listOf("tun0" to "10.8.0.2", "swlan0" to "192.168.43.1")
        )
        assertEquals("192.168.43.1", selectedHotspotWhenOnlyVpnSnapshot)
    }

    @Test
    fun qrCodeEncodePreservesV2V3AndNullForLongPayloadsWhileEncodeMatrixDecodesLongUris() {
        // Legacy QrCode.encode contract (must remain identical for PcToolsProtocolTest)
        val v2 = QrCode.encode("http://192.168.1.42:8080")
        assertNotNull(v2)
        assertEquals(25, v2!!.size)

        val v3 = QrCode.encode("http://192.168.100.200:8080/video?stream=hd")
        assertNotNull(v3)
        assertEquals(29, v3!!.size)

        assertNull(QrCode.encode("a".repeat(60)))

        // New encodeMatrix handles >100 char tvremote://pair?... URIs and round-trips via QRCodeReader
        val payload = PcPairingQrPayload(
            lanHost = "192.168.1.105",
            port = 50007,
            token = "AbCdEf_123456-xyz",
            pcName = "Living Room HTPC",
            remoteEndpoint = "wss://quick-fox-demo.trycloudflare.com"
        )
        val uri = PcPairingQrCodec.encode(payload)
        assertTrue("Expected pairing URI > 100 chars, got ${uri.length}", uri.length > 100)

        val matrix = QrCode.encodeMatrix(uri)
        assertNotNull("encodeMatrix should succeed for long URI", matrix)
        val m = matrix!!
        assertTrue("Expected matrix size >= 21", m.size >= 21)
        assertEquals(m.size * m.size, m.modules.size)

        // Render with 4-module white quiet zone and decode using ZXing QRCodeReader
        val quiet = 4
        val dim = m.size + quiet * 2
        val pixels = IntArray(dim * dim) { 0xFFFFFFFF.toInt() }
        for (r in 0 until m.size) {
            for (c in 0 until m.size) {
                if (m[r, c]) {
                    pixels[(r + quiet) * dim + (c + quiet)] = 0xFF000000.toInt()
                }
            }
        }
        val source = RGBLuminanceSource(dim, dim, pixels)
        val decoded = QRCodeReader().decode(
            BinaryBitmap(HybridBinarizer(source)),
            mapOf(DecodeHintType.CHARACTER_SET to "UTF-8")
        )
        assertEquals(uri, decoded.text)

        assertNull(QrCode.encodeMatrix(""))
        assertNull(QrCode.encodeMatrix("   "))
        assertNull(QrCode.encodeMatrix("a".repeat(2100)))
    }

    @Test
    fun pcPairingQrCodecRoundTripsAllFieldsAndRejectsInvalidInputs() {
        val original = PcPairingQrPayload(
            lanHost = "192.168.1.88",
            port = 50009,
            token = "Pair_Token_99",
            pcName = "Harold Desk PC",
            remoteEndpoint = "https://demo-host.trycloudflare.com"
        )
        val encoded = PcPairingQrCodec.encode(original)
        val parsed = PcPairingQrCodec.parse(encoded)
        assertNotNull(parsed)
        assertEquals("192.168.1.88", parsed!!.lanHost)
        assertEquals(50009, parsed.port)
        assertEquals("Pair_Token_99", parsed.token)
        assertEquals("Harold Desk PC", parsed.pcName)
        assertEquals("wss://demo-host.trycloudflare.com", parsed.remoteEndpoint)
        assertEquals(1, parsed.version)

        // Remote-only payload (no LAN IP) is valid
        val remoteOnly = PcPairingQrPayload(
            lanHost = "",
            port = 50007,
            token = "RelayToken42",
            pcName = "Office PC",
            remoteEndpoint = "wss://relay.example.com/ws?role=client&room=r1"
        )
        val parsedRemoteOnly = PcPairingQrCodec.parse(PcPairingQrCodec.encode(remoteOnly))
        assertNotNull(parsedRemoteOnly)
        assertEquals("", parsedRemoteOnly!!.lanHost)
        assertEquals("wss://relay.example.com/ws?role=client&room=r1", parsedRemoteOnly.remoteEndpoint)

        // Reject invalid inputs
        assertNull(PcPairingQrCodec.parse(""))
        assertNull(PcPairingQrCodec.parse("https://example.com"))
        assertNull(PcPairingQrCodec.parse("tvremote://pair?v=2&h=192.168.1.2&p=50007&t=ValidToken1"))
        assertNull(PcPairingQrCodec.parse("tvremote://pair?v=1&h=192.168.1.2&p=50007&t=ab"))
        assertNull(PcPairingQrCodec.parse("tvremote://pair?v=1&p=50007&t=ValidToken1"))
        assertNull(PcPairingQrCodec.parse("tvremote://pair?v=1&r=ftp://bad.host&t=ValidToken1"))
    }

    @Test
    fun mjpegServerServesPairSetupPageWithoutSecrets() {
        val prevIp = PcToolsState.localIp
        PcToolsState.localIp = "192.168.1.77"
        val freePort = ServerSocket(0).use { it.localPort }
        val server = MjpegHttpServer(
            port = freePort,
            onStatusJson = { "{\"viewers\":1,\"front\":false,\"hd720p\":true,\"torch\":false,\"speakerRunning\":false}" }
        )
        assertTrue(server.start())
        try {
            val pairConn = URL("http://127.0.0.1:$freePort/pair").openConnection() as HttpURLConnection
            pairConn.connectTimeout = 3000
            pairConn.readTimeout = 3000
            assertEquals(200, pairConn.responseCode)
            val pairBody = pairConn.inputStream.bufferedReader().readText()
            pairConn.disconnect()

            assertTrue(pairBody.contains("Start-TvRemote-Input.bat"))
            assertTrue(pairBody.contains("pc_input_receiver.py"))
            assertTrue(pairBody.contains("/api/status"))
            assertTrue(pairBody.contains("192.168.1.77"))
            assertFalse(pairBody.contains("Pair_Token"))

            val statusAlias = URL("http://127.0.0.1:$freePort/status.json").openConnection() as HttpURLConnection
            assertEquals(200, statusAlias.responseCode)
            val statusBody = statusAlias.inputStream.bufferedReader().readText()
            statusAlias.disconnect()
            assertTrue(statusBody.contains("\"viewers\":1"))
        } finally {
            server.stop()
            PcToolsState.localIp = prevIp
        }
    }
}
