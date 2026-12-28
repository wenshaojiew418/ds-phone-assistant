package com.deepseek.android.harness.remote

import com.deepseek.android.harness.harness.RemoteCapability
import com.deepseek.android.harness.harness.RemoteEvent
import com.deepseek.android.harness.harness.ToolCallSpec
import com.deepseek.android.harness.harness.ToolErrors
import kotlinx.coroutines.Job
import okhttp3.Call
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class RelayAuthException(val code: String = "RELAY_AUTH_FAILED") : Exception(code)
class RelayPolicyException(val code: String = "RELAY_NON_PRIVATE_CONNECTION") : Exception(code)

interface RelayTransport : Closeable {
    suspend fun getCapabilities(token: String): Result<List<RemoteCapability>>
    suspend fun invoke(token: String, call: ToolCallSpec): JSONObject
    fun subscribeEvents(token: String, onEvent: (RemoteEvent) -> Unit): Job?
}

/**
 * HTTP/WS transport for the LAN PC relay. Cleartext only reaches PrivateIpPolicy.RELAY_HOST_ALIAS,
 * whose DNS is pinned to the validated RFC1918 address. The actual connected socket IP is checked
 * by EventListener.connectEnd and again on the HTTP response before the body is read.
 * 401/403 fail closed (no retry, no downgrade). DNS rebinding between check and use is a known v1 limitation.
 */
class OkHttpRelayTransport(
    private val pinnedIp: String,
    private val port: Int,
    private val ipAllowed: (String) -> Boolean = PrivateIpPolicy::isRfc1918,
    http: OkHttpClient? = null,
) : RelayTransport {
    private val baseUrl = "http://${PrivateIpPolicy.RELAY_HOST_ALIAS}:$port"
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val http: OkHttpClient = http ?: OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                if (hostname == PrivateIpPolicy.RELAY_HOST_ALIAS) listOf(InetAddress.getByName(pinnedIp))
                else Dns.SYSTEM.lookup(hostname)
        })
        .eventListener(object : EventListener() {
            override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) {
                val addr = inetSocketAddress.address.hostAddress.orEmpty()
                if (!ipAllowed(addr)) call.cancel()
            }
        })
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(35, TimeUnit.SECONDS)
        .build()
    private var socket: WebSocket? = null
    @Volatile private var lastWsToken: String = ""

    fun eventsUrl(token: String): String = "$baseUrl/events?token=${URLEncoder.encode(token, "UTF-8")}"

    /** Safe string for logs/error reports; never contains raw token or full WS URL. */
    fun redactedEventsUrl(): String = SecretRedactor.redactUrl(eventsUrl(lastWsToken))

    override suspend fun getCapabilities(token: String): Result<List<RemoteCapability>> = runCatching {
        val body = execute(Request.Builder().url("$baseUrl/capabilities").header("Authorization", "Bearer $token").get().build(), token)
        val arr = body.optJSONArray("tools")
            ?: return Result.failure(IllegalStateException("RELAY_INVALID_CAPABILITIES"))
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

    override suspend fun invoke(token: String, call: ToolCallSpec): JSONObject {
        val payload = JSONObject().apply {
            put("id", call.id)
            put("tool", call.name)
            put("arguments", runCatching { JSONObject(call.arguments.ifBlank { "{}" }) }.getOrDefault(JSONObject()))
        }
        return try {
            val request = Request.Builder()
                .url("$baseUrl/invoke")
                .header("Authorization", "Bearer $token")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            execute(request, token)
        } catch (e: RelayAuthException) {
            ToolErrors.error(e.code, "Relay rejected PSK token; failing closed")
        } catch (e: RelayPolicyException) {
            ToolErrors.error(e.code, "Connected IP is outside RFC1918; failing closed")
        } catch (e: Exception) {
            ToolErrors.error("RELAY_NETWORK_ERROR", SecretRedactor.redact(e.message ?: "relay request failed", token))
        }
    }

    /** OkHttp forbids Authorization on WebSocket upgrade; relay contract uses ?token= for WS only. */
    override fun subscribeEvents(token: String, onEvent: (RemoteEvent) -> Unit): Job? {
        socket?.cancel()
        lastWsToken = token
        val request = Request.Builder().url(eventsUrl(token)).build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val obj = JSONObject(text)
                    RemoteEvent(
                        type = obj.optString("type"),
                        toolCallId = obj.optString("toolCallId"),
                        payload = obj.optJSONObject("payload") ?: JSONObject(),
                    )
                }.onSuccess(onEvent)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                val detail = SecretRedactor.redact(
                    "WS_FAIL ${response?.code ?: "network"} ${t.message.orEmpty()}",
                    token,
                )
                onEvent(RemoteEvent(
                    type = "transport_error",
                    toolCallId = "",
                    payload = JSONObject().apply {
                        put("code", "RELAY_WS_ERROR")
                        put("message", detail)
                    },
                ))
            }
        })
        return null
    }

    override fun close() {
        socket?.cancel()
        http.dispatcher.executorService.shutdownNow()
        http.connectionPool.evictAll()
    }

    private fun execute(request: Request, token: String): JSONObject {
        if (!ipAllowed(pinnedIp)) throw RelayPolicyException()
        val response = try {
            http.newCall(request).execute()
        } catch (e: java.io.IOException) {
            if (!ipAllowed(pinnedIp)) throw RelayPolicyException()
            throw e
        }
        response.use {
            if (it.code == 401 || it.code == 403) throw RelayAuthException()
            val raw = runCatching { it.body?.string() }.getOrDefault("") ?: ""
            val body = runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrDefault(JSONObject())
            if (!it.isSuccessful) {
                throw IllegalStateException("RELAY_HTTP_${it.code}: ${SecretRedactor.redact(body.optString("message").orEmpty(), token)}")
            }
            return body
        }
    }
}
