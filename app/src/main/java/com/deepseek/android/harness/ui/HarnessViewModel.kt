package com.deepseek.android.harness.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings as AndroidSettings
import android.view.accessibility.AccessibilityManager
import android.webkit.MimeTypeMap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.deepseek.android.harness.data.AndroidSettingsRepository
import com.deepseek.android.harness.data.AttachmentEntity
import com.deepseek.android.harness.data.DEFAULT_SYSTEM_PROMPT
import com.deepseek.android.harness.data.FileGrant
import com.deepseek.android.harness.data.HarnessDatabase
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.RoomHarnessStore
import com.deepseek.android.harness.data.SecretKeys
import com.deepseek.android.harness.harness.HarnessKernel
import com.deepseek.android.harness.harness.KernelState
import com.deepseek.android.harness.harness.ModelCapabilities
import com.deepseek.android.harness.files.AndroidSafBackend
import com.deepseek.android.harness.files.FileAccessManager
import com.deepseek.android.harness.files.buildFileAccessTools
import com.deepseek.android.harness.harness.buildToolRegistry
import com.deepseek.android.harness.llm.ConnectionTestResult
import com.deepseek.android.harness.llm.OkHttpDeepSeekClient
import com.deepseek.android.harness.phone.AccessibilityRuntime
import com.deepseek.android.harness.phone.AccessibilityStateCode
import com.deepseek.android.harness.phone.AccessibilityStatus
import com.deepseek.android.harness.phone.AccessibilityStatusResolver
import com.deepseek.android.harness.phone.AndroidAppLauncher
import com.deepseek.android.harness.phone.AndroidPhoneRuntimePlatform
import com.deepseek.android.harness.phone.NoopAppLauncher
import com.deepseek.android.harness.phone.OriginOsSettingsGuide
import com.deepseek.android.harness.phone.PendingPhoneApproval
import com.deepseek.android.harness.phone.PhoneActionBackendProvider
import com.deepseek.android.harness.phone.PhoneActionController
import com.deepseek.android.harness.phone.PhoneActionLifecycleListener
import com.deepseek.android.harness.phone.PhoneRuntimeActionHandler
import com.deepseek.android.harness.phone.PhoneRuntimeCoordinator
import com.deepseek.android.harness.phone.PhoneRuntimeRegistry
import com.deepseek.android.harness.phone.PhoneRuntimeSnapshot
import com.deepseek.android.harness.phone.PhoneToolRefresh
import com.deepseek.android.harness.phone.ShizukuBackend
import com.deepseek.android.harness.phone.buildPhoneActionTools
import com.deepseek.android.harness.phone.PhoneShellRegistry
import com.deepseek.android.harness.phone.ShellGatewayStatus
import com.deepseek.android.harness.phone.buildShizukuShellTool
import com.deepseek.android.harness.phone.buildShizukuPromptSegment
import com.deepseek.android.harness.files.buildGeneralPathTools
import com.deepseek.android.harness.remote.DoubaoAdapter
import com.deepseek.android.harness.remote.PcHarnessAdapter
import com.deepseek.android.harness.remote.WorkBuddyAdapter
import com.deepseek.android.harness.web.WebAccessManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID

const val MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024
const val MAX_ATTACHMENT_TEXT_CHARS = 8_000

data class Phase2Settings(
    val apiKey: String,
    val model: String,
    val limit: Int,
    val pcRelayHost: String = "",
    val pcRelayPort: Int = 8787,
    val pcRelayToken: String = "",
    val phoneComplianceAccepted: Boolean = false,
    val phoneAllowlist: Set<String> = emptySet(),
    val workbuddyBaseUrl: String = "",
    val workbuddyAuthMode: String = "",
    val workbuddyToken: String = "",
    val doubaoEnabled: Boolean = false,
    val doubaoProxyUrl: String = "",
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val appearance: String = "system",
    val internetEnabled: Boolean = false,
    val webProvider: String = "official",
    val webBaseUrl: String = "",
    val webKey: String = "",
    val thinkingEnabled: Boolean = true,
)

class HarnessViewModel(app: Application) : AndroidViewModel(app), PhoneRuntimeActionHandler {
    private val store = RoomHarnessStore(HarnessDatabase.build(app))
    val settingsRepo = AndroidSettingsRepository(app)
    private val llm = OkHttpDeepSeekClient()
    private val registry = buildToolRegistry(store)
    private val phoneProvider: PhoneActionBackendProvider = resolvePhoneProvider()
    private val phoneRuntimePlatform = AndroidPhoneRuntimePlatform(app)
    val phoneRuntime: PhoneRuntimeCoordinator = PhoneRuntimeCoordinator(phoneRuntimePlatform)

