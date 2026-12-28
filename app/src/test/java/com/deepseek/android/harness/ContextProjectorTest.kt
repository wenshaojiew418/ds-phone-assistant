package com.deepseek.android.harness

import com.deepseek.android.harness.data.HarnessSnapshot
import com.deepseek.android.harness.data.MessageEntity
import com.deepseek.android.harness.data.MessageStatus
import com.deepseek.android.harness.data.SessionEntity
import com.deepseek.android.harness.data.TurnEntity
import com.deepseek.android.harness.harness.ContextProjector
import com.deepseek.android.harness.harness.ToolCallSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextProjectorTest {
    private fun snapshot(messages: List<MessageEntity>) = HarnessSnapshot(
        session = SessionEntity(id = "s1"),
        turn = TurnEntity(id = "t1", sessionId = "s1", turnIndex = 0),
        messages = messages,
        traces = emptyList(),
        todos = emptyList(),
    )

    private fun msg(
        id: String, seq: Long, role: String, content: String,
        isComplete: Boolean = true,
        status: String = MessageStatus.COMPLETE,
        toolCallsJson: String? = null,
        toolCallId: String? = null,
    ) = MessageEntity(id, "s1", "t1", seq, role, content, toolCallsJson, toolCallId, isComplete, status, 0L)

    @Test
    fun filtersPartialAndSupersededMessages() {
        val snap = snapshot(listOf(
            msg("u", 1, "user", "task"),
            msg("p", 2, "assistant", "half", isComplete = false, status = MessageStatus.STREAMING),
            msg("old", 3, "assistant", "discarded", status = MessageStatus.SUPERSEDED),
            msg("a", 4, "assistant", "final"),
        ))
        val projected = ContextProjector.deriveMessages(snap)
        assertEquals(listOf("user", "assistant"), projected.map { it.role })
        assertEquals("final", projected[1].content)
    }

    @Test
    fun padsMissingToolResultAfterInterruption() {
        val calls = ContextProjector.encodeToolCalls(listOf(ToolCallSpec("c1", "read_notes", "{}")))!!
        val snap = snapshot(listOf(
            msg("u", 1, "user", "task"),
            msg("a", 2, "assistant", "", toolCallsJson = calls),
        ))
        val projected = ContextProjector.deriveMessages(snap)
        assertEquals(listOf("user", "assistant", "tool"), projected.map { it.role })
        assertEquals("c1", projected[2].toolCallId)
        assertTrue(projected[2].content!!.contains("INTERRUPTED"))
    }

    @Test
    fun toolCallRoundTripAndSystemPromptContainTodo() {
        val calls = listOf(ToolCallSpec("c2", "write_note", "{\"title\":\"A\"}"))
        val encoded = ContextProjector.encodeToolCalls(calls)!!
        assertEquals(calls, ContextProjector.parseToolCalls(encoded))
        assertFalse(ContextProjector.systemPrompt("PLAN", emptyList(), 8).contains("EXECUTE:"))
    }
}
