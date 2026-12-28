package com.deepseek.android.harness.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Create
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.app.NotificationManagerCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.deepseek.android.harness.data.AttachmentEntity
import com.deepseek.android.harness.data.DEFAULT_SYSTEM_PROMPT
import com.deepseek.android.harness.data.FileGrant
import com.deepseek.android.harness.data.HarnessSnapshot
import com.deepseek.android.harness.data.MessageEntity
import com.deepseek.android.harness.data.MessageStatus
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.data.SecretKeys
import com.deepseek.android.harness.data.SessionStatus
import com.deepseek.android.harness.data.SessionSummary
import com.deepseek.android.harness.data.TodoEntity
import com.deepseek.android.harness.data.TodoStatus
import com.deepseek.android.harness.data.ToolTraceEntity
import com.deepseek.android.harness.data.TraceState
import com.deepseek.android.harness.files.FileAccessPolicy
import com.deepseek.android.harness.files.queryDisplayName
import com.deepseek.android.harness.harness.ApprovalPolicy
import com.deepseek.android.harness.harness.ModelCapabilities
import com.deepseek.android.harness.harness.ToolRiskClassifier
import com.deepseek.android.harness.harness.ToolRiskLevel
import com.deepseek.android.harness.harness.KernelState
import com.deepseek.android.harness.llm.ConnectionTestResult
import com.deepseek.android.harness.phone.AppMatcher
import com.deepseek.android.harness.phone.AccessibilityStateCode
import com.deepseek.android.harness.phone.AccessibilityStatus
import com.deepseek.android.harness.phone.LaunchableApp
import com.deepseek.android.harness.phone.OriginOsSettingsGuide
import com.deepseek.android.harness.phone.PHONE_RISK_NOTICE
import com.deepseek.android.harness.phone.isFinancialPackage
import com.deepseek.android.harness.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val Spacing = 12.dp
private val Radius = 18.dp
private val CardRadius = 14.dp

private data class Suggestion(val title: String, val subtitle: String)

private val QuickSuggestions = listOf(
    Suggestion("读一下当前屏幕", "看看当前 App 上有什么"),
    Suggestion("写一条笔记", "把想法记在本机"),
    Suggestion("帮我整理计划", "拆成清晰的待办步骤"),
)

private sealed interface Route {
    data object Chat : Route
    data class Settings(val initialPage: SettingsPage = SettingsPage.Home) : Route
}

private sealed interface FeedItem {
    data class Chat(val message: MessageEntity) : FeedItem
    data class Tool(val trace: ToolTraceEntity, val resultContent: String?) : FeedItem
}

class MainActivity : ComponentActivity() {
    private val vm: HarnessViewModel by viewModels()
    private val debugSubmitRequests = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    private fun consumeDebugSubmit(i: Intent?) {
        val isDebuggable = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val text = i?.getStringExtra("debug_submit_text")
        if (isDebuggable && !text.isNullOrBlank()) {
            i.removeExtra("debug_submit_text")
            debugSubmitRequests.value = text
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeDebugSubmit(intent)
    }

    override fun onResume() {
        super.onResume()
        // Covers singleTop root task-brought-to-front path where AMS skips onNewIntent delivery.
        consumeDebugSubmit(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        val isDebuggable = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebuggable) {
            val holdMs = intent?.getLongExtra("debug_splash_ms", 0L) ?: 0L
            if (holdMs > 0L) {
                val until = System.currentTimeMillis() + holdMs.coerceAtMost(10_000L)
                splashScreen.setKeepOnScreenCondition { System.currentTimeMillis() < until }
            }
        }
        consumeDebugSubmit(intent)
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            // Debug-only E2E submit hook (guarded by FLAG_DEBUGGABLE; stripped from release behavior).
            LaunchedEffect(Unit) {
                debugSubmitRequests.collect { text ->
                    if (!text.isNullOrBlank()) {
                        debugSubmitRequests.value = null
                        delay(350)
                        vm.send(text)
                    }
                }
            }
            HarnessTheme(
                dynamicColor = false,
                appearance = settings?.appearance ?: "system",
                themeColor = settings?.themeColor ?: ThemePalettes.DEFAULT,
                followWallpaper = settings?.followWallpaper ?: false,
                fontScalePreset = settings?.fontScalePreset ?: "standard",
                reduceMotion = settings?.reduceMotion ?: false,
            ) {
                HarnessApp(vm, settings, this@MainActivity)
            }
        }
    }
}

@Composable
private fun HarnessApp(
    vm: HarnessViewModel,
    settings: RuntimeSettings?,
    lifecycleOwner: LifecycleOwner,
) {
    // Persist settings route across process/activity recreation (OriginOS background reclaim / rotation).
    var settingsPageName by rememberSaveable { mutableStateOf<String?>(null) }
    val route: Route = settingsPageName?.let { name ->
        val page = runCatching { SettingsPage.valueOf(name) }.getOrDefault(SettingsPage.Home)
        Route.Settings(page)
    } ?: Route.Chat
    val activity = (LocalContext.current as? Activity)

    DisposableEffect(vm, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.onForeground()
                Lifecycle.Event.ON_STOP -> vm.onBackground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Always-on outer safety net: never leave OnBackPressedDispatcher with zero enabled callbacks during
    // loading/recomposition (predictive back / gesture fallback would otherwise call Activity.finish()).
    // Inner handlers (composed later in SettingsRoute / ChatRoute / OnboardingScreen) sit higher on the stack.
    BackHandler(enabled = true) {
        when {
            route is Route.Settings -> settingsPageName = null
            else -> activity?.moveTaskToBack(true)
        }
    }

    when {
        settings == null -> Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                BrandLogo(48.dp)
                Spacer(Modifier.height(20.dp))
                Box(Modifier.width(160.dp)) { QuietSkeleton(compact = true) }
            }
        }
        !settings.onboardingDone -> OnboardingScreen(vm)
        route is Route.Settings -> SettingsRoute(
            vm = vm,
            initialPage = (route as Route.Settings).initialPage,
            onBack = { settingsPageName = null },
        )
        else -> ChatRoute(
            vm = vm,
            onOpenSettings = { settingsPageName = SettingsPage.Home.name },
            onOpenModelSettings = { settingsPageName = SettingsPage.Basic.name },
        )
    }
}

// ---------------------------------------------------------------------------
// First-run guide: step 1 API Key, step 2 Accessibility (both skippable).
// ---------------------------------------------------------------------------

