package com.deepseek.android.harness

import com.deepseek.android.harness.data.MessageEntity
import com.deepseek.android.harness.data.MessageStatus
import com.deepseek.android.harness.ui.ChatAction
import com.deepseek.android.harness.ui.actionsForMessage
import com.deepseek.android.harness.ui.editResendText
import com.deepseek.android.harness.ui.isLastAssistantMessage
import com.deepseek.android.harness.ui.sentenceAtOffset
import com.deepseek.android.harness.ui.splitSentencesWithOffsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TASK 26: long-press menu rules, last-assistant-only regenerate, and TTS sentence ranges. */
class MessageActionTest {
    private fun msg(id: String, role: String, seq: Long, complete: Boolean = true, content: String = "text") = MessageEntity(
        id = id,
        sessionId = "s",
        turnId = "t",
        seq = seq,
        role = role,
        content = content,
        isComplete = complete,
        status = if (complete) MessageStatus.COMPLETE else MessageStatus.STREAMING,
    )

    @Test
    fun assistantMenuOnlyOffersRegenerateForLastAssistantMessage() {
        val historical = actionsForMessage(role = "assistant", isLastAssistant = false, speaking = false)
        assertEquals(
            listOf(ChatAction.COPY, ChatAction.SPEAK, ChatAction.SHARE),
            historical.map { it.action },
        )
        assertFalse(historical.any { it.action == ChatAction.REGENERATE })

        val latest = actionsForMessage(role = "assistant", isLastAssistant = true, speaking = false)
        assertEquals(
            listOf(ChatAction.COPY, ChatAction.SPEAK, ChatAction.REGENERATE, ChatAction.SHARE),
            latest.map { it.action },
        )
        assertEquals("重新生成", latest.first { it.action == ChatAction.REGENERATE }.label)
    }

    @Test
    fun speakingAssistantShowsStopReadingInsteadOfSpeak() {
        val speaking = actionsForMessage(role = "assistant", isLastAssistant = true, speaking = true)
        assertTrue(speaking.any { it.action == ChatAction.STOP_SPEAK && it.label == "停止朗读" })
        assertFalse(speaking.any { it.action == ChatAction.SPEAK })
    }

    @Test
    fun userMenuOnlyHasCopyAndEditResend() {
        val user = actionsForMessage(role = "user", isLastAssistant = true, speaking = false)
        assertEquals(listOf(ChatAction.COPY, ChatAction.EDIT_RESEND), user.map { it.action })
        assertEquals(listOf("复制", "编辑重发"), user.map { it.label })
        assertFalse(user.any { it.action == ChatAction.REGENERATE || it.action == ChatAction.SHARE })
    }

    @Test
    fun onlyNewestCompletedAssistantMessageIsEligibleForRegenerate() {
        val messages = listOf(
            msg("u1", "user", 1),
            msg("a1", "assistant", 2),
            msg("tool1", "tool", 3),
            msg("u2", "user", 4),
            msg("a2", "assistant", 5),
            msg("partial", "assistant", 6, complete = false),
        )
        assertTrue(isLastAssistantMessage(messages, "a2"))
        assertFalse(isLastAssistantMessage(messages, "a1"))
        assertFalse(isLastAssistantMessage(messages, "partial"))
        assertFalse(isLastAssistantMessage(messages, "u2"))
    }

    @Test
    fun editResendUsesUserTextOrPrecedingUserPromptForAssistant() {
        val messages = listOf(
            msg("u1", "user", 1, content = "第一个问题"),
            msg("a1", "assistant", 2, content = "回答一"),
            msg("u2", "user", 3, content = "第二个问题"),
            msg("a2", "assistant", 4, content = "回答二"),
        )
        assertEquals("第二个问题", editResendText(messages, "u2"))
        assertEquals("第二个问题", editResendText(messages, "a2"))
        assertEquals("第一个问题", editResendText(messages, "a1"))
    }

    @Test
    fun ttsSentenceSplittingKeepsOffsetsForHighlighting() {
        val text = "第一句很短。第二句有**重点**！\n第三句？"
        val spans = splitSentencesWithOffsets(text)
        assertEquals(3, spans.size)
        assertEquals("第一句很短。", spans[0].text)
        assertEquals("第二句有**重点**！", spans[1].text)
        assertEquals("第三句？", spans[2].text)
        assertEquals("第一句很短。", text.substring(spans[0].start, spans[0].end))
        assertEquals("第二句有**重点**！", text.substring(spans[1].start, spans[1].end))
        // TTS onRangeStart offset inside sentence 2 must map to sentence 2.
        val offsetInSecond = spans[1].start + 2
        assertEquals(spans[1], sentenceAtOffset(spans, offsetInSecond))
        assertEquals(spans[2], sentenceAtOffset(spans, spans[2].start))
        assertTrue(splitSentencesWithOffsets("   ").isEmpty())
    }
}
