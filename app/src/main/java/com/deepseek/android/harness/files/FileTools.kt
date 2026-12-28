package com.deepseek.android.harness.files

import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.ToolErrors
import org.json.JSONArray
import org.json.JSONObject

private fun schema(vararg props: Pair<String, JSONObject>, required: List<String> = emptyList()): JSONObject =
    JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply { props.forEach { (k, v) -> put(k, v) } })
        if (required.isNotEmpty()) put("required", JSONArray().apply { required.forEach { put(it) } })
    }

private fun str(description: String): JSONObject = JSONObject().apply {
    put("type", "string")
    put("description", description)
}

/**
 * Controlled file tools. Every call (including reads and listings) is approval-gated by ToolPipeline.
 * Allowed roots are only user-granted SAF URIs and the app-private files directory (app://files).
 */
fun buildFileAccessTools(manager: FileAccessManager): List<ToolDefinition> = listOf(
    ToolDefinition(
        name = "list_files",
        description = "List files in an authorized directory. uriTree must be a user-granted SAF tree URI " +
            "or app://files (optionally a subdirectory). Requires explicit approval.",
        parameters = schema("uriTree" to str("Authorized SAF tree URI or app://files[/subdir]")),
        requiresApproval = true,
        execute = { args, _, _ -> manager.listFiles(args.optString("uriTree")) },
        source = "LOCAL",
        targetLabel = "文件访问",
        approvalSummary = "查看已授权目录的文件列表；参数已冻结，审批后不可修改",
    ),
    ToolDefinition(
        name = "read_file",
        description = "Read a UTF-8 text file from an authorized SAF URI or app://files path. " +
            "Binary files are rejected; large files are truncated. Requires explicit approval.",
        parameters = schema("uri" to str("Authorized SAF document URI or app://files/relative/path")),
        requiresApproval = true,
        execute = { args, _, _ -> manager.readFile(args.optString("uri")) },
        source = "LOCAL",
        targetLabel = "文件访问",
        approvalSummary = "读取已授权文件内容；参数已冻结，审批后不可修改",
    ),
    ToolDefinition(
        name = "write_file",
        description = "Create or overwrite a UTF-8 text file (max 128 KB). uri must be an authorized file, " +
            "app://files/relative/path, or a granted SAF tree URI together with name to create a new file. " +
            "Requires explicit approval.",
        parameters = schema(
            "uri" to str("Authorized file URI, app://files/relative/path, or SAF tree URI + name"),
            "content" to str("UTF-8 text content to write"),
            "name" to str("Optional file name when creating under a directory/tree"),
            required = listOf("uri", "content"),
        ),
        requiresApproval = true,
        execute = { args, _, _ ->
            if (!args.has("content")) {
                ToolErrors.error("INVALID_ARGS", "content is required")
            } else {
                manager.writeFile(
                    rawUri = args.optString("uri"),
                    content = args.optString("content"),
                    name = args.optString("name").takeIf { args.has("name") && it.isNotBlank() },
                )
            }
        },
        source = "LOCAL",
        targetLabel = "文件访问",
        approvalSummary = "写入或创建文件；参数已冻结，审批后不可修改",
    ),
    ToolDefinition(
        name = "search_files",
        description = "Search file and directory names under an authorized SAF tree or app://files directory " +
            "(bounded depth/results). Requires explicit approval.",
        parameters = schema(
            "uriTree" to str("Authorized SAF tree URI or app://files[/subdir]"),
            "query" to str("Case-insensitive file name fragment"),
            required = listOf("uriTree", "query"),
        ),
        requiresApproval = true,
        execute = { args, _, _ -> manager.searchFiles(args.optString("uriTree"), args.optString("query")) },
        source = "LOCAL",
        targetLabel = "文件访问",
        approvalSummary = "搜索已授权目录；参数已冻结，审批后不可修改",
    ),
)