@Composable
private fun OnboardingScreen(vm: HarnessViewModel) {
    val context = LocalContext.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val a11y by vm.accessibilityEnabled.collectAsStateWithLifecycle()
    var step by remember { mutableStateOf(1) }
    var apiKey by remember { mutableStateOf("") }
    var acceptRisk by remember { mutableStateOf(settings?.phoneComplianceAccepted == true) }
    val scope = rememberCoroutineScope()

    BackHandler(enabled = true) {
        if (step == 2) step = 1 else (context as? Activity)?.moveTaskToBack(true)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.MailOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
                }
                Spacer(Modifier.width(10.dp))
                Text("DS 手机助手", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                Text("${step} / 2", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(28.dp))

            if (step == 1) {
                Text("欢迎使用 DS 手机助手", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    "先填好 DeepSeek API Key，就可以开始中文对话。Key 只加密保存在这台手机上，不会写进日志或上传到别处。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(18.dp))
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("DeepSeek API Key") },
                    placeholder = { Text("sk-…") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "不填 API Key 无法开始对话。也可以稍后在「设置」里填写。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Spacer(Modifier.height(22.dp))
                Button(
                    onClick = {
                        vm.saveApiKeyOnly(apiKey)
                        step = 2
                    },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("下一步") }
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = { step = 2 },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("稍后填写") }
            } else {
                Text("开启无障碍权限", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(
                    "开启后，助手才能在你每次同意后查看当前屏幕、点击或输入文字来帮你操作 App。它不会在后台自动操作；任何操作前都会先弹出确认卡片。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(9.dp).background(
                                if (a11y) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                CircleShape,
                            ),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (a11y) "无障碍：已开启" else "无障碍：未开启",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                vm.saveOnboardingProgress(apiKey, acceptRisk)
                                context.startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
                            },
                            modifier = Modifier.semantics { contentDescription = "去系统设置开启无障碍" },
                        ) { Text(if (a11y) "去查看" else "去开启") }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("风险提示", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "手机操控可能触发第三方 App 的风控，存在账号受限风险；未经目标 App 授权的自动化也可能违反其服务条款。你可以跳过这一步，稍后在设置里开启。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = acceptRisk,
                        onCheckedChange = {
                            acceptRisk = it
                            vm.setPhoneCompliance(it)
                        },
                    )
                    Text(
                        "我已了解上述风险，并同意每次审批后再执行手机操作",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { vm.completeOnboarding(apiKey, acceptRisk) },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text(if (a11y) "完成，开始使用" else "稍后开启，先开始使用") }
                Spacer(Modifier.height(4.dp))
                TextButton(
                    onClick = { step = 1 },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("返回上一步") }
                Text(
                    "不开启无障碍也可以正常聊天、写笔记；只是不能操作手机上的其他 App。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Main chat shell.
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatRoute(
    vm: HarnessViewModel,
    onOpenSettings: () -> Unit,
    onOpenModelSettings: () -> Unit = onOpenSettings,
) {
    val state by vm.ui.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val sessionVersion by vm.sessionVersion.collectAsStateWithLifecycle()
    val attachments by vm.attachments.collectAsStateWithLifecycle()
    val attachmentNotice by vm.attachmentNotice.collectAsStateWithLifecycle()
    var input by remember { mutableStateOf("") }
    var historyQuery by remember { mutableStateOf("") }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var history by remember { mutableStateOf<List<SessionSummary>>(emptyList()) }
    var renameTarget by remember { mutableStateOf<SessionSummary?>(null) }
    var deleteTarget by remember { mutableStateOf<SessionSummary?>(null) }
    var confirmClearAll by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<MessageEntity?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }
    var editTick by remember { mutableStateOf(0) }
    val entryLengths = remember(sessionIdOrNull(state)) {
        state?.snapshot?.messages.orEmpty().associate { it.id to it.content.length }
    }
    val inputFocus = remember { FocusRequester() }
    val context = LocalContext.current
    val tts = remember { TtsReader(context) }
    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.addChatAttachment(uri, "image")
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.addChatAttachment(uri, "file")
    }
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                input = if (input.isBlank()) spoken else (input.trimEnd() + " " + spoken)
                editTick++
            }
        }
    }

    DisposableEffect(tts) {
        onDispose {
            tts.shutdown()
            vm.stopStreamingHaptics()
        }
    }
    LaunchedEffect(attachmentNotice) {
        val notice = attachmentNotice
        if (notice != null) {
            hint = notice
            vm.clearAttachmentNotice()
        }
    }
    LaunchedEffect(hint) {
        if (hint != null) {
            delay(1700)
            hint = null
        }
    }
    LaunchedEffect(editTick) {
        if (editTick > 0) runCatching { inputFocus.requestFocus() }
    }

    val snap = state?.snapshot
    val feed = remember(snap) { snap?.let { buildFeed(it) }.orEmpty() }
    val pending = state?.pendingApprovals.orEmpty()
    val lastAssistantId = remember(feed) {
        feed.filterIsInstance<FeedItem.Chat>().lastOrNull { it.message.role == "assistant" }?.message?.id
    }
    val pendingAttachments = remember(attachments) { attachments.filter { it.messageId == null } }
    val modelSupportsVision = ModelCapabilities.supportsVision(settings?.modelName ?: ModelCapabilities.DEFAULT_MODEL)
    val lastFeedChars = feed.lastOrNull().let {
        when (it) {
            is FeedItem.Chat -> it.message.content.length
            is FeedItem.Tool -> it.trace.updatedAt.hashCode()
            null -> 0
        }
    }
    val atBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            if (info.totalItemsCount == 0) true
            else listState.firstVisibleItemIndex + info.visibleItemsInfo.size >= info.totalItemsCount - 1
        }
    }

    LaunchedEffect(drawerState.isOpen, sessionVersion, snap?.session?.id, snap?.session?.updatedAt, historyQuery) {
        if (drawerState.isOpen) history = vm.sessions(historyQuery)
    }
    val lastUserMessageId = feed.filterIsInstance<FeedItem.Chat>()
        .lastOrNull { it.message.role == "user" }?.message?.id
    val nearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            if (info.totalItemsCount == 0) true
            else listState.firstVisibleItemIndex + info.visibleItemsInfo.size >= info.totalItemsCount - 2
        }
    }
    // Entering or restoring a session always lands at the newest messages (never at stale top items).
    LaunchedEffect(snap?.session?.id, feed.isNotEmpty()) {
        if (feed.isNotEmpty()) listState.scrollToItem(feed.lastIndex)
    }
    // User just sent a message: always reveal their bubble and subsequent error/assistant reply immediately.
    LaunchedEffect(lastUserMessageId) {
        if (lastUserMessageId != null && feed.isNotEmpty() && pending.isEmpty()) {
            listState.scrollToItem(feed.lastIndex)
            kotlinx.coroutines.delay(80)
            if (feed.isNotEmpty()) listState.scrollToItem(feed.lastIndex)
        }
    }
    LaunchedEffect(feed.size, pending.size, state?.lastError) {
        if (state?.lastError != null && feed.isNotEmpty()) {
            listState.scrollToItem(feed.lastIndex)
            kotlinx.coroutines.delay(100)
            if (feed.isNotEmpty()) listState.animateScrollToItem(feed.lastIndex)
        } else if (feed.isNotEmpty() && pending.isEmpty() && (atBottom || nearBottom)) {
            listState.animateScrollToItem(feed.lastIndex)
        }
    }
    LaunchedEffect(lastFeedChars) {
        if (feed.isNotEmpty() && pending.isEmpty() && (atBottom || nearBottom)) {
            listState.scrollToItem(feed.lastIndex)
        }
    }

    val session = snap?.session
    val phoneRuntimeState by vm.phoneRuntimeState.collectAsStateWithLifecycle()
    var showBackDuringRunDialog by remember { mutableStateOf(false) }
    val activity = context as? Activity
    LaunchedEffect(session?.id) { tts.stop() }
    val isRunning = busy || state?.driverRunning == true

    // Root chat back: close drawer/sheet -> prompt on active run -> otherwise move task to desktop (never kill process).
    BackHandler(enabled = true) {
        when (resolveBackAction(
            routeIsSettings = false,
            settingsSubPageOpen = false,
            drawerOpen = drawerState.isOpen,
            dialogOrSheetOpen = actionTarget != null || showBackDuringRunDialog,
            turnRunning = isRunning,
            pendingApprovalCount = pending.size,
        )) {
            BackAction.CLOSE_DRAWER -> scope.launch { drawerState.close() }
            BackAction.CLOSE_DIALOG_OR_SHEET -> {
                actionTarget = null
                showBackDuringRunDialog = false
            }
            BackAction.PROMPT_BACKGROUND_OR_CANCEL -> showBackDuringRunDialog = true
            BackAction.MINIMIZE_TO_DESKTOP -> activity?.moveTaskToBack(true)
            else -> Unit
        }
    }
    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }

    if (showBackDuringRunDialog) {
        AlertDialog(
            onDismissRequest = { showBackDuringRunDialog = false },
            title = { Text("任务仍在进行，如何处理？") },
            text = {
                Text(
                    if (phoneRuntimeState.taskActive) {
                        "手机操控前台服务正在运行。最小化后任务会在后台继续，审批可通过悬浮卡或通知完成；选择「停止任务」会立即结束本次手机操作并关闭前台服务。"
                    } else {
                        "当前回复还在生成或等待审批。最小化回桌面后普通对话会自动暂停保存，不会杀进程；也可以现在停止本轮生成。"
                    },
                )
            },
            confirmButton = {
                Button(onClick = {
                    showBackDuringRunDialog = false
                    activity?.moveTaskToBack(true)
                }) { Text("最小化到后台") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        showBackDuringRunDialog = false
                        vm.stop()
                    }) { Text("停止任务") }
                    Spacer(Modifier.width(8.dp))
                    TextButton(onClick = { showBackDuringRunDialog = false }) { Text("继续等待") }
                }
            },
        )
    }
    val showPausedBanner = session?.status == SessionStatus.PAUSED &&
        feed.isNotEmpty() && pending.isEmpty() && state?.riskPaused != true
    val knownPackage = remember(snap?.traces) {
        snap?.traces.orEmpty().sortedByDescending { it.updatedAt }.firstNotNullOfOrNull { trace ->
            val fromArgs = parseArgs(trace.argsJson).optString("packageName")
            if (fromArgs.isNotBlank()) fromArgs
            else if (trace.name == "read_screen") parseArgs(trace.resultJson.orEmpty()).optString("packageName").takeIf { it.isNotBlank() }
            else null
        }
    }
    val contextLong = feed.size >= 40 || feed.sumOf {
        when (it) {
            is FeedItem.Chat -> it.message.content.length
            is FeedItem.Tool -> 0
        }
    } >= 24_000

    Box(Modifier.fillMaxSize()) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.background,
                drawerTonalElevation = 0.dp,
            ) {
                val appear by animateFloatAsState(
                    targetValue = if (drawerState.isOpen) 1f else 0f,
                    animationSpec = if (LocalReduceMotion.current) tween(0) else tween(DsMotion.STRUCTURE_MS, easing = FastOutSlowInEasing),
                    label = "drawerAppear",
                )
                Box(Modifier.graphicsLayer {
                    alpha = appear
                    translationX = -18.dp.toPx() * (1f - appear)
                }) {
                HistoryDrawerContent(
                    history = history,
                    currentId = session?.id,
                    query = historyQuery,
                    onQueryChange = { historyQuery = it },
                    onNew = {
                        historyQuery = ""
                        scope.launch { drawerState.close() }
                        vm.newSession()
                    },
                    onOpen = { item ->
                        historyQuery = ""
                        scope.launch { drawerState.close() }
                        if (item.id != session?.id) vm.switchSession(item.id)
                    },
                    onRename = { renameTarget = it },
                    onDelete = { deleteTarget = it },
                    onClearAll = { confirmClearAll = true },
                    onClose = {
                        historyQuery = ""
                        scope.launch { drawerState.close() }
                    },
                )
                }
            }
        },
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize().imePadding(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0),
            topBar = {
                Column(Modifier.background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
                    TopAppBar(
                        title = { Text("DS 手机助手", style = MaterialTheme.typography.titleMedium, maxLines = 1) },
                        navigationIcon = {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier.semantics { contentDescription = "打开会话历史" },
                            ) { Icon(Icons.Outlined.Menu, contentDescription = null, modifier = Modifier.size(22.dp)) }
                        },
                        actions = {
                            IconButton(
                                onClick = {
                                    input = ""
                                    scope.launch { drawerState.close() }
                                    vm.newSession()
                                },
                                modifier = Modifier.semantics { contentDescription = "新建对话" },
                            ) { Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(22.dp)) }
                            IconButton(
                                onClick = onOpenSettings,
                                modifier = Modifier.semantics { contentDescription = "打开设置" },
                            ) { Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(22.dp)) }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                            scrolledContainerColor = MaterialTheme.colorScheme.background,
                        ),
                    )
                    Hairline()
                }
            },
            bottomBar = {
                ComposerBar(
                    input = input,
                    onInputChange = { input = it },
                    focusRequester = inputFocus,
                    mode = session?.mode ?: "EXECUTE",
                    modeEnabled = !isRunning && pending.isEmpty(),
                    onMode = { vm.setMode(it) },
                    thinkingEnabled = settings?.thinkingEnabled ?: true,
                    onToggleThinking = { vm.setThinkingEnabled(!(settings?.thinkingEnabled ?: true)) },
                    internetEnabled = settings?.internetEnabled == true,
                    onToggleInternet = { vm.setInternetEnabled(!(settings?.internetEnabled == true)) },
                    approvalMode = settings?.approvalMode ?: ApprovalPolicy.EVERY_TIME,
                    pendingAttachments = pendingAttachments,
                    modelSupportsVision = modelSupportsVision,
                    onRemoveAttachment = { vm.removeChatAttachment(it) },
                    onPickImage = { photoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onPickFile = { fileLauncher.launch(arrayOf("*/*")) },
                    onVoice = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "请说话…")
                        }
                        runCatching { voiceLauncher.launch(intent) }
                            .onFailure { hint = "当前设备没有可用的语音识别服务" }
                    },
                    running = isRunning,
                    paused = session?.status == SessionStatus.PAUSED,
                    blocked = pending.isNotEmpty() || state?.riskPaused == true,
                    onSend = {
                        val text = input.trim()
                        if (text.isNotBlank() || pendingAttachments.isNotEmpty()) {
                            val ids = pendingAttachments.map { it.id }
                            input = ""
                            vm.send(text, ids)
                        }
                    },
                    onStop = { vm.stop() },
                    onResume = { vm.resume() },
                )
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                val todos = snap?.todos.orEmpty()
                if (todos.isNotEmpty()) TodoPanel(todos)
                if (contextLong) {
                    ReminderBanner(
                        text = "上下文较长，建议新建对话",
                        action = "新建对话",
                        onAction = {
                            input = ""
                            vm.newSession()
                        },
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (feed.isEmpty() && pending.isEmpty() && state?.lastError == null) {
                        EmptyState(
                            needsApiKey = settings?.apiKey.isNullOrBlank(),
                            onPick = { input = it },
                            onOpenSettings = onOpenSettings,
                        )
                    } else {
                        val activeStreamingBubble = feed.filterIsInstance<FeedItem.Chat>().lastOrNull()?.message?.let {
                            !it.isComplete && it.status == MessageStatus.STREAMING
                        } == true
                        Box(Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            contentPadding = PaddingValues(vertical = 10.dp),
                        ) {
                            items(feed, key = {
                                when (it) {
                                    is FeedItem.Chat -> "m:" + it.message.id
                                    is FeedItem.Tool -> "t:" + it.trace.id
                                }
                            }) { item ->
                                when (item) {
                                    is FeedItem.Chat -> MessageBubble(
                                        msg = item.message,
                                        attachments = attachments.filter { it.messageId == item.message.id },
                                        modelSupportsVision = modelSupportsVision,
                                        highlightSentence = if (tts.speakingMessageId == item.message.id) tts.currentSentence else null,
                                        onLongPress = { actionTarget = it },
                                        thinkingEnabled = settings?.thinkingEnabled == true,
                                        sessionModel = session?.modelName ?: settings?.modelName.orEmpty(),
                                        onOpenModelSettings = onOpenModelSettings,
                                        entryLengths = entryLengths,
                                        onReveal = { oldIdx, newIdx, full, active ->
                                            vm.onTypewriterReveal(oldIdx, newIdx, full, active)
                                        },
                                    )
                                    is FeedItem.Tool -> ToolStepCard(
                                        trace = item.trace,
                                        resultContent = item.resultContent,
                                        onPickText = { picked -> input = if (input.isBlank()) picked else "$input $picked" },
                                    )
                                }
                            }
                            if (isRunning && pending.isEmpty() && !activeStreamingBubble) {
                                item(key = "quiet-loading") {
                                    QuietSkeleton(Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
                                }
                            }
                            state?.lastError?.let { err ->
                                item(key = "error") {
                                    ErrorBubble(
                                        raw = err,
                                        onRetry = { vm.retry() },
                                        onOpenSettings = onOpenSettings,
                                    )
                                }
                            }
                        }
                        if (!LocalReduceMotion.current) {
                            TopEdgeFeather(Modifier.align(Alignment.TopCenter))
                            BottomEdgeFeather(Modifier.align(Alignment.BottomCenter))
                        }
                        }

                        if (!atBottom && feed.isNotEmpty() && pending.isEmpty() && state?.lastError == null) {
                            var dragY by remember { mutableFloatStateOf(0f) }
                            Surface(
                                onClick = {
                                    dragY = 0f
                                    scope.launch { listState.animateScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)) }
                                },
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f),
                                border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline),
                                shadowElevation = 0.dp, 
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .offset { IntOffset(0, dragY.roundToInt()) }
                                    .padding(12.dp)
                                    .pointerInput(Unit) {
                                        detectVerticalDragGestures { _, delta ->
                                            // Draggable translucent chip: can be moved upward away from any message text, never into bottom cards.
                                            dragY = (dragY + delta).coerceIn(-700f, 20f)
                                        }
                                    }
                                    .semantics { contentDescription = "回到底部（可上下拖动移开）" },
                            ) {
                                Row(
                                    Modifier.heightIn(min = 40.dp).widthIn(min = 44.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                phoneRuntimeState.fallbackNotice?.takeIf { pending.isNotEmpty() }?.let { notice ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing, vertical = 2.dp),
                    ) {
                        Text(notice, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(8.dp))
                    }
                }
                pending.firstOrNull()?.let { approval ->
                    ApprovalCard(
                        trace = approval,
                        fallbackPackage = knownPackage,
                        onApprove = { vm.approve(approval.id) },
                        onReject = { vm.reject(approval.id) },
                    )
                }
                if (state?.riskPaused == true) {
                    RiskPausedBanner(
                        reason = state?.riskReason,
                        onClear = { vm.clearRiskPause() },
                    )
                }
                if (showPausedBanner) {
                    PausedBanner(onResume = { vm.resume() })
                }
                if (tts.speakingMessageId != null) {
                    TtsBar(messageId = tts.speakingMessageId, sentence = tts.currentSentence, onStop = { tts.stop() })
                }
            }
        }
    }
        hint?.let { text ->
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.94f),
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline),
                shadowElevation = 0.dp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp),
            ) {
                Text(
                    text,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }

    renameTarget?.let { target ->
        RenameSessionDialog(
            initial = target.title,
            onDismiss = { renameTarget = null },
            onConfirm = { newTitle ->
                vm.renameSession(target.id, newTitle)
                renameTarget = null
            },
        )
    }
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除这个会话？") },
            text = { Text("「${target.title}」及其中的消息、任务进度会被永久删除，无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.deleteSession(target.id)
                        deleteTarget = null
                    },
                    modifier = Modifier.semantics { contentDescription = "确认删除会话 ${target.title}" },
                ) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("取消") } },
        )
    }
    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("清空全部会话？") },
            text = { Text("所有会话的消息和任务进度都会被删除，且无法恢复。API Key、系统提示词和连接设置会保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearAll = false
                        vm.clearAllSessions()
                    },
                    modifier = Modifier.semantics { contentDescription = "确认清空全部会话" },
                ) { Text("清空全部", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClearAll = false }) { Text("取消") } },
        )
    }

    if (state?.confirmRegenerateSideEffects == true) {
        AlertDialog(
            onDismissRequest = { vm.cancelRegenerateConfirmation() },
            title = { Text("重新生成这条回复？") },
            text = { Text("这一步之前已经执行过写入或外部操作，重新生成不会撤销已经产生的结果。") },
            confirmButton = {
                TextButton(
                    onClick = { vm.regenerate(true) },
                    modifier = Modifier.semantics { contentDescription = "确认重新生成" },
                ) { Text("仍要重新生成") }
            },
            dismissButton = {
                TextButton(onClick = { vm.cancelRegenerateConfirmation() }) { Text("取消") }
            },
        )
    }

    actionTarget?.let { msg ->
        ModalBottomSheet(
            onDismissRequest = { actionTarget = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            val isLastAssistant = msg.role == "assistant" &&
                msg.id == lastAssistantId && msg.isComplete &&
                pending.isEmpty() && !busy && !isRunning
            val actions = actionsForMessage(
                role = msg.role,
                isLastAssistant = isLastAssistant,
                speaking = tts.speakingMessageId == msg.id,
            )
            MessageActionSheet(
                message = msg,
                actions = actions,
                onAction = { action ->
                    actionTarget = null
                    when (action) {
                        ChatAction.COPY -> {
                            copyToClipboard(context, msg.content)
                            hint = "已复制"
                        }
                        ChatAction.SPEAK -> tts.speak(msg.id, msg.content)
                        ChatAction.STOP_SPEAK -> tts.stop()
                        ChatAction.REGENERATE -> {
                            tts.stop()
                            vm.regenerate()
                        }
                        ChatAction.SHARE -> shareText(context, msg.content)
                        ChatAction.EDIT_RESEND -> {
                            val source = if (msg.role == "user") msg.content
                            else editResendText(snap?.messages.orEmpty(), msg.id).ifBlank { msg.content }
                            input = source
                            editTick++
                            hint = "已填入输入框，可修改后发送"
                        }
                    }
                },
            )
        }
    }
}

// ---------------------------------------------------------------------------
// History drawer.
// ---------------------------------------------------------------------------

