package com.deepseek.android.harness.harness

import org.json.JSONArray
import org.json.JSONObject

/** DSH-compatible ask_user_question schema/contract, rewritten natively. No side effects, no approval card. */
object AskUserContract {
    fun normalize(raw: JSONObject): Pair<JSONArray?, String?> {
        val arr = raw.optJSONArray("questions")
            ?: return null to "questions is required"
        if (arr.length() !in 1..4) return null to "questions must contain 1 to 4 items"
        val out = JSONArray()
        val seen = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: return null to "questions[$i] must be an object"
            val id = o.optString("id").trim()
            val question = o.optString("question").trim()
            if (id.isEmpty() || question.isEmpty()) return null to "questions[$i] requires non-empty id and question"
            if (!seen.add(id)) return null to "duplicate question id: $id"
            val optionsIn = o.optJSONArray("options")
            val optionsOut = JSONArray()
            if (optionsIn != null) {
                if (optionsIn.length() > 6) return null to "too many options for question $id"
                for (j in 0 until optionsIn.length()) {
                    val opt = optionsIn.optJSONObject(j) ?: continue
                    val label = opt.optString("label").trim()
                    if (label.isEmpty()) continue
                    optionsOut.put(JSONObject().apply {
                        put("label", label.take(80))
                        put("description", opt.optString("description").take(200))
                    })
                }
            }
            out.put(JSONObject().apply {
                put("id", id)
                put("question", question.take(300))
                put("header", o.optString("header").take(40))
                put("options", optionsOut)
                put("multi_select", o.optBoolean("multi_select", false))
            })
        }
        return out to null
    }

    fun resultFor(questions: JSONArray): JSONObject = JSONObject().apply {
        put("ok", true)
        put("questions", questions)
        put(
            "note",
            "Ask the user these questions concisely in Chinese and end this turn to wait for their answer. " +
                "If the user skips a question, continue without it and never treat skipping as permission.",
        )
    }
}

fun buildAskUserTool(): ToolDefinition {
    val optionSchema = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("label", JSONObject().put("type", "string").put("description", "Short option label"))
            put("description", JSONObject().put("type", "string").put("description", "Tradeoff or impact"))
        })
        put("required", JSONArray().put("label"))
    }
    val questionSchema = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("id", JSONObject().put("type", "string").put("description", "Stable question id echoed in answers"))
            put("question", JSONObject().put("type", "string").put("description", "Specific question to ask"))
            put("header", JSONObject().put("type", "string").put("description", "Optional short heading"))
            put("options", JSONObject().put("type", "array").put("items", optionSchema))
            put("multi_select", JSONObject().put("type", "boolean"))
        })
        put("required", JSONArray().put("id").put("question"))
    }
    return ToolDefinition(
        name = "ask_user_question",
        description = "Ask the user a concise question when you need confirmation, a choice, or missing information " +
            "before proceeding. User-facing terms only. After calling it, ask in plain Chinese and end your turn to " +
            "wait for the answer; never treat a skipped question as permission.",
        parameters = JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("questions", JSONObject().put("type", "array").put("items", questionSchema))
            })
            put("required", JSONArray().put("questions"))
        },
        requiresApproval = false,
        execute = { args, _, _ ->
            val (questions, error) = AskUserContract.normalize(args)
            if (error != null) ToolErrors.error("INVALID_ARGS", error) else AskUserContract.resultFor(questions!!)
        },
        source = "LOCAL",
        targetLabel = "向你确认",
        approvalSummary = "向你展示问题卡片",
    )
}
