package com.deepseek.android.harness.phone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.deepseek.android.harness.ui.MainActivity

class AndroidPhoneRuntimePlatform(
    private val context: Context,
) : PhoneRuntimePlatform {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val notificationManager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private var overlayView: View? = null
    private var lastOverlayRequestId: String? = null

    companion object {
        const val ONGOING_CHANNEL_ID = "phone_action_ongoing"
        const val APPROVAL_CHANNEL_ID = "phone_action_approval"
        const val ONGOING_NOTIFICATION_ID = 2901
        const val APPROVAL_NOTIFICATION_ID = 2902

        const val ACTION_START = "com.deepseek.android.harness.phone.action.START"
        const val ACTION_STOP_SERVICE = "com.deepseek.android.harness.phone.action.STOP_SERVICE"
        const val ACTION_STOP_TASK = "com.deepseek.android.harness.phone.action.STOP_TASK"
        const val ACTION_APPROVE = "com.deepseek.android.harness.phone.action.APPROVE"
        const val ACTION_REJECT = "com.deepseek.android.harness.phone.action.REJECT"
        const val EXTRA_TOOL_CALL_ID = "tool_call_id"
    }

    override fun canDrawOverlays(): Boolean = OriginOsSettingsGuide.canDrawOverlays(appContext)

    override fun startForegroundService() {
        android.util.Log.i("PhoneFGS", "request start FGS")
        val intent = Intent(appContext, PhoneActionForegroundService::class.java).setAction(ACTION_START)
        runCatching { ContextCompat.startForegroundService(appContext, intent) }
            .onFailure { android.util.Log.e("PhoneFGS", "startForegroundService failed", it) }
    }

    override fun stopForegroundService() {
        android.util.Log.i("PhoneFGS", "request stop FGS")
        mainHandler.post { removeOverlayViewInternal() }
        val intent = Intent(appContext, PhoneActionForegroundService::class.java).setAction(ACTION_STOP_SERVICE)
        runCatching { appContext.startService(intent) }.onFailure {
            runCatching { appContext.stopService(Intent(appContext, PhoneActionForegroundService::class.java)) }
        }
    }

    override fun showOverlayApproval(request: PendingPhoneApproval) {
        android.util.Log.i("PhoneOverlay", "SHOW id=${request.toolCallId} name=${request.toolName} summary=${request.summary}")
        mainHandler.post {
            if (!canDrawOverlays()) return@post
            removeOverlayViewInternal()
            val card = buildOverlayCard(request)
            val density = appContext.resources.displayMetrics.density
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (density * 48).toInt()
            }
            runCatching {
                windowManager.addView(card, params)
                overlayView = card
                lastOverlayRequestId = request.toolCallId
            }
        }
    }

    override fun hideOverlayApproval() {
        android.util.Log.i("PhoneOverlay", "HIDE")
        mainHandler.post { removeOverlayViewInternal() }
        lastOverlayRequestId = null
    }

    private fun removeOverlayViewInternal() {
        overlayView?.let { view -> runCatching { windowManager.removeView(view) } }
        overlayView = null
    }

    private fun buildOverlayCard(request: PendingPhoneApproval): View {
        val d = appContext.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val accent = Color.parseColor("#4D6BFE")
        val danger = Color.parseColor("#D92D20")
        val textPrimary = Color.parseColor("#1B1F27")
        val textSecondary = Color.parseColor("#5A6272")

        fun roundedBg(color: Int, radiusDp: Int, borderColor: Int? = null, borderWidthDp: Int = 0) =
            GradientDrawable().apply {
                setColor(color)
                cornerRadius = radiusDp * d
                val bc = borderColor
                if (bc != null) setStroke((borderWidthDp * d).toInt(), bc)
            }

        val root = LinearLayout(appContext).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(Color.WHITE, 20)
            elevation = 16 * d
            setPadding(dp(16), dp(12), dp(16), dp(12))
            contentDescription = "DS 手机助手 悬浮审批卡"
        }

        val header = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(View(appContext).apply {
            background = roundedBg(accent, 4)
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8))
        })
        header.addView(TextView(appContext).apply {
            text = "DS 手机助手 请求操作当前手机"
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(accent)
            setPadding(dp(8), 0, dp(8), 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(appContext).apply {
            text = request.targetLabel
            textSize = 12f
            setTextColor(textSecondary)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            maxWidth = (appContext.resources.displayMetrics.widthPixels * 0.46f).toInt()
            contentDescription = "目标应用：${request.targetLabel}"
        })
        root.addView(header)

        root.addView(TextView(appContext).apply {
            text = request.summary
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textPrimary)
            setPadding(0, dp(8), 0, dp(4))
        })
        root.addView(TextView(appContext).apply {
            text = "仅本次操作有效 · 拒绝或停止后立即结束本次手机任务"
            textSize = 11.5f
            setTextColor(textSecondary)
        })

        val buttons = LinearLayout(appContext).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        val rejectBtn = Button(appContext).apply {
            text = "拒绝"
            isAllCaps = false
            textSize = 13.5f
            setTextColor(danger)
            background = roundedBg(Color.WHITE, 12, Color.parseColor("#F1A7A1"), 1)
            contentDescription = "悬浮审批：拒绝"
            setOnClickListener {
                // Hide first so subsequent accessibility actions never hit our own card.
                hideOverlayApproval()
                PhoneRuntimeRegistry.handler?.onRejectRequested(request.toolCallId)
            }
        }
        val isHighRisk = request.summary.contains("【高风险】")
        var highConfirmedOnce = false
        lateinit var approveBtnRef: Button
        val approveBtn = Button(appContext).apply {
            text = if (isHighRisk) "允许一次（需二次确认）" else "允许一次"
            isAllCaps = false
            textSize = if (isHighRisk) 12.5f else 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundedBg(if (isHighRisk) danger else accent, 12)
            contentDescription = "悬浮审批：允许一次"
            setOnClickListener {
                if (isHighRisk && !highConfirmedOnce) {
                    highConfirmedOnce = true
                    text = "再次点击确认执行"
                    contentDescription = "悬浮审批：二次确认高风险"
                } else {
                    hideOverlayApproval()
                    PhoneRuntimeRegistry.handler?.onApproveRequested(request.toolCallId)
                }
            }
        }
        approveBtnRef = approveBtn
        val stopBtn = Button(appContext).apply {
            text = "停止"
            isAllCaps = false
            textSize = 13f
            setTextColor(textSecondary)
            background = roundedBg(Color.parseColor("#F3F4F6"), 12)
            contentDescription = "悬浮审批：停止"
            setOnClickListener {
                hideOverlayApproval()
                PhoneRuntimeRegistry.handler?.onStopRequested()
            }
        }
        val lp = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) }
        buttons.addView(rejectBtn, lp)
        buttons.addView(approveBtn, LinearLayout.LayoutParams(0, dp(40), 1.35f).apply { marginEnd = dp(6) })
        buttons.addView(stopBtn, LinearLayout.LayoutParams(0, dp(40), 0.85f))
        root.addView(buttons)
        return root
    }

    override fun showApprovalNotification(request: PendingPhoneApproval, notice: String) {
        createNotificationChannels()
        val contentIntent = PendingIntent.getActivity(
            appContext,
            3001,
            Intent(appContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val approvePi = servicePendingIntent(3101, ACTION_APPROVE, request.toolCallId)
        val rejectPi = servicePendingIntent(3102, ACTION_REJECT, request.toolCallId)
        val stopPi = servicePendingIntent(3103, ACTION_STOP_TASK, request.toolCallId)
        val notification = NotificationCompat.Builder(appContext, APPROVAL_CHANNEL_ID)
            .setSmallIcon(com.deepseek.android.harness.R.mipmap.ic_launcher)
            .setContentTitle("需要确认：${request.summary.take(24)}")
            .setContentText(if (notice.isBlank()) request.targetLabel else notice.take(60))
            .setStyle(NotificationCompat.BigTextStyle().bigText("$notice\n目标：${request.targetLabel}"))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(false)
            .setContentIntent(contentIntent)
            .addAction(0, "拒绝", rejectPi)
            .addAction(0, "允许一次", approvePi)
            .addAction(0, "停止", stopPi)
            .build()
        runCatching { NotificationManagerCompat.from(appContext).notify(APPROVAL_NOTIFICATION_ID, notification) }
    }

    override fun cancelApprovalNotifications() {
        runCatching { NotificationManagerCompat.from(appContext).cancel(APPROVAL_NOTIFICATION_ID) }
    }

    override fun bringAppToFront() {
        runCatching {
            val intent = Intent(appContext, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
            }
            appContext.startActivity(intent)
        }
    }

    fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ongoing = NotificationChannel(
                ONGOING_CHANNEL_ID,
                "手机操作保活",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "跨 App 操作期间保持任务连续，点击即可停止"
                setShowBadge(false)
            }
            val approval = NotificationChannel(
                APPROVAL_CHANNEL_ID,
                "跨 App 操作审批",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "未开启悬浮窗时，通过通知确认每一步手机操作"
            }
            notificationManager.createNotificationChannel(ongoing)
            notificationManager.createNotificationChannel(approval)
        }
    }

    fun buildOngoingNotification(): android.app.Notification {
        createNotificationChannels()
        val stopPi = servicePendingIntent(3201, ACTION_STOP_TASK, null)
        return NotificationCompat.Builder(appContext, ONGOING_CHANNEL_ID)
            .setSmallIcon(com.deepseek.android.harness.R.mipmap.ic_launcher)
            .setContentTitle("DS 手机助手 正在操作手机，点击停止")
            .setContentText("跨 App 操控进行中，审批与任务运行不会因退后台暂停")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(stopPi)
            .addAction(0, "停止", stopPi)
            .build()
    }

    private fun servicePendingIntent(requestCode: Int, action: String, toolCallId: String?): PendingIntent {
        val intent = Intent(appContext, PhoneActionForegroundService::class.java).apply {
            this.action = action
            if (toolCallId != null) putExtra(EXTRA_TOOL_CALL_ID, toolCallId)
        }
        return PendingIntent.getService(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

}
