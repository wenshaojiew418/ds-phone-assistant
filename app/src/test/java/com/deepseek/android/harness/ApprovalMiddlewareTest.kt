package com.deepseek.android.harness

import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.data.TodoEntity
import com.deepseek.android.harness.data.TodoStatus
import com.deepseek.android.harness.harness.PipelineDecision
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolPipeline
import com.deepseek.android.harness.harness.TODO_LIMIT
import com.deepseek.android.harness.harness.buildToolRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApprovalMiddlewareTest {
    private fun env() = InMemoryHarnessStore().let { store ->
        val snap = kotlinx.coroutines.runBlocking { store.createSession(RuntimeSettings(), 1L) }
        Triple(store, ToolPipeline(buildToolRegistry(store, now = { 2L }), store) { 2L }, snap)
    }

    @Test
    fun sideEffectPausesUntilExplicitApprovalAndIsIdempotent() = runTest {
        val (store, pipeline, snap) = env()
        val call = ToolCallSpec("c1", "write_note", "{\"title\":\"A\",\"body\":\"B\"}")
        val first = pipeline.run(call, snap.session.id, snap.turn.id)
        assertTrue(first is PipelineDecision.WaitingApproval)
        assertEquals(0, store.notes.size)
        assertEquals(TraceState.AWAITING_APPROVAL, store.traces["c1"]?.state)

        val executed = pipeline.run(call, snap.session.id, snap.turn.id, store.traces["c1"]!!.copy(state = TraceState.APPROVED))
        assertTrue(executed is PipelineDecision.Executed)
        assertEquals(1, store.notes.size)

        // Crash-resume replay with same toolCallId must not create a duplicate note.
        pipeline.run(call, snap.session.id, snap.turn.id, store.traces["c1"])
        assertEquals(1, store.notes.size)
    }

    @Test
    fun rejectionReturnsStructuredDenialAndDoesNotExecute() = runTest {
        val (store, pipeline, snap) = env()
        val call = ToolCallSpec("c2", "write_note", "{\"title\":\"A\",\"body\":\"B\"}")
        pipeline.run(call, snap.session.id, snap.turn.id)
        val rejected = pipeline.run(call, snap.session.id, snap.turn.id, store.traces["c2"]!!.copy(state = TraceState.REJECTED))
        assertTrue(rejected is PipelineDecision.Rejected)
        assertTrue((rejected as PipelineDecision.Rejected).resultJson.contains("APPROVAL_REJECTED"))
        assertEquals(0, store.notes.size)
    }

    @Test
    fun todoWriteIsAutoAllowedAndEnforcesLimit() = runTest {
        val (store, pipeline, snap) = env()
        val sid = snap.session.id
        store.upsertTodos((0 until TODO_LIMIT).map {
            TodoEntity("t$it", sid, it, "step $it", TodoStatus.PENDING, null, 0L)
        })
        val call = ToolCallSpec("c3", "todo_write", "{\"todos\":[{\"title\":\"overflow\"}]}")
        val decision = pipeline.run(call, sid, snap.turn.id)
        assertTrue(decision is PipelineDecision.Executed)
        assertTrue((decision as PipelineDecision.Executed).resultJson.contains("TODO_LIMIT_EXCEEDED"))
        assertEquals(TODO_LIMIT, store.countTodos(sid))
        assertEquals(TraceState.ALLOWED_AUTO, store.traces["c3"]?.approvalState)
        assertEquals(TraceState.SUCCEEDED, store.traces["c3"]?.state)
    }
}
