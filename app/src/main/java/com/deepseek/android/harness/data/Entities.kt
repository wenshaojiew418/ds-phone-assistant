package com.deepseek.android.harness.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object SessionStatus {
    const val IDLE = "IDLE"
    const val RUNNING = "RUNNING"
    const val AWAITING_APPROVAL = "AWAITING_APPROVAL"
    const val PAUSED = "PAUSED"
    const val ERROR = "ERROR"
    const val DONE = "DONE"
}

object TurnStatus {
    const val OPEN = "OPEN"
    const val RUNNING = "RUNNING"
    const val AWAITING_APPROVAL = "AWAITING_APPROVAL"
    const val PAUSED = "PAUSED"
    const val ERROR = "ERROR"
    const val DONE = "DONE"
    const val SUPERSEDED = "SUPERSEDED"
}

object MessageStatus {
    const val COMPLETE = "COMPLETE"
    const val STREAMING = "STREAMING"
    const val ERROR = "ERROR"
    const val SUPERSEDED = "SUPERSEDED"
}

object TraceState {
    const val QUEUED = "QUEUED"
    /** Todo writes and read-only tools: auto-allowed, no approval UI. */
    const val ALLOWED_AUTO = "ALLOWED_AUTO"
    const val AWAITING_APPROVAL = "AWAITING_APPROVAL"
    const val APPROVED = "APPROVED"
    const val REJECTED = "REJECTED"
    const val EXECUTING = "EXECUTING"
    const val SUCCEEDED = "SUCCEEDED"
    const val FAILED = "FAILED"
    const val INTERRUPTED = "INTERRUPTED"
    const val SUPERSEDED = "SUPERSEDED"
}

object TodoStatus {
    const val PENDING = "PENDING"
    const val IN_PROGRESS = "IN_PROGRESS"
    const val DONE = "DONE"
    const val BLOCKED = "BLOCKED"
}

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val mode: String = "EXECUTE",
    val status: String = SessionStatus.IDLE,
    /** Lifetime model-request count for audit; never decremented on regenerate. */
    val iterationCount: Int = 0,
    val iterationLimit: Int = 8,
    val modelName: String = "deepseek-flash",
    val activeTurnId: String? = null,
    val updatedAt: Long = 0L,
    /** User-visible title; auto-filled from the first user message when still "新对话". */
    val title: String? = null,
)

@Entity(tableName = "turns", indices = [Index("sessionId")])
data class TurnEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val turnIndex: Int,
    /** Reset to 0 on regenerate; bounded by SessionEntity.iterationLimit. */
    val iterationCount: Int = 0,
    val status: String = TurnStatus.OPEN,
    val startedAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Entity(tableName = "messages", indices = [Index("sessionId"), Index("turnId")])
data class MessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val turnId: String,
    val seq: Long,
    val role: String,
    val content: String,
    val toolCallsJson: String? = null,
    val toolCallId: String? = null,
    val isComplete: Boolean = true,
    val status: String = MessageStatus.COMPLETE,
    val createdAt: Long = 0L,
    /** Model chain-of-thought; persisted for display only, never replayed in later requests. */
    val reasoningContent: String? = null,
    val reasoningDurationMs: Long? = null,
    /** True for assistant messages created after reasoning support was added (used for "unsupported" hint). */
    val reasoningAttempted: Boolean = false,
)

/** User-selected chat attachment copied into app-private storage; bound to a user message on send. */
@Entity(tableName = "message_attachments", indices = [Index("sessionId"), Index("messageId")])
data class AttachmentEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    /** null while still pending in the composer. */
    val messageId: String? = null,
    /** "image" | "file" */
    val kind: String,
    val name: String,
    val mime: String,
    val size: Long,
    /** App-private copy path (survives process death and permission loss). */
    val localPath: String,
    /** Extracted/truncated UTF-8 text for text-like files. */
    val extractedText: String? = null,
    val createdAt: Long = 0L,
)

@Entity(tableName = "tool_traces", indices = [Index("sessionId"), Index("turnId")])
data class ToolTraceEntity(
    /** Equals the model-visible tool_call_id; also the idempotency key. */
    @PrimaryKey val id: String,
    val sessionId: String,
    val turnId: String,
    val name: String,
    val argsJson: String,
    val state: String,
    /** Approval decision recorded independently of execution state (ALLOWED_AUTO for todo/read-only). */
    val approvalState: String = TraceState.QUEUED,
    val resultJson: String? = null,
    val errorCode: String? = null,
    /** LOCAL | REMOTE:pc-harness | REMOTE:workbuddy | REMOTE:doubao | PHONE_ACTION */
    val source: String = "LOCAL",
    val targetLabel: String? = null,
    val approvalSummary: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/** Persisted PhoneAction risk circuit-breaker and action counter (survives process death). */
@Entity(tableName = "phone_action_state")
data class PhoneActionStateEntity(
    @PrimaryKey val sessionId: String,
    val actionCount: Int = 0,
    val riskPaused: Boolean = false,
    val riskReason: String? = null,
    val updatedAt: Long = 0L,
)

/**
 * Global phone-action risk circuit breaker. Deliberately not keyed by sessionId:
 * creating/switching conversations must never clear a triggered safety lock.
 */
@Entity(tableName = "global_risk")
data class GlobalRiskEntity(
    @PrimaryKey val id: Int = 1,
    val riskPaused: Boolean = false,
    val riskReason: String? = null,
    val updatedAt: Long = 0L,
)

/** Persisted per-package / per-control cooldown timestamps; key = "pkg:<pkg>" or "node:<pkg>|<key>". */
@Entity(tableName = "phone_action_cooldowns", primaryKeys = ["sessionId", "key"])
data class PhoneActionCooldownEntity(
    val sessionId: String,
    val key: String,
    val lastAt: Long,
)

@Entity(tableName = "todos", indices = [Index("sessionId")])
data class TodoEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val stepIndex: Int,
    val title: String,
    val status: String = TodoStatus.PENDING,
    val linkedToolCallId: String? = null,
    val updatedAt: Long = 0L,
)

/** App-private notes inside Room (no external storage permission). */
@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val body: String,
    /** Idempotency key for write_note. */
    val sourceToolCallId: String? = null,
    val updatedAt: Long = 0L,
)
