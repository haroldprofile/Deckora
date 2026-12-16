package com.harold.tvremote

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiDirectLogicTest {

    @Test
    fun requiredPermissionsMatchApiLevel() {
        val legacy = WifiDirectLogic.requiredPermissions(29)
        assertTrue(legacy.contains(Manifest.permission.ACCESS_FINE_LOCATION))
        assertTrue(legacy.contains(Manifest.permission.ACCESS_WIFI_STATE))
        assertTrue(legacy.contains(Manifest.permission.CHANGE_WIFI_STATE))

        val api32 = WifiDirectLogic.requiredPermissions(32)
        assertTrue(api32.contains(Manifest.permission.ACCESS_FINE_LOCATION))

        val api33 = WifiDirectLogic.requiredPermissions(33)
        assertTrue(api33.contains(Manifest.permission.NEARBY_WIFI_DEVICES))
        assertTrue(!api33.contains(Manifest.permission.ACCESS_FINE_LOCATION))
    }

    @Test
    fun groupOwnerIntentAndIpResolutionFollowRoleRules() {
        assertEquals(15, WifiDirectLogic.groupOwnerIntentForRole(isReceiverRole = true))
        assertEquals(0, WifiDirectLogic.groupOwnerIntentForRole(isReceiverRole = false))

        assertNull(WifiDirectLogic.resolveTargetIp(false, false, "192.168.49.1", "192.168.49.2"))

        // Controller as P2P client gets deterministic Group Owner IP directly
        assertEquals(
            "192.168.49.1",
            WifiDirectLogic.resolveTargetIp(true, false, "192.168.49.1", null)
        )

        // Controller accidentally became Group Owner -> uses discovered peer IP on P2P subnet
        assertEquals(
            "192.168.49.42",
            WifiDirectLogic.resolveTargetIp(true, true, "192.168.49.1", "192.168.49.42")
        )
        assertNull(WifiDirectLogic.resolveTargetIp(true, true, "192.168.49.1", null))
    }

    @Test
    fun stateTransitionsCoverDiscoveryConnectAndDisconnect() {
        val s0 = WifiDirectState()
        assertEquals(WifiDirectPhase.IDLE, s0.phase)

        val s1 = WifiDirectLogic.onDiscoveryStarted(s0)
        assertEquals(WifiDirectPhase.DISCOVERING, s1.phase)

        val peer = WifiDirectPeer("Phone 1", "aa:bb:cc:dd:ee:ff", isGroupOwner = true)
        val s2 = WifiDirectLogic.onPeersUpdated(s1, listOf(peer))
        assertEquals(listOf(peer), s2.peers)

        val s3 = WifiDirectLogic.onConnecting(s2, peer)
        assertEquals(WifiDirectPhase.CONNECTING, s3.phase)
        assertEquals("Phone 1", s3.connectedDeviceName)

        val s4 = WifiDirectLogic.onConnectionChanged(
            state = s3,
            groupFormed = true,
            isGroupOwner = false,
            groupOwnerIp = "192.168.49.1"
        )
        assertEquals(WifiDirectPhase.CONNECTED, s4.phase)
        assertEquals("192.168.49.1", s4.groupOwnerIp)

        val s5 = WifiDirectLogic.onConnectionChanged(s4, groupFormed = false, isGroupOwner = false, groupOwnerIp = "")
        assertEquals(WifiDirectPhase.IDLE, s5.phase)
        assertEquals("", s5.groupOwnerIp)

        val sErr = WifiDirectLogic.onError(s1, "Failed")
        assertEquals(WifiDirectPhase.ERROR, sErr.phase)
        val sUnavail = WifiDirectLogic.onUnavailable(s1)
        assertEquals(WifiDirectPhase.UNAVAILABLE, sUnavail.phase)
    }
}
