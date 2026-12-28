package com.deepseek.android.harness.harness

/** Official model names & capability checks (researched from api-docs.deepseek.com, 2026-12). */
object ModelCapabilities {
    /** Current official default: DeepSeek-V4.1-Flash-1214, API name deepseek-flash. */
    const val DEFAULT_MODEL = "deepseek-flash"
    const val PRO_MODEL = "deepseek-v4-pro"

    /** deepseek-flash accepts image_url; deepseek-v4-pro does not. Unknown custom endpoints default to text-only. */
    fun supportsVision(model: String): Boolean {
        val m = model.trim().lowercase()
        if (m.contains("deepseek-v4-pro") || m.contains("deepseek-reasoner")) return false
        return m.contains("deepseek-flash") || m.contains("v4.1-flash") || m.contains("vision") ||
            m.contains("gpt-4o") || m.contains("gpt-4.1") || m.contains("gemini") || m.contains("claude-3") || m.contains("claude-4")
    }

    fun supportsThinking(model: String): Boolean {
        val m = model.trim().lowercase()
        return m.contains("deepseek-flash") || m.contains("deepseek-v4-pro") || m.contains("deepseek-reasoner") ||
            m.contains("reasoner") || m.contains("r1")
    }

    /** Official current models documented at api-docs.deepseek.com for reasoning_content. */
    private val OFFICIAL_THINKING_MODELS = setOf(DEFAULT_MODEL, PRO_MODEL)

    fun resolveModelForThinking(model: String, thinkingEnabled: Boolean, officialEndpoint: Boolean = true): String {
        if (!thinkingEnabled) return model
        val m = model.trim()
        if (m in OFFICIAL_THINKING_MODELS) return m
        if (!officialEndpoint && supportsThinking(m)) return m
        return DEFAULT_MODEL
    }
}
