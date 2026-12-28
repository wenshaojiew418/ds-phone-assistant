package com.deepseek.android.harness.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Fixed radius ladder from TASK 32: 6 / 10 / 14 / 20 / 28 / pill. */
object DsRadius {
    val r6 = 6.dp
    val r10 = 10.dp
    val r14 = 14.dp
    val r20 = 20.dp
    val r28 = 28.dp
}

object DsMotion {
    const val FEEDBACK_MS = 140
    const val SEND_MORPH_MS = 200
    const val STRUCTURE_MS = 280
    const val AMBIENT_MS = 2400
}

@Immutable
data class HarnessExtraColors(
    val onSurfaceTertiary: Color,
    val hairline: Color,
    val topHighlight: Color,
    val userBubble: Color,
    val warningSurface: Color,
    val warningBorder: Color,
    val frontierHighlight: Color,
    val caret: Color,
)

val LocalExtraColors = staticCompositionLocalOf {
    HarnessExtraColors(
        onSurfaceTertiary = Color(0xFF6D7585),
        hairline = Color(0x140F172A),
        topHighlight = Color(0xB3FFFFFF),
        userBubble = Color(0xFFF1F3F7),
        warningSurface = Color(0xFFFFF6EC),
        warningBorder = Color(0xFF9C641C),
        frontierHighlight = Color(0x214D6BFE),
        caret = Color(0xFF4D6BFE),
    )
}

val LocalReduceMotion = staticCompositionLocalOf { false }

val MaterialTheme.extraColors: HarnessExtraColors
    @Composable get() = LocalExtraColors.current

fun relativeLuminance(color: Color): Float {
    fun lin(v: Float): Float = if (v <= 0.03928f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    return 0.2126f * lin(color.red) + 0.7152f * lin(color.green) + 0.0722f * lin(color.blue)
}

fun contrastRatio(foreground: Color, background: Color): Float {
    val l1 = relativeLuminance(foreground)
    val l2 = relativeLuminance(background)
    return (maxOf(l1, l2) + 0.05f) / (minOf(l1, l2) + 0.05f)
}

fun resolveDarkTheme(appearance: String, systemDark: Boolean): Boolean = when (appearance) {
    "dark" -> true
    "light" -> false
    else -> systemDark
}

fun resolveReduceMotion(userReduceMotion: Boolean, systemAnimatorScale: Float): Boolean =
    userReduceMotion || systemAnimatorScale <= 0.01f

fun fontScaleMultiplier(preset: String): Float = when (preset) {
    "compact" -> 0.92f
    "large" -> 1.12f
    else -> 1.0f
}

private val HarnessLightExtra = HarnessExtraColors(
    onSurfaceTertiary = Color(0xFF6D7585),
    hairline = Color(0x140F172A),
    topHighlight = Color(0xB3FFFFFF),
    userBubble = Color(0xFFF1F3F7),
    warningSurface = Color(0xFFFFF6EC),
    warningBorder = Color(0xFF9C641C),
    frontierHighlight = Color(0x214D6BFE),
    caret = Color(0xFF4D6BFE),
)

private val HarnessDarkExtra = HarnessExtraColors(
    onSurfaceTertiary = Color(0xFF949EAE),
    hairline = Color(0x24FFFFFF),
    topHighlight = Color(0x14FFFFFF),
    userBubble = Color(0xFF23262E),
    warningSurface = Color(0xFF2A221A),
    warningBorder = Color(0xFFC9924E),
    frontierHighlight = Color(0x2E8FA3FF),
    caret = Color(0xFF8FA3FF),
)

/** Quiet neutral base surfaces (70% neutral surface / 25% text & hairline / <=5% accent). */
object DeepSeekColors {
    val Light = ColorScheme(
        primary = Color(0xFF4D6BFE),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE8EEFF),
        onPrimaryContainer = Color(0xFF1D2F7A),
        secondary = Color(0xFF525C6E),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFECEEF3),
        onSecondaryContainer = Color(0xFF1E2532),
        tertiary = Color(0xFF3E6F8E),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFDDEBF2),
        onTertiaryContainer = Color(0xFF12303F),
        error = Color(0xFFB42318),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFCE8E6),
        onErrorContainer = Color(0xFF5A110B),
        background = Color(0xFFFFFFFF),
        onBackground = Color(0xFF17191E),
        surface = Color(0xFFFFFFFF),
        onSurface = Color(0xFF17191E),
        surfaceVariant = Color(0xFFF3F4F7),
        onSurfaceVariant = Color(0xFF5A6272),
        surfaceTint = Color(0xFF4D6BFE),
        inverseSurface = Color(0xFF23262E),
        inverseOnSurface = Color(0xFFF4F5F8),
        inversePrimary = Color(0xFFB9C6FF),
        scrim = Color(0x660B1020),
        outline = Color(0xFFD4D8E0),
        outlineVariant = Color(0xFFE7EAF0),
        surfaceDim = Color(0xFFF1F2F5),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF8F9FB),
        surfaceContainer = Color(0xFFF3F4F7),
        surfaceContainerHigh = Color(0xFFEEF0F4),
        surfaceContainerHighest = Color(0xFFE8EBF0),
    )

    val Dark = ColorScheme(
        primary = Color(0xFF8FA3FF),
        onPrimary = Color(0xFF0D142B),
        primaryContainer = Color(0xFF263252),
        onPrimaryContainer = Color(0xFFDCE4FF),
        secondary = Color(0xFFAEB7C7),
        onSecondary = Color(0xFF1B202B),
        secondaryContainer = Color(0xFF282D38),
        onSecondaryContainer = Color(0xFFDCE1EB),
        tertiary = Color(0xFF8FB3C7),
        onTertiary = Color(0xFF0F222C),
        tertiaryContainer = Color(0xFF20333D),
        onTertiaryContainer = Color(0xFFD4EAF4),
        error = Color(0xFFFFB4AB),
        onError = Color(0xFF690005),
        errorContainer = Color(0xFF4A1B18),
        onErrorContainer = Color(0xFFFFDAD6),
        background = Color(0xFF131519),
        onBackground = Color(0xFFE7E9EE),
        surface = Color(0xFF131519),
        onSurface = Color(0xFFE7E9EE),
        surfaceVariant = Color(0xFF1D2026),
        onSurfaceVariant = Color(0xFFA8B1C0),
        surfaceTint = Color(0xFF8FA3FF),
        inverseSurface = Color(0xFFE7E9EE),
        inverseOnSurface = Color(0xFF1A1D24),
        inversePrimary = Color(0xFF4D6BFE),
        scrim = Color(0x99000000),
        outline = Color(0xFF363B46),
        outlineVariant = Color(0xFF272B33),
        surfaceDim = Color(0xFF0E1013),
        surfaceBright = Color(0xFF22252D),
        surfaceContainerLowest = Color(0xFF0E1013),
        surfaceContainerLow = Color(0xFF181B20),
        surfaceContainer = Color(0xFF1C1F26),
        surfaceContainerHigh = Color(0xFF22252D),
        surfaceContainerHighest = Color(0xFF282C35),
    )
}

