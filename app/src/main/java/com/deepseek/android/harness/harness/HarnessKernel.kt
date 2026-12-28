package com.deepseek.android.harness.harness

import com.deepseek.android.harness.data.AttachmentEntity
import com.deepseek.android.harness.data.HarnessSnapshot
import com.deepseek.android.harness.data.HarnessStore
import com.deepseek.android.harness.data.MessageEntity
import com.deepseek.android.harness.data.MessageStatus
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SessionEntity
import com.deepseek.android.harness.data.SessionStatus
import com.deepseek.android.harness.data.SessionSummary
import com.deepseek.android.harness.data.SettingsRepository
import com.deepseek.android.harness.data.TodoStatus
import com.deepseek.android.harness.data.TodoEntity
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.data.TurnEntity
import com.deepseek.android.harness.data.TurnStatus
import com.deepseek.android.harness.data.ToolTraceEntity
import com.deepseek.android.harness.phone.PendingPhoneApproval
import com.deepseek.android.harness.phone.PhoneRuntimeCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class KernelState(
    val snapshot: HarnessSnapshot,
    val settings: RuntimeSettings,
    val lastError: String? = null,
    val pendingApprovals: List<ToolTraceEntity> = emptyList(),
    val confirmRegenerateSideEffects: Boolean = false,
    /** True while the global phone-action circuit breaker (or this session's) is latched. */
    val riskPaused: Boolean = false,
    val riskReason: String? = null,
    /** True only while a live coroutine driver is actually running for this process. */
    val driverRunning: Boolean = false,
)

