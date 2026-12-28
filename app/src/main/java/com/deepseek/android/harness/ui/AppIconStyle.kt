package com.deepseek.android.harness.ui

/**
 * Legacy style label constants retained for preference & pure-logic test compatibility.
 * TASK 32 uses one canonical adaptive launcher icon; no activity-alias is declared in Manifest and
 * [apply] never toggles components, so duplicate/phantom launcher icons cannot appear.
 */
object AppIconStyle {
    const val CLASSIC = "classic"
    const val NIGHT = "night"
    const val LIGHT = "light"
    const val MINIMAL = "minimal"

    val STYLES = listOf(CLASSIC, NIGHT, LIGHT, MINIMAL)

    fun normalize(style: String): String = style.takeIf { it in STYLES } ?: CLASSIC

    fun label(style: String): String = when (normalize(style)) {
        NIGHT -> "暗夜蓝"
        LIGHT -> "浅蓝气泡"
        MINIMAL -> "极简白标"
        else -> "经典蓝"
    }

    fun aliasFor(style: String): String = when (normalize(style)) {
        NIGHT -> ".ui.LauncherNight"
        LIGHT -> ".ui.LauncherLight"
        MINIMAL -> ".ui.LauncherMinimal"
        else -> ".ui.LauncherClassic"
    }

    val ALL_ALIASES: List<String> = STYLES.map { aliasFor(it) }

    fun apply(context: android.content.Context, style: String) {
        // No-op by design: MainActivity is the single canonical launcher component.
    }
}
