package com.deepseek.android.harness

import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SecretKeys
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.harness.PipelineDecision
import com.deepseek.android.harness.harness.RemoteCapability
import com.deepseek.android.harness.harness.RemoteEvent
import com.deepseek.android.harness.harness.RemoteTarget
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.ToolErrors
import com.deepseek.android.harness.harness.ToolPipeline
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.remote.OkHttpRelayTransport
import com.deepseek.android.harness.remote.PcHarnessAdapter
import com.deepseek.android.harness.remote.PrivateIpPolicy
import com.deepseek.android.harness.remote.RelayAuthException
import com.deepseek.android.harness.remote.RelayTransport
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test

class Phase2ApprovalAndRelayTest {
    private class FakeTransport(
        var caps: List<RemoteCapability> = emptyList(),
        var authFail: Boolean = false,
    ) : RelayTransport {
        val tokens = mutableListOf<String>()
        val invocations = mutableListOf<ToolCallSpec>()
        override suspend fun getCapabilities(token: String): Result<List<RemoteCapability>> {
            tokens += token
            return if (authFail) Result.failure(RelayAuthException()) else Result.success(caps)
        }
        override suspend fun invoke(token: String, call: ToolCallSpec): JSONObject {
            tokens += token
            if (authFail) return ToolErrors.error("RELAY_AUTH_FAILED", "401")
            invocations += call
            return JSONObject().apply { put("ok", true); put("executedOn", "pc") }
        }
        override fun subscribeEvents(token: String, onEvent: (RemoteEvent) -> Unit): Job? = null
        override fun close() = Unit
    }

    private fun configuredSettings(token: String = "PSK-32-BYTES"): Pair<FakeSettingsRepository, FakeTransport> {
        val settings = FakeSettingsRepository(
            RuntimeSettings(apiKey = "k", pcRelayHost = "192.168.1.50", pcRelayPort = 8787),
            mutableMapOf(SecretKeys.PC_RELAY_TOKEN to token),
        )
        return settings to FakeTransport(
            caps = listOf(RemoteCapability("echo", "Echo text", JSONObject().apply { put("type", "object") })),
        )
    }

    @Test
    fun unifiedApprovalRejectionFormatHasOnlyApprovedAndCode() = runTest {
        val obj = ToolErrors.rejection()
        assertEquals(2, obj.length())
        assertFalse(obj.getBoolean("approved"))
        assertEquals("APPROVAL_REJECTED", obj.getString("code"))
        assertFalse(obj.has("ok"))
    }

    @Test
    fun remoteToolApprovalRejectionUsesUnifiedFormatAndWritesSource() = runTest {
        val (settings, transport) = configuredSettings()
        val adapter = PcHarnessAdapter(settings) { _, _ -> transport }
        val defs = adapter.toolDefinitions().getOrThrow()
        assertEquals(1, defs.size)
        val def = defs.first()
        assertTrue(def.requiresApproval)
        assertEquals("REMOTE:pc-harness", def.source)
        assertEquals("电脑端 DeepSeek Harness", def.targetLabel)
        assertNotNull(def.approvalSummary)

        val store = InMemoryHarnessStore()
        val snap = store.createSession(RuntimeSettings(), 1L)
        val pipeline = ToolPipeline(buildToolRegistry(store, now = { 2L }, extraTools = defs), store) { 2L }
        val call = ToolCallSpec("rc1", def.name, "{\"text\":\"hi\"}")
        assertTrue(pipeline.run(call, snap.session.id, snap.turn.id) is PipelineDecision.WaitingApproval)
        assertEquals("REMOTE:pc-harness", store.traces["rc1"]?.source)
        assertEquals("电脑端 DeepSeek Harness", store.traces["rc1"]?.targetLabel)
        assertEquals(0, transport.invocations.size)

        val rejected = pipeline.run(call, snap.session.id, snap.turn.id, store.traces["rc1"]!!.copy(state = TraceState.REJECTED))
        assertTrue(rejected is PipelineDecision.Rejected)
        val body = JSONObject((rejected as PipelineDecision.Rejected).resultJson)
        assertEquals(2, body.length())
        assertFalse(body.getBoolean("approved"))
        assertEquals("APPROVAL_REJECTED", body.getString("code"))
        assertEquals(0, transport.invocations.size)

        val approved = pipeline.run(call, snap.session.id, snap.turn.id, store.traces["rc1"]!!.copy(state = TraceState.APPROVED))
        assertTrue(approved is PipelineDecision.Executed)
        assertEquals(1, transport.invocations.size)
        assertEquals("rc1", transport.invocations.first().id)
        assertEquals("echo", transport.invocations.first().name)
        assertEquals("REMOTE:pc-harness", store.traces["rc1"]?.source)
        assertTrue(transport.tokens.all { it == "PSK-32-BYTES" })
    }

