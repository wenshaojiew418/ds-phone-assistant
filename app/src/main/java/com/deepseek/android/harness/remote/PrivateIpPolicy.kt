package com.deepseek.android.harness.remote

/**
 * Android network_security_config.xml <domain> does not support CIDR ranges.
 * XML permits cleartext only for RELAY_HOST_ALIAS; OkHttp DNS is pinned to the
 * user-configured host, and this policy enforces exact RFC1918 CIDR on that host.
 * All other hosts are denied cleartext by both the XML base-config and this gate.
 */
object PrivateIpPolicy {
    const val RELAY_HOST_ALIAS = "pc-relay.harness.local"

    fun isRfc1918(host: String): Boolean {
        val parts = host.split(".")
        if (parts.size != 4) return false
        val nums = parts.map { p ->
            if (p.isEmpty() || p.length > 3 || !p.all { c -> c in '0'..'9' }) return false
            p.toIntOrNull() ?: return false
        }
        if (nums.any { it < 0 || it > 255 }) return false
        val a = nums[0]; val b = nums[1]
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }

    /** Returns null when valid, else a stable error code. */
    fun validate(host: String, port: Int): String? = when {
        host.isBlank() -> "PC_RELAY_NOT_CONFIGURED"
        port !in 1..65535 -> "PC_RELAY_INVALID_PORT"
        !isRfc1918(host.trim()) -> "RELAY_NON_PRIVATE_HOST"
        else -> null
    }
}
