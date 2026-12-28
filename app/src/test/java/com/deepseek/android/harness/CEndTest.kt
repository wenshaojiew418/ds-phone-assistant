package com.deepseek.android.harness

import com.deepseek.android.harness.data.MessageEntity
import com.deepseek.android.harness.data.MessageStatus
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SessionStatus
import com.deepseek.android.harness.data.TodoEntity
import com.deepseek.android.harness.data.TodoStatus
import com.deepseek.android.harness.data.TurnStatus
import com.deepseek.android.harness.harness.HarnessKernel
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.llm.OkHttpDeepSeekClient
import com.deepseek.android.harness.phone.PhoneActionBackend
import com.deepseek.android.harness.phone.PhoneActionController
import com.deepseek.android.harness.phone.PhoneActionRequest
import com.deepseek.android.harness.phone.ScreenNode
import com.deepseek.android.harness.phone.ScreenSnapshot
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** TASK 24/25: multi-session lifecycle, global safety lock, connection test, accessibility gate. */
class CEndTest {
    private class Fixture(
        val store: InMemoryHarnessStore,
        val settings: FakeSettingsRepository,
        val llm: ScriptedLlmClient,
        val kernel: HarnessKernel,
    )

    private fun chatHarness(vararg replies: String): Fixture {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", iterationLimit = 8))
        val llm = ScriptedLlmClient(replies.map { Result.success(com.deepseek.android.harness.harness.LlmReply(it, emptyList())) })
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store, now = { 10L })) { 10L }
        return Fixture(store, settings, llm, kernel)
    }

    @Test
    fun newSessionIsolatesMessagesTodosAndAutoTitlesFromFirstUserMessage() = runTest {
        val f = chatHarness("answer one", "answer two")
        val first = f.kernel.submit("帮我整理明天的行程")
        val firstId = first.snapshot.session.id
        assertEquals("帮我整理明天的行程", f.store.sessions[firstId]!!.title)
        f.store.upsertTodos(listOf(TodoEntity("td1", firstId, 0, "订车票", "PENDING", updatedAt = 1L)))

        val fresh = f.kernel.newSession()
        val secondId = fresh.snapshot.session.id
        assertNotEquals(firstId, secondId)
        assertEquals("新对话", fresh.snapshot.session.title)
        assertTrue(fresh.snapshot.messages.isEmpty())
        assertTrue(fresh.snapshot.todos.isEmpty())
        assertEquals(2, f.store.sessions.size)

        val second = f.kernel.submit("第二条对话")
        assertEquals("第二条对话", f.store.sessions[secondId]!!.title)
        assertTrue(second.snapshot.messages.any { it.content == "第二条对话" })
        assertFalse(second.snapshot.messages.any { it.content == "帮我整理明天的行程" })
    }

    @Test
    fun switchSessionLoadsItsOwnMessagesAndTodos() = runTest {
        val f = chatHarness("first reply", "second reply")
        val first = f.kernel.submit("第一个任务")
        val firstId = first.snapshot.session.id
        f.store.upsertTodos(listOf(TodoEntity("td1", firstId, 0, "第一步", TodoStatus.IN_PROGRESS, updatedAt = 2L)))
        f.kernel.newSession()
        f.kernel.submit("第二个任务")

        val switched = f.kernel.switchSession(firstId)
        assertEquals(firstId, switched.snapshot.session.id)
        assertEquals("第一个任务", switched.snapshot.session.title)
        assertTrue(switched.snapshot.messages.any { it.content == "第一个任务" })
        assertTrue(switched.snapshot.messages.any { it.content == "first reply" })
        assertFalse(switched.snapshot.messages.any { it.content == "第二个任务" })
        assertEquals(1, switched.snapshot.todos.size)
        assertEquals("第一步", switched.snapshot.todos.single().title)
        assertEquals(firstId, f.kernel.currentState().snapshot.session.id)
    }

    @Test
    fun deleteSessionCascadesAndDeletingCurrentOpensFreshEmptyChat() = runTest {
        val f = chatHarness("one", "two", "three")
        val first = f.kernel.submit("会话一")
        val firstId = first.snapshot.session.id
        f.store.upsertTodos(listOf(TodoEntity("td1", firstId, 0, "任务", updatedAt = 1L)))
        val second = f.kernel.newSession()
        val secondId = second.snapshot.session.id
        f.kernel.submit("会话二")
        val third = f.kernel.newSession()
        val thirdId = third.snapshot.session.id
        f.kernel.submit("会话三")

        // Delete a non-current session: its rows are cascaded, current session stays put.
        val afterNonCurrent = f.kernel.deleteSession(firstId)
        assertEquals(thirdId, afterNonCurrent.snapshot.session.id)
        assertNull(f.store.sessions[firstId])
        assertTrue(f.store.messages.none { it.sessionId == firstId })
        assertTrue(f.store.todos.none { it.sessionId == firstId })
        assertTrue(f.store.turns.values.none { it.sessionId == firstId })

        // Delete the current session even while another history session exists: always opens a new empty chat.
        val afterCurrent = f.kernel.deleteSession(thirdId)
        val newId = afterCurrent.snapshot.session.id
        assertNotEquals(thirdId, newId)
        assertNotEquals(secondId, newId)
        assertNotNull(f.store.sessions[secondId])
        assertEquals(2, f.store.sessions.size)
        assertTrue(afterCurrent.snapshot.messages.isEmpty())
        assertEquals("新对话", afterCurrent.snapshot.session.title)
    }

    @Test
    fun switchingOrCreatingCancelsActiveCallAndPersistsPausedPartial() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val llm = ScriptedLlmClient(emptyList())
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store)) { 50L }
        val older = store.createSession(settings.settings, 1L)
        val current = store.createSession(settings.settings, 2L)
        store.saveSession(current.session.copy(status = SessionStatus.RUNNING))
        store.saveTurn(current.turn.copy(status = TurnStatus.RUNNING))
        store.appendMessage(
            MessageEntity(
                "partial", current.session.id, current.turn.id, 0, "assistant", "半截回复",
                null, null, false, MessageStatus.STREAMING, 3L,
            ),
        )

        val switched = kernel.switchSession(older.session.id)
        assertTrue("active OkHttp call must be cancelled before switching", llm.cancelled)
        assertEquals(SessionStatus.PAUSED, store.sessions[current.session.id]!!.status)
        assertEquals(MessageStatus.ERROR, store.messages.first { it.id == "partial" }.status)
        assertEquals(older.session.id, switched.snapshot.session.id)

        // New conversation from a running session does the same.
        val secondLlm = ScriptedLlmClient(emptyList())
        val f2Store = InMemoryHarnessStore()
        val f2 = HarnessKernel(f2Store, settings, secondLlm, buildToolRegistry(f2Store)) { 60L }
        val run = f2Store.createSession(settings.settings, 10L)
        f2Store.saveSession(run.session.copy(status = SessionStatus.RUNNING))
        f2Store.saveTurn(run.turn.copy(status = TurnStatus.RUNNING))
        val fresh = f2.newSession()
        assertTrue(secondLlm.cancelled)
        assertEquals(SessionStatus.PAUSED, f2Store.sessions[run.session.id]!!.status)
        assertNotEquals(run.session.id, fresh.snapshot.session.id)
    }

    @Test
    fun riskCircuitBreakerIsGlobalAndNotBypassedByNewSession() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(phoneComplianceAccepted = true))
        var screen = ScreenSnapshot("com.example.demo", listOf(ScreenNode(0, text = "环境异常")))
        val backend = object : PhoneActionBackend {
            override val id = "fake"
            override val available = true
            override suspend fun readScreen(): Result<ScreenSnapshot> = Result.success(screen)
            override suspend fun perform(request: PhoneActionRequest): Result<String> = Result.success("OK")
        }
        val controller = PhoneActionController(store, settings, backend) { 100L }
        val first = store.createSession(settings.settings, 1L)
        val risky = controller.readScreen(first.session.id)
        assertEquals("RISK_DETECTED_PAUSED", risky.getString("code"))
        assertTrue(store.getGlobalRisk()?.riskPaused == true)

        val llm = ScriptedLlmClient(emptyList())
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store)) { 200L }
        val fresh = kernel.newSession()
        val newSessionId = fresh.snapshot.session.id
        assertNotEquals(first.session.id, newSessionId)
        assertTrue("new session must still see the global risk lock", fresh.riskPaused)
        screen = ScreenSnapshot("com.example.demo", emptyList())
        val blockedAgain = controller.readScreen(newSessionId)
        assertEquals("RISK_DETECTED_PAUSED", blockedAgain.getString("code"))
        assertTrue(blockedAgain.getBoolean("pauseTurn"))
        // Explicit user reset is the only way to clear it.
        kernel.clearRiskPause()
        assertTrue(controller.readScreen(newSessionId).getBoolean("ok"))
    }

    @Test
    fun accessibilityDisabledRejectsPhoneActionWithPlainLanguage() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(phoneComplianceAccepted = true))
        val unavailable = object : PhoneActionBackend {
            override val id = "accessibility"
            override val available = false
            override suspend fun readScreen(): Result<ScreenSnapshot> = Result.failure(IllegalStateException("unbound"))
            override suspend fun perform(request: PhoneActionRequest): Result<String> = Result.failure(IllegalStateException("unbound"))
        }
        val controller = PhoneActionController(store, settings, unavailable)
        val result = controller.readScreen("s")
        assertFalse(result.getBoolean("ok"))
        assertEquals("ACCESSIBILITY_UNAVAILABLE", result.getString("code"))
        assertTrue(result.getString("message").contains("无障碍"))
    }

    @Test
    fun financialAllowlistDefaultsToDenyAndPersistsExplicitSelection() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(phoneComplianceAccepted = true))
        val backend = object : PhoneActionBackend {
            override val id = "fake"
            override val available = true
            override suspend fun readScreen(): Result<ScreenSnapshot> = Result.success(
                ScreenSnapshot("com.bank.demo", listOf(ScreenNode(0, text = "确定", clickable = true, bounds = "0,0,10,10", resourceId = "ok"))),
            )
            override suspend fun perform(request: PhoneActionRequest): Result<String> = Result.success("OK")
        }
        val before = PhoneActionController(store, settings, backend)
        assertEquals("PACKAGE_NOT_ALLOWED", before.tapNode("s", JSONObject("{\"resourceId\":\"ok\"}")).getString("code"))
        assertTrue(settings.load().phoneAllowlist.isEmpty())

        settings.savePhoneAllowlist(setOf("com.bank.demo"))
        // Simulated restart: new controller reads the same persisted settings.
        val after = PhoneActionController(store, settings, backend)
        assertTrue(after.tapNode("s", JSONObject("{\"resourceId\":\"ok\"}")).getBoolean("ok"))
        assertEquals(setOf("com.bank.demo"), settings.load().phoneAllowlist)
    }

    @Test
    fun renameAndClearAllSessionsWork() = runTest {
        val f = chatHarness("a", "b")
        f.kernel.submit("旧标题任务")
        val id = f.kernel.currentState().snapshot.session.id
        val renamed = f.kernel.renameSession(id, "  新标题  ")
        assertEquals("新标题", renamed.snapshot.session.title)
        assertEquals("新标题", f.store.sessions[id]!!.title)

        val cleared = f.kernel.clearAllSessions()
        assertEquals(1, f.store.sessions.size)
        assertNotEquals(id, cleared.snapshot.session.id)
        assertTrue(f.store.messages.isEmpty())
        assertTrue(f.store.todos.isEmpty())
        assertTrue(cleared.snapshot.messages.isEmpty())
    }

    @Test
    fun connectionTestCoversSuccessAuthModelTimeoutAndNetworkBranches() = runTest {
        val server = MockWebServer()
        server.start()
        val shortClient = OkHttpClient.Builder()
            .connectTimeout(400, TimeUnit.MILLISECONDS)
            .readTimeout(400, TimeUnit.MILLISECONDS)
            .callTimeout(800, TimeUnit.MILLISECONDS)
            .build()
        val client = OkHttpDeepSeekClient(testHttp = shortClient)
        val base = "http://127.0.0.1:${server.port}"
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("{\"choices\":[]}"))
            val ok = client.testConnection(base, "sk-test", "deepseek-chat")
            assertTrue(ok.ok)
            assertEquals("OK", ok.code)
            assertEquals("连接正常", ok.message)
            val req = server.takeRequest()
            assertEquals("/chat/completions", req.path)
            assertEquals("Bearer sk-test", req.getHeader("Authorization"))
            val body = JSONObject(req.body.readUtf8())
            assertEquals("deepseek-chat", body.getString("model"))
            assertEquals(1, body.getInt("max_tokens"))

            server.enqueue(MockResponse().setResponseCode(401).setBody("{\"error\":{\"message\":\"bad key\"}}"))
            val unauthorized = client.testConnection(base, "sk-bad", "deepseek-chat")
            assertFalse(unauthorized.ok)
            assertEquals("HTTP_401", unauthorized.code)
            assertTrue(unauthorized.message.contains("Key 无效"))
            assertTrue(unauthorized.detail.contains("401"))

            server.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
            val forbidden = client.testConnection(base, "sk-bad", "deepseek-chat")
            assertFalse(forbidden.ok)
            assertEquals("HTTP_403", forbidden.code)
            assertTrue(forbidden.message.contains("Key 无效"))

            server.enqueue(MockResponse().setResponseCode(404).setBody("{\"error\":{\"message\":\"model not found\"}}"))
            val missingModel = client.testConnection(base, "sk-test", "wrong-model")
            assertFalse(missingModel.ok)
            assertEquals("HTTP_404", missingModel.code)
            assertTrue(missingModel.message.contains("模型名不存在"))

            val noKey = client.testConnection(base, "", "deepseek-chat")
            assertFalse(noKey.ok)
            assertEquals("NO_API_KEY", noKey.code)

            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val timeout = client.testConnection(base, "sk-test", "deepseek-chat")
            assertFalse(timeout.ok)
            assertTrue("expected timeout, got ${timeout.code}", timeout.code == "TIMEOUT" || timeout.code == "NETWORK_ERROR")
            assertTrue(timeout.message.contains("网络") || timeout.message.contains("超时"))
        } finally {
            server.shutdown()
        }
        val offline = client.testConnection("http://127.0.0.1:1", "sk-test", "deepseek-chat")
        assertFalse(offline.ok)
        assertEquals("NETWORK_ERROR", offline.code)
        assertTrue(offline.message.contains("网络连接失败"))
    }
}
