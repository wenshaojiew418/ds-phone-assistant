package com.deepseek.android.harness.harness

import com.deepseek.android.harness.phone.PathSafety
import com.deepseek.android.harness.phone.isFinancialPackage
import org.json.JSONObject

enum class ToolRiskLevel(val severity: Int) {
    LOW(0),
    MEDIUM(1),
    HIGH(2),
    FORBIDDEN(3),
}

data class ToolRiskAssessment(
    val level: ToolRiskLevel,
    val category: String,
    val targetSummary: String,
    val impactSummary: String,
    val requiresApproval: Boolean,
    val requiresSecondConfirm: Boolean,
    val reason: String,
) {
    val isHigh: Boolean get() = level == ToolRiskLevel.HIGH
}

/**
 * General, task-agnostic risk classification for phone/file/shell primitives (TASK 34 三).
 * Classifies actual arguments & every segment of shell commands — never task-specific "cleaning" labels.
 */
object ToolRiskClassifier {
    const val SELF_PACKAGE = "com.deepseek.android.harness"

    /** Packages that must never be killed, cleared, disabled or uninstalled by the agent. */
    val CRITICAL_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.android.shell",
        "moe.shizuku.privileged.api",
        SELF_PACKAGE,
    )

    private val GENERAL_LOW_TOOLS = setOf(
        "read_screen", "check_accessibility_status", "list_files", "list_dir", "read_file", "search_files", "read_notes",
    )
    private val GENERAL_MEDIUM_TOOLS = setOf(
        "tap_node", "tap_xy", "swipe", "input_text", "global_action", "open_app", "write_file",
    )
    private val FINANCIAL_APP_WORDS = listOf("银行", "支付", "钱包", "证券", "股票", "基金", "理财")

    private val CRITICAL_LOWER = CRITICAL_PACKAGES.map { it.lowercase() }.toSet()

    fun isCriticalPackage(pkg: String): Boolean = pkg.trim().lowercase() in CRITICAL_LOWER

    fun isGeneralPrimitiveTool(name: String): Boolean =
        name in GENERAL_LOW_TOOLS || name in GENERAL_MEDIUM_TOOLS ||
            name in setOf("shizuku_shell", "delete_path")

    /** Assess a model tool call. Self package hard-ban & risk tiers are independent of user confirmation mode. */
    fun assessTool(
        name: String,
        source: String,
        args: JSONObject,
        selfPackage: String = SELF_PACKAGE,
    ): ToolRiskAssessment {
        return when (name) {
            "shizuku_shell" -> {
                val cmd = args.optString("command")
                if (cmd.isBlank()) {
                    low("Shell 参数校验", "空命令", "不执行任何操作", "缺少 command 参数")
                } else assessShellCommand(cmd, selfPackage)
            }
            "delete_path" -> assessDeletePath(
                path = args.optString("path").ifBlank { args.optString("uri") },
                recursive = args.optBoolean("recursive", false),
            )
            in GENERAL_LOW_TOOLS -> low(
                category = "只读查询",
                target = describeToolTarget(name, args),
                impact = "只读取信息，不修改任何应用、文件或系统设置",
                reason = "只读原语默认低风险，可按用户审批设置直接执行或轻审批",
            )
            "open_app" -> {
                val app = args.optString("app")
                val pkg = args.optString("packageName").ifBlank { app.takeIf { it.contains('.') }.orEmpty() }
                when {
                    pkg == selfPackage -> forbidden("禁止对当前 App 自身执行操控命令", "目标为本应用")
                    isFinancialPackage(pkg) || FINANCIAL_APP_WORDS.any { app.contains(it) } ->
                        high("金融类应用启动", "打开应用「$app」", "即将切换到金融/支付类应用界面，后续点击仍需逐步确认", "涉及金融/支付目标，强警告并二次确认")
                    else -> medium(
                        "打开应用",
                        "打开应用「$app」",
                        "会启动并切换到目标应用，本 App 退到后台继续等待",
                        "启动应用属于中风险状态变更，每次弹审批卡",
                    )
                }
            }
            in GENERAL_MEDIUM_TOOLS -> {
                val pkg = args.optString("packageName")
                val target = when (name) {
                    "tap_node" -> {
                        val node = args.optString("text").ifBlank {
                            args.optString("resourceId").ifBlank { args.optString("bounds") }
                        }
                        "在${pkg.ifBlank { "当前屏幕" }}点击「${node.take(24).ifBlank { "目标节点" }}」"
                    }
                    "tap_xy" -> "在${pkg.ifBlank { "当前屏幕" }}点击坐标 (${args.optInt("x")}, ${args.optInt("y")})"
                    "swipe" -> "在${pkg.ifBlank { "当前屏幕" }}滑动屏幕"
                    "input_text" -> "向输入框输入「${args.optString("text").take(16)}」"
                    "global_action" -> "执行系统导航动作 ${args.optString("action")}"
                    "write_file" -> "写入文件 ${args.optString("uri")}"
                    else -> describeToolTarget(name, args)
                }
                if (pkg.isNotBlank() && isFinancialPackage(pkg)) {
                    high("金融应用界面操作", target, "在已纳入白名单的金融类 App 内执行界面动作", "金融/支付/证券包高风险操作，强警告并二次确认")
                } else {
                    val impact = when (name) {
                        "write_file" -> "会新建或覆盖指定文件内容"
                        "input_text" -> "会在当前输入框写入指定文字"
                        else -> "会改变当前屏幕界面状态"
                    }
                    medium("界面/文件状态变更", target, impact, "状态变更原语每次必须审批，不自动放行")
                }
            }
            else -> {
                // Non-primitive tools keep legacy ApprovalPolicy behavior (category sentinel).
                low("常规工具", name, "", "沿用原审批策略")
            }
        }
    }

    fun assessDeletePath(path: String, recursive: Boolean): ToolRiskAssessment {
        if (path.isBlank()) return low("路径参数校验", "空路径", "不执行删除", "缺少 path")
        // SAF / app:// virtual URIs: check traversal on relative segments too.
        if (path.startsWith("content://") || path.startsWith("app://")) {
            if (PathSafety.hasTraversal(path)) {
                return forbidden("删除路径包含目录穿越", "已拒绝路径穿越")
            }
            return if (recursive) {
                high("递归删除授权目录", "删除目录 $path（含子项）", "会删除该授权目录下的文件，删除后难以恢复", "递归删除属高风险，需二次确认")
            } else {
                medium("删除文件", "删除 $path", "会删除指定文件", "删除文件属状态变更，需审批")
            }
        }
        val check = PathSafety.checkExplicitDeletablePath(path)
        if (!check.ok) {
            return forbidden("禁止删除该路径：${check.message}", "受保护路径 ${path.take(40)}")
        }
        val norm = check.normalized
        if (norm == "/sdcard" || norm == "/storage/emulated/0" || norm == "/storage/emulated/0/") {
            return high("大规模目录删除", "删除共享存储根目录 $norm", "将删除整个共享存储目录及其子项", "危险目录递归删除，强警告并二次确认")
        }
        return if (recursive) {
            high("递归删除路径", "递归删除 $norm", "将递归删除该目录下全部内容，不可撤销", "rm -r 类递归删除属高风险，需二次确认")
        } else {
            medium("删除文件", "删除文件 $norm", "将删除该文件", "普通文件删除属中风险，需审批")
        }
    }

    /** Assess shell command by splitting shell separators OUTSIDE quotes and taking max severity. */
    fun assessShellCommand(command: String, selfPackage: String = SELF_PACKAGE): ToolRiskAssessment {
        if (command.isBlank()) return low("空命令", "空命令", "不执行", "")
        val segments = splitShellSegments(command)
        if (segments.isEmpty()) return low("空命令", command, "不执行", "")

        // Redirection to file is a filesystem write, even if base command is echo/cat.
        val redirectWrite = hasUnquotedRedirect(command)

        var worst: ToolRiskAssessment? = null
        for (seg in segments) {
            val assessment = assessSegment(seg, selfPackage)
            if (worst == null || assessment.level.severity > worst!!.level.severity) worst = assessment
        }
        var result = worst ?: low("空命令", command, "不执行", "")
        if (redirectWrite && result.level.severity < ToolRiskLevel.MEDIUM.severity) {
            result = medium("重定向写文件", "Shell 命令包含输出重定向", "会将输出写入或覆盖目标文件", "输出重定向会修改文件系统，按中风险审批")
        }
        if ((command.contains("$(") || command.contains('`')) && result.level != ToolRiskLevel.FORBIDDEN) {
            // Command substitution hides inner command from static pre-check: elevate to HIGH unless already FORBIDDEN.
            result = high("动态子命令替换", "Shell 命令含 \$()/反引号子命令：${command.take(60)}", "执行前无法静态确定子命令行为，将按命令实际执行", "包含命令替换展开，统一提升为高风险二次确认")
        }
        // Re-wrap with full original command target display so approval card always shows actual command.
        return result.copy(targetSummary = "执行 Shell：${command.take(80)}")
    }

    private fun assessSegment(seg: String, selfPackage: String): ToolRiskAssessment {
        val tokens = tokenizeShell(seg)
        if (tokens.isEmpty()) return low("空段", seg, "无操作", "")
        val base = tokens[0].substringAfterLast('/')

        // ls/find with dangerous flags check
        if (base == "find" && tokens.any { it == "-delete" }) {
            return medium("find 删除", "通过 find -delete 删除匹配项", "会删除匹配到的文件", "find -delete 属于删除变更")
        }

        val pmIndex = if (base == "pm") 0 else if (base == "cmd" && tokens.getOrNull(1) == "package") 1 else -1
        if (pmIndex >= 0) {
            val subIdx = pmIndex + 1
            val sub = tokens.getOrNull(subIdx)?.lowercase().orEmpty()
            val rest = tokens.drop(subIdx + 1)
            val pkg = extractTargetPackage(rest)
            return when (sub) {
                "list", "path", "dump", "get-install-location", "query-activities", "query-services", "query-receivers" ->
                    low("pm 只读查询", "pm $sub ${rest.take(2).joinToString(" ")}", "只读取包管理信息", "pm list/path/dump 为只读查询")
                "clear" -> {
                    val targetPkg = pkg.orEmpty()
                    if (targetPkg.isBlank()) return high("pm clear 清数据", "pm clear ${rest.joinToString(" ")}", "清空指定应用全部数据", "pm clear 属高风险")
                    if (isCriticalPackage(targetPkg)) return forbidden("禁止对系统关键包/自身执行 pm clear", "目标 $targetPkg")
                    if (isFinancialPackage(targetPkg)) return high("清空金融应用数据", "清空应用 $targetPkg 的全部数据", "将清除登录状态、缓存与应用数据", "pm clear 且涉及金融包，高风险二次确认")
                    high("清空应用数据", "清空应用 $targetPkg 的全部数据", "将永久清除该应用的本地数据、账号登录状态与文件", "pm clear 会抹除应用数据，高风险二次确认")
                }
                "uninstall" -> {
                    val targetPkg = pkg.orEmpty()
                    if (targetPkg.isNotBlank() && isCriticalPackage(targetPkg)) {
                        return forbidden("禁止卸载系统关键包或本应用", "目标 $targetPkg")
                    }
                    high("卸载应用", "卸载应用 $targetPkg".trim(), "会卸载目标应用并删除其本地数据", "pm uninstall 卸载应用属高风险")
                }
                "disable", "disable-user", "disable-until-used", "hide", "suspend" -> {
                    val targetPkg = pkg.orEmpty()
                    if (targetPkg.isNotBlank() && isCriticalPackage(targetPkg)) {
                        return forbidden("禁止停用系统关键包或本应用", "目标 $targetPkg")
                    }
                    high("停用/隐藏应用或组件", "执行 pm $sub ${rest.joinToString(" ").take(40)}", "会让目标应用或组件失效，可能影响系统功能", "pm disable 类变更属高风险")
                }
                "grant", "revoke" -> high("权限授予/撤销", "执行 pm $sub ${rest.joinToString(" ").take(40)}", "会修改应用权限授予状态", "修改应用权限属安全敏感操作")
                "trim-caches" -> medium("裁剪缓存", "执行 pm trim-caches ${rest.joinToString(" ")}", "系统尝试裁剪各应用可清理缓存", "pm trim-caches 会改变应用缓存状态")
                "enable" -> medium("启用应用/组件", "执行 pm enable ${rest.joinToString(" ").take(40)}", "启用目标应用或组件", "改变应用启用状态")
                "install" -> medium("安装应用包", "执行 pm install ${rest.joinToString(" ").take(40)}", "会在设备安装应用包", "安装应用属于中风险状态变更")
                else -> medium("包管理变更", "执行 pm $sub ${rest.take(3).joinToString(" ")}", "可能改变应用安装或运行状态", "未列入白名单的 pm 子命令默认中风险审批")
            }
        }

        if (base == "am") {
            val sub = tokens.getOrNull(1)?.lowercase().orEmpty()
            val rest = tokens.drop(2)
            val pkg = extractTargetPackage(rest, componentAware = true)
            return when (sub) {
                "force-stop", "kill", "kill-all" -> {
                    if (pkg != null && (isCriticalPackage(pkg) || pkg == selfPackage)) {
                        return forbidden("禁止终止系统关键进程或本应用进程", "目标 $pkg")
                    }
                    if (pkg != null && isFinancialPackage(pkg)) {
                        return high("终止金融应用进程", "强制停止 $pkg", "会结束目标金融应用的运行进程", "金融包进程状态变更需高风险二次确认")
                    }
                    medium("结束应用进程", "执行 am $sub ${rest.joinToString(" ").take(36)}", "会强制停止目标应用的进程（未保存临时状态可能丢失）", "am force-stop 属中风险状态变更")
                }
                "start", "start-activity", "startservice", "start-service" -> {
                    if (pkg != null && isFinancialPackage(pkg)) {
                        return high("启动金融应用", "启动金融应用 $pkg", "将打开金融类应用界面", "金融包启动需强警告与二次确认")
                    }
                    medium("启动 Activity/服务", "执行 am $sub ${rest.joinToString(" ").take(36)}", "会启动指定 Activity 或服务组件", "启动组件属于中风险变更")
                }
                "broadcast" -> medium("发送广播", "执行 am broadcast ${rest.joinToString(" ").take(36)}", "会向应用发送广播并可能触发后台逻辑", "发送广播属于状态变更")
                else -> medium("ActivityManager 命令", "执行 am ${tokens.drop(1).take(4).joinToString(" ")}", "可能改变系统或应用运行状态", "非只读 am 命令默认中风险")
            }
        }

        return when (base) {
            "ls", "du", "df", "stat", "ps", "cat", "head", "tail", "getprop", "whoami", "id", "pwd", "echo", "date", "lsblk", "lsof", "find", "tree" ->
                low("Shell 只读命令", "执行 $base 查询", "只读取文件或系统信息，不修改状态", "$base 属于只读查询命令")
            "dumpsys" -> low("系统状态转储查询", "执行 dumpsys ${tokens.drop(1).take(2).joinToString(" ")}", "只读取系统服务当前状态快照", "dumpsys 为只读诊断输出")
            "settings" -> {
                val sub = tokens.getOrNull(1)?.lowercase().orEmpty()
                val ns = tokens.getOrNull(2)?.lowercase().orEmpty()
                when (sub) {
                    "get", "list" -> low("读取系统设置项", "settings $sub $ns", "只读取设置值", "settings get/list 为只读")
                    "put" -> {
                        if (ns == "secure" || ns == "global") {
                            high("修改安全/全局设置", "执行 settings put $ns ${tokens.drop(3).take(3).joinToString(" ")}", "会修改系统安全或全局行为开关", "修改 secure/global 系统设置属高风险")
                        } else {
                            medium("修改系统常规设置", "执行 settings put ${tokens.drop(2).take(4).joinToString(" ")}", "会改变系统常规偏好设置（如字体缩放等）", "settings put 属状态变更")
                        }
                    }
                    else -> high("修改系统设置", "执行 settings ${tokens.drop(1).take(4).joinToString(" ")}", "可能删除或改动系统设置项", "非读取类 settings 操作")
                }
            }
            "input" -> medium("模拟输入事件", "执行 input ${tokens.drop(1).take(4).joinToString(" ")}", "会在当前前台界面注入触摸/文字/按键输入", "input tap/text/keyevent 属中风险状态变更")
            "rm" -> assessRmTokens(tokens.drop(1), selfPackage)
            "pm" -> medium("包管理操作", seg.take(60), "可能改变应用状态", "包管理变更审批")
            "chmod", "chown", "chcon", "setprop", "mount", "umount", "setenforce", "su" ->
                high("修改系统权限/属性", "执行 $base ${tokens.drop(1).take(4).joinToString(" ")}", "会修改文件权限、SELinux、系统属性或挂载状态", "底层系统属性修改属高风险")
            "sh", "bash", "toybox" -> high("嵌套脚本解释器", "执行 ${seg.take(50)}", "嵌套调用解释器可能执行复合命令", "嵌套 shell 调用提升为高风险二次确认")
            "mkdir", "touch", "mv", "cp", "ln" ->
                medium("文件系统写入", "执行 $base ${tokens.drop(1).take(3).joinToString(" ").take(40)}", "会创建、移动或复制文件", "文件创建/移动属中风险")
            else -> medium("未分类 Shell 命令", "执行 ${tokens.take(4).joinToString(" ").take(50)}", "默认按可能改变系统或应用状态的命令处理", "未列入只读白名单的命令默认中风险，绝不自动执行")
        }
    }

    private fun assessRmTokens(args: List<String>, selfPackage: String): ToolRiskAssessment {
        var recursive = false
        var afterDoubleDash = false
        val targets = mutableListOf<String>()
        for (a in args) {
            if (afterDoubleDash) {
                targets.add(a.trim('\'', '"'))
            } else if (a == "--") {
                afterDoubleDash = true
            } else if (a.startsWith('-') && a.length > 1) {
                if (a.startsWith("--")) {
                    if (a == "--recursive") recursive = true
                } else if (a.any { it == 'r' || it == 'R' }) {
                    recursive = true
                }
            } else {
                targets.add(a.trim('\'', '"'))
            }
        }
        if (targets.isEmpty()) {
            return medium("rm 参数无效", "执行 rm ${args.joinToString(" ").take(40)}", "命令可能因缺少路径报错", "rm 无显式目标路径")
        }
        val normalizedTargets = targets.map { PathSafety.normalizeAbsolute(it) }
        if (normalizedTargets.any { it == null }) {
            return forbidden("rm 目标包含目录穿越或非法路径", "目标 ${targets.first().take(30)}")
        }
        for (n in normalizedTargets.filterNotNull()) {
            if (n == "/" || n == "/system" || n == "/vendor" || n == "/product" || n == "/boot" ||
                n.startsWith("/system/") || n.startsWith("/vendor/") || n.startsWith("/product/") ||
                n.startsWith("/boot/") || n.startsWith("/proc/") || n.startsWith("/sys/") || n.startsWith("/dev/")
            ) {
                return forbidden("禁止 rm 删除系统关键目录", "目标 $n")
            }
            val selfRoots = listOf(
                "/data/data/$selfPackage",
                "/data/user/0/$selfPackage",
                "/data/user_de/0/$selfPackage",
            )
            if (selfRoots.any { n == it || n.startsWith("$it/") }) {
                return forbidden("禁止 rm 删除本应用自身数据", "目标 $n")
            }
        }
        val display = targets.joinToString(" ").take(50)
        return if (recursive) {
            high("rm 递归删除", "递归删除（rm -r/-rf）目标 $display", "将强制删除目标目录下全部内容且不可恢复", "rm -rf 类递归删除属高风险，需强警告与二次确认")
        } else {
            medium("rm 普通文件删除", "删除普通文件 $display", "将删除指定文件", "rm 普通文件删除属中风险审批")
        }
    }

    fun extractTargetPackage(tokens: List<String>, componentAware: Boolean = false): String? {
        val pkgRegex = Regex("^[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
        val positional = mutableListOf<String>()
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i].trim('\'', '"')
            when {
                t == "--user" || t == "--profile" || t == "-u" -> i += 2
                t.startsWith("-") -> i++
                else -> { positional.add(t); i++ }
            }
        }
        // Prefer explicit component (pkg/.Activity) or dotted package name.
        for (t in positional) {
            if (t.contains('/')) {
                val head = t.substringBefore('/')
                if (pkgRegex.matches(head)) return head
            }
            if (pkgRegex.matches(t)) return t
        }
        // Single-segment package such as "android": take first positional argument.
        val first = positional.firstOrNull()?.takeIf { it.isNotBlank() && it.toIntOrNull() == null }
        return first?.substringBefore('/')?.takeIf { it.isNotBlank() }
    }

    /** Split shell command on ; && || | newline outside single/double quotes. */
    fun splitShellSegments(command: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        var escaped = false
        var i = 0
        while (i < command.length) {
            val c = command[i]
            when {
                escaped -> { cur.append(c); escaped = false }
                c == '\\' && !inSingle -> { cur.append(c); escaped = true }
                c == '\'' && !inDouble -> { inSingle = !inSingle; cur.append(c) }
                c == '"' && !inSingle -> { inDouble = !inDouble; cur.append(c) }
                !inSingle && !inDouble && (c == ';' || c == '\n') -> {
                    out += cur.toString(); cur.clear()
                }
                !inSingle && !inDouble && c == '&' && command.getOrNull(i + 1) == '&' -> {
                    out += cur.toString(); cur.clear(); i++
                }
                !inSingle && !inDouble && c == '|' -> {
                    out += cur.toString(); cur.clear()
                    if (command.getOrNull(i + 1) == '|') i++
                }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun tokenizeShell(segment: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        var escaped = false
        var hasToken = false
        for (c in segment) {
            when {
                escaped -> { cur.append(c); escaped = false; hasToken = true }
                c == '\\' && !inSingle -> { escaped = true; hasToken = true }
                c == '\'' && !inDouble -> { inSingle = !inSingle; hasToken = true }
                c == '"' && !inSingle -> { inDouble = !inDouble; hasToken = true }
                c.isWhitespace() && !inSingle && !inDouble -> {
                    if (hasToken) { out += cur.toString(); cur.clear(); hasToken = false }
                }
                else -> { cur.append(c); hasToken = true }
            }
        }
        if (hasToken) out += cur.toString()
        return out
    }

    private fun hasUnquotedRedirect(command: String): Boolean {
        var inSingle = false
        var inDouble = false
        var escaped = false
        for (i in command.indices) {
            val c = command[i]
            when {
                escaped -> escaped = false
                c == '\\' && !inSingle -> escaped = true
                c == '\'' && !inDouble -> inSingle = !inSingle
                c == '"' && !inSingle -> inDouble = !inDouble
                !inSingle && !inDouble && c == '>' -> return true
            }
        }
        return false
    }

    private fun low(category: String, target: String, impact: String, reason: String) =
        ToolRiskAssessment(ToolRiskLevel.LOW, category, target, impact, requiresApproval = false, requiresSecondConfirm = false, reason = reason)

    private fun medium(category: String, target: String, impact: String, reason: String) =
        ToolRiskAssessment(ToolRiskLevel.MEDIUM, category, target, impact, requiresApproval = true, requiresSecondConfirm = false, reason = reason)

    private fun high(category: String, target: String, impact: String, reason: String) =
        ToolRiskAssessment(ToolRiskLevel.HIGH, category, target, impact, requiresApproval = true, requiresSecondConfirm = true, reason = reason)

    private fun forbidden(message: String, target: String) =
        ToolRiskAssessment(ToolRiskLevel.FORBIDDEN, "禁止执行的目标", target, "系统已硬性拦截，任何审批均不能放行", requiresApproval = false, requiresSecondConfirm = false, reason = message)

    private fun describeToolTarget(name: String, args: JSONObject): String = when (name) {
        "read_screen" -> "读取当前活动窗口界面信息"
        "list_dir", "list_files" -> "查看目录 ${args.optString("path").ifBlank { args.optString("uriTree") }.take(40)}"
        "read_file" -> "读取文件 ${args.optString("uri").ifBlank { args.optString("path") }.take(40)}"
        "search_files" -> "搜索目录内文件名"
        else -> name
    }
}
