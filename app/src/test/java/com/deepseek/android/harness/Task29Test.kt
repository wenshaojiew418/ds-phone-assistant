package com.deepseek.android.harness

import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SessionStatus
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.harness.ApprovalPolicy
import com.deepseek.android.harness.harness.DEFAULT_TOOL_TIMEOUT_MS
import com.deepseek.android.harness.harness.HarnessKernel
import com.deepseek.android.harness.harness.LlmException
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.PipelineDecision
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.ToolErrors
import com.deepseek.android.harness.harness.ToolPipeline
import com.deepseek.android.harness.harness.ToolRegistry
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.phone.AccessibilityStateCode
import com.deepseek.android.harness.phone.AccessibilityStatus
import com.deepseek.android.harness.phone.AccessibilityStatusResolver
import com.deepseek.android.harness.phone.ApprovalPresentation
import com.deepseek.android.harness.phone.PendingPhoneApproval
import com.deepseek.android.harness.phone.PhoneActionBackend
import com.deepseek.android.harness.phone.PhoneActionController
import com.deepseek.android.harness.phone.PhoneActionRequest
import com.deepseek.android.harness.phone.PhoneRuntimeCoordinator
import com.deepseek.android.harness.phone.PhoneRuntimePlatform
import com.deepseek.android.harness.phone.ScreenSnapshot
import com.deepseek.android.harness.phone.buildPhoneActionTools
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Task29Test {
    private open class BaseFakePlatform(val overlayGranted: Boolean) : PhoneRuntimePlatform {
        val events = mutableListOf<String>()
        var overlayRequest: PendingPhoneApproval? = null
        override fun canDrawOverlays(): Boolean = overlayGranted
        override fun startForegroundService() { events += "start_fgs" }
        override fun stopForegroundService() { events += "stop_fgs" }
        override fun showOverlayApproval(request: PendingPhoneApproval) {
            events += "show_overlay:${request.toolCallId}"
            overlayRequest = request
        }
        override fun hideOverlayApproval() { events += "hide_overlay"; overlayRequest = null }
        override fun showApprovalNotification(request: PendingPhoneApproval, notice: String) {
            events += "show_notif:${request.toolCallId}"
        }
        override fun cancelApprovalNotifications() { events += "cancel_notif" }
        override fun bringAppToFront() { events += "bring_app_front" }
    }

    @Test
    fun accessibilityFourStatesRequireBothSettingsAndBoundInstance() {
        val notEnabled = AccessibilityStatusResolver.resolve(false, false, false)
        assertEquals(AccessibilityStateCode.NOT_ENABLED, notEnabled.code)
        assertFalse(notEnabled.isReady)

        val restricted = AccessibilityStatusResolver.resolve(false, false, true)
        assertEquals(AccessibilityStateCode.RESTRICTED_SETTINGS, restricted.code)
        assertEquals("受限设置未允许", restricted.shortLabel)
        assertFalse(restricted.isReady)

        // Enabled in Settings (and even listed by AccessibilityManager) without onServiceConnected is NEVER ready.
        val enabledNotBound = AccessibilityStatusResolver.resolve(true, false, false)
        assertEquals(AccessibilityStateCode.ENABLED_NOT_BOUND, enabledNotBound.code)
        assertEquals("已启用但未绑定", enabledNotBound.shortLabel)
        assertFalse(enabledNotBound.isReady)

        val bound = AccessibilityStatusResolver.resolve(true, true, false)
        assertEquals(AccessibilityStateCode.BOUND, bound.code)
        assertTrue(bound.isReady)

        // Bound instance alone without Settings enablement still not READY.
        val weird = AccessibilityStatusResolver.resolve(false, true, false)
        assertFalse(weird.isReady)
    }

    @Test
    fun toolTimeoutReturnsStructuredErrorAndSubsequentUserMessageStartsNewTurn() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val slow = ToolDefinition(
            name = "slow_read_screen",
            description = "hangs",
            parameters = JSONObject("{\"type\":\"object\"}"),
            requiresApproval = false,
            execute = { _, _, _ -> delay(60_000L); JSONObject().put("ok", true) },
        )
        val registry = buildToolRegistry(store, extraTools = listOf(slow))
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("", listOf(ToolCallSpec("t1", "slow_read_screen", "{}")))),
            Result.failure(LlmException("TIMEOUT", "llm timed out after tool")),
            Result.success(LlmReply("已收到，重新开始处理", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, registry, toolTimeoutMs = 100L) { System.currentTimeMillis() }

        val failed = kernel.submit("帮我操作一下")
        assertEquals(SessionStatus.ERROR, failed.snapshot.session.status)
        assertNotNull(failed.lastError)
        assertTrue(failed.lastError!!.contains("TIMEOUT"))
        assertFalse(failed.driverRunning)
        val timedOutTrace = store.traces["t1"]!!
        assertEquals(TraceState.FAILED, timedOutTrace.state)
        assertEquals("TOOL_TIMEOUT", timedOutTrace.errorCode)
        assertEquals("TOOL_TIMEOUT", JSONObject(timedOutTrace.resultJson).getString("code"))
        assertTrue(store.messages.any { it.role == "tool" && it.toolCallId == "t1" && it.content.contains("TOOL_TIMEOUT") })

        // User sends "来/继续": must start a new turn with fresh budget and get a real assistant reply, never silent idle.
        val recovered = kernel.submit("继续")
        assertEquals(SessionStatus.DONE, recovered.snapshot.session.status)
        assertEquals("已收到，重新开始处理", recovered.snapshot.messages.last().content)
        assertEquals(3, llm.calls)
        assertFalse(recovered.driverRunning)
        assertEquals(null, recovered.lastError)
    }

    @Test
    fun newTurnNeverReusesExhaustedIterationBudgetOrSilentlySwallowsMessage() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", iterationLimit = 1))
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("", listOf(ToolCallSpec("r1", "read_notes", "{}")))),
            Result.success(LlmReply("这是第二条回复", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store)) { System.currentTimeMillis() }
        val first = kernel.submit("第一条消息")
        assertEquals(SessionStatus.DONE, first.snapshot.session.status)
        assertEquals(1, first.snapshot.turn.iterationCount)
        val second = kernel.submit("来")
        assertEquals(SessionStatus.DONE, second.snapshot.session.status)
        assertEquals("这是第二条回复", second.snapshot.messages.last { it.role == "assistant" }.content)
        assertEquals(2, llm.calls)
        assertNotEquals(second.snapshot.turn.id, first.snapshot.turn.id)
    }

    @Test
    fun userMessageDuringAwaitingApprovalReconcilesAndRunsInsteadOfSilentlyIgnoring() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val writeNote = buildToolRegistry(store).find("write_note")!!
        val registry = ToolRegistry(listOf(writeNote))
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("", listOf(ToolCallSpec("w1", "write_note", "{\"title\":\"A\",\"body\":\"B\"}")))),
            Result.success(LlmReply("已放弃旧笔记请求，回答你的新问题", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, registry) { System.currentTimeMillis() }
        val waiting = kernel.submit("写笔记")
        assertEquals(SessionStatus.AWAITING_APPROVAL, waiting.snapshot.session.status)
        val after = kernel.submit("来")
        assertEquals(SessionStatus.DONE, after.snapshot.session.status)
        assertEquals(TraceState.INTERRUPTED, store.traces["w1"]!!.state)
        assertTrue(store.messages.any { it.role == "tool" && it.toolCallId == "w1" && it.content.contains("APPROVAL_SUPERSEDED") })
        assertEquals("已放弃旧笔记请求，回答你的新问题", after.snapshot.messages.last().content)
        assertEquals(0, store.notes.size)
    }

    @Test
    fun phoneRuntimeFgsOverlayFallbackAndRejectionStateMachine() = runTest {
        // Overlay granted: background keeps FGS and shows overlay card over target app.
        val grantedPlatform = BaseFakePlatform(overlayGranted = true)
        val rt = PhoneRuntimeCoordinator(grantedPlatform)
        rt.onTurnStatus("s1", SessionStatus.RUNNING, null, false, false)
        rt.onPhoneToolStarted("s1")
        assertTrue(rt.shouldKeepRunningInBackground(hasRunningTurn = true))
        assertTrue(rt.machine.shouldPauseOnAppBackground(true) == false)
        rt.onAppForegroundChanged(false)
        val approval = PendingPhoneApproval("pa-1", "tap_node", "手机管家", "点击「立即清理」", "com.example.phonebutler")
        rt.onTurnStatus("s1", SessionStatus.AWAITING_APPROVAL, approval, false, true)
        assertEquals(ApprovalPresentation.OVERLAY_CARD, rt.snapshot.approvalPresentation)
        assertEquals("pa-1", grantedPlatform.overlayRequest?.toolCallId)
        assertTrue(grantedPlatform.events.any { it == "start_fgs" })

        // Ungranted overlay + app in background: explicit notification fallback, never silent.
        val noOverlayPlatform = BaseFakePlatform(overlayGranted = false)
        val rt2 = PhoneRuntimeCoordinator(noOverlayPlatform)
        rt2.onPhoneToolStarted("s2")
        rt2.onAppForegroundChanged(false)
        rt2.onTurnStatus("s2", SessionStatus.AWAITING_APPROVAL, approval, false, true)
        assertEquals(ApprovalPresentation.NOTIFICATION_FALLBACK, rt2.snapshot.approvalPresentation)
        assertNotNull(rt2.snapshot.fallbackNotice)
        assertTrue(noOverlayPlatform.events.any { it.startsWith("show_notif:pa-1") })

        // User stops via notification -> FGS + overlay cleared and app brought to front.
        rt.onUserStop()
        assertTrue(grantedPlatform.events.any { it == "stop_fgs" })
        assertTrue(grantedPlatform.events.any { it == "hide_overlay" })
        assertTrue(grantedPlatform.events.last() == "bring_app_front" || grantedPlatform.events.contains("bring_app_front"))
        assertFalse(rt.shouldKeepRunningInBackground(hasRunningTurn = true))
    }

    @Test
    fun phoneApprovalRejectionReturnsExactJsonStopsFgsAndPreventsFurtherPhoneTools() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", phoneComplianceAccepted = true))
        val performed = mutableListOf<PhoneActionRequest>()
        val backend = object : PhoneActionBackend {
            override val id = "fake-a11y"
            override val available = true
            override suspend fun readScreen() = Result.success(ScreenSnapshot("com.example.phonebutler", emptyList()))
            override suspend fun perform(request: PhoneActionRequest): Result<String> {
                performed += request
                return Result.success("OK")
            }
        }
        val controller = PhoneActionController(store, settings, backend)
        val tools = buildToolRegistry(store, extraTools = buildPhoneActionTools(controller))
        val platform = BaseFakePlatform(overlayGranted = true)
        val rt = PhoneRuntimeCoordinator(platform)
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("", listOf(ToolCallSpec("tap-1", "tap_node", "{\"text\":\"立即清理\"}")))),
            Result.success(LlmReply("好的，已停止本次手机清理操作", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, tools, phoneRuntime = rt) { System.currentTimeMillis() }
        val waiting = kernel.submit("打开手机管家清垃圾")
        assertEquals(SessionStatus.AWAITING_APPROVAL, waiting.snapshot.session.status)
        assertTrue(rt.snapshot.foregroundServiceRunning)

        val after = kernel.reject("tap-1")
        val toolMsg = after.snapshot.messages.first { it.role == "tool" && it.toolCallId == "tap-1" }
        val json = JSONObject(toolMsg.content)
        assertEquals(2, json.length())
        assertFalse(json.getBoolean("approved"))
        assertEquals("APPROVAL_REJECTED", json.getString("code"))
        assertEquals(0, performed.size)
        assertFalse(after.snapshot.session.status == SessionStatus.RUNNING)
        assertTrue(platform.events.any { it == "stop_fgs" })
        assertTrue(platform.events.any { it == "bring_app_front" })
        // Second LLM call after phone rejection must not carry phone action tools.
        val secondTools = llm.sentToolNames.last()
        assertFalse(secondTools.contains("tap_node"))
        assertFalse(secondTools.contains("read_screen"))
        assertTrue(after.snapshot.messages.last().content.contains("已停止"))
    }
}
