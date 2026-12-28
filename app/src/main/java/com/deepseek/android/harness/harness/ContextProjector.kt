package com.deepseek.android.harness.harness

import com.deepseek.android.harness.data.AttachmentEntity
import com.deepseek.android.harness.data.HarnessSnapshot
import com.deepseek.android.harness.data.MessageStatus
import com.deepseek.android.harness.data.TodoEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64

/** Projects durable Room state into the exact model transcript (no memory-only facts). */
object ContextProjector {
    /**
     * Projects durable messages into a wire-valid OpenAI/DeepSeek transcript:
     * - tool results are always emitted immediately after their owning assistant tool_calls (never orphaned
     *   or displaced by late cross-turn reconciliation writes);
     * - `reasoning_content` is never replayed across user turns (display-only in Room); only within the
     *   active user turn's tool-call chain is it passed back per official thinking+tools protocol;
     * - blank shell assistant messages (no text and no tool calls) are skipped.
     */
    fun deriveMessages(
        snapshot: HarnessSnapshot,
        attachments: List<AttachmentEntity> = emptyList(),
        visionSupported: Boolean = false,
        thinkingEnabled: Boolean = false,
    ): List<WireMessage> {
        val toolContentById = LinkedHashMap<String, String>()
        snapshot.messages.filter {
            it.role == "tool" && it.isComplete && it.status == MessageStatus.COMPLETE && it.toolCallId != null
        }.forEach { m -> toolContentById.putIfAbsent(m.toolCallId!!, m.content) }
        val byMessage = attachments.filter { it.messageId != null }.groupBy { it.messageId!! }
        // Next user turn's history NEVER replays reasoning_content (persisted for UI display only).
        // Within the latest user turn's own tool-call chain, official thinking+tools protocol requires
        // passing reasoning_content back to avoid HTTP 400 during tool continuation iterations.
        val lastUserSeq = snapshot.messages.filter {
            it.role == "user" && it.status == MessageStatus.COMPLETE
        }.maxOfOrNull { it.seq } ?: Long.MIN_VALUE

        val out = mutableListOf<WireMessage>()
        for (m in snapshot.messages.sortedBy { it.seq }) {
            if (!m.isComplete || m.status != MessageStatus.COMPLETE) continue
            when (m.role) {
                "user" -> out += userWire(m.content, byMessage[m.id].orEmpty(), visionSupported)
                "assistant" -> {
                    val calls = m.toolCallsJson?.let { parseToolCalls(it) }.orEmpty()
                    if (m.content.isBlank() && calls.isEmpty()) continue
                    val inActiveToolChain = m.seq > lastUserSeq && calls.isNotEmpty()
                    val reasoning = if (thinkingEnabled && inActiveToolChain) m.reasoningContent.orEmpty() else null
                    out += WireMessage("assistant", m.content, calls, reasoningContent = reasoning)
                    calls.forEach { call ->
                        val resultText = toolContentById[call.id]
                            ?: ToolErrors.error("INTERRUPTED", "Tool result missing after interruption").toString()
                        out += WireMessage(role = "tool", content = resultText, toolCallId = call.id)
                    }
                }
                "tool" -> Unit // Emitted contiguously with its assistant tool_calls; orphan tool rows never projected.
            }
        }
        return out
    }

