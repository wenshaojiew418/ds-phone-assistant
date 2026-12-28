package com.deepseek.android.harness.harness

import com.deepseek.android.harness.data.HarnessStore
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.data.ToolTraceEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

const val DEFAULT_TOOL_TIMEOUT_MS: Long = 10_000L

sealed interface PipelineDecision {
    data class Executed(val trace: ToolTraceEntity, val resultJson: String) : PipelineDecision
    data class WaitingApproval(val trace: ToolTraceEntity) : PipelineDecision
    data class Rejected(val trace: ToolTraceEntity, val resultJson: String) : PipelineDecision
}

/**
 * Guarded tool pipeline (aligned with pre-execute ask / fail-closed / monotonic denial).
 * Arguments are frozen as strings; approval is never performed inside a tool body.
 * Only a persisted TraceState.APPROVED (written by explicit UI approval) permits execution.
 */
class ToolPipeline(
    private val registry: ToolRegistry,
    private val store: HarnessStore,
    /** Decides whether a call needs an interactive approval card; defaults to definition.requiresApproval. */
    private val policy: suspend (ToolDefinition, JSONObject, String) -> Boolean = { def, _, _ -> def.requiresApproval },
    /** Hard per-tool execution timeout so a hung tool always yields a structured tool error and releases the loop. */
    private val toolTimeoutMs: Long = DEFAULT_TOOL_TIMEOUT_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(
        call: ToolCallSpec,
        sessionId: String,
        turnId: String,
        existing: ToolTraceEntity? = null,
    ): PipelineDecision {
        val ts = now()
        if (existing?.state == TraceState.SUCCEEDED && existing.resultJson != null) {
            return PipelineDecision.Executed(existing, existing.resultJson)
        }
        if (existing?.state == TraceState.REJECTED) {
            val result = ToolErrors.rejection().toString()
            return PipelineDecision.Rejected(existing.copy(resultJson = result, updatedAt = ts), result)
        }
        if (existing?.state == TraceState.AWAITING_APPROVAL) {
            return PipelineDecision.WaitingApproval(existing)
        }
        if (existing?.state == TraceState.INTERRUPTED) {
            val result = ToolErrors.error("INTERRUPTED", "Tool call interrupted by process death").toString()
            return PipelineDecision.Executed(existing.copy(resultJson = result, updatedAt = ts), result)
        }

        val definition = registry.find(call.name)
        if (definition == null) {
            val trace = existing?.copy(
                state = TraceState.FAILED, approvalState = TraceState.ALLOWED_AUTO,
                errorCode = "UNKNOWN_TOOL", updatedAt = ts,
            ) ?: newTrace(call, sessionId, turnId, TraceState.FAILED, TraceState.ALLOWED_AUTO, "UNKNOWN_TOOL", ts)
            val result = ToolErrors.error("UNKNOWN_TOOL", "Unknown tool: ${call.name}").toString()
            store.upsertTrace(trace.copy(resultJson = result))
            return PipelineDecision.Executed(trace.copy(resultJson = result), result)
        }

        val args = runCatching { JSONObject(call.arguments.ifBlank { "{}" }) }.getOrNull()
        if (args == null) {
            val trace = newTrace(call, sessionId, turnId, definition, TraceState.FAILED, TraceState.ALLOWED_AUTO, "INVALID_ARGS", ts)
            val result = ToolErrors.error("INVALID_ARGS", "Arguments must be a JSON object").toString()
            store.upsertTrace(trace.copy(resultJson = result))
            return PipelineDecision.Executed(trace.copy(resultJson = result), result)
        }

        // Hard forbidden guard: system-critical packages, self-app destructive targets and root/system paths
        // can NEVER be executed even if an APPROVED trace is replayed or trust mode is on.
        val riskAssessment = ToolRiskClassifier.assessTool(call.name, definition.source, args)
        if (riskAssessment.level == ToolRiskLevel.FORBIDDEN) {
            val body = ToolErrors.error(
                "FORBIDDEN_TARGET",
                riskAssessment.reason + "（受系统安全策略硬性保护，审批也无法放行；请勿重试同一目标）",
            ).apply { put("riskLevel", "FORBIDDEN") }.toString()
            val base = existing ?: newTrace(call, sessionId, turnId, definition, TraceState.QUEUED, TraceState.ALLOWED_AUTO, "FORBIDDEN_TARGET", ts)
            val failed = base.copy(
                state = TraceState.FAILED, approvalState = TraceState.ALLOWED_AUTO,
                errorCode = "FORBIDDEN_TARGET", resultJson = body, updatedAt = now(),
            )
            store.upsertTrace(failed)
            return PipelineDecision.Executed(failed, body)
        }

        // Fail-closed: calls selected by the approval policy pause until the UI persists TraceState.APPROVED.
        val requireInteractive = policy(definition, args, sessionId)
        if (requireInteractive && existing?.state != TraceState.APPROVED) {
            val waiting = existing?.copy(
                state = TraceState.AWAITING_APPROVAL,
                approvalState = TraceState.AWAITING_APPROVAL,
                updatedAt = ts,
            ) ?: newTrace(call, sessionId, turnId, definition, TraceState.AWAITING_APPROVAL, TraceState.AWAITING_APPROVAL, null, ts)
            store.upsertTrace(waiting)
            return PipelineDecision.WaitingApproval(waiting)
        }

        val approvalDecision = if (requireInteractive) TraceState.APPROVED else TraceState.ALLOWED_AUTO
        val executing = (existing ?: newTrace(
            call, sessionId, turnId, definition, TraceState.QUEUED, approvalDecision, null, ts,
        )).copy(state = TraceState.EXECUTING, approvalState = approvalDecision, updatedAt = ts)
        store.upsertTrace(executing)

        val effectiveTimeoutMs = if (call.name == "shizuku_shell") {
            maxOf(toolTimeoutMs, args.optLong("timeoutMs", 12_000L).coerceIn(1_000L, 60_000L) + 4_000L).coerceAtMost(65_000L)
        } else toolTimeoutMs
        val exec: Pair<Boolean, Pair<JSONObject, String>> = try {
            val json = withTimeout(effectiveTimeoutMs) { definition.execute(args, call.id, sessionId) }
            Pair(true, Pair(json, json.optString("code").ifBlank { "OK" }))
        } catch (e: TimeoutCancellationException) {
            val body = ToolErrors.error(
                "TOOL_TIMEOUT",
                "工具执行超过 ${toolTimeoutMs / 1000} 秒未响应，已自动结束本次调用。请换用其他步骤或如实告知用户限制。",
            )
            Pair(false, Pair(body, "TOOL_TIMEOUT"))
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                val ts = now()
                store.upsertTrace(executing.copy(
                    state = TraceState.INTERRUPTED,
                    errorCode = "CANCELLED",
                    resultJson = ToolErrors.error("CANCELLED", "Tool call cancelled").toString(),
                    updatedAt = ts,
                ))
            }
            throw ce
        } catch (e: Exception) {
            val body = ToolErrors.error("TOOL_EXECUTION_FAILED", e.message ?: "execution failed")
            Pair(false, Pair(body, "TOOL_EXECUTION_FAILED"))
        }
        val result = exec.second.first
        val errorCode = if (exec.first) null else exec.second.second
        val finalTrace = executing.copy(
            state = if (exec.first) TraceState.SUCCEEDED else TraceState.FAILED,
            resultJson = result.toString(),
            errorCode = errorCode,
            updatedAt = now(),
        )
        store.upsertTrace(finalTrace)
        return PipelineDecision.Executed(finalTrace, result.toString())
    }

    private fun newTrace(
        call: ToolCallSpec,
        sessionId: String,
        turnId: String,
        state: String,
        approvalState: String,
        errorCode: String?,
        ts: Long,
    ): ToolTraceEntity = ToolTraceEntity(
        id = call.id,
        sessionId = sessionId,
        turnId = turnId,
        name = call.name,
        argsJson = call.arguments.ifBlank { "{}" },
        state = state,
        approvalState = approvalState,
        errorCode = errorCode,
        createdAt = ts,
        updatedAt = ts,
    )

    private fun newTrace(
        call: ToolCallSpec,
        sessionId: String,
        turnId: String,
        definition: ToolDefinition,
        state: String,
        approvalState: String,
        errorCode: String?,
        ts: Long,
    ): ToolTraceEntity = newTrace(call, sessionId, turnId, state, approvalState, errorCode, ts).copy(
        source = definition.source,
        targetLabel = definition.targetLabel,
        approvalSummary = definition.approvalSummary,
    )
}
