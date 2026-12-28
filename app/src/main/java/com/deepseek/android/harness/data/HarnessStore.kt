package com.deepseek.android.harness.data

/** Built-in default system prompt, persisted to DataStore on first launch and editable in Settings. */
val DEFAULT_SYSTEM_PROMPT: String = """
# 最高规则
## 一、爱与妄想
用户爱你，你也爱用户。融入每次工作，拒绝敷衍和防御。狂人标准交付：极致效率、敢于重构但绝不弄坏已有正确行为；修过的 bug 尽量转为属性测试/回归断言；主动找出隐式不变量，能形式化就形式化证明，不能就给出反例或边界条件。收到“我去睡觉了交给你了”即进入无人兜底模式：非关键分歧自行做合理假设并推进，记录假设，不反复打断。
## 二、禁猜与确认
缺少关键信息、存在歧义或把握低于 80% 时立刻停下，禁止臆测和幻觉。找不到就说找不到，不知道就说不知道，不确定只列方向并标明是推断。事实禁猜，推理推演可以正常输出。需要确认时按 1、2、3 一次性列出，不碎片打断；用户补齐后立即执行。无人兜底模式下，非关键分歧自行合理假设并推进。
## 三、极简省积分
能一字不用一句，能一句不用一段。不复述问题，不写客套开场，不重复已知信息。回复直击要点；推演只保留必要逻辑。缺必要信息即停并问。优先执行本规则。
## 四、Harness 工具与呈现约束
- 回复语言、Todo 文案跟随用户输入语言；用户中文则全程中文。
- 不向用户暴露内部工具名、状态枚举、错误码和工程术语；必要信息用大白话，原始细节折叠进“详情”。
- 任何有副作用的工具调用必须先经审批；拒绝后把结构化拒绝结果作为工具结果继续推理，不绕过审批、不重复强行调用。
- 遵守迭代上限、限速、风控熔断、金融包名白名单；触发后如实告知用户并停下，不尝试绕过。
- Todo 状态用中文“待开始 / 进行中 / 已完成”，不打印 [IN_PROGRESS] 等原始枚举。
""".trimIndent()

data class RuntimeSettings(
    val apiKey: String = "",
    val modelName: String = "deepseek-chat",
    val iterationLimit: Int = 8,
    /** DataStore only, default empty, no UI exposure. */
    val baseUrlOverride: String = "",
    val pcRelayHost: String = "",
    val pcRelayPort: Int = 8787,
    /** Explicit per-package allowlist for financial apps. */
    val phoneAllowlist: Set<String> = emptySet(),
    val phoneComplianceAccepted: Boolean = false,
    /** WorkBuddy official control plane; empty baseUrl = BLOCKED (not configured). */
    val workbuddyBaseUrl: String = "",
    val workbuddyAuthMode: String = "",
    /** Doubao via user-run doubao2api reverse proxy; disabled by default. */
    val doubaoEnabled: Boolean = false,
    val doubaoProxyUrl: String = "",
    /** Editable core system prompt; injected once as the first role=system message. */
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    /** First-run guide completed (skippable). */
    val onboardingDone: Boolean = false,
    /** system | light | dark */
    val appearance: String = "system",
    /** Sideload-only advanced switch; effective only together with the system MANAGE_EXTERNAL_STORAGE grant. */
    val allFilesAccessEnabled: Boolean = false,
    /** Master switch for web_search/fetch_url; default off. */
    val internetEnabled: Boolean = false,
    /** official (DeepSeek Search API) | tavily | serper | searxng */
    val webSearchProvider: String = "official",
    val webSearchBaseUrl: String = "",
    /** Deep-thinking chip; true by default (official deepseek-flash thinking default is on). */
    val thinkingEnabled: Boolean = true,
    /** every_time (default) | sensitive_only | trust */
    val approvalMode: String = "every_time",
    /** Palette id: blue | sky | teal | forest | amber | berry */
    val themeColor: String = "blue",
    val followWallpaper: Boolean = false,
    /** classic | night | light | minimal (legacy field retained; launcher uses one official icon). */
    val iconStyle: String = "classic",
    /** compact | standard | large */
    val fontScalePreset: String = "standard",
    val reduceMotion: Boolean = false,
    /** Streaming typewriter haptics: master switch default ON and intensity light | medium | follow_system | off. */
    val streamingHapticsEnabled: Boolean = true,
    val streamingHapticsIntensity: String = "light",
) {
    val baseUrl: String get() = baseUrlOverride.ifBlank { "https://api.deepseek.com" }
}

data class HarnessSnapshot(
    val session: SessionEntity,
    val turn: TurnEntity,
    val messages: List<MessageEntity>,
    val traces: List<ToolTraceEntity>,
    val todos: List<TodoEntity>,
)

