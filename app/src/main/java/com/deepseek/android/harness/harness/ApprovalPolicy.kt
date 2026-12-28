package com.deepseek.android.harness.harness

import com.deepseek.android.harness.phone.isFinancialPackage
import org.json.JSONObject

/**
 * Three-tier confirmation policy inspired by DSH Go's confirmation modes, adapted to Kotlin/Android.
 * Hard rule (never overridden by any mode): sensitive actions ALWAYS show an approval card,
 * and financial allowlist / rate limits / risk circuit breakers remain enforced downstream.
 */
object ApprovalPolicy {
    const val EVERY_TIME = "every_time"
    const val SENSITIVE_ONLY = "sensitive_only"
    const val TRUST = "trust"

    val MODES: List<String> = listOf(EVERY_TIME, SENSITIVE_ONLY, TRUST)

    private val PHONE_TOOL_NAMES = setOf("open_app", "read_screen", "tap_node", "input_text", "global_action")
    private val SENSITIVE_TEXT_KEYWORDS = listOf(
        "支付", "付款", "转账", "密码", "验证码", "付款码", "支付密码", "银行", "证券", "充值", "提现",
        "删除", "清理", "清空", "卸载", "格式化", "恢复出厂", "抹除",
        "payment", "pay for", "transfer", "password", "passcode", "verification code",
        "delete", "uninstall", "format disk", "wipe", "factory reset",
    )

    fun normalize(mode: String): String = mode.takeIf { it in MODES } ?: EVERY_TIME

    fun label(mode: String): String = when (normalize(mode)) {
        SENSITIVE_ONLY -> "仅敏感操作确认"
        TRUST -> "信任模式"
        else -> "逐次确认"
    }

    /** Sensitive operations never auto-pass regardless of confirmation tier. */
    fun isSensitive(name: String, source: String, args: JSONObject): Boolean {
        // Cross-app phone operations (including open_app into a new App) stay card-confirmed.
        if (source == "PHONE_ACTION" || name in PHONE_TOOL_NAMES) return true
        // File writes/overwrites always require explicit approval.
        if (name == "write_file") return true
        val pkg = args.optString("packageName")
        if (pkg.isNotBlank() && isFinancialPackage(pkg)) return true
        val appQuery = args.optString("app")
        if (appQuery.isNotBlank() && listOf("银行", "支付", "钱包", "证券", "股票", "基金").any { appQuery.contains(it) }) {
            return true
        }
        val haystack = args.toString().lowercase()
        return SENSITIVE_TEXT_KEYWORDS.any { haystack.contains(it.lowercase()) }
    }

    /**
     * Returns true when the call must pause for an interactive approval card;
     * false when the tool can run without an interactive card under the active mode.
     * Tools with requiresApproval=false keep their existing auto behavior.
     */
    fun requiresInteractiveApproval(
        mode: String,
        requiresApproval: Boolean,
        source: String,
        name: String,
        args: JSONObject,
    ): Boolean {
        if (ToolRiskClassifier.isGeneralPrimitiveTool(name)) {
            val risk = ToolRiskClassifier.assessTool(name, source, args)
            return when (risk.level) {
                // Forbidden targets are hard-blocked inside ToolPipeline before any approval card.
                ToolRiskLevel.FORBIDDEN -> false
                // Medium and high risk always show an approval card regardless of trust mode.
                ToolRiskLevel.MEDIUM, ToolRiskLevel.HIGH -> true
                // Low-risk read-only: per user setting (every_time light card vs sensitive_only/trust direct run).
                ToolRiskLevel.LOW -> requiresApproval && normalize(mode) == EVERY_TIME
            }
        }
        if (!requiresApproval) return false
        if (isSensitive(name, source, args)) return true
        return when (normalize(mode)) {
            SENSITIVE_ONLY, TRUST -> false
            else -> EVERY_TIME == mode || normalize(mode) == EVERY_TIME
        }
    }

    /** Only non-sensitive auto-allowed calls in TRUST show the lightweight inline notice. */
    fun showsMinimalNotice(mode: String, requiresApproval: Boolean, source: String, name: String, args: JSONObject): Boolean =
        normalize(mode) == TRUST &&
            requiresInteractiveApproval(mode, requiresApproval, source, name, args) == false &&
            requiresApproval
}
