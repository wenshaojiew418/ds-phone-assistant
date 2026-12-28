package com.deepseek.android.harness.phone

import org.json.JSONObject

/** Presentation mode for a pending PhoneAction approval. */
enum class ApprovalPresentation {
    NONE,
    IN_APP_CARD,
    OVERLAY_CARD,
    NOTIFICATION_FALLBACK,
}

data class PendingPhoneApproval(
    val toolCallId: String,
    val toolName: String,
    val targetLabel: String,
    val summary: String,
    val packageName: String? = null,
)

data class PhoneRuntimeSnapshot(
    val taskActive: Boolean = false,
    val sessionId: String? = null,
    val foregroundServiceRunning: Boolean = false,
    val approvalPresentation: ApprovalPresentation = ApprovalPresentation.NONE,
    /** Non-null for both OVERLAY_CARD and NOTIFICATION_FALLBACK presentations. */
    val activeApproval: PendingPhoneApproval? = null,
    /** Shown when overlay permission is missing (explicit degradation notice). */
    val fallbackNotice: String? = null,
    val returnToAppRequested: Boolean = false,
)

/**
 * Pure state machine for cross-App PhoneAction runtime. Testable on JVM without Android.
 * Invariants:
 * - FGS runs iff a phone task is active AND turn is RUNNING or AWAITING_APPROVAL.
 * - App going background never pauses a turn protected by an active phone-task FGS.
 * - Overlay card preferred when SYSTEM_ALERT_WINDOW granted; otherwise explicit fallback.
 * - Reject / stop / risk pause / turn end always stop FGS and hide overlay.
 */
class PhoneRuntimeStateMachine {
    private var state = PhoneRuntimeSnapshot()
    private var appInForeground: Boolean = true
    private var overlayGranted: Boolean = false
    private var lastSessionStatus: String = "IDLE"
    private var lastPendingPhoneApproval: PendingPhoneApproval? = null

    val current: PhoneRuntimeSnapshot get() = state

    private fun recompute(): PhoneRuntimeSnapshot {
        val pending = lastPendingPhoneApproval
        val keepFgs = state.taskActive &&
            (lastSessionStatus == "RUNNING" || lastSessionStatus == "AWAITING_APPROVAL")
        val presentation: ApprovalPresentation
        val notice: String?
        val activeOverlay: PendingPhoneApproval?
        when {
            pending == null || !state.taskActive || lastSessionStatus != "AWAITING_APPROVAL" -> {
                presentation = ApprovalPresentation.NONE
                notice = null
                activeOverlay = null
            }
            overlayGranted -> {
                presentation = ApprovalPresentation.OVERLAY_CARD
                notice = null
                activeOverlay = pending
            }
            !appInForeground -> {
                presentation = ApprovalPresentation.NOTIFICATION_FALLBACK
                notice = "未开启悬浮窗权限，已改用通知审批；点通知正文也可回应用内处理。可在「设置 → 无障碍」开启悬浮窗审批条。"
                activeOverlay = pending
            }
            else -> {
                presentation = ApprovalPresentation.IN_APP_CARD
                notice = "未开启悬浮窗权限，当前在应用内审批；开启后可在目标 App 上直接确认。"
                activeOverlay = null
            }
        }
        state = state.copy(
            foregroundServiceRunning = keepFgs,
            approvalPresentation = presentation,
            activeApproval = activeOverlay,
            fallbackNotice = notice,
        )
        return state
    }

    fun onPhoneToolStarted(sessionId: String): PhoneRuntimeSnapshot {
        lastPendingPhoneApproval = null
        state = state.copy(taskActive = true, sessionId = sessionId, returnToAppRequested = false)
        if (lastSessionStatus in setOf("DONE", "ERROR", "IDLE", "PAUSED")) {
            lastSessionStatus = "RUNNING"
        }
        return recompute()
    }

