package com.deepseek.android.harness.data

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

private val Context.harnessDataStore: DataStore<Preferences> by preferencesDataStore("harness_settings")

private object Keys {
    val MODEL = stringPreferencesKey("model_name")
    val LIMIT = intPreferencesKey("iteration_limit")
    val BASE_URL_OVERRIDE = stringPreferencesKey("base_url_override")
    val PC_RELAY_HOST = stringPreferencesKey("pc_relay_host")
    val PC_RELAY_PORT = intPreferencesKey("pc_relay_port")
    val PHONE_ALLOWLIST = stringSetPreferencesKey("phone_allowlist")
    val PHONE_COMPLIANCE = booleanPreferencesKey("phone_compliance_accepted")
    val WORKBUDDY_BASE_URL = stringPreferencesKey("workbuddy_base_url")
    val WORKBUDDY_AUTH_MODE = stringPreferencesKey("workbuddy_auth_mode")
    val DOUBAO_ENABLED = booleanPreferencesKey("doubao_enabled")
    val DOUBAO_PROXY_URL = stringPreferencesKey("doubao_proxy_url")
    val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
    val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
    val APPEARANCE = stringPreferencesKey("appearance")
    val ALL_FILES_ACCESS = booleanPreferencesKey("all_files_access_enabled")
    val FILE_GRANTS = stringPreferencesKey("file_grants_json")
    val INTERNET_ENABLED = booleanPreferencesKey("internet_enabled")
    val WEB_PROVIDER = stringPreferencesKey("web_search_provider")
    val WEB_BASE_URL = stringPreferencesKey("web_search_base_url")
    val THINKING_ENABLED = booleanPreferencesKey("thinking_enabled")
    val APPROVAL_MODE = stringPreferencesKey("approval_mode")
    val THEME_COLOR = stringPreferencesKey("theme_color")
    val FOLLOW_WALLPAPER = booleanPreferencesKey("follow_wallpaper")
    val ICON_STYLE = stringPreferencesKey("icon_style")
    val FONT_SCALE_PRESET = stringPreferencesKey("font_scale_preset")
    val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
    val STREAM_HAPTICS_ENABLED = booleanPreferencesKey("stream_haptics_enabled")
    val STREAM_HAPTICS_INTENSITY = stringPreferencesKey("stream_haptics_intensity")
    val SESSION_ERRORS = stringPreferencesKey("session_errors_json")
}

