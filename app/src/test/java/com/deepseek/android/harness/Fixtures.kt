package com.deepseek.android.harness

import com.deepseek.android.harness.data.GlobalRiskEntity
import com.deepseek.android.harness.data.AttachmentEntity
import com.deepseek.android.harness.data.FileGrant
import com.deepseek.android.harness.data.HarnessSnapshot
import com.deepseek.android.harness.data.HarnessStore
import com.deepseek.android.harness.data.MessageEntity
import com.deepseek.android.harness.data.NoteEntity
import com.deepseek.android.harness.data.PhoneActionCooldownEntity
import com.deepseek.android.harness.data.PhoneActionStateEntity
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SessionEntity
import com.deepseek.android.harness.data.SessionStatus
import com.deepseek.android.harness.data.SettingsRepository
import com.deepseek.android.harness.data.TodoEntity
import com.deepseek.android.harness.data.ToolTraceEntity
import com.deepseek.android.harness.data.TurnEntity
import com.deepseek.android.harness.harness.LlmClient
import com.deepseek.android.harness.harness.LlmException
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.WireMessage
import java.util.UUID

class InMemoryHarnessStore : HarnessStore {
    private var seq = 0L
    val sessions = mutableMapOf<String, SessionEntity>()
    val turns = mutableMapOf<String, TurnEntity>()
    val messages = mutableListOf<MessageEntity>()
    val traces = mutableMapOf<String, ToolTraceEntity>()
    val todos = mutableListOf<TodoEntity>()
    val notes = mutableListOf<NoteEntity>()
    val phoneStates = mutableMapOf<String, PhoneActionStateEntity>()
    val cooldowns = mutableMapOf<Pair<String, String>, Long>()
    var globalRisk: GlobalRiskEntity? = null
    val attachments = mutableListOf<AttachmentEntity>()

    override suspend fun latestSessionId(): String? = sessions.values.maxByOrNull { it.updatedAt }?.id

    override suspend fun listSessions(): List<SessionEntity> = sessions.values.sortedByDescending { it.updatedAt }

    override suspend fun firstUserMessage(sessionId: String): String? =
        messages.filter { it.sessionId == sessionId && it.role == "user" }.minByOrNull { it.seq }?.content

