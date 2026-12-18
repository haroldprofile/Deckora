package com.harold.tvremote

import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

enum class HubAccessMode(val label: String) {
    PUBLIC("Public"),
    PRIVATE("Private")
}

enum class ClientPermission(val label: String) {
    PENDING("Pending"),
    VIEW_ONLY("View only"),
    FULL_ACCESS("Full access"),
    BLOCKED("Blocked")
}

data class ConnectedHubClient(
    val ip: String,
    val deviceLabel: String,
    val permission: ClientPermission,
    val lastSeenMs: Long
)

/**
 * Thread-safe access control & connected-device registry for the Deckora PC Web Hub.
 * - PUBLIC mode: any new client gets FULL_ACCESS automatically (unless explicitly changed to VIEW_ONLY or BLOCKED).
 * - PRIVATE mode: new clients start as PENDING until they enter the 6-digit PIN (grants FULL_ACCESS)
 *   or the phone owner approves them as VIEW_ONLY or FULL_ACCESS (or BLOCKED).
 */
class HubAccessController(
    initialMode: HubAccessMode = HubAccessMode.PUBLIC,
    initialPin: String = generatePin(),
    private val onClientsChanged: ((List<ConnectedHubClient>) -> Unit)? = null
) {
    companion object {
        private val rng = SecureRandom()

        fun generatePin(): String = "%06d".format(rng.nextInt(1_000_000))

        fun parseDeviceLabel(userAgent: String?): String {
            val ua = userAgent.orEmpty()
            val os = when {
                ua.contains("Windows", ignoreCase = true) -> "Windows"
                ua.contains("Android", ignoreCase = true) -> "Android"
                ua.contains("iPhone", ignoreCase = true) || ua.contains("iPad", ignoreCase = true) -> "iOS"
                ua.contains("Macintosh", ignoreCase = true) || ua.contains("Mac OS", ignoreCase = true) -> "macOS"
                ua.contains("Linux", ignoreCase = true) -> "Linux"
                else -> "Device"
            }
            val browser = when {
                ua.contains("Edg/", ignoreCase = true) -> "Edge"
                ua.contains("OPR/", ignoreCase = true) -> "Opera"
                ua.contains("Firefox/", ignoreCase = true) -> "Firefox"
                ua.contains("Chrome/", ignoreCase = true) -> "Chrome"
                ua.contains("Safari/", ignoreCase = true) -> "Safari"
                ua.contains("VLC", ignoreCase = true) -> "VLC"
                ua.contains("Python", ignoreCase = true) -> "PC Bridge"
                else -> ""
            }
            return if (browser.isNotEmpty()) "$os · $browser" else os
        }
    }

    @Volatile
    var mode: HubAccessMode = initialMode
        private set

    @Volatile
    var pin: String = initialPin
        private set

    private val clients = ConcurrentHashMap<String, ConnectedHubClient>()

    fun setMode(newMode: HubAccessMode) {
        mode = newMode
        notifyChanged()
    }

    fun regeneratePin(): String {
        val next = generatePin()
        pin = next
        return next
    }

    fun snapshot(): List<ConnectedHubClient> =
        clients.values.sortedWith(
            compareBy<ConnectedHubClient>(
                {
                    when (it.permission) {
                        ClientPermission.PENDING -> 0
                        ClientPermission.FULL_ACCESS -> 1
                        ClientPermission.VIEW_ONLY -> 2
                        ClientPermission.BLOCKED -> 3
                    }
                },
                { -it.lastSeenMs }
            )
        )

    /** Records/refreshes a client and returns its current effective permission. */
    fun touchClient(ip: String, userAgent: String? = null): ClientPermission {
        val cleanIp = ip.trim().ifBlank { "unknown" }
        val now = System.currentTimeMillis()
        val label = parseDeviceLabel(userAgent)
        val existing = clients[cleanIp]
        if (existing != null) {
            val effectivePerm = if (mode == HubAccessMode.PUBLIC && existing.permission == ClientPermission.PENDING) {
                ClientPermission.FULL_ACCESS
            } else {
                existing.permission
            }
            val updated = existing.copy(
                deviceLabel = if (userAgent.isNullOrBlank()) existing.deviceLabel else label,
                permission = effectivePerm,
                lastSeenMs = now
            )
            clients[cleanIp] = updated
            if (updated.permission != existing.permission) notifyChanged()
            return updated.permission
        }
        val initialPerm = if (mode == HubAccessMode.PUBLIC) {
            ClientPermission.FULL_ACCESS
        } else {
            ClientPermission.PENDING
        }
        clients[cleanIp] = ConnectedHubClient(
            ip = cleanIp,
            deviceLabel = label,
            permission = initialPerm,
            lastSeenMs = now
        )
        notifyChanged()
        return initialPerm
    }

    fun canView(ip: String, userAgent: String? = null): Boolean {
        val perm = touchClient(ip, userAgent)
        return perm == ClientPermission.FULL_ACCESS || perm == ClientPermission.VIEW_ONLY
    }

    fun canControl(ip: String, userAgent: String? = null): Boolean {
        val perm = touchClient(ip, userAgent)
        return perm == ClientPermission.FULL_ACCESS
    }

    fun isBlocked(ip: String): Boolean = clients[ip.trim()]?.permission == ClientPermission.BLOCKED

    fun permissionOf(ip: String): ClientPermission? = clients[ip.trim()]?.permission

    /** Verifies 6-digit PIN from a connecting browser/device; grants FULL_ACCESS unless explicitly BLOCKED. */
    fun submitPin(ip: String, userAgent: String?, candidatePin: String): Boolean {
        val cleanIp = ip.trim().ifBlank { "unknown" }
        if (isBlocked(cleanIp)) return false
        if (candidatePin.trim() != pin) return false
        val label = parseDeviceLabel(userAgent)
        clients[cleanIp] = ConnectedHubClient(
            ip = cleanIp,
            deviceLabel = label,
            permission = ClientPermission.FULL_ACCESS,
            lastSeenMs = System.currentTimeMillis()
        )
        notifyChanged()
        return true
    }

    /** Marks a client as requesting access (PENDING) so the phone owner can Approve or Block. */
    fun requestAccess(ip: String, userAgent: String?): ClientPermission {
        val cleanIp = ip.trim().ifBlank { "unknown" }
        val existing = clients[cleanIp]
        if (existing?.permission == ClientPermission.BLOCKED) return ClientPermission.BLOCKED
        if (existing?.permission == ClientPermission.FULL_ACCESS || existing?.permission == ClientPermission.VIEW_ONLY) {
            return existing.permission
        }
        val perm = if (mode == HubAccessMode.PUBLIC) ClientPermission.FULL_ACCESS else ClientPermission.PENDING
        clients[cleanIp] = ConnectedHubClient(
            ip = cleanIp,
            deviceLabel = parseDeviceLabel(userAgent),
            permission = perm,
            lastSeenMs = System.currentTimeMillis()
        )
        notifyChanged()
        return perm
    }

    fun setPermission(ip: String, permission: ClientPermission) {
        val cleanIp = ip.trim()
        val existing = clients[cleanIp] ?: ConnectedHubClient(
            ip = cleanIp,
            deviceLabel = "Device",
            permission = permission,
            lastSeenMs = System.currentTimeMillis()
        )
        clients[cleanIp] = existing.copy(permission = permission, lastSeenMs = System.currentTimeMillis())
        notifyChanged()
    }

    fun removeClient(ip: String) {
        if (clients.remove(ip.trim()) != null) {
            notifyChanged()
        }
    }

    fun clear() {
        clients.clear()
        notifyChanged()
    }

    private fun notifyChanged() {
        onClientsChanged?.invoke(snapshot())
    }
}
