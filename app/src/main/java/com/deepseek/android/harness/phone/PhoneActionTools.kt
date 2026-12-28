package com.deepseek.android.harness.phone

import com.deepseek.android.harness.harness.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

const val PHONE_RISK_NOTICE =
    "此操作可能触发目标 App 风控；未经目标 App 授权的自动化可能违反服务条款并导致账号风险，用户须自担风险。"

private fun obj(vararg fields: Pair<String, Any>): JSONObject = JSONObject().apply {
    fields.forEach { (k, v) -> put(k, v) }
}

fun buildPhoneActionTools(controller: PhoneActionController): List<ToolDefinition> {
    fun guarded(
        name: String,
        description: String,
        parameters: JSONObject,
        requiresApproval: Boolean = true,
        execute: suspend (JSONObject, String, String) -> JSONObject,
    ) = ToolDefinition(
        name = name,
        description = description,
        parameters = parameters,
        requiresApproval = requiresApproval,
        execute = execute,
        source = "PHONE_ACTION",
        targetLabel = "PHONE_ACTION（第三方 App 操控）",
        approvalSummary = PHONE_RISK_NOTICE,
    )

    val openApp = guarded(
        "open_app",
        "Open an installed app by app name or package name (works even before Accessibility is bound). " +
            "Call this whenever the user asks to open or use an app; do not pre-refuse — the user approval card decides. Requires explicit approval.",
        obj(
            "type" to "object",
            "properties" to obj(
                "app" to obj("type" to "string", "description" to "Application name (e.g. 手机管家) or package name"),
            ),
            "required" to JSONArray().put("app"),
        ),
    ) { args, _, sessionId -> controller.openApp(sessionId, args) }

    val readScreen = guarded(
        "read_screen",
        "Read-only: read current active window package name and nodes (text, content-desc, resource-id, bounds, clickable). " +
            "Low-risk read-only primitive (ToolTrace recorded, runs without card); only exposed when Accessibility is bound onServiceConnected.",
        obj("type" to "object"),
        requiresApproval = false,
    ) { _, _, sessionId -> controller.readScreen(sessionId) }

    val tapNode = guarded(
        "tap_node",
        "Tap a node matched by text/content-desc or resourceId (with ancestor fallback), OR tap center of given bounds (left,top,right,bottom). Medium-risk approval card.",
        obj(
            "type" to "object",
            "properties" to obj(
                "text" to obj("type" to "string", "description" to "Exact visible text or content-description"),
                "resourceId" to obj("type" to "string", "description" to "Exact view resource-id"),
                "bounds" to obj("type" to "string", "description" to "Optional bounds 'left,top,right,bottom' from read_screen used when text/resourceId are omitted"),
                "packageName" to obj("type" to "string", "description" to "Foreground app package from read_screen, display only"),
            ),
        ),
    ) { args, _, sessionId -> controller.tapNode(sessionId, args) }

    val inputText = guarded(
        "input_text",
        "Type text into the focused control. Requires explicit approval.",
        obj(
            "type" to "object",
            "properties" to obj(
                "text" to obj("type" to "string"),
                "packageName" to obj("type" to "string", "description" to "Foreground app package from read_screen, display only"),
            ),
            "required" to JSONArray().put("text"),
        ),
    ) { args, _, sessionId -> controller.inputText(sessionId, args) }

    val tapXy = guarded(
        "tap_xy",
        "Tap screen pixel coordinates directly (x, y) when node text/id is unavailable or imprecise. Medium-risk approval card.",
        obj(
            "type" to "object",
            "properties" to obj(
                "x" to obj("type" to "integer", "description" to "Screen x pixel coordinate"),
                "y" to obj("type" to "integer", "description" to "Screen y pixel coordinate"),
                "packageName" to obj("type" to "string", "description" to "Foreground app package from read_screen"),
            ),
            "required" to JSONArray().put("x").put("y"),
        ),
    ) { args, _, sessionId -> controller.tapXY(sessionId, args) }

    val swipe = guarded(
        "swipe",
        "Swipe on screen from (startX,startY) to (endX,endY) with optional durationMs (100..2500). Medium-risk approval card.",
        obj(
            "type" to "object",
            "properties" to obj(
                "startX" to obj("type" to "integer"),
                "startY" to obj("type" to "integer"),
                "endX" to obj("type" to "integer"),
                "endY" to obj("type" to "integer"),
                "durationMs" to obj("type" to "integer", "description" to "Optional swipe duration ms, default 300"),
            ),
            "required" to JSONArray().put("startX").put("startY").put("endX").put("endY"),
        ),
    ) { args, _, sessionId -> controller.swipe(sessionId, args) }

    val globalAction = guarded(
        "global_action",
        "Trigger system BACK, HOME or RECENTS. Requires explicit approval.",
        obj(
            "type" to "object",
            "properties" to obj(
                "action" to obj("type" to "string", "enum" to JSONArray().put("BACK").put("HOME").put("RECENTS")),
                "packageName" to obj("type" to "string", "description" to "Foreground app package from read_screen, display only"),
            ),
            "required" to JSONArray().put("action"),
        ),
    ) { args, _, sessionId -> controller.globalAction(sessionId, args) }

    val checkAccessibility = ToolDefinition(
        name = "check_accessibility_status",
        description = "Read-only precise check of Accessibility state (enabled in Settings AND AccessibilityService instance bound), " +
            "plus restricted-settings and next-step guidance. Always call this before asking the user to re-toggle Accessibility; no approval needed.",
        parameters = obj("type" to "object"),
        requiresApproval = false,
        execute = { _, _, _ ->
            val status = controller.checkAccessibility()
            JSONObject().apply {
                put("ok", true)
                put("state", status.code.name)
                put("label", status.label)
                put("isReady", status.isReady)
                put("enabledInSettings", status.enabledInSettings)
                put("serviceBound", status.serviceBound)
                put("restrictedSettingsBlocked", status.restrictedSettingsBlocked)
                put("detail", status.detail)
                put("nextStep", status.nextStep)
            }
        },
        source = "LOCAL",
        targetLabel = "检测无障碍连接状态",
        approvalSummary = "只读检测，不修改任何设置",
    )

    return listOf(checkAccessibility, openApp, readScreen, tapNode, tapXy, swipe, inputText, globalAction)
}
