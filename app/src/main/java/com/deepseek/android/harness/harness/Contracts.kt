package com.deepseek.android.harness.harness

import org.json.JSONObject

data class ToolCallSpec(
    val id: String,
    val name: String,
    val arguments: String,
)

data class LlmReply(
    val content: String,
    val toolCalls: List<ToolCallSpec>,
    /** Chain-of-thought returned separately from content; never sent back in later requests. */
    val reasoningContent: String = "",
)

class LlmException(val code: String, message: String, cause: Throwable? = null) : Exception(message, cause)

/** Wire message in OpenAI-compatible format, already projected from durable storage. */
data class WireMessage(
    val role: String,
    val content: String? = null,
    val toolCalls: List<ToolCallSpec> = emptyList(),
    val toolCallId: String? = null,
    /** Multimodal user content blocks (text + image_url); when set, replaces plain string content. */
    val contentParts: org.json.JSONArray? = null,
    /** Passed back on assistant messages when thinking + tools are used (official DeepSeek requirement). */
    val reasoningContent: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("role", role)
        if (toolCallId != null) {
            put("tool_call_id", toolCallId)
            put("content", content ?: "")
        } else {
            if (contentParts != null) put("content", contentParts) else put("content", content ?: "")
            if (role == "assistant" && reasoningContent != null) put("reasoning_content", reasoningContent)
            if (toolCalls.isNotEmpty()) {
                put("tool_calls", org.json.JSONArray().apply {
                    toolCalls.forEach { call ->
                        put(JSONObject().apply {
                            put("id", call.id)
                            put("type", "function")
                            put("function", JSONObject().apply {
                                put("name", call.name)
                                put("arguments", call.arguments.ifBlank { "{}" })
                            })
                        })
                    }
                })
            }
        }
    }
}

interface LlmClient {
    /** Cancel the in-flight OkHttp call (foreground stop / background pause). */
    fun cancel()
    suspend fun streamChat(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<WireMessage>,
        tools: List<ToolDefinition>,
        onPartial: suspend (String) -> Unit,
        onReasoning: suspend (String) -> Unit = {},
        thinkingEnabled: Boolean = true,
    ): LlmReply
}

data class ToolDefinition(
    val name: String,
    val description: String,
    val parameters: JSONObject,
    /** true = side effect, requires explicit approval UI. */
    val requiresApproval: Boolean,
    val execute: suspend (args: JSONObject, toolCallId: String, sessionId: String) -> JSONObject,
    /** Trace provenance: LOCAL | REMOTE:<target> | PHONE_ACTION. */
    val source: String = "LOCAL",
    val targetLabel: String? = null,
    val approvalSummary: String? = null,
) {
    fun schema(): JSONObject = JSONObject().apply {
        put("type", "function")
        put("function", JSONObject().apply {
            put("name", name)
            put("description", description)
            put("parameters", parameters)
        })
    }
}

class ToolRegistry(definitions: List<ToolDefinition>) {
    @Volatile private var byName = definitions.associateBy { it.name }
    val all: List<ToolDefinition> get() = byName.values.toList()

    fun find(name: String): ToolDefinition? = byName[name]

    /** Replace the active tool set (e.g. after loading remote capabilities on foreground). */
    fun replace(definitions: List<ToolDefinition>) {
        byName = definitions.associateBy { it.name }
    }
}

object ToolErrors {
    fun error(code: String, message: String): JSONObject = JSONObject().apply {
        put("ok", false)
        put("code", code)
        put("message", message)
    }

    /** Unified approval denial across all local, remote and phone actions. */
    fun rejection(): JSONObject = JSONObject().apply {
        put("approved", false)
        put("code", "APPROVAL_REJECTED")
    }
}
