package com.deepseek.android.harness.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase

data class SessionSearchRow(
    val sessionId: String,
    val content: String,
)

@Dao
interface HarnessDao {
    @Query("SELECT id FROM sessions ORDER BY updatedAt DESC LIMIT 1")
    suspend fun latestSessionId(): String?

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    suspend fun listSessions(): List<SessionEntity>

    @Query("SELECT content FROM messages WHERE sessionId = :sessionId AND role = 'user' ORDER BY seq ASC LIMIT 1")
    suspend fun firstUserMessage(sessionId: String): String?

    @Query("SELECT sessionId, content FROM messages WHERE role != 'tool' AND content LIKE '%' || :query || '%' ORDER BY seq ASC")
    suspend fun searchMessages(query: String): List<SessionSearchRow>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun session(id: String): SessionEntity?

    @Update
    suspend fun updateSession(session: SessionEntity)

    @Query("UPDATE sessions SET title = :title WHERE id = :sessionId")
    suspend fun renameSession(sessionId: String, title: String)

    @Query("DELETE FROM messages WHERE sessionId = :sessionId")
    suspend fun deleteMessages(sessionId: String)

    @Query("DELETE FROM tool_traces WHERE sessionId = :sessionId")
    suspend fun deleteTraces(sessionId: String)

    @Query("DELETE FROM todos WHERE sessionId = :sessionId")
    suspend fun deleteSessionTodos(sessionId: String)

    @Query("DELETE FROM turns WHERE sessionId = :sessionId")
    suspend fun deleteTurns(sessionId: String)

    @Query("DELETE FROM phone_action_state WHERE sessionId = :sessionId")
    suspend fun deletePhoneState(sessionId: String)

    @Query("DELETE FROM phone_action_cooldowns WHERE sessionId = :sessionId")
    suspend fun deletePhoneCooldowns(sessionId: String)

    @Query("DELETE FROM message_attachments WHERE sessionId = :sessionId")
    suspend fun deleteAttachments(sessionId: String)

    @Query("DELETE FROM message_attachments")
    suspend fun deleteAllAttachments()

    @Query("DELETE FROM sessions WHERE id = :sessionId")
    suspend fun deleteSessionRow(sessionId: String)

    @Query("DELETE FROM messages")
    suspend fun deleteAllMessages()

    @Query("DELETE FROM tool_traces")
    suspend fun deleteAllTraces()

    @Query("DELETE FROM todos")
    suspend fun deleteAllTodos()

    @Query("DELETE FROM turns")
    suspend fun deleteAllTurns()

    @Query("DELETE FROM phone_action_state")
    suspend fun deleteAllPhoneStates()

    @Query("DELETE FROM phone_action_cooldowns")
    suspend fun deleteAllPhoneCooldowns()

