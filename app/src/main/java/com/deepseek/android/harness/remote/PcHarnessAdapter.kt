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
import org.json.JSONObject

class PcHarnessAdapter(
    private val settings: SettingsRepository,
    private val transportFactory: (host: String, port: Int) -> RelayTransport = { host, port ->
        OkHttpRelayTransport(host, port)
    },
) : RemoteTarget {
    override val id = "pc-harness"
    override val displayName = "电脑端 DeepSeek Harness"
    override val enabled: Boolean get() = cachedTransport != null

    private data class Config(val host: String, val port: Int, val token: String, val error: String? = null)
    private var cachedKey: String? = null
    private var cachedTransport: RelayTransport? = null
    @Volatile private var lastToken: String = ""

    private suspend fun config(): Config {
        val s = settings.load()
        val token = settings.getSecret(SecretKeys.PC_RELAY_TOKEN)
        lastToken = token
        val error = PrivateIpPolicy.validate(s.pcRelayHost, s.pcRelayPort)
            ?: if (token.isBlank()) "PC_RELAY_TOKEN_MISSING" else null
        return Config(s.pcRelayHost.trim(), s.pcRelayPort, token, error)
    }

    private fun transportFor(cfg: Config): RelayTransport {
        val key = "${cfg.host}:${cfg.port}"
        if (key == cachedKey) return cachedTransport!!
        cachedTransport?.close()
        cachedKey = key
        return transportFactory(cfg.host, cfg.port).also { cachedTransport = it }
    }

    suspend fun status(): Result<String> = runCatching {
        val cfg = config()
        cfg.error ?: "OK"
    }

    override suspend fun capabilities(): Result<List<RemoteCapability>> {
        val cfg = config()
        if (cfg.error != null) return Result.failure(IllegalStateException(cfg.error))
        return transportFor(cfg).getCapabilities(cfg.token)
    }

    override suspend fun invoke(call: ToolCallSpec): JSONObject {
        val cfg = config()
        if (cfg.error != null) return ToolErrors.error(cfg.error, "PC relay not ready")
        return transportFor(cfg).invoke(cfg.token, call)
    }

    override fun subscribeEvents(onEvent: (RemoteEvent) -> Unit): Job? {
        val transport = cachedTransport ?: return null
        if (lastToken.isBlank()) return null
        return transport.subscribeEvents(lastToken, onEvent)
    }

    /** Wrap relay capabilities into approval-guarded tool definitions sharing ToolPipeline. */
    suspend fun toolDefinitions(): Result<List<ToolDefinition>> = capabilities().map { list ->
        list.map { cap ->
            ToolDefinition(
                name = "remote_pc_${cap.name}",
                description = "[${displayName}] ${cap.description}",
                parameters = cap.parameters,
                requiresApproval = true,
                execute = { args, callId, _ ->
                    invoke(ToolCallSpec(callId, cap.name, args.toString()))
                },
                source = "REMOTE:pc-harness",
                targetLabel = displayName,
                approvalSummary = "远程工具在电脑端执行；参数已冻结，审批后不可修改",
            )
        }
    }
}