    override suspend fun searchSessionSnippets(query: String): Map<String, String> {
        val q = query.trim()
        if (q.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        messages.filter { it.role != "tool" && it.content.contains(q, ignoreCase = true) }
            .sortedBy { it.seq }
            .forEach { if (!out.containsKey(it.sessionId)) out[it.sessionId] = it.content }
        return out
    }

    override suspend fun loadSnapshot(sessionId: String): HarnessSnapshot? {
        val session = sessions[sessionId] ?: return null
        val turn = turns[session.activeTurnId] ?: turns.values.firstOrNull { it.sessionId == sessionId } ?: return null
        return HarnessSnapshot(
            session = session,
            turn = turn,
            messages = messages.filter { it.sessionId == sessionId && it.status != "SUPERSEDED" }.sortedBy { it.seq },
            traces = traces.values.filter { it.sessionId == sessionId && it.state != "SUPERSEDED" },
            todos = todos.filter { it.sessionId == sessionId }.sortedBy { it.stepIndex },
        )
    }

    override suspend fun createSession(settings: RuntimeSettings, now: Long): HarnessSnapshot {
        val id = UUID.randomUUID().toString()
        val tid = UUID.randomUUID().toString()
        val session = SessionEntity(
            id = id, mode = "EXECUTE", status = SessionStatus.IDLE, iterationLimit = settings.iterationLimit,
            modelName = settings.modelName, activeTurnId = tid, updatedAt = now, title = "新对话",
        )
        val turn = TurnEntity(id = tid, sessionId = id, turnIndex = 0, startedAt = now, updatedAt = now)
        sessions[id] = session
        turns[tid] = turn
        return HarnessSnapshot(session, turn, emptyList(), emptyList(), emptyList())
    }

    override suspend fun saveSession(session: SessionEntity) { sessions[session.id] = session }
    override suspend fun saveTurn(turn: TurnEntity) { turns[turn.id] = turn }

    override suspend fun renameSession(sessionId: String, title: String) {
        sessions[sessionId]?.let { sessions[sessionId] = it.copy(title = title) }
    }

    override suspend fun deleteSession(sessionId: String) {
        val turnIds = turns.values.filter { it.sessionId == sessionId }.map { it.id }.toSet()
        sessions.remove(sessionId)
        turns.entries.removeAll { it.value.sessionId == sessionId }
        messages.removeAll { it.sessionId == sessionId }
        traces.keys.removeAll { traces[it]?.sessionId == sessionId }
        todos.removeAll { it.sessionId == sessionId }
        phoneStates.remove(sessionId)
        cooldowns.keys.removeAll { it.first == sessionId }
        attachments.removeAll { it.sessionId == sessionId }
        turnIds.forEach { tid -> turns.remove(tid) }
    }

    override suspend fun clearAllSessions() {
        sessions.clear(); turns.clear(); messages.clear(); traces.clear(); todos.clear()
        phoneStates.clear(); cooldowns.clear(); attachments.clear()
    }

    override suspend fun appendMessage(message: MessageEntity): MessageEntity {
        val withSeq = message.copy(seq = ++seq)
        messages += withSeq
        return withSeq
    }

    override suspend fun updateMessage(message: MessageEntity) {
        val i = messages.indexOfFirst { it.id == message.id }
        if (i >= 0) messages[i] = message
    }

    override suspend fun upsertTrace(trace: ToolTraceEntity) { traces[trace.id] = trace }

    override suspend fun getTraces(sessionId: String, turnId: String): List<ToolTraceEntity> =
        traces.values.filter { it.sessionId == sessionId && it.turnId == turnId }

    override suspend fun getMessages(sessionId: String, turnId: String): List<MessageEntity> =
        messages.filter { it.sessionId == sessionId && it.turnId == turnId }.sortedBy { it.seq }

    override suspend fun upsertTodos(items: List<TodoEntity>) {
        items.forEach { item ->
            val i = todos.indexOfFirst { it.id == item.id }
            if (i >= 0) todos[i] = item else todos += item
        }
    }

    override suspend fun countTodos(sessionId: String): Int = todos.count { it.sessionId == sessionId }

    override suspend fun supersedeTurn(sessionId: String, turnId: String, newTurn: TurnEntity) {
        messages.replaceAll { if (it.turnId == turnId) it.copy(status = "SUPERSEDED", isComplete = false) else it }
        traces.values.filter { it.turnId == turnId }.forEach { traces[it.id] = it.copy(state = "SUPERSEDED") }
        turns[turnId] = turns[turnId]!!.copy(status = "SUPERSEDED")
        turns[newTurn.id] = newTurn
        val s = sessions[sessionId]!!
        sessions[sessionId] = s.copy(activeTurnId = newTurn.id, updatedAt = newTurn.updatedAt)
    }

    override suspend fun readNotes(): List<NoteEntity> = notes.toList()

    override suspend fun findNoteByToolCallId(toolCallId: String): NoteEntity? =
        notes.firstOrNull { it.sourceToolCallId == toolCallId }

    override suspend fun writeNote(title: String, body: String, toolCallId: String, now: Long): NoteEntity {
        findNoteByToolCallId(toolCallId)?.let { return it }
        val note = NoteEntity(UUID.randomUUID().toString(), title, body, toolCallId, now)
        notes += note
        return note
    }

    override suspend fun getPhoneActionState(sessionId: String): PhoneActionStateEntity? = phoneStates[sessionId]

    override suspend fun upsertPhoneActionState(state: PhoneActionStateEntity) { phoneStates[state.sessionId] = state }

    override suspend fun getGlobalRisk(): GlobalRiskEntity? = globalRisk

    override suspend fun upsertGlobalRisk(state: GlobalRiskEntity) { globalRisk = state }

    override suspend fun clearPhoneRiskPauses() {
        globalRisk = globalRisk?.copy(riskPaused = false, riskReason = null)
        phoneStates.replaceAll { _, st -> st.copy(riskPaused = false, riskReason = null) }
    }

    override suspend fun getCooldown(sessionId: String, key: String): Long? = cooldowns[sessionId to key]

    override suspend fun upsertCooldown(sessionId: String, key: String, lastAt: Long) {
        cooldowns[sessionId to key] = lastAt
    }

    override suspend fun listAttachments(sessionId: String): List<AttachmentEntity> =
        attachments.filter { it.sessionId == sessionId }.sortedBy { it.createdAt }

    override suspend fun upsertAttachment(attachment: AttachmentEntity) {
        attachments.removeAll { it.id == attachment.id }
        attachments += attachment
    }

    override suspend fun updateAttachment(attachment: AttachmentEntity) {
        val i = attachments.indexOfFirst { it.id == attachment.id }
        if (i >= 0) attachments[i] = attachment
    }

    override suspend fun deleteAttachment(id: String) {
        attachments.removeAll { it.id == id }
    }
}

class FakeSettingsRepository(
    var settings: RuntimeSettings = RuntimeSettings(apiKey = "test-key"),
    private val secrets: MutableMap<String, String> = mutableMapOf(),
) : SettingsRepository {
    val grants: MutableList<FileGrant> = mutableListOf()
    override suspend fun load(): RuntimeSettings = settings
    override suspend fun saveApiKey(apiKey: String) { settings = settings.copy(apiKey = apiKey) }
    override suspend fun saveModelName(modelName: String) { settings = settings.copy(modelName = modelName) }
    override suspend fun saveIterationLimit(limit: Int) { settings = settings.copy(iterationLimit = limit) }
    override suspend fun savePcRelay(host: String, port: Int) {
        settings = settings.copy(pcRelayHost = host, pcRelayPort = port)
    }
    override suspend fun savePhoneAllowlist(packages: Set<String>) {
        settings = settings.copy(phoneAllowlist = packages)
    }
    override suspend fun savePhoneComplianceAccepted(accepted: Boolean) {
        settings = settings.copy(phoneComplianceAccepted = accepted)
    }
    override suspend fun saveWorkbuddy(baseUrl: String, authMode: String) {
        settings = settings.copy(workbuddyBaseUrl = baseUrl, workbuddyAuthMode = authMode)
    }
    override suspend fun saveDoubao(enabled: Boolean, proxyUrl: String) {
        settings = settings.copy(doubaoEnabled = enabled, doubaoProxyUrl = proxyUrl)
    }
    override suspend fun saveSystemPrompt(prompt: String) {
        settings = settings.copy(systemPrompt = prompt)
    }
    override suspend fun saveOnboardingDone(done: Boolean) {
        settings = settings.copy(onboardingDone = done)
    }
    override suspend fun saveAppearance(mode: String) {
        settings = settings.copy(appearance = mode)
    }
    override suspend fun saveAllFilesAccess(enabled: Boolean) {
        settings = settings.copy(allFilesAccessEnabled = enabled)
    }
    override suspend fun saveInternet(enabled: Boolean, provider: String, baseUrl: String) {
        settings = settings.copy(internetEnabled = enabled, webSearchProvider = provider, webSearchBaseUrl = baseUrl)
    }
    override suspend fun saveThinking(enabled: Boolean) {
        settings = settings.copy(thinkingEnabled = enabled)
    }
    override suspend fun saveApprovalMode(mode: String) {
        settings = settings.copy(approvalMode = mode)
    }
    override suspend fun saveTheme(color: String, followWallpaper: Boolean) {
        settings = settings.copy(themeColor = color, followWallpaper = followWallpaper)
    }
    override suspend fun saveIconStyle(style: String) {
        settings = settings.copy(iconStyle = style)
    }
    override suspend fun saveFontScalePreset(preset: String) {
        settings = settings.copy(fontScalePreset = preset)
    }
    override suspend fun saveReduceMotion(enabled: Boolean) {
        settings = settings.copy(reduceMotion = enabled)
    }
    override suspend fun saveStreamingHaptics(enabled: Boolean, intensity: String) {
        settings = settings.copy(streamingHapticsEnabled = enabled, streamingHapticsIntensity = intensity)
    }
    override suspend fun listFileGrants(): List<FileGrant> = grants.toList()
    override suspend fun addFileGrant(grant: FileGrant) {
        grants.removeAll { it.uri == grant.uri }
        grants += grant
    }
    override suspend fun removeFileGrant(uri: String) {
        grants.removeAll { it.uri == uri }
    }
    override suspend fun getSecret(key: String): String = secrets[key].orEmpty()
    override suspend fun saveSecret(key: String, value: String) { secrets[key] = value }
    private val sessionErrors = mutableMapOf<String, String>()
    override suspend fun saveSessionError(sessionId: String, message: String?) {
        if (message == null) sessionErrors.remove(sessionId) else sessionErrors[sessionId] = message
    }
    override suspend fun loadSessionError(sessionId: String): String? = sessionErrors[sessionId]
}

class ScriptedLlmClient(private val steps: List<Result<LlmReply>>) : LlmClient {
    var calls = 0
    var cancelled = false
    val sentMessages = mutableListOf<List<WireMessage>>()
    val sentModels = mutableListOf<String>()
    val sentToolNames = mutableListOf<List<String>>()

    override fun cancel() { cancelled = true }

    override suspend fun streamChat(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<WireMessage>,
        tools: List<ToolDefinition>,
        onPartial: suspend (String) -> Unit,
        onReasoning: suspend (String) -> Unit,
        thinkingEnabled: Boolean,
    ): LlmReply {
        sentMessages += messages
        sentModels += model
        sentToolNames += tools.map { it.name }
        val step = steps[calls++]
        if (step.isFailure) throw step.exceptionOrNull()!!
        val reply = step.getOrThrow()
        if (reply.reasoningContent.isNotEmpty()) onReasoning(reply.reasoningContent)
        onPartial(reply.content)
        return reply
    }
}
