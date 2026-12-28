package com.deepseek.android.harness

import com.deepseek.android.harness.harness.LlmException
import com.deepseek.android.harness.llm.SseParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SseParserTest {
    @Test
    fun assemblesSplitContentAndToolCallArguments() {
        val parser = SseParser()
        parser.feed("data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\n")
        parser.feed("data: {\"choices\":[{\"delta\":{\"content\":\"lo\"}}]}\n\n")
        parser.feed("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"write_\",\"arguments\":\"{\\\"title\\\":\"}}]}}]}\n\n")
        parser.feed("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"name\":\"note\",\"arguments\":\"\\\"A\\\"}\"}}]}}]}\n\n")
        assertTrue(parser.feed("data: [DONE]\n\n"))
        val reply = parser.finish()
        assertEquals("Hello", reply.content)
        assertEquals(1, reply.toolCalls.size)
        assertEquals("call_1", reply.toolCalls[0].id)
        assertEquals("write_note", reply.toolCalls[0].name)
        assertEquals("{\"title\":\"A\"}", reply.toolCalls[0].arguments)
    }

    @Test
    fun ignoresTornTailWithoutCrashing() {
        val parser = SseParser()
        parser.feed("data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n")
        parser.feed("data: {\"choices\":[{\"delta\":{\"content\":\"trunc")
        val reply = parser.finish()
        assertEquals("Hi", reply.content)
    }

    @Test(expected = LlmException::class)
    fun raisesStreamError() {
        SseParser().feed("data: {\"error\":{\"message\":\"rate limited\"}}\n")
    }
}
