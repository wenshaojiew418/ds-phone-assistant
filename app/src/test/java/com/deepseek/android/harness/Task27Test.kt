package com.deepseek.android.harness

import com.deepseek.android.harness.data.AttachmentEntity
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SessionSummary
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.harness.ContextProjector
import com.deepseek.android.harness.harness.HarnessKernel
import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.ModelCapabilities
import com.deepseek.android.harness.harness.PipelineDecision
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolPipeline
import com.deepseek.android.harness.harness.ToolRegistry
import com.deepseek.android.harness.harness.WireMessage
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.llm.SseParser
import com.deepseek.android.harness.phone.AppMatcher
import com.deepseek.android.harness.phone.AppLauncher
import com.deepseek.android.harness.phone.LaunchableApp
import com.deepseek.android.harness.phone.PhoneActionBackend
import com.deepseek.android.harness.phone.PhoneActionController
import com.deepseek.android.harness.phone.PhoneActionRequest
import com.deepseek.android.harness.phone.ScreenSnapshot
import com.deepseek.android.harness.phone.buildPhoneActionTools
import com.deepseek.android.harness.ui.groupSessionsByDay
import com.deepseek.android.harness.web.SsrfPolicy
import com.deepseek.android.harness.web.WebAccessManager
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

/** TASK 27: reasoning, web/SSRF, attachments/multimodal, history search, open_app policy. */
class Task27Test {
    private fun tempFile(name: String, bytes: ByteArray): File {
        val dir = File(System.getProperty("java.io.tmpdir") ?: ".", "harness-t27-${UUID.randomUUID()}").apply { mkdirs() }
        return File(dir, name).apply { writeBytes(bytes) }
    }

    @Test
    fun sseParsesReasoningAndContentSeparately() {
        val parser = SseParser()
        parser.feed("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"先想\"}}]}\n\n")
        parser.feed("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"一步\"}}]}\n\n")
        parser.feed("data: {\"choices\":[{\"delta\":{\"content\":\"最终\"}}]}\n\n")
        parser.feed("data: {\"choices\":[{\"delta\":{\"content\":\"答案\"}}]}\n\n")
        parser.feed("data: [DONE]\n\n")
        val reply = parser.finish()
        assertEquals("先想一步", reply.reasoningContent)
        assertEquals("最终答案", reply.content)
        assertTrue(reply.toolCalls.isEmpty())
    }

