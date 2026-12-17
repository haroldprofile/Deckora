package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RemoteHubBrandingTest {

    private fun resolveRepoFile(relativeFromRepoRoot: String): File {
        val candidates = listOf(
            File(relativeFromRepoRoot),
            File("..", relativeFromRepoRoot)
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate '$relativeFromRepoRoot' from ${File(".").absolutePath}")
    }

    @Test
    fun androidManifestAndStringsUseRemoteHubDisplayLabels() {
        val manifest = resolveRepoFile("app/src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertTrue(manifest.contains("android:label=\"RemoteHub\""))

        val strings = resolveRepoFile("app/src/main/res/values/strings.xml").readText(Charsets.UTF_8)
        assertTrue(strings.contains(">RemoteHub force-rotate<"))
        assertTrue(strings.contains(">RemoteHub input receiver<"))
    }

    @Test
    fun packageIdsUpdaterAndDeveloperCreditArePreserved() {
        val gradleKts = resolveRepoFile("app/build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(gradleKts.contains("namespace = \"com.harold.tvremote\""))
        assertTrue(gradleKts.contains("applicationId = \"com.harold.tvremote\""))
        assertTrue(gradleKts.contains("signingConfigs"))

        val settingsTab = resolveRepoFile("app/src/main/java/com/harold/tvremote/SettingsTab.kt").readText(Charsets.UTF_8)
        assertTrue(settingsTab.contains("title = \"RemoteHub\""))
        assertTrue(settingsTab.contains("value = \"Harold Trinidad\""))

        val updater = resolveRepoFile("app/src/main/java/com/harold/tvremote/Updater.kt").readText(Charsets.UTF_8)
        assertTrue(updater.contains("OWNER = \"haroldprofile\""))
        assertTrue(updater.contains("REPO = \"TvRemote\""))

        val settingsGradle = resolveRepoFile("settings.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(settingsGradle.contains("rootProject.name = \"TvRemote\""))
    }

    @Test
    fun webHubExposesRemoteHubBrandingWhilePreservingWireAndLauncherCompatibility() {
        val index = MjpegHttpServer.indexHtml()
        assertTrue(index.contains("<title>RemoteHub PC Hub</title>"))
        assertTrue(index.contains("RemoteHub PC Hub"))
        assertTrue(index.contains("TvRemote-Webcam.bat"))
        assertTrue(index.contains("TvRemote-Speaker.bat"))
        assertTrue(index.contains("Start-TvRemote-Input.bat"))

        val pair = MjpegHttpServer.pairHtml("192.168.1.42", 8080)
        assertTrue(pair.contains("<title>RemoteHub Quick PC Setup</title>"))
        assertTrue(pair.contains("RemoteHub Quick Setup"))
        assertTrue(pair.contains("TvRemote-Webcam.bat"))
        assertTrue(pair.contains("TvRemote-Speaker.bat"))
        assertTrue(pair.contains("Start-TvRemote-Input.bat"))

        // Discovery protocol & .bat generators preserve TvRemote wire tokens
        assertEquals("TVREMOTE_DISCOVER", PcDiscoveryResponder.PROBE_PAYLOAD)
        val reply = PcDiscoveryResponder.buildReplyJson("Pixel", 8080, 50005, true, false)
        assertTrue(reply.contains("\"app\":\"TvRemote\""))

        val webcamBat = MjpegHttpServer.downloadableWebcamBat("192.168.1.42")
        assertTrue(webcamBat.contains("TVREMOTE_DISCOVER"))
        assertTrue(webcamBat.contains("info.get('app') == 'TvRemote'"))

        val speakerBat = MjpegHttpServer.downloadableSpeakerBat("192.168.1.42")
        assertTrue(speakerBat.contains("TVREMOTE_DISCOVER"))
        assertTrue(speakerBat.contains("info.get('app') == 'TvRemote'"))
    }
}
