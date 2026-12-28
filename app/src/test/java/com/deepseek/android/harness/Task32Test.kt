package com.deepseek.android.harness

import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SessionEntity
import com.deepseek.android.harness.data.SessionStatus
import com.deepseek.android.harness.harness.HarnessKernel
import com.deepseek.android.harness.harness.LlmException
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.ModelCapabilities
import com.deepseek.android.harness.harness.ToolRegistry
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.phone.AccessibilityStatusResolver
import com.deepseek.android.harness.phone.PhoneToolRefresh
import com.deepseek.android.harness.phone.buildPhoneActionTools
import com.deepseek.android.harness.ui.BackAction
import com.deepseek.android.harness.ui.HapticThrottleGate
import com.deepseek.android.harness.ui.MarkdownParseThrottle
import com.deepseek.android.harness.ui.StreamingSessionPolicy
import com.deepseek.android.harness.ui.ThemePalettes
import com.deepseek.android.harness.ui.TypewriterEngine
import com.deepseek.android.harness.ui.contrastRatio
import com.deepseek.android.harness.ui.fontScaleMultiplier
import com.deepseek.android.harness.ui.resolveBackAction
import com.deepseek.android.harness.ui.resolveDarkTheme
import com.deepseek.android.harness.ui.resolveReduceMotion
import com.deepseek.android.harness.ui.sanitizeMarkdownForDisplay
import com.deepseek.android.harness.ui.settingsParentPage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Task32Test {

    @Test
    fun typewriterAdvancesIndexPausesAtPunctuationAndCompletesImmediately() {
        val engine = TypewriterEngine(baseCharsPerSecond = 20.0) // 50ms per char
        engine.append("你好，世界。")
        assertEquals(0, engine.revealed)
        assertEquals(3, engine.advance(150L)) // 你 好 ，
        assertEquals("你好，", engine.visibleText)

        // Comma punctuation pause is 45ms: nothing new should be revealed while inside the pause window.
        assertEquals(0, engine.advance(40L))
        assertEquals("你好，", engine.visibleText)

        // After the pause expires plus one character interval, reveal resumes.
        assertEquals(1, engine.advance(55L))
        assertEquals("你好，世", engine.visibleText)

        // Source completion completes remaining text immediately without leftover characters.
        engine.markSourceComplete()
        assertEquals("你好，世界。", engine.finishNow())
        assertTrue(engine.isFullyRevealed)
        assertEquals("你好，世界。", engine.visibleText)

        val e2 = TypewriterEngine("第一句话结束。后文")
        e2.advance(500L) // reveals through 。 (5 chars * 50ms at default or base)
        e2.markSourceComplete()
        e2.advance(10L)
        assertTrue(e2.isFullyRevealed)
        assertEquals("第一句话结束。后文", e2.visibleText)
    }

    @Test
    fun stopAndRestoreNeverReplayAlreadyRevealedText() {
        val longText = "一二三四五六七八九十".repeat(3)
        val engine = TypewriterEngine(longText)
        val first = engine.advance(200L)
        assertTrue("expected partial reveal in 200ms, got $first", first in 1 until longText.length)
        engine.pause()
        val frozen = engine.revealed
        assertEquals(0, engine.advance(500L))
        assertEquals(frozen, engine.revealed)
        // Resume reveals from frozen position (never jumps back to 0).
        engine.resume()
        engine.advance(100L)
        assertTrue(engine.revealed >= frozen)
        assertEquals(longText.take(frozen), TypewriterEngine(longText, frozen).visibleText)

        // Page/session policy: existing messages on entry resume from entry length; history never animates.
        val policy = StreamingSessionPolicy(mapOf("m1" to 12))
        assertEquals(12, policy.initialRevealed("m1", contentLength = 30, isStreaming = true))
        assertEquals(30, policy.initialRevealed("m1", contentLength = 30, isStreaming = false))
        assertEquals(0, policy.initialRevealed("brandNew", contentLength = 5, isStreaming = true))
        assertEquals("EXECUTE", SessionEntity(id = "s1").mode)
    }

    @Test
    fun hapticThrottleEnforcesMinIntervalMergesBurstsAndHonorsDisable() {
        val gate = HapticThrottleGate(minIntervalMs = 55L)
        gate.updateConfig(enabled = true, intensity = "light")
        val timestamps = mutableListOf<Long>()
        var t = 1_000L
        // Simulate 60Hz reveal frames across 500ms (~100 chars).
        var revealed = 0
        val text = "这是一段用于测试逐字震动节流的连续中文正文内容，包含标点，以及更多字符用来测试高频合并震动。".repeat(3)
        repeat(45) { frame ->
            t += 16L
            val old = revealed
            revealed = (revealed + 4).coerceAtMost(text.length)
            val pulse = gate.onReveal(old, revealed, text, canVibrate = true, nowMs = t)
            if (pulse != null) timestamps += t
        }
        assertTrue("expected several gentle pulses, got ${timestamps.size}", timestamps.size >= 2)
        timestamps.zipWithNext().forEach { (a, b) ->
            assertTrue("interval ${b - a}ms must be >= 55ms", b - a >= 55L)
        }
        // Frequency never exceeds 1000/55 Hz (~18Hz), typically ~10-15Hz.
        val span = (timestamps.last() - timestamps.first()).coerceAtLeast(1L)
        assertTrue(timestamps.size * 1000.0 / span <= 19.0)

        // Disabled master switch / off intensity never vibrates.
        gate.updateConfig(enabled = false, intensity = "light")
        assertEquals(null, gate.onReveal(0, 10, text, true, t + 500L))
        gate.updateConfig(enabled = true, intensity = "off")
        assertEquals(null, gate.onReveal(0, 10, text, true, t + 500L))

        // Stop / approval / background gates (canVibrate=false) produce zero vibration.
        gate.updateConfig(enabled = true, intensity = "medium")
        assertEquals(null, gate.onReveal(0, 20, text, canVibrate = false, nowMs = t + 600L))
        assertFalse(HapticThrottleGate.systemAllowsHaptics(systemHapticsEnabled = false, hasVibrator = true))
        assertFalse(HapticThrottleGate.systemAllowsHaptics(systemHapticsEnabled = true, hasVibrator = false))
    }

    @Test
    fun hapticAndAppearanceSettingsDefaultAndPersist() = runTest {
        val defaults = RuntimeSettings()
        assertTrue(defaults.streamingHapticsEnabled)
        assertEquals("light", defaults.streamingHapticsIntensity)
        assertFalse(defaults.reduceMotion)
        assertEquals("standard", defaults.fontScalePreset)

        val repo = FakeSettingsRepository(defaults) // FakeSettingsRepository(initial: RuntimeSettings)
        repo.saveStreamingHaptics(enabled = false, intensity = "medium")
        assertFalse(repo.load().streamingHapticsEnabled)
        assertEquals("medium", repo.load().streamingHapticsIntensity)
        repo.saveStreamingHaptics(enabled = true, intensity = "light")
        assertTrue(repo.load().streamingHapticsEnabled)
        repo.saveReduceMotion(true)
        repo.saveFontScalePreset("large")
        assertTrue(repo.load().reduceMotion)
        assertEquals("large", repo.load().fontScalePreset)
    }

    @Test
    fun streamingMarkdownThrottlesParseAndDegradesUnclosedSafely() {
        val throttle = MarkdownParseThrottle(minIntervalMs = 100L, minCharsDelta = 12)
        var raw = ""
        var parsesWhenThrottled = 0
        for (i in 1..40) {
            raw += "好"
            val frame = throttle.submit(raw, isComplete = false, nowMs = 1_000L + i * 8L)
            if (frame.didParse) parsesWhenThrottled++
        }
        assertTrue("expected far fewer parses than 40 characters, got $parsesWhenThrottled", parsesWhenThrottled <= 5)
        val final = throttle.submit("## 标题\n正文 **加粗**", isComplete = true, nowMs = 2_000L)
        assertTrue(final.didParse)
        assertEquals("## 标题\n正文 **加粗**", final.text)

        val boldOpen = sanitizeMarkdownForDisplay("正在介绍 **重点内容", isComplete = false)
        assertFalse(boldOpen.contains("**"))
        assertTrue(boldOpen.contains("重点内容"))

        val tickOpen = sanitizeMarkdownForDisplay("这是 `code", isComplete = false)
        assertFalse(tickOpen.contains('`'))

        val partialTable = sanitizeMarkdownForDisplay("| 名称 | 数量", isComplete = false)
        assertFalse(partialTable.contains('|'))
        assertTrue(partialTable.contains("名称"))

        val realTable = "| 名称 | 数量 |\n| --- | --- |\n| 苹果 | 3"
        assertEquals(realTable, sanitizeMarkdownForDisplay(realTable, isComplete = false))

        val openFence = "```kotlin\nval x = 1"
        assertEquals(openFence, sanitizeMarkdownForDisplay(openFence, isComplete = false))
    }

    @Test
    fun secondaryBackStackAndPredictiveBackDecisionsNeverFinishActivity() {
        for (page in listOf("Phone", "Basic", "Advanced", "Files", "Appearance", "About", "Accessibility")) {
            assertEquals("Home", settingsParentPage(page))
            assertEquals(
                com.deepseek.android.harness.ui.BackAction.POP_SETTINGS_SUBPAGE,
                resolveBackAction(true, settingsSubPageOpen = true, false, false, turnRunning = false, pendingApprovalCount = 0),
            )
        }
        assertEquals(com.deepseek.android.harness.ui.BackAction.CLOSE_SETTINGS, resolveBackAction(true, false, false, false, false, 0))
        assertEquals(com.deepseek.android.harness.ui.BackAction.MINIMIZE_TO_DESKTOP, resolveBackAction(false, false, false, false, false, 0))
        assertEquals(com.deepseek.android.harness.ui.BackAction.POP_SETTINGS_SUBPAGE, resolveBackAction(true, true, false, false, turnRunning = true, pendingApprovalCount = 1))
    }

    @Test
    fun accessibilityBindingRefreshSelectsToolsWithoutCaching() {
        val backend = object : com.deepseek.android.harness.phone.PhoneActionBackend {
            override val id = "stub"
            override val available: Boolean = true
            override suspend fun readScreen() = Result.success(com.deepseek.android.harness.phone.ScreenSnapshot("p", emptyList()))
            override suspend fun perform(request: com.deepseek.android.harness.phone.PhoneActionRequest) = Result.success("ok")
        }
        val controller = com.deepseek.android.harness.phone.PhoneActionController(InMemoryHarnessStore(), FakeSettingsRepository(), backend)
        val all = buildPhoneActionTools(controller)
        val unbound = PhoneToolRefresh.select(all, AccessibilityStatusResolver.resolve(true, false, false), true).map { it.name }
        assertFalse("read_screen" in unbound)
        assertTrue("open_app" in unbound)
        val bound = PhoneToolRefresh.select(all, AccessibilityStatusResolver.resolve(true, true, false), true).map { it.name }
        assertTrue("read_screen" in bound && "tap_node" in bound && "input_text" in bound && "global_action" in bound)
    }

    @Test
    fun themePalettesContrastAppearanceAndReduceMotionBranches() {
        assertEquals("雾蓝", ThemePalettes.label("blue"))
        assertEquals("黛青", ThemePalettes.label("teal"))
        assertEquals("石墨", ThemePalettes.label("graphite"))
        assertEquals("琥珀", ThemePalettes.label("amber"))
        assertEquals(6, ThemePalettes.IDS.distinct().size)

        for (id in ThemePalettes.IDS) {
            for (dark in listOf(false, true)) {
                val s = ThemePalettes.scheme(id, dark)
                // Backgrounds stay neutral across all palettes (accent never tints large surfaces).
                assertEquals(if (dark) com.deepseek.android.harness.ui.DeepSeekColors.Dark.surface else com.deepseek.android.harness.ui.DeepSeekColors.Light.surface, s.surface)
                assertTrue("onSurface contrast for $id dark=$dark", contrastRatio(s.onSurface, s.surface) >= 4.5f)
                assertTrue("onSurfaceVariant contrast for $id dark=$dark", contrastRatio(s.onSurfaceVariant, s.surface) >= 4.5f)
                assertTrue("onBackground contrast for $id dark=$dark", contrastRatio(s.onBackground, s.background) >= 4.5f)
                assertTrue("primaryContainer contrast for $id dark=$dark", contrastRatio(s.onPrimaryContainer, s.primaryContainer) >= 4.5f)
                assertTrue("onPrimary contrast for $id dark=$dark", contrastRatio(s.onPrimary, s.primary) >= 4.2f)
            }
        }
        assertTrue(resolveDarkTheme("dark", false))
        assertFalse(resolveDarkTheme("light", true))
        assertTrue(resolveDarkTheme("system", true))
        assertTrue(resolveReduceMotion(userReduceMotion = true, systemAnimatorScale = 1f))
        assertTrue(resolveReduceMotion(userReduceMotion = false, systemAnimatorScale = 0f))
        assertFalse(resolveReduceMotion(userReduceMotion = false, systemAnimatorScale = 1f))
        assertTrue(fontScaleMultiplier("compact") < fontScaleMultiplier("standard"))
        assertTrue(fontScaleMultiplier("standard") < fontScaleMultiplier("large"))

        // Reduce motion keeps typewriter reveal working (pure engine independent of animation flags).
        val e = TypewriterEngine("减少动画时仍然逐字")
        assertTrue(e.advance(120L) > 0)
    }

    @Test
    fun networkExceptionBecomesVisibleErrorAndRetryOrNewSendRecovers() = runTest {
        val store = InMemoryHarnessStore()
        val settings = FakeSettingsRepository(RuntimeSettings(apiKey = "k", modelName = "deepseek-flash"))
        val llm = ScriptedLlmClient(
            listOf(
                Result.failure(LlmException("NETWORK_ERROR", "connection refused")),
                Result.success(LlmReply("重试后的正常回复", emptyList())),
                Result.failure(LlmException("HTTP_ERROR", "HTTP 503 Service Unavailable")),
                Result.success(LlmReply("新消息开启新轮成功", emptyList())),
            ),
        )
        val kernel = HarnessKernel(store, settings, llm, buildToolRegistry(store))
        val s1 = kernel.submit("第一次网络失败")
        assertEquals(SessionStatus.ERROR, s1.snapshot.session.status)
        assertNotNull(s1.lastError)
        assertNotNull(settings.loadSessionError(s1.snapshot.session.id))
        assertFalse(s1.driverRunning)

        val s2 = kernel.retry()
        assertEquals(SessionStatus.DONE, s2.snapshot.session.status)
        assertEquals("重试后的正常回复", s2.snapshot.messages.last().content)

        val s3 = kernel.submit("再次失败")
        assertEquals(SessionStatus.ERROR, s3.snapshot.session.status)
        assertNotNull(s3.lastError)
        val s4 = kernel.submit("直接再发新消息恢复")
        assertEquals(SessionStatus.DONE, s4.snapshot.session.status)
        assertEquals("新消息开启新轮成功", s4.snapshot.messages.last().content)
        assertFalse(s4.driverRunning)
        assertTrue(ModelCapabilities.supportsThinking("deepseek-flash"))
    }
}
