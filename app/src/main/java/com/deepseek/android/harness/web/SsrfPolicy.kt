package com.deepseek.android.harness.web

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/** SSRF guard for client web tools: literal/private/link-local/metadata IPs, DNS answers and redirects. */
object SsrfPolicy {
    data class UrlCheck(val ok: Boolean, val code: String? = null, val message: String? = null)

    private val blockedHosts = setOf(
        "localhost", "metadata.google.internal", "metadata", "instance-data",
    )

    fun defaultResolve(host: String): List<String> =
        runCatching { InetAddress.getAllByName(host).mapNotNull { it.hostAddress } }.getOrDefault(emptyList())

    fun isBlockedIp(rawIp: String): Boolean {
        val cleaned = rawIp.trim().lowercase().removeSurrounding("[", "]").substringBefore('%')
        if (cleaned.isEmpty()) return true
        // Direct numeric parse first so unusual literal forms still go through our checks.
        val addr = runCatching { InetAddress.getByName(cleaned) }.getOrNull() ?: return true
        return isBlockedAddress(addr)
    }

    fun isBlockedAddress(addr: InetAddress): Boolean {
        val bytes = addr.address
        if (addr is Inet4Address || bytes.size == 4) return isBlockedV4(bytes)
        if (addr is Inet6Address || bytes.size == 16) {
            // IPv4-mapped ::ffff:a.b.c.d
            val mapped = (0..9).all { bytes[it].toInt() == 0 } && bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            if (mapped) return isBlockedV4(bytes.copyOfRange(12, 16))
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress || addr.isMulticastAddress
            ) return true
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if ((b0 and 0xFE) == 0xFC) return true // fc00::/7 unique local
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true // fe80::/10
            return false
        }
        return true
    }

    private fun isBlockedV4(b: ByteArray): Boolean {
        if (b.size < 4) return true
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        return when {
            b0 == 0 -> true // 0.0.0.0/8
            b0 == 10 -> true // 10/8
            b0 == 100 && b1 in 64..127 -> true // 100.64/10 CGNAT
            b0 == 127 -> true // loopback
            b0 == 169 && b1 == 254 -> true // link-local + cloud metadata 169.254.169.254
            b0 == 172 && b1 in 16..31 -> true // 172.16/12
            b0 == 192 && b1 == 168 -> true // 192.168/16
            b0 == 192 && b1 == 0 && (b[2].toInt() and 0xFF) == 0 -> true // 192.0.0/24
            b0 == 198 && (b1 == 18 || b1 == 19) -> true // benchmarking
            b0 in 224..239 -> true // multicast
            b0 >= 240 -> true // reserved/broadcast
            else -> false
        }
    }

    private fun isBlockedHost(hostRaw: String): Boolean {
        val host = hostRaw.trim().lowercase().removeSurrounding("[", "]").trimEnd('.')
        if (host.isEmpty()) return true
        if (host in blockedHosts) return true
        if (host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal")) return true
        return false
    }

    fun validateUrl(rawUrl: String, resolve: (String) -> List<String> = ::defaultResolve): UrlCheck {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull()
            ?: return UrlCheck(false, "INVALID_URL", "链接格式不正确")
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return UrlCheck(false, "INVALID_URL", "只允许 http 或 https 链接")
        }
        if (!uri.userInfo.isNullOrBlank()) {
            return UrlCheck(false, "INVALID_URL", "链接不能包含用户名或密码")
        }
        val host = uri.host ?: return UrlCheck(false, "INVALID_URL", "链接缺少域名")
        if (isBlockedHost(host)) return UrlCheck(false, "SSRF_BLOCKED", "不允许访问本机或内网地址")
        val literal = host.startsWith("[") || host.contains(':') || host.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))
        if (literal) {
            val bare = host.removeSurrounding("[", "]")
            return if (isBlockedIp(bare)) UrlCheck(false, "SSRF_BLOCKED", "不允许访问本机、局域网或云元数据地址")
            else UrlCheck(true)
        }
        val addresses = runCatching { resolve(host) }.getOrDefault(emptyList())
        if (addresses.isEmpty()) return UrlCheck(false, "DNS_FAILED", "无法解析域名")
        if (addresses.any { isBlockedIp(it) }) {
            return UrlCheck(false, "SSRF_BLOCKED", "该域名指向本机、局域网或云元数据地址，已拦截")
        }
        return UrlCheck(true)
    }

    /** Resolve a redirect Location against the current URL for re-validation on every hop. */
    fun resolveRedirect(currentUrl: String, location: String): String? = runCatching {
        val base = URI(currentUrl)
        val next = base.resolve(location.trim())
        next.toString()
    }.getOrNull()
}
