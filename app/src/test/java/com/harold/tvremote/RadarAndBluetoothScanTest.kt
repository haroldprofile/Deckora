package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarAndBluetoothScanTest {

    @Test
    fun bluetoothEnableFlowCoversFullDecisionMatrix() {
        assertEquals(
            BtScanStep.UNSUPPORTED_NO_ADAPTER,
            BluetoothEnableFlow.planScan(
                btPresent = false,
                missingPerms = listOf("android.permission.BLUETOOTH_SCAN"),
                btEnabled = false
            )
        )
        assertEquals(
            BtScanStep.REQUEST_PERMISSIONS,
            BluetoothEnableFlow.planScan(
                btPresent = true,
                missingPerms = listOf("android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"),
                btEnabled = false
            )
        )
        assertEquals(
            BtScanStep.REQUEST_ENABLE_BT,
            BluetoothEnableFlow.planScan(
                btPresent = true,
                missingPerms = emptyList(),
                btEnabled = false
            )
        )
        assertEquals(
            BtScanStep.READY_TO_SCAN,
            BluetoothEnableFlow.planScan(
                btPresent = true,
                missingPerms = emptyList(),
                btEnabled = true
            )
        )
    }

    @Test
    fun partitionDevicesSplitsPairedAndAvailableAndAppliesFiltersWithoutBreakingBuildNodes() {
        val savedTv = SavedDevice(
            id = SavedDevice.wifiId(Brand.SAMSUNG, "192.168.1.20"),
            name = "Living Room Samsung",
            type = SavedDeviceType.WIFI_TV,
            brand = Brand.SAMSUNG,
            host = "192.168.1.20"
        )
        val savedPc = SavedDevice(
            id = SavedDevice.wifiInputId("192.168.1.50"),
            name = "Desk PC",
            type = SavedDeviceType.WIFI_INPUT,
            host = "192.168.1.50",
            port = 50007
        )
        val bondedBt = BluetoothDiscoveredDevice(
            name = "Work Laptop",
            address = "11:22:33:44:55:66",
            bonded = true
        )
        val availableBt = BluetoothDiscoveredDevice(
            name = "Bedroom TV BT",
            address = "aa:bb:cc:dd:ee:ff",
            rssi = -54,
            bonded = false
        )
        val duplicateBondedBt = BluetoothDiscoveredDevice(
            name = "Work Laptop Duplicate",
            address = "11:22:33:44:55:66",
            rssi = -40,
            bonded = false
        )

        val wifiTvs = listOf(
            FoundTv("Living Room Samsung", "192.168.1.20"),
            FoundTv("Guest TCL TV", "192.168.1.33")
        )
        val inputPeers = listOf(
            DiscoveredPcPeer(
                ip = "192.168.1.50",
                name = "Desk PC",
                webcamPort = 8080,
                audioPort = 50005,
                webcamRunning = false,
                speakerRunning = false,
                inputPort = 50007,
                inputRunning = true,
                role = "pc",
                platform = "windows"
            ),
            DiscoveredPcPeer(
                ip = "192.168.1.88",
                name = "Spare Phone",
                webcamPort = 8080,
                audioPort = 50005,
                webcamRunning = false,
                speakerRunning = false,
                inputPort = 50007,
                inputRunning = true,
                role = "phone",
                platform = "android"
            )
        )
        val p2pPeers = listOf(
            WifiDirectPeer("Pixel-P2P", "AA:11:22:33:44:55", isGroupOwner = true)
        )

        // Default ALL + showPaired + showAvailable
        val allPartitioned = RadarScannerLogic.partitionDevices(
            wifiTvs = wifiTvs,
            inputPeers = inputPeers,
            p2pPeers = p2pPeers,
            pairedBtDevices = listOf(bondedBt),
            availableBtDevices = listOf(availableBt, duplicateBondedBt),
            savedDevices = listOf(savedTv, savedPc),
            activeHost = "192.168.1.50",
            activeBtAddress = "11:22:33:44:55:66",
            options = RadarFilterOptions()
        )

        // Paired contains bonded BT + saved TV + saved PC (3 items)
        assertEquals(3, allPartitioned.paired.size)
        assertTrue(allPartitioned.paired.all { it.isPaired })
        assertTrue(allPartitioned.paired.any { it.kind == RadarDeviceKind.BLUETOOTH && it.isActive })
        assertTrue(allPartitioned.paired.any { it.kind == RadarDeviceKind.WIFI_INPUT_PC && it.isActive })

        // Available excludes already-saved TV (192.168.1.20), already-saved PC (192.168.1.50), and bonded BT
        assertEquals(4, allPartitioned.available.size)
        assertTrue(allPartitioned.available.none { it.isPaired })
        assertEquals(
            setOf("192.168.1.33", "192.168.1.88", "AA:11:22:33:44:55", "AA:BB:CC:DD:EE:FF"),
            allPartitioned.available.map { it.address }.toSet()
        )
        assertEquals(7, allPartitioned.radarNodes.size)

        // Category filter: BLUETOOTH
        val btOnly = RadarScannerLogic.partitionDevices(
            wifiTvs = wifiTvs,
            inputPeers = inputPeers,
            p2pPeers = p2pPeers,
            pairedBtDevices = listOf(bondedBt),
            availableBtDevices = listOf(availableBt, duplicateBondedBt),
            savedDevices = listOf(savedTv, savedPc),
            options = RadarFilterOptions(categoryFilter = RadarCategoryFilter.BLUETOOTH)
        )
        assertEquals(1, btOnly.paired.size)
        assertEquals(1, btOnly.available.size)
        assertTrue(btOnly.radarNodes.all { it.kind == RadarDeviceKind.BLUETOOTH })

        // Category filter: WIFI_TV
        val tvOnly = RadarScannerLogic.partitionDevices(
            wifiTvs = wifiTvs,
            inputPeers = inputPeers,
            p2pPeers = p2pPeers,
            pairedBtDevices = listOf(bondedBt),
            availableBtDevices = listOf(availableBt),
            savedDevices = listOf(savedTv, savedPc),
            options = RadarFilterOptions(categoryFilter = RadarCategoryFilter.WIFI_TV)
        )
        assertEquals(1, tvOnly.paired.size)
        assertEquals(1, tvOnly.available.size)
        assertTrue(tvOnly.radarNodes.all { it.kind == RadarDeviceKind.WIFI_TV })

        // Category filter: PC_INPUT
        val pcInputOnly = RadarScannerLogic.partitionDevices(
            wifiTvs = wifiTvs,
            inputPeers = inputPeers,
            p2pPeers = p2pPeers,
            pairedBtDevices = listOf(bondedBt),
            availableBtDevices = listOf(availableBt),
            savedDevices = listOf(savedTv, savedPc),
            options = RadarFilterOptions(categoryFilter = RadarCategoryFilter.PC_INPUT)
        )
        assertEquals(1, pcInputOnly.paired.size)
        assertEquals(2, pcInputOnly.available.size)
        assertTrue(
            pcInputOnly.radarNodes.all {
                it.kind == RadarDeviceKind.WIFI_INPUT_PC ||
                    it.kind == RadarDeviceKind.WIFI_INPUT_PHONE ||
                    it.kind == RadarDeviceKind.WIFI_DIRECT
            }
        )

        // Visibility toggles: hide paired
        val availableOnly = RadarScannerLogic.partitionDevices(
            wifiTvs = wifiTvs,
            inputPeers = inputPeers,
            p2pPeers = p2pPeers,
            pairedBtDevices = listOf(bondedBt),
            availableBtDevices = listOf(availableBt),
            savedDevices = listOf(savedTv, savedPc),
            options = RadarFilterOptions(showPaired = false, showAvailable = true)
        )
        assertTrue(availableOnly.paired.isEmpty())
        assertEquals(4, availableOnly.available.size)
        assertEquals(4, availableOnly.radarNodes.size)

        // Visibility toggles: hide available
        val pairedOnly = RadarScannerLogic.partitionDevices(
            wifiTvs = wifiTvs,
            inputPeers = inputPeers,
            p2pPeers = p2pPeers,
            pairedBtDevices = listOf(bondedBt),
            availableBtDevices = listOf(availableBt),
            savedDevices = listOf(savedTv, savedPc),
            options = RadarFilterOptions(showPaired = true, showAvailable = false)
        )
        assertEquals(3, pairedOnly.paired.size)
        assertTrue(pairedOnly.available.isEmpty())
        assertEquals(3, pairedOnly.radarNodes.size)

        // Verify legacy RadarScannerLogic.buildNodes & nodePolarOffset remain intact
        val legacyNodes = RadarScannerLogic.buildNodes(
            wifiTvs = wifiTvs,
            inputPeers = inputPeers,
            p2pPeers = p2pPeers,
            btDevices = listOf("Work Laptop" to "11:22:33:44:55:66"),
            activeHost = "192.168.1.50",
            activeBtAddress = "11:22:33:44:55:66"
        )
        assertEquals(6, legacyNodes.size)
        val (fx, fy) = RadarScannerLogic.nodePolarOffset(0, legacyNodes.size)
        assertTrue(fx in -0.85f..0.85f)
        assertTrue(fy in -0.85f..0.85f)
    }

    @Test
    fun mergeAndFilterAvailableNormalizesMacsExcludesBondedAndDeduplicates() {
        val discovered = listOf(
            BluetoothDiscoveredDevice(name = "", address = " aa:bb:cc:dd:ee:01 ", rssi = -72),
            BluetoothDiscoveredDevice(name = "Living Room PC", address = "AA:BB:CC:DD:EE:01", rssi = -60),
            BluetoothDiscoveredDevice(name = "Already Bonded", address = "11:22:33:44:55:66", rssi = -45),
            BluetoothDiscoveredDevice(name = "Flagged Bonded", address = "22:33:44:55:66:77", rssi = -50, bonded = true),
            BluetoothDiscoveredDevice(name = "Blank Mac", address = "   ", rssi = -40),
            BluetoothDiscoveredDevice(name = "Media Stick", address = "cc:dd:ee:ff:00:11", rssi = -55)
        )
        val bonded = setOf("11:22:33:44:55:66".lowercase())

        val result = BluetoothDiscoveryLogic.mergeAndFilterAvailable(discovered, bonded)

        assertEquals(2, result.size)
        // Sorted by named first, then RSSI descending
        assertEquals("CC:DD:EE:FF:00:11", result[0].address)
        assertEquals("Media Stick", result[0].name)
        assertEquals(-55, result[0].rssi)
        assertFalse(result[0].bonded)

        assertEquals("AA:BB:CC:DD:EE:01", result[1].address)
        assertEquals("Living Room PC", result[1].name)
        assertEquals(-60, result[1].rssi)
        assertFalse(result[1].bonded)
    }

    @Test
    fun radarCategoryFilterFromNameParsesAndFallsBackToAll() {
        RadarCategoryFilter.values().forEach { filter ->
            assertEquals(filter, RadarCategoryFilter.fromName(filter.name))
            assertEquals(filter, RadarCategoryFilter.fromName(" ${filter.name.lowercase()} "))
        }
        assertEquals(RadarCategoryFilter.ALL, RadarCategoryFilter.fromName(null))
        assertEquals(RadarCategoryFilter.ALL, RadarCategoryFilter.fromName(""))
        assertEquals(RadarCategoryFilter.ALL, RadarCategoryFilter.fromName("UNKNOWN_CATEGORY"))
    }
}
