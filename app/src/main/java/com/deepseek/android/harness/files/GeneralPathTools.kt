package com.deepseek.android.harness.files

import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.ToolErrors
import com.deepseek.android.harness.harness.ToolRiskClassifier
import com.deepseek.android.harness.phone.PathSafety
import com.deepseek.android.harness.phone.PhoneShellRegistry
import com.deepseek.android.harness.phone.ShellCommandGateway
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * General explicit-path file primitives (TASK 34 二.3): list_dir + delete_path alongside read_file/write_file.
 * Paths must be explicit (no wildcards/globs), traversal-safe and authorization- or shell-gated.
 */
fun buildGeneralPathTools(
    fileManager: FileAccessManager,
    appFilesRoot: File,
    gatewayProvider: () -> ShellCommandGateway? = { PhoneShellRegistry.gateway },
    safDelete: suspend (String) -> Boolean = { false },
): List<ToolDefinition> {
    fun strSchema(props: List<Pair<String, String>>, required: List<String>): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            props.forEach { (k, d) ->
                val p = JSONObject().put("type", if (k == "recursive") "boolean" else "string")
                put(k, p.put("description", d))
            }
        })
        if (required.isNotEmpty()) put("required", JSONArray().apply { required.forEach { put(it) } })
    }

    val listDir = ToolDefinition(
        name = "list_dir",
        description = "List directory contents for an explicit path: SAF tree URI (content://...), app://files[/sub], " +
            "or an absolute POSIX path (e.g. /sdcard or /data/data/<pkg>) via Shizuku shell when available. Read-only low risk.",
        parameters = strSchema(
            listOf("path" to "Explicit directory path or SAF/app://files URI (also accepts uriTree)"),
            emptyList(),
        ),
        requiresApproval = true,
        execute = { args, _, _ ->
            val raw = args.optString("path").ifBlank { args.optString("uriTree") }.trim()
            if (raw.isBlank()) return@ToolDefinition ToolErrors.error("INVALID_ARGS", "list_dir 需要显式 path 参数")
            if (raw.startsWith("content://") || raw.startsWith("app://")) {
                return@ToolDefinition fileManager.listFiles(raw)
            }
            val check = PathSafety.checkExplicitReadPath(raw)
            if (!check.ok) return@ToolDefinition ToolErrors.error(check.code, check.message)
            val norm = check.normalized
            // Local path inside app-private files root works without shell.
            val localInside = PathSafety.resolveInsideRoot(appFilesRoot, norm.removePrefix("/"))
            val directLocal = File(norm)
            val rootCanon = runCatching { appFilesRoot.canonicalFile }.getOrNull()
            val underAppRoot = runCatching {
                rootCanon != null && (directLocal.canonicalFile == rootCanon ||
                    directLocal.canonicalFile.path.startsWith(rootCanon.path.trimEnd(File.separatorChar) + File.separatorChar))
            }.getOrDefault(false)
            if (underAppRoot && directLocal.exists()) {
                val entries = directLocal.listFiles().orEmpty().take(200).map { f -> (if (f.isDirectory) "d " else "f ") + f.name + " (" + f.length() + " B)" }
                return@ToolDefinition JSONObject().apply {
                    put("ok", true)
                    put("code", "OK")
                    put("path", norm)
                    put("source", "local_private")
                    put("entries", JSONArray().apply { entries.forEach { put(it) } })
                }
            }
            val gateway = gatewayProvider()
            if (gateway == null || !gateway.status().isReady) {
                return@ToolDefinition JSONObject().apply {
                    put("ok", false)
                    put("code", "PATH_OUTSIDE_AUTHORIZED_SCOPE")
                    put("message", "目录 $norm 不在 App 私有目录或已授权 SAF 目录内，且 Shizuku Shell 当前不可用，无法访问共享存储或 /data 目录。")
                    put("nextStep", "请改用 SAF 授权目录 URI / app://files，或引导用户在手机操控页启用 Shizuku 后重试。")
                }
            }
            val cmd = "ls -la -- " + PathSafety.singleQuoteForShell(norm)
            val res = gateway.runShell(cmd, 10_000L)
            JSONObject().apply {
                put("ok", res.ok)
                put("code", if (res.ok) "OK" else "LIST_DIR_FAILED")
                put("path", norm)
                put("exitCode", res.exitCode)
                put("listing", res.stdout.take(16_000))
                put("stderr", res.stderr.take(2_000))
                if (!res.ok) put("message", "ls 返回非 0 退出码（可能目录不存在或权限不足）：${res.stderr.take(160)}")
            }
        },
        source = "LOCAL",
        targetLabel = "目录访问",
        approvalSummary = "列出指定目录内容（只读）",
    )

    val deletePath = ToolDefinition(
        name = "delete_path",
        description = "Delete an explicit file or directory path (no wildcards). Path traversal and system/self-package paths are hard-blocked. " +
            "Supports app://files/... (or SAF document URI), or absolute paths via Shizuku shell. recursive=true is HIGH risk (rm -r, two-step confirm).",
        parameters = strSchema(
            listOf(
                "path" to "Explicit target path to delete (never use wildcards)",
                "recursive" to "true to delete directories recursively (HIGH risk); default false",
            ),
            listOf("path"),
        ),
        requiresApproval = true,
        execute = { args, _, _ ->
            val path = args.optString("path").trim()
            val recursive = args.optBoolean("recursive", false)
            val risk = ToolRiskClassifier.assessDeletePath(path, recursive)
            if (risk.level == com.deepseek.android.harness.harness.ToolRiskLevel.FORBIDDEN) {
                return@ToolDefinition ToolErrors.error("FORBIDDEN_PATH", risk.reason)
            }
            if (path.startsWith("content://")) {
                val deleted = runCatching { safDelete(path) }.getOrDefault(false)
                return@ToolDefinition if (deleted) {
                    JSONObject().put("ok", true).put("code", "OK").put("deleted", path)
                } else {
                    ToolErrors.error("SAF_DELETE_FAILED", "未能删除该 SAF 文档（可能未授权或系统不支持直接删除），未伪造成功")
                }
            }
            if (path.startsWith("app://")) {
                val uri = runCatching { java.net.URI(path) }.getOrNull()
                    ?: return@ToolDefinition ToolErrors.error("INVALID_URI", "app://files 地址格式不正确")
                val rel = uri.path.orEmpty()
                val target = PathSafety.resolveInsideRoot(appFilesRoot, rel)
                    ?: return@ToolDefinition ToolErrors.error("PATH_TRAVERSAL", "目标越过 App 私有目录")
                val root = appFilesRoot.canonicalFile
                if (target == root || !target.exists()) {
                    return@ToolDefinition ToolErrors.error(if (target == root) "FORBIDDEN_PATH" else "FILE_NOT_FOUND",
                        if (target == root) "禁止删除 App 私有根目录" else "目标文件不存在：$path")
                }
                val ok = if (target.isDirectory && recursive) target.deleteRecursively() else target.delete()
                return@ToolDefinition if (ok) {
                    JSONObject().put("ok", true).put("code", "OK").put("deleted", path)
                } else {
                    ToolErrors.error("DELETE_FAILED", "文件删除失败（目录非空或系统拒绝）")
                }
            }
            val check = PathSafety.checkExplicitDeletablePath(path)
            if (!check.ok) return@ToolDefinition ToolErrors.error(check.code, check.message)
            val norm = check.normalized
            // Prefer direct local delete inside app-private root when accessible.
            val local = File(norm)
            val rootCanon = appFilesRoot.canonicalFile
            val insidePrivate = local.canonicalFile.path.startsWith(rootCanon.path.trimEnd(File.separatorChar) + File.separatorChar)
            if (insidePrivate) {
                if (!local.exists()) return@ToolDefinition ToolErrors.error("FILE_NOT_FOUND", "目标文件不存在：$norm")
                val ok = if (local.isDirectory && recursive) local.deleteRecursively() else local.delete()
                return@ToolDefinition if (ok) JSONObject().put("ok", true).put("code", "OK").put("deleted", norm)
                else ToolErrors.error("DELETE_FAILED", "文件删除失败")
            }
            val gateway = gatewayProvider()
            if (gateway == null || !gateway.status().isReady) {
                return@ToolDefinition ToolErrors.error(
                    "PATH_OUTSIDE_AUTHORIZED_SCOPE",
                    "路径 $norm 不在 App 私有或 SAF 授权范围内，且 Shizuku 当前不可用，未执行删除",
                )
            }
            val flag = if (recursive) "rm -rf -- " else "rm -f -- "
            val res = gateway.runShell(flag + PathSafety.singleQuoteForShell(norm), 15_000L)
            JSONObject().apply {
                put("ok", res.ok)
                put("code", if (res.ok) "OK" else "DELETE_FAILED")
                put("deleted", if (res.ok) norm else JSONObject.NULL)
                put("exitCode", res.exitCode)
                put("stdout", res.stdout.take(4_000))
                put("stderr", res.stderr.take(4_000))
                if (!res.ok) put("message", "删除命令失败（exitCode=${res.exitCode}）：${res.stderr.take(160)}")
            }
        },
        source = "LOCAL",
        targetLabel = "文件/路径删除",
        approvalSummary = "删除模型指定的路径（按是否递归区分中/高风险）",
    )

    return listOf(listDir, deletePath)
}
