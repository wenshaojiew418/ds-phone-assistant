package com.deepseek.android.harness.phone

import com.deepseek.android.harness.harness.ToolDefinition

/**
 * Per-request tool selection driven by live Accessibility binding (onServiceConnected) and Shizuku gateway state.
 * Never caches previous turn's tool set.
 */
object PhoneToolRefresh {
    val ALWAYS_TOOLS = setOf("check_accessibility_status", "open_app")
    val BOUND_ONLY_TOOLS = setOf("read_screen", "tap_node", "tap_xy", "swipe", "input_text", "global_action")
    val SHIZUKU_TOOL = "shizuku_shell"

    private val ORDER = listOf(
        "check_accessibility_status", "open_app", "read_screen", "tap_node", "tap_xy", "swipe",
        "input_text", "global_action", "shizuku_shell",
    )

    fun select(
        allPhoneTools: List<ToolDefinition>,
        status: AccessibilityStatus,
        phoneProviderEnabled: Boolean,
    ): List<ToolDefinition> {
        if (!phoneProviderEnabled) return emptyList()
        val byName = allPhoneTools.associateBy { it.name }
        // Note: shizuku_shell is included whenever supplied in allPhoneTools (sideloadOnly gateway registered),
        // even when unauthorized so calling it returns explicit structured status instead of UNKNOWN_TOOL.
        val names = (if (status.isReady) ALWAYS_TOOLS + BOUND_ONLY_TOOLS else ALWAYS_TOOLS) + SHIZUKU_TOOL
        return names.mapNotNull { byName[it] }
            .sortedBy { ORDER.indexOf(it.name).let { idx -> if (idx < 0) 99 else idx } }
    }

    fun mentionsAccessibilityEnabled(text: String): Boolean {
        val t = text.trim()
        if (t.isBlank()) return false
        return ("无障碍" in t && ("开启" in t || "打开" in t || "好了" in t || "行了" in t || "开了" in t)) ||
            t.contains("现在开启") || t.contains("开启好了") || t.contains("开好了")
    }

    fun systemPromptSegment(
        status: AccessibilityStatus,
        phoneProviderEnabled: Boolean,
        lastUserText: String = "",
    ): String {
        if (!phoneProviderEnabled) return ""
        val userAnnouncedOn = mentionsAccessibilityEnabled(lastUserText)
        return if (status.isReady) {
            buildString {
                append("当前手机操控能力快照（本轮刚实测 onServiceConnected 绑定）：无障碍已绑定（${status.shortLabel}），open_app、read_screen、tap_node、tap_xy、swipe、input_text、global_action 均在本轮工具列表中，可直接调用并经审批执行。")
                append("此前对话中任何“无障碍未绑定/读屏点击不可用”的说法或旧工具返回 note 均已过期作废，禁止沿用旧结论。")
                if (userAnnouncedOn) {
                    append("用户最新明确说无障碍已开启且实测已绑定：请立即调用 read_screen 读取当前目标界面以继续原目标（按审批流程请用户确认），不要再只回复文字说明而不调用工具。")
                }
            }
        } else {
            buildString {
                append("当前手机操控能力快照（本轮刚实测）：无障碍未绑定（状态：${status.shortLabel}，系统设置启用=${status.enabledInSettings}，服务实例已连接=${status.serviceBound}），read_screen/tap_node/input_text/global_action 暂不在本轮工具列表中（同批不可用的还有 tap_xy、swipe；这些能力不是永久缺失，绑定后下一轮自动恢复）；open_app 与 check_accessibility_status 仍可用。")
                if (userAnnouncedOn) {
                    append("用户表示已开启无障碍但本轮实测仍未绑定，准确原因是：${status.detail}。请用通俗中文把这一准确原因和其中对应的解决步骤告诉用户（检测码 ${status.nextStep} 仅供你内部参考，不要直接抛给用户）；不要凭猜测回答，不要反复让用户无目的重开开关。")
                } else {
                    append("不要凭历史消息猜测无障碍状态；需要判断时调用 check_accessibility_status 获取准确下一步。")
                }
            }
        }
    }
}
