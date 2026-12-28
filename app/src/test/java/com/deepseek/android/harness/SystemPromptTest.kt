package com.deepseek.android.harness

import com.deepseek.android.harness.data.DEFAULT_SYSTEM_PROMPT
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.harness.ContextProjector
import com.deepseek.android.harness.harness.HarnessKernel
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.buildToolRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemPromptTest {
    private class Fixture(
        val settings: FakeSettingsRepository,
        val llm: ScriptedLlmClient,
        val kernel: HarnessKernel,
    )

    private fun harness(vararg replies: String, core: String = DEFAULT_SYSTEM_PROMPT): Fixture {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", systemPrompt = core))
        val llm = ScriptedLlmClient(replies.map { Result.success(LlmReply(it, emptyList())) })
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store, now = { 10L })) { 10L }
        return Fixture(settings, llm, kernel)
    }

    @Test
    fun firstRequestMessageIsSystemAndContainsEffectivePrompt() = runTest {
        val f = harness("收到")
        f.kernel.submit("你好")

        assertEquals(1, f.llm.calls)
        val sent = f.llm.sentMessages.single()
        assertEquals("system", sent.first().role)
        assertEquals(1, sent.count { it.role == "system" })
        assertTrue(sent.first().content!!.contains(DEFAULT_SYSTEM_PROMPT))
        assertTrue(sent.first().content!!.contains("Maximum 8 model iterations per turn."))
        assertEquals("user", sent[1].role)
        assertEquals("你好", sent[1].content)
    }

    @Test
    fun editedPromptTakesEffectOnNextRound() = runTest {
        val edited = "# 自定义核心\n只回答一句话。"
        val f = harness("第一轮", "第二轮", core = DEFAULT_SYSTEM_PROMPT)
        f.kernel.submit("第一轮提问")

        f.settings.saveSystemPrompt(edited)
        f.kernel.submit("第二轮提问")

        assertEquals(2, f.llm.calls)
        val second = f.llm.sentMessages[1]
        assertEquals("system", second.first().role)
        assertEquals(1, second.count { it.role == "system" })
        assertTrue(second.first().content!!.startsWith(edited))
        assertFalse(second.first().content!!.contains("# 最高规则"))
        assertTrue(second.first().content!!.contains("Maximum 8 model iterations per turn."))
        assertEquals("user", second.last().role)
        assertEquals("第二轮提问", second.last().content)
    }

    @Test
    fun restoreDefaultRevertsPrompt() = runTest {
        val f = harness("第一轮", "第二轮", "第三轮", core = DEFAULT_SYSTEM_PROMPT)
        f.settings.saveSystemPrompt("临时核心")
        f.kernel.submit("一")
        f.settings.saveSystemPrompt(DEFAULT_SYSTEM_PROMPT)
        f.kernel.submit("二")

        val final = f.llm.sentMessages.last()
        assertEquals("system", final.first().role)
        assertTrue(final.first().content!!.startsWith(DEFAULT_SYSTEM_PROMPT))
        assertFalse(final.first().content!!.contains("临时核心"))
    }

    @Test
    fun rulesSegmentNeverOverridesUserCore() {
        val core = "# 我的核心\n保持极简。"
        val plan = ContextProjector.composeSystemPrompt(core, "PLAN", emptyList(), 8)
        val execute = ContextProjector.composeSystemPrompt(core, "EXECUTE", emptyList(), 8)
        assertTrue(plan.startsWith(core))
        assertTrue(execute.startsWith(core))
        assertTrue(plan.contains("Mode PLAN:"))
        assertTrue(execute.contains("write_note requires explicit user approval"))
        assertTrue(execute.contains("Every remote or phone action requires explicit approval"))
    }
}