    @Test
    fun relayAuthFailureFailsClosed() = runTest {
        val (settings, transport) = configuredSettings()
        transport.authFail = true
        val adapter = PcHarnessAdapter(settings) { _, _ -> transport }
        assertTrue(adapter.capabilities().isFailure)
        assertEquals("RELAY_AUTH_FAILED", adapter.capabilities().exceptionOrNull()?.message)
        val result = adapter.invoke(ToolCallSpec("rc2", "echo", "{}"))
        assertEquals("RELAY_AUTH_FAILED", result.getString("code"))
        assertEquals(0, transport.invocations.filter { it.id == "rc2" }.size)
    }

    @Test
    fun privateIpPolicyAllowsOnlyRfc1918() {
        assertTrue(PrivateIpPolicy.isRfc1918("10.0.0.1"))
        assertTrue(PrivateIpPolicy.isRfc1918("172.16.0.1"))
        assertTrue(PrivateIpPolicy.isRfc1918("172.31.255.254"))
        assertTrue(PrivateIpPolicy.isRfc1918("192.168.1.50"))
        assertFalse(PrivateIpPolicy.isRfc1918("172.32.0.1"))
        assertFalse(PrivateIpPolicy.isRfc1918("192.169.0.1"))
        assertFalse(PrivateIpPolicy.isRfc1918("8.8.8.8"))
        assertFalse(PrivateIpPolicy.isRfc1918("127.0.0.1"))
        assertFalse(PrivateIpPolicy.isRfc1918("10.0.0.256"))
        assertFalse(PrivateIpPolicy.isRfc1918("192.168.1.50.evil.com"))
        assertEquals("RELAY_NON_PRIVATE_HOST", PrivateIpPolicy.validate("8.8.8.8", 8787))
        assertNull(PrivateIpPolicy.validate("10.1.2.3", 8787))
    }

    @Test
    fun okHttpTransportSendsBearerAndFailsClosedOn401() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody(
                "{\"tools\":[{\"name\":\"echo\",\"description\":\"d\",\"parameters\":{\"type\":\"object\"}}]}",
            ))
            server.enqueue(MockResponse().setResponseCode(401))
            val transport = OkHttpRelayTransport("127.0.0.1", server.port, ipAllowed = { it == "127.0.0.1" })
            val caps = transport.getCapabilities("MY_TOKEN").getOrThrow()
            assertEquals(listOf("echo"), caps.map { it.name })
            val outcome = transport.invoke("MY_TOKEN", ToolCallSpec("id-9", "echo", "{\"a\":1}"))
            assertEquals("RELAY_AUTH_FAILED", outcome.getString("code"))

            val capReq = server.takeRequest()
            val invokeReq = server.takeRequest()
            assertEquals("Bearer MY_TOKEN", capReq.getHeader("Authorization"))
            assertEquals("Bearer MY_TOKEN", invokeReq.getHeader("Authorization"))
            val invokeBody = JSONObject(invokeReq.body.readUtf8())
            assertEquals("id-9", invokeBody.getString("id"))
            assertEquals("echo", invokeBody.getString("tool"))
            transport.close()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun networkSecurityConfigDeniesCleartextExceptRelayAlias() {
        val xml = java.io.File("src/main/res/xml/network_security_config.xml").readText()
        assertTrue(xml.contains("cleartextTrafficPermitted=\"false\""))
        assertTrue(xml.contains(PrivateIpPolicy.RELAY_HOST_ALIAS))
        assertFalse(xml.contains("*.*.*.*"))
    }
}