/** Single-writer durable driver. All durable facts go through HarnessStore; cleanup never runs in a cancelled context. */
class HarnessKernel(
    private val store: HarnessStore,
    private val settingsRepo: SettingsRepository,
    private val llm: LlmClient,
    private val tools: ToolRegistry,
    private val phoneRuntime: PhoneRuntimeCoordinator? = null,
    private val toolTimeoutMs: Long = DEFAULT_TOOL_TIMEOUT_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val pipeline = ToolPipeline(tools, store, policy = { def, args, _ ->
        ApprovalPolicy.requiresInteractiveApproval(
            mode = settingsRepo.load().approvalMode,
            requiresApproval = def.requiresApproval,
            source = def.source,
            name = def.name,
            args = args,
        )
    }, toolTimeoutMs = toolTimeoutMs, now = now)

    @Volatile private var lastError: String? = null
    @Volatile private var confirmRegenerate = false
    /** Monotonic generation of the newest turn-driving request; stale drivers must never touch current UI/DB status. */
    private val driverGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    /** Generation of the currently executing drive() coroutine, or 0 when idle. */
    private val activeDriverGen = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var explicitStopGen: Long = -1L

    /** Invoked before EVERY model request so tool registry is rebuilt from live Accessibility binding. */
    var beforeLlmRequest: (suspend (sessionId: String) -> Unit)? = null
    /** Invoked before EACH user submit turn is prepared so live binding/tools refresh before state assembly. */
    var beforeUserSubmit: (suspend (sessionId: String) -> Unit)? = null
    /** Invoked immediately once the user message + fresh RUNNING turn are committed (for zero-lag UI echo). */
    var onUserTurnCommitted: ((KernelState) -> Unit)? = null
    /** Dynamic prompt segment describing live phone tools actually exposed for this request. */
    var systemPromptSuffixProvider: (suspend (sessionId: String) -> String)? = null
    @Volatile var lastSubmittedUserText: String = ""
        private set

    private val UNEXECUTED_TRACE_STATES = setOf(
        TraceState.AWAITING_APPROVAL,
        TraceState.QUEUED,
        TraceState.EXECUTING,
        TraceState.ALLOWED_AUTO,
        TraceState.APPROVED,
    )

    private val PHONE_TOOL_NAMES = setOf("open_app", "read_screen", "tap_node", "input_text", "global_action")

    private fun isPhoneTrace(trace: ToolTraceEntity): Boolean =
        trace.source == "PHONE_ACTION" || trace.name in PHONE_TOOL_NAMES

    suspend fun currentState(): KernelState {
        val settings = settingsRepo.load()
        val sessionId = store.latestSessionId()
        val snapshot = sessionId?.let { store.loadSnapshot(it) }
            ?: store.createSession(settings, now())
        val globalRisk = store.getGlobalRisk()?.takeIf { it.riskPaused }
        val sessionRisk = snapshot.session.id.let { store.getPhoneActionState(it) }?.takeIf { it.riskPaused }
        val persistedError = if (snapshot.session.status == SessionStatus.ERROR || snapshot.session.status == SessionStatus.PAUSED) {
            runCatching { settingsRepo.loadSessionError(snapshot.session.id) }.getOrNull()
        } else null
        return KernelState(
            snapshot = snapshot,
            settings = settings,
            lastError = lastError ?: persistedError ?: if (snapshot.session.status == SessionStatus.ERROR) {
                "KERNEL_ERROR: 上一轮执行未完成，可点击下方重试"
            } else null,
            pendingApprovals = snapshot.traces.filter {
                it.state == TraceState.AWAITING_APPROVAL && it.turnId == snapshot.turn.id
            },
            confirmRegenerateSideEffects = confirmRegenerate,
            riskPaused = globalRisk != null || sessionRisk != null,
            riskReason = globalRisk?.riskReason ?: sessionRisk?.riskReason,
            driverRunning = activeDriverGen.get() != 0L,
        )
    }

    /** Foreground start / process-death recovery: repair state, never auto-spend API calls. */
    suspend fun start(): KernelState {
        confirmRegenerate = false
        val snap = currentState().snapshot
        val reconciled = reconcile(snap)
        if (reconciled.session.status == SessionStatus.ERROR) {
            lastError = lastError ?: settingsRepo.loadSessionError(snap.session.id)
        } else if (reconciled.session.status != SessionStatus.ERROR) {
            lastError = null
        }
        syncRuntime(currentState())
        return currentState()
    }

    /** User explicitly continues a paused session from durable state. */
    suspend fun resume(): KernelState {
        val snap = currentState().snapshot
        driverGeneration.incrementAndGet()
        // A turn paused at its iteration budget must still make progress when user explicitly resumes.
        if (snap.turn.iterationCount >= snap.session.iterationLimit) {
            store.saveTurn(snap.turn.copy(iterationCount = 0, updatedAt = now()))
        }
        lastError = null
        settingsRepo.saveSessionError(snap.session.id, null)
        store.saveSession(snap.session.copy(status = SessionStatus.RUNNING, updatedAt = freshTimestamp()))
        store.saveTurn(snap.turn.copy(status = TurnStatus.RUNNING, iterationCount = 0, updatedAt = now()))
        return drive(reload(snap.session.id))
    }

    suspend fun sessions(query: String = ""): List<SessionSummary> {
        val q = query.trim()
        val snippets = if (q.isEmpty()) emptyMap() else store.searchSessionSnippets(q)
        return store.listSessions().mapNotNull { s ->
            val derived = s.title?.takeIf { it.isNotBlank() && it != "新对话" }
                ?: store.firstUserMessage(s.id)?.let(::deriveTitle)
                ?: "新对话"
            val snippet = snippets[s.id]?.let { snippetAround(it, q) }
            val titleMatch = q.isNotEmpty() && (derived.contains(q, ignoreCase = true) ||
                (s.title?.contains(q, ignoreCase = true) == true))
            if (q.isNotEmpty() && !titleMatch && snippet == null) return@mapNotNull null
            SessionSummary(s.id, derived, s.status, s.mode, s.updatedAt, snippet)
        }
    }

    private fun snippetAround(text: String, query: String): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        val idx = clean.indexOf(query, ignoreCase = true).coerceAtLeast(0)
        val start = (idx - 18).coerceAtLeast(0)
        val end = (idx + query.length + 42).coerceAtMost(clean.length)
        return (if (start > 0) "…" else "") + clean.substring(start, end) + (if (end < clean.length) "…" else "")
    }

    suspend fun newSession(): KernelState {
        pauseCurrentIfRunning()
        lastError = null
        confirmRegenerate = false
        store.createSession(settingsRepo.load(), freshTimestamp())
        phoneRuntime?.onTaskEnded()
        return currentState()
    }

    suspend fun switchSession(sessionId: String): KernelState {
        val currentId = currentState().snapshot.session.id
        if (sessionId == currentId) return currentState()
        val target = store.loadSnapshot(sessionId) ?: return currentState()
        pauseCurrentIfRunning()
        lastError = null
        confirmRegenerate = false
        store.saveSession(target.session.copy(updatedAt = freshTimestamp()))
        val active = reload(sessionId)
        reconcile(active, forcePauseRunning = true)
        phoneRuntime?.onTaskEnded()
        return currentState()
    }

    suspend fun deleteSession(sessionId: String): KernelState {
        val currentId = currentState().snapshot.session.id
        if (sessionId == currentId) pauseCurrentIfRunning()
        store.deleteSession(sessionId)
        if (sessionId == currentId) {
            lastError = null
            confirmRegenerate = false
            store.createSession(settingsRepo.load(), freshTimestamp())
        }
        return currentState()
    }

    suspend fun clearAllSessions(): KernelState {
        pauseCurrentIfRunning()
        store.clearAllSessions()
        lastError = null
        confirmRegenerate = false
        store.createSession(settingsRepo.load(), freshTimestamp())
        phoneRuntime?.onTaskEnded()
        return currentState()
    }

    suspend fun renameSession(sessionId: String, title: String): KernelState {
        val clean = title.trim().replace(Regex("\\s+"), " ").take(40).ifBlank { "新对话" }
        store.renameSession(sessionId, clean)
        return currentState()
    }

    suspend fun clearRiskPause(): KernelState {
        store.clearPhoneRiskPauses()
        return currentState()
    }

    suspend fun pauseFromBackground(): KernelState = withContext(NonCancellable) {
        explicitStopGen = driverGeneration.get()
        llm.cancel()
        val snap = currentState().snapshot
        closeUnfinishedTodos(snap.session.id)
        if (snap.session.status == SessionStatus.RUNNING) {
            markStreamingPartialFailed(snap)
            closeUnfinishedTraces(snap, stateToClose = UNEXECUTED_TRACE_STATES)
            store.saveSession(snap.session.copy(status = SessionStatus.PAUSED, updatedAt = freshTimestamp()))
            store.saveTurn(snap.turn.copy(status = TurnStatus.PAUSED, updatedAt = now()))
        }
        phoneRuntime?.onTaskEnded()
        currentState()
    }

    private suspend fun pauseCurrentIfRunning() = withContext(NonCancellable) {
        driverGeneration.incrementAndGet()
        explicitStopGen = driverGeneration.get()
        llm.cancel()
        val snap = currentState().snapshot
        closeUnfinishedTodos(snap.session.id)
        if (snap.session.status == SessionStatus.RUNNING) {
            markStreamingPartialFailed(snap)
            closeUnfinishedTraces(snap, stateToClose = UNEXECUTED_TRACE_STATES)
            store.saveSession(snap.session.copy(status = SessionStatus.PAUSED, updatedAt = freshTimestamp()))
            store.saveTurn(snap.turn.copy(status = TurnStatus.PAUSED, updatedAt = now()))
        }
        phoneRuntime?.onTaskEnded()
    }

    private suspend fun freshTimestamp(): Long {
        val max = store.listSessions().maxOfOrNull { it.updatedAt }
        val ts = now()
        return if (max != null && ts <= max) max + 1 else ts
    }

    private fun deriveTitle(text: String): String {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return "新对话"
        return if (clean.length > 24) clean.take(24) + "…" else clean
    }

    /**
     * Every user message starts a fresh Turn (fresh iterationCount budget), after reconciling
     * any unclosed tools / stale approvals / paused or interrupted state from the previous turn.
     * User text is never silently dropped into a DONE or budget-exhausted turn.
     */
    suspend fun submit(text: String, attachmentIds: List<String> = emptyList()): KernelState {
        if (text.isBlank() && attachmentIds.isEmpty()) return currentState()
        val s0 = currentState().snapshot.session
        val pendingPreview = if (attachmentIds.isEmpty()) emptyList() else
            store.listAttachments(s0.id).filter { it.id in attachmentIds && it.messageId == null }
        if (text.isBlank() && pendingPreview.isEmpty()) return currentState()

        // 1) Invalidate stale driver BEFORE cancelling its HTTP socket so its catch/finally cannot write new status.
        val myGen = driverGeneration.incrementAndGet()
        lastSubmittedUserText = text.trim()
        llm.cancel()

        // 2) Live accessibility + tool assembly refresh before preparing turn (bounded so it can never deadlock submit).
        try {
            withTimeoutOrNull(3_000L) { beforeUserSubmit?.invoke(s0.id) }
        } catch (ce: CancellationException) {
            if (!kotlin.coroutines.coroutineContext.isActive) throw ce
        } catch (_: Exception) {
            // Tool refresh failure never blocks user submission; drive refreshes again before LLM.
        }

        val state = currentState()
        val s = state.snapshot.session
        val pending = if (attachmentIds.isEmpty()) emptyList() else
            store.listAttachments(s.id).filter { it.id in attachmentIds && it.messageId == null }

        // 3) Reconcile PAUSED / AWAITING_APPROVAL / unclosed traces / IN_PROGRESS todos (NonCancellable inside).
        reconcileForNewUserTurn(state.snapshot)

        val oldTurn = store.loadSnapshot(s.id)!!.turn
        val newTurn = TurnEntity(
            id = UUID.randomUUID().toString(),
            sessionId = s.id,
            turnIndex = oldTurn.turnIndex + 1,
            iterationCount = 0,
            status = TurnStatus.RUNNING,
            startedAt = now(),
            updatedAt = now(),
        )
        store.saveTurn(oldTurn.copy(status = if (oldTurn.status == TurnStatus.SUPERSEDED) oldTurn.status else TurnStatus.DONE, updatedAt = now()))
        store.saveTurn(newTurn)

        val messageId = UUID.randomUUID().toString()
        val displayText = text.trim().ifBlank { "请查看附件" }
        store.appendMessage(
            MessageEntity(
                id = messageId,
                sessionId = s.id,
                turnId = newTurn.id,
                seq = 0,
                role = "user",
                content = displayText,
                isComplete = true,
                status = MessageStatus.COMPLETE,
                createdAt = now(),
            ),
        )
        pending.forEach { store.updateAttachment(it.copy(messageId = messageId)) }
        val titleSource = text.trim().ifBlank { pending.firstOrNull()?.name.orEmpty() }
        val title = s.title?.takeIf { it.isNotBlank() && it != "新对话" } ?: deriveTitle(titleSource)
        store.saveSession(
            s.copy(
                status = SessionStatus.RUNNING,
                activeTurnId = newTurn.id,
                updatedAt = freshTimestamp(),
                title = title,
            ),
        )
        lastError = null
        confirmRegenerate = false
        settingsRepo.saveSessionError(s.id, null)
        val committed = currentState()
        runCatching { onUserTurnCommitted?.invoke(committed) }
        return drive(reload(s.id), expectedGen = myGen)
    }

    suspend fun setMode(mode: String): KernelState {
        val state = currentState()
        val normalized = if (mode == "EXECUTE") "EXECUTE" else "PLAN"
        store.saveSession(state.snapshot.session.copy(mode = normalized, updatedAt = now()))
        return currentState()
    }

    suspend fun approve(toolCallId: String): KernelState {
        val snap = currentState().snapshot
        val trace = snap.traces.firstOrNull { it.id == toolCallId } ?: return currentState()
        if (trace.state != TraceState.AWAITING_APPROVAL) return currentState()
        lastError = null
        settingsRepo.saveSessionError(snap.session.id, null)
        store.upsertTrace(trace.copy(state = TraceState.APPROVED, approvalState = TraceState.APPROVED, updatedAt = now()))
        store.saveSession(snap.session.copy(status = SessionStatus.RUNNING, updatedAt = freshTimestamp()))
        store.saveTurn(snap.turn.copy(status = TurnStatus.RUNNING, updatedAt = now()))
        return drive(reload(snap.session.id))
    }

    suspend fun reject(toolCallId: String): KernelState {
        val snap = currentState().snapshot
        val trace = snap.traces.firstOrNull { it.id == toolCallId } ?: return currentState()
        if (trace.state != TraceState.AWAITING_APPROVAL) return currentState()
        val result = ToolErrors.rejection().toString()
        store.upsertTrace(trace.copy(
            state = TraceState.REJECTED,
            approvalState = TraceState.REJECTED,
            resultJson = result,
            errorCode = "APPROVAL_REJECTED",
            updatedAt = now(),
        ))
        appendToolMessage(snap.session.id, snap.turn.id, toolCallId, result)
        lastError = null
        settingsRepo.saveSessionError(snap.session.id, null)
        val phoneRejected = isPhoneTrace(trace)
        if (phoneRejected) {
            // Reject during cross-App task: close overlay/FGS immediately and return to App with the record.
            phoneRuntime?.onPhoneActionRejected()
        }
        store.saveSession(snap.session.copy(status = SessionStatus.RUNNING, updatedAt = freshTimestamp()))
        store.saveTurn(snap.turn.copy(status = TurnStatus.RUNNING, updatedAt = now()))
        return drive(reload(snap.session.id), blockPhoneTools = phoneRejected)
    }

    suspend fun stop(): KernelState = withContext(NonCancellable) {
        val gen = driverGeneration.incrementAndGet()
        explicitStopGen = gen
        llm.cancel()
        val snap = currentState().snapshot
        markStreamingPartialFailed(snap)
        closeUnfinishedTraces(snap, stateToClose = UNEXECUTED_TRACE_STATES)
        closeUnfinishedTodos(snap.session.id)
        lastError = null
        settingsRepo.saveSessionError(snap.session.id, null)
        store.saveSession(snap.session.copy(status = SessionStatus.PAUSED, updatedAt = freshTimestamp()))
        store.saveTurn(snap.turn.copy(status = TurnStatus.PAUSED, updatedAt = now()))
        // Visible stop record so user never sees an unexplained idle chat after pressing Stop.
        store.appendMessage(
            MessageEntity(
                id = UUID.randomUUID().toString(),
                sessionId = snap.session.id,
                turnId = snap.turn.id,
                seq = 0,
                role = "assistant",
                content = "已停止本次任务，未继续执行剩余步骤。你可以直接发送新指令继续。",
                isComplete = true,
                status = MessageStatus.COMPLETE,
                createdAt = now(),
            ),
        )
        phoneRuntime?.onUserStop()
        currentState()
    }

    suspend fun pauseForBackground(): KernelState = stop()

    suspend fun retry(): KernelState {
        val snap = currentState().snapshot
        val retryable = snap.session.status == SessionStatus.ERROR ||
            (snap.session.status == SessionStatus.PAUSED && currentState().lastError != null)
        if (!retryable) return currentState()
        llm.cancel()
        lastError = null
        settingsRepo.saveSessionError(snap.session.id, null)
        markStreamingPartialFailed(snap)
        closeUnfinishedTraces(snap, stateToClose = UNEXECUTED_TRACE_STATES)
        closeUnfinishedTodos(snap.session.id)
        // Reset per-turn budget so retry never immediately hits the iteration limit without calling the model.
        store.saveTurn(snap.turn.copy(iterationCount = 0, status = TurnStatus.RUNNING, updatedAt = now()))
        store.saveSession(snap.session.copy(status = SessionStatus.RUNNING, updatedAt = freshTimestamp()))
        return drive(reload(snap.session.id))
    }

    suspend fun reportUnexpectedError(code: String, message: String?): KernelState = withContext(NonCancellable) {
        val text = "$code: ${message ?: "未知异常"}"
        val snap = reload(currentState().snapshot.session.id)
        markStreamingPartialFailed(snap)
        closeUnfinishedTraces(snap, stateToClose = UNEXECUTED_TRACE_STATES)
        closeUnfinishedTodos(snap.session.id)
        lastError = text
        settingsRepo.saveSessionError(snap.session.id, text)
        store.saveSession(snap.session.copy(status = SessionStatus.ERROR, updatedAt = freshTimestamp()))
        store.saveTurn(snap.turn.copy(status = TurnStatus.ERROR, updatedAt = now()))
        phoneRuntime?.onTaskEnded()
        currentState()
    }

    suspend fun regenerate(acknowledgeSideEffects: Boolean): KernelState {
        val snap = currentState().snapshot
        val s = snap.session
        val t = snap.turn
        val hasSideEffects = snap.traces.any {
            it.turnId == t.id && it.state == TraceState.SUCCEEDED && it.name !in setOf("read_notes", "todo_write")
        }
        if (hasSideEffects && !acknowledgeSideEffects) {
            confirmRegenerate = true
            return currentState()
        }
        confirmRegenerate = false
        lastError = null
        settingsRepo.saveSessionError(s.id, null)
        llm.cancel()
        val userText = snap.messages
            .filter { it.role == "user" && it.turnId == t.id && it.isComplete }
            .maxByOrNull { it.seq }?.content.orEmpty()
        val newTurn = TurnEntity(
            id = UUID.randomUUID().toString(),
            sessionId = s.id,
            turnIndex = t.turnIndex + 1,
            iterationCount = 0,
            status = TurnStatus.RUNNING,
            startedAt = now(),
            updatedAt = now(),
        )
        store.supersedeTurn(s.id, t.id, newTurn)
        store.saveSession(s.copy(status = SessionStatus.RUNNING, activeTurnId = newTurn.id, updatedAt = freshTimestamp()))
        if (userText.isNotBlank()) {
            store.appendMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = s.id,
                    turnId = newTurn.id,
                    seq = 0,
                    role = "user",
                    content = userText,
                    isComplete = true,
                    status = MessageStatus.COMPLETE,
                    createdAt = now(),
                ),
            )
        }
        return drive(reload(s.id))
    }

    suspend fun cancelRegenerateConfirmation(): KernelState {
        confirmRegenerate = false
        return currentState()
    }

    suspend fun reconcile(snapshot: HarnessSnapshot, forcePauseRunning: Boolean = true): HarnessSnapshot {
        val s = snapshot.session
        val t = snapshot.turn
        var changed = false

        snapshot.traces.forEach { trace ->
            if (trace.state in setOf(TraceState.QUEUED, TraceState.EXECUTING, TraceState.ALLOWED_AUTO)) {
                store.upsertTrace(trace.copy(
                    state = TraceState.INTERRUPTED,
                    errorCode = "INTERRUPTED",
                    updatedAt = now(),
                ))
                changed = true
            }
        }
        // Guarantee persisted tool result messages for interrupted traces without duplicating existing ones.
        val updated = reload(s.id)
        val toolResultIds = updated.messages.filter { it.role == "tool" }.mapNotNull { it.toolCallId }.toSet()
        updated.traces.filter { it.state == TraceState.INTERRUPTED && it.id !in toolResultIds }.forEach { tr ->
            appendToolMessage(
                s.id, tr.turnId, tr.id,
                tr.resultJson ?: ToolErrors.error("INTERRUPTED", "工具调用已中断，未产生执行结果").toString(),
            )
            changed = true
        }

        val fresh = reload(s.id)
        val waiting = fresh.traces.any { it.state == TraceState.AWAITING_APPROVAL && it.turnId == fresh.turn.id }
        val running = forcePauseRunning && fresh.session.status == SessionStatus.RUNNING
        if (waiting && fresh.session.status != SessionStatus.AWAITING_APPROVAL) {
            store.saveSession(fresh.session.copy(status = SessionStatus.AWAITING_APPROVAL, updatedAt = freshTimestamp()))
            store.saveTurn(fresh.turn.copy(status = TurnStatus.AWAITING_APPROVAL, updatedAt = now()))
            changed = true
        } else if (!waiting && running) {
            closeUnfinishedTodos(s.id)
            store.saveSession(fresh.session.copy(status = SessionStatus.PAUSED, updatedAt = freshTimestamp()))
            store.saveTurn(fresh.turn.copy(status = TurnStatus.PAUSED, updatedAt = now()))
            changed = true
        }
        return if (changed) reload(s.id) else snapshot
    }

    /** Close stale pending/unexecuted tools and stale IN_PROGRESS todos before a brand-new user turn. */
    private suspend fun reconcileForNewUserTurn(snapshot: HarnessSnapshot) = withContext(NonCancellable) {
        markStreamingPartialFailed(snapshot)
        closeUnfinishedTodos(snapshot.session.id)
        val supersedeStates = UNEXECUTED_TRACE_STATES
        val toolResults = snapshot.messages.filter { it.role == "tool" }.mapNotNull { it.toolCallId }.toSet().toMutableSet()
        snapshot.traces.filter { it.state in supersedeStates }.forEach { tr ->
            val isApproval = tr.state == TraceState.AWAITING_APPROVAL
            val code = if (isApproval) "APPROVAL_SUPERSEDED" else "INTERRUPTED"
            val msg = if (isApproval) {
                "用户发送了新消息，上一项尚未确认的操作已取消且未执行。"
            } else {
                "上一轮工具调用未完成已关闭，请根据用户新指令继续。"
            }
            val body = ToolErrors.error(code, msg).toString()
            store.upsertTrace(tr.copy(
                state = TraceState.INTERRUPTED,
                errorCode = code,
                resultJson = body,
                updatedAt = now(),
            ))
            if (toolResults.add(tr.id)) {
                appendToolMessage(snapshot.session.id, tr.turnId, tr.id, body)
            }
        }
        // Also close orphaned toolCallIds that never got a trace row, so model wire transcript is always valid.
        val tracesById = store.loadSnapshot(snapshot.session.id)?.traces.orEmpty().associateBy { it.id }
        val latest = reload(snapshot.session.id)
        latest.messages.filter { it.role == "assistant" && it.isComplete && it.status == MessageStatus.COMPLETE }.forEach { m ->
            ContextProjector.parseToolCalls(m.toolCallsJson.orEmpty()).forEach { call ->
                if (call.id !in toolResults) {
                    val tr = tracesById[call.id]
                    val result = tr?.resultJson ?: ToolErrors.error("INTERRUPTED", "上一轮工具调用未闭合，已补写中断结果").toString()
                    appendToolMessage(snapshot.session.id, m.turnId, call.id, result)
                    toolResults.add(call.id)
                }
            }
        }
    }

    /** Never leave an old step labelled 进行中 when its turn is no longer actively executing. */
    private suspend fun closeUnfinishedTodos(sessionId: String) {
        val snap = store.loadSnapshot(sessionId) ?: return
        val stale = snap.todos.filter { it.status == TodoStatus.IN_PROGRESS }
        if (stale.isNotEmpty()) {
            store.upsertTodos(stale.map { it.copy(status = TodoStatus.BLOCKED, updatedAt = now()) })
        }
    }

    private suspend fun closeUnfinishedTraces(snap: HarnessSnapshot, stateToClose: Set<String>) {
        val updated = reload(snap.session.id)
        val toolResultIds = updated.messages.filter { it.role == "tool" }.mapNotNull { it.toolCallId }.toSet()
        updated.traces.filter { it.state in stateToClose }.forEach { trace ->
            val result = ToolErrors.error("INTERRUPTED", "工具调用已中止，未继续执行").toString()
            store.upsertTrace(trace.copy(
                state = TraceState.INTERRUPTED,
                errorCode = "INTERRUPTED",
                resultJson = result,
                updatedAt = now(),
            ))
            if (trace.id !in toolResultIds) {
                appendToolMessage(snap.session.id, trace.turnId, trace.id, result)
            }
        }
    }

    private suspend fun drive(
        initial: HarnessSnapshot,
        blockPhoneTools: Boolean = false,
        expectedGen: Long = 0L,
    ): KernelState {
        val sessionId = initial.session.id
        val myGen = if (expectedGen != 0L) expectedGen else driverGeneration.incrementAndGet()
        activeDriverGen.set(myGen)
        fun isCurrentGen(): Boolean = driverGeneration.get() == myGen
        var phoneBlocked = blockPhoneTools
        try {
            var snap = reconcile(initial, forcePauseRunning = false)
            driveLoop@ while (true) {
                if (!isCurrentGen() || !kotlin.coroutines.coroutineContext.isActive) {
                    throw CancellationException("driver superseded or coroutine cancelled")
                }
                val s = snap.session
                val t = snap.turn
                if (s.status in setOf(
                        SessionStatus.AWAITING_APPROVAL, SessionStatus.ERROR, SessionStatus.DONE,
                        SessionStatus.IDLE, SessionStatus.PAUSED,
                    )) break
                val globalRiskPaused = store.getGlobalRisk()?.riskPaused == true
                if (globalRiskPaused || store.getPhoneActionState(s.id)?.riskPaused == true) {
                    closeUnfinishedTodos(s.id)
                    setStatus(snap, SessionStatus.PAUSED, TurnStatus.PAUSED)
                    break
                }

                // Resume a user-approved side effect before starting another model request.
                val approved = snap.traces.firstOrNull { it.state == TraceState.APPROVED && it.turnId == t.id }
                if (approved != null) {
                    val call = ToolCallSpec(approved.id, approved.name, approved.argsJson)
                    when (val d = pipeline.run(call, s.id, t.id, approved)) {
                        is PipelineDecision.Executed -> {
                            appendToolMessage(s.id, t.id, approved.id, d.resultJson)
                            markRelatedTodoDone(s.id, d.trace)
                            if (runCatching { JSONObject(d.resultJson).optBoolean("pauseTurn") }.getOrDefault(false)) {
                                pauseTurnWithVisibleError(s.id, d.resultJson)
                                break@driveLoop
                            }
                        }
                        is PipelineDecision.Rejected -> appendToolMessage(s.id, t.id, approved.id, d.resultJson)
                        is PipelineDecision.WaitingApproval -> Unit
                    }
                    snap = reload(s.id)
                    continue
                }

                if (t.iterationCount >= s.iterationLimit) {
                    // Never silently drop a user message at budget boundary: surface a visible explanation.
                    if (s.status == SessionStatus.RUNNING) {
                        store.appendMessage(
                            MessageEntity(
                                id = UUID.randomUUID().toString(),
                                sessionId = s.id,
                                turnId = t.id,
                                seq = 0,
                                role = "assistant",
                                content = "已达到本轮最大步数（${s.iterationLimit} 步），我先停在这里。你可以直接发送下一步要求，我会开启新的一轮继续处理。",
                                isComplete = true,
                                status = MessageStatus.COMPLETE,
                                createdAt = now(),
                            ),
                        )
                    }
                    closeUnfinishedTodos(s.id)
                    setStatus(snap, SessionStatus.DONE, TurnStatus.DONE)
                    break
                }

                if (!isCurrentGen()) throw CancellationException("driver superseded")
                val updatedTurn = t.copy(
                    iterationCount = t.iterationCount + 1,
                    status = TurnStatus.RUNNING,
                    updatedAt = now(),
                )
                val updatedSession = s.copy(
                    iterationCount = s.iterationCount + 1,
                    status = SessionStatus.RUNNING,
                    updatedAt = freshTimestamp(),
                )
                store.saveTurn(updatedTurn)
                store.saveSession(updatedSession)
                val current = snap.copy(session = updatedSession, turn = updatedTurn)
                phoneRuntime?.onTurnStatus(s.id, SessionStatus.RUNNING, null, false, !phoneBlocked && phoneRuntime.snapshot.taskActive)

                // Refresh tool registry & accessibility snapshot right before each model request (never cached).
                try {
                    withTimeoutOrNull(3_000L) { beforeLlmRequest?.invoke(s.id) }
                } catch (ce: CancellationException) {
                    if (!kotlin.coroutines.coroutineContext.isActive || !isCurrentGen()) throw ce
                } catch (_: Exception) {
                    // Refresh failure must never silently abort the model turn; current registry still used.
                }
                if (!isCurrentGen()) throw CancellationException("driver superseded")
                val cfg = settingsRepo.load()
                val officialEndpoint = cfg.baseUrlOverride.isBlank() || cfg.baseUrl.startsWith("https://api.deepseek.com")
                val effectiveModel = ModelCapabilities.resolveModelForThinking(
                    s.modelName, cfg.thinkingEnabled, officialEndpoint,
                )
                if (effectiveModel != s.modelName) {
                    settingsRepo.saveModelName(effectiveModel)
                    store.saveSession(updatedSession.copy(modelName = effectiveModel, updatedAt = freshTimestamp()))
                }
                val availableTools = if (phoneBlocked) {
                    tools.all.filter { it.source != "PHONE_ACTION" && it.name != "check_accessibility_status" }
                } else tools.all
                val suffixExtra = try {
                    withTimeoutOrNull(2_000L) { systemPromptSuffixProvider?.invoke(s.id) }.orEmpty()
                } catch (ce: CancellationException) {
                    if (!kotlin.coroutines.coroutineContext.isActive) throw ce
                    ""
                }
                val promptText = ContextProjector.composeSystemPrompt(
                    corePrompt = cfg.systemPrompt,
                    mode = s.mode,
                    todos = snap.todos,
                    iterationLimit = s.iterationLimit,
                    internetEnabled = cfg.internetEnabled,
                ) + suffixExtra.let { extra ->
                    if (extra.isBlank()) "" else "\n" + extra
                }
                val messages = listOf(WireMessage("system", promptText)) + ContextProjector.deriveMessages(
                    snapshot = current.copy(session = current.session.copy(modelName = effectiveModel)),
                    attachments = store.listAttachments(s.id),
                    visionSupported = ModelCapabilities.supportsVision(effectiveModel),
                    thinkingEnabled = cfg.thinkingEnabled && availableTools.isNotEmpty(),
                )

                val requestStartedAt = now()
                var firstContentAt: Long? = null
                var streaming: MessageEntity? = null
                val reply = try {
                    llm.streamChat(
                        baseUrl = cfg.baseUrl,
                        apiKey = cfg.apiKey,
                        model = effectiveModel,
                        messages = messages,
                        tools = availableTools,
                        onPartial = { text ->
                            if (firstContentAt == null) firstContentAt = now()
                            val partial = streaming
                            if (partial == null) {
                                streaming = store.appendMessage(
                                    MessageEntity(
                                        id = UUID.randomUUID().toString(),
                                        sessionId = s.id,
                                        turnId = t.id,
                                        seq = 0,
                                        role = "assistant",
                                        content = text,
                                        isComplete = false,
                                        status = MessageStatus.STREAMING,
                                        createdAt = now(),
                                        reasoningAttempted = cfg.thinkingEnabled,
                                    ),
                                )
                            } else {
                                val next = partial.copy(content = text, createdAt = now())
                                store.updateMessage(next)
                                streaming = next
                            }
                        },
                        onReasoning = { thought ->
                            if (!cfg.thinkingEnabled) return@streamChat
                            val partial = streaming
                            if (partial == null) {
                                streaming = store.appendMessage(
                                    MessageEntity(
                                        id = UUID.randomUUID().toString(),
                                        sessionId = s.id,
                                        turnId = t.id,
                                        seq = 0,
                                        role = "assistant",
                                        content = "",
                                        isComplete = false,
                                        status = MessageStatus.STREAMING,
                                        createdAt = now(),
                                        reasoningContent = thought,
                                        reasoningAttempted = cfg.thinkingEnabled,
                                    ),
                                )
                            } else {
                                val next = partial.copy(reasoningContent = thought, createdAt = now())
                                store.updateMessage(next)
                                streaming = next
                            }
                        },
                        thinkingEnabled = cfg.thinkingEnabled,
                    )
                } catch (e: LlmException) {
                    streaming?.let { store.updateMessage(it.copy(status = MessageStatus.ERROR, isComplete = false)) }
                    // Never swallow LlmException("CANCELLED") into an invisible PAUSED state: any non-coroutine
                    // LLM failure (HTTP, SSE, timeout, empty stream, cancelled-socket race) becomes a retryable bubble.
                    if (isCurrentGen()) withContext(NonCancellable) {
                        closeUnfinishedTraces(reload(s.id), UNEXECUTED_TRACE_STATES)
                        closeUnfinishedTodos(s.id)
                        lastError = "${e.code}: ${e.message ?: "模型调用失败"}"
                        settingsRepo.saveSessionError(s.id, lastError)
                        setStatus(reload(s.id), SessionStatus.ERROR, TurnStatus.ERROR)
                    }
                    break
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    streaming?.let { store.updateMessage(it.copy(status = MessageStatus.ERROR, isComplete = false)) }
                    if (isCurrentGen()) withContext(NonCancellable) {
                        closeUnfinishedTraces(reload(s.id), UNEXECUTED_TRACE_STATES)
                        closeUnfinishedTodos(s.id)
                        lastError = "LLM_STREAM_ERROR: ${e.message ?: e.javaClass.simpleName}"
                        settingsRepo.saveSessionError(s.id, lastError)
                        setStatus(reload(s.id), SessionStatus.ERROR, TurnStatus.ERROR)
                    }
                    break
                }

                // Guard against empty non-tool assistant answers producing an invisible bubble + DONE.
                if (reply.content.isBlank() && reply.toolCalls.isEmpty()) {
                    streaming?.let { store.updateMessage(it.copy(status = MessageStatus.ERROR, isComplete = false)) }
                    if (isCurrentGen()) withContext(NonCancellable) {
                        closeUnfinishedTraces(reload(s.id), UNEXECUTED_TRACE_STATES)
                        closeUnfinishedTodos(s.id)
                        lastError = "LLM_EMPTY_RESPONSE: 模型本轮没有返回可展示的正文或操作指令，请点击重试或发送新消息。"
                        settingsRepo.saveSessionError(s.id, lastError)
                        setStatus(reload(s.id), SessionStatus.ERROR, TurnStatus.ERROR)
                    }
                    break
                }

                val finalReasoning = if (cfg.thinkingEnabled) {
                    reply.reasoningContent.ifBlank { streaming?.reasoningContent.orEmpty() }.ifBlank { null }
                } else null
                val reasoningMs = if (finalReasoning != null) {
                    ((firstContentAt ?: now()) - requestStartedAt).coerceAtLeast(0L)
                } else null
                val assistant = streaming?.copy(
                    content = reply.content,
                    toolCallsJson = ContextProjector.encodeToolCalls(reply.toolCalls),
                    isComplete = true,
                    status = MessageStatus.COMPLETE,
                    createdAt = now(),
                    reasoningContent = finalReasoning,
                    reasoningDurationMs = reasoningMs,
                    reasoningAttempted = cfg.thinkingEnabled,
                ) ?: store.appendMessage(
                    MessageEntity(
                        id = UUID.randomUUID().toString(),
                        sessionId = s.id,
                        turnId = t.id,
                        seq = 0,
                        role = "assistant",
                        content = reply.content,
                        toolCallsJson = ContextProjector.encodeToolCalls(reply.toolCalls),
                        isComplete = true,
                        status = MessageStatus.COMPLETE,
                        createdAt = now(),
                        reasoningContent = finalReasoning,
                        reasoningDurationMs = reasoningMs,
                        reasoningAttempted = cfg.thinkingEnabled,
                    ),
                )
                if (streaming != null) store.updateMessage(assistant)

                if (reply.toolCalls.isEmpty()) {
                    closeUnfinishedTodos(s.id)
                    setStatus(reload(s.id), SessionStatus.DONE, TurnStatus.DONE)
                    break
                }

                var waitingApproval = false
                var stopAfterRepeatedFailure = false
                var repeatedFailureLabel = ""
                val consecutiveErrors = mutableMapOf<String, Int>()
                for (call in reply.toolCalls) {
                    when (val d = pipeline.run(call, s.id, t.id)) {
                        is PipelineDecision.WaitingApproval -> waitingApproval = true
                        is PipelineDecision.Executed -> {
                            appendToolMessage(s.id, t.id, call.id, d.resultJson)
                            markRelatedTodoDone(s.id, d.trace)
                            if (d.trace.state == TraceState.FAILED) {
                                val code = d.trace.errorCode ?: "TOOL_ERROR"
                                val key = "${call.name}|$code"
                                val count = (consecutiveErrors[key] ?: 0) + 1
                                consecutiveErrors[key] = count
                                if (count >= 2) {
                                    stopAfterRepeatedFailure = true
                                    repeatedFailureLabel = code
                                    break
                                }
                            } else {
                                consecutiveErrors.clear()
                            }
                            if (runCatching { JSONObject(d.resultJson).optBoolean("pauseTurn") }.getOrDefault(false)) {
                                pauseTurnWithVisibleError(s.id, d.resultJson)
                                break@driveLoop
                            }
                        }
                        is PipelineDecision.Rejected -> {
                            appendToolMessage(s.id, t.id, call.id, d.resultJson)
                            guardRepeatedRejection(s.id, t.id, call)
                        }
                    }
                }
                if (stopAfterRepeatedFailure) {
                    val note = "同一操作连续两次未成功（$repeatedFailureLabel），已停止自动重试以免卡住。请按上方工具卡片提示检查后，再发消息让我继续。"
                    store.appendMessage(
                        MessageEntity(
                            id = UUID.randomUUID().toString(),
                            sessionId = s.id,
                            turnId = t.id,
                            seq = 0,
                            role = "assistant",
                            content = note,
                            isComplete = true,
                            status = MessageStatus.COMPLETE,
                            createdAt = now(),
                        ),
                    )
                    setStatus(reload(s.id), SessionStatus.DONE, TurnStatus.DONE)
                    break
                }
                snap = reload(s.id)
                if (waitingApproval) {
                    store.saveSession(snap.session.copy(status = SessionStatus.AWAITING_APPROVAL, updatedAt = freshTimestamp()))
                    store.saveTurn(snap.turn.copy(status = TurnStatus.AWAITING_APPROVAL, updatedAt = now()))
                    val updated = reload(s.id)
                    val firstPhone = updated.traces.firstOrNull {
                        it.state == TraceState.AWAITING_APPROVAL && it.turnId == updated.turn.id && isPhoneTrace(it)
                    }
                    phoneRuntime?.onTurnStatus(
                        s.id,
                        SessionStatus.AWAITING_APPROVAL,
                        firstPhone?.let(::toPendingApproval),
                        riskPaused = false,
                        phoneTaskHint = !phoneBlocked && firstPhone != null,
                    )
                    break
                }
            }
        } catch (ce: CancellationException) {
            // Only the still-current generation may write status; a superseded driver must never clobber the new turn.
            if (isCurrentGen()) {
                withContext(NonCancellable) {
                    val latest = reload(sessionId)
                    markStreamingPartialFailed(latest)
                    closeUnfinishedTraces(latest, UNEXECUTED_TRACE_STATES)
                    closeUnfinishedTodos(sessionId)
                    if (explicitStopGen != myGen && latest.session.status == SessionStatus.RUNNING) {
                        val msg = "PAUSED_INTERRUPTED: 本轮执行在后台或页面切换时被中断，可点击错误重试或发送新消息继续"
                        lastError = msg
                        settingsRepo.saveSessionError(sessionId, msg)
                        setStatus(latest, SessionStatus.PAUSED, TurnStatus.PAUSED)
                    }
                }
            }
            throw ce
        } catch (e: Exception) {
            if (isCurrentGen()) {
                withContext(NonCancellable) {
                    val latest = reload(sessionId)
                    markStreamingPartialFailed(latest)
                    closeUnfinishedTraces(latest, UNEXECUTED_TRACE_STATES)
                    closeUnfinishedTodos(sessionId)
                    val code = (e as? LlmException)?.code ?: "KERNEL_ERROR"
                    val msg = "$code: ${e.message ?: e.javaClass.simpleName}"
                    lastError = msg
                    settingsRepo.saveSessionError(sessionId, msg)
                    setStatus(latest, SessionStatus.ERROR, TurnStatus.ERROR)
                }
            }
        } finally {
            withContext(NonCancellable) {
                activeDriverGen.compareAndSet(myGen, 0L)
                if (isCurrentGen()) {
                    val latest = reload(sessionId)
                    if (latest.session.status == SessionStatus.RUNNING) {
                        closeUnfinishedTraces(latest, UNEXECUTED_TRACE_STATES)
                        closeUnfinishedTodos(sessionId)
                        val msg = "DRIVER_ENDED_UNEXPECTEDLY: 本轮在返回结果前提前结束，请点击错误重试或发送新消息继续"
                        lastError = msg
                        settingsRepo.saveSessionError(sessionId, msg)
                        setStatus(latest, SessionStatus.PAUSED, TurnStatus.PAUSED)
                    }
                    syncRuntime(currentState())
                }
            }
        }
        return currentState()
    }

    /** A tool asked to pauseTurn (risk latch / action limit): close traces+todos and expose a retryable visible reason. */
    private suspend fun pauseTurnWithVisibleError(sessionId: String, resultJson: String) {
        withContext(NonCancellable) {
            val obj = runCatching { JSONObject(resultJson) }.getOrDefault(JSONObject())
            val code = obj.optString("code").ifBlank { obj.optString("errorCode") }.ifBlank { "PHONE_ACTION_PAUSED" }
            val detail = obj.optString("message").ifBlank { obj.optString("reason") }
                .ifBlank { "手机操作已触发安全暂停策略" }
            closeUnfinishedTraces(reload(sessionId), UNEXECUTED_TRACE_STATES)
            closeUnfinishedTodos(sessionId)
            val msg = "$code: $detail"
            lastError = msg
            settingsRepo.saveSessionError(sessionId, msg)
            setStatus(reload(sessionId), SessionStatus.PAUSED, TurnStatus.PAUSED)
        }
    }

    private suspend fun reloadState(sessionId: String): KernelState {
        val snap = reload(sessionId)
        val globalRisk = store.getGlobalRisk()?.riskPaused == true
        val sessionRisk = store.getPhoneActionState(sessionId)?.riskPaused == true
        return currentState().copy(snapshot = snap, riskPaused = globalRisk || sessionRisk)
    }

    private fun toPendingApproval(trace: ToolTraceEntity): PendingPhoneApproval {
        val (target, action, pkg) = PhoneRuntimeCoordinator.Summary.format(
            trace.name, trace.argsJson, phoneRuntime?.lastTargetPackage,
        )
        return PendingPhoneApproval(
            toolCallId = trace.id,
            toolName = trace.name,
            targetLabel = target,
            summary = action,
            packageName = pkg,
        )
    }

    private fun syncRuntime(state: KernelState) {
        val rt = phoneRuntime ?: return
        val firstPhone = state.pendingApprovals.firstOrNull { isPhoneTrace(it) }
        rt.onTurnStatus(
            sessionId = state.snapshot.session.id,
            status = state.snapshot.session.status,
            pendingPhoneApproval = firstPhone?.let(::toPendingApproval),
            riskPaused = state.riskPaused,
            phoneTaskHint = rt.snapshot.taskActive && firstPhone != null,
        )
    }

    private suspend fun appendToolMessage(sessionId: String, turnId: String, toolCallId: String, result: String) {
        val existing = store.getMessages(sessionId, turnId)
            .firstOrNull { it.role == "tool" && it.toolCallId == toolCallId }
        if (existing != null) return
        store.appendMessage(
            MessageEntity(
                id = UUID.randomUUID().toString(),
                sessionId = sessionId,
                turnId = turnId,
                seq = 0,
                role = "tool",
                content = result,
                toolCallId = toolCallId,
                isComplete = true,
                status = MessageStatus.COMPLETE,
                createdAt = now(),
            ),
        )
    }

    private suspend fun guardRepeatedRejection(sessionId: String, turnId: String, call: ToolCallSpec) {
        val count = store.getTraces(sessionId, turnId).count {
            it.state == TraceState.REJECTED && it.name == call.name && it.argsJson == call.arguments
        }
        if (count >= 2) {
            store.appendMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = sessionId,
                    turnId = turnId,
                    seq = 0,
                    role = "user",
                    content = "用户已拒绝该工具调用两次（${call.name}）。请勿再以相同参数重复调用，改为说明限制或结束任务。",
                    isComplete = true,
                    status = MessageStatus.COMPLETE,
                    createdAt = now(),
                ),
            )
        }
    }

    private suspend fun markRelatedTodoDone(sessionId: String, trace: ToolTraceEntity) {
        if (trace.name != "write_note" || trace.state != TraceState.SUCCEEDED) return
        val snap = store.loadSnapshot(sessionId) ?: return
        val todo: TodoEntity = snap.todos.firstOrNull { it.status == TodoStatus.IN_PROGRESS }
            ?: snap.todos.firstOrNull { it.status == TodoStatus.PENDING }
            ?: return
        store.upsertTodos(listOf(todo.copy(
            status = TodoStatus.DONE,
            linkedToolCallId = trace.id,
            updatedAt = now(),
        )))
    }

    private suspend fun markStreamingPartialFailed(snap: HarnessSnapshot) {
        snap.messages.filter { !it.isComplete && it.status == MessageStatus.STREAMING }
            .forEach { store.updateMessage(it.copy(status = MessageStatus.ERROR)) }
    }

    private suspend fun setStatus(snap: HarnessSnapshot, sessionStatus: String, turnStatus: String) {
        store.saveSession(snap.session.copy(status = sessionStatus, updatedAt = freshTimestamp()))
        store.saveTurn(snap.turn.copy(status = turnStatus, updatedAt = now()))
    }

    private suspend fun reload(sessionId: String): HarnessSnapshot =
        store.loadSnapshot(sessionId) ?: store.createSession(settingsRepo.load(), now())
}
