package com.deepseek.android.harness.phone

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Keeps the single-writer agent loop alive while the target App is in the foreground.
 * SideloadOnly manifest declares specialUse FGS type + permissions; never started in Play.
 */
class PhoneActionForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var platform: AndroidPhoneRuntimePlatform

    override fun onCreate() {
        super.onCreate()
        platform = AndroidPhoneRuntimePlatform(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        android.util.Log.i("PhoneFGS", "onStartCommand action=${intent?.action}")
        when (intent?.action) {
            AndroidPhoneRuntimePlatform.ACTION_STOP_SERVICE -> {
                stopAsForeground()
                return START_NOT_STICKY
            }
            AndroidPhoneRuntimePlatform.ACTION_STOP_TASK -> {
                serviceScope.launch {
                    PhoneRuntimeRegistry.handler?.onStopRequested()
                }
                return START_STICKY
            }
            AndroidPhoneRuntimePlatform.ACTION_APPROVE -> {
                val id = intent.getStringExtra(AndroidPhoneRuntimePlatform.EXTRA_TOOL_CALL_ID)
                if (!id.isNullOrBlank()) {
                    serviceScope.launch { PhoneRuntimeRegistry.handler?.onApproveRequested(id) }
                }
                return START_STICKY
            }
            AndroidPhoneRuntimePlatform.ACTION_REJECT -> {
                val id = intent.getStringExtra(AndroidPhoneRuntimePlatform.EXTRA_TOOL_CALL_ID)
                if (!id.isNullOrBlank()) {
                    serviceScope.launch { PhoneRuntimeRegistry.handler?.onRejectRequested(id) }
                }
                return START_STICKY
            }
            else -> {
                promoteToForeground()
            }
        }
        return START_STICKY
    }

    private fun promoteToForeground() {
        val notification: Notification = platform.buildOngoingNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceCompat.startForeground(
                    this,
                    AndroidPhoneRuntimePlatform.ONGOING_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(AndroidPhoneRuntimePlatform.ONGOING_NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            android.util.Log.e("PhoneFGS", "ServiceCompat.startForeground failed", e)
            // Fallback without explicit type (e.g. vendor ROM quirk) so loop is not silently dropped.
            runCatching { startForeground(AndroidPhoneRuntimePlatform.ONGOING_NOTIFICATION_ID, notification) }
                .onFailure { err -> android.util.Log.e("PhoneFGS", "fallback startForeground failed", err) }
        }
        android.util.Log.i("PhoneFGS", "promoteToForeground done")
    }

    private fun stopAsForeground() {
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        stopAsForeground()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
