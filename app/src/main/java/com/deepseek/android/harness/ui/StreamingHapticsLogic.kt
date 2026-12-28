package com.deepseek.android.harness.ui

/** Pure haptic throttling/gating logic, testable on JVM with a fake clock. */
data class HapticPulse(val strong: Boolean, val intensity: String)

class HapticThrottleGate(
    val minIntervalMs: Long = 55L,
) {
    var enabled: Boolean = true
        private set
    var intensity: String = "light"
        private set

    private var charsSincePulse = 0
    private var accentPending = false
    private var lastPulseAtMs: Long = Long.MIN_VALUE / 2

    fun updateConfig(enabled: Boolean, intensity: String) {
        this.enabled = enabled
        this.intensity = intensity.takeIf { it in setOf("light", "medium", "follow_system", "off") } ?: "light"
    }

    fun reset() {
        charsSincePulse = 0
        accentPending = false
        lastPulseAtMs = Long.MIN_VALUE / 2
    }

    /** Current quiet period remaining in ms (for tests/diagnostics). */
    fun quietRemainingMs(nowMs: Long): Long = (minIntervalMs - (nowMs - lastPulseAtMs)).coerceAtLeast(0L)

    /**
     * Feed only genuinely newly revealed characters while streaming.
     * History review, regeneration copy, background, approvals or disabled switch return null.
     */
    fun onReveal(
        oldIndex: Int,
        newIndex: Int,
        fullText: String,
        canVibrate: Boolean,
        nowMs: Long,
    ): HapticPulse? {
        if (!canVibrate || !enabled || intensity == "off") return null
        if (newIndex <= oldIndex || oldIndex < 0 || newIndex > fullText.length) return null
        for (i in oldIndex until newIndex) {
            val ch = fullText[i]
            charsSincePulse++
            if (ch in ACCENT_CHARS || ch == '\n' || ch == ' ') accentPending = true
        }
        val stride = if (intensity == "medium") 2 else 3
        val ready = charsSincePulse >= stride || (accentPending && charsSincePulse >= 2)
        if (!ready) return null
        if (nowMs - lastPulseAtMs < minIntervalMs) {
            // Merge into the next allowed window instead of buzzing continuously.
            return null
        }
        val strong = accentPending || intensity == "medium"
        charsSincePulse = 0
        accentPending = false
        lastPulseAtMs = nowMs
        return HapticPulse(strong = strong, intensity = intensity)
    }

    companion object {
        private const val ACCENT_CHARS = "。！？!?；;，,、：:"

        fun systemAllowsHaptics(systemHapticsEnabled: Boolean, hasVibrator: Boolean): Boolean =
            systemHapticsEnabled && hasVibrator
    }
}
