package com.deepseek.android.harness

import com.deepseek.android.harness.data.MessageEntity
import com.deepseek.android.harness.data.MessageStatus
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SessionStatus
import com.deepseek.android.harness.harness.HarnessKernel
import com.deepseek.android.harness.harness.LlmClient
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.ModelCapabilities
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.ToolRegistry
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.phone.AccessibilityStatus
import com.deepseek.android.harness.phone.AccessibilityStatusResolver
import com.deepseek.android.harness.phone.PhoneToolRefresh
import com.deepseek.android.harness.phone.buildPhoneActionTools
import com.deepseek.android.harness.phone.PhoneActionController
import com.deepseek.android.harness.ui.BackAction
import com.deepseek.android.harness.ui.ReasoningNoticeKind
import com.deepseek.android.harness.ui.resolveBackAction
import com.deepseek.android.harness.ui.resolveReasoningNotice
import com.deepseek.android.harness.ui.settingsParentPage
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Task30Test {
    @Test
    fun backStackHandlesSubpagesDrawerAndRootWithoutFinishingActivity() {
        // Subpages pop back to their parent (TASK 32: Advanced is a top-level group -> Home; others -> Home).
        assertEquals(BackAction.POP_SETTINGS_SUBPAGE, resolveBackAction(
            routeIsSettings = true, settingsSubPageOpen = true, drawerOpen = false,
            dialogOrSheetOpen = false, turnRunning = false, pendingApprovalCount = 0,
        ))
        assertEquals("Home", settingsParentPage("Advanced"))
        assertEquals("Home", settingsParentPage("Phone"))
        assertEquals("Home", settingsParentPage("Accessibility"))
        assertEquals("Home", settingsParentPage("Files"))
        assertEquals("Home", settingsParentPage("Basic"))

        // Settings home returns to chat route, not Activity finish.
        assertEquals(BackAction.CLOSE_SETTINGS, resolveBackAction(
            routeIsSettings = true, settingsSubPageOpen = false, drawerOpen = false,
            dialogOrSheetOpen = false, turnRunning = false, pendingApprovalCount = 0,
        ))

        // History drawer closes on system / edge swipe back.
        assertEquals(BackAction.CLOSE_DRAWER, resolveBackAction(
            routeIsSettings = false, settingsSubPageOpen = false, drawerOpen = true,
            dialogOrSheetOpen = false, turnRunning = false, pendingApprovalCount = 0,
        ))

        // Root idle chat minimizes to desktop (no process kill); running/approval prompts instead.
        assertEquals(BackAction.MINIMIZE_TO_DESKTOP, resolveBackAction(
            routeIsSettings = false, settingsSubPageOpen = false, drawerOpen = false,
            dialogOrSheetOpen = false, turnRunning = false, pendingApprovalCount = 0,
        ))
        assertEquals(BackAction.PROMPT_BACKGROUND_OR_CANCEL, resolveBackAction(
            routeIsSettings = false, settingsSubPageOpen = false, drawerOpen = false,
            dialogOrSheetOpen = false, turnRunning = true, pendingApprovalCount = 0,
        ))
        assertEquals(BackAction.PROMPT_BACKGROUND_OR_CANCEL, resolveBackAction(
            routeIsSettings = false, settingsSubPageOpen = false, drawerOpen = false,
            dialogOrSheetOpen = false, turnRunning = false, pendingApprovalCount = 1,
        ))
    }

    @Test
    fun phoneToolExposureRefreshesPerTurnOnLiveAccessibilityBinding() {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(phoneComplianceAccepted = true))
        var boundFlag = false
        val backend = object : com.deepseek.android.harness.phone.PhoneActionBackend {
            override val id = "dyn"
            override val available: Boolean get() = boundFlag
            override suspend fun readScreen() = Result.success(com.deepseek.android.harness.phone.ScreenSnapshot("pkg", emptyList()))
            override suspend fun perform(request: com.deepseek.android.harness.phone.PhoneActionRequest) = Result.success("OK")
        }
        val controller = PhoneActionController(store, settings, backend)
        controller.accessibilityStatusProvider = { AccessibilityStatusResolver.resolve(boundFlag, boundFlag, false) }
        val allPhoneTools = buildPhoneActionTools(controller)

        val unboundStatus = AccessibilityStatusResolver.resolve(true, false, false) // enabled in settings, NOT bound
        val unbound = PhoneToolRefresh.select(allPhoneTools, unboundStatus, true).map { it.name }
        assertEquals(listOf("check_accessibility_status", "open_app"), unbound)

        boundFlag = true
        val bound = PhoneToolRefresh.select(allPhoneTools, AccessibilityStatusResolver.resolve(true, true, false), true).map { it.name }
        assertEquals(
            listOf("check_accessibility_status", "open_app", "read_screen", "tap_node", "tap_xy", "swipe", "input_text", "global_action"),
            bound,
        )
    }

    @Test
    fun kernelReloadsToolsBeforeEveryModelRequestSoUserSayingEnabledGetsNewTools() = runTest {
        var status = AccessibilityStatusResolver.resolve(false, false, false)
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", modelName = "deepseek-flash"))
        val dummy = ToolDefinition(
            name = "placeholder", description = "", parameters = JSONObject().put("type", "object"),
            requiresApproval = false, execute = { _, _, _ -> JSONObject().put("ok", true) },
        )
        val phoneStub = listOf("check_accessibility_status", "open_app", "read_screen", "tap_node", "input_text", "global_action")
            .map { name ->
                ToolDefinition(
                    name = name, description = name, parameters = JSONObject().put("type", "object"),
                    requiresApproval = name != "check_accessibility_status",
                    execute = { _, _, _ -> JSONObject().put("ok", true) },
                    source = "PHONE_ACTION",
                )
            }
        val registry = ToolRegistry(PhoneToolRefresh.select(phoneStub, status, true))
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("当前读屏工具还不可用", emptyList())),
            Result.success(LlmReply("已检测到无障碍绑定成功，读屏和点击工具已就绪", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, registry) { System.currentTimeMillis() }
        kernel.beforeLlmRequest = {
            val filtered = PhoneToolRefresh.select(phoneStub, status, true)
            val nonPhone = registry.all.filter { it.source != "PHONE_ACTION" && it.name != "placeholder" }
            registry.replace(nonPhone + filtered)
        }
        kernel.systemPromptSuffixProvider = { PhoneToolRefresh.systemPromptSegment(status, true) }

        val first = kernel.submit("读一下屏幕")
        assertEquals(SessionStatus.DONE, first.snapshot.session.status)
        assertEquals(listOf("check_accessibility_status", "open_app"), llm.sentToolNames[0])
        assertTrue(llm.sentMessages[0].first().content!!.contains("read_screen/tap_node/input_text/global_action 暂不在"))

        // User enables Accessibility in system and sends "现在开启无障碍了" -> new turn + refreshed tools immediately.
        status = AccessibilityStatusResolver.resolve(true, true, false)
        val second = kernel.submit("现在开启无障碍了")
        assertEquals(SessionStatus.DONE, second.snapshot.session.status)
        assertEquals(2, llm.calls)
        assertTrue("read_screen" in llm.sentToolNames[1])
        assertTrue("tap_node" in llm.sentToolNames[1])
        assertTrue(llm.sentMessages[1].first().content!!.contains("无障碍已绑定"))
        assertEquals("已检测到无障碍绑定成功，读屏和点击工具已就绪", second.snapshot.messages.last().content)
    }

    @Test
    fun deepThinkingSwitchesToOfficialModelAndNoticesFollowSwitch() = runTest {
        assertEquals("deepseek-flash", ModelCapabilities.resolveModelForThinking("deepseek-chat", true, true))
        assertEquals("deepseek-flash", ModelCapabilities.resolveModelForThinking("custom-non-thinking", true, true))
        assertEquals("deepseek-v4-pro", ModelCapabilities.resolveModelForThinking("deepseek-v4-pro", true, true))
        assertEquals("custom-reasoner", ModelCapabilities.resolveModelForThinking("custom-reasoner", true, false))

        // On official endpoint legacy model with thinking ON switches to deepseek-flash and stores real reasoning_content.
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", modelName = "deepseek-chat", thinkingEnabled = true))
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("最终回答", emptyList(), reasoningContent = "先分析步骤再给出答案")),
            Result.success(LlmReply("第二次回答", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store)) { System.currentTimeMillis() }
        val st1 = kernel.submit("9.11 和 9.8 谁大")
        assertEquals("deepseek-flash", llm.sentModels[0])
        val a1 = st1.snapshot.messages.last { it.role == "assistant" }
        assertEquals("先分析步骤再给出答案", a1.reasoningContent)
        assertTrue(a1.reasoningAttempted)
        assertEquals(ReasoningNoticeKind.NONE, resolveReasoningNotice(a1, false, thinkingEnabled = true))

        // Simulate second response returning no reasoning while thinking enabled: actionable notice shown.
        val unsupported = a1.copy(reasoningContent = null, reasoningAttempted = true, content = "普通回答")
        assertEquals(ReasoningNoticeKind.UNSUPPORTED_ACTIONABLE, resolveReasoningNotice(unsupported, false, true))

        // Thinking OFF: even if message attempted reasoning earlier and returned empty, NEVER show unsupported warning.
        settings.saveThinking(false)
        val st2 = kernel.submit("普通聊天")
        val a2 = st2.snapshot.messages.last { it.role == "assistant" }
        assertFalse(a2.reasoningAttempted)
        assertEquals(ReasoningNoticeKind.NONE, resolveReasoningNotice(unsupported, false, thinkingEnabled = false))
        assertEquals(ReasoningNoticeKind.NONE, resolveReasoningNotice(a2, false, thinkingEnabled = false))
    }
}