@Composable
private fun HistoryDrawerContent(
    history: List<SessionSummary>,
    currentId: String?,
    query: String,
    onQueryChange: (String) -> Unit,
    onNew: () -> Unit,
    onOpen: (SessionSummary) -> Unit,
    onRename: (SessionSummary) -> Unit,
    onDelete: (SessionSummary) -> Unit,
    onClearAll: () -> Unit,
    onClose: () -> Unit,
) {
    val groups = remember(history, query) { groupSessionsByDay(history) }
    Column(modifier = Modifier.fillMaxSize().padding(horizontal = Spacing)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = Spacing, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("会话历史", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(
                onClick = onNew,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                modifier = Modifier.semantics { contentDescription = "新建对话" },
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(2.dp))
                Text("新建")
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.semantics { contentDescription = "关闭会话历史" },
            ) { Icon(Icons.Filled.Clear, contentDescription = null) }
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("搜索对话内容…", style = MaterialTheme.typography.bodyMedium) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            trailingIcon = if (query.isNotEmpty()) {
                { IconButton(onClick = { onQueryChange("") }, modifier = Modifier.semantics { contentDescription = "清空搜索" }) { Icon(Icons.Filled.Clear, contentDescription = null, modifier = Modifier.size(16.dp)) } }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "搜索对话内容" },
        )
        Spacer(Modifier.height(4.dp))
        if (history.isEmpty()) {
            Text(
                if (query.isBlank()) "还没有会话" else "没有找到相关对话",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 20.dp),
            )
        } else {
            Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 8.dp),
            ) {
                groups.forEach { group ->
                    item(key = "g:" + group.title) {
                        Text(
                            group.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 2.dp, top = 12.dp, bottom = 2.dp),
                        )
                    }
                    items(group.sessions, key = { it.id }) { item ->
                        SessionRow(
                            item = item,
                            current = item.id == currentId,
                            onOpen = { onOpen(item) },
                            onRename = { onRename(item) },
                            onDelete = { onDelete(item) },
                        )
                    }
                }
            }
            if (!LocalReduceMotion.current) BottomEdgeFeather(Modifier.align(Alignment.BottomCenter))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        TextButton(
            onClick = onClearAll,
            enabled = history.isNotEmpty() || query.isBlank(),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "清空全部会话" },
        ) {
            Text(
                "清空全部会话",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            )
        }
        Text(
            "对话只保存在这台手机上",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    item: SessionSummary,
    current: Boolean,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true })
                .semantics {
                    contentDescription = "会话 ${item.title}，${formatRelativeTime(item.updatedAt)}，点击切换，长按更多操作"
                }
                .padding(start = 2.dp, end = 0.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (current) {
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    item.snippet ?: formatRelativeTime(item.updatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.semantics { contentDescription = "更多操作：${item.title}" },
                ) { Icon(Icons.Filled.MoreVert, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("重命名") },
                        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("删除", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    }
}

@Composable
private fun RenameSessionDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重命名会话") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(40) },
                label = { Text("会话名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text.trim().ifBlank { "新对话" }) },
                modifier = Modifier.semantics { contentDescription = "确认重命名" },
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

// ---------------------------------------------------------------------------
// Chat widgets.
// ---------------------------------------------------------------------------

@Composable
private fun CompactChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    description: String = label,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        else MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
        animationSpec = tween(DsMotion.FEEDBACK_MS),
        label = "chipBg",
    )
    Surface(
        shape = RoundedCornerShape(DsRadius.r10),
        color = bg,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(
            0.5.dp,
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.extraColors.hairline,
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .pressableClickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = "$description，${if (selected) "已选中" else "未选中"}" },
    ) {
        Box(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun EmptyState(needsApiKey: Boolean, onPick: (String) -> Unit, onOpenSettings: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrandLogo(size = 56.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            "今天想一起做点什么？",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "问我问题、整理计划，或在你确认后帮你操作手机。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (needsApiKey) {
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "去设置填写 API Key" },
            ) { Text("去设置填写 Key") }
        }
        Spacer(Modifier.height(28.dp))
        Column(
            modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QuickSuggestions.forEach { suggestion ->
                Surface(
                    shape = RoundedCornerShape(DsRadius.r14),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressableClickable { onPick(suggestion.title) }
                        .semantics { contentDescription = "填入建议：${suggestion.title}" },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(suggestion.title, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                suggestion.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.extraColors.onSurfaceTertiary,
                            )
                        }
                        Icon(
                            Icons.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun attachmentBitmap(path: String): ImageBitmap? = remember(path) {
    runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "${bytes} B"
}

@Composable
private fun AttachmentChip(
    att: AttachmentEntity,
    modelSupportsVision: Boolean,
    onRemove: (() -> Unit)? = null,
) {
    val bitmap = if (att.kind == "image") attachmentBitmap(att.localPath) else null
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.semantics {
            contentDescription = "附件 ${att.name}，" + when {
                att.kind == "image" && !modelSupportsVision -> "图片，当前模型不支持直接读图"
                att.kind == "image" -> "图片"
                att.extractedText != null -> "文本文件，已提取文字"
                else -> "文件"
            }
        },
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, top = 5.dp, bottom = 5.dp, end = if (onRemove != null) 2.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(36.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp)),
                )
            } else {
                Box(
                    Modifier.size(32.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.MailOutline, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.width(if (onRemove != null) 118.dp else 150.dp)) {
                Text(att.name, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val subtitle = when {
                    att.kind == "image" && !modelSupportsVision -> "当前模型不支持直接读图"
                    att.kind == "image" -> "图片 · ${formatSize(att.size)}"
                    att.extractedText != null -> "已提取文本 · ${formatSize(att.size)}"
                    else -> "未提取文本 · ${formatSize(att.size)}"
                }
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (att.kind == "image" && !modelSupportsVision) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onRemove != null) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clickable(onClick = onRemove)
                        .semantics { contentDescription = "移除附件 ${att.name}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Clear, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun MessageAttachments(attachments: List<AttachmentEntity>, modelSupportsVision: Boolean) {
    if (attachments.isEmpty()) return
    val images = attachments.filter { it.kind == "image" }
    val files = attachments.filter { it.kind != "image" }
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (images.isNotEmpty()) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                images.forEach { att ->
                    val bitmap = attachmentBitmap(att.localPath)
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = "图片附件 ${att.name}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(132.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)),
                        )
                    } else {
                        AttachmentChip(att, modelSupportsVision)
                    }
                }
            }
            if (!modelSupportsVision) {
                Text(
                    "当前模型不支持直接读图，图片仅保存在本机，未发送给模型",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        files.forEach { att -> AttachmentChip(att, modelSupportsVision) }
    }
}

@Composable
private fun ReasoningBlock(
    msg: MessageEntity,
    isStreaming: Boolean,
    thinkingEnabled: Boolean = true,
    modelSupportsThinking: Boolean = true,
    onOpenModelSettings: () -> Unit = {},
) {
    if (!thinkingEnabled) return
    val hasReasoning = !msg.reasoningContent.isNullOrBlank()
    val noticeKind = resolveReasoningNotice(msg, isStreaming, thinkingEnabled, modelSupportsThinking)
    if (!hasReasoning && noticeKind == ReasoningNoticeKind.NONE) return
    if (!hasReasoning) {
        if (noticeKind == ReasoningNoticeKind.NONE) return
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
        ) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    "已开启深度思考，但本轮接口未返回思考内容。自定义模型名或中转接口可能不支持 reasoning_content；可切换为官方模型 deepseek-flash 后重试。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onOpenModelSettings,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = "去设置切换模型" },
                ) { Text("去设置切换模型", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium) }
            }
        }
        return
    }
    var expanded by remember(msg.id) { mutableStateOf(false) }
    val header = if (isStreaming) "思考中…" else {
        val secs = ((msg.reasoningDurationMs ?: 0L) / 1000.0)
        "已思考（用时 ${String.format(Locale.US, "%.1f", secs)} 秒）"
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable { expanded = !expanded }
                .padding(vertical = 6.dp)
                .semantics { contentDescription = "$header，点击${if (expanded) "收起" else "展开"}思考过程" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isStreaming) {
                Box(
                    Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                header,
                style = MaterialTheme.typography.bodySmall,
                color = if (isStreaming) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (expanded && hasReasoning) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(10.dp),
                ) {
                    Text(
                        msg.reasoningContent.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    msg: MessageEntity,
    attachments: List<AttachmentEntity> = emptyList(),
    modelSupportsVision: Boolean = false,
    highlightSentence: String? = null,
    onLongPress: (MessageEntity) -> Unit = {},
    thinkingEnabled: Boolean = true,
    sessionModel: String = "",
    onOpenModelSettings: () -> Unit = {},
    entryLengths: Map<String, Int> = emptyMap(),
    onReveal: (Int, Int, String, Boolean) -> Unit = { _, _, _, _ -> },
) {
    val isUser = msg.role == "user"
    val isAssistant = msg.role == "assistant"
    val isStreaming = isAssistant && !msg.isComplete && msg.status == MessageStatus.STREAMING
    val alignment = if (isUser) Alignment.End else Alignment.Start
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = alignment) {
        if (isUser) {
            Surface(
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = DsRadius.r6),
                color = MaterialTheme.extraColors.userBubble,
                border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .widthIn(max = 310.dp)
                    .heightIn(min = 48.dp)
                    .combinedClickable(onClick = {}, onLongClick = { onLongPress(msg) })
                    .semantics { contentDescription = "你的消息，长按可复制或编辑重发" },
            ) {
                Text(
                    msg.content,
                    style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 23.sp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                )
            }
            MessageAttachments(attachments, modelSupportsVision)
        } else if (isAssistant) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(onClick = {}, onLongClick = { onLongPress(msg) })
                    .semantics { contentDescription = "助手回复，长按可复制、朗读、重新生成或分享" }
                    .padding(horizontal = 2.dp, vertical = 2.dp),
            ) {
                ReasoningBlock(
                    msg, isStreaming, thinkingEnabled,
                    modelSupportsThinking = sessionModel.isBlank() || ModelCapabilities.supportsThinking(sessionModel),
                    onOpenModelSettings = onOpenModelSettings,
                )
                val policy = remember(msg.id) { StreamingSessionPolicy(entryLengths) }
                val engine = remember(msg.id) {
                    TypewriterEngine(
                        initialTarget = msg.content,
                        initialRevealed = policy.initialRevealed(msg.id, msg.content.length, isStreaming),
                    )
                }
                var visibleText by remember(msg.id) { mutableStateOf(engine.visibleText) }
                LaunchedEffect(msg.id, msg.content, isStreaming) {
                    engine.syncTarget(msg.content)
                    if (!isStreaming) {
                        // History, process restore, stop and final completion: never replay from 0 or leave half chars.
                        visibleText = engine.finishNow()
                    } else {
                        engine.resume()
                        var lastTick = System.currentTimeMillis()
                        while (isActive && isStreaming) {
                            val now = System.currentTimeMillis()
                            val dt = (now - lastTick).coerceIn(8L, 80L)
                            lastTick = now
                            val before = engine.revealed
                            engine.advance(dt)
                            if (engine.revealed != before) {
                                visibleText = engine.visibleText
                                onReveal(before, engine.revealed, engine.target, true)
                            }
                            delay(32L)
                        }
                    }
                }
                if (visibleText.isNotBlank() || !isStreaming) {
                    StreamingMarkdownContent(
                        visibleText = visibleText,
                        isStreaming = isStreaming,
                        highlight = highlightSentence,
                    )
                } else if (msg.reasoningContent.isNullOrBlank()) {
                    QuietSkeleton(Modifier.padding(top = 4.dp), compact = true)
                }
            }
        } else {
            Text(msg.content, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun sessionIdOrNull(state: KernelState?): String? = state?.snapshot?.session?.id

@Composable
private fun TtsBar(messageId: String?, sentence: String?, onStop: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(CardRadius),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing, vertical = 3.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("正在朗读", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text(
                sentence ?: "…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onStop,
                modifier = Modifier.semantics { contentDescription = "停止朗读" },
            ) { Text("停止") }
        }
    }
}

@Composable
private fun MessageActionSheet(
    message: MessageEntity,
    actions: List<ActionSpec>,
    onAction: (ChatAction) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
    ) {
        Text(
            if (message.role == "user") "消息操作" else "助手消息操作",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        val preview = message.content
            .replace("**", "")
            .replace("`", "")
            .split("\n")
            .filter { it.trim().isNotBlank() && !Regex("^\\s*\\|?[\\s:|-]+\\|?\\s*$").matches(it) }
            .map { line ->
                val t = line.trim().replace(Regex("^#{1,6}\\s+"), "")
                t.split("|").map { c -> c.trim() }.filter { it.isNotBlank() }.joinToString("，")
            }
            .joinToString("  ")
            .trim()
        Text(
            preview.take(48) + if (preview.length > 48) "…" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        actions.forEach { spec ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onAction(spec.action) }
                    .padding(vertical = 14.dp)
                    .semantics { contentDescription = spec.label },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(spec.label, style = MaterialTheme.typography.bodyLarge)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java)
    cm?.setPrimaryClip(ClipData.newPlainText("message", text))
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { context.startActivity(Intent.createChooser(send, "分享回复")) }
}

@Composable
private fun TypingIndicator() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("正在整理回复…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        TypingDots()
    }
}

@Composable
private fun TypingDots() {
    val transition = rememberInfiniteTransition(label = "typing")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { i ->
            val alpha by transition.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(550, delayMillis = i * 160, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "dot$i",
            )
            Box(
                Modifier
                    .size(6.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha), CircleShape),
            )
        }
    }
}

private data class FriendlyError(val title: String, val action: String, val toSettings: Boolean)

private fun friendlyError(raw: String): FriendlyError = when {
    raw.contains("NO_API_KEY") -> FriendlyError("还没填 API Key，填好后就能开始对话", "去填写", true)
    raw.contains("401") || raw.contains("403") || raw.contains("Unauthorized") || raw.contains("invalid_api_key", true) ->
        FriendlyError("Key 无效，去设置检查", "去设置", true)
    raw.contains("404") || raw.contains("model_not_found", true) || raw.contains("Model Not Exist", true) ->
        FriendlyError("模型名不存在，请检查模型名称", "去设置", true)
    raw.contains("429") -> FriendlyError("请求太频繁，请稍后再试", "重试", false)
    raw.contains("RISK_DETECTED_PAUSED") -> FriendlyError("命中风控保护，手机自动操作已暂停", "重试", false)
    raw.contains("ACTION_LIMIT_EXCEEDED") -> FriendlyError("已达到本会话手机操作次数上限，可重试或新开会话继续", "重试", false)
    raw.contains("LLM_EMPTY_RESPONSE") || raw.contains("STREAM_INCOMPLETE") || raw.contains("OUTPUT_TRUNCATED") ->
        FriendlyError("模型这轮没有返回完整正文，可以重试", "重试", false)
    raw.contains("PAUSED_INTERRUPTED") || raw.contains("DRIVER_ENDED_UNEXPECTEDLY") ->
        FriendlyError("上一轮执行被中断，点击重试可接着本轮继续", "重试", false)
    raw.contains("TOOL_TIMEOUT") || raw.contains("ACCESSIBILITY_UNAVAILABLE") ->
        FriendlyError("工具响应超时或无障碍连接中断，可以重试本轮", "重试", false)
    raw.contains("TIMEOUT") || raw.contains("NETWORK_ERROR") || raw.contains("timeout", true) || raw.contains("unreachable", true) ||
        raw.contains("CANCELLED") || raw.contains("STREAM_ERROR") || raw.contains("HTTP_ERROR") ->
        FriendlyError("网络连接超时或请求中断，请检查网络后重试", "重试", false)
    else -> FriendlyError("这一步没有完成，可以重试", "重试", false)
}

@Composable
private fun ErrorBubble(raw: String, onRetry: () -> Unit, onOpenSettings: () -> Unit) {
    val friendly = remember(raw) { friendlyError(raw) }
    var detail by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DsRadius.r14),
        color = MaterialTheme.extraColors.warningSurface,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(friendly.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = if (friendly.toSettings) onOpenSettings else onRetry,
                    shape = RoundedCornerShape(DsRadius.r10),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = if (friendly.toSettings) "去设置：${friendly.title}" else "错误重试：${friendly.title}" },
                ) { Text(if (friendly.toSettings) "去设置" else "错误重试", style = MaterialTheme.typography.labelMedium) }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = { detail = !detail },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(if (detail) "收起详情" else "查看详情", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (detail) {
                Text(
                    raw,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

private data class ToolVisual(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val color: Color)

@Composable
private fun toolVisual(state: String): ToolVisual {
    val scheme = MaterialTheme.colorScheme
    return when (state) {
        TraceState.SUCCEEDED -> ToolVisual("完成", Icons.Filled.CheckCircle, scheme.primary)
        TraceState.REJECTED -> ToolVisual("已拒绝", Icons.Filled.Clear, scheme.error)
        TraceState.FAILED, TraceState.INTERRUPTED -> ToolVisual("未完成", Icons.Filled.Warning, scheme.error)
        TraceState.AWAITING_APPROVAL -> ToolVisual("等待确认", Icons.Filled.Warning, scheme.error)
        TraceState.QUEUED, TraceState.ALLOWED_AUTO, TraceState.APPROVED, TraceState.EXECUTING ->
            ToolVisual("进行中", Icons.Filled.Build, scheme.secondary)
        else -> ToolVisual("已失效", Icons.Filled.Refresh, scheme.onSurfaceVariant)
    }
}

private fun parseArgs(raw: String): JSONObject =
    runCatching { JSONObject(raw.ifBlank { "{}" }) }.getOrElse { JSONObject() }

private fun actionBase(trace: ToolTraceEntity, args: JSONObject): String = when (trace.name) {
    "read_screen" -> "查看当前屏幕"
    "tap_node" -> {
        val target = args.optString("text").ifBlank { args.optString("resourceId").substringAfterLast('/') }
        if (target.isBlank()) "点击屏幕上的控件" else "点击「${target.take(18)}」"
    }
    "input_text" -> {
        val text = args.optString("text")
        if (text.isBlank()) "输入文字" else "输入文字「${text.take(14)}${if (text.length > 14) "…" else ""}」"
    }
    "global_action" -> when (args.optString("action").uppercase()) {
        "BACK" -> "执行「返回」"
        "HOME" -> "执行「回到桌面」"
        "RECENTS" -> "执行「打开最近任务」"
        else -> "执行系统操作"
    }
    "write_note" -> {
        val title = args.optString("title").ifBlank { "未命名笔记" }
        "写入笔记《${title.take(20)}》"
    }
    "read_notes" -> "查看已保存的笔记"
    "todo_write" -> "更新任务计划"
    "list_files" -> "查看目录《${FileAccessPolicy.displayNameFor(args.optString("uriTree"))}》"
    "read_file" -> "读取文件《${FileAccessPolicy.displayNameFor(args.optString("uri"))}》"
    "write_file" -> {
        val uriLabel = FileAccessPolicy.displayNameFor(args.optString("uri"))
        val fileName = args.optString("name")
        val target = if (fileName.isNotBlank()) "$uriLabel / $fileName" else uriLabel
        "写入文件《${target.take(24)}》"
    }
    "search_files" -> "搜索文件「${args.optString("query").take(12)}」"
    "open_app" -> "打开应用「${args.optString("app").take(16)}」"
    "shizuku_shell" -> "执行 Shell 命令「${args.optString("command").take(24)}」"
    "tap_xy" -> "点击坐标 (${args.optInt("x")}, ${args.optInt("y")})"
    "swipe" -> "滑动屏幕"
    "list_dir" -> "查看目录《${args.optString("path").take(20)}》"
    "delete_path" -> (if (args.optBoolean("recursive")) "递归删除路径" else "删除路径") + "《${args.optString("path").take(18)}》"
    "web_search" -> {
        val qText = args.optString("query").ifBlank { args.optJSONArray("queries")?.optString(0).orEmpty() }
        "搜索网页「${qText.take(14)}」"
    }
    "fetch_url" -> "读取网页《${webHostLabel(args.optString("url"))}》"
    "web_fetch" -> "读取网页《${webHostLabel(args.optString("url"))}》"
    "ask_user_question" -> "向你确认选项"
    else -> when {
        trace.name.startsWith("remote_pc_") -> "让电脑助手执行操作"
        trace.name.startsWith("remote_doubao_") -> "让豆包助手执行操作"
        else -> "执行一个操作"
    }
}

private fun toolStepText(trace: ToolTraceEntity): String {
    val base = actionBase(trace, parseArgs(trace.argsJson))
    return when (trace.state) {
        TraceState.SUCCEEDED -> "已$base"
        TraceState.AWAITING_APPROVAL -> "准备$base"
        TraceState.REJECTED -> "已拒绝：$base"
        TraceState.FAILED, TraceState.INTERRUPTED -> "未完成：$base"
        TraceState.SUPERSEDED -> "已跳过：$base"
        else -> "正在$base"
    }
}

private data class WebSource(val title: String, val url: String)

private fun parseWebSources(raw: String?): List<WebSource> {
    if (raw.isNullOrBlank()) return emptyList()
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
    val out = mutableListOf<WebSource>()
    json.optJSONArray("results")?.let { arr ->
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (url.isNotBlank()) out += WebSource(o.optString("title").ifBlank { url }, url)
        }
    }
    if (out.isEmpty() && json.optBoolean("ok", false)) {
        val url = json.optString("url")
        if (url.isNotBlank()) out += WebSource(json.optString("title").ifBlank { url }, url)
    }
    return out
}

private fun parseAskQuestions(raw: String?): List<Pair<String, List<String>>> {
    if (raw.isNullOrBlank()) return emptyList()
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyList()
    val arr = json.optJSONArray("questions") ?: return emptyList()
    val out = mutableListOf<Pair<String, List<String>>>()
    for (i in 0 until minOf(arr.length(), 4)) {
        val o = arr.optJSONObject(i) ?: continue
        val q = o.optString("question").trim()
        if (q.isEmpty()) continue
        val opts = mutableListOf<String>()
        val oa = o.optJSONArray("options")
        if (oa != null) for (j in 0 until minOf(oa.length(), 6)) {
            val label = oa.optJSONObject(j)?.optString("label")?.trim().orEmpty()
            if (label.isNotEmpty()) opts += label
        }
        out += q to opts
    }
    return out
}

@Composable
private fun ToolStepCard(
    trace: ToolTraceEntity,
    resultContent: String?,
    onPickText: (String) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(false) }
    val visual = toolVisual(trace.state)
    val uriHandler = LocalUriHandler.current
    val label = remember(trace.name, trace.argsJson, trace.state) { toolStepText(trace) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DsRadius.r14),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .semantics {
                        contentDescription = "$label，${visual.label}，点击${if (expanded) "收起" else "展开"}详情"
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(visual.icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = visual.color)
                Spacer(Modifier.width(8.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text(visual.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(
                    if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (trace.name == "ask_user_question") {
                val questions = remember(trace.resultJson) { parseAskQuestions(trace.resultJson ?: resultContent) }
                if (questions.isNotEmpty()) {
                    Hairline()
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        questions.forEach { (q, opts) ->
                            Text(q, style = MaterialTheme.typography.bodyMedium)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                opts.forEach { opt ->
                                    CompactChip(opt, false, description = "回答选项：$opt") { onPickText(opt) }
                                }
                            }
                        }
                    }
                }
            }
            if (expanded) {
                Hairline()
                Column(Modifier.padding(14.dp)) {
                    val result = trace.resultJson ?: resultContent
                    val sources = if (trace.name == "web_search" || trace.name == "fetch_url" || trace.name == "web_fetch") parseWebSources(result) else emptyList()
                    if (sources.isNotEmpty()) {
                        Text("参考来源", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        sources.forEach { src ->
                            Column(
                                modifier = Modifier.fillMaxWidth().clickable { runCatching { uriHandler.openUri(src.url) } }.padding(vertical = 8.dp)
                                    .semantics { contentDescription = "来源 ${src.title}" },
                            ) {
                                Text(src.title, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(src.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    } else {
                        Text(humanFriendlyResult(trace.state, result), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun humanFriendlyResult(state: String, raw: String?): String {
    if (state == TraceState.REJECTED) return "你拒绝了这次操作，助手已停止并且不会继续执行。"
    if (state == TraceState.FAILED || state == TraceState.INTERRUPTED) return "这次步骤没有完成；若是网络或超时原因，可直接点击下方重试或重新发送消息。"
    val obj = runCatching { org.json.JSONObject(raw.orEmpty()) }.getOrNull()
    val text = obj?.optString("note").orEmpty().ifBlank { obj?.optString("message").orEmpty() }.ifBlank { obj?.optString("summary").orEmpty() }
    return when {
        text.isNotBlank() && text.length <= 160 -> text
        obj != null && obj.optBoolean("ok", false) -> "已完成，结果已交给助手整理成上面的回复。"
        state == TraceState.SUCCEEDED -> "这一步已完成。"
        else -> "操作已记录。"
    }
}

private fun humanResultSummary(raw: String): String {
    val text = if (raw.length > 400) raw.take(400) + "…" else raw
    return text
}

private data class ApprovalCopy(val headline: String, val detail: String, val risk: String)

private fun webHostLabel(url: String): String = runCatching {
    val u = java.net.URI(url.trim())
    val host = u.host ?: return@runCatching url.take(40)
    val path = u.path.orEmpty().trimEnd('/')
    if (path.isBlank()) host else host + path.take(28)
}.getOrDefault(url.take(40))

private fun phoneRiskFor(args: JSONObject): String {
    val text = args.toString()
    val destructive = listOf("删除", "清理", "清空", "卸载", "格式化", "恢复出厂", "支付", "转账", "付款", "授权")
    return if (destructive.any { text.contains(it) }) {
        "注意：这个操作可能清理、删除内容或造成资金变动，请确认后再允许。\n$PHONE_RISK_NOTICE"
    } else PHONE_RISK_NOTICE
}

private fun resolveAppForApproval(context: Context, args: JSONObject): LaunchableApp? {
    val query = args.optString("app").trim()
    val pkgHint = args.optString("packageName").trim()
    val pm = context.packageManager
    val apps = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val seen = mutableSetOf<String>()
        pm.queryIntentActivities(intent, 0).mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            if (!seen.add(pkg)) return@mapNotNull null
            LaunchableApp(pkg, runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg))
        }
    }.getOrDefault(emptyList())
    if (query.isNotBlank()) {
        AppMatcher.match(query, apps).firstOrNull()?.let { return it }
    }
    if (pkgHint.isNotBlank()) {
        val label = appLabelOf(context, pkgHint) ?: pkgHint
        return LaunchableApp(pkgHint, label)
    }
    if (query.contains('.')) {
        val label = appLabelOf(context, query) ?: query
        return LaunchableApp(query, label)
    }
    return null
}

private fun appIconBitmap(context: Context, pkg: String): ImageBitmap? {
    if (pkg.isBlank()) return null
    return runCatching {
        context.packageManager.getApplicationIcon(pkg).toBitmap(72, 72).asImageBitmap()
    }.getOrNull()
}

private fun appLabelOf(context: Context, pkg: String): String? {
    if (pkg.isBlank()) return null
    return runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()
}

private fun approvalCopy(trace: ToolTraceEntity, context: Context, fallbackPackage: String?): ApprovalCopy {
    val args = parseArgs(trace.argsJson)
    val source = trace.source
    val pkg = args.optString("packageName").ifBlank { fallbackPackage.orEmpty() }
    val app = appLabelOf(context, pkg) ?: "当前 App"
    return when {
        trace.name == "write_note" -> {
            val title = args.optString("title").ifBlank { "未命名笔记" }
            val body = args.optString("body")
            ApprovalCopy(
                headline = "准备向笔记写入：《$title》",
                detail = if (body.isBlank()) "内容：（空）" else "内容：${body.take(140)}${if (body.length > 140) "…" else ""}",
                risk = "笔记会保存在这台手机的私有空间里，只有你能看到。",
            )
        }
        trace.name == "open_app" -> {
            val resolved = resolveAppForApproval(context, args)
            val label = resolved?.label?.ifBlank { args.optString("app") } ?: args.optString("app").ifBlank { "应用" }
            ApprovalCopy(
                headline = "准备打开 App：「$label」",
                detail = "动作：打开应用\n应用：$label\n打开后，读屏和点击等后续操作仍会逐步征求你的同意。",
                risk = "只会在你允许后切换到「$label」；后续清理、删除文件等操作仍会逐步弹审批卡，请核对后再允许。",
            )
        }
        trace.name == "web_search" -> ApprovalCopy(
            headline = "准备联网搜索：《${args.optString("query").ifBlank { args.optJSONArray("queries")?.optString(0).orEmpty() }.take(30)}》",
            detail = "操作：联网搜索\n关键词：${args.optString("query").ifBlank { args.optJSONArray("queries")?.optString(0).orEmpty() }}\n搜索词会发送给你配置的搜索服务。",
            risk = "联网搜索会把关键词发送给第三方搜索服务，请勿包含密码等敏感隐私。",
        )
        trace.name == "fetch_url" || trace.name == "web_fetch" -> ApprovalCopy(
            headline = "准备读取网页：《${webHostLabel(args.optString("url"))}》",
            detail = "操作：读取公开网页\n目标：${webHostLabel(args.optString("url"))}\n仅允许公开 http/https 地址，本机、局域网与云元数据地址会被拦截。",
            risk = "会通过本机网络读取该公开链接，网页内容会进入本次对话上下文。",
        )
        trace.name in setOf("list_files", "read_file", "write_file", "search_files") -> {
            val rawUri = args.optString("uri").ifBlank { args.optString("uriTree") }
            val label = FileAccessPolicy.displayNameFor(rawUri)
            when (trace.name) {
                "list_files" -> ApprovalCopy(
                    headline = "准备查看目录：《$label》",
                    detail = "操作：列出文件\n目标：$label\n最多显示 ${FileAccessPolicy.MAX_LIST_ENTRIES} 项（原始 URI 见详情）",
                    risk = "只会读取你已授权目录中的文件列表，不会修改任何内容。",
                )
                "search_files" -> ApprovalCopy(
                    headline = "准备搜索文件：《${args.optString("query")}》",
                    detail = "操作：搜索文件\n目录：$label\n关键词：${args.optString("query")}\n最多返回 ${FileAccessPolicy.MAX_SEARCH_RESULTS} 项",
                    risk = "只会按文件名搜索你已授权的目录，不会读取或修改文件内容。",
                )
                "read_file" -> ApprovalCopy(
                    headline = "准备读取文件：《$label》",
                    detail = "操作：读取文件\n目标：$label\n大小：读取时检查（最多 ${FileAccessPolicy.MAX_READ_BYTES / 1024} KB / ${FileAccessPolicy.MAX_READ_CHARS} 字，超出会截断；二进制文件会拒绝）",
                    risk = "只会读取这个文件的内容，不会修改它；内容会进入本次对话上下文。",
                )
                "write_file" -> {
                    val content = args.optString("content")
                    val name = args.optString("name")
                    val target = if (name.isNotBlank()) "$label / $name" else label
                    val bytes = content.toByteArray(Charsets.UTF_8).size
                    ApprovalCopy(
                        headline = "准备写入文件：《$target》",
                        detail = "操作：写入文件\n目标：$target\n大小：${content.length} 字 / $bytes 字节\n内容摘要：${content.take(100).replace("\n", " ")}${if (content.length > 100) "…" else ""}",
                        risk = "写入会创建或覆盖同名文件的内容，请确认内容无误。",
                    )
                }
                else -> ApprovalCopy("准备访问文件：$label", "操作：文件访问", "请确认你了解这次文件操作。")
            }
        }
        trace.name == "shizuku_shell" -> ApprovalCopy(
            headline = "准备执行 Shell 命令：${args.optString("command").take(60)}",
            detail = "命令：${args.optString("command")}",
            risk = "命令将在 Shizuku 权限下执行，实际结果以返回的 exitCode 和 stderr 为准。",
        )
        trace.name == "tap_xy" -> ApprovalCopy(
            headline = "准备点击屏幕坐标 (${args.optInt("x")}, ${args.optInt("y")})",
            detail = "动作：点击屏幕坐标",
            risk = phoneRiskFor(args),
        )
        trace.name == "swipe" -> ApprovalCopy(
            headline = "准备滑动屏幕",
            detail = "动作：从 (${args.optInt("startX")}, ${args.optInt("startY")}) 滑到 (${args.optInt("endX")}, ${args.optInt("endY")})",
            risk = phoneRiskFor(args),
        )
        trace.name in setOf("list_dir", "delete_path") -> {
            val pLabel = args.optString("path").ifBlank { args.optString("uri") }.take(60)
            ApprovalCopy(
                headline = if (trace.name == "list_dir") "准备查看目录：$pLabel" else "准备删除路径：$pLabel",
                detail = "目标路径：$pLabel",
                risk = if (trace.name == "list_dir") "只读取目录列表，不修改文件。" else "删除后文件难以恢复，请确认路径准确。",
            )
        }
        source == "PHONE_ACTION" -> when (trace.name) {
            "read_screen" -> ApprovalCopy(
                headline = "准备查看当前屏幕",
                detail = "动作：读取屏幕\n用途：识别当前 App 上的文字和按钮，方便下一步帮你操作。",
                risk = phoneRiskFor(args),
            )
            "tap_node" -> {
                val target = args.optString("text").ifBlank { args.optString("resourceId").substringAfterLast('/') }
                ApprovalCopy(
                    headline = if (target.isBlank()) "准备操作 App：$app，点击一个控件"
                    else "准备操作 App：$app，点击「${target.take(24)}」",
                    detail = "动作：点击\n目标控件：${target.ifBlank { "未指定文字" }}",
                    risk = phoneRiskFor(args),
                )
            }
            "input_text" -> {
                val text = args.optString("text")
                ApprovalCopy(
                    headline = "准备操作 App：$app，输入文字",
                    detail = "动作：输入文字\n内容：${text.take(80)}${if (text.length > 80) "…" else ""}",
                    risk = phoneRiskFor(args),
                )
            }
            "global_action" -> {
                val action = when (args.optString("action").uppercase()) {
                    "BACK" -> "返回"
                    "HOME" -> "回到桌面"
                    "RECENTS" -> "打开最近任务"
                    else -> "系统操作"
                }
                ApprovalCopy(
                    headline = "准备操作 App：$app，执行「$action」",
                    detail = "动作：$action",
                    risk = phoneRiskFor(args),
                )
            }
            else -> ApprovalCopy(
                headline = "准备操作 App：$app",
                detail = trace.approvalSummary ?: "动作：手机操作",
                risk = phoneRiskFor(args),
            )
        }
        source.startsWith("REMOTE:pc") -> ApprovalCopy(
            headline = "准备让电脑助手执行操作",
            detail = trace.approvalSummary ?: "操作会在你的电脑上执行。",
            risk = "操作会在你的电脑上执行，请确认内容是你想要的。",
        )
        source.startsWith("REMOTE:doubao") -> ApprovalCopy(
            headline = "准备让豆包助手执行操作",
            detail = trace.approvalSummary ?: "操作会通过你的豆包连接服务执行。",
            risk = "操作会通过豆包连接服务执行，请确认内容是你想要的。",
        )
        else -> ApprovalCopy(
            headline = "准备执行：${actionBase(trace, args)}",
            detail = trace.approvalSummary ?: "确认后会执行一次，不会自动重复。",
            risk = "这个操作可能会修改数据，请确认后再允许。",
        )
    }
}

@Composable
private fun ApprovalField(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.extraColors.onSurfaceTertiary)
        Text(value, style = MaterialTheme.typography.bodySmall, color = valueColor)
    }
}

@Composable
private fun ApprovalCard(
    trace: ToolTraceEntity,
    fallbackPackage: String? = null,
    onApprove: () -> Unit,
    onReject: () -> Unit,
) {
    val context = LocalContext.current
    var details by remember(trace.id) { mutableStateOf(false) }
    var highSecondStep by remember(trace.id) { mutableStateOf(false) }
    val copy = remember(trace.id, trace.argsJson, trace.source, fallbackPackage) { approvalCopy(trace, context, fallbackPackage) }
    val args = remember(trace.id, trace.argsJson) { parseArgs(trace.argsJson) }
    val risk = remember(trace.id, trace.argsJson, trace.source) {
        runCatching { ToolRiskClassifier.assessTool(trace.name, trace.source, args) }.getOrNull()
    }
    val isHigh = risk?.level == ToolRiskLevel.HIGH
    val rawPkg = args.optString("packageName").ifBlank { fallbackPackage.orEmpty() }
    val targetLabel = when {
        trace.name == "shizuku_shell" -> "设备 Shell 环境（Shizuku 权限）"
        trace.name == "open_app" -> resolveAppForApproval(context, args)?.label ?: args.optString("app").ifBlank { "目标应用" }
        trace.name in setOf("list_dir", "delete_path") -> args.optString("path").ifBlank { "指定路径" }
        trace.source == "PHONE_ACTION" -> appLabelOf(context, rawPkg) ?: "当前屏幕上的应用"
        trace.name in setOf("list_files", "read_file", "write_file", "search_files") -> "你已授权的文件夹或文件"
        trace.name in setOf("web_search", "fetch_url", "web_fetch") -> "联网搜索或网页服务"
        trace.name == "write_note" -> "本机私有笔记"
        rawPkg.isNotBlank() -> appLabelOf(context, rawPkg) ?: rawPkg
        else -> "当前对话"
    }
    val whatText = if (trace.name == "shizuku_shell") {
        "执行命令：${args.optString("command")}"
    } else copy.headline
    val impact = risk?.impactSummary?.takeIf { it.isNotBlank() } ?: when (trace.name) {
        "open_app" -> "会打开并切换到目标应用，本 App 转到后台继续等待；后续动作仍需你确认。"
        "read_screen" -> "会把当前屏幕上的文字读取到本次对话，供我理解界面（只读取，不点击）。"
        "tap_node" -> "会在目标应用里点击这个控件一次，可能触发跳转、确认或开始清理。"
        "input_text" -> "会把文字填入目标应用的输入框。"
        "global_action" -> "会执行一次系统返回、回桌面或最近任务操作。"
        "write_file" -> "会新建或覆盖目标文件内容，覆盖后旧内容可能无法恢复。"
        "write_note" -> "会把内容写入本机笔记列表。"
        else -> "只会执行上面描述的这一次动作，执行过程仍受限速与风控保护。"
    }
    val riskText = if (isHigh) (risk?.reason ?: "高风险变更") else copy.risk
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .semantics { contentDescription = (if (isHigh) "审批卡片（高风险）：" else "审批卡片：") + copy.headline },
        shape = RoundedCornerShape(DsRadius.r20),
        color = if (isHigh) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f) else MaterialTheme.extraColors.warningSurface,
        border = BorderStroke(if (isHigh) 1.5.dp else 1.dp, if (isHigh) MaterialTheme.colorScheme.error else MaterialTheme.extraColors.warningBorder),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (isHigh) "高风险操作 · 强警告" else "需要你确认后再执行",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (isHigh) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (isHigh) {
                Surface(
                    shape = RoundedCornerShape(DsRadius.r10),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                ) {
                    Text(
                        "此操作可能造成不可逆的数据清除、应用卸载或系统安全设置变更。系统关键包与本应用自身已受硬性保护；请逐字核对命令后再决定。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            ApprovalField("准备做什么", whatText)
            ApprovalField("操作哪个应用", targetLabel)
            ApprovalField("影响什么", impact)
            ApprovalField("可能风险", riskText, valueColor = MaterialTheme.colorScheme.error)
            TextButton(
                onClick = { details = !details },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = if (details) "收起查看详情" else "查看详情" },
            ) {
                Text(if (details) "收起原始参数与包名" else "查看原始参数与包名", style = MaterialTheme.typography.labelMedium)
            }
            if (details) {
                Surface(
                    shape = RoundedCornerShape(DsRadius.r10),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        (if (rawPkg.isNotBlank()) "原始包名：$rawPkg\n" else "") + "参数：\n${prettyJson(trace.argsJson)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
            if (isHigh) {
                Spacer(Modifier.height(6.dp))
                Text(
                    if (highSecondStep) "二次确认（第 2 步 / 共 2 步）：请确认仍要执行此高风险操作，下方按钮将立即放行。"
                    else "高风险保护：点击「允许一次」后还需第 2 步确认才会真正执行。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { contentDescription = if (highSecondStep) "二次确认第2步提示" else "高风险二次确认提示" },
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onReject,
                    shape = RoundedCornerShape(DsRadius.r10),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = "拒绝：${copy.headline}" },
                ) { Text("拒绝") }
                Button(
                    onClick = {
                        if (isHigh && !highSecondStep) {
                            highSecondStep = true
                        } else {
                            onApprove()
                        }
                    },
                    shape = RoundedCornerShape(DsRadius.r10),
                    colors = if (isHigh) androidx.compose.material3.ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ) else androidx.compose.material3.ButtonDefaults.buttonColors(),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .semantics {
                            contentDescription = when {
                                isHigh && highSecondStep -> "确认执行高风险：${copy.headline}"
                                isHigh -> "允许一次（高风险第一步）：${copy.headline}"
                                else -> "允许一次：${copy.headline}"
                            }
                        },
                ) { Text(if (isHigh && highSecondStep) "确认允许执行" else "允许一次") }
            }
        }
    }
}

@Composable
private fun RiskPausedBanner(reason: String?, onClear: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(DsRadius.r14),
        color = MaterialTheme.extraColors.warningSurface,
        border = BorderStroke(0.5.dp, MaterialTheme.extraColors.warningBorder),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text("为保护账号安全，手机自动操作已暂停", style = MaterialTheme.typography.titleSmall)
            Text(
                if (reason.isNullOrBlank()) "检测到频繁操作或对方应用的风控提示。请稍等片刻后手动确认是否继续。" else reason,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            TextButton(onClick = onClear, modifier = Modifier.heightIn(min = 48.dp)) { Text("我已了解，解除暂停") }
        }
    }
}

@Composable
private fun PausedBanner(onResume: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(DsRadius.r14),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("会话已暂停，已保留当前进度", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onResume, modifier = Modifier.heightIn(min = 48.dp)) { Text("继续") }
        }
    }
}

@Composable
private fun ReminderBanner(text: String, action: String, onAction: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(DsRadius.r14),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) { Text(action) }
        }
    }
}

@Composable
private fun TodoPanel(todos: List<TodoEntity>) {
    if (todos.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val done = todos.count { it.status == TodoStatus.DONE }
    val header = "任务进度 $done/${todos.size}"
    Surface(
        shape = RoundedCornerShape(DsRadius.r14),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.36f),
        border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics { contentDescription = "$header，点击${if (expanded) "收起" else "展开"}任务列表" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(header, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                Icon(
                    if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) {
                Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) {
                    todos.sortedBy { it.stepIndex }.forEachIndexed { index, item ->
                        val statusLabel = when (item.status) {
                            TodoStatus.DONE -> "已完成"
                            TodoStatus.IN_PROGRESS -> "进行中"
                            TodoStatus.BLOCKED -> "受阻"
                            else -> "待开始"
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("${index + 1}. ${item.title}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Text(statusLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SendStopMorphButton(
    running: Boolean,
    paused: Boolean,
    canSend: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onResume: () -> Unit,
) {
    val reduce = LocalReduceMotion.current
    val cornerPercent by animateFloatAsState(
        targetValue = if (running) 28f else 50f,
        animationSpec = if (reduce) tween(0) else spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
        label = "sendMorphCorner",
    )
    val bgColor by animateColorAsState(
        targetValue = if (running || paused || canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        animationSpec = tween(DsMotion.FEEDBACK_MS),
        label = "sendMorphColor",
    )
    val desc = when {
        running -> "停止生成"
        paused -> "继续生成"
        else -> "发送消息"
    }
    val action = when {
        running -> onStop
        paused -> onResume
        else -> onSend
    }
    Box(
        modifier = Modifier
            .size(48.dp)
            .clickable(enabled = running || paused || canSend, onClick = action)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(bgColor, RoundedCornerShape(cornerPercent.roundToInt())),
            contentAlignment = Alignment.Center,
        ) {
            if (running) {
                Box(
                    Modifier.size(12.dp).background(
                        MaterialTheme.colorScheme.onPrimary,
                        RoundedCornerShape(DsRadius.r6 / 2),
                    ),
                )
            } else if (paused) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
            } else {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun ComposerBar(
    input: String,
    onInputChange: (String) -> Unit,
    focusRequester: FocusRequester,
    mode: String,
    modeEnabled: Boolean,
    onMode: (String) -> Unit,
    thinkingEnabled: Boolean,
    onToggleThinking: () -> Unit,
    internetEnabled: Boolean,
    onToggleInternet: () -> Unit,
    approvalMode: String,
    pendingAttachments: List<AttachmentEntity>,
    modelSupportsVision: Boolean,
    onRemoveAttachment: (String) -> Unit,
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    onVoice: () -> Unit,
    running: Boolean,
    paused: Boolean,
    blocked: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onResume: () -> Unit,
) {
    var attachMenu by remember { mutableStateOf(false) }
    val canSend = (input.isNotBlank() || pendingAttachments.isNotEmpty()) && !blocked && !running
    Surface(
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.96f),
        modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Hairline(Modifier.padding(bottom = 6.dp))
            if (pendingAttachments.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    pendingAttachments.forEach { att ->
                        AttachmentChip(att, modelSupportsVision, onRemove = { onRemoveAttachment(att.id) })
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CompactChip("直接执行", mode == "EXECUTE", modeEnabled, description = "方式：直接执行") { onMode("EXECUTE") }
                CompactChip("先给方案", mode != "EXECUTE", modeEnabled, description = "方式：先给方案") { onMode("PLAN") }
                CompactChip("深度思考", thinkingEnabled, description = "深度思考") { onToggleThinking() }
                CompactChip("智能搜索", internetEnabled, description = "智能搜索") { onToggleInternet() }
            }
            Spacer(Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(DsRadius.r28),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f),
                border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 2.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Box {
                        IconButton(
                            onClick = { attachMenu = true },
                            enabled = !blocked && !running,
                            modifier = Modifier.size(48.dp).semantics { contentDescription = "添加附件" },
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                        }
                        DropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("图片（系统相册）") },
                                onClick = {
                                    attachMenu = false
                                    onPickImage()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("文件（系统文件选择器）") },
                                onClick = {
                                    attachMenu = false
                                    onPickFile()
                                },
                            )
                        }
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = onInputChange,
                        enabled = !blocked && !running,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(max = 128.dp)
                            .focusRequester(focusRequester)
                            .padding(vertical = 12.dp),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, lineHeight = 23.sp),
                        maxLines = 5,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        decorationBox = { inner ->
                            Box {
                                if (input.isEmpty()) {
                                    Text(
                                        if (pendingAttachments.isEmpty()) "发消息…" else "补充说明（可选）",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.extraColors.onSurfaceTertiary,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                    IconButton(
                        onClick = onVoice,
                        enabled = !blocked && !running,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = "语音输入" },
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_mic),
                            contentDescription = null,
                            modifier = Modifier.size(21.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    SendStopMorphButton(
                        running = running,
                        paused = paused && !running,
                        canSend = canSend,
                        onSend = onSend,
                        onStop = onStop,
                        onResume = onResume,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Settings (C-end: only plain-language items up front, advanced collapsed).
// ---------------------------------------------------------------------------

private enum class SettingsPage { Home, Basic, Phone, Approval, Accessibility, Files, Appearance, About, Advanced }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScaffold(
    title: String,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    bottomBar: (@Composable () -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
                TopAppBar(
                    title = { Text(title, style = MaterialTheme.typography.titleMedium) },
                    navigationIcon = {
                        IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = "返回" }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
                Hairline()
            }
        },
        bottomBar = { bottomBar?.invoke() },
        content = content,
    )
}

@Composable
private fun SettingsRoute(
    vm: HarnessViewModel,
    initialPage: SettingsPage = SettingsPage.Home,
    onBack: () -> Unit,
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val a11yStatus by vm.accessibilityStatus.collectAsStateWithLifecycle()
    val grants by vm.fileGrants.collectAsStateWithLifecycle()
    val allFilesGranted by vm.allFilesGranted.collectAsStateWithLifecycle()
    val testResult by vm.connectionTest.collectAsStateWithLifecycle()
    val testing by vm.testingConnection.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var page by rememberSaveable { mutableStateOf(initialPage) }

    // Inner back handler: subpages pop to their parent (Advanced -> Basic, others -> Home); Home falls through to Route.Chat.
    BackHandler(enabled = page != SettingsPage.Home) {
        page = SettingsPage.valueOf(settingsParentPage(page.name))
    }

    val openFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            persistUriPermission(context, uri)
            vm.addFileGrant(FileGrant(uri.toString(), queryDisplayName(context, uri.toString()), isTree = false, addedAt = System.currentTimeMillis()))
            scope.launch { snackbar.showSnackbar("已授权文件") }
        }
    }
    val openTreeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            persistUriPermission(context, uri)
            vm.addFileGrant(FileGrant(uri.toString(), queryDisplayName(context, uri.toString()), isTree = true, addedAt = System.currentTimeMillis()))
            scope.launch { snackbar.showSnackbar("已授权目录") }
        }
    }

    val current = settings ?: return
    when (page) {
        SettingsPage.Home -> SettingsHomePage(
            settings = current,
            a11yStatus = a11yStatus,
            grantCount = grants.size,
            onBack = onBack,
            onOpen = { page = it },
        )
        SettingsPage.Basic -> BasicSettingsPage(
            vm = vm, initial = current, snackbar = snackbar, testResult = testResult, testing = testing,
            onBack = { page = SettingsPage.Home },
            onOpenAdvanced = { page = SettingsPage.Advanced },
        )
        SettingsPage.Phone -> PhoneControlSettingsPage(
            vm = vm,
            settings = current,
            onBack = { page = SettingsPage.Home },
            onOpenFullA11yGuide = { page = SettingsPage.Accessibility },
        )
        SettingsPage.Approval -> ApprovalSettingsPage(
            vm = vm, settings = current, snackbar = snackbar, onBack = { page = SettingsPage.Home },
        )
        SettingsPage.Accessibility -> AccessibilitySettingsPage(
            vm = vm, a11yStatus = a11yStatus, settings = current, snackbar = snackbar, onBack = { page = SettingsPage.Home },
        )
        SettingsPage.Files -> FileSettingsPage(
            vm = vm, grants = grants, allFilesGranted = allFilesGranted, allFilesEnabled = current.allFilesAccessEnabled,
            snackbar = snackbar, onBack = { page = SettingsPage.Home },
            onPickFile = { openFileLauncher.launch(arrayOf("*/*")) },
            onPickTree = { openTreeLauncher.launch(null) },
        )
        SettingsPage.Appearance -> AppearanceSettingsPage(vm = vm, settings = current, onBack = { page = SettingsPage.Home })
        SettingsPage.About -> AboutSettingsPage(vm = vm, snackbar = snackbar, onBack = { page = SettingsPage.Home })
        SettingsPage.Advanced -> AdvancedSettingsPage(
            vm = vm, settings = current, snackbar = snackbar, onBack = { page = SettingsPage.Home },
        )
    }
}

@Composable
private fun SettingsCardGroup(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(DsRadius.r20),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column { content() }
    }
}

@Composable
private fun SettingsCardRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .pressableClickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics { contentDescription = "$title，当前 $value" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            if (value.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.extraColors.onSurfaceTertiary, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SettingsHomePage(
    settings: RuntimeSettings,
    a11yStatus: AccessibilityStatus,
    grantCount: Int,
    onBack: () -> Unit,
    onOpen: (SettingsPage) -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    }
    val appearanceLabel = when (settings.appearance) {
        "light" -> "浅色"
        "dark" -> "深色"
        else -> "跟随系统"
    }
    SettingsScaffold(title = "设置", snackbar = snackbar, onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsCardGroup {
                SettingsCardRow(
                    Icons.Outlined.Lock,
                    "基础",
                    "${if (settings.apiKey.isBlank()) "未填 API Key" else "Key 已配置"} · 单轮最多 ${settings.iterationLimit} 步",
                ) { onOpen(SettingsPage.Basic) }
            }
            SettingsCardGroup {
                SettingsCardRow(
                    Icons.Outlined.Phone,
                    "手机操控",
                    "${a11yStatus.shortLabel} · ${ApprovalPolicy.label(settings.approvalMode)}",
                ) { onOpen(SettingsPage.Phone) }
            }
            SettingsCardGroup {
                SettingsCardRow(
                    Icons.Outlined.List,
                    "文件访问",
                    if (grantCount == 0) "未授权文件或目录" else "已授权 $grantCount 项文件或目录",
                ) { onOpen(SettingsPage.Files) }
            }
            SettingsCardGroup {
                SettingsCardRow(
                    Icons.Outlined.Create,
                    "外观与交互",
                    "${ThemePalettes.label(settings.themeColor)} · $appearanceLabel · 震动${if (settings.streamingHapticsEnabled) "开" else "关"}",
                ) { onOpen(SettingsPage.Appearance) }
            }
            SettingsCardGroup {
                SettingsCardRow(
                    Icons.Outlined.Settings,
                    "高级连接",
                    "电脑助手、WorkBuddy、豆包助手",
                ) { onOpen(SettingsPage.Advanced) }
            }
            SettingsCardGroup {
                SettingsCardRow(
                    Icons.Outlined.Info,
                    "关于",
                    "DS 手机助手 ${if (version.isBlank()) "" else "v$version"} · 隐私与服务条款",
                ) { onOpen(SettingsPage.About) }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun BasicSettingsPage(
    vm: HarnessViewModel,
    initial: RuntimeSettings,
    snackbar: SnackbarHostState,
    testResult: ConnectionTestResult?,
    testing: Boolean,
    onBack: () -> Unit,
    onOpenAdvanced: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var model by remember { mutableStateOf(initial.modelName) }
    var limit by remember { mutableStateOf(initial.iterationLimit.toString()) }
    var systemPrompt by remember { mutableStateOf(initial.systemPrompt) }
    var promptExpanded by remember { mutableStateOf(false) }
    var testDetail by remember { mutableStateOf(false) }
    val latestFields = remember { arrayOf(apiKey, model, limit, systemPrompt) }
    latestFields[0] = apiKey; latestFields[1] = model; latestFields[2] = limit; latestFields[3] = systemPrompt
    val savedSignature = remember {
        mutableStateOf(listOf(initial.apiKey, initial.modelName, initial.iterationLimit.toString(), initial.systemPrompt).joinToString("\u0001"))
    }
    fun currentSignature(): String = latestFields.joinToString("\u0001")
    fun flushBasic() {
        val lim = latestFields[2].toIntOrNull()?.coerceIn(1, 16) ?: 8
        vm.autoSaveBasic(latestFields[0], latestFields[1].trim().ifBlank { ModelCapabilities.DEFAULT_MODEL }, lim, latestFields[3])
        savedSignature.value = currentSignature()
    }
    LaunchedEffect(apiKey, model, limit, systemPrompt) {
        if (currentSignature() != savedSignature.value) {
            delay(600)
            flushBasic()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (currentSignature() != savedSignature.value) flushBasic()
        }
    }
    val vision = ModelCapabilities.supportsVision(model)
    val thinking = ModelCapabilities.supportsThinking(model)
    SettingsScaffold(
        title = "基础",
        snackbar = snackbar,
        onBack = { flushBasic(); onBack() },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("所有修改会自动保存，无需点底部按钮。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.extraColors.onSurfaceTertiary)
            Surface(
                shape = RoundedCornerShape(DsRadius.r20), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline), modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("API Key", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = apiKey, onValueChange = { apiKey = it },
                        label = { Text("DeepSeek API Key") },
                        placeholder = { Text("sk-…") },
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(DsRadius.r14),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { flushBasic(); vm.testConnection(apiKey, model) },
                            enabled = !testing && (apiKey.isNotBlank() || initial.apiKey.isNotBlank()),
                            shape = RoundedCornerShape(DsRadius.r10),
                            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "测试连接" },
                        ) {
                            if (testing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (testing) "正在测试…" else "测试连接")
                        }
                        Text("Key 加密保存在本机", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.extraColors.onSurfaceTertiary)
                    }
                    testResult?.let { ConnectionTestBanner(it, testDetail) { testDetail = !testDetail } }
                }
            }

            Surface(
                shape = RoundedCornerShape(DsRadius.r20), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline), modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("模型", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = model, onValueChange = { model = it },
                        label = { Text("模型名称") }, singleLine = true,
                        shape = RoundedCornerShape(DsRadius.r14),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        CompactChip("deepseek-flash", model.trim() == ModelCapabilities.DEFAULT_MODEL) { model = ModelCapabilities.DEFAULT_MODEL }
                        CompactChip("deepseek-v4-pro", model.trim() == ModelCapabilities.PRO_MODEL) { model = ModelCapabilities.PRO_MODEL }
                    }
                    Text(
                        when {
                            vision && thinking -> "当前模型支持深度思考，也支持直接看图片。"
                            thinking -> "当前模型支持深度思考。"
                            else -> "当前自定义模型可能不支持思考或看图片，助手不会伪造思考内容。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(DsRadius.r20), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline), modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("单轮最大步数", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = limit, onValueChange = { limit = it.filter { ch -> ch.isDigit() }.take(2) },
                        label = { Text("1–16 步") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(DsRadius.r14),
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    Text("达到步数上限或触发风控保护时会自动停下并告诉你，不会无限循环。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Surface(
                shape = RoundedCornerShape(DsRadius.r20), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline), modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    TextButton(
                        onClick = { promptExpanded = !promptExpanded },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "自定义系统提示词" },
                    ) {
                        Text(if (promptExpanded) "收起自定义系统提示词" else "自定义系统提示词（可选）", style = MaterialTheme.typography.labelLarge)
                    }
                    if (promptExpanded) {
                        OutlinedTextField(
                            value = systemPrompt, onValueChange = { systemPrompt = it },
                            label = { Text("每次对话的第一条系统规则") },
                            minLines = 4, maxLines = 10,
                            shape = RoundedCornerShape(DsRadius.r14),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            onClick = { systemPrompt = DEFAULT_SYSTEM_PROMPT },
                            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "恢复默认系统提示词" },
                        ) { Text("恢复默认") }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun AccessibilitySettingsPage(
    vm: HarnessViewModel,
    a11yStatus: AccessibilityStatus,
    settings: RuntimeSettings,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val overlayGranted by vm.overlayPermGranted.collectAsStateWithLifecycle()
    val phoneRt by vm.phoneRuntimeState.collectAsStateWithLifecycle()

    // Keep status truthful on return from system settings / external Auto-Kill without requiring user tap.
    LaunchedEffect(Unit) {
        while (true) {
            vm.refreshAccessibilityStatus()
            delay(2000)
        }
    }

    SettingsScaffold(title = "无障碍", snackbar = snackbar, onBack = onBack) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = Spacing, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "无障碍状态卡：${a11yStatus.shortLabel}" },
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val dotColor = when (a11yStatus.code) {
                            AccessibilityStateCode.BOUND -> MaterialTheme.colorScheme.primary
                            AccessibilityStateCode.ENABLED_NOT_BOUND -> MaterialTheme.colorScheme.error
                            AccessibilityStateCode.RESTRICTED_SETTINGS -> MaterialTheme.colorScheme.error
                            AccessibilityStateCode.NOT_ENABLED -> MaterialTheme.colorScheme.outline
                        }
                        Box(Modifier.size(10.dp).background(dotColor, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a11yStatus.label, style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (a11yStatus.isReady) "工具已就绪：下一轮模型即可调用读屏/点击" else "未就绪：暂时只能打开应用和检测状态，连接成功后自动恢复读屏与点击",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(
                            onClick = { vm.refreshAccessibilityStatus() },
                            modifier = Modifier.semantics { contentDescription = "刷新无障碍状态" },
                        ) { Text("刷新") }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(a11yStatus.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                }
            }

            // 一键跳转：受限设置（应用信息）/ 无障碍 / OriginOS 后台白名单。
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("一键跳转系统设置", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { OriginOsSettingsGuide.openAccessibilitySettings(context) },
                            modifier = Modifier.weight(1f).semantics { contentDescription = "跳转无障碍设置页" },
                        ) { Text("无障碍设置") }
                        OutlinedButton(
                            onClick = { OriginOsSettingsGuide.openAppInfo(context) },
                            modifier = Modifier.weight(1f).semantics { contentDescription = "跳转应用信息允许受限设置" },
                        ) { Text("应用信息") }
                    }
                    Text(
                        "受限设置路径：应用信息 → 右上角菜单（⋮）→ 允许受限设置",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    OutlinedButton(
                        onClick = { OriginOsSettingsGuide.openOriginOsBatterySettings(context) },
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "跳转电池后台耗电管理" },
                    ) { Text("电池 → 后台耗电管理 / 电池优化白名单") }
                    OutlinedButton(
                        onClick = { OriginOsSettingsGuide.openOriginOsAutoStartSettings(context) },
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "跳转自启动与关联启动管理" },
                    ) { Text("自启动与关联启动（i 管家）") }
                }
            }

            // iQOO / OriginOS 适配提示卡片。
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "iQOO OriginOS 适配提示卡片" },
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("iQOO / OriginOS 后台保活与受限设置", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Text(
                        "OriginOS（Android 13+）会清理后台进程并自动关闭无障碍绑定，表现为「已启用但未绑定」。跨 App 操控已启用前台服务保活，但仍需完成以下白名单设置：",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OriginOsSettingsGuide.backgroundSteps.forEach { (title, desc) ->
                        Column {
                            Text("• $title", style = MaterialTheme.typography.labelMedium)
                            Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("「允许受限设置」操作步骤：", style = MaterialTheme.typography.labelMedium)
                    OriginOsSettingsGuide.restrictedSteps.forEachIndexed { idx, s ->
                        Text("${idx + 1}. $s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // 悬浮窗审批 + 通知审批权限卡片。
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("跨 App 审批方式", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (overlayGranted) "悬浮审批条：已授权（在目标 App 上方显示「拒绝 / 允许一次 / 停止」）"
                        else "悬浮审批条：未授权（自动降级为通知审批或回应用内审批，并给出明确提示）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(
                        onClick = { OriginOsSettingsGuide.openOverlaySettings(context) },
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "授权悬浮窗审批条" },
                    ) { Text(if (overlayGranted) "管理悬浮窗权限" else "授权悬浮窗审批条") }
                    val notifEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
                    Text(
                        if (notifEnabled) "通知审批：已开启" else "通知权限未开启：点下方按钮开启通知，避免漏收审批通知",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (notifEnabled) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                    if (!notifEnabled) {
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName),
                                    )
                                }
                            },
                        ) { Text("去开启通知权限") }
                    }
                    if (phoneRt.foregroundServiceRunning) {
                        Text("前台保活服务：运行中（常驻通知点击即可停止）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            if (vm.phoneEnabled) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = settings.phoneComplianceAccepted,
                        onCheckedChange = {
                            vm.setPhoneCompliance(it)
                            scope.launch { snackbar.showSnackbar(if (it) "已记录风险确认" else "已取消风险确认") }
                        },
                    )
                    Text("我了解手机操控可能触发第三方 App 风控，并愿意承担相应风险", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
            } else {
                Text("当前安装包不提供手机操控入口。", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun FileSettingsPage(
    vm: HarnessViewModel,
    grants: List<FileGrant>,
    allFilesGranted: Boolean,
    allFilesEnabled: Boolean,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
    onPickFile: () -> Unit,
    onPickTree: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showAllFilesRisk by remember { mutableStateOf(false) }
    SettingsScaffold(title = "文件访问", snackbar = snackbar, onBack = onBack) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = Spacing, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "助手只能访问你通过系统文件选择器明确授权的文件或目录，以及 App 私有目录。不申请存储权限；每次列出、读取、写入前都会先请你确认。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPickFile, modifier = Modifier.weight(1f).semantics { contentDescription = "授权文件" }) { Text("授权文件") }
                OutlinedButton(onClick = onPickTree, modifier = Modifier.weight(1f).semantics { contentDescription = "授权目录" }) { Text("授权目录") }
            }
            Text("已授权文件/目录", style = MaterialTheme.typography.titleSmall)
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("App 私有目录", style = MaterialTheme.typography.bodySmall)
                            Text("始终可用，仅本应用可见", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (grants.isEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                        Text(
                            "还没有授权任何文件或目录。点击上方「授权文件」或「授权目录」，在系统文件选择器里选择后会显示在这里。",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 10.dp),
                        )
                    } else {
                        grants.forEach { grant ->
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(grant.displayName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(if (grant.isTree) "目录 · 可列出/搜索/新建文件" else "文件 · 可读取/覆盖", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(
                                    onClick = {
                                        vm.revokeFileGrant(grant.uri)
                                        scope.launch { snackbar.showSnackbar("已撤销授权") }
                                    },
                                    modifier = Modifier.semantics { contentDescription = "撤销授权 ${grant.displayName}" },
                                ) { Text("撤销", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
            if (vm.allFilesAccessAvailable) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text("更多权限", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = allFilesEnabled && allFilesGranted,
                        onCheckedChange = { checked -> if (checked) showAllFilesRisk = true else vm.setAllFilesAccess(false) },
                    )
                    Text("所有文件访问权限", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                }
                Text(
                    when {
                        allFilesEnabled && allFilesGranted -> "已开启。仍只能访问共享存储中的普通文件；每次写入/读取依旧需要你单独审批。"
                        allFilesEnabled -> "尚未获得系统授权，请重新打开开关并到系统设置中允许。"
                        else -> "默认关闭。开启后助手可访问共享存储文件，风险更高；仅特定安装包提供。"
                    },
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (showAllFilesRisk) {
        AlertDialog(
            onDismissRequest = { showAllFilesRisk = false },
            title = { Text("开启所有文件访问？") },
            text = {
                Text(
                    "这是面向高级用户的高风险选项，风险明显更高：\n\n" +
                        "• 开启后，助手只会在你每次审批后读取或写入共享存储中的文件；\n" +
                        "• 共享存储可能包含照片、文档、下载内容等敏感信息；\n" +
                        "• 仍无法访问其他 App 的私有目录和系统目录，写入依旧逐次审批。\n\n" +
                        "确定要继续并前往系统设置授权吗？",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showAllFilesRisk = false
                        vm.setAllFilesAccess(true)
                        openAllFilesSettings(context)
                    },
                    modifier = Modifier.semantics { contentDescription = "去系统设置授权所有文件访问" },
                ) { Text("去系统设置授权") }
            },
            dismissButton = { TextButton(onClick = { showAllFilesRisk = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun ApprovalSettingsPage(
    vm: HarnessViewModel,
    settings: RuntimeSettings,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var trustStep by remember { mutableIntStateOf(0) }
    var trustChecked by remember { mutableStateOf(false) }
    val options = listOf(
        Triple(ApprovalPolicy.EVERY_TIME, "逐次确认（推荐）", "每个需要审批的工具都会弹出审批卡，由你逐个决定。"),
        Triple(ApprovalPolicy.SENSITIVE_ONLY, "仅敏感操作确认", "读取已授权文件、写笔记等非敏感操作不再逐个弹卡；跨应用手机操作、写文件、金融支付和删除清理仍必须确认。"),
        Triple(ApprovalPolicy.TRUST, "信任模式", "非敏感操作自动放行并仅给极简提示；跨应用手机操作、写文件、金融支付和删除清理仍强制弹审批卡。"),
    )
    SettingsScaffold(title = "审批方式", snackbar = snackbar, onBack = onBack) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = Spacing, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "参考社区客户端的三档确认设计：放宽非敏感步骤的确认频率，但密码、支付、跨应用与删除等敏感动作永远交给你决定。",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            options.forEach { (id, title, desc) ->
                val selected = settings.approvalMode == id
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (id == ApprovalPolicy.TRUST && selected.not()) {
                                trustStep = 1
                                trustChecked = false
                            } else {
                                vm.setApprovalMode(id)
                                scope.launch { snackbar.showSnackbar("已切换为「${ApprovalPolicy.label(id)}」") }
                            }
                        }
                        .semantics { contentDescription = "审批方式：$title，${if (selected) "已选中" else "未选中"}" },
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = selected,
                            onClick = null,
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleSmall)
                            Spacer(Modifier.height(2.dp))
                            Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("任何档位都不放宽的底线", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text("• 密码、验证码、支付/转账等敏感内容：始终弹审批卡或交还本人操作\n• 跨应用手机操作（打开 App、读屏、点击、输入、返回等）：始终弹审批卡\n• 文件写入与删除/清理/卸载类操作：始终弹审批卡\n• 金融/银行/证券类 App：仍需先在应用选择器中显式白名单\n• 风控熔断与限速：跨会话保持，新建对话无法绕过", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (trustStep == 1) {
        AlertDialog(
            onDismissRequest = { trustStep = 0 },
            title = { Text("信任模式风险提示（1/2）") },
            text = { Text("开启后，读取文件、联网搜索、写笔记等非敏感步骤会在不弹审批卡的情况下直接执行。\n\n网页、文件或屏幕中的恶意文字可能误导助手执行你不期望的读取或搜索。敏感操作（跨应用操控、写文件、支付、删除等）仍会弹审批卡。\n\n确定进入下一步确认吗？") },
            confirmButton = {
                TextButton(onClick = { trustStep = 2 }, modifier = Modifier.semantics { contentDescription = "下一步信任模式风险确认" }) { Text("继续") }
            },
            dismissButton = { TextButton(onClick = { trustStep = 0 }) { Text("取消") } },
        )
    }
    if (trustStep == 2) {
        AlertDialog(
            onDismissRequest = { trustStep = 0 },
            title = { Text("最终确认（2/2）：开启信任模式？") },
            text = {
                Column {
                    Text("信任模式仅放宽非敏感操作；金融白名单、风控熔断与敏感审批卡继续生效，且可在本页随时切回逐次确认。")
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = trustChecked, onCheckedChange = { trustChecked = it })
                        Text("我已了解上述风险，仍要开启信任模式", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = trustChecked,
                    onClick = {
                        trustStep = 0
                        vm.setApprovalMode(ApprovalPolicy.TRUST)
                        scope.launch { snackbar.showSnackbar("已开启信任模式") }
                    },
                    modifier = Modifier.semantics { contentDescription = "确认开启信任模式" },
                ) { Text("我了解风险，开启", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { trustStep = 0 }) { Text("取消") } },
        )
    }
}

@Composable
private fun AppearanceSettingsPage(vm: HarnessViewModel, settings: RuntimeSettings, onBack: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    SettingsScaffold(title = "外观与交互", snackbar = snackbar, onBack = onBack) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsCardGroup {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("外观", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色").forEach { (mode, label) ->
                            CompactChip(label, settings.appearance == mode, description = "外观：$label") { vm.setAppearance(mode) }
                        }
                    }
                }
            }

            SettingsCardGroup {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("主题色（低饱和配色）", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemePalettes.IDS.take(3).forEach { id ->
                            ThemeColorSwatch(id, !settings.followWallpaper && settings.themeColor == id, Modifier.weight(1f)) {
                                vm.setTheme(id, false)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemePalettes.IDS.drop(3).forEach { id ->
                            ThemeColorSwatch(id, !settings.followWallpaper && settings.themeColor == id, Modifier.weight(1f)) {
                                vm.setTheme(id, false)
                            }
                        }
                    }
                }
            }

            SettingsCardGroup {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("字体大小", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("compact" to "紧凑", "standard" to "标准", "large" to "大号").forEach { (id, label) ->
                            CompactChip(label, settings.fontScalePreset == id, description = "字体大小：$label") { vm.setFontScalePreset(id) }
                        }
                    }
                }
            }

            SettingsCardGroup {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("流式输出震动", style = MaterialTheme.typography.titleSmall)
                            Text("逐字揭示时给极轻的触感反馈，停顿合并、绝不嗡鸣。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = settings.streamingHapticsEnabled,
                            onCheckedChange = { vm.setStreamingHaptics(it) },
                            modifier = Modifier.semantics { contentDescription = "流式输出震动开关" },
                        )
                    }
                    if (settings.streamingHapticsEnabled) {
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("light" to "轻", "medium" to "中", "follow_system" to "跟随系统").forEach { (id, label) ->
                                CompactChip(
                                    label,
                                    settings.streamingHapticsIntensity == id,
                                    description = "震动强度：$label",
                                ) { vm.setStreamingHaptics(true, id) }
                            }
                        }
                    }
                }
            }

            SettingsCardGroup {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("减少动画", style = MaterialTheme.typography.titleSmall)
                        Text("开启后保留逐字显示，关闭渐入、弹簧变形和边缘渐隐。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = settings.reduceMotion,
                        onCheckedChange = { vm.setReduceMotion(it) },
                        modifier = Modifier.semantics { contentDescription = "减少动画开关" },
                    )
                }
            }

            SettingsCardGroup {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    BrandLogo(size = 44.dp)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text("DS 手机助手", style = MaterialTheme.typography.titleSmall)
                        Text("统一品牌图标 · 深蓝底白色极简符号", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ThemeColorSwatch(id: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scheme = ThemePalettes.scheme(id, dark = false)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surface,
                RoundedCornerShape(DsRadius.r14),
            )
            .heightIn(min = 48.dp)
            .pressableClickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp)
            .semantics { contentDescription = "主题色：${ThemePalettes.label(id)}，${if (selected) "已选中" else "未选中"}" },
    ) {
        Box(
            Modifier.size(28.dp).background(scheme.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = scheme.onPrimary, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(ThemePalettes.label(id), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AboutSettingsPage(vm: HarnessViewModel, snackbar: SnackbarHostState, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmClearKey by remember { mutableStateOf(false) }
    var confirmClearSessions by remember { mutableStateOf(false) }
    val pkgInfo = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    }
    val version = pkgInfo?.versionName ?: "0.14.0"
    val versionCode = pkgInfo?.let { if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong() } ?: 14L
    SettingsScaffold(title = "关于", snackbar = snackbar, onBack = onBack) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                BrandLogo(64.dp)
                Spacer(Modifier.height(12.dp))
                Text("DS 手机助手", style = MaterialTheme.typography.titleLarge)
                Text("版本 $version（$versionCode）", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SettingsCardGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("隐私说明", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "你的对话、笔记和设置默认保存在这台手机的本地数据库里；API Key 使用系统加密存储保存。联网对话只会把必要上下文发送给你配置的模型服务，搜索词只会发送给搜索服务。任何有副作用的操作都需要你审批，拒绝后不会执行。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SettingsCardGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("服务条款与使用边界", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "请仅在你拥有或获授权的设备和应用上使用自动操控功能。跨应用点击、清理和输入可能触发第三方应用风控或账号限制，助手不会绕过限速、风控熔断或金融白名单。重要支付与密码操作请亲自完成。",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            SettingsCardGroup {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    TextButton(
                        onClick = { confirmClearKey = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "清除 API Key" },
                    ) { Text("清除本机保存的 API Key", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    TextButton(
                        onClick = { confirmClearSessions = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "清空全部会话" },
                    ) { Text("清空全部会话", color = MaterialTheme.colorScheme.error) }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (confirmClearKey) {
        AlertDialog(
            onDismissRequest = { confirmClearKey = false },
            title = { Text("清除 API Key？") },
            text = { Text("清除后需要重新填写才能继续对话，聊天记录不受影响。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearKey = false
                        vm.clearApiKey()
                        scope.launch { snackbar.showSnackbar("已清除 API Key") }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "确认清除 API Key" },
                ) { Text("清除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClearKey = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消") } },
        )
    }
    if (confirmClearSessions) {
        AlertDialog(
            onDismissRequest = { confirmClearSessions = false },
            title = { Text("清空全部会话？") },
            text = { Text("所有会话的消息和任务进度都会被删除，且无法恢复。API Key 和设置会保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClearSessions = false
                        vm.clearAllSessions()
                        scope.launch { snackbar.showSnackbar("已清空全部会话") }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "确认清空全部会话" },
                ) { Text("清空全部", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClearSessions = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消") } },
        )
    }
}

@Composable
private fun AdvancedSettingsPage(
    vm: HarnessViewModel,
    settings: RuntimeSettings,
    snackbar: SnackbarHostState,
    onBack: () -> Unit,
) {
    var pcHost by remember { mutableStateOf(settings.pcRelayHost) }
    var pcPort by remember { mutableStateOf(settings.pcRelayPort.toString()) }
    var pcToken by remember { mutableStateOf("") }
    var wbBaseUrl by remember { mutableStateOf(settings.workbuddyBaseUrl) }
    var wbAuthMode by remember { mutableStateOf(settings.workbuddyAuthMode) }
    var wbToken by remember { mutableStateOf("") }
    var doubaoEnabled by remember { mutableStateOf(settings.doubaoEnabled) }
    var doubaoProxy by remember { mutableStateOf(settings.doubaoProxyUrl) }
    var details by remember { mutableStateOf(false) }
    var searchExpanded by remember { mutableStateOf(false) }
    var provider by remember { mutableStateOf(settings.webSearchProvider) }
    var webBaseUrl by remember { mutableStateOf(settings.webSearchBaseUrl) }
    var webKey by remember { mutableStateOf("") }

    val latest = remember { arrayOf(pcHost, pcPort, pcToken, wbBaseUrl, wbAuthMode, wbToken, doubaoProxy, provider, webBaseUrl, webKey) }
    latest[0] = pcHost; latest[1] = pcPort; latest[2] = pcToken; latest[3] = wbBaseUrl; latest[4] = wbAuthMode
    latest[5] = wbToken; latest[6] = doubaoProxy; latest[7] = provider; latest[8] = webBaseUrl; latest[9] = webKey
    val latestFlags = remember { booleanArrayOf(doubaoEnabled) }
    latestFlags[0] = doubaoEnabled
    val savedSignature = remember { mutableStateOf("") }

    fun currentSignature(): String = latest.joinToString("\u0001") + "|" + latestFlags[0]
    fun flushAdvanced() {
        vm.autoSaveAdvanced(
            pcHost = latest[0],
            pcPort = latest[1].toIntOrNull() ?: 8787,
            pcToken = latest[2],
            wbBaseUrl = latest[3],
            wbAuthMode = latest[4],
            wbToken = latest[5],
            doubaoEnabled = latestFlags[0],
            doubaoProxyUrl = latest[6],
            webProvider = latest[7],
            webBaseUrl = latest[8],
            webKey = latest[9],
        )
        savedSignature.value = currentSignature()
    }
    LaunchedEffect(Unit) {
        pcToken = vm.settingsRepo.getSecret(SecretKeys.PC_RELAY_TOKEN)
        wbToken = vm.settingsRepo.getSecret(SecretKeys.WORKBUDDY_TOKEN)
        webKey = vm.settingsRepo.getSecret(SecretKeys.WEB_SEARCH_KEY)
        savedSignature.value = currentSignature()
    }
    LaunchedEffect(pcHost, pcPort, pcToken, wbBaseUrl, wbAuthMode, wbToken, doubaoEnabled, doubaoProxy, provider, webBaseUrl, webKey) {
        if (savedSignature.value.isNotEmpty() && currentSignature() != savedSignature.value) {
            delay(650)
            flushAdvanced()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            if (savedSignature.value.isNotEmpty() && currentSignature() != savedSignature.value) flushAdvanced()
        }
    }

    SettingsScaffold(title = "高级连接", snackbar = snackbar, onBack = { flushAdvanced(); onBack() }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("连接你自己的其他助手服务；不配置不会影响本机聊天。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SettingsCardGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("电脑助手", style = MaterialTheme.typography.titleSmall)
                    Text("让同一无线网络下的电脑帮你处理文件或命令。每次执行仍会在手机上征求你的同意。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(value = pcHost, onValueChange = { pcHost = it }, label = { Text("电脑的局域网地址") }, singleLine = true, shape = RoundedCornerShape(DsRadius.r14), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = pcPort, onValueChange = { pcPort = it.filter { ch -> ch.isDigit() }.take(5) }, label = { Text("端口号") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, shape = RoundedCornerShape(DsRadius.r14), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = pcToken, onValueChange = { pcToken = it }, label = { Text("连接密钥") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, shape = RoundedCornerShape(DsRadius.r14), modifier = Modifier.fillMaxWidth())
                    Text(if (settings.pcRelayHost.isBlank()) "状态：未配置" else "状态：已填写地址（若连接失败请检查密钥与电脑是否在线）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.extraColors.onSurfaceTertiary)
                }
            }

            SettingsCardGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("WorkBuddy", style = MaterialTheme.typography.titleSmall)
                    Text("连接你的 WorkBuddy 工作空间。地址或令牌有误时保持停用，不会代替你盲目点击。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(value = wbBaseUrl, onValueChange = { wbBaseUrl = it }, label = { Text("服务地址") }, singleLine = true, shape = RoundedCornerShape(DsRadius.r14), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = wbAuthMode, onValueChange = { wbAuthMode = it }, label = { Text("登录方式（一般留空）") }, singleLine = true, shape = RoundedCornerShape(DsRadius.r14), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = wbToken, onValueChange = { wbToken = it }, label = { Text("访问令牌") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, shape = RoundedCornerShape(DsRadius.r14), modifier = Modifier.fillMaxWidth())
                }
            }

            SettingsCardGroup {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("豆包助手", style = MaterialTheme.typography.titleSmall)
                            Text("使用你自己准备的豆包接口服务，默认关闭。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = doubaoEnabled, onCheckedChange = { doubaoEnabled = it }, modifier = Modifier.semantics { contentDescription = "启用豆包助手" })
                    }
                    OutlinedTextField(value = doubaoProxy, onValueChange = { doubaoProxy = it }, label = { Text("豆包连接服务地址") }, singleLine = true, shape = RoundedCornerShape(DsRadius.r14), modifier = Modifier.fillMaxWidth())
                }
            }

            SettingsCardGroup {
                Column(Modifier.padding(16.dp)) {
                    TextButton(onClick = { searchExpanded = !searchExpanded }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(if (searchExpanded) "收起联网搜索服务选项" else "联网搜索服务选项（可选）", style = MaterialTheme.typography.labelLarge)
                    }
                    if (searchExpanded) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("official" to "DeepSeek 官方", "duckduckgo" to "DuckDuckGo（免 Key）", "tavily" to "Tavily", "serper" to "Serper", "searxng" to "SearXNG").forEach { (id, label) ->
                                CompactChip(label, provider == id, description = "搜索服务：$label") { provider = id }
                            }
                        }
                        if (provider != "official" && provider != "duckduckgo") {
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(value = webBaseUrl, onValueChange = { webBaseUrl = it }, label = { Text("搜索服务地址") }, singleLine = true, shape = RoundedCornerShape(DsRadius.r14), modifier = Modifier.fillMaxWidth())
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(value = webKey, onValueChange = { webKey = it }, label = { Text("搜索服务密钥") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, shape = RoundedCornerShape(DsRadius.r14), modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            SettingsCardGroup {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    TextButton(
                        onClick = { details = !details },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = if (details) "收起查看详情" else "查看详情" },
                    ) {
                        Icon(if (details) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (details) "收起详情" else "查看详情")
                    }
                    if (details) {
                        Text(
                            "安全与排错说明：\n" +
                                "• 电脑助手只允许连接家庭或办公网络中的私有地址，密钥错误时一律拒绝连接。若提示连接不上，请确认手机和电脑在同一个无线网络。\n" +
                                "• 连接密钥错误：检查电脑端服务显示的密钥是否与手机填写的一致（区分大小写）。\n" +
                                "• WorkBuddy 只在官方接口配置完整且令牌有效时启用；网络异常时自动停用外部工具。\n" +
                                "• 联网搜索只读取公开网页，会自动拦截本机和内网地址以保护隐私。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 12.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingsSectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun AppearancePill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)) else null,
        modifier = Modifier
            .clickable(onClick = onClick)
            .semantics { contentDescription = "外观：$label${if (selected) "，已选中" else ""}" },
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun ConnectionTestBanner(result: ConnectionTestResult, detail: Boolean, onToggleDetail: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (result.ok) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
        else MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (result.ok) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                    contentDescription = null,
                    tint = if (result.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    result.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (result.ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                if (!result.ok) {
                    TextButton(
                        onClick = onToggleDetail,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    ) { Text(if (detail) "收起详情" else "查看详情", style = MaterialTheme.typography.labelSmall) }
                }
            }
            if (!result.ok && detail) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "错误码：${result.code}${if (result.detail.isBlank()) "" else "\n${result.detail}"}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Installed-app picker for the financial allowlist (LAUNCHER query, no broad package permission).
// ---------------------------------------------------------------------------

private data class InstalledApp(val packageName: String, val label: String, val icon: ImageBitmap?)

@Composable
fun AppPickerDialog(
    initial: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<InstalledApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf(initial) }
    var confirmStep by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) {
            runCatching {
                val pm = context.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val seen = mutableSetOf<String>()
                pm.queryIntentActivities(intent, 0).mapNotNull { ri ->
                    val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                    if (!seen.add(pkg)) return@mapNotNull null
                    val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
                    val icon = runCatching { ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull()
                    InstalledApp(pkg, label, icon)
                }.sortedBy { it.label.lowercase() }
            }.getOrDefault(emptyList())
        }
        loading = false
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp)) {
                Text("选择允许操控的 App", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "默认全部不选。带「金融类」标记的 App 默认禁用；勾选并再次确认后才会放行。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                if (loading) {
                    Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                    }
                } else if (apps.isEmpty()) {
                    Text("没有找到可选择的 App", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 16.dp))
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(apps, key = { it.packageName }) { app ->
                            val checked = app.packageName in selected
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selected = if (checked) selected - app.packageName else selected + app.packageName }
                                    .padding(vertical = 4.dp)
                                    .semantics {
                                        contentDescription = "App ${app.label}${if (isFinancialPackage(app.packageName)) "，金融类" else ""}，${if (checked) "已选中" else "未选中"}"
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { on ->
                                        selected = if (on) selected + app.packageName else selected - app.packageName
                                    },
                                )
                                if (app.icon != null) {
                                    Image(
                                        bitmap = app.icon,
                                        contentDescription = null,
                                        modifier = Modifier.size(30.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(app.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (isFinancialPackage(app.packageName)) {
                                        Text("金融类", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(
                        onClick = {
                            if (selected == initial) onDismiss()
                            else if (selected.isEmpty()) onConfirm(emptySet())
                            else confirmStep = true
                        },
                        modifier = Modifier.weight(1f).semantics { contentDescription = "确认选择，已选 ${selected.size} 个" },
                    ) { Text("确认选择（${selected.size}）") }
                }
            }
        }
    }

    if (confirmStep) {
        val financialCount = selected.count { isFinancialPackage(it) }
        AlertDialog(
            onDismissRequest = { confirmStep = false },
            title = { Text("确认允许操控这些 App？") },
            text = {
                Text(
                    "你选中了 ${selected.size} 个 App" +
                        (if (financialCount > 0) "，其中 $financialCount 个是金融类" else "") +
                        "。放行后，助手仍会在每次操作前单独请你确认；但自动化操作可能触发目标 App 的风控，请自行评估。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmStep = false
                        onConfirm(selected)
                    },
                    modifier = Modifier.semantics { contentDescription = "二次确认放行选中的 App" },
                ) { Text("确认放行") }
            },
            dismissButton = { TextButton(onClick = { confirmStep = false }) { Text("再想想") } },
        )
    }
}

// ---------------------------------------------------------------------------
// SAF helpers.
// ---------------------------------------------------------------------------

private fun persistUriPermission(context: Context, uri: Uri) {
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    runCatching {
        context.contentResolver.takePersistableUriPermission(uri, flags)
    }.recoverCatching {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

private fun openAllFilesSettings(context: Context) {
    val packageUri = Uri.parse("package:${context.packageName}")
    val direct = Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)
    runCatching { context.startActivity(direct) }.recoverCatching {
        context.startActivity(Intent(AndroidSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }
}

// ---------------------------------------------------------------------------
// Data helpers.
// ---------------------------------------------------------------------------

private fun buildFeed(snap: HarnessSnapshot): List<FeedItem> {
    val messages = snap.messages.sortedBy { it.seq }
    val tracesById = snap.traces.associateBy { it.id }
    val used = mutableSetOf<String>()
    val resultByCall = messages.filter { it.role == "tool" && it.toolCallId != null }
        .associateBy { it.toolCallId!! }
    val out = mutableListOf<FeedItem>()
    for (msg in messages) {
        if (msg.role == "tool") {
            if (msg.toolCallId == null || !tracesById.containsKey(msg.toolCallId)) out += FeedItem.Chat(msg)
            continue
        }
        // Never render blank shell assistant bubbles (pure tool-call records or interrupted empty replies).
        val blankShell = msg.role == "assistant" && msg.content.isBlank() &&
            (msg.toolCallsJson.isNullOrBlank() || msg.reasoningContent.isNullOrBlank())
        if (!blankShell) {
            out += FeedItem.Chat(msg)
        }
        val ids = runCatching {
            val arr = JSONArray(msg.toolCallsJson)
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id") }
        }.getOrDefault(emptyList())
        ids.forEach { id ->
            val trace = tracesById[id]
            if (trace != null && used.add(id)) out += FeedItem.Tool(trace, resultByCall[id]?.content)
        }
    }
    snap.traces.sortedBy { it.createdAt }.forEach { trace ->
        if (used.add(trace.id)) out += FeedItem.Tool(trace, resultByCall[trace.id]?.content)
    }
    return out
}

private fun prettyJson(raw: String): String = runCatching {
    org.json.JSONObject(raw).toString(2)
}.getOrElse { raw }

private fun formatRelativeTime(ts: Long): String {
    if (ts <= 0L) return "新对话"
    val now = System.currentTimeMillis()
    val diff = now - ts
    return when {
        diff < 60_000L -> "刚刚"
        diff < 3_600_000L -> "${diff / 60_000L} 分钟前"
        diff < 86_400_000L && SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date(ts)) ==
            SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date(now)) ->
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
        diff < 172_800_000L -> "昨天"
        else -> SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(ts))
    }
}
