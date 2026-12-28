package com.deepseek.android.harness.remote

import com.deepseek.android.harness.data.SecretKeys
import com.deepseek.android.harness.data.SettingsRepository
import com.deepseek.android.harness.harness.RemoteCapability
import com.deepseek.android.harness.harness.RemoteEvent
import com.deepseek.android.harness.harness.RemoteTarget
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.ToolErrors
import kotlinx.coroutines.Job
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class WorkBuddyBlockReason(val label: String) {
    NOT_CONFIGURED("未配置控制面基址（待用户提供控制面凭证）"),
    TOKEN_MISSING("未配置鉴权凭证（待用户提供控制面凭证）"),
    AUTH_401("401 未授权"),
    AUTH_403("403 禁止访问"),
    NETWORK_ERROR("网络错误"),
    CONTROL_PLANE_UNVERIFIED("控制面契约未验证（待用户提供控制面凭证）"),
}

data class WorkBuddyStatus(
    val code: String,
    val reason: WorkBuddyBlockReason,
    val detail: String = "",
) {
    val blocked: Boolean get() = true
    fun uiText(): String = "WorkBuddy: BLOCKED (${reason.label}${if (detail.isBlank()) "" else " · $detail"})"
}

/**
 * Official-control-plane-only skeleton. No UI automation fallback is permitted.
 * Until the user supplies base URL + auth method + credential, BLOCKED is the expected state,
 * not a failure; end-to-end verification remains BLOCKED with reason "待用户提供控制面凭证".
 */
class WorkBuddyAdapter(
    private val settings: SettingsRepository,
    private val probe: suspend (baseUrl: String, authMode: String, token: String) -> Result<Unit> = ::defaultProbe,
) : RemoteTarget {
    override val id = "workbuddy"
    override val displayName = "WorkBuddy 控制面"
    override val enabled: Boolean get() = false

    @Volatile private var lastStatus = WorkBuddyStatus("WORKBUDDY_NOT_CONFIGURED", WorkBuddyBlockReason.NOT_CONFIGURED)

    suspend fun status(): WorkBuddyStatus {
        val s = settings.load()
        val baseUrl = s.workbuddyBaseUrl.trim()
        val authMode = s.workbuddyAuthMode.trim().uppercase()
        val token = settings.getSecret(SecretKeys.WORKBUDDY_TOKEN)
        val code = when {
            baseUrl.isEmpty() -> "WORKBUDDY_NOT_CONFIGURED" to WorkBuddyBlockReason.NOT_CONFIGURED
            authMode == "BEARER" && token.isBlank() -> "WORKBUDDY_TOKEN_MISSING" to WorkBuddyBlockReason.TOKEN_MISSING
            !baseUrl.startsWith("https://") && !PrivateIpPolicy.isRfc1918(baseUrl.substringAfter("://").substringBefore("/").substringBefore(":")) ->
                "WORKBUDDY_NON_PRIVATE_HTTP" to WorkBuddyBlockReason.NETWORK_ERROR
            else -> null
        }
        if (code != null) {
            return WorkBuddyStatus(code.first, code.second).also { lastStatus = it }
        }
        val result = probe(baseUrl, authMode, token)
        val status = result.fold(
            onSuccess = { WorkBuddyStatus("WORKBUDDY_CONTROL_PLANE_UNVERIFIED", WorkBuddyBlockReason.CONTROL_PLANE_UNVERIFIED) },
            onFailure = { e ->
                val c = e.message.orEmpty()
                when {
                    c == "401" || c == "HTTP_401" -> WorkBuddyStatus("WORKBUDDY_HTTP_401", WorkBuddyBlockReason.AUTH_401)
                    c == "403" || c == "HTTP_403" -> WorkBuddyStatus("WORKBUDDY_HTTP_403", WorkBuddyBlockReason.AUTH_403)
                    else -> WorkBuddyStatus(
                        "WORKBUDDY_NETWORK_ERROR",
                        WorkBuddyBlockReason.NETWORK_ERROR,
                        SecretRedactor.redact(c, token),
                    )
                }
            },
        )
        return status.also { lastStatus = it }
    }

    fun uiStatus(): String = lastStatus.uiText()

    override suspend fun capabilities(): Result<List<RemoteCapability>> =
        Result.failure(IllegalStateException(status().code))

    override suspend fun invoke(call: ToolCallSpec): JSONObject {
        val st = status()
        return ToolErrors.error(st.code, st.reason.label)
    }

    override fun subscribeEvents(onEvent: (RemoteEvent) -> Unit): Job? = null

    /** No tools are exposed while BLOCKED. */
    suspend fun toolDefinitions(): Result<List<ToolDefinition>> {
        status()
        return Result.success(emptyList())
    }

    companion object {
        private val http = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .build()

        suspend fun defaultProbe(baseUrl: String, authMode: String, token: String): Result<Unit> = runCatching {
            val req = Request.Builder().url(baseUrl.trimEnd('/') + "/status").apply {
                if (authMode == "BEARER") header("Authorization", "Bearer $token")
            }.get().build()
            try {
                http.newCall(req).execute().use { resp ->
                    when (resp.code) {
                        401 -> throw IllegalStateException("401")
                        403 -> throw IllegalStateException("403")
                        !in 200..299 -> throw IllegalStateException("HTTP_${resp.code}")
                    }
                }
            } catch (e: IOException) {
                throw IllegalStateException("NETWORK_ERROR: ${e.message}", e)
            }
            Unit
        }
    }
}
