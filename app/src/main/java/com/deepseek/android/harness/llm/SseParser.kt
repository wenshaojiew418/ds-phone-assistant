package com.deepseek.android.harness.llm

import com.deepseek.android.harness.harness.LlmReply
import com.deepseek.android.harness.harness.ToolCallSpec
import org.json.JSONArray
import org.json.JSONObject

/** Pure SSE accumulator; tolerates torn lines and truncated tails. */
class SseParser {
    private val pending = StringBuilder()
    val accumulator = Accumulator()
    @Volatile var sawDone: Boolean = false
        private set

    /** Feed raw characters from the network stream; returns true when [DONE] seen. */
    fun feed(chunk: String): Boolean {
        pending.append(chunk)
        var done = false
        while (true) {
            val nl = pending.indexOf('\n')
            if (nl < 0) break
            val rawLine = pending.substring(0, nl).trimEnd('\r')
            pending.delete(0, nl + 1)
            if (handleLine(rawLine)) {
                done = true
                sawDone = true
            }
        }
        return done
    }

    /** Discard any unterminated trailing fragment; return accumulated result. */
    fun finish(): LlmReply {
        pending.clear()
        return accumulator.result()
    }

    private fun handleLine(line: String): Boolean {
        if (line.isBlank() || line.startsWith(":")) return false
        val data = if (line.startsWith("data:")) line.removePrefix("data:").trim() else return false
        if (data == "[DONE]") return true
        val json = runCatching { JSONObject(data) }.getOrNull() ?: return false
        if (json.has("error")) {
            val err = json.optJSONObject("error")
            throw com.deepseek.android.harness.harness.LlmException(
                "STREAM_ERROR",
                err?.optString("message") ?: "stream error",
            )
        }
        accumulator.accept(json)
        return false
    }

    class Accumulator {
        private val content = StringBuilder()
        private val reasoning = StringBuilder()
        private val calls = LinkedHashMap<Int, MutableCall>()
        var finishReason: String? = null
            private set

        private class MutableCall(
            var id: String = "",
            var name: String = "",
            val arguments: StringBuilder = StringBuilder(),
        )

        fun accept(chunk: JSONObject) {
            val choices: JSONArray = chunk.optJSONArray("choices") ?: return
            for (i in 0 until choices.length()) {
                val choice = choices.optJSONObject(i) ?: continue
                val fr = choice.optString("finish_reason", "")
                if (!fr.isNullOrBlank() && fr != "null") finishReason = fr
                val delta = choice.optJSONObject("delta") ?: continue
                val text = delta.optString("content", "")
                if (!text.isNullOrEmpty() && text != "null") content.append(text)
                val thought = delta.optString("reasoning_content", "")
                if (!thought.isNullOrEmpty() && thought != "null") reasoning.append(thought)
                val toolCalls = delta.optJSONArray("tool_calls") ?: continue
                for (j in 0 until toolCalls.length()) {
                    val tc = toolCalls.optJSONObject(j) ?: continue
                    val index = tc.optInt("index", j)
                    val call = calls.getOrPut(index) { MutableCall() }
                    val newId = tc.optString("id", "")
                    if (!newId.isNullOrEmpty() && newId != "null") call.id = newId
                    val fn = tc.optJSONObject("function") ?: continue
                    val newName = fn.optString("name", "")
                    if (!newName.isNullOrEmpty() && newName != "null") call.name += newName
                    val args = fn.optString("arguments", "")
                    if (!args.isNullOrEmpty() && args != "null") call.arguments.append(args)
                }
            }
        }

        fun result(): LlmReply = LlmReply(
            content = content.toString(),
            toolCalls = calls.values
                .filter { it.id.isNotBlank() || it.name.isNotBlank() }
                .map { ToolCallSpec(it.id, it.name, it.arguments.toString()) },
            reasoningContent = reasoning.toString(),
        )
    }
}