/**
 * Six low-saturation palettes: 雾蓝（默认）/ 黛青 / 石墨 / 琥珀 / 天青 / 森绿.
 * Body and secondary text contrast against surfaces is >= 4.5:1 in both light and dark.
 */
object ThemePalettes {
    const val DEFAULT = "blue"
    val IDS = listOf("blue", "teal", "graphite", "amber", "sky", "forest")

    fun normalize(id: String): String = id.takeIf { it in IDS } ?: DEFAULT

    fun label(id: String): String = when (normalize(id)) {
        "teal" -> "黛青"
        "graphite" -> "石墨"
        "amber" -> "琥珀"
        "sky" -> "天青"
        "forest" -> "森绿"
        else -> "雾蓝"
    }

    private data class PaletteAccent(
        val primary: Long,
        val onPrimary: Long,
        val primaryContainer: Long,
        val onPrimaryContainer: Long,
        val secondaryContainer: Long,
        val onSecondaryContainer: Long,
    )

    private fun accents(id: String, dark: Boolean): PaletteAccent = when (normalize(id)) {
        "teal" -> if (!dark) PaletteAccent(0xFF2F6F6A, 0xFFFFFFFF, 0xFFDCEFEB, 0xFF133B37, 0xFFE5F0EE, 0xFF1C3532)
        else PaletteAccent(0xFF84C7BF, 0xFF0C2421, 0xFF1E403C, 0xFFD6F2EE, 0xFF233733, 0xFFD5E8E4)
        "graphite" -> if (!dark) PaletteAccent(0xFF4A5160, 0xFFFFFFFF, 0xFFE5E8EE, 0xFF232834, 0xFFECEDF0, 0xFF262A33)
        else PaletteAccent(0xFFB7C0D0, 0xFF151922, 0xFF323946, 0xFFE3E8F2, 0xFF292E38, 0xFFDDE2EC)
        "amber" -> if (!dark) PaletteAccent(0xFF8A5A16, 0xFFFFFFFF, 0xFFF6E9D4, 0xFF3F2B0C, 0xFFF3ECE0, 0xFF3B2E1B)
        else PaletteAccent(0xFFE0B16A, 0xFF281B08, 0xFF4A361B, 0xFFF9EBD2, 0xFF362D20, 0xFFF1E4CE)
        "sky" -> if (!dark) PaletteAccent(0xFF2B6E8C, 0xFFFFFFFF, 0xFFDCEEF6, 0xFF143544, 0xFFE4F0F5, 0xFF1B3541)
        else PaletteAccent(0xFF8AC4DE, 0xFF0E2B38, 0xFF214457, 0xFFDCF1FB, 0xFF213640, 0xFFD8ECF5)
        "forest" -> if (!dark) PaletteAccent(0xFF3C6E47, 0xFFFFFFFF, 0xFFE1EFE3, 0xFF1A3B22, 0xFFE7F0E8, 0xFF223B27)
        else PaletteAccent(0xFF96CBA0, 0xFF12351B, 0xFF284A30, 0xFFDFF3E3, 0xFF26382A, 0xFFDEEDE1)
        else -> if (!dark) PaletteAccent(0xFF4D6BFE, 0xFFFFFFFF, 0xFFE8EEFF, 0xFF1D2F7A, 0xFFECEEF3, 0xFF1E2532)
        else PaletteAccent(0xFF7C93FF, 0xFF0D142B, 0xFF263252, 0xFFDCE4FF, 0xFF282D38, 0xFFDCE1EB)
    }

