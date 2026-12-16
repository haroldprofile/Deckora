package com.harold.tvremote

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.NetworkInfo
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat

enum class WifiDirectPhase {
    IDLE,
    DISCOVERING,
    CONNECTING,
    CONNECTED,
    UNAVAILABLE,
    ERROR
}

data class WifiDirectPeer(
    val deviceName: String,
    val deviceAddress: String,
    val isGroupOwner: Boolean = false
)

data class WifiDirectState(
    val phase: WifiDirectPhase = WifiDirectPhase.IDLE,
    val peers: List<WifiDirectPeer> = emptyList(),
    val isGroupOwner: Boolean = false,
    val groupOwnerIp: String = "",
    val connectedDeviceName: String = "",
    val statusText: String = "Idle"
)

/**
 * Pure-JVM Wi-Fi Direct state machine, permission rules, and Group Owner IP resolution.
 */
object WifiDirectLogic {

    fun requiredPermissions(sdkInt: Int): List<String> =
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            listOf(
                Manifest.permission.ACCESS_WIFI_STATE,
                Manifest.permission.CHANGE_WIFI_STATE,
                Manifest.permission.NEARBY_WIFI_DEVICES
            )
        } else {
            listOf(
                Manifest.permission.ACCESS_WIFI_STATE,
                Manifest.permission.CHANGE_WIFI_STATE,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }

    fun groupOwnerIntentForRole(isReceiverRole: Boolean): Int =
        if (isReceiverRole) 15 else 0

    fun resolveTargetIp(
        groupFormed: Boolean,
        isGroupOwner: Boolean,
        groupOwnerAddress: String?,
        discoveredPeerIp: String? = null
    ): String? {
        if (!groupFormed) return null
        if (!isGroupOwner) {
            val goIp = groupOwnerAddress?.trim().orEmpty()
            if (goIp.isNotEmpty()) return goIp
        }
        val peerIp = discoveredPeerIp?.trim().orEmpty()
        if (peerIp.isNotEmpty()) return peerIp
        return null
    }

    fun onDiscoveryStarted(state: WifiDirectState): WifiDirectState =
        state.copy(
            phase = WifiDirectPhase.DISCOVERING,
            statusText = "Searching for Wi-Fi Direct peers..."
        )

    fun onPeersUpdated(state: WifiDirectState, peers: List<WifiDirectPeer>): WifiDirectState {
        val nextPhase = if (state.phase == WifiDirectPhase.CONNECTED || state.phase == WifiDirectPhase.CONNECTING) {
            state.phase
        } else {
            WifiDirectPhase.DISCOVERING
        }
        val text = if (state.phase == WifiDirectPhase.CONNECTED) {
            state.statusText
        } else if (peers.isEmpty()) {
            "No Wi-Fi Direct peers nearby yet."
        } else {
            "Found ${peers.size} Wi-Fi Direct peer(s)."
        }
        return state.copy(phase = nextPhase, peers = peers, statusText = text)
    }

    fun onConnecting(state: WifiDirectState, peer: WifiDirectPeer): WifiDirectState =
        state.copy(
            phase = WifiDirectPhase.CONNECTING,
            connectedDeviceName = peer.deviceName,
            statusText = "Connecting to ${peer.deviceName}..."
        )

    fun onConnectionChanged(
        state: WifiDirectState,
        groupFormed: Boolean,
        isGroupOwner: Boolean,
        groupOwnerIp: String,
        peerName: String = state.connectedDeviceName
    ): WifiDirectState {
        if (!groupFormed) {
            return if (state.phase == WifiDirectPhase.CONNECTED || state.phase == WifiDirectPhase.CONNECTING) {
                state.copy(
                    phase = WifiDirectPhase.IDLE,
                    isGroupOwner = false,
                    groupOwnerIp = "",
                    connectedDeviceName = "",
                    statusText = "Wi-Fi Direct disconnected."
                )
            } else {
                state
            }
        }
        val cleanIp = groupOwnerIp.trim()
        val label = peerName.ifBlank { if (isGroupOwner) "Group Host ($cleanIp)" else cleanIp }
        val status = if (isGroupOwner) {
            "Wi-Fi Direct host active ($cleanIp)"
        } else {
            "Wi-Fi Direct connected to $label ($cleanIp)"
        }
        return state.copy(
            phase = WifiDirectPhase.CONNECTED,
            isGroupOwner = isGroupOwner,
            groupOwnerIp = cleanIp,
            connectedDeviceName = label,
            statusText = status
        )
    }

    fun onDisconnected(state: WifiDirectState): WifiDirectState =
        state.copy(
            phase = WifiDirectPhase.IDLE,
            isGroupOwner = false,
            groupOwnerIp = "",
            connectedDeviceName = "",
            statusText = "Wi-Fi Direct idle"
        )

    fun onUnavailable(state: WifiDirectState, reason: String = "Wi-Fi Direct is disabled or unavailable."): WifiDirectState =
        state.copy(
            phase = WifiDirectPhase.UNAVAILABLE,
            isGroupOwner = false,
            groupOwnerIp = "",
            statusText = reason
        )

    fun onError(state: WifiDirectState, message: String): WifiDirectState =
        state.copy(
            phase = WifiDirectPhase.ERROR,
            statusText = message
        )
}

