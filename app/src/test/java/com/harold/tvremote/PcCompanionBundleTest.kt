package com.harold.tvremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class PcCompanionBundleTest {

    private fun resolveRepoDir(relativeFromRepoRoot: String): File {
        val candidates = listOf(
            File(relativeFromRepoRoot),
            File("..", relativeFromRepoRoot)
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate directory '$relativeFromRepoRoot' from ${File(".").absolutePath}")
    }

    private fun parseZipEntries(zipBytes: ByteArray): List<Triple<String, Long, ByteArray>> {
        val entries = mutableListOf<Triple<String, Long, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries += Triple(entry.name, entry.time, zis.readBytes())
                zis.closeEntry()
            }
        }
        return entries
    }

    private fun expectedZeroZipEntryTime(): Long {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("probe").apply { time = 0L })
            zos.write(byteArrayOf(1))
            zos.closeEntry()
        }
        return parseZipEntries(baos.toByteArray()).single().second
    }

    @Test
    fun assetsMatchToolsDirectoryByteForByte() {
        val expectedFiles = listOf(
            "Start-Deckora-Companion.bat",
            "deckora_companion.py",
            "Start-TvRemote-Input.bat",
            "pc_input_receiver.py",
            "pc_media_helper.py",
            "pc_spotlight.py",
            "pc_qr.py",
            "pc_relay_server.py",
            "pc_webcam_bridge.py",
            "pc_audio_sender.py"
        )
        assertEquals(expectedFiles, PcCompanionBundle.COMPANION_FILES)
        assertEquals(
            "http://192.168.1.25:8080/download/pc-companion.zip",
            PcCompanionBundle.downloadQrUrl("192.168.1.25")
        )
        assertEquals(
            WebHubTheme.GITHUB_RELEASES_URL,
            PcCompanionBundle.downloadQrUrl("192.168.1.25", preferExeRelease = true)
        )
        assertEquals(
            WebHubTheme.GITHUB_RELEASES_URL,
            PcCompanionBundle.downloadQrUrl("")
        )

        val assetsDir = resolveRepoDir("app/src/main/assets/pc_companion")
        val toolsDir = resolveRepoDir("tools")

        for (name in expectedFiles) {
            val assetFile = File(assetsDir, name)
            val toolFile = File(toolsDir, name)
            assertTrue("Missing bundled asset: ${assetFile.path}", assetFile.isFile)
            assertTrue("Missing source tool: ${toolFile.path}", toolFile.isFile)
            val toolBytes = toolFile.readBytes()
            val assetBytes = assetFile.readBytes()
            assertTrue("Asset $name must not be empty", assetBytes.isNotEmpty())
            assertArrayEquals("Bundled asset $name diverged from tools/$name", toolBytes, assetBytes)
        }
    }

    @Test
    fun buildZipFromDiskProducesDeterministicArchiveWithExactPayloads() {
        val zip1 = PcCompanionBundle.buildZipFromDisk()
        val zip2 = PcCompanionBundle.buildZipFromDisk()
        assertNotNull("buildZipFromDisk() should succeed", zip1)
        assertNotNull("buildZipFromDisk() should succeed on repeat call", zip2)
        assertTrue(zip1!!.isNotEmpty())
        assertArrayEquals("ZIP output must be deterministic across calls", zip1, zip2)

        val expectedTime = expectedZeroZipEntryTime()
        val toolsDir = resolveRepoDir("tools")
        val entries = parseZipEntries(zip1)

        assertEquals(PcCompanionBundle.COMPANION_FILES, entries.map { it.first })
        for ((name, time, payload) in entries) {
            assertFalse("Entry '$name' must be at ZIP root", name.contains("/") || name.contains("\\"))
            assertEquals("Entry '$name' should use deterministic ZipEntry.time", expectedTime, time)
            assertArrayEquals(
                "Entry '$name' payload mismatch",
                File(toolsDir, name).readBytes(),
                payload
            )
        }
    }

    @Test
    fun buildZipReturnsNullWhenAnyEntryMissingOrEmpty() {
        for (target in PcCompanionBundle.COMPANION_FILES) {
            val missingResult = PcCompanionBundle.buildZip { name ->
                if (name == target) null else ByteArrayInputStream("content-$name".toByteArray())
            }
            assertNull("Expected null when '$target' is missing", missingResult)

            val emptyResult = PcCompanionBundle.buildZip { name ->
                val bytes = if (name == target) ByteArray(0) else "content-$name".toByteArray()
                ByteArrayInputStream(bytes)
            }
            assertNull("Expected null when '$target' is empty", emptyResult)
        }

        val validResult = PcCompanionBundle.buildZip { name ->
            ByteArrayInputStream("content-$name".toByteArray())
        }
        assertNotNull(validResult)
        assertEquals(PcCompanionBundle.COMPANION_FILES, parseZipEntries(validResult!!).map { it.first })
    }

    @Test
    fun mjpegServerServesCompanionZipAndQueryVariantOverLoopback() {
        val freePort = ServerSocket(0).use { it.localPort }
        val server = MjpegHttpServer(port = freePort)
        assertTrue("Server should start on ephemeral port $freePort", server.start())
        try {
            val toolsDir = resolveRepoDir("tools")
            for (path in listOf("/download/pc-companion.zip", "/download/pc-companion.zip?v=1")) {
                val conn = URL("http://127.0.0.1:$freePort$path").openConnection() as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                try {
                    assertEquals("GET $path status", 200, conn.responseCode)
                    assertEquals("application/zip", conn.getHeaderField("Content-Type"))
                    assertEquals(
                        "attachment; filename=\"pc-companion.zip\"",
                        conn.getHeaderField("Content-Disposition")
                    )
                    assertEquals("no-store", conn.getHeaderField("Cache-Control"))

                    val body = conn.inputStream.readBytes()
                    assertEquals(body.size.toString(), conn.getHeaderField("Content-Length"))

                    val entries = parseZipEntries(body)
                    assertEquals(PcCompanionBundle.COMPANION_FILES, entries.map { it.first })
                    for ((name, _, payload) in entries) {
                        assertArrayEquals(File(toolsDir, name).readBytes(), payload)
                    }
                } finally {
                    conn.disconnect()
                }
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun mjpegServerReturns503WhenCompanionZipUnavailable() {
        for (provider in listOf<() -> ByteArray?>({ null }, { ByteArray(0) })) {
            val freePort = ServerSocket(0).use { it.localPort }
            val server = MjpegHttpServer(port = freePort, onCompanionZipBytes = provider)
            assertTrue(server.start())
            try {
                val conn = URL("http://127.0.0.1:$freePort/download/pc-companion.zip")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                try {
                    assertEquals(503, conn.responseCode)
                } finally {
                    conn.disconnect()
                }
            } finally {
                server.stop()
            }
        }
    }

    @Test
    fun indexAndPairHtmlIncludeCompanionDownloadAndPreserveCoreMarkers() {
        val index = MjpegHttpServer.indexHtml()
        assertTrue(index.contains("href=\"/download/pc-companion.zip\""))
        assertTrue(index.contains("download=\"pc-companion.zip\""))
        assertTrue(index.contains("src=\"/video\""))
        assertTrue(index.contains("/api/cmd"))
        assertTrue(index.contains("/api/status"))
        assertTrue(index.contains("TvRemote-Webcam.bat"))
        assertTrue(index.contains("TvRemote-Speaker.bat"))
        assertTrue(index.contains("Start-TvRemote-Input.bat"))

        val pair = MjpegHttpServer.pairHtml("192.168.1.50", 8080)
        assertTrue(pair.contains("href=\"/download/pc-companion.zip\""))
        assertTrue(pair.contains("download=\"pc-companion.zip\""))
        assertTrue(pair.contains("/api/status"))
        assertTrue(pair.contains("TvRemote-Webcam.bat"))
        assertTrue(pair.contains("TvRemote-Speaker.bat"))
        assertTrue(pair.contains("Start-TvRemote-Input.bat"))

        val freePort = ServerSocket(0).use { it.localPort }
        val server = MjpegHttpServer(port = freePort)
        assertTrue(server.start())
        try {
            for (route in listOf("/", "/pair")) {
                val conn = URL("http://127.0.0.1:$freePort$route").openConnection() as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                try {
                    assertEquals(200, conn.responseCode)
                    val html = conn.inputStream.bufferedReader().readText()
                    assertTrue("Route $route missing companion download link", html.contains("/download/pc-companion.zip"))
                } finally {
                    conn.disconnect()
                }
            }
        } finally {
            server.stop()
        }
    }
}