    /** Flavor-provided class name; play variant falls back to a disabled stub (no entry point). */
    private fun resolvePhoneProvider(): PhoneActionBackendProvider = runCatching {
        Class.forName("com.deepseek.android.harness.phone.SideloadPhoneActionBackendProvider")
            .getDeclaredConstructor().newInstance() as PhoneActionBackendProvider
    }.getOrElse {
        object : PhoneActionBackendProvider {
            override val enabled = false
            override fun backend(): com.deepseek.android.harness.phone.PhoneActionBackend = ShizukuBackend()
        }
    }
    val phoneEnabled: Boolean get() = phoneProvider.enabled
    val pcAdapter = PcHarnessAdapter(settingsRepo)
    val workbuddyAdapter = WorkBuddyAdapter(settingsRepo)
    val doubaoAdapter = DoubaoAdapter(settingsRepo)
    private val phoneController = PhoneActionController(
        store = store,
        settings = settingsRepo,
        backend = phoneProvider.backend(),
        appLauncher = if (phoneProvider.enabled) AndroidAppLauncher(app) else NoopAppLauncher(),
    )
    private val webManager = WebAccessManager(settingsRepo)
    private val kernel = HarnessKernel(store, settingsRepo, llm, registry, phoneRuntime = phoneRuntime)
    private val streamHaptics = StreamingHaptics(app)
    private val hapticGate = HapticThrottleGate()

    private val _ui = MutableStateFlow<KernelState?>(null)
    val ui: StateFlow<KernelState?> = _ui
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val _settings = MutableStateFlow<RuntimeSettings?>(null)
    val settings: StateFlow<RuntimeSettings?> = _settings
    private val _accessibilityEnabled = MutableStateFlow(false)
    val accessibilityEnabled: StateFlow<Boolean> = _accessibilityEnabled
    private val _accessibilityStatus = MutableStateFlow(
        AccessibilityStatus(AccessibilityStateCode.NOT_ENABLED, false, false, false),
    )
    val accessibilityStatus: StateFlow<AccessibilityStatus> = _accessibilityStatus
    private val _phoneRuntimeState = MutableStateFlow(PhoneRuntimeSnapshot())
    val phoneRuntimeState: StateFlow<PhoneRuntimeSnapshot> = _phoneRuntimeState
    private val _overlayPermGranted = MutableStateFlow(false)
    val overlayPermGranted: StateFlow<Boolean> = _overlayPermGranted
    private val _connectionTest = MutableStateFlow<ConnectionTestResult?>(null)
    val connectionTest: StateFlow<ConnectionTestResult?> = _connectionTest
    private val _testingConnection = MutableStateFlow(false)
    val testingConnection: StateFlow<Boolean> = _testingConnection
    private val _pcStatus = MutableStateFlow("电脑助手：未配置")
    val pcStatus: StateFlow<String> = _pcStatus
    private val _workbuddyStatus = MutableStateFlow("WorkBuddy 连接：未配置")
    val workbuddyStatus: StateFlow<String> = _workbuddyStatus
    private val _doubaoStatus = MutableStateFlow("豆包助手：未配置")
    val doubaoStatus: StateFlow<String> = _doubaoStatus
    private val _fileGrants = MutableStateFlow<List<FileGrant>>(emptyList())
    val fileGrants: StateFlow<List<FileGrant>> = _fileGrants
    private val _allFilesGranted = MutableStateFlow(false)
    val allFilesGranted: StateFlow<Boolean> = _allFilesGranted
    /** Only the sideloadOnly variant exposes the advanced all-files switch + permission. */
    val allFilesAccessAvailable: Boolean get() = phoneProvider.enabled
    private val fileManager: FileAccessManager by lazy {
        FileAccessManager(
            settings = settingsRepo,
            backend = AndroidSafBackend(getApplication<Application>().contentResolver),
            appFilesRoot = getApplication<Application>().filesDir,
            allFilesAccessAvailable = phoneProvider.enabled,
            allFilesAccessGranted = { _allFilesGranted.value },
            externalRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull(),
        )
    }
    private val _sessionVersion = MutableStateFlow(0)
    val sessionVersion: StateFlow<Int> = _sessionVersion
    private val _attachments = MutableStateFlow<List<AttachmentEntity>>(emptyList())
    val attachments: StateFlow<List<AttachmentEntity>> = _attachments
    private val _attachmentNotice = MutableStateFlow<String?>(null)
    val attachmentNotice: StateFlow<String?> = _attachmentNotice
    private var driving: Job? = null
    private var statusJob: Job? = null
    private val toolsMutex = Mutex()
    private var lastRemoteTools: List<com.deepseek.android.harness.harness.ToolDefinition> = emptyList()
    @Volatile private var isAppForeground: Boolean = true

    private val _shizukuStatus = MutableStateFlow<ShellGatewayStatus?>(null)
    val shizukuStatus: StateFlow<ShellGatewayStatus?> = _shizukuStatus

