package com.deepseek.android.harness

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.deepseek.android.harness.data.HarnessDatabase
import com.deepseek.android.harness.data.MIGRATION_1_2
import com.deepseek.android.harness.data.MIGRATION_2_3
import com.deepseek.android.harness.data.MIGRATION_3_4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real SQLite migration v1 -> v3 on device/emulator via MigrationTestHelper. */
@RunWith(AndroidJUnit4::class)
class RoomMigrationInstrumentedTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        HarnessDatabase::class.java,
    )

    @Test
    fun migrateV1ToV4PreservesExistingRowsAndAddsReasoningAndAttachmentTables() {
        val dbName = "agent_harness_migration_test.db"
        helper.createDatabase(dbName, 1).use { db ->
            db.execSQL("INSERT INTO sessions VALUES ('s1','PLAN','IDLE',3,8,'deepseek-chat','t1',100)")
            db.execSQL("INSERT INTO turns VALUES ('t1','s1',0,2,'OPEN',100,100)")
            db.execSQL("INSERT INTO messages VALUES ('m1','s1','t1',1,'user','write a note',NULL,NULL,1,'COMPLETE',100)")
            db.execSQL("INSERT INTO tool_traces VALUES ('c1','s1','t1','write_note','{\"title\":\"a\"}','SUCCEEDED','ALLOWED_ONCE','{\"ok\":true}',NULL,100,100)")
            db.execSQL("INSERT INTO todos VALUES ('td1','s1',0,'step one','DONE',NULL,100)")
            db.execSQL("INSERT INTO notes VALUES ('n1','a','body','c1',100)")
        }

        val migrated = helper.runMigrationsAndValidate(dbName, 4, true, MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
        migrated.use { db ->
            val session = db.query("SELECT status, iterationCount, activeTurnId, title FROM sessions WHERE id='s1'")
            session.use {
                assertEquals(true, it.moveToFirst())
                assertEquals("IDLE", it.getString(0))
                assertEquals(3, it.getInt(1))
                assertEquals("t1", it.getString(2))
                assertNull(it.getString(3))
            }
            val trace = db.query("SELECT state, approvalState, source, targetLabel, approvalSummary FROM tool_traces WHERE id='c1'")
            trace.use {
                assertEquals(true, it.moveToFirst())
                assertEquals("SUCCEEDED", it.getString(0))
                assertEquals("ALLOWED_ONCE", it.getString(1))
                assertEquals("LOCAL", it.getString(2))
                assertNull(it.getString(3))
                assertNull(it.getString(4))
            }
            db.query("SELECT id FROM todos WHERE sessionId='s1'").use { assertEquals(1, it.count) }
            db.query("SELECT id FROM notes WHERE sourceToolCallId='c1'").use { assertEquals(1, it.count) }
            db.query("SELECT * FROM phone_action_state").use { assertEquals(0, it.count) }
            db.query("SELECT * FROM phone_action_cooldowns").use { assertEquals(0, it.count) }
            db.query("SELECT * FROM global_risk").use { assertEquals(0, it.count) }
            // v3 -> v4: reasoning columns on messages and chat attachment metadata table.
            db.query("SELECT reasoningContent, reasoningDurationMs, reasoningAttempted FROM messages WHERE id='m1'").use {
                assertEquals(true, it.moveToFirst())
                assertNull(it.getString(0))
                assertTrue(it.isNull(1))
                assertEquals(0, it.getInt(2))
            }
            db.query("SELECT * FROM message_attachments").use { assertEquals(0, it.count) }
        }
    }
}