    @Query("DELETE FROM sessions")
    suspend fun deleteAllSessionRows()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: SessionEntity)

    @Query("SELECT * FROM turns WHERE id = :id")
    suspend fun turn(id: String): TurnEntity?

    @Query("SELECT * FROM turns WHERE sessionId = :sessionId AND status != 'SUPERSEDED' ORDER BY turnIndex DESC LIMIT 1")
    suspend fun activeTurn(sessionId: String): TurnEntity?

    @Query("SELECT COALESCE(MAX(turnIndex), -1) FROM turns WHERE sessionId = :sessionId")
    suspend fun maxTurnIndex(sessionId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTurn(turn: TurnEntity)

    @Query("SELECT COALESCE(MAX(seq), 0) FROM messages WHERE sessionId = :sessionId")
    suspend fun maxSeq(sessionId: String): Long

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId AND turnId = :turnId ORDER BY seq ASC")
    suspend fun messages(sessionId: String, turnId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId AND status != 'SUPERSEDED' ORDER BY seq ASC")
    suspend fun sessionMessages(sessionId: String): List<MessageEntity>

    @Query("SELECT * FROM tool_traces WHERE sessionId = :sessionId AND state != 'SUPERSEDED' ORDER BY createdAt ASC, id ASC")
    suspend fun sessionTraces(sessionId: String): List<ToolTraceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity)

    @Update
    suspend fun updateMessage(message: MessageEntity)

    @Query("SELECT * FROM tool_traces WHERE sessionId = :sessionId AND turnId = :turnId ORDER BY createdAt ASC, id ASC")
    suspend fun traces(sessionId: String, turnId: String): List<ToolTraceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrace(trace: ToolTraceEntity)

    @Query("SELECT * FROM todos WHERE sessionId = :sessionId ORDER BY stepIndex ASC")
    suspend fun todos(sessionId: String): List<TodoEntity>

    @Query("SELECT COUNT(*) FROM todos WHERE sessionId = :sessionId")
    suspend fun countTodos(sessionId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTodos(todos: List<TodoEntity>)

    @Query("DELETE FROM todos WHERE sessionId = :sessionId")
    suspend fun clearTodos(sessionId: String)

    @Query("UPDATE messages SET status = 'SUPERSEDED', isComplete = 0 WHERE turnId = :turnId")
    suspend fun supersedeMessages(turnId: String)

    @Query("UPDATE tool_traces SET state = 'SUPERSEDED', updatedAt = :now WHERE turnId = :turnId")
    suspend fun supersedeTraces(turnId: String, now: Long)

    @Query("UPDATE turns SET status = 'SUPERSEDED', updatedAt = :now WHERE id = :turnId")
    suspend fun supersedeTurn(turnId: String, now: Long)

    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    suspend fun readNotes(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE sourceToolCallId = :toolCallId LIMIT 1")
    suspend fun findNoteByToolCallId(toolCallId: String): NoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: NoteEntity)

    @Query("SELECT * FROM phone_action_state WHERE sessionId = :sessionId")
    suspend fun phoneActionState(sessionId: String): PhoneActionStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPhoneActionState(state: PhoneActionStateEntity)

    @Query("SELECT lastAt FROM phone_action_cooldowns WHERE sessionId = :sessionId AND key = :key")
    suspend fun cooldown(sessionId: String, key: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCooldown(cooldown: PhoneActionCooldownEntity)

    @Query("SELECT * FROM message_attachments WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    suspend fun attachments(sessionId: String): List<AttachmentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAttachment(attachment: AttachmentEntity)

    @Update
    suspend fun updateAttachment(attachment: AttachmentEntity)

    @Query("DELETE FROM message_attachments WHERE id = :id")
    suspend fun deleteAttachmentById(id: String)

    @Query("SELECT * FROM global_risk WHERE id = 1")
    suspend fun globalRisk(): GlobalRiskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGlobalRisk(state: GlobalRiskEntity)

    @Query("UPDATE global_risk SET riskPaused = 0, riskReason = NULL")
    suspend fun clearGlobalRisk()

    @Query("UPDATE phone_action_state SET riskPaused = 0, riskReason = NULL")
    suspend fun clearSessionRiskPauses()
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE tool_traces ADD COLUMN source TEXT NOT NULL DEFAULT 'LOCAL'")
        db.execSQL("ALTER TABLE tool_traces ADD COLUMN targetLabel TEXT")
        db.execSQL("ALTER TABLE tool_traces ADD COLUMN approvalSummary TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS phone_action_state (" +
                "sessionId TEXT NOT NULL PRIMARY KEY, " +
                "actionCount INTEGER NOT NULL, " +
                "riskPaused INTEGER NOT NULL, " +
                "riskReason TEXT, " +
                "updatedAt INTEGER NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS phone_action_cooldowns (" +
                "sessionId TEXT NOT NULL, " +
                "`key` TEXT NOT NULL, " +
                "lastAt INTEGER NOT NULL, " +
                "PRIMARY KEY(sessionId, `key`))"
        )
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sessions ADD COLUMN title TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS global_risk (" +
                "id INTEGER NOT NULL PRIMARY KEY, " +
                "riskPaused INTEGER NOT NULL, " +
                "riskReason TEXT, " +
                "updatedAt INTEGER NOT NULL)"
        )
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN reasoningContent TEXT")
        db.execSQL("ALTER TABLE messages ADD COLUMN reasoningDurationMs INTEGER")
        db.execSQL("ALTER TABLE messages ADD COLUMN reasoningAttempted INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS message_attachments (" +
                "id TEXT NOT NULL PRIMARY KEY, " +
                "sessionId TEXT NOT NULL, " +
                "messageId TEXT, " +
                "kind TEXT NOT NULL, " +
                "name TEXT NOT NULL, " +
                "mime TEXT NOT NULL, " +
                "size INTEGER NOT NULL, " +
                "localPath TEXT NOT NULL, " +
                "extractedText TEXT, " +
                "createdAt INTEGER NOT NULL)"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS index_message_attachments_sessionId ON message_attachments(sessionId)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_message_attachments_messageId ON message_attachments(messageId)")
    }
}

@Database(
    entities = [
        AttachmentEntity::class,
        SessionEntity::class,
        TurnEntity::class,
        MessageEntity::class,
        ToolTraceEntity::class,
        TodoEntity::class,
        NoteEntity::class,
        PhoneActionStateEntity::class,
        PhoneActionCooldownEntity::class,
        GlobalRiskEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class HarnessDatabase : RoomDatabase() {
    abstract fun dao(): HarnessDao

    companion object {
        fun build(context: Context): HarnessDatabase =
            Room.databaseBuilder(context.applicationContext, HarnessDatabase::class.java, "agent_harness.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
    }
}

class RoomHarnessStore(private val db: HarnessDatabase) : HarnessStore {
    private val dao get() = db.dao()

    override suspend fun latestSessionId(): String? = dao.latestSessionId()

    override suspend fun listSessions(): List<SessionEntity> = dao.listSessions()

    override suspend fun firstUserMessage(sessionId: String): String? = dao.firstUserMessage(sessionId)

    override suspend fun searchSessionSnippets(query: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        dao.searchMessages(query).forEach { row -> if (!out.containsKey(row.sessionId)) out[row.sessionId] = row.content }
        return out
    }

    override suspend fun renameSession(sessionId: String, title: String) = dao.renameSession(sessionId, title)

    override suspend fun deleteSession(sessionId: String) = db.withTransaction {
        dao.deleteAttachments(sessionId)
        dao.deleteMessages(sessionId)
        dao.deleteTraces(sessionId)
        dao.deleteSessionTodos(sessionId)
        dao.deleteTurns(sessionId)
        dao.deletePhoneState(sessionId)
        dao.deletePhoneCooldowns(sessionId)
        dao.deleteSessionRow(sessionId)
    }

    override suspend fun clearAllSessions() = db.withTransaction {
        dao.deleteAllAttachments()
        dao.deleteAllMessages()
        dao.deleteAllTraces()
        dao.deleteAllTodos()
        dao.deleteAllTurns()
        dao.deleteAllPhoneStates()
        dao.deleteAllPhoneCooldowns()
        dao.deleteAllSessionRows()
    }

    override suspend fun getGlobalRisk(): GlobalRiskEntity? = dao.globalRisk()

    override suspend fun upsertGlobalRisk(state: GlobalRiskEntity) = dao.upsertGlobalRisk(state)

    override suspend fun clearPhoneRiskPauses() = db.withTransaction {
        dao.clearGlobalRisk()
        dao.clearSessionRiskPauses()
    }

    override suspend fun loadSnapshot(sessionId: String): HarnessSnapshot? {
        val session = dao.session(sessionId) ?: return null
        val turn = dao.activeTurn(sessionId)
            ?: dao.turn(session.activeTurnId.orEmpty())
            ?: return null
        return HarnessSnapshot(
            session = session,
            turn = turn,
            messages = dao.sessionMessages(sessionId),
            traces = dao.sessionTraces(sessionId),
            todos = dao.todos(sessionId),
        )
    }

    override suspend fun createSession(settings: RuntimeSettings, now: Long): HarnessSnapshot =
        db.withTransaction {
            val session = SessionEntity(
                id = java.util.UUID.randomUUID().toString(),
                mode = "EXECUTE",
                status = SessionStatus.IDLE,
                iterationLimit = settings.iterationLimit.coerceIn(1, 16),
                modelName = settings.modelName,
                updatedAt = now,
                title = "新对话",
            )
            val turn = TurnEntity(
                id = java.util.UUID.randomUUID().toString(),
                sessionId = session.id,
                turnIndex = 0,
                status = TurnStatus.OPEN,
                startedAt = now,
                updatedAt = now,
            )
            val updated = session.copy(activeTurnId = turn.id)
            dao.upsertSession(updated)
            dao.upsertTurn(turn)
            HarnessSnapshot(updated, turn, emptyList(), emptyList(), emptyList())
        }

    override suspend fun saveSession(session: SessionEntity) = dao.upsertSession(session)

    override suspend fun saveTurn(turn: TurnEntity) = dao.upsertTurn(turn)

    override suspend fun appendMessage(message: MessageEntity): MessageEntity = db.withTransaction {
        val seq = dao.maxSeq(message.sessionId) + 1
        val withSeq = message.copy(seq = seq)
        dao.insertMessage(withSeq)
        withSeq
    }

    override suspend fun updateMessage(message: MessageEntity) = dao.updateMessage(message)

    override suspend fun upsertTrace(trace: ToolTraceEntity) = dao.upsertTrace(trace)

    override suspend fun getTraces(sessionId: String, turnId: String): List<ToolTraceEntity> =
        dao.traces(sessionId, turnId)

    override suspend fun getMessages(sessionId: String, turnId: String): List<MessageEntity> =
        dao.messages(sessionId, turnId)

    override suspend fun upsertTodos(todos: List<TodoEntity>) = dao.upsertTodos(todos)

    override suspend fun countTodos(sessionId: String): Int = dao.countTodos(sessionId)

    override suspend fun supersedeTurn(sessionId: String, turnId: String, newTurn: TurnEntity) =
        db.withTransaction {
            val now = System.currentTimeMillis()
            dao.supersedeMessages(turnId)
            dao.supersedeTraces(turnId, now)
            dao.supersedeTurn(turnId, now)
            dao.upsertTurn(newTurn)
            dao.upsertSession(dao.session(sessionId)!!.copy(activeTurnId = newTurn.id, updatedAt = now))
        }

    override suspend fun readNotes(): List<NoteEntity> = dao.readNotes()

    override suspend fun findNoteByToolCallId(toolCallId: String): NoteEntity? =
        dao.findNoteByToolCallId(toolCallId)

    override suspend fun writeNote(title: String, body: String, toolCallId: String, now: Long): NoteEntity =
        db.withTransaction {
            dao.findNoteByToolCallId(toolCallId)
                ?: NoteEntity(
                    id = java.util.UUID.randomUUID().toString(),
                    title = title,
                    body = body,
                    sourceToolCallId = toolCallId,
                    updatedAt = now,
                ).also { dao.upsertNote(it) }
        }

    override suspend fun getPhoneActionState(sessionId: String): PhoneActionStateEntity? =
        dao.phoneActionState(sessionId)

    override suspend fun upsertPhoneActionState(state: PhoneActionStateEntity) =
        dao.upsertPhoneActionState(state)

    override suspend fun getCooldown(sessionId: String, key: String): Long? =
        dao.cooldown(sessionId, key)

    override suspend fun upsertCooldown(sessionId: String, key: String, lastAt: Long) =
        dao.upsertCooldown(PhoneActionCooldownEntity(sessionId, key, lastAt))

    override suspend fun listAttachments(sessionId: String): List<AttachmentEntity> = dao.attachments(sessionId)

    override suspend fun upsertAttachment(attachment: AttachmentEntity) = dao.upsertAttachment(attachment)

    override suspend fun updateAttachment(attachment: AttachmentEntity) = dao.updateAttachment(attachment)

    override suspend fun deleteAttachment(id: String) = dao.deleteAttachmentById(id)
}
