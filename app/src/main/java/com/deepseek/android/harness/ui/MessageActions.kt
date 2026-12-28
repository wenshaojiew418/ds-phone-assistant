package com.deepseek.android.harness.ui

import com.deepseek.android.harness.data.MessageEntity

enum class ChatAction {
    COPY, SPEAK, STOP_SPEAK, REGENERATE, SHARE, EDIT_RESEND
}

data class ActionSpec(val action: ChatAction, val label: String)

/** Pure menu rules shared by the chat UI and unit tests. */
fun actionsForMessage(role: String, isLastAssistant: Boolean, speaking: Boolean): List<ActionSpec> {
    return if (role == "user") {
        listOf(
            ActionSpec(ChatAction.COPY, "复制"),
            ActionSpec(ChatAction.EDIT_RESEND, "编辑重发"),
        )
    } else {
        buildList {
            add(ActionSpec(ChatAction.COPY, "复制"))
            add(if (speaking) ActionSpec(ChatAction.STOP_SPEAK, "停止朗读") else ActionSpec(ChatAction.SPEAK, "朗读"))
            if (isLastAssistant) add(ActionSpec(ChatAction.REGENERATE, "重新生成"))
            add(ActionSpec(ChatAction.SHARE, "分享 / 更多"))
        }
    }
}

/** Only the newest completed assistant message may be regenerated. */
/** For assistant messages, "编辑重发" edits the user prompt that produced this reply. */
fun editResendText(messages: List<MessageEntity>, targetId: String): String {
    val target = messages.firstOrNull { it.id == targetId } ?: return ""
    if (target.role == "user") return target.content
    return messages.filter { it.role == "user" && it.seq < target.seq }.maxByOrNull { it.seq }?.content ?: ""
}

fun isLastAssistantMessage(messages: List<MessageEntity>, messageId: String): Boolean {
    val last = messages.filter { it.role == "assistant" && it.isComplete }.maxByOrNull { it.seq } ?: return false
    return last.id == messageId
}

data class SentenceSpan(val text: String, val start: Int, val end: Int)

/** Split Chinese/English prose into sentences with source offsets for TTS range highlighting. */
fun splitSentencesWithOffsets(text: String): List<SentenceSpan> {
    if (text.isBlank()) return emptyList()
    val spans = mutableListOf<SentenceSpan>()
    var start = 0
    var i = 0
    fun addSpan(from: Int, to: Int) {
        var s = from
        var e = to
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        if (e > s) spans += SentenceSpan(text.substring(s, e), s, e)
    }
    while (i < text.length) {
        val c = text[i]
        if (c in "。！？!?；;\n") {
            var end = i + 1
            while (end < text.length && text[end] in "”’」』）)]】\"'") end++
            addSpan(start, end)
            start = end
            i = end
        } else {
            i++
        }
    }
    if (start < text.length) addSpan(start, text.length)
    return spans
}

fun sentenceAtOffset(spans: List<SentenceSpan>, offset: Int): SentenceSpan? =
    spans.firstOrNull { offset in it.start until it.end } ?: spans.firstOrNull()
