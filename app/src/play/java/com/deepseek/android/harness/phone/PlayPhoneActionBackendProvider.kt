package com.deepseek.android.harness.phone

/** play variant: no AccessibilityService declaration and no third-party control entry point. */
class PlayPhoneActionBackendProvider : PhoneActionBackendProvider {
    override val enabled = false
    override fun backend(): PhoneActionBackend = ShizukuBackend()
}
