package com.deepseek.android.harness.phone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.deepseek.android.harness.phone.NodeResolver.parseBounds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.ArrayDeque

/** sideloadOnly: real AccessibilityService backend. Never used in play variant. */
class HarnessAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var active: HarnessAccessibilityService? = null
    }

    private var cachedNodes: Map<Int, AccessibilityNodeInfo> = emptyMap()

    override fun onServiceConnected() {
        super.onServiceConnected()
        android.util.Log.i("A11ySvc", "onServiceConnected hash=${System.identityHashCode(this)}")
        active = this
        AccessibilityRuntime.onServiceConnected(this)
    }

    override fun onRebind(intent: Intent?) {
        super.onRebind(intent)
        android.util.Log.i("A11ySvc", "onRebind hash=${System.identityHashCode(this)}")
        active = this
        AccessibilityRuntime.onServiceConnected(this)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        android.util.Log.i("A11ySvc", "onUnbind hash=${System.identityHashCode(this)}")
        clearBinding()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        android.util.Log.i("A11ySvc", "onDestroy hash=${System.identityHashCode(this)}")
        clearBinding()
        super.onDestroy()
    }

    private fun clearBinding() {
        android.util.Log.i("A11ySvc", "clearBinding hash=${System.identityHashCode(this)} isCurrent=${active === this}")
        if (active === this) active = null
        AccessibilityRuntime.onServiceDisconnected(this)
        cachedNodes.values.forEach { runCatching { it.recycle() } }
        cachedNodes = emptyMap()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    private fun activeRoot(): AccessibilityNodeInfo? {
        val direct = runCatching { rootInActiveWindow }.getOrNull()
        if (direct != null) return direct
        // Fallback to current active/interactive windows when active window is transiently null.
        val ws = runCatching { windows }.getOrNull().orEmpty()
        val preferred = ws.firstOrNull { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            ?: ws.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            ?: ws.firstOrNull { it.isActive }
            ?: ws.firstOrNull()
        return preferred?.let { runCatching { it.root }.getOrNull() }
    }

    fun snapshot(): ScreenSnapshot {
        val root = activeRoot() ?: return ScreenSnapshot(null, emptyList())
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int?>>()
        val nodes = mutableListOf<ScreenNode>()
        val live = mutableMapOf<Int, AccessibilityNodeInfo>()
        queue += root to null
        while (queue.isNotEmpty() && nodes.size < 300) {
            val (node, parentIndex) = queue.removeFirst()
            val idx = nodes.size
            val rect = Rect()
            val valid = runCatching {
                node.getBoundsInScreen(rect)
                val text = node.text?.toString()
                val desc = node.contentDescription?.toString()
                val resId = node.viewIdResourceName
                val cls = node.className?.toString()
                val clickable = node.isClickable
                nodes += ScreenNode(
                    index = idx,
                    text = text,
                    contentDesc = desc,
                    resourceId = resId,
                    className = cls,
                    bounds = "${rect.left},${rect.top},${rect.right},${rect.bottom}",
                    clickable = clickable,
                    parentIndex = parentIndex,
                )
                live[idx] = node
                true
            }.getOrDefault(false)
            if (valid) {
                val childCount = runCatching { node.childCount }.getOrDefault(0)
                for (i in 0 until childCount) {
                    runCatching { node.getChild(i) }.getOrNull()?.let { queue += it to idx }
                }
            }
        }
        val pkg = runCatching { root.packageName?.toString() }.getOrNull()
            ?: nodes.firstNotNullOfOrNull { it.resourceId?.substringBefore(':') }
        cachedNodes.values.forEach { runCatching { it.recycle() } }
        cachedNodes = live
        return ScreenSnapshot(pkg, nodes)
    }

    suspend fun perform(request: PhoneActionRequest): Result<String> = withContext(Dispatchers.Main) {
        runCatching {
            when (request) {
                is PhoneActionRequest.ClickNode -> click(request)
                is PhoneActionRequest.InputText -> input(request.text)
                is PhoneActionRequest.GlobalAction -> global(request.action)
                is PhoneActionRequest.TapXY -> {
                    val path = Path().apply { moveTo(request.x.toFloat(), request.y.toFloat()) }
                    val desc = GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build()
                    runGesture(desc, "TAP_XY:${request.x},${request.y}")
                }
                is PhoneActionRequest.Swipe -> {
                    val path = Path().apply {
                        moveTo(request.startX.toFloat(), request.startY.toFloat())
                        lineTo(request.endX.toFloat(), request.endY.toFloat())
                    }
                    val dur = request.durationMs.coerceIn(100L, 3_000L)
                    val desc = GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(path, 0, dur)).build()
                    runGesture(desc, "SWIPE:${request.startX},${request.startY}->${request.endX},${request.endY}")
                }
            }
        }
    }

    private suspend fun runGesture(desc: GestureDescription, okLabel: String): String = withTimeout(5_000L) {
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val cb = object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resumeWith(Result.success(okLabel))
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resumeWith(Result.failure(IllegalStateException("GESTURE_CANCELLED_BY_SYSTEM")))
                }
            }
            if (!dispatchGesture(desc, cb, Handler(Looper.getMainLooper()))) {
                if (cont.isActive) cont.resumeWith(Result.failure(IllegalStateException("GESTURE_DISPATCH_FAILED")))
            }
        }
    }

    private fun click(request: PhoneActionRequest.ClickNode): String {
        val node = cachedNodes[request.nodeIndex]
        if (request.stage != ClickStage.COORDINATE_GESTURE && node != null) {
            if (runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                return "CLICK:${request.stage.name}"
            }
        }
        val b = parseBounds(request.bounds.orEmpty())
            ?: throw IllegalStateException("CLICK_FAILED: node unavailable and no bounds")
        val cx = ((b[0] + b[2]) / 2).toFloat()
        val cy = ((b[1] + b[3]) / 2).toFloat()
        val path = Path().apply { moveTo(cx, cy) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50)
        val desc = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(desc, object : GestureResultCallback() {}, Handler(Looper.getMainLooper()))
        if (!dispatched) throw IllegalStateException("GESTURE_DISPATCH_FAILED")
        return "CLICK:COORDINATE_GESTURE"
    }

    private fun input(text: String): String {
        val focus = activeRoot()?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: throw IllegalStateException("NO_FOCUSED_INPUT")
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        if (!focus.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            throw IllegalStateException("SET_TEXT_UNSUPPORTED")
        }
        return "INPUT_TEXT"
    }

    private fun global(action: String): String {
        val code = when (action) {
            "BACK" -> GLOBAL_ACTION_BACK
            "HOME" -> GLOBAL_ACTION_HOME
            "RECENTS" -> GLOBAL_ACTION_RECENTS
            else -> throw IllegalArgumentException("UNSUPPORTED_GLOBAL_ACTION:$action")
        }
        if (!performGlobalAction(code)) throw IllegalStateException("GLOBAL_ACTION_FAILED")
        return "GLOBAL:$action"
    }
}

class AccessibilityPhoneBackend : PhoneActionBackend {
    override val id = "accessibility"
    override val available: Boolean get() = HarnessAccessibilityService.active != null && AccessibilityRuntime.isBound
    override suspend fun readScreen(): Result<ScreenSnapshot> =
        withContext(Dispatchers.Main) {
            val service = HarnessAccessibilityService.active
                ?: return@withContext Result.failure(IllegalStateException("ACCESSIBILITY_UNAVAILABLE: service instance not bound"))
            try {
                Result.success(withTimeout(6_000L) { service.snapshot() })
            } catch (e: TimeoutCancellationException) {
                Result.failure(IllegalStateException("ACCESSIBILITY_UNAVAILABLE: read screen timed out"))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    override suspend fun perform(request: PhoneActionRequest): Result<String> =
        HarnessAccessibilityService.active?.perform(request)
            ?: Result.failure(IllegalStateException("ACCESSIBILITY_UNAVAILABLE: service instance not bound"))
}
