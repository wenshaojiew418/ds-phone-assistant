package com.deepseek.android.harness

import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.harness.ApprovalPolicy
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.PipelineDecision
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolPipeline
import com.deepseek.android.harness.harness.ToolRegistry
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.harness.AskUserContract
import com.deepseek.android.harness.harness.buildAskUserTool
import com.deepseek.android.harness.phone.AppLauncher
import com.deepseek.android.harness.phone.AppMatcher
import com.deepseek.android.harness.phone.LaunchableApp
import com.deepseek.android.harness.phone.NoopAppLauncher
import com.deepseek.android.harness.phone.PhoneActionBackend
import com.deepseek.android.harness.phone.PhoneActionController
import com.deepseek.android.harness.phone.ScreenSnapshot
import com.deepseek.android.harness.phone.PhoneActionRequest
import com.deepseek.android.harness.phone.buildPhoneActionTools
import com.deepseek.android.harness.ui.AppIconStyle
import com.deepseek.android.harness.ui.ThemePalettes
import com.deepseek.android.harness.web.DuckDuckGoParser
import com.deepseek.android.harness.web.WebAccessManager
import com.deepseek.android.harness.web.buildWebTools
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Task28Test {
    private class FakeLauncher(val apps: List<LaunchableApp>) : AppLauncher {
        val launched = mutableListOf<String>()
        override suspend fun findLaunchable(): List<LaunchableApp> = apps
        override suspend fun launch(packageName: String): Result<Unit> {
            launched += packageName
            return Result.success(Unit)
        }
    }

    private class FakeBackend(override val available: Boolean = true) : PhoneActionBackend {
        override val id = "fake"
        override suspend fun readScreen(): Result<ScreenSnapshot> = Result.success(ScreenSnapshot("com.example.demo", emptyList()))
        override suspend fun perform(request: PhoneActionRequest): Result<String> = Result.success("OK")
    }

    private fun env(a11y: Boolean = true, settings: RuntimeSettings = RuntimeSettings(
        apiKey = "k",
        phoneComplianceAccepted = true,
    )): Triple<InMemoryHarnessStore, PhoneActionController, FakeLauncher> {
        val store = InMemoryHarnessStore()
        val launcher = FakeLauncher(listOf(LaunchableApp("com.example.phonebutler", "手机管家")))
        val controller = PhoneActionController(store, FakeSettingsRepository(settings), FakeBackend(a11y), launcher)
        return Triple(store, controller, launcher)
    }

    @Test
    fun approvalThreeModesSwitchThroughKernelAndNeverAutoReleaseSensitive() = runTest {
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", approvalMode = ApprovalPolicy.EVERY_TIME))
        val noteCall = ToolCallSpec("c-note", "write_note", "{\"title\":\"购物\",\"body\":\"牛奶\"}")
        // Note: already-queued approval cards intentionally remain queued after a policy switch (fail-closed).
        // Each run below uses its own fresh session store to assert policy on newly generated tool calls.
        fun kernelFor(callId: String): Pair<InMemoryHarnessStore, com.deepseek.android.harness.harness.HarnessKernel> {
            val fresh = InMemoryHarnessStore()
            return fresh to com.deepseek.android.harness.harness.HarnessKernel(
                fresh, settings,
                ScriptedLlmClient(
                    listOf(
                        Result.success(LlmReply("", listOf(ToolCallSpec(callId, "write_note", "{\"title\":\"购物\",\"body\":\"牛奶\"}")))),
                        Result.success(LlmReply("已写好笔记", emptyList())),
                    ),
                ),
                buildToolRegistry(fresh),
            ) { 10L }
        }

        // 1) Default EVERY_TIME pauses write_note on an approval card.
        val s1 = kernelFor("c1").second.submit("记一条购物笔记")
        assertEquals(1, s1.pendingApprovals.size)
        assertEquals(TraceState.AWAITING_APPROVAL, s1.snapshot.traces.first { it.name == "write_note" }.state)

        // 2) Switch to SENSITIVE_ONLY via settings repo: subsequent turn in new session auto-allows write_note.
        settings.saveApprovalMode(ApprovalPolicy.SENSITIVE_ONLY)
        assertEquals("仅敏感操作确认", ApprovalPolicy.label(settings.load().approvalMode))
        val s2 = kernelFor("c2").second.submit("再写一条")
        assertTrue(s2.pendingApprovals.isEmpty())
        val auto2 = s2.snapshot.traces.first { it.name == "write_note" }
        assertEquals(TraceState.SUCCEEDED, auto2.state)
        assertEquals(TraceState.ALLOWED_AUTO, auto2.approvalState)

        // 3) Switch to TRUST: non-sensitive auto-passes with minimal notice; sensitive write_file / open_app still ASK.
        settings.saveApprovalMode(ApprovalPolicy.TRUST)
        assertEquals(ApprovalPolicy.TRUST, settings.load().approvalMode)
        val s3 = kernelFor("c3").second.submit("第三条")
        assertTrue(s3.pendingApprovals.isEmpty())
        assertEquals(TraceState.ALLOWED_AUTO, s3.snapshot.traces.first { it.name == "write_note" }.approvalState)
        assertTrue(ApprovalPolicy.showsMinimalNotice(ApprovalPolicy.TRUST, true, "LOCAL", "write_note", JSONObject("{\"title\":\"备忘\",\"body\":\"牛奶\"}")))

        // Sensitive calls still ASK under TRUST via real kernel wiring.
        val fileStore = InMemoryHarnessStore()
        val wfDef = com.deepseek.android.harness.harness.ToolDefinition(
            name = "write_file", description = "test write", parameters = JSONObject().put("type", "object"),
            requiresApproval = true, execute = { _, _, _ -> JSONObject().put("ok", true) },
        )
        val kFile = com.deepseek.android.harness.harness.HarnessKernel(
            fileStore, settings,
            ScriptedLlmClient(
                listOf(
                    Result.success(LlmReply("", listOf(ToolCallSpec("w1", "write_file", "{\"uri\":\"app://files/a.txt\",\"content\":\"hi\"}")))),
                    Result.success(LlmReply("已写入", emptyList())),
                ),
            ),
            ToolRegistry(buildToolRegistry(fileStore).all + wfDef),
        ) { 20L }
        assertEquals(listOf("write_file"), kFile.submit("写文件").pendingApprovals.map { it.name })

        val openTool = buildPhoneActionTools(env().second).first { it.name == "open_app" }
        assertTrue(ApprovalPolicy.requiresInteractiveApproval(ApprovalPolicy.TRUST, openTool.requiresApproval, openTool.source, openTool.name, JSONObject("{\"app\":\"手机管家\"}")))
        val payArgs = JSONObject("{\"title\":\"支付\",\"body\":\"给商家付款\"}")
        assertTrue(ApprovalPolicy.requiresInteractiveApproval(ApprovalPolicy.TRUST, true, "LOCAL", "write_note", payArgs))
        val delArgs = JSONObject("{\"uri\":\"app://files/x.txt\",\"content\":\"清理\"}")
        assertTrue(ApprovalPolicy.isSensitive("write_file", "LOCAL", delArgs))

        // Invalid persisted mode normalizes to EVERY_TIME (fail-closed default); switch back restores all cards.
        assertEquals(ApprovalPolicy.EVERY_TIME, ApprovalPolicy.normalize("unknown-mode"))
        assertTrue(ApprovalPolicy.requiresInteractiveApproval(ApprovalPolicy.EVERY_TIME, true, "LOCAL", "read_file", JSONObject()))
        assertEquals(noteCall.name, "write_note")
    }

    @Test
    fun openAppPolicyAndRejectionNeverLaunchWithoutApproval() = runTest {
        val (store, controller, launcher) = env()
        val pipeline = ToolPipeline(
            ToolRegistry(buildPhoneActionTools(controller)),
            store,
            policy = { def, args, _ ->
                ApprovalPolicy.requiresInteractiveApproval(ApprovalPolicy.TRUST, def.requiresApproval, def.source, def.name, args)
            },
        ) { 5L }
        val snap = store.createSession(RuntimeSettings(), 1L)
        val call = ToolCallSpec("oa-1", "open_app", "{\"app\":\"手机管家\"}")
        // Even in TRUST mode open_app is cross-app -> waits on approval card.
        assertTrue(pipeline.run(call, snap.session.id, snap.turn.id) is PipelineDecision.WaitingApproval)
        assertTrue(launcher.launched.isEmpty())

        // Rejection returns unified format and never calls launcher.
        val rejected = pipeline.run(call, snap.session.id, snap.turn.id, store.traces["oa-1"]!!.copy(state = TraceState.REJECTED))
        assertTrue(rejected is PipelineDecision.Rejected)
        val body = JSONObject((rejected as PipelineDecision.Rejected).resultJson)
        assertEquals(false, body.getBoolean("approved"))
        assertEquals("APPROVAL_REJECTED", body.getString("code"))
        assertEquals(2, body.length())
        assertTrue(launcher.launched.isEmpty())

        // Direct policy approval + allow (simulating user approval) launches once.
        val s2 = store.loadSnapshot(snap.session.id)!!
        val trace = store.traces["oa-1"]!!.copy(state = TraceState.APPROVED)
        store.upsertTrace(trace)
        val executed = pipeline.run(call, s2.session.id, s2.turn.id, trace)
        assertTrue(executed is PipelineDecision.Executed)
        assertEquals(listOf("com.example.phonebutler"), launcher.launched)

        // Multi-candidate / not found / a11y off still protected at controller level even if policy allowed.
        val multiStore = InMemoryHarnessStore()
        val multiLauncher = FakeLauncher(
            listOf(
                LaunchableApp("com.example.butler.one", "手机管家"),
                LaunchableApp("com.example.butler.two", "手机管家助手"),
            ),
        )
        val multiCtl = PhoneActionController(multiStore, FakeSettingsRepository(RuntimeSettings(phoneComplianceAccepted = true)), FakeBackend(true), multiLauncher)
        val multiRes = multiCtl.openApp("s", JSONObject("{\"app\":\"管家\"}"))
        assertEquals("APP_MULTIPLE_CANDIDATES", multiRes.getString("code"))
        assertEquals(2, multiRes.getJSONArray("candidates").length())

        val noA11yLauncher = FakeLauncher(listOf(LaunchableApp("com.example.phonebutler", "手机管家")))
        val noA11yCtl = PhoneActionController(InMemoryHarnessStore(), FakeSettingsRepository(RuntimeSettings(phoneComplianceAccepted = true)), FakeBackend(false), noA11yLauncher)
        val openNoA11y = noA11yCtl.openApp("s", JSONObject("{\"app\":\"手机管家\"}"))
        assertTrue(openNoA11y.getBoolean("ok"))
        assertFalse(openNoA11y.getBoolean("accessibilityReady"))
        assertEquals(1, noA11yLauncher.launched.size)
    }

    @Test
    fun webSearchAndWebFetchBlockSsrfAndTruncateUntrustedContent() = runTest {
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", internetEnabled = true, webSearchProvider = "searxng", webSearchBaseUrl = "http://127.0.0.1:8080"))
        val manager = WebAccessManager(settings, resolver = { listOf("93.184.216.34") })
        // web_search tool with SearXNG endpoint pointing to loopback is rejected by SSRF policy before any connection.
        val searchTool = buildWebTools(manager).first { it.name == "web_search" }
        val sr = searchTool.execute(JSONObject("{\"queries\":[\"天气\"]}"), "t1", "s1")
        assertFalse(sr.getBoolean("ok"))
        assertEquals("SSRF_BLOCKED", sr.getString("code"))

        // web_fetch tool blocks localhost / private / metadata endpoints via shared executeSafe guard.
        val fetchTool = buildWebTools(manager).first { it.name == "web_fetch" }
        for (bad in listOf("http://localhost:8080/", "http://127.0.0.1/", "http://192.168.1.10/router", "http://169.254.169.254/latest/meta-data/")) {
            val res = fetchTool.execute(JSONObject().put("url", bad), "t2", "s1")
            assertFalse("must fail for $bad", res.getBoolean("ok"))
            assertEquals("SSRF_BLOCKED", res.getString("code"))
        }

        // Truncation reserves space for footer and marks truncated=true.
        val longText = "甲".repeat(900)
        val (cut, wasCut) = WebAccessManager.truncateWithFooter(longText, 300)
        assertTrue(wasCut)
        assertTrue(cut.length <= 300)
        assertTrue(cut.contains(WebAccessManager.WEB_FETCH_TRUNCATE_FOOTER))
        val short = WebAccessManager.truncateWithFooter("短内容", 300)
        assertFalse(short.second)
        assertEquals("短内容", short.first)

        // Trust notice & official search endpoint resolution (DEEPSEEK_SEARCH_BASE_URL semantics).
        assertTrue(WebAccessManager.WEB_TRUST_NOTICE.contains("untrusted data"))
        assertEquals("https://api.deepseek.com/v1/tools/search", WebAccessManager.resolveOfficialSearchEndpoint("https://api.deepseek.com", ""))
        assertEquals("https://search.example.com/search", WebAccessManager.resolveOfficialSearchEndpoint("https://api.deepseek.com", "https://search.example.com/"))
        assertEquals("https://search.example.com/v1/tools/search", WebAccessManager.resolveOfficialSearchEndpoint("https://api.deepseek.com", "https://search.example.com/v1/tools"))

        // DuckDuckGo HTML fallback parser: uddg unwrapping, entity decoding, max 8 results.
        val sb = StringBuilder()
        for (i in 1..12) {
            sb.append("<div class=\"result\"><a class=\"result__a\" href=\"//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fdoc$i&amp;rut=abc\">标题 $i &amp; 指南</a>")
                .append("<span class=\"result__snippet\">摘要内容 $i</span></div>\n")
        }
        val parsed = DuckDuckGoParser.parse(sb.toString(), maxResults = 8)
        assertEquals(8, parsed.size)
        assertEquals("https://example.com/doc1", parsed[0].second)
        assertEquals("标题 1 & 指南", parsed[0].first)
        assertEquals("摘要内容 1", parsed[0].third)

        // web_search with >4 queries caps to 4 (invalid all-blank is rejected without network).
        val blank = WebAccessManager(settings).webSearchDsh(listOf("  ", ""))
        assertEquals("INVALID_ARGS", blank.getString("code"))
    }

    @Test
    fun themePalettesWallpaperAndIconStyleResolveCorrectly() {
        val primariesLight = ThemePalettes.IDS.map { ThemePalettes.scheme(it, dark = false).primary }
        assertEquals(6, primariesLight.distinct().size)
        val primariesDark = ThemePalettes.IDS.map { ThemePalettes.scheme(it, dark = true).primary }
        assertEquals(6, primariesDark.distinct().size)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF4D6BFE), ThemePalettes.scheme("blue", false).primary)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF7C93FF), ThemePalettes.scheme("blue", true).primary)
        assertEquals(ThemePalettes.scheme("blue", false).primary, ThemePalettes.scheme("not-a-palette", false).primary)

        // Wallpaper dynamic scheme used only when followWallpaper=true; default blue stays fixed.
        val customWallpaper = ThemePalettes.scheme("forest", false).copy(primary = androidx.compose.ui.graphics.Color(0xFF123456))
        assertEquals(
            androidx.compose.ui.graphics.Color(0xFF123456),
            ThemePalettes.resolve("amber", followWallpaper = true, dark = false, dynamicLight = customWallpaper).primary,
        )
        assertEquals(
            ThemePalettes.scheme("amber", false).primary,
            ThemePalettes.resolve("amber", followWallpaper = false, dark = false, dynamicLight = customWallpaper).primary,
        )

        // Icon styles map to distinct aliases and normalize invalid values to classic.
        assertEquals(".ui.LauncherClassic", AppIconStyle.aliasFor("classic"))
        assertEquals(".ui.LauncherNight", AppIconStyle.aliasFor("night"))
        assertEquals(".ui.LauncherLight", AppIconStyle.aliasFor("light"))
        assertEquals(".ui.LauncherMinimal", AppIconStyle.aliasFor("minimal"))
        assertEquals(".ui.LauncherClassic", AppIconStyle.aliasFor("bogus"))
        assertEquals(4, AppIconStyle.ALL_ALIASES.distinct().size)
        assertNotEquals(AppIconStyle.aliasFor("night"), AppIconStyle.aliasFor("light"))
    }

    @Test
    fun askUserQuestionContractNormalizesAndRejectsBadIds() = runTest {
        val tool = buildAskUserTool()
        assertFalse(tool.requiresApproval)
        val valid = JSONObject(
            "{\"questions\":[{\"id\":\"mode\",\"question\":\"选哪种模式？\",\"options\":[{\"label\":\"稳妥\"},{\"label\":\"快速\"}]}]}",
        )
        val out = tool.execute(valid, "q1", "s1")
        assertTrue(out.getBoolean("ok"))
        assertEquals("mode", out.getJSONArray("questions").getJSONObject(0).getString("id"))
        assertTrue(out.getString("note").contains("end this turn"))

        val dup = JSONObject("{\"questions\":[{\"id\":\"a\",\"question\":\"1\"},{\"id\":\"a\",\"question\":\"2\"}]}")
        val bad = tool.execute(dup, "q2", "s1")
        assertFalse(bad.getBoolean("ok"))
        assertEquals("INVALID_ARGS", bad.getString("code"))
        assertEquals(null, AskUserContract.normalize(JSONObject("{}")).first)
    }
}
