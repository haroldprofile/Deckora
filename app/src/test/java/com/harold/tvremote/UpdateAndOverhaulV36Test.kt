package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.zip.ZipInputStream

class UpdateAndOverhaulV36Test {

    @Test
    fun updaterParsesSizeDateAndCompanionExeUrlFromGitHubJson() {
        val sample = """
            {
              "tag_name": "v3.6.0",
              "published_at": "2026-12-30T10:00:00Z",
              "body": "## New\n- Meld update UI\n- Auto clipboard sync",
              "assets": [
                {
                  "name": "TvRemote-3.6.0.apk",
                  "size": 18454937,
                  "browser_download_url": "https://github.com/haroldprofile/Deckora/releases/download/v3.6.0/TvRemote-3.6.0.apk"
                },
                {
                  "name": "DeckoraCompanion-3.6.0.exe",
                  "size": 24117248,
                  "browser_download_url": "https://github.com/haroldprofile/Deckora/releases/download/v3.6.0/DeckoraCompanion-3.6.0.exe"
                }
              ]
            }
        """.trimIndent()

        val info = Updater.parseReleaseJson(sample)
        assertNotNull(info)
        assertEquals("3.6.0", info!!.version)
        assertEquals("2026-12-30", info.publishedDate)
        assertEquals(18454937L, info.sizeBytes)
        assertEquals("17.6 MB", Updater.formatUpdateSize(info.sizeBytes))
        assertEquals(
            "https://github.com/haroldprofile/Deckora/releases/download/v3.6.0/DeckoraCompanion-3.6.0.exe",
            info.companionExeUrl
        )
        assertEquals(info.companionExeUrl, PcCompanionBundle.companionExeDownloadUrl(info.companionExeUrl))
    }

    @Test
    fun clipboardAutoSyncGuardPreventsEchoLoops() {
        val guard = ClipboardAutoSyncGuard()
        assertTrue(guard.shouldSyncText("hello world"))
        assertFalse(guard.shouldSyncText("hello world"))

        guard.recordExternalText("from pc")
        assertFalse(guard.shouldSyncText("from pc"))
        assertTrue(guard.shouldSyncText("from phone"))

        val img = byteArrayOf(1, 2, 3, 4, 5)
        guard.recordExternalBytes(img)
        assertFalse(guard.shouldSyncBytes(img))
        assertTrue(guard.shouldSyncBytes(byteArrayOf(9, 8, 7)))
    }

    @Test
    fun webHubFilesHtmlHasSelectAllAndServesMultiFileZip() {
        val dir = Files.createTempDirectory("deckora-zip-test").toFile()
        val f1 = File(dir, "alpha.txt").apply { writeText("alpha-data") }
        val f2 = File(dir, "beta.txt").apply { writeText("beta-data") }
        val registry = WebHubFileRegistry
        registry.clear()
        try {
            val e1 = registry.stageFile(f1, dir, f1.name, "text/plain", "", isReceived = false)
            val e2 = registry.stageFile(f2, dir, f2.name, "text/plain", "", isReceived = true)

            val html = MjpegHttpServer.filesHtml(listOf(e1, e2), hasApk = false)
            assertTrue(html.contains("selectAllFiles"))
            assertTrue(html.contains("Download Selected (.zip)"))
            assertTrue(html.contains("/download/files.zip"))

            val freePort = java.net.ServerSocket(0).use { it.localPort }
            val server = MjpegHttpServer(port = freePort, fileRegistry = registry)
            server.start()
            try {
                val conn = URL("http://127.0.0.1:$freePort/download/files.zip?ids=${e1.id},${e2.id}")
                    .openConnection() as HttpURLConnection
                assertEquals(200, conn.responseCode)
                assertTrue(conn.contentType.contains("application/zip"))
                val zipBytes = conn.inputStream.readBytes()
                val entries = mutableMapOf<String, String>()
                ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        entries[entry.name] = String(zis.readBytes(), Charsets.UTF_8)
                        entry = zis.nextEntry
                    }
                }
                assertEquals("alpha-data", entries["alpha.txt"])
                assertEquals("beta-data", entries["beta.txt"])
            } finally {
                server.stop()
            }
        } finally {
            registry.clear()
            dir.deleteRecursively()
        }
    }

    @Test
    fun widgetConfigEncodesCustomArrowAndTextButtonsAndPlansKeyboard() {
        val cfg = WidgetConfig(
            appWidgetId = 42,
            deviceId = "tv-living",
            style = WidgetStyle.DARK,
            buttons = listOf(WidgetAction.POWER, WidgetAction.UP, WidgetAction.DOWN, WidgetAction.LEFT, WidgetAction.RIGHT, WidgetAction.OK, WidgetAction.TEXT_INPUT)
        )
        val encoded = WidgetConfigCodec.encode(cfg)
        val decoded = WidgetConfigCodec.decode(42, encoded)
        assertNotNull(decoded)
        assertEquals(cfg.buttons, decoded!!.buttons)

        val dev = SavedDevice(id = "tv-living", name = "Living TV", type = SavedDeviceType.WIFI_TV, brand = Brand.SAMSUNG, host = "192.168.1.50")
        assertEquals(WidgetExecutionPlan.WifiKey(dev, RemoteKey.UP), WidgetCommandPlanner.plan(dev, WidgetAction.UP))
        assertEquals(WidgetExecutionPlan.OpenKeyboard(dev), WidgetCommandPlanner.plan(dev, WidgetAction.TEXT_INPUT))
    }
}
