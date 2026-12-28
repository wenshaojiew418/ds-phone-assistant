package com.deepseek.android.harness.llm

import com.deepseek.android.harness.harness.LlmClient
import com.deepseek.android.harness.harness.LlmException
import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.ToolDefinition
import com.deepseek.android.harness.harness.WireMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class ConnectionTestResult(
    val ok: Boolean,
    val code: String,
    val message: String,
    /** Raw HTTP/exception detail; only shown inside "查看详情". */
    val detail: String = "",
)

class OkHttpDeepSeekClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build(),
    private val testHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build(),
) : LlmClient {

    /** Tracks in-flight calls individually so an older stream's finally never clears/cancels a newer call. */
    private val activeCalls = java.util.concurrent.ConcurrentHashMap.newKeySet<okhttp3.Call>()
    private val cancelEpoch = java.util.concurrent.atomic.AtomicLong(0L)

    override fun cancel() {
        cancelEpoch.incrementAndGet()
        activeCalls.forEach { runCatching { it.cancel() } }
    }

    /** One very short non-streaming request used by Settings > 测试连接. */
    suspend fun testConnection(baseUrl: String, apiKey: String, model: String): ConnectionTestResult =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) {
                return@withContext ConnectionTestResult(
                    ok = false,
                    code = "NO_API_KEY",
                    message = "还没填 API Key，先填写后再测试",
                )
            }
            val body = JSONObject().apply {
                put("model", model.ifBlank { "deepseek-flash" })
                put("stream", false)
                put("max_tokens", 1)
                put("messages", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("content", "ping")
                }))
            }.toString()
            val request = Request.Builder()
                .url(baseUrl.trimEnd('/') + "/chat/completions")
                .header("Authorization", "Bearer ${apiKey.trim()}")
                .header("Accept", "application/json")
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            try {
                testHttp.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        ConnectionTestResult(true, "OK", "连接正常")
                    } else {
                        val raw = runCatching { response.body?.string() }.getOrNull().orEmpty()
                        val message = when (response.code) {
                            401, 403 -> "Key 无效，去 DeepSeek 开放平台检查"
                            404 -> "模型名不存在，请检查模型名称"
                            429 -> "请求太频繁，请稍后再试"
                            in 500..599 -> "DeepSeek 服务暂时不可用，请稍后再试"
                            else -> "连接失败，请检查设置"
                        }
                        ConnectionTestResult(
                            ok = false,
                            code = "HTTP_${response.code}",
                            message = message,
                            detail = "HTTP ${response.code}: ${raw.take(300)}",
                        )
                    }
                }
            } catch (e: SocketTimeoutException) {
                ConnectionTestResult(false, "TIMEOUT", "连接超时，请检查网络后重试", e.message.orEmpty())
            } catch (e: UnknownHostException) {
                ConnectionTestResult(false, "NETWORK_ERROR", "网络连接失败，请检查网络", e.message.orEmpty())
            } catch (e: IOException) {
                ConnectionTestResult(false, "NETWORK_ERROR", "网络连接失败，请检查网络", e.message.orEmpty())
            }
        }

    override suspend fun streamChat(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<WireMessage>,
        tools: List<ToolDefinition>,
        onPartial: suspend (String) -> Unit,
        onReasoning: suspend (String) -> Unit,
        thinkingEnabled: Boolean,
    ): LlmReply = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw LlmException("NO_API_KEY", "API Key not configured")

        val body = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put("thinking", JSONObject().put("type", if (thinkingEnabled) "enabled" else "disabled"))
            if (thinkingEnabled) put("reasoning_effort", "high")
            put("messages", JSONArray().apply { messages.forEach { put(it.toJson()) } })
            if (tools.isNotEmpty()) {
                put("tools", JSONArray().apply { tools.forEach { put(it.schema()) } })
                put("tool_choice", "auto")
            }
        }.toString()

        val url = baseUrl.trimEnd('/') + "/chat/completions"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "text/event-stream")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        val myCancelEpoch = cancelEpoch.get()
        val call = http.newCall(request)
        activeCalls.add(call)
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    val raw: String = runCatching { response.body?.string() }.getOrNull() ?: ""
                    val message = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    }.getOrNull() ?: "HTTP ${response.code}: ${raw.take(300)}"
                    throw LlmException("HTTP_ERROR", message)
                }
                val parser = SseParser()
                var lastEmit = 0L
                var lastReasonLen = 0
                var lastContentLen = 0
                val reader = response.body!!.charStream().buffered(8192)
                val buf = CharArray(4096)
                while (true) {
                    if (!coroutineContext.isActive) throw kotlinx.coroutines.CancellationException("LLM stream coroutine cancelled")
                    val read = try {
                        reader.read(buf)
                    } catch (e: IOException) {
                        if (!coroutineContext.isActive || (call.isCanceled() && cancelEpoch.get() != myCancelEpoch)) {
                            throw kotlinx.coroutines.CancellationException("LLM stream cancelled via client.cancel()").apply { initCause(e) }
                        }
                        throw e
                    }
                    if (read < 0) break
                    if (read == 0) continue
                    val done = parser.feed(String(buf, 0, read))
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 300L) {
                        val snapshot = parser.accumulator.result()
                        var emitted = false
                        if (snapshot.reasoningContent.length > lastReasonLen) {
                            onReasoning(snapshot.reasoningContent)
                            lastReasonLen = snapshot.reasoningContent.length
                            emitted = true
                        }
                        if (snapshot.content.length > lastContentLen) {
                            onPartial(snapshot.content)
                            lastContentLen = snapshot.content.length
                            emitted = true
                        }
                        if (emitted) lastEmit = now
                    }
                    if (done) break
                }
                val result = parser.finish()
                val finishReason = parser.accumulator.finishReason
                // Never let a blank / prematurely closed stream masquerade as a normal empty answer.
                if (result.content.isBlank() && result.toolCalls.isEmpty()) {
                    when {
                        finishReason == "length" -> throw LlmException("OUTPUT_TRUNCATED", "模型输出达到长度上限，未生成完整正文，请重试")
                        !parser.sawDone && finishReason == null -> throw LlmException("STREAM_INCOMPLETE", "连接提前关闭，未收到完整回复（SSE 结束标记缺失）")
                        result.reasoningContent.isBlank() -> throw LlmException("LLM_EMPTY_RESPONSE", "模型返回了空内容，请点击重试或换一种问法")
                    }
                }
                if (result.reasoningContent.length > lastReasonLen) onReasoning(result.reasoningContent)
                if (result.content.length > lastContentLen || result.content.isNotEmpty()) onPartial(result.content)
                result
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: LlmException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw LlmException("TIMEOUT", "stream timed out", e)
        } catch (e: UnknownHostException) {
            throw LlmException("NETWORK_ERROR", "host unreachable", e)
        } catch (e: IOException) {
            // Only an explicit cancel() on this call or a cancelled coroutine is CANCELLED; socket drops
            // containing words like "canceled" are real network failures and must surface an error bubble.
            if (!coroutineContext.isActive || (call.isCanceled() && cancelEpoch.get() != myCancelEpoch)) {
                throw kotlinx.coroutines.CancellationException("LLM call cancelled").apply { initCause(e) }
            }
            throw LlmException("NETWORK_ERROR", e.message ?: "network error", e)
        } finally {
            activeCalls.remove(call)
        }
    }
}