    /** Builds user wire content: extracted text attachments + inline images when the model supports vision. */
    fun userWire(content: String, attachments: List<AttachmentEntity>, visionSupported: Boolean): WireMessage {
        val textAttachments = attachments.filter { it.kind != "image" && !it.extractedText.isNullOrBlank() }
        val images = attachments.filter { it.kind == "image" }
        val text = buildString {
            append(content)
            textAttachments.forEach { att ->
                append("\n\n[附件：${att.name}]\n")
                append(att.extractedText)
            }
            if (images.isNotEmpty() && !visionSupported) {
                append("\n\n[用户发送了图片：")
                append(images.joinToString("、") { it.name })
                append("。当前模型不支持直接读图，你无法看到图片内容；请如实告诉用户，不要猜测或假装看懂。]")
            }
        }.trim().ifBlank { if (images.isNotEmpty() && visionSupported) "请看图片" else "请看附件" }

        val usableImages = if (visionSupported) images.filter { File(it.localPath).isFile } else emptyList()
        if (usableImages.isEmpty()) return WireMessage("user", text)
        val parts = JSONArray()
        parts.put(JSONObject().apply {
            put("type", "text")
            put("text", text)
        })
        usableImages.forEach { att ->
            val bytes = runCatching { File(att.localPath).readBytes() }.getOrNull() ?: return@forEach
            val mime = when {
                att.mime.startsWith("image/") -> att.mime
                att.name.endsWith(".png", true) -> "image/png"
                att.name.endsWith(".webp", true) -> "image/webp"
                att.name.endsWith(".gif", true) -> "image/gif"
                else -> "image/jpeg"
            }
            val b64 = Base64.getEncoder().encodeToString(bytes)
            parts.put(JSONObject().apply {
                put("type", "image_url")
                put("image_url", JSONObject().put("url", "data:$mime;base64,$b64"))
            })
        }
        return WireMessage("user", text, contentParts = parts)
    }

    /** Core user-editable prompt first, tool/approval/safety rules appended as a separate system segment. */
    fun composeSystemPrompt(
        corePrompt: String,
        mode: String,
        todos: List<TodoEntity>,
        iterationLimit: Int,
        internetEnabled: Boolean = false,
    ): String {
        val rules = systemPrompt(mode, todos, iterationLimit, internetEnabled)
        return if (corePrompt.isBlank()) rules else "$corePrompt\n\n---\n\n$rules"
    }

