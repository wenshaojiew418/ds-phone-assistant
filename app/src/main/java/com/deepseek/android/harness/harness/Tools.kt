package com.deepseek.android.harness.harness

import com.deepseek.android.harness.data.HarnessStore
import com.deepseek.android.harness.data.TodoEntity
import com.deepseek.android.harness.data.TodoStatus
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

const val TODO_LIMIT = 20

private fun schemaObj(fields: Map<String, Any>): JSONObject = JSONObject().apply {
    put("type", "object")
    put("properties", JSONObject().apply {
        fields.forEach { (k, v) -> put(k, v) }
    })
}

private val VALID_TODO_STATUS = setOf(
    TodoStatus.PENDING, TodoStatus.IN_PROGRESS, TodoStatus.DONE, TodoStatus.BLOCKED
)

fun buildToolRegistry(
    store: HarnessStore,
    now: () -> Long = System::currentTimeMillis,
    extraTools: List<ToolDefinition> = emptyList(),
): ToolRegistry {
    val readNotes = ToolDefinition(
        name = "read_notes",
        description = "Read all app-private notes. Read-only, no approval required.",
        parameters = schemaObj(emptyMap()),
        requiresApproval = false,
        execute = { _, _, _ ->
            val notes = store.readNotes()
            JSONObject().apply {
                put("ok", true)
                put("notes", JSONArray().apply {
                    notes.forEach { note ->
                        put(JSONObject().apply {
                            put("id", note.id)
                            put("title", note.title)
                            put("body", note.body)
                        })
                    }
                })
            }
        },
    )

    val writeNote = ToolDefinition(
        name = "write_note",
        description = "Create an app-private note. Requires explicit user approval.",
        parameters = JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("title", JSONObject().apply { put("type", "string"); put("description", "Note title") })
                put("body", JSONObject().apply { put("type", "string"); put("description", "Note body") })
            })
            put("required", JSONArray().put("title").put("body"))
        },
        requiresApproval = true,
        execute = { args, toolCallId, _ ->
            val title = args.optString("title")
            val body = args.optString("body")
            if (title.isBlank()) {
                ToolErrors.error("INVALID_ARGS", "title is required")
            } else {
                val note = store.writeNote(title, body, toolCallId, now())
                JSONObject().apply {
                    put("ok", true)
                    put("noteId", note.id)
                    put("title", note.title)
                }
            }
        },
    )

    val todoWrite = ToolDefinition(
        name = "todo_write",
        description = "Create or update the task todo list (max 20 items). Harness metadata, no approval required.",
        parameters = schemaObj(
            mapOf(
                "todos" to JSONObject().apply {
                    put("type", "array")
                    put("description", "New todo items")
                    put("items", schemaObj(mapOf(
                        "title" to JSONObject().apply { put("type", "string") },
                        "status" to JSONObject().apply {
                            put("type", "string")
                            put("enum", JSONArray().put(TodoStatus.PENDING).put(TodoStatus.IN_PROGRESS)
                                .put(TodoStatus.DONE).put(TodoStatus.BLOCKED))
                        },
                    )))
                },
                "updates" to JSONObject().apply {
                    put("type", "array")
                    put("description", "Status updates for existing todo ids")
                    put("items", schemaObj(mapOf(
                        "id" to JSONObject().apply { put("type", "string") },
                        "status" to JSONObject().apply {
                            put("type", "string")
                            put("enum", JSONArray().put(TodoStatus.PENDING).put(TodoStatus.IN_PROGRESS)
                                .put(TodoStatus.DONE).put(TodoStatus.BLOCKED))
                        },
                    )))
                },
            ),
        ),
        requiresApproval = false,
        execute = { args, _, sessionId ->
            val newTodos = args.optJSONArray("todos")
            val existingCount = store.countTodos(sessionId)
            val additions = newTodos?.length() ?: 0
            if (existingCount + additions > TODO_LIMIT) {
                ToolErrors.error("TODO_LIMIT_EXCEEDED", "Todo limit is $TODO_LIMIT")
            } else {
                val ts = now()
                val toUpsert = mutableListOf<TodoEntity>()
                if (newTodos != null) {
                    var index = existingCount
                    for (i in 0 until newTodos.length()) {
                        val item = newTodos.optJSONObject(i) ?: continue
                        val title = item.optString("title").trim()
                        if (title.isEmpty()) continue
                        val status = item.optString("status", TodoStatus.PENDING)
                        val validStatus = if (status in VALID_TODO_STATUS) status else TodoStatus.PENDING
                        toUpsert += TodoEntity(
                            id = UUID.randomUUID().toString(),
                            sessionId = sessionId,
                            stepIndex = index++,
                            title = title,
                            status = validStatus,
                            updatedAt = ts,
                        )
                    }
                }
                args.optJSONArray("updates")?.let { updates ->
                    val current = store.loadSnapshot(sessionId)?.todos.orEmpty().associateBy { it.id }
                    for (i in 0 until updates.length()) {
                        val u = updates.optJSONObject(i) ?: continue
                        val base = current[u.optString("id")] ?: continue
                        val status = u.optString("status")
                        if (status in VALID_TODO_STATUS) {
                            toUpsert += base.copy(status = status, updatedAt = ts)
                        }
                    }
                }
                if (toUpsert.isNotEmpty()) store.upsertTodos(toUpsert)
                JSONObject().apply {
                    put("ok", true)
                    put("count", store.countTodos(sessionId))
                }
            }
        },
    )

    return ToolRegistry(listOf(readNotes, writeNote, todoWrite, buildAskUserTool()) + extraTools)
}
