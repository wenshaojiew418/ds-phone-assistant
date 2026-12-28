package com.deepseek.android.harness.phone.shizuku

import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.deepseek.android.harness.phone.PhoneShellRegistry
import com.deepseek.android.harness.phone.ShellAvailabilityCode
import com.deepseek.android.harness.phone.ShellCommandGateway
import com.deepseek.android.harness.phone.ShellExecResult
import com.deepseek.android.harness.phone.ShellGatewayStatus
import com.deepseek.android.harness.phone.ShellOutputLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.server.IShizukuService
import moe.shizuku.server.IRemoteProcess
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Real Shizuku shell transport. Compiled ONLY into sideloadOnly.
 * Fail-closed everywhere: no binder / permission / dead service -> explicit status codes, never simulated output.
 */
class ShizukuShellGateway(private val appContext: Context) : ShellCommandGateway {

    companion object {
        private const val SHIZUKU_MANAGER_PACKAGE = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE = 3401

        @JvmStatic
        fun install(context: Context) {
            PhoneShellRegistry.gateway = ShizukuShellGateway(context.applicationContext)
        }
    }

    private fun isManagerInstalled(): Boolean {
        return try {
            appContext.packageManager.getPackageInfo(SHIZUKU_MANAGER_PACKAGE, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        } catch (_: Exception) {
            true // package visibility filtered; fall through to pingBinder check
        }
    }

    private fun rawStatus(): ShellGatewayStatus {
        if (!isManagerInstalled()) {
            return ShellGatewayStatus(
                ShellAvailabilityCode.MANAGER_NOT_INSTALLED,
                "未安装 Shizuku 管理器应用（moe.shizuku.privileged.api）",
                "可引导用户在设置「手机操控」页安装并启动 Shizuku，或改用无障碍路径。",
            )
        }
        val binder = runCatching { Shizuku.getBinder() }.getOrNull()
        if (binder == null || !runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            return ShellGatewayStatus(
                ShellAvailabilityCode.SERVICE_NOT_RUNNING,
                "Shizuku 服务未运行或 binder 未连接",
                "打开 Shizuku 应用启动服务（或按 Shizuku 指引通过 adb/Root 启动），或在设置「手机操控」页点击重新连接。",
            )
        }
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        if (!granted) {
            return ShellGatewayStatus(
                ShellAvailabilityCode.PERMISSION_NOT_GRANTED,
                "Shizuku 服务正在运行，但尚未授予 DS 手机助手调用权限",
                "请在设置「手机操控」页点击「请求 Shizuku 授权」并在 Shizuku 弹窗中允许，或打开 Shizuku 管理器授权。",
            )
        }
        val uid = runCatching { Shizuku.getUid() }.getOrNull()
        return ShellGatewayStatus(ShellAvailabilityCode.AVAILABLE, "Shizuku 已连接并已授权", "可直接使用 shizuku_shell", uid = uid)
    }

    override suspend fun status(): ShellGatewayStatus = withContext(Dispatchers.IO) {
        runCatching { rawStatus() }.getOrElse {
            ShellGatewayStatus(ShellAvailabilityCode.BINDER_UNAVAILABLE, "读取 Shizuku 状态异常：${it.message}", "检查 Shizuku 服务状态")
        }
    }

    override fun requestPermission(): Boolean {
        return runCatching {
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                        Shizuku.requestPermission(REQUEST_CODE)
                    }
                }
            }
            true
        }.getOrDefault(false)
    }

    private class BoundedDrain(private val input: InputStream, private val maxBytes: Int) : Thread() {
        private val bytes = ByteArrayOutputStream()
        @Volatile var truncatedFlag: Boolean = false
            private set

        override fun run() {
            val buf = ByteArray(8192)
            try {
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (bytes.size() < maxBytes) {
                        val room = maxBytes - bytes.size()
                        bytes.write(buf, 0, minOf(n, room))
                        if (n > room) truncatedFlag = true
                    } else {
                        truncatedFlag = true
                    }
                }
            } catch (_: Exception) {
                // Stream closed after process destroy/timeout.
            }
        }

        fun decoded(maxChars: Int): String =
            String(bytes.toByteArray(), Charsets.UTF_8).take(maxChars)
    }

    private fun service(): IShizukuService =
        IShizukuService.Stub.asInterface(ShizukuBinderWrapper(Shizuku.getBinder() ?: throw IllegalStateException("SHIZUKU_BINDER_NULL")))

    override suspend fun runShell(command: String, timeoutMs: Long): ShellExecResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        val timeout = timeoutMs.coerceIn(1_000L, ShellOutputLimits.MAX_TIMEOUT_MS)
        val st = rawStatus()
        if (!st.isReady) {
            return@withContext ShellExecResult(
                code = st.toErrorCode(), exitCode = -1, stdout = "", stderr = st.detail, message = st.detail,
            )
        }

        var process: IRemoteProcess? = null
        var stdoutPfdStream: InputStream? = null
        var stderrPfdStream: InputStream? = null
        try {
            val remote = service().newProcess(arrayOf("sh", "-c", command), null, null)
                ?: return@withContext ShellExecResult(
                    code = "SHIZUKU_DISCONNECTED", exitCode = -1, stdout = "", stderr = "Shizuku newProcess 返回空",
                    message = "Shizuku 进程创建失败（服务可能已掉线）",
                )
            process = remote
            val outStream = ParcelFileDescriptor.AutoCloseInputStream(remote.inputStream)
            val errStream = ParcelFileDescriptor.AutoCloseInputStream(remote.errorStream)
            stdoutPfdStream = outStream
            stderrPfdStream = errStream

            val outDrain = BoundedDrain(outStream, ShellOutputLimits.MAX_STDOUT_CHARS * 4).apply { isDaemon = true; start() }
            val errDrain = BoundedDrain(errStream, ShellOutputLimits.MAX_STDERR_CHARS * 4).apply { isDaemon = true; start() }

            // Non-blocking cooperative polling: never blocks coroutine thread on process.waitFor().
            val finished = withTimeoutOrNull(timeout) {
                while (remote.alive()) {
                    delay(40L)
                }
                true
            }

            if (finished != true) {
                runCatching { remote.destroy() }
                delay(80)
                runCatching { outStream.close() }
                runCatching { errStream.close() }
                outDrain.join(500L)
                errDrain.join(500L)
                return@withContext ShellExecResult(
                    code = "SHELL_TIMEOUT",
                    exitCode = -1,
                    stdout = outDrain.decoded(ShellOutputLimits.MAX_STDOUT_CHARS),
                    stderr = errDrain.decoded(ShellOutputLimits.MAX_STDERR_CHARS),
                    message = "命令超过 ${timeout}ms 未完成，已销毁 Shizuku 子进程",
                    timedOut = true,
                    stdoutTruncated = outDrain.truncatedFlag,
                    stderrTruncated = errDrain.truncatedFlag,
                    durationMs = System.currentTimeMillis() - start,
                )
            }

            outDrain.join(1_500L)
            errDrain.join(1_500L)
            val exit = runCatching { remote.exitValue() }.getOrDefault(0)
            return@withContext ShellExecResult(
                code = if (exit == 0) "OK" else "SHELL_EXIT_NONZERO",
                exitCode = exit,
                stdout = outDrain.decoded(ShellOutputLimits.MAX_STDOUT_CHARS),
                stderr = errDrain.decoded(ShellOutputLimits.MAX_STDERR_CHARS),
                stdoutTruncated = outDrain.truncatedFlag,
                stderrTruncated = errDrain.truncatedFlag,
                durationMs = System.currentTimeMillis() - start,
            )
        } catch (se: SecurityException) {
            return@withContext ShellExecResult(
                code = "SHIZUKU_PERMISSION_DENIED", exitCode = -1, stdout = "", stderr = se.message.orEmpty(),
                message = "Shizuku 权限被拒绝（用户可能撤销了授权）：${se.message}",
            )
        } catch (e: Exception) {
            return@withContext ShellExecResult(
                code = "SHIZUKU_EXEC_ERROR", exitCode = -1, stdout = "", stderr = e.message.orEmpty(),
                message = "Shizuku 执行异常（连接断开或 binder 死亡）：${e.message ?: e.javaClass.simpleName}",
            )
        } finally {
            runCatching { stdoutPfdStream?.close() }
            runCatching { stderrPfdStream?.close() }
            runCatching { if (process?.alive() == true) process?.destroy() }
        }
    }
}
