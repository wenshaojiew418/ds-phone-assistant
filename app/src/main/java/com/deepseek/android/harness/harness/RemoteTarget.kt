package com.deepseek.android.harness.harness

import kotlinx.coroutines.Job
import org.json.JSONObject

data class RemoteCapability(
    val name: String,
    val description: String,
    val parameters: JSONObject,
)

data class RemoteEvent(
    val type: String,
    val toolCallId: String,
    val payload: JSONObject,
)

/** Unified seam for remote targets. All capabilities pass through ToolPipeline approval. */
interface RemoteTarget {
    val id: String
    val displayName: String
    val enabled: Boolean
    suspend fun capabilities(): Result<List<RemoteCapability>>
    suspend fun invoke(call: ToolCallSpec): JSONObject
    fun subscribeEvents(onEvent: (RemoteEvent) -> Unit): Job?
}