    fun onTurnStatus(
        sessionId: String,
        status: String,
        pendingPhoneApproval: PendingPhoneApproval?,
        riskPaused: Boolean,
        phoneTaskHint: Boolean,
    ): PhoneRuntimeSnapshot {
        lastSessionStatus = status
        lastPendingPhoneApproval = pendingPhoneApproval
        val active = when {
            riskPaused -> false
            status in setOf("DONE", "ERROR", "IDLE", "PAUSED") -> false
            status == "AWAITING_APPROVAL" -> state.taskActive || pendingPhoneApproval != null
            else -> state.taskActive || phoneTaskHint
        }
        state = state.copy(
            taskActive = active,
            sessionId = sessionId,
            returnToAppRequested = false,
        )
        return recompute()
    }

    fun onAppForegroundChanged(inForeground: Boolean): PhoneRuntimeSnapshot {
        appInForeground = inForeground
        return recompute()
    }

    fun onOverlayPermissionChanged(granted: Boolean): PhoneRuntimeSnapshot {
        overlayGranted = granted
        return recompute()
    }

    fun onPhoneActionRejected(): PhoneRuntimeSnapshot = stopAll(returnToApp = true)

    fun onUserStop(): PhoneRuntimeSnapshot = stopAll(returnToApp = true)

    fun onTaskEnded(returnToApp: Boolean = false): PhoneRuntimeSnapshot = stopAll(returnToApp = returnToApp)

    private fun stopAll(returnToApp: Boolean): PhoneRuntimeSnapshot {
        lastSessionStatus = "DONE"
        lastPendingPhoneApproval = null
        state = state.copy(
            taskActive = false,
            foregroundServiceRunning = false,
            approvalPresentation = ApprovalPresentation.NONE,
            activeApproval = null,
            fallbackNotice = null,
            returnToAppRequested = returnToApp,
        )
        return state
    }

    fun consumeReturnToAppRequest() {
        if (state.returnToAppRequested) {
            state = state.copy(returnToAppRequested = false)
        }
    }

    /** Background lifecycle decision: false = keep running thanks to PhoneAction FGS. */
    fun shouldPauseOnAppBackground(hasRunningTurn: Boolean): Boolean =
        hasRunningTurn && !(state.taskActive && state.foregroundServiceRunning)
}

/** Pure interface for side effects of PhoneActionRuntimeCoordinator — fakeable in JVM unit tests. */
interface PhoneRuntimePlatform {
    fun canDrawOverlays(): Boolean
    fun startForegroundService()
    fun stopForegroundService()
    fun showOverlayApproval(request: PendingPhoneApproval)
    fun hideOverlayApproval()
    fun showApprovalNotification(request: PendingPhoneApproval, notice: String)
    fun cancelApprovalNotifications()
    fun bringAppToFront()
}

/** Callbacks from FGS notification / overlay buttons into ViewModel. */
interface PhoneRuntimeActionHandler {
    fun onApproveRequested(toolCallId: String)
    fun onRejectRequested(toolCallId: String)
    fun onStopRequested()
}

object PhoneRuntimeRegistry {
    @Volatile
    var handler: PhoneRuntimeActionHandler? = null
}

class PhoneRuntimeCoordinator(private val platform: PhoneRuntimePlatform) {
    val machine = PhoneRuntimeStateMachine()
    var onTaskStateChanged: ((PhoneRuntimeSnapshot) -> Unit)? = null
    private var lastRenderedOverlayId: String? = null
    private var lastRenderedNotificationId: String? = null
    private var fgsRequested = false

    val snapshot: PhoneRuntimeSnapshot get() = machine.current
    @Volatile var lastTargetPackage: String? = null

    init {
        machine.onOverlayPermissionChanged(platform.canDrawOverlays())
    }

