package com.deepseek.android.harness.ui

/** Pure back-stack decision shared by Compose BackHandler and unit tests (TASK 30). */
enum class BackAction {
    CLOSE_DRAWER,
    CLOSE_DIALOG_OR_SHEET,
    POP_SETTINGS_SUBPAGE,
    CLOSE_SETTINGS,
    MINIMIZE_TO_DESKTOP,
    PROMPT_BACKGROUND_OR_CANCEL,
}

fun resolveBackAction(
    routeIsSettings: Boolean,
    settingsSubPageOpen: Boolean,
    drawerOpen: Boolean,
    dialogOrSheetOpen: Boolean,
    turnRunning: Boolean,
    pendingApprovalCount: Int,
): BackAction {
    if (dialogOrSheetOpen) return BackAction.CLOSE_DIALOG_OR_SHEET
    if (routeIsSettings && settingsSubPageOpen) return BackAction.POP_SETTINGS_SUBPAGE
    if (routeIsSettings) return BackAction.CLOSE_SETTINGS
    if (drawerOpen) return BackAction.CLOSE_DRAWER
    return if (turnRunning || pendingApprovalCount > 0) BackAction.PROMPT_BACKGROUND_OR_CANCEL
    else BackAction.MINIMIZE_TO_DESKTOP
}

/** Parent subpage id used by SettingsRoute BackHandler (strings match SettingsPage enum names). */
fun settingsParentPage(pageName: String): String = when (pageName) {
    // TASK 32: 高级连接 is an independent top-level settings group, so its parent is Settings Home.
    else -> "Home"
}
