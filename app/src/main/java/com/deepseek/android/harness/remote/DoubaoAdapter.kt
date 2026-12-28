package com.deepseek.android.harness.remote

import com.deepseek.android.harness.data.SettingsRepository
import com.deepseek.android.harness.harness.RemoteCapability
import com.deepseek.android.harness.harness.RemoteEvent
import com.deepseek.android.harness.harness.RemoteTarget
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.ToolErrors
import kotlinx.coroutines.Job
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.Closeable
import java.net.URI
import java.util.concurrent.TimeUnit

data class DoubaoStatus(val code: String, val enabled: Boolean, val uiText: String)

/** Default-disabled adapter for doubao2api via a user-built reverse proxy. */
class DoubaoAdapter(
    private val settings: SettingsRepository,
    private val transportFactory: (proxyUrl: String) -> RelayTransport = { OkHttpDoubaoTransport(it) },
) : RemoteTarget {
    override val id = "doubao"
    override val displayName = "豆包工作（doubao2api 代理）"
    @Volatile override var enabled: Boolean = false
        private set

    private var cachedUrl: String = ""
    private var cachedTransport: RelayTransport? = null

    suspend fun status(): DoubaoStatus {
        val s = settings.load()
        val url = s.doubaoProxyUrl.trim().trimEnd('/')
        val st = when {
            !s.doubaoEnabled -> DoubaoStatus("DOUBAO_DISABLED", false, "豆包代理: 未启用（默认禁用）")
            url.isEmpty() -> DoubaoStatus("DOUBAO_PROXY_MISSING", false, "豆包代理: BLOCKED (未配置代理地址)")
            !validProxyUrl(url) -> DoubaoStatus("DOUBAO_PROXY_INVALID", false, "豆包代理: BLOCKED (代理地址非法或非私有明文)")
            else -> DoubaoStatus("OK", true, "豆包代理: 已启用 (${URI(url).host})")
        }
        enabled = st.enabled
        return st
    }

    private fun validProxyUrl(url: String): Boolean = runCatching {
        val uri = URI(url)
        val host = uri.host.orEmpty()
        when (uri.scheme?.lowercase()) {
            "https" -> host.isNotBlank()
            "http" -> PrivateIpPolicy.isRfc1918(host)
            else -> false
        }
    }.getOrDefault(false)

    private fun transportFor(url: String): RelayTransport {
        if (url == cachedUrl) return cachedTransport!!
        cachedTransport?.close()
        cachedUrl = url
        return transportFactory(url).also { cachedTransport = it }
    }

    override suspend fun capabilities(): Result<List<RemoteCapability>> {
        val st = status()
        if (!st.enabled) return Result.failure(IllegalStateException(st.code))
        return transportFor(settings.load().doubaoProxyUrl.trim().trimEnd('/')).getCapabilities("")
    }

    override suspend fun invoke(call: ToolCallSpec): JSONObject {
        val st = status()
        if (!st.enabled) return ToolErrors.error(st.code, st.uiText)
        return transportFor(settings.load().doubaoProxyUrl.trim().trimEnd('/')).invoke("", call)
    }

    override fun subscribeEvents(onEvent: (RemoteEvent) -> Unit): Job? = null

    /** Same ToolPipeline approval middleware as every other remote target. */
    suspend fun toolDefinitions(): Result<List<ToolDefinition>> {
        if (!status().enabled) return Result.success(emptyList())
        return capabilities().map { list ->
            list.map { cap ->
            ToolDefinition(
                name = "remote_doubao_${cap.name}",
                description = "[$displayName] ${cap.description}",
                parameters = cap.parameters,
                requiresApproval = true,
                execute = { args, callId, _ ->
                    invoke(ToolCallSpec(callId, cap.name, args.toString()))
                },
                source = "REMOTE:doubao",
                targetLabel = displayName,
                approvalSummary = "豆包工作代理执行；参数已冻结，审批后不可修改",
            )
            }
        }
    }
}

/** Minimal local HTTP client for the user-configured doubao2api reverse proxy. */
class OkHttpDoubaoTransport(proxyUrl: String) : RelayTransport, Closeable {
    private val base = proxyUrl.trimEnd('/')
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .build()

    override suspend fun getCapabilities(token: String): Result<List<RemoteCapability>> = runCatching {
        val body = execute("$base/capabilities", null)
        val arr = body.optJSONArray("tools") ?: return Result.failure(IllegalStateException("DOUBAO_INVALID_CAPABILITIES"))
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = obj.optString("name")
            if (name.isBlank()) return@mapNotNull null
            RemoteCapability(
                name = name,
                description = obj.optString("description"),
                parameters = obj.optJSONObject("parameters") ?: JSONObject().apply { put("type", "object") },
            )
        }
    }

    override suspend fun invoke(token: String, call: ToolCallSpec): JSONObject = try {
        val payload = JSONObject().apply {
            put("id", call.id)
            put("tool", call.name)
            put("arguments", runCatching { JSONObject(call.arguments.ifBlank { "{}" }) }.getOrDefault(JSONObject()))
        }
        execute("$base/invoke", payload.toString().toRequestBody(jsonMedia))
    } catch (e: RelayAuthException) {
        ToolErrors.error(e.code, "Doubao proxy rejected credentials; failing closed")
    } catch (e: Exception) {
        ToolErrors.error("DOUBAO_NETWORK_ERROR", SecretRedactor.redact(e.message ?: "proxy request failed"))
    }

    override fun subscribeEvents(token: String, onEvent: (RemoteEvent) -> Unit): Job? = null

    override fun close() {
        http.dispatcher.executorService.shutdownNow()
        http.connectionPool.evictAll()
    }

    private fun execute(url: String, body: okhttp3.RequestBody?): JSONObject {
        val req = Request.Builder().url(url).apply {
            if (body != null) post(body) else get()
        }.build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw RelayAuthException("DOUBAO_HTTP_${resp.code}")
            val raw = runCatching { resp.body?.string() }.getOrDefault("") ?: ""
            val obj = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrDefault(JSONObject())
            if (!resp.isSuccessful) throw IllegalStateException("DOUBAO_HTTP_${resp.code}")
            return obj
        }
    }
}