class AndroidSettingsRepository(context: Context) : SettingsRepository {
    private val appContext = context.applicationContext
    private val dataStore = appContext.harnessDataStore
    private val securePrefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            appContext,
            "harness_secret_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override suspend fun load(): RuntimeSettings {
        var prefs = dataStore.data.first()
        if (prefs[Keys.SYSTEM_PROMPT] == null) {
            dataStore.edit { if (it[Keys.SYSTEM_PROMPT] == null) it[Keys.SYSTEM_PROMPT] = DEFAULT_SYSTEM_PROMPT }
            prefs = dataStore.data.first()
        }
        return RuntimeSettings(
            apiKey = securePrefs.getString("api_key", "").orEmpty(),
            modelName = prefs[Keys.MODEL]?.takeIf { it.isNotBlank() && it !in setOf("deepseek-chat", "deepseek-reasoner") } ?: "deepseek-flash",
            iterationLimit = (prefs[Keys.LIMIT] ?: 8).coerceIn(1, 16),
            baseUrlOverride = prefs[Keys.BASE_URL_OVERRIDE].orEmpty(),
            pcRelayHost = prefs[Keys.PC_RELAY_HOST].orEmpty(),
            pcRelayPort = (prefs[Keys.PC_RELAY_PORT] ?: 8787).coerceIn(1, 65535),
            phoneAllowlist = prefs[Keys.PHONE_ALLOWLIST].orEmpty(),
            phoneComplianceAccepted = prefs[Keys.PHONE_COMPLIANCE] ?: false,
            workbuddyBaseUrl = prefs[Keys.WORKBUDDY_BASE_URL].orEmpty(),
            workbuddyAuthMode = prefs[Keys.WORKBUDDY_AUTH_MODE].orEmpty(),
            doubaoEnabled = prefs[Keys.DOUBAO_ENABLED] ?: false,
            doubaoProxyUrl = prefs[Keys.DOUBAO_PROXY_URL].orEmpty(),
            systemPrompt = prefs[Keys.SYSTEM_PROMPT]?.takeIf { it.isNotBlank() } ?: DEFAULT_SYSTEM_PROMPT,
            onboardingDone = prefs[Keys.ONBOARDING_DONE] ?: false,
            appearance = prefs[Keys.APPEARANCE]?.takeIf { it in setOf("system", "light", "dark") } ?: "system",
            allFilesAccessEnabled = prefs[Keys.ALL_FILES_ACCESS] ?: false,
            internetEnabled = prefs[Keys.INTERNET_ENABLED] ?: false,
            webSearchProvider = prefs[Keys.WEB_PROVIDER]?.takeIf { it in setOf("official", "tavily", "serper", "searxng", "duckduckgo") } ?: "official",
            webSearchBaseUrl = prefs[Keys.WEB_BASE_URL].orEmpty(),
            thinkingEnabled = prefs[Keys.THINKING_ENABLED] ?: true,
            approvalMode = prefs[Keys.APPROVAL_MODE]?.takeIf { it in setOf("every_time", "sensitive_only", "trust") } ?: "every_time",
            themeColor = prefs[Keys.THEME_COLOR]?.takeIf { it in setOf("blue", "sky", "teal", "forest", "amber", "berry") } ?: "blue",
            followWallpaper = prefs[Keys.FOLLOW_WALLPAPER] ?: false,
            iconStyle = prefs[Keys.ICON_STYLE]?.takeIf { it in setOf("classic", "night", "light", "minimal") } ?: "classic",
            fontScalePreset = prefs[Keys.FONT_SCALE_PRESET]?.takeIf { it in setOf("compact", "standard", "large") } ?: "standard",
            reduceMotion = prefs[Keys.REDUCE_MOTION] ?: false,
            streamingHapticsEnabled = prefs[Keys.STREAM_HAPTICS_ENABLED] ?: true,
            streamingHapticsIntensity = prefs[Keys.STREAM_HAPTICS_INTENSITY]
                ?.takeIf { it in setOf("light", "medium", "follow_system", "off") } ?: "light",
        )
    }

    suspend fun saveBaseUrlOverride(url: String) {
        dataStore.edit { it[Keys.BASE_URL_OVERRIDE] = url.trim() }
    }

    override suspend fun saveApiKey(apiKey: String) {
        securePrefs.edit().putString("api_key", apiKey.trim()).apply()
    }

    override suspend fun saveModelName(modelName: String) {
        dataStore.edit { it[Keys.MODEL] = modelName.trim().ifBlank { "deepseek-flash" } }
    }

    override suspend fun saveIterationLimit(limit: Int) {
        dataStore.edit { it[Keys.LIMIT] = limit.coerceIn(1, 16) }
    }

    override suspend fun savePcRelay(host: String, port: Int) {
        dataStore.edit {
            it[Keys.PC_RELAY_HOST] = host.trim()
            it[Keys.PC_RELAY_PORT] = port.coerceIn(1, 65535)
        }
    }

    override suspend fun savePhoneAllowlist(packages: Set<String>) {
        dataStore.edit { it[Keys.PHONE_ALLOWLIST] = packages.map { p -> p.trim() }.filter { it.isNotEmpty() }.toSet() }
    }

    override suspend fun savePhoneComplianceAccepted(accepted: Boolean) {
        dataStore.edit { it[Keys.PHONE_COMPLIANCE] = accepted }
    }

    override suspend fun saveWorkbuddy(baseUrl: String, authMode: String) {
        dataStore.edit {
            it[Keys.WORKBUDDY_BASE_URL] = baseUrl.trim()
            it[Keys.WORKBUDDY_AUTH_MODE] = authMode.trim()
        }
    }

    override suspend fun saveDoubao(enabled: Boolean, proxyUrl: String) {
        dataStore.edit {
            it[Keys.DOUBAO_ENABLED] = enabled
            it[Keys.DOUBAO_PROXY_URL] = proxyUrl.trim()
        }
    }

    override suspend fun saveSystemPrompt(prompt: String) {
        dataStore.edit { it[Keys.SYSTEM_PROMPT] = prompt.trim().ifBlank { DEFAULT_SYSTEM_PROMPT } }
    }

    override suspend fun saveOnboardingDone(done: Boolean) {
        dataStore.edit { it[Keys.ONBOARDING_DONE] = done }
    }

    override suspend fun saveAppearance(mode: String) {
        dataStore.edit { it[Keys.APPEARANCE] = mode.takeIf { m -> m in setOf("system", "light", "dark") } ?: "system" }
    }

    override suspend fun saveAllFilesAccess(enabled: Boolean) {
        dataStore.edit { it[Keys.ALL_FILES_ACCESS] = enabled }
    }

    override suspend fun saveInternet(enabled: Boolean, provider: String, baseUrl: String) {
        dataStore.edit {
            it[Keys.INTERNET_ENABLED] = enabled
            it[Keys.WEB_PROVIDER] = provider.takeIf { p -> p in setOf("official", "tavily", "serper", "searxng", "duckduckgo") } ?: "official"
            it[Keys.WEB_BASE_URL] = baseUrl.trim()
        }
    }

    override suspend fun saveThinking(enabled: Boolean) {
        dataStore.edit { it[Keys.THINKING_ENABLED] = enabled }
    }

    override suspend fun saveApprovalMode(mode: String) {
        val normalized = mode.takeIf { it in setOf("every_time", "sensitive_only", "trust") } ?: "every_time"
        dataStore.edit { it[Keys.APPROVAL_MODE] = normalized }
    }

    override suspend fun saveTheme(color: String, followWallpaper: Boolean) {
        val c = color.takeIf { it in setOf("blue", "sky", "teal", "forest", "amber", "berry") } ?: "blue"
        dataStore.edit {
            it[Keys.THEME_COLOR] = c
            it[Keys.FOLLOW_WALLPAPER] = followWallpaper
        }
    }

    override suspend fun saveIconStyle(style: String) {
        val normalized = style.takeIf { it in setOf("classic", "night", "light", "minimal") } ?: "classic"
        dataStore.edit { it[Keys.ICON_STYLE] = normalized }
    }

    override suspend fun listFileGrants(): List<FileGrant> {
        val raw = dataStore.data.first()[Keys.FILE_GRANTS].orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val uri = o.optString("uri")
                if (uri.isBlank()) null else FileGrant(
                    uri = uri,
                    displayName = o.optString("displayName").ifBlank { uri },
                    isTree = o.optBoolean("isTree", false),
                    addedAt = o.optLong("addedAt", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    override suspend fun addFileGrant(grant: FileGrant) {
        val current = listFileGrants().filterNot { it.uri == grant.uri } + grant
        val json = JSONArray().apply {
            current.forEach { g ->
                put(JSONObject().apply {
                    put("uri", g.uri)
                    put("displayName", g.displayName)
                    put("isTree", g.isTree)
                    put("addedAt", g.addedAt)
                })
            }
        }.toString()
        dataStore.edit { it[Keys.FILE_GRANTS] = json }
    }

    override suspend fun removeFileGrant(uri: String) {
        val remaining = listFileGrants().filterNot { it.uri == uri }
        val json = JSONArray().apply {
            remaining.forEach { g ->
                put(JSONObject().apply {
                    put("uri", g.uri)
                    put("displayName", g.displayName)
                    put("isTree", g.isTree)
                    put("addedAt", g.addedAt)
                })
            }
        }.toString()
        dataStore.edit { it[Keys.FILE_GRANTS] = json }
    }

    override suspend fun getSecret(key: String): String = securePrefs.getString(key, "").orEmpty()

    override suspend fun saveSecret(key: String, value: String) {
        securePrefs.edit().putString(key, value.trim()).apply()
    }

    override suspend fun saveSessionError(sessionId: String, message: String?) {
        val raw = dataStore.data.first()[Keys.SESSION_ERRORS].orEmpty()
        val obj = runCatching { if (raw.isBlank()) JSONObject() else JSONObject(raw) }.getOrElse { JSONObject() }
        if (message.isNullOrBlank()) obj.remove(sessionId) else obj.put(sessionId, message.take(600))
        val next = obj.toString()
        dataStore.edit { it[Keys.SESSION_ERRORS] = next }
    }

    override suspend fun loadSessionError(sessionId: String): String? {
        val raw = dataStore.data.first()[Keys.SESSION_ERRORS].orEmpty()
        if (raw.isBlank()) return null
        return runCatching { JSONObject(raw).optString(sessionId).ifBlank { null } }.getOrNull()
    }

    override suspend fun saveFontScalePreset(preset: String) {
        dataStore.edit { it[Keys.FONT_SCALE_PRESET] = preset.takeIf { p -> p in setOf("compact", "standard", "large") } ?: "standard" }
    }

    override suspend fun saveReduceMotion(enabled: Boolean) {
        dataStore.edit { it[Keys.REDUCE_MOTION] = enabled }
    }

    override suspend fun saveStreamingHaptics(enabled: Boolean, intensity: String) {
        dataStore.edit {
            it[Keys.STREAM_HAPTICS_ENABLED] = enabled
            it[Keys.STREAM_HAPTICS_INTENSITY] = intensity.takeIf { v -> v in setOf("light", "medium", "follow_system", "off") } ?: "light"
        }
    }
}
