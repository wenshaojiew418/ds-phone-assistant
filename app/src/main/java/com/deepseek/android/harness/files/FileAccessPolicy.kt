package com.deepseek.android.harness.files

import java.io.File
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure, JVM-testable rules for controlled file access.
 * Nothing here touches Android APIs so every rule can be unit tested off-device.
 */
object FileAccessPolicy {
    const val APP_ROOT_URI = "app://files"
    const val MAX_READ_BYTES = 256 * 1024
    const val MAX_READ_CHARS = 12_000
    const val MAX_WRITE_BYTES = 128 * 1024
    const val MAX_LIST_ENTRIES = 200
    const val MAX_SEARCH_RESULTS = 30
    const val MAX_SEARCH_DEPTH = 4
    const val MAX_SEARCH_VISITS = 500

    data class ContentUriParts(
        val authority: String,
        val treeId: String,
        val docId: String?,
    )

    /** Percent-decode without turning '+' into a space (URI path semantics). */
    fun percentDecode(raw: String): String? = runCatching {
        URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8.name())
    }.getOrNull()

    /**
     * Resolve an app-private relative path under filesDir.
     * Returns a clean "/"-joined relative path ("" for the root) or null on any traversal/ambiguity.
     */
    fun sanitizeAppRelative(rawPath: String): String? {
        if (rawPath.contains('\u0000')) return null
        val decoded = percentDecode(rawPath) ?: return null
        if (decoded.contains('\u0000') || decoded.contains('\\')) return null
        val trimmed = decoded.removePrefix("/")
        val parts = trimmed.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    fun canonicalUnder(root: File, target: File): Boolean = runCatching {
        val rootPath = root.canonicalPath.trimEnd(File.separatorChar) + File.separatorChar
        val targetPath = target.canonicalPath
        targetPath.startsWith(rootPath)
    }.getOrDefault(false)

    fun hasTraversalSegments(rawPath: String): Boolean {
        val decoded = percentDecode(rawPath) ?: return true
        if (decoded.contains('\u0000')) return true
        return decoded.split('/', '\\').any { it == ".." }
    }

    /**
     * Parse a tree-scoped SAF content URI:
     * content://authority/tree/<treeId>[/document/<docId>]
     * Returns null for plain /document/<id> URIs (only allowed through an exact persisted file grant).
     */
    fun parseContentUri(raw: String): ContentUriParts? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (!uri.scheme.equals("content", ignoreCase = true)) return null
        val authority = uri.authority?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val rawPath = uri.rawPath ?: return null
        val treeMarker = "/tree/"
        val idx = rawPath.indexOf(treeMarker)
        if (idx < 0) return null
        val rest = rawPath.substring(idx + treeMarker.length)
        val docMarker = "/document/"
        val di = rest.indexOf(docMarker)
        val rawTree = if (di >= 0) rest.substring(0, di) else rest
        val rawDoc = if (di >= 0) rest.substring(di + docMarker.length) else null
        if (rawTree.isBlank() || rawTree.contains('/')) return null
        val treeId = percentDecode(rawTree) ?: return null
        val docId = rawDoc?.takeIf { it.isNotBlank() }?.let { percentDecode(it) ?: return null }
        if (containsDotDot(treeId) || (docId != null && containsDotDot(docId))) return null
        if (docId != null && (docId.contains('\u0000') || docId.contains('\\'))) return null
        return ContentUriParts(authority, treeId, docId)
    }

    private fun containsDotDot(path: String): Boolean = path.split('/', '\\').any { it == ".." }

    fun isTreeRootUri(raw: String): Boolean {
        val p = parseContentUri(raw) ?: return false
        return p.docId == null && raw.contains("/tree/")
    }

    /** True when child is the granted tree root itself or a document strictly inside that tree. */
    fun isUnderTree(child: String, treeGrant: String): Boolean {
        val c = parseContentUri(child) ?: return false
        val t = parseContentUri(treeGrant) ?: return false
        if (c.authority != t.authority || c.treeId != t.treeId) return false
        if (t.docId != null) return false
        val doc = c.docId ?: return false
        if (doc == t.treeId) return true
        if (!doc.startsWith(t.treeId + "/")) return false
        val rel = doc.removePrefix(t.treeId + "/")
        if (rel.isBlank() || rel.contains('\\')) return false
        val segs = rel.split('/').filter { it.isNotEmpty() }
        return segs.isNotEmpty() && segs.none { it == "." || it == ".." }
    }

    fun isForbiddenExternalPrivate(canonicalPath: String): Boolean {
        val p = canonicalPath.replace('\\', '/')
        return p.contains("/Android/data/") || p.endsWith("/Android/data") ||
            p.contains("/Android/obb/") || p.endsWith("/Android/obb")
    }

    fun looksBinary(bytes: ByteArray): Boolean {
        val n = minOf(bytes.size, 4096)
        if (n == 0) return false
        var control = 0
        for (i in 0 until n) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if ((b in 0x01..0x08) || (b == 0x0B) || (b == 0x0C) || (b in 0x0E..0x1F) || b == 0x7F) control++
        }
        return control * 20 > n // more than 5% control bytes => binary
    }

    fun safeNewFileName(raw: String): String? {
        val name = raw.trim()
        if (name.isEmpty() || name == "." || name == "..") return null
        if (name.contains('/') || name.contains('\\') || name.contains('\u0000')) return null
        if (name.length > 120) return null
        return name
    }

    fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "txt", "md", "markdown", "csv", "json", "log", "xml", "yaml", "yml" -> "text/plain"
        else -> "application/octet-stream"
    }

    fun encodeSegment(segment: String): String =
        URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20")

    /** Build a canonical app://files URI from a sanitized relative path. */
    fun appUriFor(relativePath: String): String {
        val rel = relativePath.trim('/')
        if (rel.isEmpty()) return APP_ROOT_URI
        return APP_ROOT_URI + "/" + rel.split('/').joinToString("/") { encodeSegment(it) }
    }

    /** Human-readable label for an approval card or result (raw URI stays in details). */
    fun displayNameFor(rawUri: String): String {
        val uri = rawUri.trim()
        if (uri.startsWith(APP_ROOT_URI)) {
            val rest = uri.removePrefix(APP_ROOT_URI).substringBefore('?').substringBefore('#')
            val rel = sanitizeAppRelative(rest).orEmpty()
            return if (rel.isBlank()) "App 私有目录" else rel
        }
        if (uri.startsWith("file:")) {
            val path = runCatching { URI(uri).path }.getOrNull().orEmpty()
            return path.substringAfterLast('/').ifBlank { "本地文件" }
        }
        val parsed = parseContentUri(uri)
        if (parsed?.docId != null) {
            return parsed.docId.substringAfterLast('/').substringAfterLast(':').ifBlank { parsed.docId }
        }
        if (parsed != null && parsed.docId == null) {
            return parsed.treeId.substringAfterLast('/').substringAfterLast(':').ifBlank { parsed.treeId }
        }
        val rawPath = runCatching { URI(uri).rawPath }.getOrNull().orEmpty()
        val docRaw = rawPath.substringAfterLast("/document/", missingDelimiterValue = "")
        if (docRaw.isNotBlank()) {
            val docId = percentDecode(docRaw).orEmpty()
            return docId.substringAfterLast('/').substringAfterLast(':').ifBlank { docId.ifBlank { "已授权文件" } }
        }
        return "已授权文件"
    }
}
