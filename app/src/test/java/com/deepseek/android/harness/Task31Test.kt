package com.deepseek.android.harness

import com.deepseek.android.harness.data.HarnessStore
import com.deepseek.android.harness.data.MessageEntity
import com.deepseek.android.harness.data.MessageStatus
import com.deepseek.android.harness.data.SessionStatus
import com.deepseek.android.harness.data.TodoEntity
import com.deepseek.android.harness.data.TodoStatus
import com.deepseek.android.harness.data.ToolTraceEntity
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.data.TurnStatus
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.harness.ContextProjector
import com.deepseek.android.harness.harness.HarnessKernel
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.harness.LlmClient
import com.deepseek.android.harness.harness.LlmException
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.ToolRegistry
import com.deepseek.android.harness.harness.WireMessage
import com.deepseek.android.harness.llm.OkHttpDeepSeekClient
import com.deepseek.android.harness.phone.AccessibilityStatus
import com.deepseek.android.harness.phone.AccessibilityStateCode
import com.deepseek.android.harness.phone.PhoneToolRefresh
import com.deepseek.android.harness.ui.BackAction
import com.deepseek.android.harness.ui.ReasoningNoticeKind
import com.deepseek.android.harness.ui.resolveBackAction
import com.deepseek.android.harness.ui.resolveReasoningNotice
import com.deepseek.android.harness.ui.settingsParentPage
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class Task31Test {
    private val boundStatus = AccessibilityStatus(AccessibilityStateCode.BOUND, true, true, false)
    private val unboundStatus = AccessibilityStatus(AccessibilityStateCode.ENABLED_NOT_BOUND, true, false, false)

    private fun fakePhoneTools(onRead: () -> JSONObject = { JSONObject().put("ok", true) }): List<ToolDefinition> {
        val names = listOf("check_accessibility_status", "open_app", "read_screen", "tap_node", "input_text", "global_action")
        return names.map { n ->
            ToolDefinition(
                name = n,
                description = n,
                parameters = JSONObject().put("type", "object"),
                requiresApproval = false,
                execute = { _, _, _ -> if (n == "read_screen") onRead() else JSONObject().put("ok", true) },
                source = "PHONE_ACTION",
            )
        }
    }

    @Test
    fun leftoverPausedApprovalUnclosedTracesAndInProgressTodoAreCleanedAndNewTurnRuns() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val snap = store.createSession(settings.load(), 1L)
        val oldTurnId = snap.turn.id
        val sid = snap.session.id

        // Simulate prior turn: todo stuck IN_PROGRESS, open_app failed unbound, plus AWAITING_APPROVAL and EXECUTING leftovers.
        store.upsertTodos(listOf(TodoEntity("td1", sid, 0, "清理手机垃圾", TodoStatus.IN_PROGRESS, updatedAt = 1L),
            TodoEntity("td2", sid, 1, "确认清理项", TodoStatus.PENDING, updatedAt = 1L),
            TodoEntity("td3", sid, 2, "汇报结果", TodoStatus.PENDING, updatedAt = 1L)))
        store.appendMessage(MessageEntity("u0", sid, oldTurnId, 0, "user", "打开手机管家帮我清垃圾", null, null, true, MessageStatus.COMPLETE, 1L))
        val oldCalls = ContextProjector.encodeToolCalls(listOf(ToolCallSpec("c_wait", "open_app", "{\"app\":\"手机管家\"}"), ToolCallSpec("c_exec", "read_screen", "{}")))!!
        store.appendMessage(MessageEntity("a0", sid, oldTurnId, 0, "assistant", "", oldCalls, null, true, MessageStatus.COMPLETE, 2L))
        store.upsertTrace(ToolTraceEntity("c_wait", sid, oldTurnId, "open_app", "{\"app\":\"手机管家\"}", TraceState.AWAITING_APPROVAL, TraceState.AWAITING_APPROVAL, null, null, "PHONE_ACTION", null, null, 1L, 1L))
        store.upsertTrace(ToolTraceEntity("c_exec", sid, oldTurnId, "read_screen", "{}", TraceState.EXECUTING, TraceState.ALLOWED_AUTO, null, null, "PHONE_ACTION", null, null, 2L, 2L))
        store.saveSession(snap.session.copy(status = SessionStatus.PAUSED, activeTurnId = oldTurnId))
        store.saveTurn(snap.turn.copy(status = TurnStatus.PAUSED))

        val baseRegistry = buildToolRegistry(store)
        val phoneNames = PhoneToolRefresh.ALWAYS_TOOLS + PhoneToolRefresh.BOUND_ONLY_TOOLS
        val allPhone = fakePhoneTools { JSONObject().put("ok", true).put("packageName", "com.example.phonebutler") }
        val registry = ToolRegistry(baseRegistry.all.filter { it.name !in phoneNames } + PhoneToolRefresh.select(allPhone, unboundStatus, true))
        var status = unboundStatus
        val refreshTools: suspend () -> Unit = {
            val others = registry.all.filter { it.name !in phoneNames }
            registry.replace(others + PhoneToolRefresh.select(allPhone, status, true))
        }
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("", listOf(ToolCallSpec("c_new_read", "read_screen", "{}")))),
            Result.success(LlmReply("已开启无障碍并读取到手机管家界面，可以继续帮你清理。", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, registry, toolTimeoutMs = 2_000L)
        kernel.beforeUserSubmit = { refreshTools() }
        kernel.beforeLlmRequest = { refreshTools() }

        status = boundStatus // user enabled accessibility between turns
        val final = kernel.submit("现在开启无障碍了")

        assertEquals(SessionStatus.DONE, final.snapshot.session.status)
        assertEquals(null, final.lastError)
        assertFalse(final.driverRunning)
        assertTrue(llm.calls >= 2)
        // Bound tools exposed on the very first request of this turn.
        assertTrue(llm.sentToolNames[0].containsAll(listOf("read_screen", "tap_node", "input_text", "global_action")))
        // Old IN_PROGRESS todo is no longer IN_PROGRESS (not stuck at "进行中").
        assertTrue(final.snapshot.todos.none { it.status == TodoStatus.IN_PROGRESS })
        // All stale unexecuted traces closed with structured tool results, and wire transcript has no orphan tools.
        assertTrue(store.traces.values.filter { it.id == "c_wait" || it.id == "c_exec" }.all { it.state == TraceState.INTERRUPTED })
        val wire = ContextProjector.deriveMessages(final.snapshot, thinkingEnabled = false)
        val seenToolCalls = mutableSetOf<String>()
        wire.forEach { w ->
            if (w.role == "assistant") w.toolCalls.forEach { seenToolCalls.add(it.id) }
            if (w.role == "tool") assertTrue("orphan tool ${w.toolCallId}", w.toolCallId in seenToolCalls)
        }
        assertTrue(final.snapshot.messages.any { it.role == "assistant" && it.content.contains("已开启无障碍") })
    }

    @Test
    fun unboundThenUserAnnouncesEnabledReloadsToolsAndPromptOverridesOldConclusion() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val base = buildToolRegistry(store).all
        val allPhone = fakePhoneTools { JSONObject().put("ok", true).put("packageName", "com.example.phonebutler") }
        val phoneNames = PhoneToolRefresh.ALWAYS_TOOLS + PhoneToolRefresh.BOUND_ONLY_TOOLS
        val registry = ToolRegistry(base.filter { it.name !in phoneNames } + PhoneToolRefresh.select(allPhone, unboundStatus, true))
        var status = unboundStatus
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("抱歉，我暂时没有读屏能力，请你手动清理。", emptyList())),
            Result.success(LlmReply("", listOf(ToolCallSpec("r1", "read_screen", "{}")))),
            Result.success(LlmReply("读到手机管家界面了，接下来请求点击清理。", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, registry)
        val hook: suspend (String) -> Unit = {
            val others = registry.all.filter { it.name !in phoneNames }
            registry.replace(others + PhoneToolRefresh.select(allPhone, status, true))
        }
        kernel.beforeUserSubmit = { hook(it) }
        kernel.beforeLlmRequest = { hook(it) }
        kernel.systemPromptSuffixProvider = {
            PhoneToolRefresh.systemPromptSegment(status, true, kernel.lastSubmittedUserText)
        }

        kernel.submit("打开手机管家帮我清垃圾")
        status = boundStatus
        val second = kernel.submit("现在开启无障碍了")

        assertEquals(SessionStatus.DONE, second.snapshot.session.status)
        assertTrue("unbound turn must not expose read_screen", !llm.sentToolNames[0].contains("read_screen"))
        assertTrue("bound next turn must expose read_screen immediately", llm.sentToolNames[1].contains("read_screen"))
        val sys = llm.sentMessages[1].first { it.role == "system" }.content.orEmpty()
        assertTrue(sys.contains("已绑定"))
        assertTrue(sys.contains("已过期作废") || sys.contains("立即调用 read_screen"))
        assertEquals("读到手机管家界面了，接下来请求点击清理。", second.snapshot.messages.last { it.role == "assistant" }.content)
    }

    @Test
    fun llmCancelledCodeAndNetworkFailureBecomeVisibleRetryableErrorsAndAllowNewTurn() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        // 1) LlmException("CANCELLED") while coroutine active must NOT silently PAUSED with null lastError.
        val llm = ScriptedLlmClient(listOf(
            Result.failure(LlmException("CANCELLED", "stream canceled by peer")),
            Result.success(LlmReply("重试成功了", emptyList())),
            Result.failure(LlmException("NETWORK_ERROR", "Connection reset by peer")),
            Result.success(LlmReply("新消息正常开新轮并回复", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store))

        val s1 = kernel.submit("第一句")
        assertEquals(SessionStatus.ERROR, s1.snapshot.session.status)
        assertNotNull(s1.lastError)
        assertTrue(s1.lastError!!.contains("CANCELLED"))
        assertFalse(s1.driverRunning)

        val s2 = kernel.retry()
        assertEquals(SessionStatus.DONE, s2.snapshot.session.status)
        assertEquals("重试成功了", s2.snapshot.messages.last { it.role == "assistant" }.content)

        val s3 = kernel.submit("触发网络失败")
        assertEquals(SessionStatus.ERROR, s3.snapshot.session.status)
        assertNotNull(s3.lastError)
        // Directly send a new user message after failure — must recover without requiring retry button.
        val s4 = kernel.submit("继续")
        assertEquals(SessionStatus.DONE, s4.snapshot.session.status)
        assertEquals("新消息正常开新轮并回复", s4.snapshot.messages.last { it.role == "assistant" }.content)
        assertFalse(s4.driverRunning)
    }

    @Test
    fun emptyAssistantAnswerIsNotTreatedAsCleanSilentDone() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("", emptyList(), reasoningContent = "只想了问题但没产出正文")),
            Result.success(LlmReply("补上了有效回复", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store))
        val r = kernel.submit("现在开启无障碍了")
        assertEquals(SessionStatus.ERROR, r.snapshot.session.status)
        assertTrue(r.lastError.orEmpty().contains("LLM_EMPTY_RESPONSE"))
        assertFalse(r.driverRunning)
        // Empty completed bubble never persisted as COMPLETE.
        assertFalse(r.snapshot.messages.any { it.role == "assistant" && it.status == MessageStatus.COMPLETE && it.content.isBlank() })

        val retry = kernel.retry()
        assertEquals(SessionStatus.DONE, retry.snapshot.session.status)
        assertEquals("补上了有效回复", retry.snapshot.messages.last { it.role == "assistant" }.content)
    }

    @Test
    fun toolTimeoutEmitsStructuredToolErrorAndNextUserMessageOpensFreshTurn() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val slow = ToolDefinition(
            name = "slow_phone_tool", description = "hangs", parameters = JSONObject().put("type", "object"),
            requiresApproval = false,
            execute = { _, _, _ -> delay(10_000L); JSONObject().put("ok", true) },
        )
        val registry = ToolRegistry(buildToolRegistry(store).all + slow)
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("", listOf(ToolCallSpec("t1", "slow_phone_tool", "{}")))),
            Result.success(LlmReply("读取超时了，我会换一种方式并如实告知。", emptyList())),
            Result.success(LlmReply("收到新指令，继续处理。", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, registry, toolTimeoutMs = 200L)
        val r1 = kernel.submit("帮我读一下屏幕")
        assertEquals(SessionStatus.DONE, r1.snapshot.session.status)
        val trace = r1.snapshot.traces.first { it.id == "t1" }
        assertEquals(TraceState.FAILED, trace.state)
        assertEquals("TOOL_TIMEOUT", trace.errorCode)
        assertFalse(r1.driverRunning)

        val r2 = kernel.submit("来，继续")
        assertEquals(SessionStatus.DONE, r2.snapshot.session.status)
        assertEquals("收到新指令，继续处理。", r2.snapshot.messages.last { it.role == "assistant" }.content)
        assertEquals(2, r2.snapshot.turn.turnIndex)
    }

    @Test
    fun staleSlowDriverUnwindingAfterNewTurnCannotClobberNewTurnStatusOrActiveFlag() = runBlocking {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val started = CountDownLatch(1)
        val callCount = AtomicInteger(0)
        val llm = object : LlmClient {
            override fun cancel() {}
            override suspend fun streamChat(
                baseUrl: String, apiKey: String, model: String,
                messages: List<WireMessage>, tools: List<ToolDefinition>,
                onPartial: suspend (String) -> Unit, onReasoning: suspend (String) -> Unit, thinkingEnabled: Boolean,
            ): LlmReply {
                val idx = callCount.getAndIncrement()
                if (idx == 0) {
                    started.countDown()
                    try {
                        delay(30_000L)
                    } catch (ce: CancellationException) {
                        // Simulate slow NonCancellable unwind exceeding join timeout, then throwing CANCELLED LlmException.
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { delay(4_300L) }
                        throw LlmException("CANCELLED", "old driver finally cancelled socket")
                    }
                }
                val reply = LlmReply("新轮完整答复", emptyList())
                onPartial(reply.content)
                return reply
            }
        }
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store))
        coroutineScope {
            val job1 = launch { kernel.submit("第一条") }
            with(kotlinx.coroutines.Dispatchers.IO) {
                started.await(3, TimeUnit.SECONDS)
            }
            delay(50)
            val second = async { kernel.submit("现在开启无障碍了") }
            val secondResult = second.await()
            assertEquals(SessionStatus.DONE, secondResult.snapshot.session.status)
            assertEquals("新轮完整答复", secondResult.snapshot.messages.last { it.role == "assistant" }.content)
            // Old driver unwinds ~0.3s AFTER new turn completed; its stale cleanup must NOT pause the new session.
            delay(600L)
            val settled = kernel.currentState()
            assertEquals(SessionStatus.DONE, settled.snapshot.session.status)
            assertEquals("新轮完整答复", settled.snapshot.messages.last { it.role == "assistant" }.content)
            assertFalse(settled.driverRunning)
            job1.cancel()
        }
    }

    @Test
    fun thinkingNoticeRespectsSwitchAndModelSupport() {
        val blankAttempted = MessageEntity(
            "m", "s", "t", 1, "assistant", "回答", null, null, true, MessageStatus.COMPLETE, 0L,
            reasoningContent = null, reasoningDurationMs = null, reasoningAttempted = true,
        )
        assertEquals(ReasoningNoticeKind.NONE, resolveReasoningNotice(blankAttempted, false, thinkingEnabled = false))
        assertEquals(ReasoningNoticeKind.NONE, resolveReasoningNotice(blankAttempted, false, thinkingEnabled = true, modelSupportsThinking = false))
        assertEquals(ReasoningNoticeKind.UNSUPPORTED_ACTIONABLE, resolveReasoningNotice(blankAttempted, false, thinkingEnabled = true, modelSupportsThinking = true))
        val withReasoning = blankAttempted.copy(reasoningContent = "推理链")
        assertEquals(ReasoningNoticeKind.NONE, resolveReasoningNotice(withReasoning, false, thinkingEnabled = true, modelSupportsThinking = true))
    }

    @Test
    fun backNavigationNeverFinishesOnSecondaryPagesOrOverlays() {
        assertFalse(BackAction.values().any { it.name.contains("FINISH") })
        assertEquals(BackAction.POP_SETTINGS_SUBPAGE, resolveBackAction(true, true, false, false, false, 0))
        assertEquals(BackAction.CLOSE_SETTINGS, resolveBackAction(true, false, false, false, false, 0))
        assertEquals(BackAction.CLOSE_DRAWER, resolveBackAction(false, false, true, false, false, 0))
        assertEquals(BackAction.CLOSE_DIALOG_OR_SHEET, resolveBackAction(false, false, false, true, false, 0))
        assertEquals(BackAction.MINIMIZE_TO_DESKTOP, resolveBackAction(false, false, false, false, false, 0))
        for (page in listOf("Basic", "Accessibility", "Files", "Appearance", "Approval", "About")) {
            assertEquals("Home", settingsParentPage(page))
        }
        // TASK 32: Advanced is an independent top-level settings group, parent is Settings Home.
        assertEquals("Home", settingsParentPage("Advanced"))
        assertEquals("Home", settingsParentPage("Phone"))
        assertEquals("Home", settingsParentPage("Home"))
    }

    @Test
    fun ssePrematureCloseWithoutDoneOrBlankContentBecomesErrorAndClientRecovers() = runBlocking {
        val server = ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"))
        val requestNo = AtomicInteger(0)
        val bodies = listOf(
            "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"想\"}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{\"content\":\"真实回答\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n",
            // Broken stream: TCP closes cleanly with NO content, NO finish_reason, NO [DONE].
            "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}\n\n",
            "data: {\"choices\":[{\"delta\":{\"content\":\"恢复成功\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n",
        )
        val worker = thread(isDaemon = true) {
            runCatching {
                while (requestNo.get() < bodies.size) {
                    val socket = server.accept()
                    socket.soTimeout = 5_000
                    val input = socket.getInputStream()
                    val head = StringBuilder()
                    var matched = 0
                    val endSeq = charArrayOf('\r', '\n', '\r', '\n')
                    while (matched < 4) {
                        val b = input.read()
                        if (b < 0) throw IllegalStateException("client closed early")
                        head.append(b.toChar())
                        matched = if (b.toChar() == endSeq[matched]) matched + 1 else if (b.toChar() == '\r') 1 else 0
                    }
                    val headerText = head.toString()
                    val contentLength = Regex("Content-Length:\\s*(\\d+)", RegexOption.IGNORE_CASE)
                        .find(headerText)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    var remaining = contentLength
                    val drain = ByteArray(4096)
                    while (remaining > 0) {
                        val n = input.read(drain, 0, minOf(drain.size, remaining))
                        if (n < 0) break
                        remaining -= n
                    }
                    val body = bodies[requestNo.getAndIncrement()].toByteArray(Charsets.UTF_8)
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().write(header.toByteArray(Charsets.ISO_8859_1))
                    socket.getOutputStream().write(body)
                    socket.getOutputStream().flush()
                    socket.close()
                }
            }
        }
        try {
            val port = server.localPort
            val client = OkHttpDeepSeekClient()
            val base = "http://127.0.0.1:$port/v1"
            val tools = listOf(fakePhoneTools().first())
            val r1 = client.streamChat(base, "key", "deepseek-flash", listOf(WireMessage("user", "hi")), tools, {}, {}, true)
            assertEquals("真实回答", r1.content)

            var err: LlmException? = null
            try {
                client.streamChat(base, "key", "deepseek-flash", listOf(WireMessage("user", "second")), tools, {}, {}, true)
            } catch (e: LlmException) {
                err = e
            }
            assertNotNull("premature SSE EOF must throw LlmException, not silent blank reply", err)
            assertEquals("STREAM_INCOMPLETE", err!!.code)

            val r3 = client.streamChat(base, "key", "deepseek-flash", listOf(WireMessage("user", "third")), tools, {}, {}, false)
            assertEquals("恢复成功", r3.content)
            worker.join(3_000)
        } finally {
            server.close()
        }
    }
}
