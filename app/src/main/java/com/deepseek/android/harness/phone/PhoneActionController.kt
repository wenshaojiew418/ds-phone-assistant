package com.deepseek.android.harness.phone

import com.deepseek.android.harness.data.GlobalRiskEntity
import com.deepseek.android.harness.data.HarnessStore
import com.deepseek.android.harness.data.PhoneActionStateEntity
import com.deepseek.android.harness.data.SettingsRepository
import com.deepseek.android.harness.harness.ToolErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject

interface PhoneActionLifecycleListener {
    fun onPhoneToolStarted(sessionId: String)
}

/** Policy enforcement + persisted rate-limit / risk state for Accessibility actions. */
class PhoneActionController(
    private val store: HarnessStore,
    private val settings: SettingsRepository,
    private val backend: PhoneActionBackend,
    private val appLauncher: AppLauncher = NoopAppLauncher(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Injected by ViewModel so status comes from Settings + onServiceConnected binding, never a stale snapshot. */
    var accessibilityStatusProvider: (() -> AccessibilityStatus)? = null
    @Volatile var lastTargetPackage: String? = null
    var lifecycleListener: PhoneActionLifecycleListener? = null
    var toolExecutionTimeoutMs: Long = 8_000L

    fun checkAccessibility(): AccessibilityStatus =
        accessibilityStatusProvider?.invoke()
            ?: AccessibilityStatusResolver.resolve(backend.available, backend.available, false)

    /** open_app: matches by app name or package, requires approval via ToolPipeline, respects global risk lock + financial allowlist. */
    suspend fun openApp(sessionId: String, args: JSONObject): JSONObject {
        val query = args.optString("app").trim()
        if (query.isEmpty()) return ToolErrors.error("INVALID_ARGS", "app is required (application name or package)")
        riskPauseResult(sessionId)?.let { return it }
        // Launching an app only needs the launcher Intent; accessibility is required for read/click, not for opening.
        val a11yAtStart = checkAccessibility().isReady
        val s = settings.load()
        if (!s.phoneComplianceAccepted) {
            return ToolErrors.error("COMPLIANCE_NOT_ACCEPTED", "请先在设置中了解并同意手机操控风险")
        }
        val matches = AppMatcher.match(query, appLauncher.findLaunchable())
        if (matches.isEmpty()) {
            return JSONObject().apply {
                put("ok", false)
                put("code", "APP_NOT_FOUND")
                put("message", "没有找到应用「$query」；请确认已安装，或改用包名")
            }
        }
        if (matches.size > 1) {
            return JSONObject().apply {
                put("ok", false)
                put("code", "APP_MULTIPLE_CANDIDATES")
                put("message", "找到多个匹配「$query」的应用，请改用更准确的应用名或包名")
                put("candidates", JSONArray().apply {
                    matches.take(10).forEach { app ->
                        put(JSONObject().apply {
                            put("appName", app.label)
                            put("packageName", app.packageName)
                        })
                    }
                })
            }
        }
        val target = matches.first()
        lastTargetPackage = target.packageName
        if (isFinancialPackage(target.packageName) && target.packageName !in s.phoneAllowlist) {
            return JSONObject().apply {
                put("approved", false)
                put("code", "PACKAGE_NOT_ALLOWED")
                put("message", "金融类 App 需要先在设置中单独允许：${target.packageName}")
            }
        }
        consumeAction(sessionId, target.packageName, "open_app:${target.packageName}")?.let { return it }
        // Start PhoneAction FGS BEFORE launching external App so ON_STOP never cancels the driver.
        lifecycleListener?.onPhoneToolStarted(sessionId)
        val launched = appLauncher.launch(target.packageName)
        if (launched.isFailure) {
            return ToolErrors.error("APP_LAUNCH_FAILED", "打开应用失败：${launched.exceptionOrNull()?.message ?: "未知错误"}")
        }
        return JSONObject().apply {
            put("ok", true)
            put("appName", target.label)
            put("packageName", target.packageName)
            put("opened", true)
            put("accessibilityReady", checkAccessibility().isReady)
            if (!a11yAtStart || !checkAccessibility().isReady) {
                put("note", "目标 App 已打开；当前无障碍未绑定，读屏与点击暂不可用（非永久缺失，绑定后的下一轮会自动恢复工具）。请告知用户按 check_accessibility_status 指引处理。")
            }
        }
    }

    suspend fun readScreen(sessionId: String): JSONObject {
        riskPauseResult(sessionId)?.let { return it }
        if (!backend.available) return accessibilityUnavailable()
        lifecycleListener?.onPhoneToolStarted(sessionId)
        val snap = try {
            withTimeout(toolExecutionTimeoutMs) { backend.readScreen().getOrThrow() }
        } catch (e: TimeoutCancellationException) {
            return ToolErrors.error("ACCESSIBILITY_UNAVAILABLE", "无障碍读屏超时（${toolExecutionTimeoutMs / 1000} 秒），服务可能已被系统后台清理")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return ToolErrors.error("ACCESSIBILITY_UNAVAILABLE", "读屏失败（无障碍可能已断连）：${e.message ?: "unknown"}")
        }
        if (snap.packageName.isNullOrBlank() && snap.nodes.isEmpty()) {
            return ToolErrors.error("NODE_NOT_FOUND", "当前活动窗口没有可读取的界面节点，请确认目标 App 已打开并停在前台")
        }
        snap.packageName?.takeIf { it.isNotBlank() }?.let { lastTargetPackage = it }
        snap.riskMatch()?.let { return persistRisk(sessionId, it) }
        return JSONObject().apply {
            put("ok", true)
            put("packageName", snap.packageName.orEmpty())
            put("nodes", JSONArray().apply {
                snap.nodes.take(100).forEach { n ->
                    put(JSONObject().apply {
                        put("index", n.index)
                        put("text", n.text.orEmpty())
                        put("contentDesc", n.contentDesc.orEmpty())
                        put("resourceId", n.resourceId.orEmpty())
                        put("bounds", n.bounds.orEmpty())
                        put("clickable", n.clickable)
                        put("parentIndex", n.parentIndex ?: -1)
                    })
                }
            })
            put("truncated", snap.nodes.size > 100)
        }
    }

    suspend fun tapNode(sessionId: String, args: JSONObject): JSONObject {
        val target = TapTarget(
            text = args.optString("text"),
            resourceId = args.optString("resourceId"),
        )
        val boundsArg = args.optString("bounds").trim()
        if (target.text.isBlank() && target.resourceId.isBlank() && boundsArg.isBlank()) {
            return ToolErrors.error("INVALID_ARGS", "text, resourceId or bounds is required")
        }
        val (snap, screenError) = currentScreen(sessionId)
        if (screenError != null) return screenError
        if (snap == null) return ToolErrors.error("SCREEN_READ_FAILED", "empty screen snapshot")
        val pkg = snap.packageName.orEmpty()
        val policyError = checkPolicy(sessionId, pkg, nodeKey(target))
        if (policyError != null) return policyError

        if (target.text.isBlank() && target.resourceId.isBlank()) {
            val b = NodeResolver.parseBounds(boundsArg)
                ?: return ToolErrors.error("INVALID_BOUNDS", "bounds 格式须为 left,top,right,bottom")
            val cx = ((b[0] + b[2]) / 2).coerceAtLeast(0)
            val cy = ((b[1] + b[3]) / 2).coerceAtLeast(0)
            consumeAction(sessionId, pkg, "bounds:$boundsArg")?.let { return it }
            val performed = backend.perform(PhoneActionRequest.TapXY(cx, cy))
            return afterAction(sessionId, performed, JSONObject().apply {
                put("ok", true)
                put("stage", "BOUNDS_CENTER")
                put("packageName", pkg)
            })
        }
        val resolution = NodeResolver.resolve(snap.nodes, target)
        if (resolution is Resolution.NotFound) {
            return JSONObject().apply {
                put("approved", false)
                put("code", "NODE_NOT_FOUND")
                put("message", "No exact node or clickable ancestor; no click performed")
            }
        }
        val click = resolution as Resolution.Click
        val consume = consumeAction(sessionId, pkg, nodeKey(target))
        if (consume != null) return consume

        val performed = backend.perform(
            PhoneActionRequest.ClickNode(click.stage, click.nodeIndex, click.targetIndex, click.bounds),
        )
        return afterAction(sessionId, performed, JSONObject().apply {
            put("ok", true)
            put("stage", click.stage.name)
            put("packageName", pkg)
            put("targetIndex", click.targetIndex)
        })
    }

    suspend fun tapXY(sessionId: String, args: JSONObject): JSONObject {
        if (!args.has("x") || !args.has("y")) return ToolErrors.error("INVALID_ARGS", "x and y (int pixels) are required")
        val x = args.optInt("x", -1)
        val y = args.optInt("y", -1)
        if (x < 0 || y < 0 || x > 10_000 || y > 10_000) {
            return ToolErrors.error("INVALID_ARGS", "x and y must be non-negative screen pixel coordinates")
        }
        val (snap, screenError) = currentScreen(sessionId)
        if (screenError != null) return screenError
        val pkg = snap?.packageName.orEmpty()
        if (pkg.isNotBlank()) checkPolicy(sessionId, pkg, "xy:$x:$y")?.let { return it }
        consumeAction(sessionId, pkg.ifBlank { "screen" }, null)?.let { return it }
        val performed = backend.perform(PhoneActionRequest.TapXY(x, y))
        return afterAction(sessionId, performed, JSONObject().apply {
            put("ok", true)
            put("action", "TAP_XY")
            put("x", x)
            put("y", y)
            put("packageName", pkg)
        })
    }

    suspend fun swipe(sessionId: String, args: JSONObject): JSONObject {
        val required = listOf("startX", "startY", "endX", "endY")
        if (required.any { !args.has(it) }) return ToolErrors.error("INVALID_ARGS", "startX, startY, endX, endY are required")
        val sx = args.optInt("startX", -1); val sy = args.optInt("startY", -1)
        val ex = args.optInt("endX", -1); val ey = args.optInt("endY", -1)
        if (listOf(sx, sy, ex, ey).any { it < 0 || it > 10_000 }) {
            return ToolErrors.error("INVALID_ARGS", "swipe coordinates must be non-negative screen pixels")
        }
        val dur = args.optLong("durationMs", 300L).coerceIn(100L, 2_500L)
        val (snap, screenError) = currentScreen(sessionId)
        if (screenError != null) return screenError
        val pkg = snap?.packageName.orEmpty()
        if (pkg.isNotBlank()) checkPolicy(sessionId, pkg, null)?.let { return it }
        consumeAction(sessionId, pkg.ifBlank { "screen" }, null)?.let { return it }
        val performed = backend.perform(PhoneActionRequest.Swipe(sx, sy, ex, ey, dur))
        return afterAction(sessionId, performed, JSONObject().apply {
            put("ok", true)
            put("action", "SWIPE")
            put("packageName", pkg)
        })
    }

    suspend fun inputText(sessionId: String, args: JSONObject): JSONObject {
        val text = args.optString("text")
        if (text.isEmpty()) return ToolErrors.error("INVALID_ARGS", "text is required")
        val (snap, screenError) = currentScreen(sessionId)
        if (screenError != null) return screenError
        if (snap == null) return ToolErrors.error("SCREEN_READ_FAILED", "empty screen snapshot")
        val pkg = snap.packageName.orEmpty()
        checkPolicy(sessionId, pkg, null)?.let { return it }
        consumeAction(sessionId, pkg, null)?.let { return it }
        val performed = backend.perform(PhoneActionRequest.InputText(text))
        return afterAction(sessionId, performed, JSONObject().apply {
            put("ok", true)
            put("action", "INPUT_TEXT")
            put("packageName", pkg)
        })
    }

    suspend fun globalAction(sessionId: String, args: JSONObject): JSONObject {
        val action = args.optString("action").uppercase()
        if (action !in setOf("BACK", "HOME", "RECENTS")) {
            return ToolErrors.error("INVALID_ARGS", "action must be BACK, HOME or RECENTS")
        }
        val (snap, screenError) = currentScreen(sessionId)
        if (screenError != null) return screenError
        if (snap == null) return ToolErrors.error("SCREEN_READ_FAILED", "empty screen snapshot")
        val pkg = snap.packageName.orEmpty()
        checkPolicy(sessionId, pkg, null)?.let { return it }
        consumeAction(sessionId, pkg, null)?.let { return it }
        val performed = backend.perform(PhoneActionRequest.GlobalAction(action))
        return afterAction(sessionId, performed, JSONObject().apply {
            put("ok", true)
            put("action", action)
            put("packageName", pkg)
        })
    }

    /** Returns a healthy screen, or a structured error (risk pause persisted when applicable). */
    private suspend fun currentScreen(sessionId: String): Pair<ScreenSnapshot?, JSONObject?> {
        riskPauseResult(sessionId)?.let { return null to it }
        if (!backend.available) {
            return null to accessibilityUnavailable()
        }
        lifecycleListener?.onPhoneToolStarted(sessionId)
        val snap = try {
            withTimeout(toolExecutionTimeoutMs) { backend.readScreen().getOrThrow() }
        } catch (e: TimeoutCancellationException) {
            return null to ToolErrors.error("ACCESSIBILITY_UNAVAILABLE", "无障碍读屏超时（${toolExecutionTimeoutMs / 1000} 秒），服务可能已被系统后台清理")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            return null to ToolErrors.error("ACCESSIBILITY_UNAVAILABLE", "无障碍读屏失败：${e.message ?: "服务未连接"}")
        }
        if (snap.packageName.isNullOrBlank() && snap.nodes.isEmpty()) {
            return null to ToolErrors.error("NODE_NOT_FOUND", "未找到当前活动窗口节点，未执行点击或输入")
        }
        snap.riskMatch()?.let { return null to persistRisk(sessionId, it) }
        return snap to null
    }

    private fun accessibilityDisabled(): JSONObject =
        ToolErrors.error("ACCESSIBILITY_DISABLED", "无障碍不可用（${checkAccessibility().shortLabel}），请先调用 check_accessibility_status 获取准确处理步骤")

    private fun accessibilityUnavailable(): JSONObject =
        ToolErrors.error("ACCESSIBILITY_UNAVAILABLE", "无障碍未绑定或已断连（${checkAccessibility().shortLabel}），未执行屏幕读取；请调用 check_accessibility_status 并按下一步处理")

    private suspend fun pausedResult(sessionId: String, reasonOverride: String? = null): JSONObject {
        val reason = reasonOverride
            ?: store.getPhoneActionState(sessionId)?.riskReason
            ?: store.getGlobalRisk()?.riskReason
        return JSONObject().apply {
            put("approved", false)
            put("code", "RISK_DETECTED_PAUSED")
            put("pauseTurn", true)
            put("reason", reason ?: "PhoneAction paused")
        }
    }

    private suspend fun riskPauseResult(sessionId: String): JSONObject? {
        // Global lock wins across every session; opening a new conversation cannot clear it.
        val global = store.getGlobalRisk()
        if (global?.riskPaused == true) return pausedResult(sessionId, global.riskReason)
        val state = store.getPhoneActionState(sessionId) ?: return null
        return if (state.riskPaused) pausedResult(sessionId, state.riskReason) else null
    }

    private suspend fun persistRisk(sessionId: String, phrase: String): JSONObject {
        val ts = now()
        val reason = "命中风控文本：$phrase"
        val base = store.getPhoneActionState(sessionId)
            ?: PhoneActionStateEntity(sessionId, 0, false, null, ts)
        store.upsertPhoneActionState(base.copy(riskPaused = true, riskReason = reason, updatedAt = ts))
        store.upsertGlobalRisk(GlobalRiskEntity(id = 1, riskPaused = true, riskReason = reason, updatedAt = ts))
        return JSONObject().apply {
            put("approved", false)
            put("code", "RISK_DETECTED_PAUSED")
            put("pauseTurn", true)
            put("reason", reason)
        }
    }

    private suspend fun checkPolicy(sessionId: String, pkg: String, nodeKey: String?): JSONObject? {
        val s = settings.load()
        if (!s.phoneComplianceAccepted) {
            return ToolErrors.error("COMPLIANCE_NOT_ACCEPTED", "Accept PhoneAction compliance notice in Settings first")
        }
        if (pkg.isBlank()) return ToolErrors.error("NO_FOREGROUND_PACKAGE", "Cannot identify foreground package")
        if (isFinancialPackage(pkg) && pkg !in s.phoneAllowlist) {
            return JSONObject().apply {
                put("approved", false)
                put("code", "PACKAGE_NOT_ALLOWED")
                put("message", "Financial package requires explicit allowlist entry: $pkg")
            }
        }
        val state = store.getPhoneActionState(sessionId)
        if ((state?.actionCount ?: 0) >= PHONE_ACTION_LIMIT) {
            return JSONObject().apply {
                put("approved", false)
                put("code", "ACTION_LIMIT_EXCEEDED")
                put("pauseTurn", true)
                put("message", "Session accessibility action limit ($PHONE_ACTION_LIMIT) reached")
            }
        }
        val ts = now()
        store.getCooldown(sessionId, "pkg:$pkg")?.let { last ->
            if (ts - last < PACKAGE_COOLDOWN_MS) {
                return ToolErrors.error("RATE_LIMITED", "Same-package interval must be >= ${PACKAGE_COOLDOWN_MS}ms")
            }
        }
        if (nodeKey != null) {
            store.getCooldown(sessionId, "node:$pkg|$nodeKey")?.let { last ->
                if (ts - last < DUPLICATE_TAP_WINDOW_MS) {
                    return ToolErrors.error("DUPLICATE_TAP_BLOCKED", "Same control cannot be tapped within 10s")
                }
            }
        }
        return null
    }

    /** Persist count before perform so a process death cannot waive the budget. */
    private suspend fun consumeAction(sessionId: String, pkg: String, nodeKey: String?): JSONObject? {
        val ts = now()
        val base = store.getPhoneActionState(sessionId)
            ?: PhoneActionStateEntity(sessionId, 0, false, null, ts)
        if (base.actionCount >= PHONE_ACTION_LIMIT) {
            return JSONObject().apply {
                put("approved", false)
                put("code", "ACTION_LIMIT_EXCEEDED")
                put("pauseTurn", true)
            }
        }
        store.upsertPhoneActionState(base.copy(actionCount = base.actionCount + 1, updatedAt = ts))
        store.upsertCooldown(sessionId, "pkg:$pkg", ts)
        if (nodeKey != null) store.upsertCooldown(sessionId, "node:$pkg|$nodeKey", ts)
        return null
    }

    private suspend fun afterAction(
        sessionId: String,
        performed: Result<String>,
        success: JSONObject,
    ): JSONObject {
        val outcome = performed.getOrElse { return ToolErrors.error("PHONE_ACTION_FAILED", it.message ?: "action failed") }
        success.put("detail", outcome)
        val snap = backend.readScreen().getOrNull()
        val phrase = snap?.riskMatch()
        if (phrase != null) {
            val risk = persistRisk(sessionId, phrase)
            success.put("pauseTurn", true)
            success.put("riskCode", risk.getString("code"))
        }
        return success
    }

    private fun nodeKey(target: TapTarget): String = target.resourceId.ifBlank { target.text }
}