    private fun apply(next: PhoneRuntimeSnapshot) {
        if (next.foregroundServiceRunning && !fgsRequested) {
            fgsRequested = true
            platform.startForegroundService()
        } else if (!next.foregroundServiceRunning && fgsRequested) {
            fgsRequested = false
            platform.stopForegroundService()
        }

        if (next.approvalPresentation == ApprovalPresentation.OVERLAY_CARD && next.activeApproval != null) {
            if (lastRenderedOverlayId != next.activeApproval.toolCallId) {
                platform.showOverlayApproval(next.activeApproval)
                lastRenderedOverlayId = next.activeApproval.toolCallId
            }
        } else if (lastRenderedOverlayId != null) {
            platform.hideOverlayApproval()
            lastRenderedOverlayId = null
        }

        if (next.approvalPresentation == ApprovalPresentation.NOTIFICATION_FALLBACK && next.activeApproval != null) {
            if (lastRenderedNotificationId != next.activeApproval.toolCallId) {
                platform.showApprovalNotification(next.activeApproval, next.fallbackNotice.orEmpty())
                lastRenderedNotificationId = next.activeApproval.toolCallId
            }
        } else if (lastRenderedNotificationId != null) {
            platform.cancelApprovalNotifications()
            lastRenderedNotificationId = null
        }

        if (next.approvalPresentation != ApprovalPresentation.OVERLAY_CARD) {
            // Overlay already handled; notifications cleaned above.
        }
        if (next.returnToAppRequested) {
            platform.bringAppToFront()
            machine.consumeReturnToAppRequest()
        }
        onTaskStateChanged?.invoke(next)
    }

    fun onPhoneToolStarted(sessionId: String) {
        apply(machine.onPhoneToolStarted(sessionId))
    }

    fun onTurnStatus(
        sessionId: String,
        status: String,
        pendingPhoneApproval: PendingPhoneApproval?,
        riskPaused: Boolean,
        phoneTaskHint: Boolean,
    ) {
        apply(machine.onTurnStatus(sessionId, status, pendingPhoneApproval, riskPaused, phoneTaskHint))
    }

    fun onAppForegroundChanged(inForeground: Boolean) {
        apply(machine.onAppForegroundChanged(inForeground))
    }

    fun onOverlayPermissionChanged(platformGranted: Boolean) {
        apply(machine.onOverlayPermissionChanged(platformGranted))
    }

    fun onPhoneActionRejected() {
        apply(machine.onPhoneActionRejected())
    }

    fun onUserStop() {
        apply(machine.onUserStop())
    }

    fun onTaskEnded(returnToApp: Boolean = false) {
        apply(machine.onTaskEnded(returnToApp))
    }

    /** True when FGS is keeping a phone task alive in background (do not pause on ON_STOP). */
    fun shouldKeepRunningInBackground(hasRunningTurn: Boolean): Boolean =
        !machine.shouldPauseOnAppBackground(hasRunningTurn)

    object Summary {
        fun format(toolName: String, argsJson: String, fallbackPackage: String? = null): Triple<String, String, String?> {
            val args = runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
            val pkg = args.optString("packageName").takeIf { it.isNotBlank() }
            val appArg = args.optString("app").takeIf { it.isNotBlank() }
            val target = when (toolName) {
                "shizuku_shell" -> "Android 系统 Shell"
                else -> pkg ?: appArg ?: fallbackPackage ?: "当前前台应用"
            }
            val action = when (toolName) {
                "shizuku_shell" -> "执行命令：${args.optString("command").take(28)}"
                "tap_xy" -> "点击坐标 (${args.optInt("x")}, ${args.optInt("y")})"
                "swipe" -> "滑动屏幕"
                "open_app" -> "打开应用「${appArg ?: target}」"
                "read_screen" -> "读取当前屏幕内容（目标：${pkg ?: "活动窗口"}）"
                "tap_node" -> {
                    val node = args.optString("text").ifBlank { args.optString("resourceId").substringAfterLast('/') }
                    "点击「${node.ifBlank { "目标控件" }}」"
                }
                "input_text" -> "输入文字「${args.optString("text").take(20)}」"
                "global_action" -> when (args.optString("action").uppercase()) {
                    "BACK" -> "执行系统「返回」"
                    "HOME" -> "执行「回到桌面」"
                    "RECENTS" -> "执行「打开最近任务」"
                    else -> "执行系统操作"
                }
                else -> toolName
            }
            return Triple(target, action, pkg)
        }
    }
}
