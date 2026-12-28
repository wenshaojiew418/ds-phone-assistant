package com.deepseek.android.harness

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.util.Log
import android.util.Xml
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.deepseek.android.harness.data.AndroidSettingsRepository
import com.deepseek.android.harness.data.HarnessDatabase
import com.deepseek.android.harness.data.PhoneActionStateEntity
import com.deepseek.android.harness.data.RoomHarnessStore
import com.deepseek.android.harness.phone.AccessibilityPhoneBackend
import com.deepseek.android.harness.phone.ClickStage
import com.deepseek.android.harness.phone.NodeResolver
import com.deepseek.android.harness.phone.PhoneActionController
import com.deepseek.android.harness.phone.Resolution
import com.deepseek.android.harness.phone.ScreenNode
import com.deepseek.android.harness.phone.TapTarget
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

/**
 * Runtime verification on the emulator (sideloadOnly only).
 * Instrumentation runs in the test process; the app's AccessibilityService lives in the app process,
 * so service enablement is checked via AccessibilityManager + real window XML from uiautomator.
 */
@RunWith(AndroidJUnit4::class)
class PhoneActionRuntimeInstrumentedTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Reads the real hierarchy dumped via `uiautomator dump` and copied into app-private filesDir. */
    private fun dumpRealNodes(): List<ScreenNode> {
        val file = java.io.File(ctx.filesDir, "window.xml")
        assertTrue("missing real hierarchy dump in filesDir", file.exists() && file.length() > 100)
        val xml = file.readText()
        val parser = Xml.newPullParser()
        parser.setInput(java.io.StringReader(xml))
        val nodes = mutableListOf<ScreenNode>()
        val stack = ArrayDeque<Int>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "node") {
                val idx = nodes.size
                nodes += ScreenNode(
                    index = idx,
                    text = parser.getAttributeValue(null, "text"),
                    contentDesc = parser.getAttributeValue(null, "content-desc"),
                    resourceId = parser.getAttributeValue(null, "resource-id"),
                    className = parser.getAttributeValue(null, "class"),
                    bounds = normalizeBounds(parser.getAttributeValue(null, "bounds")),
                    clickable = parser.getAttributeValue(null, "clickable") == "true",
                    parentIndex = stack.lastOrNull(),
                )
                stack.addLast(idx)
            } else if (event == XmlPullParser.END_TAG && parser.name == "node") {
                if (stack.isNotEmpty()) stack.removeLast()
            }
            event = parser.next()
        }
        return nodes
    }

    /** uiautomator emits "[l,t][r,b]"; ScreenNode uses the AccessibilityNodeInfo form "l,t,r,b". */
    private fun normalizeBounds(raw: String?): String? = raw?.let {
        Regex("\\[\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\]\\[\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*\\]")
            .matchEntire(it)?.let { m -> "${m.groupValues[1]},${m.groupValues[2]},${m.groupValues[3]},${m.groupValues[4]}" }
    }

    @Test
    fun accessibilityServiceEnabledAndRealNodeTreeReadable(): Unit = runBlocking {
        val enabled = android.provider.Settings.Secure.getString(
            ctx.contentResolver,
            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        assertTrue("Accessibility service not enabled: $enabled", enabled.contains("HarnessAccessibilityService"))
        // Instrumentation runs in the target app process (no targetProcess specified), so backend availability
        // must reflect real onServiceConnected binding rather than a hardcoded false.
        val boundNow = com.deepseek.android.harness.phone.HarnessAccessibilityService.active != null &&
            com.deepseek.android.harness.phone.AccessibilityRuntime.isBound
        assertEquals("AccessibilityPhoneBackend.available must match live service binding", boundNow, AccessibilityPhoneBackend().available)

        // uiautomator itself relies on the accessibility subsystem; a real dump proves a11y tree availability.
        val nodes = dumpRealNodes()
        assertTrue("real node tree empty", nodes.size > 3)
        assertTrue("no clickable nodes", nodes.any { it.clickable })
        assertTrue("no bounded nodes", nodes.any { NodeResolver.parseBounds(it.bounds.orEmpty()) != null })
        Log.i("HarnessRuntime", "a11y enabled + real node tree: nodes=${nodes.size} clickable=${nodes.count { it.clickable }}")
    }

    @Test
    fun threeStageDegradationOnRealNodeTree(): Unit = runBlocking {
        val nodes = dumpRealNodes().toMutableList()
        assertTrue("real node tree too small", nodes.size > 3)

        // Stage 2 (unmodified real tree): first-run guide TextButton "稍后填写" has a real clickable View parent.
        val realChild = nodes.first { it.text == "稍后填写" }
        val r2 = NodeResolver.resolve(nodes, TapTarget(text = "稍后填写"))
        assertTrue("stage2 expected CLICKABLE_ANCESTOR, got $r2", r2 is Resolution.Click && r2.stage == ClickStage.CLICKABLE_ANCESTOR)
        assertEquals(realChild.index, (r2 as Resolution.Click).targetIndex)
        assertTrue("resolved ancestor must be clickable", nodes[r2.nodeIndex].clickable)

        // Stage 1: label the real clickable ancestor to exercise exact-match branch on a real node.
        val realClickable = nodes[r2.nodeIndex]
        nodes[realClickable.index] = realClickable.copy(text = "__REAL_CLICKABLE_LABELED__")
        val r1 = NodeResolver.resolve(nodes, TapTarget(text = "__REAL_CLICKABLE_LABELED__"))
        assertTrue("stage1 expected EXACT_NODE, got $r1", r1 is Resolution.Click && r1.stage == ClickStage.EXACT_NODE)
        assertEquals(realClickable.index, (r1 as Resolution.Click).targetIndex)

        // Stage 3 (unmodified real tree): plain welcome heading with bounds and no clickable ancestor.
        val realPlain = nodes.first { it.text == "欢迎使用 DS 手机助手" }
        val r3 = NodeResolver.resolve(nodes, TapTarget(text = realPlain.text!!))
        assertTrue("stage3 expected COORDINATE_GESTURE, got $r3", r3 is Resolution.Click && r3.stage == ClickStage.COORDINATE_GESTURE)
        assertEquals(realPlain.index, (r3 as Resolution.Click).targetIndex)

        val noBounds = ScreenNode(
            index = nodes.size,
            text = "__UNCLICKABLE_NO_BOUNDS__",
            bounds = null,
            clickable = false,
            parentIndex = null,
        )
        nodes += noBounds
        assertEquals(Resolution.NotFound, NodeResolver.resolve(nodes, TapTarget(text = noBounds.text!!)))
        assertEquals(Resolution.NotFound, NodeResolver.resolve(nodes, TapTarget(text = "__NO_SUCH_NODE__")))
        Log.i("HarnessRuntime", "degradation on real tree: EXACT_NODE -> CLICKABLE_ANCESTOR -> COORDINATE_GESTURE -> NotFound")
    }

    @Test
    fun step1SeedRateLimitAndRiskStateForProcessKill(): Unit = runBlocking {
        AndroidSettingsRepository(ctx).savePhoneComplianceAccepted(true)
        val store = RoomHarnessStore(HarnessDatabase.build(ctx))
        val now = System.currentTimeMillis()
        val sid = "runtime-kill-verify"
        store.upsertPhoneActionState(
            PhoneActionStateEntity(
                sessionId = sid,
                actionCount = 30,
                riskPaused = true,
                riskReason = "命中风控文本：环境异常",
                updatedAt = now,
            ),
        )
        store.upsertCooldown(sid, "pkg:com.deepseek.android.harness", now)
        store.upsertCooldown(sid, "node:com.deepseek.android.harness|设置", now)
        assertEquals(30, store.getPhoneActionState(sid)!!.actionCount)
        Log.i("HarnessRuntime", "seeded risk/rate state for am kill; session=$sid")
    }

    @Test
    fun step2AssertRateLimitAndRiskSurviveProcessKill(): Unit = runBlocking {
        val sid = "runtime-kill-verify"
        val store = RoomHarnessStore(HarnessDatabase.build(ctx))
        val state = store.getPhoneActionState(sid)
        assertNotNull("PhoneActionState lost after am kill", state)
        assertEquals(30, state!!.actionCount)
        assertTrue("riskPaused lost after am kill", state.riskPaused)
        assertTrue(state.riskReason.orEmpty().contains("环境异常"))
        assertNotNull("package cooldown lost", store.getCooldown(sid, "pkg:com.deepseek.android.harness"))
        assertNotNull("node cooldown lost", store.getCooldown(sid, "node:com.deepseek.android.harness|设置"))

        val testBackend = object : com.deepseek.android.harness.phone.PhoneActionBackend {
            override val id = "test-harness"
            override val available = true
            override suspend fun readScreen(): Result<com.deepseek.android.harness.phone.ScreenSnapshot> =
                Result.success(com.deepseek.android.harness.phone.ScreenSnapshot("com.deepseek.android.harness", dumpRealNodes()))
            override suspend fun perform(request: com.deepseek.android.harness.phone.PhoneActionRequest): Result<String> =
                Result.failure(IllegalStateException("MUST_NOT_BE_CALLED: policy must block before perform"))
        }
        val controller = PhoneActionController(store, AndroidSettingsRepository(ctx), testBackend)
        val paused = controller.readScreen(sid)
        assertEquals("RISK_DETECTED_PAUSED", paused.getString("code"))
        assertTrue(paused.getBoolean("pauseTurn"))

        store.upsertPhoneActionState(state.copy(riskPaused = false, riskReason = null))
        val limited = controller.tapNode(sid, JSONObject().apply { put("text", "设置") })
        assertEquals("ACTION_LIMIT_EXCEEDED", limited.getString("code"))
        assertTrue(limited.getBoolean("pauseTurn"))
        assertFalse(limited.getBoolean("approved"))
        Log.i("HarnessRuntime", "risk + limit state persisted across am kill")
    }
}
