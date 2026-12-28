package com.deepseek.android.harness.phone

const val PHONE_ACTION_LIMIT = 30
const val PACKAGE_COOLDOWN_MS = 800L
const val DUPLICATE_TAP_WINDOW_MS = 10_000L

val RISK_PHRASES = listOf(
    "环境异常",
    "请关闭无障碍",
    "检测到自动化",
    "检测到无障碍",
    "自动化操作",
    "操作过于频繁",
)

val FINANCIAL_KEYWORDS = listOf(
    "bank", "pay", "alipay", "wechatpay", "tenpay", "securities", "stock", "fund",
    "finance", "credit", "wallet", "insurance", "icbc", "ccb", "cmb", "boc", "citic",
    "pingan", "huatai", "guotai", "rongbao",
)

fun isFinancialPackage(packageName: String): Boolean {
    val lower = packageName.lowercase()
    return FINANCIAL_KEYWORDS.any { lower.contains(it) }
}

data class ScreenNode(
    val index: Int,
    val text: String? = null,
    val contentDesc: String? = null,
    val resourceId: String? = null,
    val className: String? = null,
    /** "left,top,right,bottom" in screen pixels. */
    val bounds: String? = null,
    val clickable: Boolean = false,
    val parentIndex: Int? = null,
)

data class ScreenSnapshot(
    val packageName: String?,
    val nodes: List<ScreenNode>,
) {
    fun riskMatch(): String? {
        val corpus = nodes.joinToString(" ") { listOfNotNull(it.text, it.contentDesc).joinToString(" ") }
        return RISK_PHRASES.firstOrNull { corpus.contains(it) }
    }
}

enum class ClickStage { EXACT_NODE, CLICKABLE_ANCESTOR, COORDINATE_GESTURE }

sealed interface PhoneActionRequest {
    data class ClickNode(
        val stage: ClickStage,
        val nodeIndex: Int,
        val targetIndex: Int?,
        val bounds: String?,
    ) : PhoneActionRequest

    data class InputText(val text: String) : PhoneActionRequest
    data class GlobalAction(val action: String) : PhoneActionRequest
    data class TapXY(val x: Int, val y: Int) : PhoneActionRequest
    data class Swipe(val startX: Int, val startY: Int, val endX: Int, val endY: Int, val durationMs: Long = 300L) : PhoneActionRequest
}

/** Backend seam parallel to RemoteTarget. AccessibilityService is the default implementation. */
interface PhoneActionBackend {
    val id: String
    val available: Boolean
    suspend fun readScreen(): Result<ScreenSnapshot>
    suspend fun perform(request: PhoneActionRequest): Result<String>
}

/** Interface only in v1; no Shizuku dependency, no shell execution. */
class ShizukuBackend : PhoneActionBackend {
    override val id = "shizuku"
    override val available = false
    override suspend fun readScreen(): Result<ScreenSnapshot> =
        Result.failure(IllegalStateException("SHIZUKU_NOT_IMPLEMENTED"))
    override suspend fun perform(request: PhoneActionRequest): Result<String> =
        Result.failure(IllegalStateException("SHIZUKU_NOT_IMPLEMENTED"))
}

interface PhoneActionBackendProvider {
    /** false in play distribution variant. */
    val enabled: Boolean
    fun backend(): PhoneActionBackend
}
