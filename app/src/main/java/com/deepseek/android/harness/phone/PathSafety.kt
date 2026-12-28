package com.deepseek.android.harness.phone

import com.deepseek.android.harness.harness.ToolRiskClassifier

import java.io.File
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Pure path normalization and anti-traversal guard for explicit model file paths (TASK 34 二.3).
 * Rejects percent/double-percent encoded "..", backslashes, NUL bytes and shell metacharacters.
 */
object PathSafety {

    data class PathCheck(val ok: Boolean, val normalized: String = "", val code: String = "", val message: String = "")

    fun decodeRepeatedly(raw: String, rounds: Int = 3): String? {
        var cur = raw
        repeat(rounds) {
            if (!cur.contains('%')) return cur
            val next = runCatching {
                URLDecoder.decode(cur.replace("+", "%2B"), StandardCharsets.UTF_8.name())
            }.getOrNull() ?: return null
            if (next == cur) return cur
            cur = next
        }
        return cur
    }

    fun hasTraversal(raw: String): Boolean {
        val decoded = decodeRepeatedly(raw) ?: return true
        if (decoded.contains('\u0000') || decoded.contains('\\')) return true
        return decoded.split('/', '\\').any { it == ".." }
    }

    /** Lexically normalizes an absolute POSIX path; returns null on traversal/NUL/backslash/invalid root. */
    fun normalizeAbsolute(rawPath: String): String? {
        val path = rawPath.trim()
        if (path.isEmpty() || !path.startsWith('/')) return null
        if (hasTraversal(path)) return null
        val decoded = decodeRepeatedly(path) ?: return null
        if (decoded.contains('\u0000') || decoded.contains('\\')) return null
        val parts = decoded.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.any { it == ".." || it.isEmpty() }) return null
        return "/" + parts.joinToString("/")
    }

    /** Validates explicit paths that may be passed to shell/file deletion; rejects shell injection tokens. */
    fun checkExplicitDeletablePath(rawPath: String): PathCheck {
        val raw = rawPath.trim()
        if (raw.isBlank()) return PathCheck(false, code = "INVALID_PATH", message = "路径不能为空")
        if (raw.contains('\n') || raw.contains('\r')) {
            return PathCheck(false, code = "INVALID_PATH", message = "路径不能包含换行符")
        }
        val forbiddenChars = listOf(';', '&', '|', '`', '$', '<', '>', '"', '\'', '*', '?', '{', '}')
        if (raw.any { it in forbiddenChars }) {
            return PathCheck(false, code = "INVALID_PATH", message = "路径包含不允许的特殊字符（通配符/管道/引号等）")
        }
        val norm = normalizeAbsolute(raw) ?: return PathCheck(false, code = "PATH_TRAVERSAL", message = "路径包含目录穿越或格式非法")
        if (norm == "/" || norm == "/*") {
            return PathCheck(false, code = "FORBIDDEN_PATH", message = "禁止操作根目录 /")
        }
        val systemRoots = listOf("/system", "/vendor", "/product", "/boot", "/proc", "/sys", "/dev")
        if (systemRoots.any { norm == it || norm.startsWith("$it/") }) {
            return PathCheck(false, code = "FORBIDDEN_PATH", message = "禁止操作系统分区或虚拟文件系统：$norm")
        }
        val selfDataRoots = listOf(
            "/data/data/${ToolRiskClassifier.SELF_PACKAGE}",
            "/data/user/0/${ToolRiskClassifier.SELF_PACKAGE}",
            "/data/user_de/0/${ToolRiskClassifier.SELF_PACKAGE}",
        )
        if (selfDataRoots.any { norm == it || norm.startsWith("$it/") }) {
            return PathCheck(false, code = "FORBIDDEN_PATH", message = "禁止删除本应用自身数据目录")
        }
        return PathCheck(true, normalized = norm)
    }

    /** Resolves a relative path inside a root dir with canonical-path confinement. */
    fun resolveInsideRoot(root: File, relativePath: String): File? {
        if (hasTraversal(relativePath)) return null
        val clean = decodeRepeatedly(relativePath)?.trim()?.trimStart('/') ?: return null
        if (clean.contains('\u0000') || clean.contains('\\')) return null
        val canonicalRoot = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val target = runCatching { File(canonicalRoot, clean).canonicalFile }.getOrNull() ?: return null
        val rootPath = canonicalRoot.path.trimEnd(File.separatorChar) + File.separatorChar
        if (target.path != canonicalRoot.path && !target.path.startsWith(rootPath)) return null
        return target
    }

    /** Read-only absolute path validation: blocks traversal & shell metachars but allows reading /system or /sdcard via approved shell. */
    fun checkExplicitReadPath(rawPath: String): PathCheck {
        val raw = rawPath.trim()
        if (raw.isBlank()) return PathCheck(false, code = "INVALID_PATH", message = "路径不能为空")
        if (raw.contains('\n') || raw.contains('\r')) {
            return PathCheck(false, code = "INVALID_PATH", message = "路径不能包含换行符")
        }
        val forbiddenChars = listOf(';', '&', '|', '`', '$', '<', '>', '"', '\'', '*', '?', '{', '}')
        if (raw.any { it in forbiddenChars }) {
            return PathCheck(false, code = "INVALID_PATH", message = "路径包含不允许的特殊字符")
        }
        val norm = normalizeAbsolute(raw) ?: return PathCheck(false, code = "PATH_TRAVERSAL", message = "路径包含目录穿越或格式非法")
        return PathCheck(true, normalized = norm)
    }

    fun singleQuoteForShell(raw: String): String = "'" + raw.replace("'", "'\\''") + "'"
}
