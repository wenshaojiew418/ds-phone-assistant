package com.deepseek.android.harness

import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SecretKeys
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.harness.PipelineDecision
import com.deepseek.android.harness.harness.RemoteCapability
import com.deepseek.android.harness.harness.RemoteEvent
import com.deepseek.android.harness.harness.RemoteTarget
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolPipeline
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.remote.DoubaoAdapter
import com.deepseek.android.harness.remote.OkHttpRelayTransport
import com.deepseek.android.harness.remote.RelayTransport
import com.deepseek.android.harness.remote.SecretRedactor
import com.deepseek.android.harness.remote.WorkBuddyAdapter
import com.deepseek.android.harness.remote.WorkBuddyBlockReason
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Phase2Batch2Test {
    private class FakeRelay(
        var caps: List<RemoteCapability> = emptyList(),
    ) : RelayTransport {
        val calls = mutableListOf<ToolCallSpec>()
        var invoked = false
        override suspend fun getCapabilities(token: String): Result<List<RemoteCapability>> = Result.success(caps)
        override suspend fun invoke(token: String, call: ToolCallSpec): JSONObject {
            invoked = true
            calls += call
            return JSONObject().apply { put("ok", true); put("executedOn", "doubao-proxy") }
        }
        override fun subscribeEvents(token: String, onEvent: (RemoteEvent) -> Unit) = null
        override fun close() = Unit
    }

    @Test
    fun workBuddyBlockedWhenUnconfiguredAndOn401403NetworkError() = runTest {
        val settings = FakeSettingsRepository(
            RuntimeSettings(workbuddyBaseUrl = "", workbuddyAuthMode = ""),
            mutableMapOf(),
        )
        val adapter = WorkBuddyAdapter(settings) { _, _, _ -> Result.success(Unit) }
        assertEquals(WorkBuddyBlockReason.NOT_CONFIGURED, adapter.status().reason)
        assertTrue(adapter.status().uiText().contains("BLOCKED"))
        assertTrue(adapter.status().uiText().contains("待用户提供控制面凭证"))
        assertFalse(adapter.enabled)
        assertTrue(adapter.capabilities().isFailure)
        assertTrue(adapter.toolDefinitions().getOrThrow().isEmpty())
        assertEquals("WORKBUDDY_NOT_CONFIGURED", adapter.invoke(ToolCallSpec("w0", "x", "{}")).getString("code"))

        // Bearer mode without token -> BLOCKED, probe must not be called
        settings.saveWorkbuddy("https://wb.example.com", "BEARER")
        assertEquals(WorkBuddyBlockReason.TOKEN_MISSING, adapter.status().reason)
        assertEquals(SecretKeys.WORKBUDDY_TOKEN, "workbuddy_token")

        settings.saveSecret(SecretKeys.WORKBUDDY_TOKEN, "WB_SECRET_TOKEN")
        val adapter401 = WorkBuddyAdapter(settings) { _, _, _ -> Result.failure(IllegalStateException("401")) }
        assertEquals(WorkBuddyBlockReason.AUTH_401, adapter401.status().reason)
        assertTrue(adapter401.status().uiText().contains("401"))
        assertEquals("WORKBUDDY_HTTP_401", adapter401.invoke(ToolCallSpec("w1", "x", "{}")).getString("code"))

        val adapter403 = WorkBuddyAdapter(settings) { _, _, _ -> Result.failure(IllegalStateException("403")) }
        assertEquals(WorkBuddyBlockReason.AUTH_403, adapter403.status().reason)
        assertEquals("WORKBUDDY_HTTP_403", adapter403.invoke(ToolCallSpec("w2", "x", "{}")).getString("code"))

        val adapterNet = WorkBuddyAdapter(settings) { _, _, _ ->
            Result.failure(IllegalStateException("NETWORK_ERROR: http://host/status?token=WB_SECRET_TOKEN"))
        }
        assertEquals(WorkBuddyBlockReason.NETWORK_ERROR, adapterNet.status().reason)
        assertFalse(adapterNet.status().detail.contains("WB_SECRET_TOKEN"))
        // No UI automation fallback: capabilities always fail while BLOCKED
        assertTrue(adapterNet.capabilities().isFailure)
        assertTrue(adapterNet.toolDefinitions().getOrThrow().isEmpty())
    }

    @Test
    fun doubaoDisabledByDefaultAndApprovalChainWhenEnabled() = runTest {
        val relay = FakeRelay(caps = listOf(RemoteCapability("summarize", "Summarize", JSONObject().apply { put("type", "object") })))
        val settings = FakeSettingsRepository(RuntimeSettings())
        val adapter = DoubaoAdapter(settings) { relay }

        assertEquals("DOUBAO_DISABLED", adapter.status().code)
        assertFalse(adapter.enabled)
        assertTrue(adapter.capabilities().isFailure)
        assertTrue(adapter.toolDefinitions().getOrThrow().isEmpty())
        assertEquals("DOUBAO_DISABLED", adapter.invoke(ToolCallSpec("d0", "summarize", "{}")).getString("code"))
        assertFalse(relay.invoked)

        settings.saveDoubao(true, "")
        assertEquals("DOUBAO_PROXY_MISSING", adapter.status().code)

        settings.saveDoubao(true, "http://8.8.8.8:9000")
        assertEquals("DOUBAO_PROXY_INVALID", adapter.status().code)

        settings.saveDoubao(true, "http://192.168.1.9:9000")
        val status = adapter.status()
        assertTrue(status.enabled)
        assertEquals("OK", status.code)
        val defs = adapter.toolDefinitions().getOrThrow()
        assertEquals(1, defs.size)
        val def = defs.first()
        assertEquals("remote_doubao_summarize", def.name)
        assertTrue(def.requiresApproval)
        assertEquals("REMOTE:doubao", def.source)

        val store = InMemoryHarnessStore()
        val snap = store.createSession(RuntimeSettings(), 1L)
        val pipeline = ToolPipeline(buildToolRegistry(store, now = { 2L }, extraTools = defs), store) { 2L }
        val call = ToolCallSpec("d1", def.name, "{\"text\":\"hello\"}")
        assertTrue(pipeline.run(call, snap.session.id, snap.turn.id) is PipelineDecision.WaitingApproval)
        assertEquals("REMOTE:doubao", store.traces["d1"]?.source)
        assertFalse(relay.invoked)

        val rejected = pipeline.run(call, snap.session.id, snap.turn.id, store.traces["d1"]!!.copy(state = TraceState.REJECTED))
        assertTrue(rejected is PipelineDecision.Rejected)
        val body = JSONObject((rejected as PipelineDecision.Rejected).resultJson)
        assertEquals(2, body.length())
        assertFalse(body.getBoolean("approved"))
        assertEquals("APPROVAL_REJECTED", body.getString("code"))
        assertFalse(relay.invoked)

        val approved = pipeline.run(call, snap.session.id, snap.turn.id, store.traces["d1"]!!.copy(state = TraceState.APPROVED))
        assertTrue(approved is PipelineDecision.Executed)
        assertTrue(relay.invoked)
        assertEquals("d1", relay.calls.single().id)
        assertEquals("REMOTE:doubao", store.traces["d1"]?.source)
    }

    @Test
    fun wsTokenIsRedactedInUrlsAndErrorReports() {
        val token = "SUPER_SECRET_WS_TOKEN_32_BYTES"
        val raw = "http://pc-relay.harness.local:8787/events?token=$token"
        assertTrue(SecretRedactor.redactUrl(raw).contains("token=***"))
        assertFalse(SecretRedactor.redactUrl(raw).contains(token))
        assertFalse(SecretRedactor.redactUrl(raw).contains("events?token=SUPER"))
        assertFalse(SecretRedactor.redact("Authorization: Bearer $token", token).contains(token))
        assertFalse(SecretRedactor.redact("token=$token&x=1", token).contains(token))
    }

    @Test
    fun wsFailureEventNeverContainsTokenOrFullUrl() {
        val server = MockWebServer()
        server.start()
        val token = "WS_SECRET_TOKEN_NEVER_LOG"
        val transport = OkHttpRelayTransport("127.0.0.1", server.port, ipAllowed = { true })
        try {
            assertTrue(transport.eventsUrl(token).contains(token))
            val redacted = transport.redactedEventsUrl()
            assertTrue(redacted.contains("token=***"))
            assertFalse(redacted.contains(token))

            server.enqueue(MockResponse().setResponseCode(401))
            val latch = CountDownLatch(1)
            val events = mutableListOf<RemoteEvent>()
            transport.subscribeEvents(token) { event ->
                events += event
                latch.countDown()
            }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
            val err = events.first { it.type == "transport_error" }
            assertEquals("RELAY_WS_ERROR", err.payload.getString("code"))
            val msg = err.payload.getString("message")
            assertFalse(msg.contains(token))
            assertFalse(msg.contains("events?token="))
            assertFalse(msg.contains("pc-relay.harness.local"))
        } finally {
            transport.close()
            server.shutdown()
        }
    }

    @Test
    fun actualConnectedIpIsCheckedAgainstPrivatePolicy() = runBlocking {
        val server = MockWebServer()
        server.start()
        val transport = OkHttpRelayTransport("127.0.0.1", server.port)
        try {
            val caps = transport.getCapabilities("TOKEN")
            assertTrue(caps.isFailure)
            assertEquals("RELAY_NON_PRIVATE_CONNECTION", caps.exceptionOrNull()?.message)
            val invoke = transport.invoke("TOKEN", ToolCallSpec("p1", "echo", "{}"))
            assertEquals("RELAY_NON_PRIVATE_CONNECTION", invoke.getString("code"))
            assertEquals(0, server.requestCount)
        } finally {
            transport.close()
            server.shutdown()
        }
    }
}
