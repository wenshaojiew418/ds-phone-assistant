package com.deepseek.android.harness.phone

import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.ToolErrors
import org.json.JSONArray
import org.json.JSONObject

const val SHIZUKU_SHELL_TOOL = "shizuku_shell"

/**
 * General-purpose shell primitive backed by Shizuku (sideloadOnly only).
 * No business logic or cleaning presets live here: the model composes commands and risk middleware approves them.
 */
fun buildShizukuShellTool(
    gatewayProvider: () -> ShellCommandGateway? = { PhoneShellRegistry.gateway },
): ToolDefinition {
    return ToolDefinition(
        name = SHIZUKU_SHELL_TOOL,
        description = "Execute a general Android shell command via Shizuku (pm, am, dumpsys, cmd, du, ls, stat, rm, input, settings, etc.). " +
            "Not task-specific: you choose and compose commands for the user's goal. Returns exitCode, stdout, stderr (long output truncated). " +
            "Uninstalled/not-running/unauthorized/broken Shizuku returns explicit structured status codes (never fake success) so you can switch to accessibility or guide the user. " +
            "Risk middleware approves per command risk: read-only ls/du/dumpsys/pm list low, state changes medium, pm clear/uninstall/rm -rf high; system-critical and self packages are hard-blocked.",
        parameters = JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("command", JSONObject().put("type", "string").put("description", "Shell command string to execute with sh -c, e.g. 'du -sh /data/data/<pkg>/cache' or 'ls -la /sdcard'"))
                put("timeoutMs", JSONObject().put("type", "integer").put("description", "Optional timeout in ms (1000..60000, default 12000)"))
            })
            put("required", JSONArray().put("command"))
        },
        requiresApproval = true,
        execute = { args, _, _ ->
            val command = args.optString("command").trim()
            if (command.isEmpty()) {
                return@ToolDefinition ToolErrors.error("INVALID_ARGS", "shizuku_shell 需要非空 command 参数")
            }
            val gateway = gatewayProvider()
            if (gateway == null) {
                return@ToolDefinition JSONObject().apply {
                    put("ok", false)
                    put("code", "SHIZUKU_UNAVAILABLE")
                    put("exitCode", -1)
                    put("stdout", "")
                    put("stderr", "")
                    put("message", "当前安装包不支持 Shizuku 命令通道（仅侧载包提供）或通道未初始化，未执行任何命令。")
                    put("fallbackAdvice", "可改用无障碍原语（open_app/read_screen/tap_node/tap_xy/swipe/input_text）或在设置中查看 Shizuku 状态。")
                }
            }
            val timeoutMs = args.optLong("timeoutMs", ShellOutputLimits.DEFAULT_TIMEOUT_MS)
                .coerceIn(1_000L, ShellOutputLimits.MAX_TIMEOUT_MS)
            val st = try {
                gateway.status()
            } catch (e: Exception) {
                ShellGatewayStatus(ShellAvailabilityCode.BINDER_UNAVAILABLE, "Shizuku 状态检测异常：${e.message}", "重新打开 Shizuku 或改用无障碍路径")
            }
            if (!st.isReady) {
                return@ToolDefinition JSONObject().apply {
                    put("ok", false)
                    put("code", st.toErrorCode())
                    put("exitCode", -1)
                    put("stdout", "")
                    put("stderr", st.detail)
                    put("message", st.detail)
                    put("nextStep", st.nextStep)
                    put("fallbackAdvice", "不要假装命令已执行；可引导用户按 nextStep 授权，或改走已绑定的无障碍路径（open_app/read_screen/tap_node 等）。")
                }
            }
            val res = try {
                gateway.runShell(command, timeoutMs)
            } catch (e: Exception) {
                ShellExecResult(
                    code = "SHIZUKU_EXEC_ERROR",
                    exitCode = -1,
                    stdout = "",
                    stderr = e.message ?: e.javaClass.simpleName,
                    message = "Shizuku 调用异常：${e.message ?: e.javaClass.simpleName}",
                )
            }
            val (outText, outTrunc) = ShellOutputLimits.truncate(res.stdout, ShellOutputLimits.MAX_STDOUT_CHARS)
            val (errText, errTrunc) = ShellOutputLimits.truncate(res.stderr, ShellOutputLimits.MAX_STDERR_CHARS)
            val code = when {
                res.code.startsWith("SHIZUKU_") -> res.code
                res.timedOut -> "SHELL_TIMEOUT"
                res.exitCode != 0 -> "SHELL_EXIT_NONZERO"
                else -> "OK"
            }
            JSONObject().apply {
                put("ok", res.ok)
                put("code", code)
                put("exitCode", res.exitCode)
                put("stdout", outText)
                put("stderr", errText)
                put("stdoutTruncated", res.stdoutTruncated || outTrunc)
                put("stderrTruncated", res.stderrTruncated || errTrunc)
                put("timedOut", res.timedOut)
                put("durationMs", res.durationMs)
                if (code != "OK") {
                    put("message", when (code) {
                        "SHELL_TIMEOUT" -> "命令超过 ${timeoutMs}ms 未结束，已终止进程；请缩小命令范围或改用其他命令。"
                        "SHELL_EXIT_NONZERO" -> "命令退出码非 0（exitCode=${res.exitCode}）；请查看 stderr 判断是否权限不足或路径不存在，并换用其他路径。"
                        else -> res.message.ifBlank { "命令通道返回错误：$code" }
                    })
                }
            }
        },
        source = "PHONE_ACTION",
        targetLabel = "手机 Shell 命令（Shizuku）",
        approvalSummary = "在设备上以 Shizuku 身份执行 Shell 命令；审批卡展示完整命令与风险分级",
    )
}

/** Prompt snippet describing Shizuku channel availability and failure reasons for THIS model request. */
fun buildShizukuPromptSegment(status: ShellGatewayStatus?, gatewayRegistered: Boolean): String {
    if (!gatewayRegistered) return ""
    val st = status ?: return "当前 Shizuku 状态暂无法读取（通道状态检查超时）；如尝试调用 shizuku_shell 会返回明确结构化错误码。"
    return if (st.isReady) {
        "当前 Shizuku Shell 能力快照（本轮实测）：shizuku_shell 已就绪可用（运行身份 uid=${st.uid ?: "shell/root"}），可执行 pm/am/dumpsys/cmd/du/ls/stat/rm/input/settings 等通用 shell 命令组合完成任务，命令风险由统一审批中间件拦截。"
    } else {
        "当前 Shizuku Shell 能力快照（本轮实测）：shizuku_shell 暂不可用，明确原因是 ${st.code.name}（${st.detail}），下一步建议：${st.nextStep}。" +
            "你仍可调用 shizuku_shell 查看结构化错误，但不要假装执行成功；可引导用户授权/启动 Shizuku，或主动改走无障碍路径（open_app/read_screen/tap_node/tap_xy/swipe/input_text）。"
    }
}
