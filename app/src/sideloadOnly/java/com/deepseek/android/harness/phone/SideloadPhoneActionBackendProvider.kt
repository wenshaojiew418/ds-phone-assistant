package com.deepseek.android.harness.phone

/** sideloadOnly entry point; play variant has no PhoneAction entry. */
class SideloadPhoneActionBackendProvider : PhoneActionBackendProvider {
    override val enabled = true
    private val accessibility = AccessibilityPhoneBackend()
    private val shizuku = ShizukuBackend()

    /** Always return the Accessibility backend: availability is dynamic per call, never frozen at init. */
    override fun backend(): PhoneActionBackend = accessibility
}
