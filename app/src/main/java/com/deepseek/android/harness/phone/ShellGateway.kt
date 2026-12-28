package com.deepseek.android.harness.phone

/**
 * General shell gateway seam (TASK 34). Implemented with Shizuku ONLY in sideloadOnly;
 * Play build never registers a gateway and never declares shizuku_shell.
 */
enum class ShellAvailabilityCode {
    AVAILABLE,
    MANAGER_NOT_INSTALLED,
    SERVICE_NOT_RUNNING,
    PERMISSION_NOT_GRANTED,
    BINDER_UNAVAILABLE,
    DISCONNECTED,
}

data class ShellGatewayStatus(
    val code: ShellAvailabilityCode,
    val detail: String,
    val nextStep: String,
    val uid: Int? = null,
) {
    val isReady: Boolean get() = code == ShellAvailabilityCode.AVAILABLE

    fun toErrorCode(): String = when (code) {
        ShellAvailabilityCode.AVAILABLE -> "OK"
        ShellAvailabilityCode.MANAGER_NOT_INSTALLED -> "SHIZUKU_NOT_INSTALLED"
        ShellAvailabilityCode.SERVICE_NOT_RUNNING -> "SHIZUKU_NOT_RUNNING"
        ShellAvailabilityCode.PERMISSION_NOT_GRANTED -> "SHIZUKU_PERMISSION_DENIED"
        ShellAvailabilityCode.BINDER_UNAVAILABLE -> "SHIZUKU_BINDER_UNAVAILABLE"
        ShellAvailabilityCode.DISCONNECTED -> "SHIZUKU_DISCONNECTED"
    }
}

data class ShellExecResult(
    val code: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val message: String = "",
    val timedOut: Boolean = false,
    val stdoutTruncated: Boolean = false,
    val stderrTruncated: Boolean = false,
    val durationMs: Long = 0L,
) {
    val ok: Boolean get() = code == "OK" && exitCode == 0 && !timedOut
}

interface ShellCommandGateway {
    suspend fun status(): ShellGatewayStatus
    suspend fun runShell(command: String, timeoutMs: Long): ShellExecResult
    /** Trigger interactive Shizuku permission dialog when possible. */
    fun requestPermission(): Boolean = false
}

object ShellOutputLimits {
    const val MAX_STDOUT_CHARS = 20_000
    const val MAX_STDERR_CHARS = 8_000
    const val DEFAULT_TIMEOUT_MS = 12_000L
    const val MAX_TIMEOUT_MS = 60_000L

    fun truncate(raw: String, maxChars: Int): Pair<String, Boolean> =
        if (raw.length <= maxChars) raw to false else raw.take(maxChars) to true
}

/** Process-wide registry populated only by the sideloadOnly provider; stays null on Play. */
object PhoneShellRegistry {
    @Volatile var gateway: ShellCommandGateway? = null

    fun isSupported(): Boolean = gateway != null
}
