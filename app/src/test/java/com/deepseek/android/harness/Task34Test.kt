package com.deepseek.android.harness

import com.deepseek.android.harness.data.MessageStatus
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SessionStatus
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.files.FileAccessManager
import com.deepseek.android.harness.files.SafeFileBackend
import com.deepseek.android.harness.files.buildGeneralPathTools
import com.deepseek.android.harness.harness.ApprovalPolicy
import com.deepseek.android.harness.harness.HarnessKernel
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.PipelineDecision
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.ToolPipeline
import com.deepseek.android.harness.harness.ToolRegistry
import com.deepseek.android.harness.harness.ToolRiskClassifier
import com.deepseek.android.harness.harness.ToolRiskLevel
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.phone.AccessibilityStatusResolver
import com.deepseek.android.harness.phone.PhoneActionController
import com.deepseek.android.harness.phone.PhoneToolRefresh
import com.deepseek.android.harness.phone.PathSafety
import com.deepseek.android.harness.phone.PhoneShellRegistry
import com.deepseek.android.harness.phone.ScreenSnapshot
import com.deepseek.android.harness.phone.ShellAvailabilityCode
import com.deepseek.android.harness.phone.ShellCommandGateway
import com.deepseek.android.harness.phone.ShellExecResult
import com.deepseek.android.harness.phone.ShellGatewayStatus
import com.deepseek.android.harness.phone.buildPhoneActionTools
import com.deepseek.android.harness.phone.buildShizukuShellTool
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class Task34Test {

    private class FakeShellGateway(
        private var statusResult: ShellGatewayStatus,
        private val onRun: (String, Long) -> ShellExecResult = { _, _ ->
            ShellExecResult("OK", 0, "drwx------ 4 u0_a1 u0_a1 4096 cache\n", "")
        },
    ) : ShellCommandGateway {
        var runCalls = 0
        override suspend fun status(): ShellGatewayStatus = statusResult
        override suspend fun runShell(command: String, timeoutMs: Long): ShellExecResult {
            runCalls++
            return onRun(command, timeoutMs)
        }
        fun setStatus(s: ShellGatewayStatus) { statusResult = s }
    }

    private fun readyGatewayStatus() = ShellGatewayStatus(ShellAvailabilityCode.AVAILABLE, "ok", "ok", uid = 2000)

    // ------------------------------------------------------------------
    // 1. General risk classification: LOW / MEDIUM / HIGH
    // ------------------------------------------------------------------

    @Test
    fun riskClassifierSeparatesLowMediumAndHighWithoutTaskSpecificCleaningLabels() {
        // LOW read-only
        assertEquals(ToolRiskLevel.LOW, ToolRiskClassifier.assessShellCommand("ls -la /sdcard").level)
        assertEquals(ToolRiskLevel.LOW, ToolRiskClassifier.assessShellCommand("du -sh /data/data/com.example.app/cache").level)
        assertEquals(ToolRiskLevel.LOW, ToolRiskClassifier.assessShellCommand("dumpsys activity top").level)
        assertEquals(ToolRiskLevel.LOW, ToolRiskClassifier.assessShellCommand("pm list packages -3").level)
        assertEquals(ToolRiskLevel.LOW, ToolRiskClassifier.assessShellCommand("pm path com.example.app").level)
        assertEquals(ToolRiskLevel.LOW, ToolRiskClassifier.assessShellCommand("settings get system font_scale").level)
        assertEquals(ToolRiskLevel.LOW, ToolRiskClassifier.assessShellCommand("echo 'a > b'").level) // quoted redirect is not write

        // MEDIUM state changes (never auto-pass even in TRUST mode)
        val mediums = listOf(
            "input tap 300 800",
            "input text hello",
            "pm trim-caches 1G",
            "am force-stop com.tencent.mm",
            "rm /sdcard/Download/old.apk",
            "settings put system font_scale 1.3",
            "mkdir /sdcard/mydir",
        )
        for (cmd in mediums) {
            val a = ToolRiskClassifier.assessShellCommand(cmd)
            assertEquals("expected MEDIUM for $cmd", ToolRiskLevel.MEDIUM, a.level)
            assertTrue("medium must require approval", a.requiresApproval)
            assertFalse("medium is not high", a.requiresSecondConfirm)
            assertTrue("TRUST must still show card for medium", ApprovalPolicy.requiresInteractiveApproval(
                ApprovalPolicy.TRUST, true, "PHONE_ACTION", "shizuku_shell", JSONObject().put("command", cmd),
            ))
        }

        // HIGH risk
        val highs = listOf(
            "pm clear com.example.app",
            "pm uninstall com.example.app",
            "pm disable com.example.app",
            "rm -rf /sdcard/Android/data/com.example.app/cache",
            "rm -rf /sdcard",
            "settings put secure accessibility_enabled 0",
            "settings put global adb_enabled 0",
            "pm grant com.example.app android.permission.READ_SMS",
        )
        for (cmd in highs) {
            val a = ToolRiskClassifier.assessShellCommand(cmd)
            assertEquals("expected HIGH for $cmd", ToolRiskLevel.HIGH, a.level)
            assertTrue("high must require second confirm", a.requiresSecondConfirm)
            assertTrue("TRUST must show card for high", ApprovalPolicy.requiresInteractiveApproval(
                ApprovalPolicy.TRUST, true, "PHONE_ACTION", "shizuku_shell", JSONObject().put("command", cmd),
            ))
        }

        // Shell chain cannot launder a high-risk tail behind a low-risk prefix.
        assertEquals(ToolRiskLevel.HIGH, ToolRiskClassifier.assessShellCommand("ls -la && pm clear com.example.app").level)
        assertEquals(ToolRiskLevel.HIGH, ToolRiskClassifier.assessShellCommand("du -sh /sdcard | pm uninstall com.example.app").level)
        // Unknown shell commands default to MEDIUM (never auto-execute unknown commands).
        assertEquals(ToolRiskLevel.MEDIUM, ToolRiskClassifier.assessShellCommand("some_unknown_bin --flag").level)

        // Low-risk shell per user mode: TRUST/SENSITIVE_ONLY auto, EVERY_TIME light card when definition requires approval.
        val lsArgs = JSONObject().put("command", "ls /sdcard")
        assertFalse(ApprovalPolicy.requiresInteractiveApproval(ApprovalPolicy.TRUST, true, "PHONE_ACTION", "shizuku_shell", lsArgs))
        assertFalse(ApprovalPolicy.requiresInteractiveApproval(ApprovalPolicy.SENSITIVE_ONLY, true, "PHONE_ACTION", "shizuku_shell", lsArgs))
        assertTrue(ApprovalPolicy.requiresInteractiveApproval(ApprovalPolicy.EVERY_TIME, true, "PHONE_ACTION", "shizuku_shell", lsArgs))
    }

    @Test
    fun toolRiskTiersApplyToAccessibilityAndFilePrimitives() {
        assertEquals(ToolRiskLevel.LOW, ToolRiskClassifier.assessTool("read_screen", "PHONE_ACTION", JSONObject()).level)
        assertEquals(ToolRiskLevel.LOW, ToolRiskClassifier.assessTool("read_file", "LOCAL", JSONObject()).level)
        assertEquals(ToolRiskLevel.MEDIUM, ToolRiskClassifier.assessTool("tap_xy", "PHONE_ACTION", JSONObject().put("x", 1).put("y", 2)).level)
        assertEquals(ToolRiskLevel.MEDIUM, ToolRiskClassifier.assessTool("swipe", "PHONE_ACTION", JSONObject()).level)
        assertEquals(ToolRiskLevel.MEDIUM, ToolRiskClassifier.assessTool("delete_path", "LOCAL", JSONObject().put("path", "app://files/a.txt")).level)
        assertEquals(ToolRiskLevel.HIGH, ToolRiskClassifier.assessTool("delete_path", "LOCAL", JSONObject().put("path", "app://files/dir").put("recursive", true)).level)
        assertTrue(ApprovalPolicy.requiresInteractiveApproval(ApprovalPolicy.TRUST, true, "LOCAL", "delete_path", JSONObject().put("path", "app://files/a.txt")))
    }

    // ------------------------------------------------------------------
    // 2. Shizuku fail-closed on uninstalled / not running / unauthorized / dropped
    // ------------------------------------------------------------------

    @Test
    fun shizukuUnauthorizedOrUnavailableFailClosedNeverExecutesAndReturnsExplicitStatus() = runTest {
        val cases = listOf(
            ShellAvailabilityCode.MANAGER_NOT_INSTALLED to "SHIZUKU_NOT_INSTALLED",
            ShellAvailabilityCode.SERVICE_NOT_RUNNING to "SHIZUKU_NOT_RUNNING",
            ShellAvailabilityCode.PERMISSION_NOT_GRANTED to "SHIZUKU_PERMISSION_DENIED",
            ShellAvailabilityCode.BINDER_UNAVAILABLE to "SHIZUKU_BINDER_UNAVAILABLE",
            ShellAvailabilityCode.DISCONNECTED to "SHIZUKU_DISCONNECTED",
        )
        for ((code, expectedToolCode) in cases) {
            val fake = FakeShellGateway(ShellGatewayStatus(code, "unavailable detail $code", "guide step"))
            val tool = buildShizukuShellTool { fake }
            val res = tool.execute(JSONObject().put("command", "pm list packages"), "tc-1", "s1")
            assertFalse(res.getBoolean("ok"))
            assertEquals(expectedToolCode, res.getString("code"))
            assertEquals(-1, res.getInt("exitCode"))
            assertTrue(res.getString("nextStep").isNotBlank())
            assertEquals("runShell must never be called when status not ready for $code", 0, fake.runCalls)
        }
        // Null gateway (Play build behavior): fail closed explicitly.
        val noGw = buildShizukuShellTool { null }
        val rNull = noGw.execute(JSONObject().put("command", "id"), "tc-2", "s1")
        assertFalse(rNull.getBoolean("ok"))
        assertEquals("SHIZUKU_UNAVAILABLE", rNull.getString("code"))
    }

    @Test
    fun shizukuShellReturnsStdoutStderrExitCodeTruncationAndTimeoutStructurally() = runTest {
        val longText = "x".repeat(25_000)
        val fake = FakeShellGateway(readyGatewayStatus()) { _, _ ->
            ShellExecResult("SHELL_EXIT_NONZERO", 1, longText, "Permission denied")
        }
        val tool = buildShizukuShellTool { fake }
        val res = tool.execute(JSONObject().put("command", "cat /data/x"), "tc", "s")
        assertFalse(res.getBoolean("ok"))
        assertEquals("SHELL_EXIT_NONZERO", res.getString("code"))
        assertEquals(1, res.getInt("exitCode"))
        assertEquals(20_000, res.getString("stdout").length)
        assertTrue(res.getBoolean("stdoutTruncated"))
        assertEquals("Permission denied", res.getString("stderr"))

        val timeoutFake = FakeShellGateway(readyGatewayStatus()) { _, _ ->
            ShellExecResult("SHELL_TIMEOUT", -1, "partial", "", timedOut = true)
        }
        val tres = buildShizukuShellTool { timeoutFake }
            .execute(JSONObject().put("command", "sleep 60").put("timeoutMs", 2_000), "t2", "s")
        assertFalse(tres.getBoolean("ok"))
        assertEquals("SHELL_TIMEOUT", tres.getString("code"))
        assertTrue(tres.getBoolean("timedOut"))
        assertEquals("partial", tres.getString("stdout"))
    }

    // ------------------------------------------------------------------
    // 3. Path traversal & wildcard protection
    // ------------------------------------------------------------------

    @Test
    fun pathTraversalRejectsEncodingShellMetacharsAndEscapesOutsideRoot() = runBlocking {
        assertNull(PathSafety.normalizeAbsolute("/sdcard/../data/data"))
        assertNull(PathSafety.normalizeAbsolute("/sdcard/%2e%2e/secret"))
        assertNull(PathSafety.normalizeAbsolute("/sdcard/%252e%252e/secret"))
        assertNull(PathSafety.normalizeAbsolute("/sdcard/a\\..\\b"))
        assertFalse(PathSafety.checkExplicitDeletablePath("/").ok)
        assertFalse(PathSafety.checkExplicitDeletablePath("/system/app").ok)
        assertFalse(PathSafety.checkExplicitDeletablePath("/sdcard/a;rm -rf b").ok)
        assertFalse(PathSafety.checkExplicitDeletablePath("/sdcard/*.log").ok)
        assertFalse(PathSafety.checkExplicitDeletablePath("/sdcard/'x'").ok)
        assertFalse(PathSafety.checkExplicitDeletablePath("/data/data/${ToolRiskClassifier.SELF_PACKAGE}/cache").ok)

        // Actual tool execution inside temp dir: traversal file outside root must never be touched.
        val baseDir = Files.createTempDirectory("task34-files").toFile()
        try {
            val appRoot = File(baseDir, "files").apply { mkdirs() }
            val secretOutside = File(baseDir, "secret.txt").apply { writeText("KEEP_ME") }
            val fakeManager = FileAccessManager(FakeSettingsRepository(), NoopBackend, appRoot)
            val tools = buildGeneralPathTools(fakeManager, appRoot)
            val deleteTool = tools.first { it.name == "delete_path" }
            val pipeline = ToolPipeline(ToolRegistry(listOf(deleteTool)), InMemoryHarnessStore()) { 1L }
            val store = InMemoryHarnessStore()
            val p2 = ToolPipeline(ToolRegistry(listOf(deleteTool)), store) { 1L }
            val snap = store.createSession(RuntimeSettings(), 1L)

            val badPaths = listOf(
                "app://files/../secret.txt",
                "app://files/%2e%2e/secret.txt",
                "${appRoot.absolutePath}/../secret.txt",
                "/system",
                "/",
            )
            for ((idx, bp) in badPaths.withIndex()) {
                val call = ToolCallSpec("dp-$idx", "delete_path", JSONObject().put("path", bp).toString())
                val waiting = p2.run(call, snap.session.id, snap.turn.id)
                if (waiting is PipelineDecision.WaitingApproval) {
                    val executed = p2.run(call, snap.session.id, snap.turn.id, waiting.trace.copy(state = TraceState.APPROVED))
                    assertTrue(executed is PipelineDecision.Executed)
                    assertFalse(JSONObject((executed as PipelineDecision.Executed).resultJson).getBoolean("ok"))
                } else {
                    assertTrue("forbidden path must not even ask approval: $bp -> $waiting", waiting is PipelineDecision.Executed)
                    assertFalse(JSONObject((waiting as PipelineDecision.Executed).resultJson).getBoolean("ok"))
                }
            }
            assertTrue("secret file outside root must survive", secretOutside.exists())
            assertEquals("KEEP_ME", secretOutside.readText())
            assertTrue(pipeline != null)
        } finally {
            baseDir.deleteRecursively()
        }
    }

    private object NoopBackend : SafeFileBackend {
        override suspend fun listChildren(treeUri: String, parentUri: String?): Result<List<com.deepseek.android.harness.files.FileEntry>> = Result.success(emptyList())
        override suspend fun readBytes(uri: String, maxBytes: Int): Result<ByteArray> = Result.failure(IllegalStateException("noop"))
        override suspend fun writeBytes(uri: String, bytes: ByteArray): Result<Unit> = Result.success(Unit)
        override suspend fun createDocument(treeUri: String, parentUri: String?, name: String, mime: String, bytes: ByteArray): Result<String> = Result.failure(IllegalStateException("noop"))
    }

    // ------------------------------------------------------------------
    // 4. System critical packages and self hard ban; financial protection
    // ------------------------------------------------------------------

    @Test
    fun systemCriticalSelfAndFinancialPackagesAreProtectedAndCannotBeBypassedByApprovalState() = runTest {
        val self = ToolRiskClassifier.SELF_PACKAGE
        val forbiddenCmds = listOf(
            "pm clear com.android.systemui",
            "pm uninstall android",
            "pm disable com.android.packageinstaller",
            "am force-stop com.android.systemui",
            "pm clear $self",
            "pm uninstall $self",
            "am force-stop $self",
            "rm -rf /data/data/$self",
            "rm -rf /",
            "rm -rf /system",
            "ls; pm uninstall android",
        )
        for (cmd in forbiddenCmds) {
            assertEquals("expected FORBIDDEN for $cmd", ToolRiskLevel.FORBIDDEN, ToolRiskClassifier.assessShellCommand(cmd).level)
        }

        // Even a pre-existing APPROVED trace cannot execute a forbidden command through ToolPipeline.
        var executedBody = 0
        val shellTool = buildShizukuShellTool { FakeShellGateway(readyGatewayStatus()) }.let { orig ->
            orig.copy(execute = { _, _, _ -> executedBody++; JSONObject().put("ok", true) })
        }
        val store = InMemoryHarnessStore()
        val pipeline = ToolPipeline(ToolRegistry(listOf(shellTool)), store, policy = { _, _, _ -> false }, now = { 10L })
        val snap = store.createSession(RuntimeSettings(), 1L)
        for ((i, cmd) in forbiddenCmds.withIndex()) {
            val preApproved = ToolTraceEntityHelper.approved("f-$i", snap.session.id, snap.turn.id, cmd)
            val out = pipeline.run(ToolCallSpec("f-$i", "shizuku_shell", preApproved.argsJson), snap.session.id, snap.turn.id, preApproved)
            assertTrue(out is PipelineDecision.Executed)
            val body = JSONObject((out as PipelineDecision.Executed).resultJson)
            assertFalse(body.getBoolean("ok"))
            assertEquals("FORBIDDEN_TARGET", body.getString("code"))
            assertEquals(TraceState.FAILED, store.traces["f-$i"]?.state)
        }
        assertEquals("forbidden tool bodies never executed", 0, executedBody)

        // Financial packages -> HIGH risk + still subject to allowlist downstream (existing controller check preserved).
        assertTrue(com.deepseek.android.harness.phone.isFinancialPackage("com.eg.android.AlipayGphone"))
        assertEquals(ToolRiskLevel.HIGH, ToolRiskClassifier.assessTool("open_app", "PHONE_ACTION", JSONObject().put("app", "com.eg.android.AlipayGphone")).level)
        assertEquals(ToolRiskLevel.HIGH, ToolRiskClassifier.assessTool("tap_node", "PHONE_ACTION", JSONObject().put("text", "确认").put("packageName", "com.icbc")).level)
    }

    private object ToolTraceEntityHelper {
        fun approved(id: String, sessionId: String, turnId: String, cmd: String) = com.deepseek.android.harness.data.ToolTraceEntity(
            id = id, sessionId = sessionId, turnId = turnId, name = "shizuku_shell",
            argsJson = JSONObject().put("command", cmd).toString(),
            state = TraceState.APPROVED, approvalState = TraceState.APPROVED,
            errorCode = null, resultJson = null,
            source = "PHONE_ACTION", targetLabel = null, approvalSummary = null, createdAt = 1L, updatedAt = 1L,
        )
    }

    // ------------------------------------------------------------------
    // 5. No task-specific junk/uninstall tools; Accessibility binding refresh with all primitives
    // ------------------------------------------------------------------

    @Test
    fun noSpecializedJunkOrUninstallToolsAndAccessibilityRefreshExposesAllPrimitives() = runTest {
        val forbiddenNames = setOf("scan_third_party_junk", "clean_app_cache", "clear_app_data", "uninstall_app", "delete_junk")
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(phoneComplianceAccepted = true))
        val backend = object : com.deepseek.android.harness.phone.PhoneActionBackend {
            override val id = "fake"
            override val available = true
            override suspend fun readScreen() = Result.success(ScreenSnapshot("com.example", listOf(
                com.deepseek.android.harness.phone.ScreenNode(0, text = "OK", bounds = "0,0,100,50", clickable = true),
            )))
            override suspend fun perform(request: com.deepseek.android.harness.phone.PhoneActionRequest) = Result.success("OK")
        }
        val controller = PhoneActionController(store, settings, backend)
        val baseNames = buildToolRegistry(store).all.map { it.name } + buildFileAccessToolsNames()
        assertTrue((baseNames + buildPhoneActionTools(controller).map { it.name }).none { it in forbiddenNames })

        val phoneTools = buildPhoneActionTools(controller) + buildShizukuShellTool { null }
        val unbound = PhoneToolRefresh.select(phoneTools, AccessibilityStatusResolver.resolve(true, false, false), true).map { it.name }
        assertEquals(listOf("check_accessibility_status", "open_app", "shizuku_shell"), unbound)
        val bound = PhoneToolRefresh.select(phoneTools, AccessibilityStatusResolver.resolve(true, true, false), true).map { it.name }
        assertTrue(bound.containsAll(listOf("open_app", "read_screen", "tap_node", "tap_xy", "swipe", "input_text", "global_action", "shizuku_shell")))
        val readTool = phoneTools.first { it.name == "read_screen" }
        assertFalse("read_screen is low-risk read-only", readTool.requiresApproval)

        // tap_node by bounds works via controller path (fake backend records TapXY)
        val r = controller.tapNode("s1", JSONObject().put("bounds", "0,0,100,50"))
        assertEquals("ok:true check", true, r.optBoolean("ok"))
    }

    private fun buildFileAccessToolsNames(): List<String> =
        listOf("list_files", "read_file", "write_file", "search_files", "list_dir", "delete_path")

    // ------------------------------------------------------------------
    // 6. Tool failure returned to model so it can adapt (not stuck UI / fake success)
    // ------------------------------------------------------------------

    @Test
    fun shellFailureAndForbiddenErrorsAreFedBackToModelInNextLlmRequest() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", approvalMode = ApprovalPolicy.TRUST, phoneComplianceAccepted = true))
        val fakeGateway = FakeShellGateway(readyGatewayStatus()) { cmd, _ ->
            if ("du" in cmd) ShellExecResult("SHELL_EXIT_NONZERO", 2, "", "du: /nonexistent: No such file or directory")
            else ShellExecResult("OK", 0, "cleared", "")
        }
        val shellTool = buildShizukuShellTool { fakeGateway }
        val tools = ToolRegistry(buildToolRegistry(store).all + shellTool)
        val llm = ScriptedLlmClient(
            listOf(
                Result.success(LlmReply("", listOf(ToolCallSpec("sh-1", "shizuku_shell", "{\"command\":\"du -sh /nonexistent\"}")))),
                Result.success(LlmReply("", listOf(ToolCallSpec("sh-2", "shizuku_shell", "{\"command\":\"pm clear android\"}")))),
                Result.success(LlmReply("目标路径不存在且目标包受保护，已停止自动操作，请确认后再试。", emptyList())),
            ),
        )
        val kernel = HarnessKernel(store, settings, llm, tools) { System.currentTimeMillis() }
        val result = kernel.submit("帮我查询并清理")
        assertEquals(SessionStatus.DONE, result.snapshot.session.status)
        assertEquals(3, llm.calls)
        // Second request carries first tool's non-zero exit result to model.
        val wire2 = llm.sentMessages[1]
        val toolMsg1 = wire2.first { it.role == "tool" && it.toolCallId == "sh-1" }
        assertTrue(toolMsg1.content!!.contains("SHELL_EXIT_NONZERO") && toolMsg1.content.contains("No such file or directory"))
        // Third request carries hard-forbidden structured result to model.
        val wire3 = llm.sentMessages[2]
        val toolMsg2 = wire3.first { it.role == "tool" && it.toolCallId == "sh-2" }
        assertTrue(toolMsg2.content!!.contains("FORBIDDEN_TARGET"))
        assertEquals(1, fakeGateway.runCalls) // first du ran once; forbidden second command never reached runShell
        assertEquals("目标路径不存在且目标包受保护，已停止自动操作，请确认后再试。", result.snapshot.messages.last { it.role == "assistant" }.content)
    }

    // ------------------------------------------------------------------
    // 7. Unified rejection format on shell medium risk + phone rejection blocks shell follow-up
    // ------------------------------------------------------------------

    @Test
    fun shellMediumApprovalRejectionUsesExactTwoKeyFormatAndKernelStopsFurtherPrimitives() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", phoneComplianceAccepted = true))
        val fakeGateway = FakeShellGateway(readyGatewayStatus())
        val shellTool = buildShizukuShellTool { fakeGateway }
        val tools = buildToolRegistry(store, extraTools = listOf(shellTool))
        val llm = ScriptedLlmClient(listOf(
            Result.success(LlmReply("", listOf(ToolCallSpec("sh-rej", "shizuku_shell", "{\"command\":\"input tap 100 200\"}")))),
            Result.success(LlmReply("已按你的拒绝停止本次操作。", emptyList())),
        ))
        val kernel = HarnessKernel(store, settings, llm, tools) { System.currentTimeMillis() }
        val waiting = kernel.submit("模拟点击")
        assertEquals(SessionStatus.AWAITING_APPROVAL, waiting.snapshot.session.status)
        assertEquals(1, waiting.pendingApprovals.size)

        val rejected = kernel.reject("sh-rej")
        val toolMsg = rejected.snapshot.messages.first { it.role == "tool" && it.toolCallId == "sh-rej" }
        val json = JSONObject(toolMsg.content)
        assertEquals(2, json.length())
        assertFalse(json.getBoolean("approved"))
        assertEquals("APPROVAL_REJECTED", json.getString("code"))
        assertEquals(0, fakeGateway.runCalls)
        // After shell rejection, phone action tools (including shizuku_shell) are excluded from follow-up LLM requests.
        val lastTools = llm.sentToolNames.last()
        assertFalse(lastTools.contains("shizuku_shell"))
        assertEquals("已按你的拒绝停止本次操作。", rejected.snapshot.messages.last { it.role == "assistant" }.content)
    }

    @Test
    fun legacyPipelineRejectionFormatRemainsExact() = runTest {
        val store = InMemoryHarnessStore()
        val gw = FakeShellGateway(readyGatewayStatus())
        val def = buildShizukuShellTool { gw }
        val pipeline = ToolPipeline(ToolRegistry(listOf(def)), store, policy = { _, _, _ -> true }) { 10L }
        val snap = store.createSession(RuntimeSettings(), 1L)
        val call = ToolCallSpec("p1", "shizuku_shell", "{\"command\":\"pm clear com.x\"}")
        val w = pipeline.run(call, snap.session.id, snap.turn.id)
        assertTrue(w is PipelineDecision.WaitingApproval)
        val rejected = pipeline.run(call, snap.session.id, snap.turn.id, store.traces["p1"]!!.copy(state = TraceState.REJECTED))
        assertTrue(rejected is PipelineDecision.Rejected)
        val body = JSONObject((rejected as PipelineDecision.Rejected).resultJson)
        assertEquals(2, body.length())
        assertFalse(body.getBoolean("approved"))
        assertEquals("APPROVAL_REJECTED", body.getString("code"))
    }
}