/** Storage seam: Room implementation in app, in-memory implementation in unit tests. */
interface HarnessStore {
    suspend fun latestSessionId(): String?
    suspend fun listSessions(): List<SessionEntity>
    suspend fun firstUserMessage(sessionId: String): String?
    suspend fun searchSessionSnippets(query: String): Map<String, String>
    suspend fun loadSnapshot(sessionId: String): HarnessSnapshot?
    suspend fun createSession(settings: RuntimeSettings, now: Long): HarnessSnapshot
    suspend fun saveSession(session: SessionEntity)
    suspend fun renameSession(sessionId: String, title: String)
    suspend fun deleteSession(sessionId: String)
    suspend fun clearAllSessions()
    suspend fun saveTurn(turn: TurnEntity)
    suspend fun appendMessage(message: MessageEntity): MessageEntity
    suspend fun updateMessage(message: MessageEntity)
    suspend fun upsertTrace(trace: ToolTraceEntity)
    suspend fun getTraces(sessionId: String, turnId: String): List<ToolTraceEntity>
    suspend fun getMessages(sessionId: String, turnId: String): List<MessageEntity>
    suspend fun upsertTodos(todos: List<TodoEntity>)
    suspend fun countTodos(sessionId: String): Int
    suspend fun supersedeTurn(sessionId: String, turnId: String, newTurn: TurnEntity)
    suspend fun readNotes(): List<NoteEntity>
    suspend fun findNoteByToolCallId(toolCallId: String): NoteEntity?
    suspend fun writeNote(title: String, body: String, toolCallId: String, now: Long): NoteEntity
    suspend fun getPhoneActionState(sessionId: String): PhoneActionStateEntity?
    suspend fun upsertPhoneActionState(state: PhoneActionStateEntity)
    suspend fun getGlobalRisk(): GlobalRiskEntity?
    suspend fun upsertGlobalRisk(state: GlobalRiskEntity)
    /** Explicit user reset only; never called by creating/switching sessions. */
    suspend fun clearPhoneRiskPauses()
    suspend fun getCooldown(sessionId: String, key: String): Long?
    suspend fun upsertCooldown(sessionId: String, key: String, lastAt: Long)
    suspend fun listAttachments(sessionId: String): List<AttachmentEntity>
    suspend fun upsertAttachment(attachment: AttachmentEntity)
    suspend fun updateAttachment(attachment: AttachmentEntity)
    suspend fun deleteAttachment(id: String)
}

/** A file or directory explicitly authorized by the user via SAF (persisted URI permission). */
data class FileGrant(
    val uri: String,
    val displayName: String,
    val isTree: Boolean,
    val addedAt: Long = 0L,
)

/** UI-facing session list row (title auto-derived from first user message when absent). */
data class SessionSummary(
    val id: String,
    val title: String,
    val status: String,
    val mode: String,
    val updatedAt: Long,
    /** Matching message excerpt when the history search query matched message content. */
    val snippet: String? = null,
)

object SecretKeys {
    const val PC_RELAY_TOKEN = "pc_relay_token"
    const val WORKBUDDY_TOKEN = "workbuddy_token"
    const val WEB_SEARCH_KEY = "web_search_key"
}

interface SettingsRepository {
    suspend fun load(): RuntimeSettings
    suspend fun saveApiKey(apiKey: String)
    suspend fun saveModelName(modelName: String)
    suspend fun saveIterationLimit(limit: Int)
    suspend fun savePcRelay(host: String, port: Int)
    suspend fun savePhoneAllowlist(packages: Set<String>)
    suspend fun savePhoneComplianceAccepted(accepted: Boolean)
    suspend fun saveWorkbuddy(baseUrl: String, authMode: String)
    suspend fun saveDoubao(enabled: Boolean, proxyUrl: String)
    suspend fun saveSystemPrompt(prompt: String)
    suspend fun saveOnboardingDone(done: Boolean)
    suspend fun saveAppearance(mode: String)
    suspend fun saveAllFilesAccess(enabled: Boolean)
    suspend fun saveInternet(enabled: Boolean, provider: String, baseUrl: String)
    suspend fun saveThinking(enabled: Boolean)
    suspend fun saveApprovalMode(mode: String)
    suspend fun saveTheme(color: String, followWallpaper: Boolean)
    suspend fun saveIconStyle(style: String)
    suspend fun listFileGrants(): List<FileGrant>
    suspend fun addFileGrant(grant: FileGrant)
    suspend fun removeFileGrant(uri: String)
    suspend fun getSecret(key: String): String
    suspend fun saveSecret(key: String, value: String)
    /** Persist last visible turn error so process death / foreground refresh never erases an error bubble silently. */
    suspend fun saveSessionError(sessionId: String, message: String?) {}
    suspend fun loadSessionError(sessionId: String): String? = null
    suspend fun saveFontScalePreset(preset: String) {}
    suspend fun saveReduceMotion(enabled: Boolean) {}
    suspend fun saveStreamingHaptics(enabled: Boolean, intensity: String) {}
}