    init {
        phoneController.accessibilityStatusProvider = { computeAccessibilityStatus() }
        phoneController.lifecycleListener = object : PhoneActionLifecycleListener {
            override fun onPhoneToolStarted(sessionId: String) {
                phoneController.lastTargetPackage?.let { phoneRuntime.lastTargetPackage = it }
                phoneRuntime.onPhoneToolStarted(sessionId)
                _phoneRuntimeState.value = phoneRuntime.snapshot
            }
        }
        kernel.beforeUserSubmit = { refreshLocalAndPhoneTools() }
        kernel.beforeLlmRequest = { refreshLocalAndPhoneTools() }
        kernel.systemPromptSuffixProvider = {
            val st = computeAccessibilityStatus()
            val gw = if (phoneProvider.enabled) PhoneShellRegistry.gateway else null
            val shellStatus = if (gw != null) withTimeoutOrNull(1_500L) { runCatching { gw.status() }.getOrNull() } else null
            PhoneToolRefresh.systemPromptSegment(st, phoneEnabled, kernel.lastSubmittedUserText) +
                "\n" + buildShizukuPromptSegment(shellStatus, gw != null)
        }
        installShizukuGatewayIfSupported()
        PhoneRuntimeRegistry.handler = this
        phoneRuntime.onTaskStateChanged = { snap ->
            _phoneRuntimeState.value = snap
            _overlayPermGranted.value = phoneRuntimePlatform.canDrawOverlays()
        }
        _accessibilityStatus.value = computeAccessibilityStatus()
        _accessibilityEnabled.value = _accessibilityStatus.value.isReady
        _overlayPermGranted.value = phoneRuntimePlatform.canDrawOverlays()
        phoneRuntime.onOverlayPermissionChanged(_overlayPermGranted.value)
        _allFilesGranted.value = detectAllFilesGranted()
        viewModelScope.launch {
            _settings.value = settingsRepo.load()
            hapticGate.updateConfig(_settings.value?.streamingHapticsEnabled ?: true, _settings.value?.streamingHapticsIntensity ?: "light")
            _fileGrants.value = settingsRepo.listFileGrants()
            refreshLocalAndPhoneTools()
        }
        // React immediately when the AccessibilityService instance connects or disconnects.
        viewModelScope.launch {
            var lastGen = AccessibilityRuntime.boundGeneration.value
            AccessibilityRuntime.boundGeneration.collect { gen ->
                if (gen != lastGen) {
                    lastGen = gen
                    refreshLocalAndPhoneTools()
                }
            }
        }
        // Live progress from Room (including cross-App background FGS run) without waiting for whole turn to finish.
        viewModelScope.launch {
            while (true) {
                delay(800)
                if (driving?.isActive == true || phoneRuntime.snapshot.taskActive) {
                    runCatching { _ui.value = kernel.currentState() }
                }
            }
        }
        // While phone task runs, poll overlay permission lightly so returning from system settings updates promptly.
        viewModelScope.launch {
            while (true) {
                delay(1500)
                val granted = phoneRuntimePlatform.canDrawOverlays()
                if (granted != _overlayPermGranted.value) {
                    _overlayPermGranted.value = granted
                    phoneRuntime.onOverlayPermissionChanged(granted)
                    _phoneRuntimeState.value = phoneRuntime.snapshot
                }
            }
        }
    }

    fun isAccessibilityEnabled(): Boolean = _accessibilityEnabled.value

    fun refreshAccessibilityStatus() {
        val st = computeAccessibilityStatus()
        _accessibilityStatus.value = st
        _accessibilityEnabled.value = st.isReady
        val granted = phoneRuntimePlatform.canDrawOverlays()
        _overlayPermGranted.value = granted
        phoneRuntime.onOverlayPermissionChanged(granted)
        _phoneRuntimeState.value = phoneRuntime.snapshot
        viewModelScope.launch { refreshLocalAndPhoneTools() }
    }

    override fun onApproveRequested(toolCallId: String) {
        approve(toolCallId)
    }

    override fun onRejectRequested(toolCallId: String) {
        reject(toolCallId)
    }

    override fun onStopRequested() {
        stop()
    }

    override fun onCleared() {
        if (PhoneRuntimeRegistry.handler === this) PhoneRuntimeRegistry.handler = null
        stopStreamingHaptics()
        streamHaptics.close()
        phoneRuntime.onTaskEnded()
        super.onCleared()
    }