    fun scheme(id: String, dark: Boolean): ColorScheme {
        val base = if (dark) DeepSeekColors.Dark else DeepSeekColors.Light
        val a = accents(id, dark)
        return base.copy(
            primary = Color(a.primary),
            onPrimary = Color(a.onPrimary),
            primaryContainer = Color(a.primaryContainer),
            onPrimaryContainer = Color(a.onPrimaryContainer),
            surfaceTint = Color(a.primary),
            inversePrimary = if (dark) Color(a.primary) else base.inversePrimary,
            secondaryContainer = Color(a.secondaryContainer),
            onSecondaryContainer = Color(a.onSecondaryContainer),
        )
    }

    fun resolve(
        themeColor: String,
        followWallpaper: Boolean,
        dark: Boolean,
        dynamicLight: ColorScheme? = null,
        dynamicDark: ColorScheme? = null,
    ): ColorScheme {
        if (followWallpaper) {
            val dyn = if (dark) dynamicDark else dynamicLight
            if (dyn != null) return dyn
        }
        return scheme(themeColor, dark)
    }
}

private val QuietTypography = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.W600),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.W600),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.W600),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.W600),
        bodyLarge = t.bodyLarge.copy(fontWeight = FontWeight.W400),
        bodyMedium = t.bodyMedium.copy(fontWeight = FontWeight.W400, lineHeight = 22.sp),
        bodySmall = t.bodySmall.copy(fontWeight = FontWeight.W400, lineHeight = 19.sp),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.W500),
        labelMedium = t.labelMedium.copy(fontWeight = FontWeight.W500),
        labelSmall = t.labelSmall.copy(fontWeight = FontWeight.W500),
    )
}

private val QuietShapes = Shapes(
    extraSmall = RoundedCornerShape(DsRadius.r6),
    small = RoundedCornerShape(DsRadius.r10),
    medium = RoundedCornerShape(DsRadius.r14),
    large = RoundedCornerShape(DsRadius.r20),
    extraLarge = RoundedCornerShape(DsRadius.r28),
)

@Composable
fun HarnessTheme(
    dynamicColor: Boolean = false,
    appearance: String = "system",
    themeColor: String = ThemePalettes.DEFAULT,
    followWallpaper: Boolean = false,
    fontScalePreset: String = "standard",
    reduceMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = resolveDarkTheme(appearance, isSystemInDarkTheme())
    val context = LocalContext.current
    val systemAnimatorScale = rememberSystemAnimatorScale()
    val effectiveReduceMotion = resolveReduceMotion(reduceMotion, systemAnimatorScale)
    val canDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val dynLight = if (canDynamic) dynamicLightColorScheme(context) else null
    val dynDark = if (canDynamic) dynamicDarkColorScheme(context) else null
    val colors = ThemePalettes.resolve(
        themeColor = themeColor,
        followWallpaper = followWallpaper || dynamicColor,
        dark = dark,
        dynamicLight = dynLight,
        dynamicDark = dynDark,
    )
    val baseExtra = if (dark) HarnessDarkExtra else HarnessLightExtra
    val extra = baseExtra.copy(
        frontierHighlight = colors.primary.copy(alpha = if (dark) 0.22f else 0.13f),
        caret = colors.primary,
        warningSurface = colors.errorContainer.copy(alpha = 0.45f),
        warningBorder = colors.error,
    )
    val density = LocalDensity.current
    val fontScale = fontScaleMultiplier(fontScalePreset)
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) {
        androidx.compose.runtime.SideEffect {
            val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
            window.statusBarColor = colors.background.toArgb()
            window.navigationBarColor = colors.background.toArgb()
        }
    }
    CompositionLocalProvider(
        LocalExtraColors provides extra,
        LocalReduceMotion provides effectiveReduceMotion,
        LocalDensity provides Density(density.density, density.fontScale * fontScale),
    ) {
        MaterialTheme(colorScheme = colors, typography = QuietTypography, shapes = QuietShapes, content = content)
    }
}

@Composable
private fun rememberSystemAnimatorScale(): Float {
    val context = LocalContext.current
    return androidx.compose.runtime.remember {
        runCatching {
            android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
    }
}
