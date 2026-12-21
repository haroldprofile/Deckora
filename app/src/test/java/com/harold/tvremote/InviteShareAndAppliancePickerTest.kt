package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InviteShareAndAppliancePickerTest {

    @Test
    fun inviteSharePlannerRoutesOnlineToGithubReleasesAndOfflineToLocalApk() {
        val online = InviteSharePlanner.plan(isInternetAvailable = true, appVersion = "1.7.0")
        assertEquals(InviteShareMode.ONLINE_GITHUB_RELEASES, online.mode)
        assertEquals("https://github.com/haroldprofile/Deckora/releases/latest", online.releaseUrl)
        assertTrue(online.shareMessage.contains("https://github.com/haroldprofile/Deckora/releases/latest"))
        assertTrue(online.shareMessage.contains("1.7.0"))

        val offline = InviteSharePlanner.plan(isInternetAvailable = false, appVersion = "1.7.0")
        assertEquals(InviteShareMode.OFFLINE_LOCAL_APK, offline.mode)
        assertEquals("https://github.com/haroldprofile/Deckora/releases/latest", offline.releaseUrl)
        assertTrue(offline.shareMessage.contains("offline", ignoreCase = true))

        val blankVerOnline = InviteSharePlanner.plan(isInternetAvailable = true, appVersion = "   ")
        assertTrue(blankVerOnline.shareMessage.contains("1.7.0"))

        // NetworkConnectivityChecker requires both INTERNET and VALIDATED capabilities
        assertTrue(NetworkConnectivityChecker.isInternetValidated(true, true, true))
        assertFalse(NetworkConnectivityChecker.isInternetValidated(true, true, false))
        assertFalse(NetworkConnectivityChecker.isInternetValidated(true, false, true))
        assertFalse(NetworkConnectivityChecker.isInternetValidated(false, true, true))
    }

    @Test
    fun savedDeviceResolvesDistinctIconsAndDecodesLegacyJsonSafely() {
        val wifiTv = SavedDevice(
            id = SavedDevice.wifiId(Brand.SAMSUNG, "192.168.1.10"),
            name = "Living Room TV",
            type = SavedDeviceType.WIFI_TV,
            brand = Brand.SAMSUNG,
            host = "192.168.1.10"
        )
        assertEquals(DeviceIconKind.TV, wifiTv.resolveIconKind())

        val wifiPc = SavedDevice(
            id = SavedDevice.wifiInputId("192.168.1.20", isWifiDirect = false),
            name = "Workstation",
            type = SavedDeviceType.WIFI_INPUT,
            host = "192.168.1.20",
            inputTarget = WifiInputTarget.PC
        )
        assertEquals(DeviceIconKind.PC_LAPTOP, wifiPc.resolveIconKind())

        val wifiPhone = SavedDevice(
            id = SavedDevice.wifiInputId("192.168.1.21", isWifiDirect = false),
            name = "Pixel 8",
            type = SavedDeviceType.WIFI_INPUT,
            host = "192.168.1.21",
            inputTarget = WifiInputTarget.ANDROID
        )
        assertEquals(DeviceIconKind.PHONE, wifiPhone.resolveIconKind())

        val wifiP2p = SavedDevice(
            id = SavedDevice.wifiInputId("192.168.49.1", isWifiDirect = true),
            name = "P2P Peer",
            type = SavedDeviceType.WIFI_INPUT,
            host = "192.168.49.1",
            inputTarget = WifiInputTarget.ANDROID
        )
        assertEquals(DeviceIconKind.WIFI_DIRECT, wifiP2p.resolveIconKind())

        val bt = SavedDevice(
            id = SavedDevice.btId("AA:BB:CC:DD:EE:FF"),
            name = "BT Keyboard",
            type = SavedDeviceType.BLUETOOTH_HID,
            btAddress = "AA:BB:CC:DD:EE:FF"
        )
        assertEquals(DeviceIconKind.BLUETOOTH, bt.resolveIconKind())

        // All IR categories map to distinct icons (directly via applianceCategory and via CustomIrRemote inference)
        val expectedByCategory = mapOf(
            ApplianceCategory.TV to DeviceIconKind.TV,
            ApplianceCategory.AIR_CONDITIONER to DeviceIconKind.AIR_CONDITIONER,
            ApplianceCategory.FAN to DeviceIconKind.FAN,
            ApplianceCategory.AUDIO to DeviceIconKind.AUDIO,
            ApplianceCategory.SET_TOP_BOX to DeviceIconKind.SET_TOP_BOX,
            ApplianceCategory.PROJECTOR to DeviceIconKind.PROJECTOR,
            ApplianceCategory.STREAMING to DeviceIconKind.STREAMING,
            ApplianceCategory.DVD_BLURAY to DeviceIconKind.DVD_BLURAY,
            ApplianceCategory.LED_LIGHTING to DeviceIconKind.LED_LIGHTING
        )
        expectedByCategory.forEach { (category, expectedIcon) ->
            val irByCat = SavedDevice(
                id = SavedDevice.irId("ir_${category.name}"),
                name = category.label,
                type = SavedDeviceType.CUSTOM_IR,
                irRemoteId = "ir_${category.name}",
                applianceCategory = category
            )
            assertEquals(expectedIcon, irByCat.resolveIconKind())

            val customRemote = CustomIrRemote(
                id = "ir_${category.name}",
                name = category.label,
                applianceType = category.label,
                buttons = emptyList()
            )
            val irByCustomRemote = irByCat.copy(applianceCategory = null)
            assertEquals(expectedIcon, irByCustomRemote.resolveIconKind(customRemote))
        }

        val unknownCustomIr = SavedDevice(
            id = SavedDevice.irId("misc"),
            name = "Misc IR",
            type = SavedDeviceType.CUSTOM_IR,
            irRemoteId = "misc"
        )
        assertEquals(
            DeviceIconKind.CUSTOM_IR,
            unknownCustomIr.resolveIconKind(CustomIrRemote("misc", "Misc", "Garage Opener", buttons = emptyList()))
        )

        // Round-trip modern SavedDevice with inputTarget & applianceCategory
        val modernList = listOf(wifiPc, wifiPhone, expectedByCategory.keys.first().let {
            SavedDevice(SavedDevice.irId("ac"), "AC", SavedDeviceType.CUSTOM_IR, irRemoteId = "ac", applianceCategory = ApplianceCategory.AIR_CONDITIONER)
        })
        assertEquals(modernList, SavedDeviceCodec.decode(SavedDeviceCodec.encode(modernList)))

        // Backward-compatible decoding of legacy SavedDevice JSON without inputTarget / applianceCategory
        val legacyJson = """
            [
              {"id":"wifi:SAMSUNG:192.168.1.5","name":"Old TV","type":"WIFI_TV","brand":"SAMSUNG","host":"192.168.1.5","lastUsedMs":100},
              {"id":"winput:lan:192.168.1.9","name":"Old PC","type":"WIFI_INPUT","host":"192.168.1.9","lastUsedMs":200},
              {"id":"ir:custom_1","name":"Old IR","type":"CUSTOM_IR","irRemoteId":"custom_1","lastUsedMs":300}
            ]
        """.trimIndent()
        val decodedLegacy = SavedDeviceCodec.decode(legacyJson)
        assertEquals(3, decodedLegacy.size)
        decodedLegacy.forEach {
            assertNull(it.inputTarget)
            assertNull(it.applianceCategory)
        }
        assertEquals(DeviceIconKind.TV, decodedLegacy[0].resolveIconKind())
        assertEquals(DeviceIconKind.PC_LAPTOP, decodedLegacy[1].resolveIconKind())
        assertEquals(DeviceIconKind.CUSTOM_IR, decodedLegacy[2].resolveIconKind())
    }

    @Test
    fun remoteApplianceOptionsAndSelectorMapModesCategoriesAndClearMismatches() {
        // Every ApplianceCategory has a corresponding RemoteApplianceOption
        ApplianceCategory.values().forEach { cat ->
            val opt = RemoteApplianceOption.fromIrCategory(cat)
            assertEquals(cat, opt.irCategory)
        }

        // SMART_TV: Wi-Fi by default, IR when preferIrForTv = true
        val tvWifiPlan = RemoteApplianceSelector.resolveSelection(
            option = RemoteApplianceOption.SMART_TV,
            preferIrForTv = false
        )
        assertEquals(ConnectionMode.WIFI, tvWifiPlan.connectionMode)
        assertEquals(ApplianceCategory.TV, tvWifiPlan.irCategory)
        assertNull(tvWifiPlan.inputTarget)

        val tvIrPlan = RemoteApplianceSelector.resolveSelection(
            option = RemoteApplianceOption.SMART_TV,
            availableProfiles = listOf(IrProfile("tv_sam", "Samsung", ApplianceCategory.TV, "TV", emptyMap())),
            preferIrForTv = true
        )
        assertEquals(ConnectionMode.IR, tvIrPlan.connectionMode)
        assertEquals("tv_sam", tvIrPlan.resolvedProfileId)

        // PC_LAPTOP & ANDROID_DEVICE map to WIFI_INPUT with distinct targets
        val pcPlan = RemoteApplianceSelector.resolveSelection(RemoteApplianceOption.PC_LAPTOP)
        assertEquals(ConnectionMode.WIFI_INPUT, pcPlan.connectionMode)
        assertEquals(WifiInputTarget.PC, pcPlan.inputTarget)
        assertNull(pcPlan.irCategory)

        val androidPlan = RemoteApplianceSelector.resolveSelection(RemoteApplianceOption.ANDROID_DEVICE)
        assertEquals(ConnectionMode.WIFI_INPUT, androidPlan.connectionMode)
        assertEquals(WifiInputTarget.ANDROID, androidPlan.inputTarget)
        assertNull(androidPlan.irCategory)

        // IR appliance selection resolves matching profile and clears mismatched custom remote
        val fanCustomRemote = CustomIrRemote(
            id = "custom_fan",
            name = "Bedroom Fan",
            applianceType = "Fan",
            buttons = emptyList()
        )
        val acProfile = IrProfile("ac_daikin", "Daikin", ApplianceCategory.AIR_CONDITIONER, "AC", emptyMap())
        val fanProfile = IrProfile("fan_dyson", "Dyson", ApplianceCategory.FAN, "Fan", emptyMap())

        val acPlanWithMismatch = RemoteApplianceSelector.resolveSelection(
            option = RemoteApplianceOption.AIR_CONDITIONER,
            storedProfileIdForCategory = "fan_dyson", // mismatched stored profile should not be picked
            currentCustomRemote = fanCustomRemote,
            availableProfiles = listOf(fanProfile, acProfile)
        )
        assertEquals(ConnectionMode.IR, acPlanWithMismatch.connectionMode)
        assertEquals(ApplianceCategory.AIR_CONDITIONER, acPlanWithMismatch.irCategory)
        assertEquals("ac_daikin", acPlanWithMismatch.resolvedProfileId)
        assertTrue(acPlanWithMismatch.shouldClearIncompatibleCustomRemote)

        val fanPlanCompatible = RemoteApplianceSelector.resolveSelection(
            option = RemoteApplianceOption.FAN,
            storedProfileIdForCategory = "fan_dyson",
            currentCustomRemote = fanCustomRemote,
            availableProfiles = listOf(fanProfile, acProfile)
        )
        assertEquals(ConnectionMode.IR, fanPlanCompatible.connectionMode)
        assertEquals("fan_dyson", fanPlanCompatible.resolvedProfileId)
        assertFalse(fanPlanCompatible.shouldClearIncompatibleCustomRemote)
    }
}