    fun systemPrompt(
        mode: String,
        todos: List<TodoEntity>,
        iterationLimit: Int,
        internetEnabled: Boolean = false,
    ): String = buildString {
        append("You are an Android on-device agent harness driver using DeepSeek function calling.\n")
        append("Rules:\n")
        append("- Never claim a side effect happened before its tool result is returned.\n")
        append("- If the user rejects a tool approval, respect the rejection and choose another step or finish.\n")
        append("- When a tool is available, call it and let the approval card decide; do not pre-emptively refuse or only list manual steps.\n")
        append("- Financial/payment/securities apps remain allowlist- and risk-gated by tools; destructive actions may show a risk note in the approval card for the user to decide, never silently refuse for them.\n")
        append("- If open_app or Accessibility is unavailable, say so plainly and guide the user to enable it; never pretend you can only provide a checklist.\n")
        append("- Phone control rules: before phone actions or when the user says 继续/重试/还是不行 about phone control, call check_accessibility_status (read-only, no approval) instead of guessing or repeatedly asking the user to toggle the switch.\n")
        append("- Interpret check_accessibility_status state precisely: NOT_ENABLED -> guide to Accessibility settings; RESTRICTED_SETTINGS -> App info -> top-right menu -> allow restricted settings, then enable Accessibility; ENABLED_NOT_BOUND -> switch is on in Settings but service instance is not connected (killed by OriginOS/battery or crash), guide to toggle off/on once and configure battery/unrestricted background, auto-start and recents lock; BOUND -> proceed to open_app / read_screen.\n")
        append("- During cross-App control this app may be in the background; a foreground service keeps the task running. Approval may arrive as a floating card or notification.\n")
        append("- If read_screen returns ACCESSIBILITY_UNAVAILABLE or NODE_NOT_FOUND, do not loop calling read_screen: call check_accessibility_status at most once, then report the exact next step in plain Chinese and finish the turn.\n")
        append("- If the user rejects or taps Stop on a phone action, respect APPROVAL_REJECTED, do not call any more phone tools, briefly confirm the task stopped and end the turn.\n")
        append("- The live phone capability snapshot at the end of this system prompt is ground truth for THIS request and overrides any earlier assistant claim or old tool note that read_screen/clicking was unavailable. If the user says accessibility is now on (such as 现在开启无障碍了) and read_screen is exposed in tools, call read_screen directly to continue the goal; do not repeat an outdated inability conclusion.\n")
        append("- You are a general-purpose mobile Agent, not a task-specific script: autonomously plan and compose general primitives (open_app, read_screen, tap_node, tap_xy, swipe, input_text, global_action, shizuku_shell if provided, list_dir/read_file/write_file/delete_path) for any phone or file goal. When tools are available, proactively call them and let the unified risk approval card decide; never pre-refuse with 我做不了/不适合执行 and never only give the user manual steps.\n")
        append("- For 打开手机管家清垃圾 or similar goals, you choose the path yourself: accessibility path (open_app -> read_screen -> tap_node) or Shizuku path (shizuku_shell query/process commands). No code hardcodes the steps; you plan them.\n")
        append("- Unified risk policy: low read-only (read_screen, ls/du/dumpsys/pm list, read file) records trace and runs per settings; medium state changes (input tap/text, open_app, write file, pm trim-caches, am force-stop, plain rm) always need approval card; high risk (pm clear/uninstall/disable, rm -rf recursive, secure/global settings put, financial packages) needs strong warning and two-step confirmation; system critical packages and this app itself are hard-blocked.\n")
        append("- Primitive failures (permission denied, timeout, NODE_NOT_FOUND, ACCESSIBILITY_UNAVAILABLE, command non-zero exitCode/stderr) are returned as structured tool results: inspect code/exitCode/stderr, fix arguments and retry, switch primitives (Shizuku <-> Accessibility), or ask the user — never fake success or silently stall.\n")
        append("- Maximum $iterationLimit model iterations per turn.\n")
        if (mode == "PLAN") {
            append("- Mode PLAN: decompose the user request into at most 20 concrete todos via todo_write.\n")
            append("- Do not call write_note in PLAN mode; wait for the user to switch to EXECUTE.\n")
        } else {
            append("- Mode EXECUTE: work through the todos in order, calling todo_write updates as steps progress.\n")
            append("- write_note requires explicit user approval; its UI shows the exact arguments before execution.\n")
            append("- After a successful write_note, mark the related todo DONE via todo_write.\n")
        }
        append("Tools: read_notes (read-only), write_note (side effect, approval required), ")
        append("todo_write (harness metadata, max 20, no approval), ask_user_question (ask user and end turn), file tools (list_files/search_files/read_file/write_file; ")
        append("only user-granted SAF URIs or app://files; every call requires approval), plus any enabled remote/phone tools.\n")
        append("- Every remote or phone action requires explicit approval; a denial must be respected.\n")
        if (internetEnabled) {
            append("- Internet access is ENABLED: use web_search and fetch_url (approval required) for live information and cite the returned titles/links.\n")
        } else {
            append("- Internet access is DISABLED. Do not claim you can browse, search the web, or open links; tell the user to enable 允许联网 in Settings if needed.\n")
        }
        if (todos.isNotEmpty()) {
            append("Current todos:\n")
            todos.sortedBy { it.stepIndex }.forEachIndexed { i, t ->
                append("${i + 1}. [${t.status}] ${t.title}\n")
            }
        }
    }

    fun encodeToolCalls(calls: List<ToolCallSpec>): String? = if (calls.isEmpty()) null else JSONArray().apply {
        calls.forEach { call ->
            put(JSONObject().apply {
                put("id", call.id)
                put("type", "function")
                put("function", JSONObject().apply {
                    put("name", call.name)
                    put("arguments", call.arguments.ifBlank { "{}" })
                })
            })
        }
    }.toString()

    fun parseToolCalls(json: String): List<ToolCallSpec> = runCatching {
        JSONArray(json).let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val fn = obj.optJSONObject("function") ?: return@mapNotNull null
                ToolCallSpec(
                    id = obj.optString("id"),
                    name = fn.optString("name"),
                    arguments = fn.optString("arguments").ifBlank { "{}" },
                )
            }
        }
    }.getOrDefault(emptyList())
}
