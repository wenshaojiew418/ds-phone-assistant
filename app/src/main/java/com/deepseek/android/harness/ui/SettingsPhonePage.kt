package com.deepseek.android.harness.ui

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import com.deepseek.android.harness.data.RuntimeSettings
import com.deepseek.android.harness.harness.ApprovalPolicy
import com.deepseek.android.harness.phone.AccessibilityStateCode
import com.deepseek.android.harness.phone.AccessibilityStatus
import com.deepseek.android.harness.phone.OriginOsSettingsGuide
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneControlSettingsPage(
    vm: HarnessViewModel,
    settings: RuntimeSettings,
    onBack: () -> Unit,
    onOpenFullA11yGuide: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val a11yStatus by vm.accessibilityStatus.collectAsState()
    val overlayGranted by vm.overlayPermGranted.collectAsState()
    var showAppPicker by remember { mutableStateOf(false) }
    var allowlist by remember(settings.phoneAllowlist) { mutableStateOf(settings.phoneAllowlist) }
    var trustStep by remember { mutableIntStateOf(0) }
    var trustChecked by remember { mutableStateOf(false) }
    var originGuideExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            vm.refreshAccessibilityStatus()
            delay(2000L)
        }
    }

    androidx.compose.material3.Scaffold(
        modifier = Modifier.fillMaxSize().imePadding(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
                TopAppBar(
                    title = { Text("手机操控", style = MaterialTheme.typography.titleMedium) },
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
        bottomBar = { Box(Modifier.navigationBarsPadding()) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. Accessibility state + one-tap jumps + restricted settings / OriginOS guide.
            PhoneGroupCard(title = "无障碍状态与连接") {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val dot = if (a11yStatus.isReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                    Box(Modifier.size(8.dp).background(dot, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(a11yStatus.shortLabel, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = { vm.refreshAccessibilityStatus() },
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "刷新无障碍状态" },
                    ) { Text("刷新") }
                }
                Text(a11yStatus.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (a11yStatus.isReady) "读屏、点击、输入等能力会在每次发送前自动准备好。"
                    else "连接成功后，读屏和点击能力会自动开启，无需反复重发。",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.extraColors.onSurfaceTertiary,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { OriginOsSettingsGuide.openAccessibilitySettings(context) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "跳转无障碍设置页" },
                    ) { Text("去开启无障碍") }
                    OutlinedButton(
                        onClick = { OriginOsSettingsGuide.openAppInfo(context) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "跳转应用信息允许受限设置" },
                    ) { Text("应用信息") }
                }
                Text(
                    "若开关灰色不可点：应用信息 → 右上角菜单（⋮）→ 允许受限设置",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { OriginOsSettingsGuide.openOriginOsBatterySettings(context) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "跳转电池后台耗电管理" },
                    ) { Text("后台耗电") }
                    OutlinedButton(
                        onClick = { OriginOsSettingsGuide.openOriginOsAutoStartSettings(context) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "跳转自启动与关联启动管理" },
                    ) { Text("自启动") }
                }
                TextButton(
                    onClick = onOpenFullA11yGuide,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "打开 OriginOS 保活完整指引" },
                ) { Text("查看 OriginOS 保活完整指引") }

                // Compact iQOO/OriginOS hint card always visible (not hidden behind engineering text).
                Surface(
                    shape = RoundedCornerShape(DsRadius.r14),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("iQOO / OriginOS 后台保活提示", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "为避免系统清理后台导致操控中断，建议：允许后台高耗电、开启自启动与关联启动、在最近任务给本 App 加锁。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = { originGuideExpanded = !originGuideExpanded },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(if (originGuideExpanded) "收起保活步骤" else "查看详细保活步骤")
                            Icon(
                                if (originGuideExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        if (originGuideExpanded) {
                            OriginOsSettingsGuide.backgroundSteps.forEach { (title, desc) ->
                                Text("• $title", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                                Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (vm.shizukuSupported) {
                val shizukuStatus by vm.shizukuStatus.collectAsState()
                LaunchedEffect(Unit) {
                    while (true) {
                        vm.refreshShizukuStatus()
                        delay(2_000L)
                    }
                }
                PhoneGroupCard(title = "Shizuku Shell 通用命令通道") {
                    val st = shizukuStatus
                    Text(
                        when {
                            st == null -> "正在检测 Shizuku 状态…"
                            st.isReady -> "已就绪（uid=${st.uid ?: 2000}）：模型可通过 shizuku_shell 组合执行通用命令"
                            st.code.name == "PERMISSION_NOT_GRANTED" -> "未授权：${st.detail}"
                            else -> "${st.code.name}：${st.detail}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (st?.isReady == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { contentDescription = "Shizuku 状态，${st?.code?.name ?: "检测中"}" },
                    )
                    if (st != null && !st.isReady) {
                        Text(st.nextStep, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { vm.requestShizukuPermission() },
                            enabled = st?.isReady != true,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "请求 Shizuku 授权按钮" },
                        ) { Text("请求 Shizuku 授权") }
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    val i = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                                    if (i != null) context.startActivity(i)
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "打开 Shizuku 管理器按钮" },
                        ) { Text("打开 Shizuku") }
                    }
                }
            }

            // Cross-App approval surfaces (overlay + notification).
            PhoneGroupCard(title = "跨应用审批呈现") {
                val notifEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
                Text(
                    if (overlayGranted) "悬浮审批卡已开启：操作其他 App 时可直接在屏幕上方确认。"
                    else "未开启悬浮窗权限：审批会自动改用通知提醒或回到本 App 确认。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { OriginOsSettingsGuide.openOverlaySettings(context) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { contentDescription = "授权悬浮窗审批条" },
                    ) { Text(if (overlayGranted) "管理悬浮窗" else "开启悬浮审批") }
                    if (!notifEnabled) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName),
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) { Text("开启通知") }
                    }
                }
            }

            // 2. Approval policy / confirmation style.
            PhoneGroupCard(title = "审批策略与确认方式") {
                val options = listOf(
                    Triple(ApprovalPolicy.EVERY_TIME, "逐次确认（推荐）", "每个需要执行的操作都先问你，绝不自动放行。"),
                    Triple(ApprovalPolicy.SENSITIVE_ONLY, "仅敏感操作确认", "读文件、搜索等非敏感步骤少打扰；手机操控、写入与支付仍需确认。"),
                    Triple(ApprovalPolicy.TRUST, "信任模式", "非敏感步骤直接执行；跨应用操控、支付、删除和风控熔断仍然强制拦截。"),
                )
                options.forEach { (id, title, desc) ->
                    val selected = settings.approvalMode == id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressableClickable {
                                if (id == ApprovalPolicy.TRUST && !selected) {
                                    trustStep = 1
                                    trustChecked = false
                                } else vm.setApprovalMode(id)
                            }
                            .semantics { contentDescription = "审批方式：$title，${if (selected) "已选中" else "未选中"}" }
                            .padding(vertical = 6.dp)
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.titleSmall)
                            Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            // 3. Financial apps allowlist.
            if (vm.phoneEnabled) {
                PhoneGroupCard(title = "允许操控的金融类 App") {
                    Text(
                        "默认不操作银行、支付、证券类应用。只有你在这里显式勾选并二次确认的 App，才会允许发起操作；每次执行前仍会单独请你审批。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { showAppPicker = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = "选择允许操控的 App，已选 ${allowlist.size} 个" },
                    ) { Text("选择允许的 App（已选 ${allowlist.size} 个）") }
                }

                // 4. Compliance acknowledgement.
                PhoneGroupCard(title = "合规确认") {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Checkbox(
                            checked = settings.phoneComplianceAccepted,
                            onCheckedChange = { vm.setPhoneCompliance(it) },
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "我了解自动操作其他 App 可能触发对方风控或账号限制，愿意自行确认后使用",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            initial = allowlist,
            onDismiss = { showAppPicker = false },
            onConfirm = { picked ->
                allowlist = picked
                vm.savePhoneAllowlistOnly(picked)
                showAppPicker = false
            },
        )
    }

    if (trustStep == 1) {
        AlertDialog(
            onDismissRequest = { trustStep = 0 },
            title = { Text("信任模式风险提示（1/2）") },
            text = { Text("开启后，读取文件、联网搜索等非敏感步骤会在不弹卡片的情况下直接执行。\n\n跨应用操控、写文件、支付、删除与金融风控限制仍会保护。确定进入下一步确认吗？") },
            confirmButton = {
                TextButton(onClick = { trustStep = 2 }, modifier = Modifier.heightIn(min = 48.dp)) { Text("继续") }
            },
            dismissButton = {
                TextButton(onClick = { trustStep = 0 }, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消") }
            },
        )
    }
    if (trustStep == 2) {
        AlertDialog(
            onDismissRequest = { trustStep = 0 },
            title = { Text("最终确认（2/2）：开启信任模式？") },
            text = {
                Column {
                    Text("信任模式只放宽非敏感步骤；金融白名单、风控熔断与敏感审批卡继续生效，可随时改回逐次确认。")
                    Spacer(Modifier.height(8.dp))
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
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("我了解风险，开启", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { trustStep = 0 }, modifier = Modifier.heightIn(min = 48.dp)) { Text("取消") }
            },
        )
    }
}

@Composable
private fun PhoneGroupCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(DsRadius.r20),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.5.dp, MaterialTheme.extraColors.hairline),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 6.dp))
            content()
        }
    }
}
