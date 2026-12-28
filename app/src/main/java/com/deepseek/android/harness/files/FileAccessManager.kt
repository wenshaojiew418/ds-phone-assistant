package com.deepseek.android.harness.files

import com.deepseek.android.harness.data.FileGrant
import com.deepseek.android.harness.data.SettingsRepository
import com.deepseek.android.harness.harness.ToolErrors
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.net.URI
import java.nio.charset.StandardCharsets

data class FileEntry(
    val name: String,
    val uri: String,
    val isDirectory: Boolean,
    val size: Long? = null,
)

/** Android implementation is [AndroidSafBackend]; unit tests use a pure in-memory/temp-dir fake. */
interface SafeFileBackend {
    suspend fun listChildren(treeUri: String, parentUri: String?): Result<List<FileEntry>>
    suspend fun readBytes(uri: String, maxBytes: Int): Result<ByteArray>
    suspend fun writeBytes(uri: String, bytes: ByteArray): Result<Unit>
    suspend fun createDocument(treeUri: String, parentUri: String?, name: String, mime: String, bytes: ByteArray): Result<String>
}

/**
 * Enforces SAF grants + app filesDir confinement, size limits and approval-safe results.
 * Every operation re-reads the persistent grant list, so revoking a grant takes effect immediately.
 */