    private fun detectAllFilesGranted(): Boolean =
        phoneProvider.enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)

    fun refreshFileAccessStatus() {
        _allFilesGranted.value = detectAllFilesGranted()
        viewModelScope.launch { _fileGrants.value = settingsRepo.listFileGrants() }
    }

    private fun detectAccessibility(): Boolean = computeAccessibilityStatus().isReady

    /** Four-state truth: Settings enablement AND live onServiceConnected instance in this process. */
    private fun computeAccessibilityStatus(): AccessibilityStatus {
        if (!phoneProvider.enabled) {
            return AccessibilityStatus(AccessibilityStateCode.NOT_ENABLED, false, false, false)
        }
        val app = getApplication<Application>()
        val enabledInSettings = isServiceEnabledInSettings(app)
        val boundInstance = AccessibilityRuntime.connectedService
        val serviceBound = boundInstance != null &&
            boundInstance.javaClass.name.endsWith("HarnessAccessibilityService")
        val restricted = if (serviceBound) false else runCatching {
            OriginOsSettingsGuide.isRestrictedSettingsBlocked(app)
        }.getOrDefault(false)
        val result = AccessibilityStatusResolver.resolve(enabledInSettings, serviceBound, restricted)
        android.util.Log.i("A11yState", "enabled=$enabledInSettings bound=$serviceBound restricted=$restricted -> ${result.shortLabel}")
        return result
    }

    private fun isServiceEnabledInSettings(app: Application): Boolean {
        val amListEnabled = runCatching {
            val am = app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
            if (!am.isEnabled) false
            else am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).any { info ->
                val si = info.resolveInfo?.serviceInfo ?: return@any false
                si.packageName == app.packageName && si.name.endsWith("HarnessAccessibilityService")
            }
        }.getOrDefault(false)
        if (amListEnabled) return true
        return runCatching {
            val expected = ComponentName(app.packageName, "${app.packageName}.phone.HarnessAccessibilityService")
            val raw = AndroidSettings.Secure.getString(
                app.contentResolver, AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            raw.split(':').mapNotNull { ComponentName.unflattenFromString(it) }.any { it == expected }
        }.getOrDefault(false)
    }

    fun onForeground() {
        isAppForeground = true
        phoneRuntime.onAppForegroundChanged(true)
        phoneRuntime.onOverlayPermissionChanged(phoneRuntimePlatform.canDrawOverlays())
        _phoneRuntimeState.value = phoneRuntime.snapshot
        _overlayPermGranted.value = phoneRuntimePlatform.canDrawOverlays()
        val driverAlive = driving?.isActive == true
        statusJob?.cancel()
        statusJob = viewModelScope.launch {
            try {
                refreshAccessibilityStatus()
                _allFilesGranted.value = detectAllFilesGranted()
                _fileGrants.value = settingsRepo.listFileGrants()
                refreshTools()
                // Never cancel or reconcile-pause an in-flight cross-App PhoneAction driver on returning foreground.
                if (!driverAlive && driving?.isActive != true) {
                    _ui.value = kernel.start()
                } else {
                    _ui.value = kernel.currentState()
                }
                _settings.value = settingsRepo.load()
                refreshAttachments()
            } catch (e: CancellationException) {
                // Keep state intact.
            } catch (e: Exception) {
                publishState(kernel.reportUnexpectedError("FOREGROUND_REFRESH_FAILED", e.message))
            }
        }
    }

    /** Background/lock: keep PhoneAction turns running under FGS; pause ordinary foreground-only chat. */
    fun onBackground() {
        stopStreamingHaptics()
        isAppForeground = false
        phoneRuntime.onAppForegroundChanged(false)
        _phoneRuntimeState.value = phoneRuntime.snapshot
        val hasRunningTurn = driving?.isActive == true ||
            _ui.value?.snapshot?.session?.status == com.deepseek.android.harness.data.SessionStatus.RUNNING
        if (phoneRuntime.shouldKeepRunningInBackground(hasRunningTurn)) {
            // FGS is active and will keep agent loop + tool pipeline running while external App is foreground.
            return
        }
        driving?.cancel()
        viewModelScope.launch {
            runCatching {
                publishState(kernel.pauseFromBackground())
            }
        }
    }

    private suspend fun localBaseTools(): List<com.deepseek.android.harness.harness.ToolDefinition> {
        val generalPath = buildGeneralPathTools(
            fileManager,
            getApplication<Application>().filesDir,
            safDelete = { uri ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        android.provider.DocumentsContract.deleteDocument(
                            getApplication<Application>().contentResolver, android.net.Uri.parse(uri),
                        )
                    }.getOrDefault(false)
                }
            },
        )
        return buildToolRegistry(store).all + buildFileAccessTools(fileManager) + generalPath + webManager.buildTools()
    }

    private fun installShizukuGatewayIfSupported() {
        if (!phoneProvider.enabled) return
        runCatching {
            Class.forName("com.deepseek.android.harness.phone.shizuku.ShizukuShellGateway")
                .getMethod("install", android.content.Context::class.java)
                .invoke(null, getApplication<Application>())
        }
    }

    val shizukuSupported: Boolean get() = phoneProvider.enabled && PhoneShellRegistry.gateway != null

    fun refreshShizukuStatus() {
        val gw = if (phoneProvider.enabled) PhoneShellRegistry.gateway else null
        viewModelScope.launch {
            _shizukuStatus.value = if (gw == null) null else withTimeoutOrNull(2_000L) { runCatching { gw.status() }.getOrNull() }
        }
    }

    fun requestShizukuPermission() {
        val gw = PhoneShellRegistry.gateway ?: return
        viewModelScope.launch {
            gw.requestPermission()
            delay(1200)
            refreshShizukuStatus()
        }
    }

    private fun selectedPhoneTools(status: AccessibilityStatus) =
        PhoneToolRefresh.select(
            buildPhoneActionTools(phoneController) +
                (if (phoneProvider.enabled && PhoneShellRegistry.gateway != null) listOf(buildShizukuShellTool()) else emptyList()),
            status,
            phoneProvider.enabled,
        )

    /** Fast per-model-turn tool reload from live binding — never caches previous turn's phone tools. */
    private suspend fun refreshLocalAndPhoneTools() = toolsMutex.withLock {
        val st = computeAccessibilityStatus()
        _accessibilityStatus.value = st
        _accessibilityEnabled.value = st.isReady
        val phone = selectedPhoneTools(st)
        registry.replace(localBaseTools() + phone + lastRemoteTools)
    }

    private suspend fun refreshTools() {
        // Never hold toolsMutex across remote network I/O: unreachable PC/WorkBuddy relays must not block
        // live phone-tool reassembly or kernel.beforeLlmRequest.
        val st = computeAccessibilityStatus()
        _accessibilityStatus.value = st
        _accessibilityEnabled.value = st.isReady
        val base = localBaseTools()
        val phone = selectedPhoneTools(st)
        val pc = withTimeoutOrNull(2_500L) { pcAdapter.toolDefinitions() } ?: Result.failure(IllegalStateException("TIMEOUT"))
        val pcTools = pc.getOrElse {
            _pcStatus.value = "电脑助手：${friendlyRemoteState(it.message)}"
            emptyList()
        }
        if (pc.isSuccess) {
            _pcStatus.value = if (pc.getOrDefault(emptyList()).isEmpty()) "电脑助手：已连接，暂无可用能力"
            else "电脑助手：已连接"
        }
        _workbuddyStatus.value = "WorkBuddy 连接：${friendlyRemoteState(workbuddyAdapter.status().reason.name)}"
        val doubao = doubaoAdapter.status()
        _doubaoStatus.value = "豆包助手：${if (doubao.enabled) "已连接" else "未配置"}"
        val doubaoTools = withTimeoutOrNull(2_000L) { doubaoAdapter.toolDefinitions() }?.getOrDefault(emptyList()).orEmpty()
        lastRemoteTools = pcTools + doubaoTools
        toolsMutex.withLock {
            val freshPhone = selectedPhoneTools(computeAccessibilityStatus())
            registry.replace(base + freshPhone + lastRemoteTools)
        }
    }

    private fun friendlyRemoteState(raw: String?): String {
        val code = raw.orEmpty()
        return when {
            code.isBlank() || code.contains("NOT_CONFIGURED") || code.contains("MISSING") -> "未配置"
            code.contains("401") || code.contains("403") || code.contains("AUTH") || code.contains("TOKEN") -> "认证失败"
            code.contains("NON_PRIVATE") || code.contains("INVALID") -> "地址不可用"
            code.contains("DISABLED") -> "未启用"
            else -> "未连接"
        }
    }

    fun send(text: String, attachmentIds: List<String> = emptyList()) = runKernel { kernel.submit(text, attachmentIds) }
    fun setMode(mode: String) = runKernel { kernel.setMode(mode) }
    fun approve(toolCallId: String) = runKernel { kernel.approve(toolCallId) }
    fun reject(toolCallId: String) = runKernel { kernel.reject(toolCallId) }
    fun stop() = runKernel {
        stopStreamingHaptics()
        kernel.stop()
    }
    fun retry() = runKernel { kernel.retry() }
    fun resume() = runKernel { kernel.resume() }
    fun regenerate(acknowledgeSideEffects: Boolean = false) =
        runKernel { kernel.regenerate(acknowledgeSideEffects) }
    fun cancelRegenerateConfirmation() = runKernel { kernel.cancelRegenerateConfirmation() }
    fun refresh() = runKernel(interruptRunning = false) { kernel.currentState() }

    private fun publishState(state: KernelState) {
        _ui.value = state
        val runningTextStream = isAppForeground &&
            state.snapshot.session.status == com.deepseek.android.harness.data.SessionStatus.RUNNING &&
            state.pendingApprovals.isEmpty() && !state.riskPaused && state.lastError == null
        if (!runningTextStream) stopStreamingHaptics()
        val firstPhoneTrace = state.pendingApprovals.firstOrNull {
            it.source == "PHONE_ACTION" || it.name in setOf("open_app", "read_screen", "tap_node", "input_text", "global_action")
        }
        val pending: PendingPhoneApproval? = firstPhoneTrace?.let { tr ->
            val (target, action, pkg) = PhoneRuntimeCoordinator.Summary.format(
                tr.name, tr.argsJson, phoneController.lastTargetPackage ?: phoneRuntime.lastTargetPackage,
            )
            val isHigh = runCatching {
                com.deepseek.android.harness.harness.ToolRiskClassifier.assessTool(
                    tr.name, tr.source, org.json.JSONObject(tr.argsJson.ifBlank { "{}" }),
                ).level == com.deepseek.android.harness.harness.ToolRiskLevel.HIGH
            }.getOrDefault(false)
            PendingPhoneApproval(tr.id, tr.name, target, (if (isHigh) "【高风险】" else "") + action, pkg)
        }
        phoneRuntime.onTurnStatus(
            sessionId = state.snapshot.session.id,
            status = state.snapshot.session.status,
            pendingPhoneApproval = pending,
            riskPaused = state.riskPaused,
            phoneTaskHint = pending != null,
        )
        _phoneRuntimeState.value = phoneRuntime.snapshot
    }

    fun newSession() = runKernel { kernel.newSession() }
    fun switchSession(sessionId: String) = runKernel { kernel.switchSession(sessionId) }
    fun deleteSession(sessionId: String) = runKernel { kernel.deleteSession(sessionId) }
    fun clearAllSessions() = runKernel { kernel.clearAllSessions() }
    fun renameSession(sessionId: String, title: String) = runKernel { kernel.renameSession(sessionId, title) }
    fun clearRiskPause() = runKernel { kernel.clearRiskPause() }
    suspend fun sessions(query: String = "") = kernel.sessions(query)

    private suspend fun refreshAttachments() {
        val sid = _ui.value?.snapshot?.session?.id ?: kernel.currentState().snapshot.session.id
        _attachments.value = store.listAttachments(sid)
    }

    fun addChatAttachment(uri: Uri, requestedKind: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val app = getApplication<Application>()
                    val sid = _ui.value?.snapshot?.session?.id ?: kernel.currentState().snapshot.session.id
                    val resolver = app.contentResolver
                    var displayName = ""
                    var sizeHint: Long? = null
                    runCatching {
                        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                            if (c.moveToFirst()) {
                                if (!c.isNull(0)) displayName = c.getString(0).orEmpty()
                                if (!c.isNull(1)) sizeHint = c.getLong(1)
                            }
                        }
                    }
                    val mime = resolver.getType(uri).orEmpty().ifBlank {
                        val ext = displayName.substringAfterLast('.', "").lowercase()
                        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext).orEmpty()
                    }
                    if (displayName.isBlank()) {
                        displayName = if (requestedKind == "image" || mime.startsWith("image/")) "图片_${System.currentTimeMillis()}.jpg"
                        else "附件_${System.currentTimeMillis()}"
                    }
                    if ((sizeHint ?: 0L) > MAX_ATTACHMENT_BYTES) {
                        return@runCatching "附件太大，单个文件最多 8 MB"
                    }
                    val ext = displayName.substringAfterLast('.', "").lowercase().take(8).ifBlank {
                        when {
                            mime.contains("png") -> "png"
                            mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
                            mime.contains("webp") -> "webp"
                            else -> "bin"
                        }
                    }
                    val dir = File(app.filesDir, "chat_attachments").apply { mkdirs() }
                    val target = File(dir, "${UUID.randomUUID()}.$ext")
                    val bytes = resolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_ATTACHMENT_BYTES) return@use null
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                    if (bytes == null) {
                        target.delete()
                        return@runCatching "附件太大，单个文件最多 8 MB"
                    }
                    target.writeBytes(bytes)
                    val kind = if (requestedKind == "image" || mime.startsWith("image/")) "image" else "file"
                    val extracted = if (kind == "file") extractAttachmentText(bytes, displayName, mime) else null
                    store.upsertAttachment(
                        AttachmentEntity(
                            id = UUID.randomUUID().toString(),
                            sessionId = sid,
                            messageId = null,
                            kind = kind,
                            name = displayName.take(120),
                            mime = mime.ifBlank { if (kind == "image") "image/jpeg" else "application/octet-stream" },
                            size = bytes.size.toLong(),
                            localPath = target.absolutePath,
                            extractedText = extracted,
                            createdAt = System.currentTimeMillis(),
                        ),
                    )
                    null
                }.getOrElse { "添加附件失败：${it.message ?: "无法读取"}" }
            }
            _attachmentNotice.value = result
            refreshAttachments()
        }
    }

    private fun extractAttachmentText(bytes: ByteArray, name: String, mime: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase()
        val textLike = mime.startsWith("text/") || mime.contains("json") || mime.contains("xml") ||
            mime.contains("x-yaml") || mime.contains("javascript") ||
            ext in setOf("txt", "md", "markdown", "csv", "json", "xml", "yaml", "yml", "log", "kt", "java", "py", "js", "ts", "html", "css")
        if (!textLike) return null
        if (bytes.any { it == 0.toByte() }) return null
        val text = String(bytes, Charsets.UTF_8)
        return if (text.length > MAX_ATTACHMENT_TEXT_CHARS) text.take(MAX_ATTACHMENT_TEXT_CHARS) + "\n…（已截断）" else text
    }

    fun removeChatAttachment(id: String) {
        viewModelScope.launch {
            val sid = _ui.value?.snapshot?.session?.id ?: return@launch
            val att = store.listAttachments(sid).firstOrNull { it.id == id && it.messageId == null } ?: return@launch
            store.deleteAttachment(id)
            withContext(Dispatchers.IO) { runCatching { File(att.localPath).delete() } }
            refreshAttachments()
        }
    }

    fun clearAttachmentNotice() {
        _attachmentNotice.value = null
    }

    fun setInternetEnabled(enabled: Boolean) {
        viewModelScope.launch {
            val s = settingsRepo.load()
            settingsRepo.saveInternet(enabled, s.webSearchProvider, s.webSearchBaseUrl)
            _settings.value = settingsRepo.load()
            refreshTools()
        }
    }

    fun setThinkingEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.saveThinking(enabled)
            val s = settingsRepo.load()
            val official = s.baseUrlOverride.isBlank() || s.baseUrl.startsWith("https://api.deepseek.com")
            val resolved = ModelCapabilities.resolveModelForThinking(s.modelName, enabled, official)
            if (resolved != s.modelName) settingsRepo.saveModelName(resolved)
            _settings.value = settingsRepo.load()
        }
    }

    fun setAppearance(mode: String) {
        viewModelScope.launch {
            settingsRepo.saveAppearance(mode)
            _settings.value = settingsRepo.load()
        }
    }

    fun setApprovalMode(mode: String) {
        viewModelScope.launch {
            settingsRepo.saveApprovalMode(mode)
            _settings.value = settingsRepo.load()
        }
    }

    fun setTheme(color: String, followWallpaper: Boolean) {
        viewModelScope.launch {
            settingsRepo.saveTheme(color, followWallpaper)
            _settings.value = settingsRepo.load()
        }
    }

    fun setIconStyle(style: String) {
        viewModelScope.launch {
            settingsRepo.saveIconStyle(style)
            _settings.value = settingsRepo.load()
        }
    }

    fun setFontScalePreset(preset: String) {
        viewModelScope.launch {
            settingsRepo.saveFontScalePreset(preset)
            _settings.value = settingsRepo.load()
        }
    }

    fun setReduceMotion(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.saveReduceMotion(enabled)
            _settings.value = settingsRepo.load()
        }
    }

    fun setStreamingHaptics(enabled: Boolean, intensity: String = _settings.value?.streamingHapticsIntensity ?: "light") {
        viewModelScope.launch {
            settingsRepo.saveStreamingHaptics(enabled, intensity)
            _settings.value = settingsRepo.load()
            hapticGate.updateConfig(enabled, intensity)
            if (!enabled || intensity == "off") stopStreamingHaptics()
        }
    }

    fun stopStreamingHaptics() {
        hapticGate.reset()
        streamHaptics.stopNow()
    }

    /** Called only from live typewriter reveal of an actively streaming assistant message (never history/copy/TTS). */
    fun onTypewriterReveal(oldIndex: Int, newIndex: Int, fullText: String, isStreamingActive: Boolean) {
        val s = _settings.value ?: return
        hapticGate.updateConfig(s.streamingHapticsEnabled, s.streamingHapticsIntensity)
        val sessionOk = isAppForeground && isStreamingActive &&
            _ui.value?.snapshot?.session?.status == com.deepseek.android.harness.data.SessionStatus.RUNNING &&
            _ui.value?.pendingApprovals.isNullOrEmpty() && _ui.value?.riskPaused != true &&
            _ui.value?.lastError == null
        val pulse = hapticGate.onReveal(oldIndex, newIndex, fullText, canVibrate = sessionOk, nowMs = System.currentTimeMillis())
        if (pulse != null) streamHaptics.trigger(pulse)
    }

    /** Debounced auto-save from 基础 settings page: never cancels an in-flight stream or touches unrelated fields. */
    fun autoSaveBasic(apiKey: String, model: String, limit: Int, systemPrompt: String) {
        viewModelScope.launch {
            settingsRepo.saveApiKey(apiKey)
            if (model.isNotBlank()) settingsRepo.saveModelName(model.trim())
            settingsRepo.saveIterationLimit(limit.coerceIn(1, 16))
            settingsRepo.saveSystemPrompt(systemPrompt)
            _settings.value = settingsRepo.load()
        }
    }

    /** Debounced auto-save from 高级连接 page: never cancels chat or overwrites phone allowlist/approval settings. */
    fun autoSaveAdvanced(
        pcHost: String, pcPort: Int, pcToken: String,
        wbBaseUrl: String, wbAuthMode: String, wbToken: String,
        doubaoEnabled: Boolean, doubaoProxyUrl: String,
        webProvider: String, webBaseUrl: String, webKey: String,
    ) {
        viewModelScope.launch {
            settingsRepo.savePcRelay(pcHost, pcPort.coerceIn(1, 65535))
            if (pcToken.isNotBlank()) settingsRepo.saveSecret(SecretKeys.PC_RELAY_TOKEN, pcToken)
            settingsRepo.saveWorkbuddy(wbBaseUrl, wbAuthMode)
            if (wbToken.isNotBlank()) settingsRepo.saveSecret(SecretKeys.WORKBUDDY_TOKEN, wbToken)
            settingsRepo.saveDoubao(doubaoEnabled, doubaoProxyUrl)
            val current = settingsRepo.load()
            settingsRepo.saveInternet(current.internetEnabled, webProvider, webBaseUrl)
            if (webKey.isNotBlank()) settingsRepo.saveSecret(SecretKeys.WEB_SEARCH_KEY, webKey)
            _settings.value = settingsRepo.load()
        }
    }

    fun testConnection(apiKeyInput: String, modelInput: String) {
        if (_testingConnection.value) return
        viewModelScope.launch {
            _testingConnection.value = true
            _connectionTest.value = null
            try {
                val saved = settingsRepo.load()
                val key = apiKeyInput.trim().ifBlank { saved.apiKey }
                _connectionTest.value = llm.testConnection(
                    baseUrl = saved.baseUrl,
                    apiKey = key,
                    model = modelInput.trim().ifBlank { ModelCapabilities.DEFAULT_MODEL },
                )
            } catch (e: Exception) {
                _connectionTest.value = ConnectionTestResult(false, "ERROR", "测试失败，请稍后重试", e.message.orEmpty())
            } finally {
                _testingConnection.value = false
            }
        }
    }

    fun clearConnectionTest() {
        _connectionTest.value = null
    }

    fun saveSettings(input: Phase2Settings, onSaved: () -> Unit = {}) {
        driving?.cancel()
        viewModelScope.launch {
            llm.cancel()
            settingsRepo.saveApiKey(input.apiKey)
            settingsRepo.saveModelName(input.model)
            settingsRepo.saveIterationLimit(input.limit)
            settingsRepo.savePcRelay(input.pcRelayHost, input.pcRelayPort)
            if (input.pcRelayToken.isNotBlank()) settingsRepo.saveSecret(SecretKeys.PC_RELAY_TOKEN, input.pcRelayToken)
            settingsRepo.savePhoneComplianceAccepted(input.phoneComplianceAccepted)
            settingsRepo.savePhoneAllowlist(input.phoneAllowlist)
            settingsRepo.saveWorkbuddy(input.workbuddyBaseUrl, input.workbuddyAuthMode)
            if (input.workbuddyToken.isNotBlank()) {
                settingsRepo.saveSecret(SecretKeys.WORKBUDDY_TOKEN, input.workbuddyToken)
            }
            settingsRepo.saveDoubao(input.doubaoEnabled, input.doubaoProxyUrl)
            settingsRepo.saveSystemPrompt(input.systemPrompt)
            settingsRepo.saveAppearance(input.appearance)
            settingsRepo.saveThinking(input.thinkingEnabled)
            settingsRepo.saveInternet(input.internetEnabled, input.webProvider, input.webBaseUrl)
            if (input.webKey.isNotBlank()) settingsRepo.saveSecret(SecretKeys.WEB_SEARCH_KEY, input.webKey)
            refreshAccessibilityStatus()
            refreshTools()
            _settings.value = settingsRepo.load()
            _fileGrants.value = settingsRepo.listFileGrants()
            _ui.value = kernel.currentState()
            onSaved()
        }
    }

    fun saveApiKeyOnly(apiKey: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            if (apiKey.isNotBlank()) settingsRepo.saveApiKey(apiKey)
            _settings.value = settingsRepo.load()
            onDone()
        }
    }

    /** Save first-run progress (key + risk consent) without closing the guide when jumping to system settings. */
    fun saveOnboardingProgress(apiKey: String, acceptPhoneRisk: Boolean) {
        viewModelScope.launch {
            if (apiKey.isNotBlank()) settingsRepo.saveApiKey(apiKey)
            if (acceptPhoneRisk) settingsRepo.savePhoneComplianceAccepted(true)
            _settings.value = settingsRepo.load()
        }
    }

    fun setPhoneCompliance(accepted: Boolean) {
        viewModelScope.launch {
            settingsRepo.savePhoneComplianceAccepted(accepted)
            _settings.value = settingsRepo.load()
        }
    }

    fun addFileGrant(grant: FileGrant) {
        viewModelScope.launch {
            settingsRepo.addFileGrant(grant)
            _fileGrants.value = settingsRepo.listFileGrants()
        }
    }

    fun revokeFileGrant(uri: String) {
        viewModelScope.launch {
            settingsRepo.removeFileGrant(uri)
            runCatching {
                getApplication<Application>().contentResolver.releasePersistableUriPermission(
                    Uri.parse(uri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            _fileGrants.value = settingsRepo.listFileGrants()
        }
    }

    fun setAllFilesAccess(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.saveAllFilesAccess(enabled)
            _allFilesGranted.value = detectAllFilesGranted()
            _settings.value = settingsRepo.load()
        }
    }

    fun savePhoneAllowlistOnly(packages: Set<String>) {
        viewModelScope.launch {
            settingsRepo.savePhoneAllowlist(packages)
            refreshTools()
            _settings.value = settingsRepo.load()
        }
    }

    fun completeOnboarding(apiKey: String, acceptPhoneRisk: Boolean, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            if (apiKey.isNotBlank()) settingsRepo.saveApiKey(apiKey)
            if (acceptPhoneRisk) settingsRepo.savePhoneComplianceAccepted(true)
            settingsRepo.saveOnboardingDone(true)
            _settings.value = settingsRepo.load()
            refreshAccessibilityStatus()
            runCatching { refreshTools() }
            _ui.value = runCatching { kernel.start() }.getOrElse { kernel.currentState() }
            onDone()
        }
    }

    fun clearApiKey() {
        viewModelScope.launch {
            llm.cancel()
            settingsRepo.saveApiKey("")
            _settings.value = settingsRepo.load()
        }
    }

    fun resetSystemPrompt() {
        viewModelScope.launch {
            settingsRepo.saveSystemPrompt(DEFAULT_SYSTEM_PROMPT)
            _settings.value = settingsRepo.load()
        }
    }

    private val runToken = java.util.concurrent.atomic.AtomicLong(0L)

    private fun runKernel(interruptRunning: Boolean = true, block: suspend () -> KernelState) {
        if (!interruptRunning) {
            viewModelScope.launch {
                try {
                    publishState(block())
                } catch (_: Exception) {
                    // Non-blocking read refresh never disturbs active driver.
                }
            }
            return
        }
        val myToken = runToken.incrementAndGet()
        val previous = driving
        // Immediately switch UI to running/busy state so click never looks ignored or idle-with-leftover-state.
        _busy.value = true
        if (previous != null && previous.isActive) {
            llm.cancel()
            previous.cancel()
        }
        kernel.onUserTurnCommitted = { committed ->
            if (myToken == runToken.get()) publishState(committed)
        }
        driving = viewModelScope.launch {
            // Serialize single writer: never overlap a new turn with unwinding DB writes of an old turn.
            if (previous != null) {
                withTimeoutOrNull(4_000L) { previous.join() }
            }
            if (myToken != runToken.get()) return@launch
            _busy.value = true
            try {
                val result = block()
                if (myToken == runToken.get()) {
                    publishState(result)
                    _settings.value = settingsRepo.load()
                }
            } catch (e: CancellationException) {
                if (myToken == runToken.get()) {
                    withContext(NonCancellable) {
                        runCatching { publishState(kernel.currentState()) }
                    }
                }
            } catch (e: Exception) {
                // Any uncaught ViewModel/kernel boundary exception becomes a persisted ERROR bubble with retry.
                withContext(NonCancellable) {
                    if (myToken == runToken.get()) {
                        publishState(kernel.reportUnexpectedError("KERNEL_CALL_FAILED", e.message))
                    }
                }
            } finally {
                // Only the latest run token may clear busy or advance sessionVersion — stale jobs never reset a new turn's UI.
                if (myToken == runToken.get()) {
                    _busy.value = false
                    runCatching { refreshAttachments() }
                    _sessionVersion.value = _sessionVersion.value + 1
                }
            }
        }
    }
}