/**
 * Android WifiP2pManager wrapper for peer-to-peer Wi-Fi Direct connection without an external router.
 */
@SuppressLint("MissingPermission")
class WifiDirectManager(private val context: Context) {

    var onStateChanged: ((WifiDirectState) -> Unit)? = null
    var onTargetIpResolved: ((String) -> Unit)? = null

    @Volatile
    var currentState: WifiDirectState = WifiDirectState()
        private set

    private val manager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private var channel: WifiP2pManager.Channel? =
        manager?.initialize(context, Looper.getMainLooper(), null)
    private var receiverRegistered = false

    private val intentFilter = IntentFilter().apply {
        addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val p2pState = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    if (p2pState != WifiP2pManager.WIFI_P2P_STATE_ENABLED) {
                        updateState(WifiDirectLogic.onUnavailable(currentState, "Turn Wi-Fi on for Wi-Fi Direct."))
                    } else if (currentState.phase == WifiDirectPhase.UNAVAILABLE) {
                        updateState(WifiDirectLogic.onDisconnected(currentState))
                    }
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    requestPeers()
                }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    @Suppress("DEPRECATION")
                    val networkInfo = intent.getParcelableExtra<NetworkInfo>(WifiP2pManager.EXTRA_NETWORK_INFO)
                    if (networkInfo?.isConnected == true) {
                        requestConnectionInfo()
                    } else {
                        updateState(WifiDirectLogic.onConnectionChanged(currentState, false, false, ""))
                    }
                }
            }
        }
    }

    fun missingPermissions(): List<String> =
        WifiDirectLogic.requiredPermissions(Build.VERSION.SDK_INT)
            .filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }

    fun register() {
        if (receiverRegistered || manager == null) return
        try {
            ContextCompat.registerReceiver(
                context,
                receiver,
                intentFilter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiverRegistered = true
        } catch (_: RuntimeException) {
            receiverRegistered = false
        }
    }

    fun unregister() {
        if (!receiverRegistered) return
        try {
            context.unregisterReceiver(receiver)
        } catch (_: RuntimeException) {
        }
        receiverRegistered = false
    }

    fun startDiscovery() {
        val mgr = manager
        val ch = channel
        if (mgr == null || ch == null) {
            updateState(WifiDirectLogic.onUnavailable(currentState, "Wi-Fi Direct is not supported on this device."))
            return
        }
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            updateState(WifiDirectLogic.onError(currentState, "Grant Wi-Fi / Nearby Devices permission first."))
            return
        }
        register()
        updateState(WifiDirectLogic.onDiscoveryStarted(currentState))
        try {
            mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    requestPeers()
                }

                override fun onFailure(reason: Int) {
                    updateState(WifiDirectLogic.onError(currentState, "Wi-Fi Direct discovery failed (code $reason)."))
                }
            })
        } catch (e: SecurityException) {
            updateState(WifiDirectLogic.onError(currentState, "Missing Wi-Fi Direct permission: ${e.message}"))
        }
    }

    fun stopDiscovery() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.stopPeerDiscovery(ch, null)
        } catch (_: Exception) {
        }
    }

    fun createGroup() {
        val mgr = manager
        val ch = channel
        if (mgr == null || ch == null) {
            updateState(WifiDirectLogic.onUnavailable(currentState, "Wi-Fi Direct is not supported on this device."))
            return
        }
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            updateState(WifiDirectLogic.onError(currentState, "Grant Wi-Fi / Nearby Devices permission first."))
            return
        }
        register()
        try {
            mgr.createGroup(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    requestConnectionInfo()
                }

                override fun onFailure(reason: Int) {
                    updateState(WifiDirectLogic.onError(currentState, "Could not start Wi-Fi Direct group (code $reason)."))
                }
            })
        } catch (e: SecurityException) {
            updateState(WifiDirectLogic.onError(currentState, "Missing Wi-Fi Direct permission: ${e.message}"))
        }
    }

    fun connectToPeer(peer: WifiDirectPeer, isReceiverRole: Boolean = false) {
        val mgr = manager
        val ch = channel
        if (mgr == null || ch == null) {
            updateState(WifiDirectLogic.onUnavailable(currentState))
            return
        }
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            updateState(WifiDirectLogic.onError(currentState, "Grant Wi-Fi / Nearby Devices permission first."))
            return
        }
        register()
        updateState(WifiDirectLogic.onConnecting(currentState, peer))
        val config = WifiP2pConfig().apply {
            deviceAddress = peer.deviceAddress
            wps.setup = WpsInfo.PBC
            groupOwnerIntent = WifiDirectLogic.groupOwnerIntentForRole(isReceiverRole)
        }
        try {
            mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    requestConnectionInfo()
                }

                override fun onFailure(reason: Int) {
                    updateState(WifiDirectLogic.onError(currentState, "Wi-Fi Direct connect failed (code $reason)."))
                }
            })
        } catch (e: SecurityException) {
            updateState(WifiDirectLogic.onError(currentState, "Missing Wi-Fi Direct permission: ${e.message}"))
        }
    }

    fun disconnect() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.cancelConnect(ch, null)
            mgr.removeGroup(ch, null)
        } catch (_: Exception) {
        }
        updateState(WifiDirectLogic.onDisconnected(currentState))
    }

    private fun requestPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.requestPeers(ch) { list: WifiP2pDeviceList ->
                val peers = list.deviceList.map { d ->
                    WifiDirectPeer(
                        deviceName = d.deviceName?.ifBlank { d.deviceAddress } ?: d.deviceAddress,
                        deviceAddress = d.deviceAddress,
                        isGroupOwner = d.isGroupOwner
                    )
                }.sortedBy { it.deviceName.lowercase() }
                updateState(WifiDirectLogic.onPeersUpdated(currentState, peers))
            }
        } catch (_: SecurityException) {
        }
    }

    fun requestConnectionInfo() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.requestConnectionInfo(ch) { info: WifiP2pInfo? ->
                if (info == null) return@requestConnectionInfo
                val goIp = info.groupOwnerAddress?.hostAddress.orEmpty()
                updateState(
                    WifiDirectLogic.onConnectionChanged(
                        state = currentState,
                        groupFormed = info.groupFormed,
                        isGroupOwner = info.isGroupOwner,
                        groupOwnerIp = goIp
                    )
                )
                val directIp = WifiDirectLogic.resolveTargetIp(
                    groupFormed = info.groupFormed,
                    isGroupOwner = info.isGroupOwner,
                    groupOwnerAddress = goIp
                )
                if (directIp != null) {
                    onTargetIpResolved?.invoke(directIp)
                }
            }
        } catch (_: SecurityException) {
        }
    }

    private fun updateState(next: WifiDirectState) {
        currentState = next
        onStateChanged?.invoke(next)
    }
}
