package com.deepseek.android.harness.ui

import com.deepseek.android.harness.data.MessageEntity

enum class ReasoningNoticeKind { NONE, UNSUPPORTED_ACTIONABLE }

/**
 * Pure rule for the thinking block notice (TASK 30/31):
 * - thinking OFF -> never warn;
 * - model itself not a thinking-capable model -> never warn "may not support thinking";
 * - thinking ON and supported model, but turn finished without any reasoning_content -> actionable hint.
 */
fun resolveReasoningNotice(
    msg: MessageEntity,
    isStreaming: Boolean,
    thinkingEnabled: Boolean,
    modelSupportsThinking: Boolean = true,
): ReasoningNoticeKind {
    if (!thinkingEnabled || !modelSupportsThinking) return ReasoningNoticeKind.NONE
    if (!isStreaming && msg.reasoningContent.isNullOrBlank() && msg.reasoningAttempted) {
        return ReasoningNoticeKind.UNSUPPORTED_ACTIONABLE
    }
    return ReasoningNoticeKind.NONE
}