class FileAccessManager(
    private val settings: SettingsRepository,
    private val backend: SafeFileBackend,
    private val appFilesRoot: File,
    private val allFilesAccessAvailable: Boolean = false,
    private val allFilesAccessGranted: () -> Boolean = { false },
    private val externalRoot: File? = null,
) {
    private sealed interface Target {
        data class LocalFile(
            val file: File,
            val relative: String,
            val external: Boolean,
            val display: String,
        ) : Target

        data class SafDir(val treeUri: String, val dirUri: String?, val display: String) : Target
        data class SafDoc(val uri: String, val display: String) : Target
        data class SafCreate(val treeUri: String, val name: String, val display: String) : Target
    }

    private data class Lookup(val target: Target? = null, val error: JSONObject? = null)

    private suspend fun allFilesActive(): Boolean =
        allFilesAccessAvailable && settings.load().allFilesAccessEnabled && allFilesAccessGranted()

    private fun error(code: String, message: String): JSONObject = ToolErrors.error(code, message)

    private fun fail(code: String, message: String) = Lookup(error = error(code, message))

    // ---------------------------------------------------------------------
    // URI resolution + authorization
    // ---------------------------------------------------------------------

    private fun resolveLocal(raw: String, allActive: Boolean): Lookup? {
        if (raw.startsWith(FileAccessPolicy.APP_ROOT_URI)) {
            val uri = runCatching { URI(raw) }.getOrNull()
                ?: return fail("INVALID_URI", "文件地址格式不正确")
            if (!uri.scheme.equals("app", true) || !uri.host.equals("files", true)) {
                return fail("INVALID_URI", "文件地址格式不正确")
            }
            if (uri.rawQuery != null || uri.rawFragment != null) {
                return fail("INVALID_URI", "文件地址不能包含查询参数")
            }
            val rel = FileAccessPolicy.sanitizeAppRelative(uri.rawPath.orEmpty())
                ?: return fail("PATH_TRAVERSAL", "路径包含不允许的目录穿越")
            val root = runCatching { appFilesRoot.canonicalFile }.getOrNull()
                ?: return fail("IO_ERROR", "App 私有目录不可用")
            val file = runCatching { File(root, rel).canonicalFile }.getOrNull()
                ?: return fail("INVALID_URI", "文件地址格式不正确")
            if (file != root && !FileAccessPolicy.canonicalUnder(root, file)) {
                return fail("PATH_TRAVERSAL", "路径越过 App 私有目录")
            }
            return Lookup(
                Target.LocalFile(
                    file = file,
                    relative = rel,
                    external = false,
                    display = if (rel.isBlank()) "App 私有目录" else rel,
                ),
            )
        }
        if (raw.startsWith("file:")) {
            val uri = runCatching { URI(raw) }.getOrNull() ?: return fail("INVALID_URI", "文件地址格式不正确")
            if (!uri.scheme.equals("file", true)) return fail("INVALID_URI", "文件地址格式不正确")
            val rawPath = uri.rawPath ?: return fail("INVALID_URI", "文件地址格式不正确")
            if (FileAccessPolicy.hasTraversalSegments(rawPath)) {
                return fail("PATH_TRAVERSAL", "路径包含不允许的目录穿越")
            }
            val decoded = FileAccessPolicy.percentDecode(rawPath) ?: return fail("INVALID_URI", "文件地址格式不正确")
            if (decoded.contains('\u0000')) return fail("INVALID_URI", "文件地址格式不正确")
            val file = runCatching { File(decoded).canonicalFile }.getOrNull()
                ?: return fail("INVALID_URI", "文件地址格式不正确")
            val root = runCatching { appFilesRoot.canonicalFile }.getOrNull()
            if (root != null && (file == root || FileAccessPolicy.canonicalUnder(root, file))) {
                val rel = runCatching { file.relativeTo(root).path }.getOrDefault("").replace(File.separatorChar, '/')
                return Lookup(Target.LocalFile(file, rel, external = false, display = if (rel.isBlank()) "App 私有目录" else rel))
            }
            val extRoot = externalRoot
            if (allActive && extRoot != null) {
                val ext = runCatching { extRoot.canonicalFile }.getOrNull()
                if (ext != null &&
                    FileAccessPolicy.canonicalUnder(ext, file) &&
                    !FileAccessPolicy.isForbiddenExternalPrivate(file.path)
                ) {
                    val rel = runCatching { file.relativeTo(ext).path }.getOrDefault("").replace(File.separatorChar, '/')
                    return Lookup(Target.LocalFile(file, rel, external = true, display = rel))
                }
            }
            return fail("UNAUTHORIZED_URI", "只能访问已授权的文件、目录或 App 私有目录")
        }
        return null
    }

    private fun resolveDirectory(raw: String, grants: List<FileGrant>, allActive: Boolean): Lookup {
        resolveLocal(raw, allActive)?.let { return it }
        if (!raw.startsWith("content://")) return fail("INVALID_URI", "不支持的目录地址")
        val exact = grants.firstOrNull { it.uri == raw }
        if (exact != null) {
            if (!exact.isTree) return fail("NOT_DIRECTORY", "这是一个文件，不是目录")
            if (!FileAccessPolicy.isTreeRootUri(raw)) return fail("INVALID_URI", "目录地址格式不正确")
            return Lookup(Target.SafDir(exact.uri, null, exact.displayName))
        }
        val tree = grants.firstOrNull { it.isTree && FileAccessPolicy.isUnderTree(raw, it.uri) }
            ?: return fail("UNAUTHORIZED_URI", "这个目录还没有被授权，请先在设置里授权目录")
        val parts = FileAccessPolicy.parseContentUri(raw)
            ?: return fail("INVALID_URI", "目录地址格式不正确")
        return if (parts.docId == null) {
            Lookup(Target.SafDir(tree.uri, null, tree.displayName))
        } else {
            Lookup(Target.SafDir(tree.uri, raw, FileAccessPolicy.displayNameFor(raw)))
        }
    }

    private fun resolveFile(raw: String, grants: List<FileGrant>, allActive: Boolean): Lookup {
        resolveLocal(raw, allActive)?.let { return it }
        if (!raw.startsWith("content://")) return fail("INVALID_URI", "不支持的文件地址")
        val exact = grants.firstOrNull { it.uri == raw }
        if (exact != null) {
            if (exact.isTree) return fail("NOT_FILE", "这是一个目录，不能当作文件读取")
            return Lookup(Target.SafDoc(raw, exact.displayName))
        }
        val tree = grants.firstOrNull { it.isTree && FileAccessPolicy.isUnderTree(raw, it.uri) }
            ?: return fail("UNAUTHORIZED_URI", "这个文件还没有被授权，请先在设置里授权文件或目录")
        val parts = FileAccessPolicy.parseContentUri(raw)
        if (parts?.docId == null) return fail("NOT_FILE", "目录不能当作文件读取")
        return Lookup(Target.SafDoc(raw, FileAccessPolicy.displayNameFor(raw)))
    }

    private fun resolveWrite(raw: String, name: String?, grants: List<FileGrant>, allActive: Boolean): Lookup {
        val local = resolveLocal(raw, allActive)
        if (local != null) {
            val target = local.target
            if (target is Target.LocalFile) {
                val safeName = name?.trim()?.takeIf { it.isNotEmpty() }
                var file = target.file
                var rel = target.relative
                if (safeName != null && (file.isDirectory || rel.isBlank() || raw.endsWith("/"))) {
                    val checked = FileAccessPolicy.safeNewFileName(safeName)
                        ?: return fail("INVALID_ARGS", "文件名不合法")
                    file = runCatching { File(file, checked).canonicalFile }.getOrNull()
                        ?: return fail("INVALID_ARGS", "文件名不合法")
                    rel = if (rel.isBlank()) checked else "$rel/$checked"
                    val appRoot = runCatching { appFilesRoot.canonicalFile }.getOrNull()
                    val insideApp = appRoot != null && (file == appRoot || FileAccessPolicy.canonicalUnder(appRoot, file))
                    val extRoot = externalRoot?.let { runCatching { it.canonicalFile }.getOrNull() }
                    val insideExt = target.external && extRoot != null &&
                        FileAccessPolicy.canonicalUnder(extRoot, file) &&
                        !FileAccessPolicy.isForbiddenExternalPrivate(file.path)
                    if (!insideApp && !insideExt) return fail("PATH_TRAVERSAL", "路径越过允许的目录")
                    return Lookup(Target.LocalFile(file, rel, target.external, if (target.external) rel else (if (rel.isBlank()) "App 私有目录" else rel)))
                }
                if (file.isDirectory) return fail("IS_DIRECTORY", "不能把内容写入目录；请提供文件名")
                return Lookup(target)
            }
            return local
        }
        if (!raw.startsWith("content://")) return fail("INVALID_URI", "不支持的文件地址")
        val exact = grants.firstOrNull { it.uri == raw }
        if (exact != null) {
            if (exact.isTree) {
                val checked = FileAccessPolicy.safeNewFileName(name.orEmpty())
                    ?: return fail("INVALID_ARGS", "在目录里新建文件需要提供合法的 name")
                return Lookup(Target.SafCreate(exact.uri, checked, "${exact.displayName} / $checked"))
            }
            return Lookup(Target.SafDoc(raw, exact.displayName))
        }
        val tree = grants.firstOrNull { it.isTree && FileAccessPolicy.isUnderTree(raw, it.uri) }
            ?: return fail("UNAUTHORIZED_URI", "这个文件位置还没有被授权，请先在设置里授权文件或目录")
        val parts = FileAccessPolicy.parseContentUri(raw)
        if (parts?.docId == null) {
            val checked = FileAccessPolicy.safeNewFileName(name.orEmpty())
                ?: return fail("INVALID_ARGS", "在目录里新建文件需要提供合法的 name")
            return Lookup(Target.SafCreate(tree.uri, checked, "${tree.displayName} / $checked"))
        }
        return Lookup(Target.SafDoc(raw, FileAccessPolicy.displayNameFor(raw)))
    }

    // ---------------------------------------------------------------------
    // Tool operations
    // ---------------------------------------------------------------------

    suspend fun listFiles(rawTree: String): JSONObject {
        val raw = rawTree.trim()
        if (raw.isEmpty()) return error("INVALID_ARGS", "uriTree 不能为空")
        val grants = settings.listFileGrants()
        val allActive = allFilesActive()
        val lookup = resolveDirectory(raw, grants, allActive)
        lookup.error?.let { return it }
        return when (val target = lookup.target!!) {
            is Target.LocalFile -> {
                val dir = target.file
                if (!dir.exists()) return error("FILE_NOT_FOUND", "目录不存在")
                if (!dir.isDirectory) return error("NOT_DIRECTORY", "这个地址不是目录")
                val children = dir.listFiles()?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).orEmpty()
                val entries = JSONArray()
                children.take(FileAccessPolicy.MAX_LIST_ENTRIES).forEach { child ->
                    entries.put(entryJson(child, target.external))
                }
                JSONObject().apply {
                    put("ok", true)
                    put("uriTree", raw)
                    put("name", target.display)
                    put("entries", entries)
                    put("truncated", children.size > FileAccessPolicy.MAX_LIST_ENTRIES)
                }
            }
            is Target.SafDir -> {
                val listed = backend.listChildren(target.treeUri, target.dirUri)
                val children = listed.getOrElse {
                    return error("IO_ERROR", "读取目录失败：${it.message ?: "未知错误"}")
                }.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
                val entries = JSONArray()
                children.take(FileAccessPolicy.MAX_LIST_ENTRIES).forEach { e ->
                    entries.put(entryJson(e))
                }
                JSONObject().apply {
                    put("ok", true)
                    put("uriTree", raw)
                    put("name", target.display)
                    put("entries", entries)
                    put("truncated", children.size > FileAccessPolicy.MAX_LIST_ENTRIES)
                }
            }
            else -> error("INVALID_URI", "不支持的目录地址")
        }
    }

    suspend fun searchFiles(rawTree: String, query: String): JSONObject {
        val raw = rawTree.trim()
        val q = query.trim()
        if (raw.isEmpty() || q.isEmpty()) return error("INVALID_ARGS", "uriTree 和 query 都不能为空")
        val grants = settings.listFileGrants()
        val allActive = allFilesActive()
        val lookup = resolveDirectory(raw, grants, allActive)
        lookup.error?.let { return it }
        val matches = JSONArray()
        var visits = 0
        var truncated = false
        when (val target = lookup.target!!) {
            is Target.LocalFile -> {
                if (!target.file.exists()) return error("FILE_NOT_FOUND", "目录不存在")
                if (!target.file.isDirectory) return error("NOT_DIRECTORY", "这个地址不是目录")
                val queue = ArrayDeque<Pair<File, Int>>()
                queue.add(target.file to 0)
                outer@ while (queue.isNotEmpty()) {
                    if (visits >= FileAccessPolicy.MAX_SEARCH_VISITS || matches.length() >= FileAccessPolicy.MAX_SEARCH_RESULTS) {
                        truncated = true; break
                    }
                    val (dir, depth) = queue.removeFirst()
                    val children = dir.listFiles()?.sortedBy { it.name.lowercase() }.orEmpty()
                    for (child in children) {
                        visits++
                        if (matches.length() >= FileAccessPolicy.MAX_SEARCH_RESULTS || visits > FileAccessPolicy.MAX_SEARCH_VISITS) {
                            truncated = true; break@outer
                        }
                        if (child.name.contains(q, ignoreCase = true)) {
                            val rel = runCatching { child.relativeTo(target.file).path }.getOrDefault(child.name).replace(File.separatorChar, '/')
                            matches.put(JSONObject().apply {
                                put("name", child.name)
                                put("uri", if (target.external) child.toURI().toString() else {
                                    val relToRoot = runCatching { child.relativeTo(appFilesRoot.canonicalFile).path }.getOrDefault(child.name).replace(File.separatorChar, '/')
                                    FileAccessPolicy.appUriFor(relToRoot)
                                })
                                put("path", rel)
                                put("isDirectory", child.isDirectory)
                                if (!child.isDirectory) put("size", child.length())
                            })
                        }
                        if (child.isDirectory && depth + 1 <= FileAccessPolicy.MAX_SEARCH_DEPTH) {
                            queue.add(child to depth + 1)
                        }
                    }
                }
            }
            is Target.SafDir -> {
                val queue = ArrayDeque<Pair<String?, Int>>()
                queue.add(target.dirUri to 0)
                outer@ while (queue.isNotEmpty()) {
                    if (visits >= FileAccessPolicy.MAX_SEARCH_VISITS || matches.length() >= FileAccessPolicy.MAX_SEARCH_RESULTS) {
                        truncated = true; break
                    }
                    val (dirUri, depth) = queue.removeFirst()
                    val children = backend.listChildren(target.treeUri, dirUri).getOrElse {
                        return error("IO_ERROR", "搜索目录失败：${it.message ?: "未知错误"}")
                    }.sortedBy { it.name.lowercase() }
                    for (child in children) {
                        visits++
                        if (matches.length() >= FileAccessPolicy.MAX_SEARCH_RESULTS || visits > FileAccessPolicy.MAX_SEARCH_VISITS) {
                            truncated = true; break@outer
                        }
                        if (child.name.contains(q, ignoreCase = true)) {
                            matches.put(entryJson(child))
                        }
                        if (child.isDirectory && depth + 1 <= FileAccessPolicy.MAX_SEARCH_DEPTH) {
                            queue.add(child.uri to depth + 1)
                        }
                    }
                }
            }
            else -> return error("INVALID_URI", "不支持的目录地址")
        }
        return JSONObject().apply {
            put("ok", true)
            put("uriTree", raw)
            put("query", q)
            put("matches", matches)
            put("truncated", truncated)
        }
    }

    suspend fun readFile(rawUri: String): JSONObject {
        val raw = rawUri.trim()
        if (raw.isEmpty()) return error("INVALID_ARGS", "uri 不能为空")
        val grants = settings.listFileGrants()
        val allActive = allFilesActive()
        val lookup = resolveFile(raw, grants, allActive)
        lookup.error?.let { return it }
        val target = lookup.target!!
        val bytes: ByteArray
        val size: Long
        val display: String
        when (target) {
            is Target.LocalFile -> {
                if (!target.file.exists()) return error("FILE_NOT_FOUND", "文件不存在")
                if (target.file.isDirectory) return error("IS_DIRECTORY", "这是一个目录，不能当作文件读取")
                display = target.display
                size = target.file.length()
                bytes = runCatching { readLocal(target.file, FileAccessPolicy.MAX_READ_BYTES) }.getOrElse {
                    return error("IO_ERROR", "读取文件失败：${it.message ?: "未知错误"}")
                }
            }
            is Target.SafDoc -> {
                display = target.display
                bytes = backend.readBytes(target.uri, FileAccessPolicy.MAX_READ_BYTES).getOrElse {
                    return error("IO_ERROR", "读取文件失败：${it.message ?: "未知错误"}")
                }
                size = bytes.size.toLong()
            }
            else -> return error("INVALID_URI", "不支持的文件地址")
        }
        if (bytes.isEmpty()) {
            return JSONObject().apply {
                put("ok", true); put("uri", raw); put("name", display); put("size", size)
                put("text", ""); put("truncated", false); put("chars", 0)
            }
        }
        if (FileAccessPolicy.looksBinary(bytes)) {
            return JSONObject().apply {
                put("ok", false)
                put("code", "BINARY_FILE")
                put("message", "看起来是二进制文件，暂不支持直接读取")
                put("size", size)
            }
        }
        val decoded = String(bytes, StandardCharsets.UTF_8)
        val cutChars = decoded.length > FileAccessPolicy.MAX_READ_CHARS
        val text = if (cutChars) decoded.take(FileAccessPolicy.MAX_READ_CHARS) else decoded
        val cutBytes = size > bytes.size || bytes.size >= FileAccessPolicy.MAX_READ_BYTES
        return JSONObject().apply {
            put("ok", true)
            put("uri", raw)
            put("name", display)
            put("size", size)
            put("text", text)
            put("truncated", cutChars || cutBytes)
            put("chars", text.length)
        }
    }

    suspend fun writeFile(rawUri: String, content: String, name: String? = null): JSONObject {
        val raw = rawUri.trim()
        if (raw.isEmpty()) return error("INVALID_ARGS", "uri 不能为空")
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > FileAccessPolicy.MAX_WRITE_BYTES) {
            return error("FILE_TOO_LARGE", "内容超过写入上限 ${FileAccessPolicy.MAX_WRITE_BYTES / 1024} KB")
        }
        val grants = settings.listFileGrants()
        val allActive = allFilesActive()
        val lookup = resolveWrite(raw, name, grants, allActive)
        lookup.error?.let { return it }
        val target = lookup.target!!
        return when (target) {
            is Target.LocalFile -> {
                if (target.file.isDirectory) return error("IS_DIRECTORY", "不能把内容写入目录")
                val appRoot = runCatching { appFilesRoot.canonicalFile }.getOrNull()
                val extRoot = externalRoot?.let { runCatching { it.canonicalFile }.getOrNull() }
                val allowed = if (target.external) {
                    extRoot != null && FileAccessPolicy.canonicalUnder(extRoot, target.file) &&
                        !FileAccessPolicy.isForbiddenExternalPrivate(target.file.path)
                } else {
                    appRoot != null && (target.file == appRoot || FileAccessPolicy.canonicalUnder(appRoot, target.file))
                }
                if (!allowed) return error("PATH_TRAVERSAL", "路径越过允许的目录")
                val written = runCatching {
                    target.file.parentFile?.mkdirs()
                    target.file.writeBytes(bytes)
                }
                if (written.isFailure) return error("IO_ERROR", "写入文件失败：${written.exceptionOrNull()?.message ?: "未知错误"}")
                JSONObject().apply {
                    put("ok", true)
                    put("uri", if (target.external) target.file.toURI().toString() else FileAccessPolicy.appUriFor(target.relative))
                    put("name", target.file.name)
                    put("size", content.length)
                    put("bytes", bytes.size)
                }
            }
            is Target.SafCreate -> {
                val created = backend.createDocument(target.treeUri, null, target.name, FileAccessPolicy.mimeFor(target.name), bytes)
                val newUri = created.getOrElse { return error("IO_ERROR", "创建文件失败：${it.message ?: "未知错误"}") }
                JSONObject().apply {
                    put("ok", true)
                    put("uri", newUri)
                    put("name", target.name)
                    put("size", content.length)
                    put("bytes", bytes.size)
                }
            }
            is Target.SafDoc -> {
                val wrote = backend.writeBytes(target.uri, bytes)
                if (wrote.isFailure) return error("IO_ERROR", "写入文件失败：${wrote.exceptionOrNull()?.message ?: "未知错误"}")
                JSONObject().apply {
                    put("ok", true)
                    put("uri", target.uri)
                    put("name", target.display)
                    put("size", content.length)
                    put("bytes", bytes.size)
                }
            }
            else -> error("INVALID_URI", "不支持的文件地址")
        }
    }

    private fun readLocal(file: File, maxBytes: Int): ByteArray {
        FileInputStream(file).use { input ->
            val out = ByteArrayOutputStream(minOf(maxBytes, 8192))
            val buf = ByteArray(8192)
            var remaining = maxBytes
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n < 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
            return out.toByteArray()
        }
    }

    private fun entryJson(e: FileEntry): JSONObject = JSONObject().apply {
        put("name", e.name)
        put("uri", e.uri)
        put("isDirectory", e.isDirectory)
        if (e.size != null) put("size", e.size)
    }

    private fun entryJson(file: File, external: Boolean): JSONObject = JSONObject().apply {
        put("name", file.name)
        put("uri", if (external) file.toURI().toString() else {
            val rel = runCatching { file.relativeTo(appFilesRoot.canonicalFile).path }.getOrDefault(file.name).replace(File.separatorChar, '/')
            FileAccessPolicy.appUriFor(rel)
        })
        put("isDirectory", file.isDirectory)
        if (!file.isDirectory) put("size", file.length())
    }
}