    @Test
    fun reasoningIsPersistedSeparatelyAndNeverReplayedIntoNextUserTurn() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", modelName = "deepseek-flash", thinkingEnabled = true))
        val llm = ScriptedLlmClient(
            listOf(
                Result.success(LlmReply("第一轮答案", emptyList(), reasoningContent = "第一轮内部思考")),
                Result.success(LlmReply("第二轮答案", emptyList(), reasoningContent = "第二轮内部思考")),
                Result.success(LlmReply("第三轮答案", emptyList())),
            ),
        )
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store)) { 1000L }
        val first = kernel.submit("第一问")
        val a1 = first.snapshot.messages.last { it.role == "assistant" }
        assertEquals("第一轮答案", a1.content)
        assertEquals("第一轮内部思考", a1.reasoningContent)
        assertNotNull(a1.reasoningDurationMs)
        assertTrue(a1.reasoningAttempted)

        kernel.submit("第二问")
        // TASK 32: reasoning_content is persisted separately for display and NOT replayed into the next user turn's history.
        val secondRequest = llm.sentMessages[1]
        val assistantWire = secondRequest.first { it.role == "assistant" && it.content == "第一轮答案" }
        assertEquals("第一轮答案", assistantWire.content)
        assertFalse(assistantWire.toJson().has("reasoning_content"))
        assertFalse(secondRequest.joinToString("\n") { it.toJson().toString() }.contains("第一轮内部思考"))
        assertEquals("第一轮内部思考", store.messages.first { it.role == "assistant" }.reasoningContent)

        settings.saveThinking(false)
        kernel.submit("第三问关闭思考")
        val thirdRequest = llm.sentMessages[2]
        assertFalse(thirdRequest.any { it.toJson().has("reasoning_content") })
    }

    @Test
    fun reasoningInsideSameUserTurnToolChainIsPassedBackOnlyWhenThinkingOn() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", modelName = "deepseek-flash", thinkingEnabled = true))
        val tool = ToolDefinition(
            name = "read_notes", description = "read", parameters = JSONObject().put("type", "object"),
            requiresApproval = false, execute = { _, _, _ -> JSONObject().put("ok", true) },
        )
        val call = ToolCallSpec("c1", "read_notes", "{}")
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("", listOf(call), reasoningContent = "工具链推理链")),
            Result.success(LlmReply("读完了", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, ToolRegistry(listOf(tool))) { 1000L }
        kernel.submit("读笔记")
        val toolLoopReq = llm.sentMessages[1]
        val asst = toolLoopReq.first { it.role == "assistant" }
        assertEquals("工具链推理链", asst.toJson().optString("reasoning_content"))
        assertFalse(toolLoopReq.filter { it.role == "tool" }.any { it.toJson().has("reasoning_content") })
    }

    @Test
    fun internetOffHidesWebToolsAndSystemPromptDoesNotClaimInternet() {
        val off = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        assertFalse(off.settings.internetEnabled)
        val promptOff = ContextProjector.systemPrompt("EXECUTE", emptyList(), 8, internetEnabled = false)
        assertTrue(promptOff.contains("Internet access is DISABLED"))
        assertFalse(promptOff.contains("Internet access is ENABLED"))
        assertTrue(promptOff.contains("Do not claim you can browse"))
        val promptOn = ContextProjector.systemPrompt("EXECUTE", emptyList(), 8, internetEnabled = true)
        assertTrue(promptOn.contains("Internet access is ENABLED"))
    }

    @Test
    fun webToolsAreOnlyExposedWhenEnabledAndMissingCredentialsAreExplicit() = runTest {
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val manager = WebAccessManager(settings, resolver = { listOf("93.184.216.34") })
        assertTrue(manager.buildTools().isEmpty())
        assertEquals("INTERNET_DISABLED", manager.webSearch("今天新闻").getString("code"))
        assertEquals("INTERNET_DISABLED", manager.fetchUrl("https://example.com").getString("code"))

        settings.saveInternet(true, "official", "")
        assertEquals(3, manager.buildTools().size)
        assertEquals(listOf("web_search", "fetch_url", "web_fetch"), manager.buildTools().map { it.name })
        // Official provider needs the DeepSeek API key; no silent network fallback.
        val noKey = WebAccessManager(FakeSettingsRepository(RuntimeSettings(apiKey = "")).also { it.saveInternet(true, "official", "") })
        assertEquals("WEB_SEARCH_NOT_CONFIGURED", noKey.webSearch("新闻").getString("code"))
        // External providers without a saved key are also explicit about being unconfigured.
        settings.saveInternet(true, "tavily", "")
        assertEquals("WEB_SEARCH_NOT_CONFIGURED", manager.webSearch("新闻").getString("code"))
    }

    @Test
    fun ssrfGuardBlocksLocalPrivateMetadataAndRedirects() {
        val blocked = listOf(
            "http://localhost/", "http://127.0.0.1:8080/", "http://10.0.0.8/", "http://172.16.1.1/",
            "http://192.168.1.1/", "http://169.254.169.254/latest/meta-data/", "http://100.100.100.200/",
            "http://[::1]/", "http://[fe80::1]/", "http://[fc00::1]/", "http://[::ffff:127.0.0.1]/",
            "http://metadata.google.internal/", "http://foo.local/", "file:///etc/passwd", "ftp://example.com/x",
            "http://user:pass@example.com/",
        )
        blocked.forEach { url ->
            val check = SsrfPolicy.validateUrl(url, resolve = { listOf("93.184.216.34") })
            assertFalse("must block $url", check.ok)
        }
        assertEquals("SSRF_BLOCKED", SsrfPolicy.validateUrl("http://169.254.169.254/").code)
        assertTrue(SsrfPolicy.validateUrl("https://example.com/news", resolve = { listOf("93.184.216.34") }).ok)
        // DNS resolving to a private/metadata address must be blocked too.
        assertEquals("SSRF_BLOCKED", SsrfPolicy.validateUrl("https://rebind.example/", resolve = { listOf("93.184.216.34", "10.0.0.5") }).code)
        assertEquals("DNS_FAILED", SsrfPolicy.validateUrl("https://missing.example/", resolve = { emptyList() }).code)

        // Redirect re-validation: public URL redirecting to metadata is intercepted.
        val next = SsrfPolicy.resolveRedirect("https://example.com/a", "http://169.254.169.254/latest/meta-data")!!
        assertEquals("http://169.254.169.254/latest/meta-data", next)
        assertEquals("SSRF_BLOCKED", SsrfPolicy.validateUrl(next, resolve = { listOf("93.184.216.34") }).code)
    }

    @Test
    fun attachmentMetadataPersistsAndBindsToUserMessage() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val llm = ScriptedLlmClient(listOf(Result.success(LlmReply("看到文字了", emptyList()))))
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store)) { 10L }
        val initial = kernel.currentState()
        val sid = initial.snapshot.session.id
        val att = AttachmentEntity(
            id = "att-text", sessionId = sid, messageId = null, kind = "file", name = "note.txt",
            mime = "text/plain", size = 12, localPath = tempFile("note.txt", "你好".toByteArray()).absolutePath,
            extractedText = "你好，附件文本", createdAt = 1L,
        )
        store.upsertAttachment(att)
        assertNull(store.listAttachments(sid).single().messageId)
        val state = kernel.submit("看看附件", listOf("att-text"))
        val userMsg = state.snapshot.messages.first { it.role == "user" }
        val saved = store.listAttachments(sid).single()
        assertEquals(userMsg.id, saved.messageId)
        assertEquals("note.txt", saved.name)
        assertEquals("你好，附件文本", saved.extractedText)
        // "Process restart": a fresh store view still returns the same attachment metadata.
        assertEquals("att-text", store.listAttachments(sid).single().id)
        val wire = llm.sentMessages.last().first { it.role == "user" && it.content?.contains("附件") == true }
        assertTrue(wire.content!!.contains("你好，附件文本"))
    }

    @Test
    fun multimodalFallsBackWhenModelDoesNotSupportImages() {
        val png = tempFile("pic.jpg", byteArrayOf(1, 2, 3, 4, 5))
        val image = AttachmentEntity(
            id = "img1", sessionId = "s", messageId = "u1", kind = "image", name = "pic.jpg",
            mime = "image/jpeg", size = 5, localPath = png.absolutePath, createdAt = 1L,
        )
        val textFile = AttachmentEntity(
            id = "f1", sessionId = "s", messageId = "u1", kind = "file", name = "a.txt",
            mime = "text/plain", size = 5, localPath = tempFile("a.txt", "abc".toByteArray()).absolutePath,
            extractedText = "提取出的正文", createdAt = 2L,
        )
        assertTrue(ModelCapabilities.supportsVision("deepseek-flash"))
        assertFalse(ModelCapabilities.supportsVision("deepseek-v4-pro"))

        val fallback = ContextProjector.userWire("看看图", listOf(image, textFile), visionSupported = false)
        assertNull(fallback.contentParts)
        assertTrue(fallback.content!!.contains("提取出的正文"))
        assertTrue(fallback.content!!.contains("当前模型不支持直接读图"))
        assertFalse(fallback.toJson().toString().contains("image_url"))

        val vision = ContextProjector.userWire("看看图", listOf(image, textFile), visionSupported = true)
        assertNotNull(vision.contentParts)
        val json = vision.toJson().toString()
        assertTrue(json.contains("image_url"))
        assertTrue(json.contains("data:image/jpeg;base64,"))
        assertTrue(json.contains("提取出的正文"))
        assertFalse(json.contains("当前模型不支持直接读图"))
    }

    @Test
    fun visionRequestSendsImageOnlyForVisionModel() = runTest {
        val img = tempFile("p.png", byteArrayOf(9, 8, 7))
        for ((model, expectImage) in listOf("deepseek-flash" to true, "deepseek-v4-pro" to false)) {
            val store = InMemoryHarnessStore()
            val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", modelName = model))
            val llm = ScriptedLlmClient(listOf(Result.success(LlmReply("ok", emptyList()))))
            val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store)) { 10L }
            val sid = kernel.currentState().snapshot.session.id
            store.upsertAttachment(
                AttachmentEntity("i1", sid, null, "image", "p.png", "image/png", 3, img.absolutePath, createdAt = 1L),
            )
            kernel.submit("看图", listOf("i1"))
            val userWire = llm.sentMessages.single().last { it.role == "user" }
            assertEquals(expectImage, userWire.contentParts != null)
            if (expectImage) assertTrue(userWire.toJson().toString().contains("image_url"))
            else assertTrue(userWire.content!!.contains("当前模型不支持直接读图"))
        }
    }

    @Test
    fun sessionHistorySearchesMessageContentAndGroupsByDay() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k"))
        val llm = ScriptedLlmClient(listOf(Result.success(LlmReply("a", emptyList())), Result.success(LlmReply("b", emptyList()))))
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store)) { 10L }
        kernel.submit("周末预算六百元")
        val firstId = kernel.currentState().snapshot.session.id
        kernel.newSession()
        kernel.submit("帮我写周报")
        val matches = kernel.sessions("六百")
        assertEquals(1, matches.size)
        assertEquals(firstId, matches.single().id)
        assertTrue(matches.single().snippet.orEmpty().contains("六百"))
        assertTrue(kernel.sessions("不存在的关键词").isEmpty())

        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.of(2026, 12, 28, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        fun at(year: Int, month: Int, day: Int) = ZonedDateTime.of(year, month, day, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        val sessions = listOf(
            SessionSummary("t", "今天会话", "DONE", "EXECUTE", at(2026, 12, 28)),
            SessionSummary("y", "昨天会话", "DONE", "EXECUTE", at(2026, 12, 27)),
            SessionSummary("w", "三天前", "DONE", "EXECUTE", at(2026, 12, 25)),
            SessionSummary("e", "更早", "DONE", "EXECUTE", at(2026, 12, 10)),
        )
        val groups = groupSessionsByDay(sessions, now = now, zone = zone)
        assertEquals(listOf("今天", "昨天", "7天内", "更早"), groups.map { it.title })
        assertEquals(listOf("t"), groups[0].sessions.map { it.id })
        assertEquals(listOf("y"), groups[1].sessions.map { it.id })
        assertEquals(listOf("w"), groups[2].sessions.map { it.id })
        assertEquals(listOf("e"), groups[3].sessions.map { it.id })
    }

    private class FakeLauncher(private val apps: List<LaunchableApp>) : AppLauncher {
        val launched = mutableListOf<String>()
        override suspend fun findLaunchable(): List<LaunchableApp> = apps
        override suspend fun launch(packageName: String): Result<Unit> {
            launched += packageName
            return Result.success(Unit)
        }
    }

    private class Env(
        available: Boolean = true,
        compliance: Boolean = true,
        val apps: List<LaunchableApp> = listOf(
            LaunchableApp("com.example.phonebutler", "手机管家"),
            LaunchableApp("com.example.phonebutlerpro", "手机管家Pro"),
            LaunchableApp("com.android.settings", "设置"),
            LaunchableApp("com.bank.demo", "银行"),
        ),
    ) {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(phoneComplianceAccepted = compliance))
        val launcher = FakeLauncher(apps)
        val backend = object : PhoneActionBackend {
            override val id = "fake"
            override val available = available
            override suspend fun readScreen(): Result<ScreenSnapshot> = Result.success(ScreenSnapshot("com.example.demo", emptyList()))
            override suspend fun perform(request: PhoneActionRequest): Result<String> = Result.success("OK")
        }
        val controller = PhoneActionController(store, settings, backend, launcher) { 100L }
    }

    @Test
    fun openAppFuzzyMatchingHandlesUniqueMultipleNotFoundAndPackage() = runTest {
        assertEquals(listOf("com.example.phonebutler"), AppMatcher.match("手机管家", Env().apps).map { it.packageName })
        assertEquals(2, AppMatcher.match("手机", Env().apps).size)
        assertEquals(listOf("com.android.settings"), AppMatcher.match("com.android.settings", Env().apps).map { it.packageName })

        val e = Env()
        val unique = e.controller.openApp("s", JSONObject("{\"app\":\"手机管家\"}"))
        assertTrue(unique.getBoolean("ok"))
        assertEquals("手机管家", unique.getString("appName"))
        assertEquals("com.example.phonebutler", unique.getString("packageName"))
        assertEquals(listOf("com.example.phonebutler"), e.launcher.launched)

        val multi = e.controller.openApp("s", JSONObject("{\"app\":\"手机\"}"))
        assertFalse(multi.getBoolean("ok"))
        assertEquals("APP_MULTIPLE_CANDIDATES", multi.getString("code"))
        assertEquals(2, multi.getJSONArray("candidates").length())
        assertEquals(1, e.launcher.launched.size)

        val missing = e.controller.openApp("s", JSONObject("{\"app\":\"不存在的应用\"}"))
        assertEquals("APP_NOT_FOUND", missing.getString("code"))
        assertEquals(1, e.launcher.launched.size)

        val pkg = e.controller.openApp("s", JSONObject("{\"app\":\"com.android.settings\"}"))
        assertTrue(pkg.getBoolean("ok"))
        assertEquals("设置", pkg.getString("appName"))
    }

    @Test
    fun openAppRespectsAccessibilityComplianceFinancialAllowlistAndApproval() = runTest {
        val noA11y = Env(available = false)
        val openWithoutA11y = noA11y.controller.openApp("s", JSONObject("{\"app\":\"手机管家\"}"))
        assertTrue(openWithoutA11y.getBoolean("ok"))
        assertFalse(openWithoutA11y.getBoolean("accessibilityReady"))
        assertEquals(1, noA11y.launcher.launched.size)
        // Read/click still blocked until accessibility bound.
        assertEquals("ACCESSIBILITY_UNAVAILABLE", noA11y.controller.readScreen("s").getString("code"))

        val noCompliance = Env(compliance = false)
        assertEquals("COMPLIANCE_NOT_ACCEPTED", noCompliance.controller.openApp("s", JSONObject("{\"app\":\"手机管家\"}")).getString("code"))

        val e = Env()
        val bankBlocked = e.controller.openApp("s", JSONObject("{\"app\":\"银行\"}"))
        assertEquals("PACKAGE_NOT_ALLOWED", bankBlocked.getString("code"))
        assertTrue(e.launcher.launched.isEmpty())
        e.settings.savePhoneAllowlist(setOf("com.bank.demo"))
        assertTrue(e.controller.openApp("s", JSONObject("{\"app\":\"银行\"}")).getBoolean("ok"))

        // open_app must be approval-gated; rejection returns the unified 2-key format and never launches.
        val e2 = Env()
        val pipeline = ToolPipeline(ToolRegistry(buildPhoneActionTools(e2.controller)), e2.store) { 5L }
        val snap = e2.store.createSession(RuntimeSettings(), 1L)
        val call = ToolCallSpec("open-1", "open_app", "{\"app\":\"手机管家\"}")
        val waiting = pipeline.run(call, snap.session.id, snap.turn.id)
        assertTrue(waiting is PipelineDecision.WaitingApproval)
        assertEquals("PHONE_ACTION", e2.store.traces["open-1"]?.source)
        assertTrue(e2.launcher.launched.isEmpty())
        val rejected = pipeline.run(call, snap.session.id, snap.turn.id, e2.store.traces["open-1"]!!.copy(state = TraceState.REJECTED))
        assertTrue(rejected is PipelineDecision.Rejected)
        val body = JSONObject((rejected as PipelineDecision.Rejected).resultJson)
        assertEquals(2, body.length())
        assertFalse(body.getBoolean("approved"))
        assertEquals("APPROVAL_REJECTED", body.getString("code"))
        assertTrue(e2.launcher.launched.isEmpty())
    }
}
