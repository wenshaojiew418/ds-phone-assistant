package com.deepseek.android.harness

import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.harness.PipelineDecision
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolPipeline
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.phone.ClickStage
import com.deepseek.android.harness.phone.NodeResolver
import com.deepseek.android.harness.phone.PhoneActionBackend
import com.deepseek.android.harness.phone.PhoneActionController
import com.deepseek.android.harness.phone.PhoneActionRequest
import com.deepseek.android.harness.phone.Resolution
import com.deepseek.android.harness.phone.ScreenNode
import com.deepseek.android.harness.phone.ScreenSnapshot
import com.deepseek.android.harness.phone.ShizukuBackend
import com.deepseek.android.harness.phone.TapTarget
import com.deepseek.android.harness.phone.buildPhoneActionTools
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneActionTest {
    private class FakeBackend(
        var screen: ScreenSnapshot,
        var failAfterClick: Boolean = false,
    ) : PhoneActionBackend {
        override val id = "fake-accessibility"
        override val available = true
        val performed = mutableListOf<PhoneActionRequest>()
        override suspend fun readScreen(): Result<ScreenSnapshot> = Result.success(screen)
        override suspend fun perform(request: PhoneActionRequest): Result<String> {
            performed += request
            if (failAfterClick && screen.riskMatch() != null) return Result.failure(IllegalStateException("blocked"))
            return Result.success("OK")
        }
    }

    private val healthyNodes = listOf(
        ScreenNode(0, text = "Save", resourceId = "btn_save", bounds = "10,20,100,60", clickable = true),
        ScreenNode(1, text = "Label", resourceId = "lbl", bounds = "10,70,100,110", clickable = false, parentIndex = 2),
        ScreenNode(2, resourceId = "row", bounds = "0,60,200,120", clickable = true),
        ScreenNode(3, text = "Plain", resourceId = "plain", bounds = "10,130,90,170", clickable = false),
    )

    private fun env(
        pkg: String = "com.example.demo",
        allowlist: Set<String> = emptySet(),
        now: () -> Long = { 1_000L },
    ): Triple<InMemoryHarnessStore, FakeSettingsRepository, FakeBackend> {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(
            RuntimeSettings(phoneComplianceAccepted = true, phoneAllowlist = allowlist),
        )
        val backend = FakeBackend(ScreenSnapshot(pkg, healthyNodes))
        return Triple(store, settings, backend)
    }

    private fun tap(args: String = "{\"resourceId\":\"btn_save\"}") = ToolCallSpec("p1", "tap_node", args)

    @Test
    fun strictDegradationOrderNeverGuessClicks() {
        val exact = NodeResolver.resolve(healthyNodes, TapTarget(resourceId = "btn_save"))
        assertTrue(exact is Resolution.Click && exact.stage == ClickStage.EXACT_NODE)

        val ancestor = NodeResolver.resolve(healthyNodes, TapTarget(text = "Label"))
        assertTrue(ancestor is Resolution.Click && ancestor.stage == ClickStage.CLICKABLE_ANCESTOR)
        assertEquals(2, (ancestor as Resolution.Click).nodeIndex)

        val gesture = NodeResolver.resolve(healthyNodes, TapTarget(resourceId = "plain"))
        assertTrue(gesture is Resolution.Click && gesture.stage == ClickStage.COORDINATE_GESTURE)

        assertEquals(Resolution.NotFound, NodeResolver.resolve(healthyNodes, TapTarget(text = "Missing")))
    }

    @Test
    fun rateLimitAndActionCountSurviveProcessRestart() = runTest {
        val (store, settings, backend) = env()
        val sessionId = "sess-phone"
        var clock = 1_000L
        val c1 = PhoneActionController(store, settings, backend) { clock }

        val first = c1.tapNode(sessionId, JSONObject("{\"resourceId\":\"btn_save\"}"))
        assertTrue(first.getBoolean("ok"))
        assertEquals(ClickStage.EXACT_NODE.name, first.getString("stage"))
        assertEquals(1, store.getPhoneActionState(sessionId)!!.actionCount)
        assertEquals(1, backend.performed.size)

        // Simulate process death: brand-new controller, same persisted store/settings, 100ms later.
        clock += 100L
        val c2 = PhoneActionController(store, settings, backend) { clock }
        val tooFast = c2.tapNode(sessionId, JSONObject("{\"resourceId\":\"btn_save\"}"))
        assertEquals("RATE_LIMITED", tooFast.getString("code"))
        assertEquals(1, backend.performed.size)

        // 900ms later: package cooldown satisfied, but same-control 10s window still blocks.
        clock += 800L
        val duplicate = c2.tapNode(sessionId, JSONObject("{\"resourceId\":\"btn_save\"}"))
        assertEquals("DUPLICATE_TAP_BLOCKED", duplicate.getString("code"))
        assertEquals(1, backend.performed.size)
        assertEquals(1, store.getPhoneActionState(sessionId)!!.actionCount)

        // Action budget persists at 30 across restart.
        store.upsertPhoneActionState(store.getPhoneActionState(sessionId)!!.copy(actionCount = 30))
        clock += 10_000L
        val c3 = PhoneActionController(store, settings, backend) { clock }
        val exceeded = c3.tapNode(sessionId, JSONObject("{\"resourceId\":\"btn_save\"}"))
        assertEquals("ACTION_LIMIT_EXCEEDED", exceeded.getString("code"))
        assertTrue(exceeded.getBoolean("pauseTurn"))
        assertEquals(1, backend.performed.size)
    }

    @Test
    fun riskTextFreezesTurnAndPersistsAcrossRestart() = runTest {
        val (store, settings, backend) = env()
        val sessionId = "sess-risk"
        val c1 = PhoneActionController(store, settings, backend)
        backend.screen = ScreenSnapshot("com.example.demo", listOf(ScreenNode(0, text = "环境异常", clickable = false)))
        val risky = c1.readScreen(sessionId)
        assertEquals("RISK_DETECTED_PAUSED", risky.getString("code"))
        assertTrue(risky.getBoolean("pauseTurn"))
        assertTrue(store.getPhoneActionState(sessionId)!!.riskPaused)

        // Screen is now clean, but persisted circuit breaker must prevent bypass after restart.
        backend.screen = ScreenSnapshot("com.example.demo", healthyNodes)
        val c2 = PhoneActionController(store, settings, backend)
        val stillPaused = c2.tapNode(sessionId, JSONObject("{\"resourceId\":\"btn_save\"}"))
        assertEquals("RISK_DETECTED_PAUSED", stillPaused.getString("code"))
        assertEquals(0, backend.performed.size)
    }

    @Test
    fun financialPackageRequiresExplicitAllowlist() = runTest {
        val (store, settings, backend) = env(pkg = "com.bank.demo")
        val controller = PhoneActionController(store, settings, backend)
        val blocked = controller.tapNode("s", JSONObject("{\"resourceId\":\"btn_save\"}"))
        assertEquals("PACKAGE_NOT_ALLOWED", blocked.getString("code"))
        assertEquals(0, backend.performed.size)

        settings.savePhoneAllowlist(setOf("com.bank.demo"))
        val allowed = controller.tapNode("s", JSONObject("{\"resourceId\":\"btn_save\"}"))
        assertTrue(allowed.getBoolean("ok"))
        assertEquals(1, backend.performed.size)
    }

    @Test
    fun shizukuBackendIsInterfaceOnly() = runTest {
        val backend = ShizukuBackend()
        assertFalse(backend.available)
        assertTrue(backend.readScreen().isFailure)
        assertTrue(backend.perform(PhoneActionRequest.GlobalAction("HOME")).isFailure)
    }

    @Test
    fun phoneApprovalRejectionUsesUnifiedFormatAndBlocksAction() = runTest {
        val (store, settings, backend) = env()
        val snap = store.createSession(RuntimeSettings(), 1L)
        val controller = PhoneActionController(store, settings, backend)
        val tools = buildToolRegistry(store, now = { 2L }, extraTools = buildPhoneActionTools(controller))
        val pipeline = ToolPipeline(tools, store) { 2L }
        val call = tap()
        assertTrue(pipeline.run(call, snap.session.id, snap.turn.id) is PipelineDecision.WaitingApproval)
        assertEquals("PHONE_ACTION", store.traces["p1"]?.source)
        assertTrue(store.traces["p1"]?.approvalSummary?.contains("风控") == true)
        val rejected = pipeline.run(call, snap.session.id, snap.turn.id, store.traces["p1"]!!.copy(state = TraceState.REJECTED))
        val body = JSONObject((rejected as PipelineDecision.Rejected).resultJson)
        assertEquals(2, body.length())
        assertFalse(body.getBoolean("approved"))
        assertEquals("APPROVAL_REJECTED", body.getString("code"))
        assertEquals(0, backend.performed.size)
    }
}
