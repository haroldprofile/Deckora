package com.harold.tvremote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebHubUiTest {

    @Test
    fun allWebHubPagesUsePixelTealExpressiveThemeWithNoGlassmorphism() {
        val pages = listOf(
            "index" to MjpegHttpServer.indexHtml(),
            "clipboard" to MjpegHttpServer.clipboardHtml(),
            "files" to MjpegHttpServer.filesHtml(emptyList(), hasApk = true),
            "pair" to MjpegHttpServer.pairHtml("192.168.1.20", 8080),
            "gate" to MjpegHttpServer.accessGateHtml("192.168.1.99"),
            "blocked" to MjpegHttpServer.accessBlockedHtml()
        )
        pages.forEach { (name, html) ->
            assertTrue("$name missing dark bg token", html.contains("#0B111E"))
            assertTrue("$name missing light bg token", html.contains("#F6F8FB"))
            assertTrue("$name missing expressive teal token", html.contains("#14B8A6"))
            assertFalse("$name must not contain backdrop-filter glassmorphism", html.contains("backdrop-filter"))
        }

        val index = MjpegHttpServer.indexHtml()
        assertTrue(index.contains("toggleDeckoraTheme()"))
        assertTrue(index.contains("DeckoraCompanion.exe"))
        assertTrue(index.contains("/download/pc-companion.zip"))
        assertTrue(index.contains("/clipboard"))
        assertTrue(index.contains("/files"))
        assertTrue(index.contains("/pair"))

        val files = MjpegHttpServer.filesHtml(emptyList(), hasApk = true)
        assertTrue(files.contains("wavy-fill"))
        assertTrue(files.contains("dropZone"))
        assertTrue(files.contains("/download/deckora.apk"))

        assertTrue("deckora_companion.py" in PcCompanionBundle.COMPANION_FILES)
        assertTrue("Start-Deckora-Companion.bat" in PcCompanionBundle.COMPANION_FILES)
    }
}
