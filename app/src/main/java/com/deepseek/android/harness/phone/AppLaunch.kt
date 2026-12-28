package com.deepseek.android.harness.phone

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LaunchableApp(val packageName: String, val label: String)

/** Pure fuzzy matcher for open_app (testable off-device). */
object AppMatcher {
    private fun norm(s: String) = s.trim().lowercase().replace(Regex("\\s+"), "")

    fun match(query: String, apps: List<LaunchableApp>): List<LaunchableApp> {
        val q = norm(query)
        if (q.isEmpty()) return emptyList()
        val unique = apps.distinctBy { it.packageName }
        unique.firstOrNull { it.packageName.equals(query.trim(), ignoreCase = true) }?.let { return listOf(it) }
        val exact = unique.filter { norm(it.label) == q }
        if (exact.isNotEmpty()) return exact.sortedBy { it.label }
        val contains = unique.filter { norm(it.label).contains(q) }
        if (contains.isNotEmpty()) {
            return contains.sortedWith(compareBy({ !norm(it.label).startsWith(q) }, { it.label }))
        }
        // Reverse contains: user typed a longer phrase like "打开手机管家" -> match app label contained in query.
        val reverse = unique.filter { norm(it.label).isNotEmpty() && q.contains(norm(it.label)) }
        return reverse.sortedByDescending { norm(it.label).length }
    }
}

interface AppLauncher {
    suspend fun findLaunchable(): List<LaunchableApp>
    suspend fun launch(packageName: String): Result<Unit>
}

class NoopAppLauncher : AppLauncher {
    override suspend fun findLaunchable(): List<LaunchableApp> = emptyList()
    override suspend fun launch(packageName: String): Result<Unit> =
        Result.failure(IllegalStateException("APP_LAUNCHER_UNAVAILABLE"))
}

/** LAUNCHER-intent discovery (with <queries> in Manifest); no QUERY_ALL_PACKAGES permission. */
class AndroidAppLauncher(context: Context) : AppLauncher {
    private val appContext = context.applicationContext

    override suspend fun findLaunchable(): List<LaunchableApp> = withContext(Dispatchers.IO) {
        runCatching {
            val pm = appContext.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val seen = mutableSetOf<String>()
            pm.queryIntentActivities(intent, 0).mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (!seen.add(pkg)) return@mapNotNull null
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
                LaunchableApp(pkg, label)
            }.sortedBy { it.label.lowercase() }
        }.getOrDefault(emptyList())
    }

    override suspend fun launch(packageName: String): Result<Unit> = withContext(Dispatchers.Main) {
        runCatching {
            val pm = appContext.packageManager
            val intent = pm.getLaunchIntentForPackage(packageName)
                ?: throw IllegalStateException("应用没有可启动的入口")
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            Unit
        }
    }
}
