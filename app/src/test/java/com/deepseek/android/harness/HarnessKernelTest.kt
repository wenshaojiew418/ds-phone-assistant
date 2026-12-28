package com.deepseek.android.harness

import com.deepseek.android.harness.data.MessageStatus
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SessionStatus
import com.deepseek.android.harness.data.TodoStatus
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.data.ToolTraceEntity
import com.deepseek.android.harness.harness.ContextProjector
import com.deepseek.android.harness.harness.HarnessKernel
import com.deepseek.android.harness.harness.LlmException
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.buildToolRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HarnessKernelTest {
    private class F(val store: InMemoryHarnessStore, val llm: ScriptedLlmClient, val kernel: HarnessKernel)
    private class LlmStep(val result: Result<LlmReply>)

    private fun harness(vararg steps: LlmStep, limit: Int = 8): F {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", iterationLimit = limit))
        val llm = ScriptedLlmClient(steps.map { it.result })
        return F(store, llm, HarnessKernel(store, settings, llm, buildToolRegistry(store, now = { 10L })) { 10L })
    }

    private fun ok(content: String = "", vararg calls: ToolCallSpec) =
        LlmStep(Result.success(LlmReply(content, calls.toList())))

    @Test
    fun planCreatesTodosAndExecuteApprovesSideEffect() = runTest {
        val todoCall = ToolCallSpec("c1", "todo_write", "{\"todos\":[{\"title\":\"Write note\"}]}")
        val writeCall = ToolCallSpec("c2", "write_note", "{\"title\":\"A\",\"body\":\"B\"}")
        val f = harness(
            ok("", todoCall),
            ok("", writeCall),
            ok("done"),
        )
        f.kernel.setMode("PLAN")
        val afterSubmit = f.kernel.submit("write a note")
        assertTrue(afterSubmit.pendingApprovals.any { it.id == "c2" })
        assertEquals(SessionStatus.AWAITING_APPROVAL, afterSubmit.snapshot.session.status)
        assertEquals(1, f.store.todos.size)
        assertEquals(TodoStatus.PENDING, f.store.todos[0].status)
        assertEquals(0, f.store.notes.size)

        f.kernel.setMode("EXECUTE")
        val done = f.kernel.approve("c2")
        assertEquals(SessionStatus.DONE, done.snapshot.session.status)
        assertEquals(1, f.store.notes.size)
        assertEquals(TodoStatus.DONE, f.store.todos[0].status)
        assertEquals("c2", f.store.todos[0].linkedToolCallId)
        assertEquals(3, f.llm.calls)
    }

    @Test
    fun rejectionIsFedBackAndLoopContinues() = runTest {
        val f = harness(
            ok("", ToolCallSpec("c1", "write_note", "{\"title\":\"A\",\"body\":\"B\"}")),
            ok("I will summarize instead"),
        )
        f.kernel.submit("write")
        val afterReject = f.kernel.reject("c1")
        assertEquals(SessionStatus.DONE, afterReject.snapshot.session.status)
        assertEquals(0, f.store.notes.size)
        assertTrue(afterReject.snapshot.messages.any { it.role == "tool" && it.content.contains("APPROVAL_REJECTED") })
        assertEquals("I will summarize instead", afterReject.snapshot.messages.last().content)
        assertEquals(2, f.llm.calls)
    }

    @Test
    fun iterationLimitIsHardStop() = runTest {
        val f = harness(
            ok("", ToolCallSpec("c1", "read_notes", "{}")),
            ok("", ToolCallSpec("c2", "read_notes", "{}")),
            ok("", ToolCallSpec("c3", "read_notes", "{}")),
            ok("", ToolCallSpec("c4", "read_notes", "{}")),
            limit = 3,
        )
        val state = f.kernel.submit("loop")
        assertEquals(SessionStatus.DONE, state.snapshot.session.status)
        assertEquals(3, f.llm.calls)
        assertEquals(3, state.snapshot.session.iterationCount)
    }

    @Test
    fun processDeathRecoveryWritesInterruptedClosersAndKeepsApprovalPending() = runTest {
        val f = harness(ok("resumed"))
        val snap = f.store.createSession(RuntimeSettings(), 1L)
        val call = ToolCallSpec("c1", "write_note", "{\"title\":\"A\",\"body\":\"B\"}")
        f.store.appendMessage(com.deepseek.android.harness.data.MessageEntity(
            "m1", snap.session.id, snap.turn.id, 0, "user", "task", null, null, true, MessageStatus.COMPLETE, 1L,
        ))
        f.store.appendMessage(com.deepseek.android.harness.data.MessageEntity(
            "m2", snap.session.id, snap.turn.id, 0, "assistant", "",
            ContextProjector.encodeToolCalls(listOf(call)), null, true, MessageStatus.COMPLETE, 1L,
        ))
        f.store.upsertTrace(ToolTraceEntity(
            "c1", snap.session.id, snap.turn.id, call.name, call.arguments,
            TraceState.EXECUTING, TraceState.AWAITING_APPROVAL, null, null, "LOCAL", null, null, 1L, 1L,
        ))
        f.store.saveSession(snap.session.copy(status = SessionStatus.RUNNING))
        val recovered = f.kernel.start()
        assertEquals(SessionStatus.PAUSED, recovered.snapshot.session.status)
        assertEquals(TraceState.INTERRUPTED, f.store.traces["c1"]?.state)
        assertTrue(recovered.snapshot.messages.any { it.role == "tool" && it.content.contains("INTERRUPTED") })
        assertEquals(0, f.llm.calls)
        val continued = f.kernel.resume()
        assertEquals(SessionStatus.DONE, continued.snapshot.session.status)
        assertEquals("resumed", continued.snapshot.messages.last().content)

        // Second crash scenario: pending approval must never auto-resume.
        val f2 = harness(ok("must not be called"))
        val snap2 = f2.store.createSession(RuntimeSettings(), 1L)
        f2.store.upsertTrace(ToolTraceEntity(
            "c9", snap2.session.id, snap2.turn.id, "write_note", "{}",
            TraceState.AWAITING_APPROVAL, TraceState.AWAITING_APPROVAL, null, null, "LOCAL", null, null, 1L, 1L,
        ))
        f2.store.saveSession(snap2.session.copy(status = SessionStatus.RUNNING))
        val approvalResume = f2.kernel.start()
        assertEquals(SessionStatus.AWAITING_APPROVAL, approvalResume.snapshot.session.status)
        assertEquals(0, f2.llm.calls)
        assertEquals(TraceState.AWAITING_APPROVAL, f2.store.traces["c9"]?.state)
    }

    @Test
    fun stoppedPartialIsExcludedAndRegenerateResetsTurnOnly() = runTest {
        val f = harness(
            ok("", ToolCallSpec("c1", "write_note", "{\"title\":\"A\",\"body\":\"B\"}")),
            ok("finished"),
            ok("regenerated"),
        )
        f.kernel.submit("task")
        f.kernel.approve("c1")
        val before = f.kernel.currentState()
        assertEquals(2, before.snapshot.session.iterationCount)
        assertEquals(2, before.snapshot.turn.iterationCount)

        val partial = f.store.appendMessage(com.deepseek.android.harness.data.MessageEntity(
            "partial", before.snapshot.session.id, before.snapshot.turn.id, 0,
            "assistant", "half", null, null, false, MessageStatus.STREAMING, 10L,
        ))
        assertFalse(ContextProjector.deriveMessages(f.store.loadSnapshot(before.snapshot.session.id)!!)
            .any { it.content == "half" })

        val confirm = f.kernel.regenerate(acknowledgeSideEffects = false)
        assertTrue(confirm.confirmRegenerateSideEffects)
        assertEquals(2, f.llm.calls)

        val regenerated = f.kernel.regenerate(acknowledgeSideEffects = true)
        assertEquals(3, f.llm.calls)
        assertEquals(3, regenerated.snapshot.session.iterationCount)
        assertEquals(1, regenerated.snapshot.turn.iterationCount)
        assertEquals("regenerated", regenerated.snapshot.messages.last().content)
        assertTrue(f.store.traces.values.any { it.state == TraceState.SUPERSEDED })
        assertNotNull(f.store.turns[before.snapshot.turn.id])
    }

    @Test
    fun networkErrorIsRetryable() = runTest {
        val f = harness(
            LlmStep(Result.failure(LlmException("NETWORK_ERROR", "offline"))),
            ok("recovered"),
        )
        val failed = f.kernel.submit("task")
        assertEquals(SessionStatus.ERROR, failed.snapshot.session.status)
        assertTrue(failed.lastError!!.contains("NETWORK_ERROR"))
        val retried = f.kernel.retry()
        assertEquals(SessionStatus.DONE, retried.snapshot.session.status)
        assertEquals("recovered", retried.snapshot.messages.last().content)
    }
}
