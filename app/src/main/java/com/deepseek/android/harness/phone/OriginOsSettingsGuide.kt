package com.deepseek.android.harness.phone

import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast

/** Pure OriginOS / iQOO guide content + safe system settings jumps. */
object OriginOsSettingsGuide {
    val restrictedSteps: List<String> = listOf(
        "点下方「应用信息（受限设置）」打开本应用详情页",
        "点击右上角菜单图标（⋮）",
        "选择「允许受限设置」并确认",
        "再回「无障碍设置」开启 DS 手机助手",
    )

    val backgroundSteps: List<Pair<String, String>> = listOf(
        "允许后台高耗电" to "设置 → 电池 → 后台耗电管理（或省电管理）→ DS 手机助手 → 允许后台高耗电",
        "允许自启动与关联启动" to "i 管家 → 应用管理 → 权限管理 → 自启动管理，打开 DS 手机助手；并允许关联启动",
        "最近任务加锁" to "打开多任务（最近任务）界面，下拉 DS 手机助手 卡片或点卡片右上角图标，选择「锁定」",
        "避免一键清理" to "清理加速时不要勾选 DS 手机助手；锁屏后保持后台不被 OriginOS 省电策略杀掉",
    )

    private val knownStores = setOf(
        "com.android.vending",
        "com.bbk.appstore",
        "com.vivo.appstore",
        "com.xiaomi.market",
        "com.huawei.appmarket",
        "com.oppo.market",
        "com.heytap.market",
        "com.sec.android.app.samsungapps",
    )

    fun isSideloadInstalled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        return runCatching {
            val source = context.packageManager.getInstallSourceInfo(context.packageName)
            val installer = source.installingPackageName ?: source.initiatingPackageName
            installer == null || installer !in knownStores
        }.getOrDefault(true)
    }

    /** Android 13+ restricted-settings app-op check for sideloaded packages. */
    fun isRestrictedSettingsBlocked(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (!isSideloadInstalled(context)) return false
        return runCatching {
            val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = ops.checkOpNoThrow(
                OPSTR_ACCESS_RESTRICTED_SETTINGS,
                android.os.Process.myUid(),
                context.packageName,
            )
            mode != AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)
    }

    const val OPSTR_ACCESS_RESTRICTED_SETTINGS = "android:access_restricted_settings"

    fun canDrawOverlays(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun openAppInfo(context: Context): Boolean = safeStart(
        context,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
    ) || safeStart(context, Intent(Settings.ACTION_SETTINGS))

    fun openAccessibilitySettings(context: Context): Boolean = safeStart(
        context,
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
    ) || openAppInfo(context)

    fun openOverlaySettings(context: Context): Boolean = safeStart(
        context,
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")),
    ) || openAppInfo(context)

    /** 电池 → 后台耗电管理 / 电池优化白名单页. */
    fun openOriginOsBatterySettings(context: Context): Boolean {
        val candidates = listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent("com.vivo.intent.action.POWER_SAVING_MANAGER"),
            Intent().setComponent(ComponentName("com.iqoo.powersaving", "com.iqoo.powersaving.PowerSavingManagerActivity")),
        )
        for (intent in candidates) {
            if (safeStart(context, intent)) return true
        }
        return openAppInfo(context)
    }

    /** OriginOS 自启动 / 关联启动页（不同 OriginOS 版本组件名不同，带兜底）. */
    fun openOriginOsAutoStartSettings(context: Context): Boolean {
        val components = listOf(
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.SoftwareManagerActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.SelfStartManagerActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AppManagerActivity"),
        )
        for (cn in components) {
            val intent = Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null &&
                safeStart(context, intent)
            ) {
                return true
            }
        }
        Toast.makeText(context, "请在「i 管家 → 权限管理 → 自启动管理」中开启 DS 手机助手", Toast.LENGTH_LONG).show()
        return openAppInfo(context)
    }

    private fun safeStart(context: Context, intent: Intent): Boolean = try {
        val target = if (context !is android.app.Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else intent
        context.startActivity(target)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: Exception) {
        false
    }
}
