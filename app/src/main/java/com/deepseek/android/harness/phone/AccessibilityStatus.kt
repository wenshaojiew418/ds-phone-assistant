package com.deepseek.android.harness.phone

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Truthful four-state Accessibility model for Android 13+/OriginOS:
 * enabled in Settings alone is NEVER enough — the AccessibilityService instance must
 * also have completed onServiceConnected() in this process.
 */
enum class AccessibilityStateCode {
    NOT_ENABLED,
    RESTRICTED_SETTINGS,
    ENABLED_NOT_BOUND,
    BOUND,
}

data class AccessibilityStatus(
    val code: AccessibilityStateCode,
    val enabledInSettings: Boolean,
    val serviceBound: Boolean,
    val restrictedSettingsBlocked: Boolean,
) {
    /** Overall readiness required before claiming phone control works. */
    val isReady: Boolean get() = code == AccessibilityStateCode.BOUND && enabledInSettings && serviceBound

    val shortLabel: String
        get() = when (code) {
            AccessibilityStateCode.NOT_ENABLED -> "未开启"
            AccessibilityStateCode.RESTRICTED_SETTINGS -> "受限设置未允许"
            AccessibilityStateCode.ENABLED_NOT_BOUND -> "已启用但未绑定"
            AccessibilityStateCode.BOUND -> "已绑定"
        }

    val label: String
        get() = "无障碍：$shortLabel"

    val detail: String
        get() = when (code) {
            AccessibilityStateCode.NOT_ENABLED ->
                "系统开关未开启。请在无障碍设置中开启「DS 手机助手」；若开关灰色不可点，先按下方「受限设置」说明处理。"
            AccessibilityStateCode.RESTRICTED_SETTINGS ->
                "系统限制了这类安装方式的无障碍权限。请打开「应用信息 → 右上角菜单（⋮）→ 允许受限设置」，然后再去开启无障碍。"
            AccessibilityStateCode.ENABLED_NOT_BOUND ->
                "系统开关虽然开着，但操控服务当前没有连上（可能被后台清理或刚重启过）。请把本 App 加入后台白名单，并到无障碍页关闭再重新打开一次。"
            AccessibilityStateCode.BOUND ->
                "系统开关已开启，操控服务也已成功连接，现在可以读取屏幕并帮你点击。"
        }

    /** Exact next step hint for both UI and the model tool. */
    val nextStep: String
        get() = when (code) {
            AccessibilityStateCode.NOT_ENABLED -> "OPEN_ACCESSIBILITY_SETTINGS"
            AccessibilityStateCode.RESTRICTED_SETTINGS -> "OPEN_APP_INFO_ALLOW_RESTRICTED_SETTINGS_THEN_ACCESSIBILITY"
            AccessibilityStateCode.ENABLED_NOT_BOUND -> "TOGGLE_ACCESSIBILITY_OFF_ON_AND_CHECK_ORIGINOS_BACKGROUND_WHITELIST"
            AccessibilityStateCode.BOUND -> "READY_TO_OPERATE"
        }
}

object AccessibilityStatusResolver {
    fun resolve(
        enabledInSettings: Boolean,
        serviceBound: Boolean,
        restrictedSettingsBlocked: Boolean,
    ): AccessibilityStatus {
        val code = when {
            enabledInSettings && serviceBound -> AccessibilityStateCode.BOUND
            restrictedSettingsBlocked && !serviceBound -> AccessibilityStateCode.RESTRICTED_SETTINGS
            enabledInSettings && !serviceBound -> AccessibilityStateCode.ENABLED_NOT_BOUND
            else -> AccessibilityStateCode.NOT_ENABLED
        }
        return AccessibilityStatus(
            code = code,
            enabledInSettings = enabledInSettings,
            serviceBound = serviceBound,
            restrictedSettingsBlocked = restrictedSettingsBlocked,
        )
    }
}

/** Process-local bridge set by HarnessAccessibilityService onServiceConnected / onUnbind / onDestroy. */
object AccessibilityRuntime {
    @Volatile
    var connectedService: Any? = null
        private set

    private val _boundGeneration = MutableStateFlow(0)
    val boundGeneration: StateFlow<Int> = _boundGeneration

    val isBound: Boolean get() = connectedService != null

    fun onServiceConnected(service: Any) {
        connectedService = service
        _boundGeneration.value = _boundGeneration.value + 1
    }

    fun onServiceDisconnected(service: Any) {
        if (connectedService === service) {
            connectedService = null
            _boundGeneration.value = _boundGeneration.value + 1
        }
    }
}
