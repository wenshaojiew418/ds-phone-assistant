package com.deepseek.android.harness.ui

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android haptic runtime for typewriter reveal.
 * - Effects precreated once (and hardware capability checked off the UI thread).
 * - Vibrator Binder calls execute on a dedicated HandlerThread, never synchronously on main.
 * - Pulses are ultra-short predefined effects; generation epoch drops stale queued pulses immediately.
 */
class StreamingHaptics(context: Context) {
    private val appContext = context.applicationContext
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val thread = HandlerThread("ds-stream-haptics").apply { start() }
    private val handler = Handler(thread.looper)
    private val epoch = AtomicInteger(0)
    @Volatile private var hardwareCapable: Boolean = false
    @Volatile private var systemHapticsEnabled: Boolean = true

    // Precreated immutable effects: no per-character object allocation.
    private val lightTick: VibrationEffect = buildEffect(strong = false, medium = false)
    private val mediumTick: VibrationEffect = buildEffect(strong = false, medium = true)
    private val lightAccent: VibrationEffect = buildEffect(strong = true, medium = false)
    private val mediumAccent: VibrationEffect = buildEffect(strong = true, medium = true)

    init {
        handler.post {
            val hasVib = vibrator?.hasVibrator() == true
            val sysEnabled = runCatching {
                Settings.System.getInt(appContext.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 1
            }.getOrDefault(true)
            systemHapticsEnabled = sysEnabled
            hardwareCapable = HapticThrottleGate.systemAllowsHaptics(sysEnabled, hasVib)
        }
    }

    private fun buildEffect(strong: Boolean, medium: Boolean): VibrationEffect {
        // Precreated ultra-short amplitude-limited waveforms: light "TextHandleMove"-class taps, never long buzz.
        val duration = if (strong && medium) 14L else if (strong) 10L else if (medium) 8L else 6L
        val amplitude = if (strong && medium) 110 else if (strong) 78 else if (medium) 62 else 40
        return VibrationEffect.createOneShot(duration, amplitude)
    }

    /** Called on main thread; only posts lightweight work to the haptic thread. */
    fun trigger(pulse: HapticPulse) {
        if (!hardwareCapable) return
        val expectedEpoch = epoch.get()
        val effect = when {
            pulse.strong && pulse.intensity == "medium" -> mediumAccent
            pulse.strong -> lightAccent
            pulse.intensity == "medium" -> mediumTick
            else -> lightTick
        }
        handler.post {
            if (epoch.get() != expectedEpoch) return@post
            if (!hardwareCapable) return@post
            runCatching { vibrator?.vibrate(effect) }
        }
    }

    /** Immediately stops pending pulses for stop/approval/background/error. */
    fun stopNow() {
        epoch.incrementAndGet()
        handler.removeCallbacksAndMessages(null)
    }

    fun close() {
        stopNow()
        thread.quitSafely()
    }
}
