package com.deepseek.android.harness.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.deepseek.android.harness.data.AndroidSettingsRepository
import com.deepseek.android.harness.data.HarnessDatabase
import com.deepseek.android.harness.data.RoomHarnessStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Debug-only bridge invoked via `adb shell am broadcast -n ...` (shell bypasses non-exported check). */
class DebugBridgeReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_CONFIG = "com.deepseek.android.harness.debug.CONFIG"
        private const val TAG = "DebugBridge"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CONFIG) return
        if (intent.getStringExtra("debugToken") != "task29_local_e2e") return
        val reqId = intent.getStringExtra("requestId").orEmpty().trim { it == '\'' || it == '"' }
        val pending = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.getBooleanExtra("clearSessions", false)) {
                    val db = HarnessDatabase.build(appCtx)
                    try {
                        val store = RoomHarnessStore(db)
                        store.clearAllSessions()
                        store.clearPhoneRiskPauses()
                    } finally {
                        db.close()
                    }
                }
                val repo = AndroidSettingsRepository(appCtx)
                if (intent.hasExtra("baseUrlOverride")) {
                    repo.saveBaseUrlOverride(intent.getStringExtra("baseUrlOverride").orEmpty().trim { it == '\'' || it == '"' })
                }
                intent.getStringExtra("apiKey")?.let { repo.saveApiKey(it.trim { c -> c == '\'' || c == '"' }) }
                intent.getStringExtra("model")?.let { repo.saveModelName(it.trim { c -> c == '\'' || c == '"' }) }
                intent.getStringExtra("approvalMode")?.let { repo.saveApprovalMode(it.trim { c -> c == '\'' || c == '"' }) }
                if (intent.hasExtra("thinking")) repo.saveThinking(intent.getBooleanExtra("thinking", true))
                if (intent.hasExtra("phoneCompliance")) {
                    repo.savePhoneComplianceAccepted(intent.getBooleanExtra("phoneCompliance", true))
                }
                if (intent.hasExtra("onboardingDone")) {
                    repo.saveOnboardingDone(intent.getBooleanExtra("onboardingDone", true))
                }
                Log.i(TAG, "DONE $reqId")
            } catch (e: Exception) {
                Log.e(TAG, "FAIL $reqId ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                pending.finish()
            }
        }
    }
}
