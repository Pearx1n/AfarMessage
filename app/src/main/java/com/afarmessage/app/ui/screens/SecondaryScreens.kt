package com.afarmessage.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.engine.ChannelSender
import com.afarmessage.app.engine.RhinoJsEngine
import com.afarmessage.app.model.*
import com.afarmessage.app.service.*
import com.afarmessage.app.ui.components.DurationUnitInput
import com.afarmessage.app.ui.components.afarFloatingShadow
import com.afarmessage.app.ui.components.rubberVerticalOverscroll
import com.afarmessage.app.ui.theme.LocalAfarColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SecondaryPageScaffold(
    title: String,
    subtitle: String = "",
    performanceMode: Boolean,
    onBack: () -> Unit,
    topActions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val c = LocalAfarColors.current
    Scaffold(
        containerColor = c.bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bg, titleContentColor = c.textPrimary),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = c.textPrimary)
                    }
                },
                title = {
                    Column {
                        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle.isNotBlank()) {
                            Text(subtitle, fontSize = 11.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                },
                actions = topActions
            )
        },
        bottomBar = bottomBar
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .rubberVerticalOverscroll(enabled = !performanceMode)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content
        )
    }
}

// =========================================================================
// 1. Full-Screen Log Troubleshooting Detail Page
// =========================================================================
@Composable
fun LogDetailScreen(
    log: LogEntry,
    performanceMode: Boolean,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalAfarColors.current
    val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()) }
    val statusColor = if (log.success) c.green else c.danger

    fun copyAll() {
        val text = buildString {
            appendLine("标题: ${log.title}")
            appendLine("时间: ${fmt.format(Date(log.timestamp))}")
            appendLine("分类: ${log.category} | 状态: ${if (log.success) "成功" else "异常"}")
            if (log.errorCode.isNotBlank()) appendLine("错误码: ${log.errorCode} (${ErrorCodes.describe(log.errorCode)})")
            appendLine("--- 详情 ---")
            appendLine(log.detail)
            if (log.traceJson.isNotBlank()) {
                appendLine("--- 节点执行链路 ---")
                appendLine(log.traceJson)
            }
            if (log.rawMessage.isNotBlank()) {
                appendLine("--- 原始消息 ---")
                appendLine(log.rawMessage)
            }
        }
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("AfarMessageLog", text))
        Toast.makeText(ctx, "✓ 已复制完整排错信息", Toast.LENGTH_SHORT).show()
    }

    SecondaryPageScaffold(
        title = "日志排错详情",
        subtitle = fmt.format(Date(log.timestamp)),
        performanceMode = performanceMode,
        onBack = onBack,
        topActions = {
            IconButton(onClick = { copyAll() }) {
                Icon(Icons.Default.ContentCopy, contentDescription = "复制", tint = c.green)
            }
        }
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.card,
            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth().afarFloatingShadow()
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(statusColor.copy(alpha = 0.18f)).padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(if (log.success) "执行成功" else "执行异常", fontSize = 11.sp, color = statusColor, fontWeight = FontWeight.SemiBold)
                    }
                    if (log.errorCode.isNotBlank()) {
                        Box(
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c.danger.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(log.errorCode, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.danger, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Text(log.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                if (log.errorCode.isNotBlank()) {
                    Text("错误说明：${ErrorCodes.describe(log.errorCode)}", fontSize = 12.sp, color = c.amber)
                }
            }
        }

        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("执行摘要 / 报错内容", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                Text(log.detail.ifBlank { "(无)" }, fontSize = 13.sp, color = c.textPrimary)
            }
        }

        if (log.traceJson.isNotBlank()) {
            Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("节点执行链路 (Trace)", fontSize = 12.sp, color = c.purple, fontWeight = FontWeight.SemiBold)
                    Text(log.traceJson, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                }
            }
        }

        if (log.rawMessage.isNotBlank()) {
            Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("原始消息正文", fontSize = 12.sp, color = c.blue, fontWeight = FontWeight.SemiBold)
                    Text(log.rawMessage, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                }
            }
        }

        OutlinedButton(onClick = { copyAll() }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("一键复制完整排错信息")
        }
    }
}

// =========================================================================
// 2. Full-Screen Permissions & Keep-Alive Guide
// =========================================================================
@Composable
fun PermissionsGuideScreen(
    permItems: List<PermissionStatusItem>,
    performanceMode: Boolean,
    onRequestRuntimePerms: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalAfarColors.current

    SecondaryPageScaffold(
        title = "权限与后台引导",
        subtitle = "切回 App 自动刷新体检状态",
        performanceMode = performanceMode,
        onBack = onBack,
        topActions = {
            TextButton(onClick = onRefresh) { Text("刷新", color = c.green) }
        }
    ) {
        permItems.forEach { item ->
            val stColor = if (item.granted) c.green else if (item.required) c.danger else c.amber
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = c.card,
                border = BorderStroke(1.dp, if (item.granted) c.border else stColor.copy(alpha = 0.4f)),
                onClick = {
                    if (item.key == "sms" || item.key == "phone" || item.key == "post_notif") {
                        onRequestRuntimePerms()
                    } else {
                        PermissionChecker.openPermissionPage(ctx, item.key)
                    }
                },
                modifier = Modifier.fillMaxWidth().afarFloatingShadow()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(item.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                            if (item.required) {
                                Text("必需", fontSize = 10.sp, color = c.danger)
                            }
                        }
                        Text(item.subtitle, fontSize = 11.sp, color = c.textSecondary)
                        Text(item.statusText, fontSize = 11.sp, color = stColor, fontWeight = FontWeight.Medium)
                    }
                    Icon(
                        if (item.granted) Icons.Default.CheckCircle else Icons.Default.ChevronRight,
                        contentDescription = null,
                        tint = stColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

// =========================================================================
// 3. Full-Screen Process Watchdog & Heartbeat Settings
// =========================================================================
@Composable
fun WatchdogSettingsScreen(
    config: AppConfig,
    permItems: List<PermissionStatusItem>,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalAfarColors.current
    val wd = config.watchdog
    var lowBat by remember { mutableStateOf(wd.lowBatteryEnabled) }
    var threshold by remember { mutableStateOf(wd.lowBatteryThreshold.toString()) }
    var discAlert by remember { mutableStateOf(wd.serviceDisconnectAlert) }
    var permAlert by remember { mutableStateOf(wd.permissionRevokeAlert) }
    var alertChId by remember { mutableStateOf(wd.alertChannelId) }
    var hbOn by remember { mutableStateOf(wd.heartbeatEnabled) }
    var hbUrl by remember { mutableStateOf(wd.heartbeatUrl) }
    var hbMin by remember { mutableStateOf(wd.heartbeatIntervalMinutes.toString()) }
    val initKa = wd.safeTargetKeepAlive()
    var kaEnabled by remember { mutableStateOf(initKa.enabled) }
    var kaPkgs by remember { mutableStateOf(initKa.targetPackages.joinToString(",")) }
    var kaInterval by remember { mutableStateOf(initKa.checkIntervalSeconds.toString()) }
    var kaForceBg by remember { mutableStateOf(initKa.forceBackgroundIfForeground) }
    var kaRecoverAnr by remember { mutableStateOf(initKa.recoverOnFreezeOrCrash) }
    var kaGrace by remember { mutableStateOf(initKa.userIdleGraceSeconds.toString()) }
    val bgItem = permItems.firstOrNull { it.key == "battery" }
    val autoItem = permItems.firstOrNull { it.key == "autostart" }

    SecondaryPageScaffold(
        title = "进程守护 · 自启 · 心跳",
        subtitle = "断连延迟复查防误报 · 恢复自动推送通知",
        performanceMode = config.performanceMode,
        onBack = onBack,
        bottomBar = {
            Surface(color = c.card, border = BorderStroke(1.dp, c.border)) {
                Button(
                    onClick = {
                        ConfigRepository.updateConfig {
                            it.copy(
                                watchdog = it.watchdog.copy(
                                    lowBatteryEnabled = lowBat,
                                    lowBatteryThreshold = threshold.toIntOrNull() ?: 20,
                                    serviceDisconnectAlert = discAlert,
                                    permissionRevokeAlert = permAlert,
                                    alertChannelId = alertChId,
                                    heartbeatEnabled = hbOn,
                                    heartbeatUrl = hbUrl.trim(),
                                    heartbeatIntervalMinutes = hbMin.toIntOrNull() ?: 20,
                                    targetKeepAlive = TargetAppKeepAliveConfig(
                                        enabled = kaEnabled,
                                        targetPackages = kaPkgs.split(",", "\n", " ").map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                                        checkIntervalSeconds = (kaInterval.toIntOrNull() ?: 45).coerceIn(30, 60),
                                        forceBackgroundIfForeground = kaForceBg,
                                        recoverOnFreezeOrCrash = kaRecoverAnr,
                                        userIdleGraceSeconds = (kaGrace.toIntOrNull() ?: 20).coerceIn(5, 120)
                                    )
                                )
                            )
                        }
                        Toast.makeText(ctx, "✓ 守护配置已保存", Toast.LENGTH_SHORT).show()
                        onBack()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = c.green, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().padding(14.dp)
                ) { Text("✓ 保存守护配置", fontWeight = FontWeight.SemiBold) }
            }
        }
    ) {
        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("后台与自启动实时状态", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("允许后台无限制运行", fontSize = 13.sp, color = c.textPrimary)
                    Text(bgItem?.statusText ?: "待检测", fontSize = 12.sp, color = if (bgItem?.granted == true) c.green else c.danger)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("应用自启动状态", fontSize = 13.sp, color = c.textPrimary)
                    Text(autoItem?.statusText ?: "待确认", fontSize = 12.sp, color = if (autoItem?.granted == true) c.green else c.danger)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { PermissionChecker.openPermissionPage(ctx, "battery") }, modifier = Modifier.weight(1f)) { Text("前往后台设置", fontSize = 12.sp) }
                    OutlinedButton(onClick = { PermissionChecker.openVendorAutoStart(ctx) }, modifier = Modifier.weight(1f)) { Text("前往自启动", fontSize = 12.sp) }
                }
            }
        }

        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("异常告警与恢复通知", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("低电量预警", fontSize = 13.sp, color = c.textPrimary)
                    Switch(checked = lowBat, onCheckedChange = { lowBat = it })
                }
                OutlinedTextField(value = threshold, onValueChange = { threshold = it }, label = { Text("低电量阈值 (%)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("服务断开 / 划掉告警与恢复通知", fontSize = 13.sp, color = c.textPrimary)
                    Switch(checked = discAlert, onCheckedChange = { discAlert = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("权限撤回巡检告警与恢复通知", fontSize = 13.sp, color = c.textPrimary)
                    Switch(checked = permAlert, onCheckedChange = { permAlert = it })
                }
                Text("守护告警接收通道：", fontSize = 12.sp, color = c.textSecondary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = alertChId.isBlank(), onClick = { alertChId = "" }, label = { Text("默认首条启用通道", fontSize = 11.sp) })
                    config.channels.forEach { ch ->
                        FilterChip(selected = alertChId == ch.id, onClick = { alertChId = ch.id }, label = { Text(ch.name, fontSize = 11.sp) })
                    }
                }
            }
        }

        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("防漏消息守护（防止软件停在聊天页不弹通知）", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                Surface(shape = RoundedCornerShape(10.dp), color = c.bg, border = BorderStroke(1.dp, Color(0xFFF59E0B).copy(alpha = 0.45f))) {
                    Text(
                        "使用提示：需开启无障碍权限，建议用于无锁屏密码的专用备用机。平时在后台零打扰，绝不会自动把软件切到前台。",
                        fontSize = 11.sp,
                        color = Color(0xFFF59E0B),
                        modifier = Modifier.padding(10.dp)
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("开启防漏消息后台巡检", fontSize = 13.sp, color = c.textPrimary)
                    Switch(checked = kaEnabled, onCheckedChange = { kaEnabled = it })
                }
                OutlinedTextField(value = kaPkgs, onValueChange = { kaPkgs = it }, label = { Text("要守护的软件包名（多个用逗号隔开）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                DurationUnitInput(
                    label = "防漏消息检查间隔",
                    totalSeconds = kaInterval.toIntOrNull() ?: 45,
                    minSeconds = 10,
                    maxSeconds = 3600,
                    onSecondsChange = { kaInterval = it.toString() }
                )
                DurationUnitInput(
                    label = "手动操作保护时长",
                    totalSeconds = kaGrace.toIntOrNull() ?: 20,
                    minSeconds = 5,
                    maxSeconds = 600,
                    onSecondsChange = { kaGrace = it.toString() }
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("软件停在主界面时自动退回桌面", fontSize = 13.sp, color = c.textPrimary)
                    Switch(checked = kaForceBg, onCheckedChange = { kaForceBg = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("软件卡死或闪退弹窗时自动重启", fontSize = 13.sp, color = c.textPrimary)
                    Switch(checked = kaRecoverAnr, onCheckedChange = { kaRecoverAnr = it })
                }
            }
        }

        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("外部心跳上报 (Uptime Kuma / Healthchecks)", fontSize = 13.sp, color = c.textPrimary)
                    Switch(checked = hbOn, onCheckedChange = { hbOn = it })
                }
                OutlinedTextField(value = hbUrl, onValueChange = { hbUrl = it }, label = { Text("心跳 URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                DurationUnitInput(
                    label = "心跳上报间隔",
                    totalSeconds = (hbMin.toIntOrNull() ?: 20) * 60,
                    minSeconds = 60,
                    maxSeconds = 86400,
                    onSecondsChange = { hbMin = (it / 60).coerceAtLeast(1).toString() }
                )
            }
        }
    }
}

// =========================================================================
// 4. Full-Screen Keywords Library
// =========================================================================
@Composable
fun KeywordsManagerScreen(
    config: AppConfig,
    onBack: () -> Unit
) {
    val c = LocalAfarColors.current
    var newName by remember { mutableStateOf("") }
    var newVal by remember { mutableStateOf("") }

    SecondaryPageScaffold(
        title = "关键词标签库",
        subtitle = "在规则条件中一键点选复用",
        performanceMode = config.performanceMode,
        onBack = onBack
    ) {
        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("新增关键词标签", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = newName, onValueChange = { newName = it }, label = { Text("标签别名 (如 验证码)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = newVal, onValueChange = { newVal = it }, label = { Text("实际匹配内容 (支持 *通配符* 或 /正则/)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        if (newName.isNotBlank() && newVal.isNotBlank()) {
                            ConfigRepository.updateConfig { cfg -> cfg.copy(keywords = cfg.keywords + KeywordTag(name = newName.trim(), value = newVal.trim())) }
                            newName = ""; newVal = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("+ 添加到词库") }
            }
        }

        config.keywords.forEach { kw ->
            Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(kw.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                        Text(kw.value, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                    }
                    IconButton(onClick = {
                        ConfigRepository.updateConfig { cfg -> cfg.copy(keywords = cfg.keywords.filterNot { it.id == kw.id }) }
                    }) { Icon(Icons.Default.Delete, contentDescription = "删除", tint = c.danger, modifier = Modifier.size(18.dp)) }
                }
            }
        }
    }
}

// =========================================================================
// 5. Full-Screen Channel Editor (with Unlimited SMTP Recipients & Test-Before-Save)
// =========================================================================
@Composable
fun ChannelEditorScreen(
    initialChannel: ChannelConfig,
    performanceMode: Boolean,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalAfarColors.current
    val scope = rememberCoroutineScope()

    var name by remember(initialChannel.id) { mutableStateOf(initialChannel.name) }
    var type by remember(initialChannel.id) { mutableStateOf(initialChannel.type) }
    val s = remember(initialChannel.id) { mutableStateMapOf<String, String>().apply { putAll(initialChannel.settings) } }
    var proxyMode by remember(initialChannel.id) { mutableStateOf(initialChannel.safeProxyMode()) }
    var cpType by remember(initialChannel.id) { mutableStateOf(initialChannel.customProxy?.type ?: "HTTP") }
    var cpHost by remember(initialChannel.id) { mutableStateOf(initialChannel.customProxy?.host.orEmpty()) }
    var cpPort by remember(initialChannel.id) { mutableStateOf((initialChannel.customProxy?.port ?: 7890).toString()) }
    var cpUser by remember(initialChannel.id) { mutableStateOf(initialChannel.customProxy?.username.orEmpty()) }
    var cpPass by remember(initialChannel.id) { mutableStateOf(initialChannel.customProxy?.password.orEmpty()) }
    var testOk by remember(initialChannel.id) { mutableStateOf(false) }
    var testMsg by remember(initialChannel.id) { mutableStateOf("请先点击底部「▶ 测试通道」验证连通后再保存") }

    fun buildCandidate() = initialChannel.copy(
        name = name.ifBlank { type.label },
        type = type,
        proxyMode = proxyMode,
        customProxy = if (proxyMode == "CUSTOM") ProxyConfig(true, cpType, cpHost.trim(), cpPort.toIntOrNull() ?: 7890, cpUser.trim(), cpPass) else null,
        settings = s.toMap()
    )

    SecondaryPageScaffold(
        title = "配置转发通道",
        subtitle = type.label,
        performanceMode = performanceMode,
        onBack = onBack,
        bottomBar = {
            Surface(color = c.card, border = BorderStroke(1.dp, c.border)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            testMsg = "正在发送测试消息..."
                            scope.launch {
                                val tel = DeviceTelemetry.capture(ctx)
                                val res = ChannelSender.send(buildCandidate(), "彼信通道测试", "通道连通正常！\n${tel.formatSummary(true, true)}", allowEnqueueRetry = false)
                                if (res.isSuccess) {
                                    testOk = true
                                    testMsg = "✓ 测试成功：${res.getOrDefault("OK").take(80)}"
                                } else {
                                    testOk = false
                                    testMsg = "× 测试失败：${res.exceptionOrNull()?.message}"
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("▶ 测试通道") }
                    Button(
                        onClick = {
                            if (!testOk) {
                                Toast.makeText(ctx, "请先点击「▶ 测试通道」验证连通", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            val built = buildCandidate().copy(enabled = true)
                            ConfigRepository.updateConfig { cfg ->
                                val exists = cfg.channels.any { it.id == built.id }
                                cfg.copy(channels = if (exists) cfg.channels.map { if (it.id == built.id) built else it } else cfg.channels + built)
                            }
                            Toast.makeText(ctx, "✓ 通道已保存生效", Toast.LENGTH_SHORT).show()
                            onBack()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (testOk) c.green else c.chipBg,
                            contentColor = if (testOk) Color.Black else c.textSecondary
                        ),
                        modifier = Modifier.weight(1f)
                    ) { Text(if (testOk) "✓ 保存通道" else "测试通过后保存", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    ) {
        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it; testOk = false }, label = { Text("通道名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("选择推送平台", fontSize = 12.sp, color = c.textSecondary)
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChannelType.entries.forEach { ct ->
                        FilterChip(selected = type == ct, onClick = { type = ct; testOk = false }, label = { Text(ct.label, fontSize = 11.sp) })
                    }
                }
            }
        }

        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("平台参数配置", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                when (type) {
                    ChannelType.BARK -> {
                        OutlinedTextField(value = s["url"].orEmpty(), onValueChange = { s["url"] = it; testOk = false }, label = { Text("Bark URL (含 Key)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = s["group"] ?: "彼信", onValueChange = { s["group"] = it }, label = { Text("分组") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    ChannelType.SMTP -> {
                        OutlinedTextField(value = s["host"] ?: "smtp.163.com", onValueChange = { s["host"] = it; testOk = false }, label = { Text("SMTP 服务器") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = s["port"] ?: "465", onValueChange = { s["port"] = it; testOk = false }, label = { Text("端口 (SSL 465 / TLS 587)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = s["username"].orEmpty(), onValueChange = { s["username"] = it; testOk = false }, label = { Text("发件邮箱") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = s["password"].orEmpty(), onValueChange = { s["password"] = it; testOk = false }, label = { Text("客户端授权码") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(
                            value = s["to"].orEmpty(),
                            onValueChange = { s["to"] = it; testOk = false },
                            label = { Text("收件人邮箱 (不限人数，逗号/分号/换行分隔)") },
                            singleLine = false,
                            minLines = 2,
                            maxLines = 6,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(value = s["subject"] ?: "彼信通知 - {{line1}}", onValueChange = { s["subject"] = it }, label = { Text("动态主题模板") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    ChannelType.DINGTALK, ChannelType.FEISHU -> {
                        OutlinedTextField(value = s["webhook"].orEmpty(), onValueChange = { s["webhook"] = it; testOk = false }, label = { Text("Webhook URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = s["secret"].orEmpty(), onValueChange = { s["secret"] = it; testOk = false }, label = { Text("加签 Secret (可选)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    ChannelType.WECOM_BOT -> OutlinedTextField(value = s["webhook"].orEmpty(), onValueChange = { s["webhook"] = it; testOk = false }, label = { Text("企微 Webhook URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    ChannelType.TELEGRAM -> {
                        OutlinedTextField(value = s["token"].orEmpty(), onValueChange = { s["token"] = it; testOk = false }, label = { Text("Bot Token") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = s["chatId"].orEmpty(), onValueChange = { s["chatId"] = it; testOk = false }, label = { Text("Chat ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    ChannelType.PUSHPLUS -> OutlinedTextField(value = s["token"].orEmpty(), onValueChange = { s["token"] = it; testOk = false }, label = { Text("PushPlus Token") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    ChannelType.SERVERCHAN -> OutlinedTextField(value = s["sendKey"].orEmpty(), onValueChange = { s["sendKey"] = it; testOk = false }, label = { Text("Server酱 SendKey") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    ChannelType.NTFY -> {
                        OutlinedTextField(value = s["url"] ?: "https://ntfy.sh", onValueChange = { s["url"] = it; testOk = false }, label = { Text("ntfy 服务器地址 (支持自建)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = s["topic"].orEmpty(), onValueChange = { s["topic"] = it; testOk = false }, label = { Text("Topic 主题名 (必填)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = s["token"].orEmpty(), onValueChange = { s["token"] = it }, label = { Text("Bearer Token (可选)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = s["priority"] ?: "3", onValueChange = { s["priority"] = it }, label = { Text("优先级 (1-5)") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = s["tags"].orEmpty(), onValueChange = { s["tags"] = it }, label = { Text("Tags (逗号分隔)") }, singleLine = true, modifier = Modifier.weight(1.4f))
                        }
                        OutlinedTextField(value = s["clickUrl"].orEmpty(), onValueChange = { s["clickUrl"] = it }, label = { Text("点击跳转 URL (可选)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    ChannelType.GOTIFY -> {
                        OutlinedTextField(value = s["url"].orEmpty(), onValueChange = { s["url"] = it; testOk = false }, label = { Text("Gotify 服务器地址 (如 https://gotify.example.com)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = s["token"].orEmpty(), onValueChange = { s["token"] = it; testOk = false }, label = { Text("App Token (必填)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = s["priority"] ?: "5", onValueChange = { s["priority"] = it }, label = { Text("优先级 (默认 5)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    ChannelType.WEBHOOK -> OutlinedTextField(value = s["url"].orEmpty(), onValueChange = { s["url"] = it; testOk = false }, label = { Text("HTTP POST URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }

                HorizontalDivider(color = c.border)
                Text("分流代理策略", fontSize = 12.sp, color = c.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("GLOBAL" to "跟随全局", "DIRECT" to "强制直连", "CUSTOM" to "独立代理").forEach { (k, lbl) ->
                        FilterChip(selected = proxyMode == k, onClick = { proxyMode = k; testOk = false }, label = { Text(lbl, fontSize = 11.sp) })
                    }
                }
                if (proxyMode == "CUSTOM") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("HTTP", "SOCKS5").forEach { pt ->
                            FilterChip(selected = cpType == pt, onClick = { cpType = pt; testOk = false }, label = { Text(pt, fontSize = 11.sp) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = cpHost, onValueChange = { cpHost = it; testOk = false }, label = { Text("代理主机") }, singleLine = true, modifier = Modifier.weight(1.6f))
                        OutlinedTextField(value = cpPort, onValueChange = { cpPort = it.filter { ch -> ch.isDigit() }; testOk = false }, label = { Text("端口") }, singleLine = true, modifier = Modifier.weight(0.8f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = cpUser, onValueChange = { cpUser = it }, label = { Text("用户名(选填)") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = cpPass, onValueChange = { cpPass = it }, label = { Text("密码(选填)") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (testOk) c.green.copy(alpha = 0.10f) else c.card,
            border = BorderStroke(1.dp, if (testOk) c.green.copy(alpha = 0.45f) else if (testMsg.startsWith("×")) c.danger.copy(alpha = 0.5f) else c.border),
            modifier = Modifier.fillMaxWidth().afarFloatingShadow()
        ) {
            Text(
                testMsg,
                fontSize = 12.sp,
                color = if (testOk) c.green else if (testMsg.startsWith("×")) c.danger else c.textSecondary,
                modifier = Modifier.padding(14.dp)
            )
        }
    }
}

// =========================================================================
// 6. Full-Screen Rhino JS Script Editor
// =========================================================================
@Composable
fun ScriptEditorScreen(
    initialTask: JsTask,
    performanceMode: Boolean,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalAfarColors.current
    val scope = rememberCoroutineScope()

    var name by remember(initialTask.id) { mutableStateOf(initialTask.name) }
    var hour by remember(initialTask.id) { mutableStateOf(initialTask.hour.toString()) }
    var minute by remember(initialTask.id) { mutableStateOf(initialTask.minute.toString()) }
    var jitter by remember(initialTask.id) { mutableStateOf(initialTask.jitterMinutes.toString()) }
    var script by remember(initialTask.id) { mutableStateOf(initialTask.script) }
    var testOut by remember(initialTask.id) { mutableStateOf("") }

    SecondaryPageScaffold(
        title = "定时 JS 脚本编排",
        subtitle = "纯 JVM Mozilla Rhino · 20 秒超时保护",
        performanceMode = performanceMode,
        onBack = onBack,
        bottomBar = {
            Surface(color = c.card, border = BorderStroke(1.dp, c.border)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                testOut = "正在试跑脚本..."
                                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    RhinoJsEngine.runScript(script, "", name)
                                }
                                testOut = if (r.success) "✓ 成功：\n${r.logs.joinToString("\n").ifBlank { r.output.ifBlank { "执行完成" } }}"
                                else "× 失败：${r.error}"
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("▶ 试跑脚本") }
                    Button(
                        onClick = {
                            val built = initialTask.copy(
                                name = name.ifBlank { "定时脚本" },
                                hour = (hour.toIntOrNull() ?: 8).coerceIn(0, 23),
                                minute = (minute.toIntOrNull() ?: 0).coerceIn(0, 59),
                                jitterMinutes = (jitter.toIntOrNull() ?: 5).coerceIn(0, 30),
                                script = script
                            )
                            ConfigRepository.updateConfig { cfg ->
                                val exists = cfg.jsTasks.any { it.id == built.id }
                                cfg.copy(jsTasks = if (exists) cfg.jsTasks.map { if (it.id == built.id) built else it } else cfg.jsTasks + built)
                            }
                            if (built.enabled) TaskScheduler.scheduleTask(ctx, built)
                            Toast.makeText(ctx, "✓ 脚本已保存", Toast.LENGTH_SHORT).show()
                            onBack()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = c.green, contentColor = Color.Black),
                        modifier = Modifier.weight(1f)
                    ) { Text("✓ 保存脚本", fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    ) {
        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("任务名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = hour, onValueChange = { hour = it }, label = { Text("时 (0-23)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = minute, onValueChange = { minute = it }, label = { Text("分 (0-59)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = jitter, onValueChange = { jitter = it }, label = { Text("抖动(分)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
            }
        }
        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("JS 脚本代码（支持 log / httpGet / httpPostJson / notify / wol / sleep / clickText）", fontSize = 11.sp, color = c.textSecondary)
                OutlinedTextField(
                    value = script,
                    onValueChange = { script = it },
                    modifier = Modifier.fillMaxWidth().height(260.dp),
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                )
            }
        }
        if (testOut.isNotBlank()) {
            Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, if (testOut.startsWith("✓")) c.green.copy(alpha = 0.5f) else c.danger.copy(alpha = 0.5f)), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
                Text(testOut, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = if (testOut.startsWith("✓")) c.green else c.danger, modifier = Modifier.padding(12.dp))
            }
        }
    }
}

// =========================================================================
// 7. Full-Screen WoL Manager (LAN Scanner + NetBIOS MAC + Saved Devices)
// =========================================================================
@Composable
fun WolManagerScreen(
    config: AppConfig,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalAfarColors.current
    val scope = rememberCoroutineScope()
    val liveCfg by ConfigRepository.config.collectAsState()

    var name by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    var hostIp by remember { mutableStateOf("") }
    var bcast by remember { mutableStateOf(LanScanner.detectLocalSubnet().second) }
    var status by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var scanProgress by remember { mutableStateOf("") }
    var discovered by remember { mutableStateOf<List<LanDeviceInfo>>(emptyList()) }
    var pendingSaveDevice by remember { mutableStateOf<LanDeviceInfo?>(null) }

    SecondaryPageScaffold(
        title = "局域网设备唤醒 (WoL)",
        subtitle = "支持局域网并发扫描 & Windows/SMB 真实 MAC 抓取",
        performanceMode = config.performanceMode,
        onBack = onBack
    ) {
        if (status.isNotBlank()) {
            Surface(shape = RoundedCornerShape(12.dp), color = c.green.copy(alpha = 0.12f), border = BorderStroke(1.dp, c.green.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth()) {
                Text(status, fontSize = 12.sp, color = c.green, modifier = Modifier.padding(12.dp))
            }
        }

        if (liveCfg.wolDevices.isNotEmpty()) {
            Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("已保存设备（${liveCfg.wolDevices.size} 台）", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                    liveCfg.wolDevices.forEachIndexed { idx, dev ->
                        val devIcon = when {
                            dev.name.contains("NAS", true) || dev.name.contains("飞牛") -> Icons.Default.Storage
                            dev.name.contains("路由") -> Icons.Default.Router
                            else -> Icons.Default.Computer
                        }
                        Surface(shape = RoundedCornerShape(12.dp), color = c.bg, border = BorderStroke(1.dp, c.border)) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(devIcon, contentDescription = null, tint = c.green, modifier = Modifier.size(18.dp))
                                    Text(
                                        "#${idx + 1} · ${dev.name}",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = c.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (dev.hostIp.isNotBlank()) {
                                        TextButton(
                                            onClick = {
                                                scope.launch {
                                                    status = "正在检测 ${dev.hostIp} ..."
                                                    val online = WolService.pingHost(dev.hostIp)
                                                    status = if (online) "✓ ${dev.name} (${dev.hostIp}) 当前在线！" else "× ${dev.name} 当前未响应"
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                            modifier = Modifier.height(28.dp)
                                        ) { Text("检测", fontSize = 11.sp, color = c.blue) }
                                    }
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                val r = WolService.wake(dev.mac, dev.broadcastIp, dev.port)
                                                status = r.getOrElse { "唤醒失败: ${it.message}" }
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) { Text("唤醒", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold) }
                                    IconButton(
                                        onClick = {
                                            ConfigRepository.updateConfig { it.copy(wolDevices = it.wolDevices.filterNot { d -> d.id == dev.id }) }
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) { Icon(Icons.Default.Delete, contentDescription = "删除", tint = c.danger, modifier = Modifier.size(16.dp)) }
                                }
                                Text(
                                    "${dev.mac}  ·  ${dev.hostIp.ifBlank { dev.broadcastIp }}",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = c.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !scanning,
                    onClick = {
                        scanning = true; scanProgress = "正在并发扫描局域网活跃设备..."
                        scope.launch {
                            discovered = LanScanner.scanSubnet { done, found -> scanProgress = "扫描进度 $done / 254 · 已发现 $found 台" }
                            scanning = false
                            scanProgress = "发现 ${discovered.size} 台在线设备"
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (scanning) scanProgress else "🔍 扫描当前局域网设备") }
                if (scanProgress.isNotBlank() && !scanning) Text(scanProgress, fontSize = 11.sp, color = c.textSecondary)
                discovered.forEachIndexed { idx, d ->
                    Surface(shape = RoundedCornerShape(10.dp), color = c.bg, border = BorderStroke(1.dp, c.border)) {
                        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Computer, contentDescription = null, tint = c.blue, modifier = Modifier.size(18.dp))
                            Column(Modifier.weight(1f)) {
                                Text("#${idx + 1} ${d.hostname} (${d.ip})", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                                Text(d.mac.ifBlank { "MAC需手动补填 · ${d.deviceType}" }, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                            }
                            TextButton(onClick = {
                                if (d.mac.isNotBlank()) {
                                    ConfigRepository.updateConfig { it.copy(wolDevices = it.wolDevices + WolDevice(name = d.hostname, mac = d.mac, broadcastIp = d.broadcastIp, hostIp = d.ip)) }
                                    status = "✓ 已自动保存「${d.hostname}」(${d.mac})"
                                } else {
                                    pendingSaveDevice = d
                                }
                            }) { Text(if (d.mac.isNotBlank()) "+ 保存" else "填入", color = c.green, fontSize = 11.sp) }
                        }
                    }
                }
            }
        }

        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("手动添加设备", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("设备名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text("MAC 地址 (AA:BB:CC:DD:EE:FF)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = hostIp, onValueChange = { hostIp = it }, label = { Text("局域网 IP (用于 Ping 检测)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = bcast, onValueChange = { bcast = it }, label = { Text("子网广播地址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    if (name.isNotBlank() && mac.isNotBlank()) {
                        ConfigRepository.updateConfig { it.copy(wolDevices = it.wolDevices + WolDevice(name = name.trim(), mac = mac.trim(), broadcastIp = bcast.trim(), hostIp = hostIp.trim())) }
                        status = "✓ 已添加到唤醒列表：${name.trim()}"
                        name = ""; mac = ""; hostIp = ""
                    } else Toast.makeText(ctx, "请填写设备名称和 MAC 地址", Toast.LENGTH_SHORT).show()
                }, modifier = Modifier.fillMaxWidth()) { Text("+ 保存到唤醒列表") }
            }
        }
    }

    pendingSaveDevice?.let { d ->
        var devName by remember(d) { mutableStateOf(d.hostname) }
        var devMac by remember(d) { mutableStateOf(d.mac) }
        AlertDialog(
            onDismissRequest = { pendingSaveDevice = null },
            containerColor = c.card,
            title = { Text("补填 MAC · ${d.ip}", color = c.textPrimary, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = devName, onValueChange = { devName = it }, label = { Text("设备名称") }, singleLine = true)
                    OutlinedTextField(value = devMac, onValueChange = { devMac = it }, label = { Text("MAC 地址") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (devMac.isNotBlank()) {
                        ConfigRepository.updateConfig { it.copy(wolDevices = it.wolDevices + WolDevice(name = devName.ifBlank { d.ip }, mac = devMac.trim(), broadcastIp = d.broadcastIp, hostIp = d.ip)) }
                        status = "✓ 已保存设备：$devName"
                        pendingSaveDevice = null
                    }
                }) { Text("✓ 保存", color = c.green) }
            },
            dismissButton = { TextButton(onClick = { pendingSaveDevice = null }) { Text("取消") } }
        )
    }
}

// =========================================================================
// 8. Full-Screen Runtime Monitor & Daily/Weekly/Monthly Report Settings
// =========================================================================
@Composable
fun ReportSettingsScreen(
    config: AppConfig,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalAfarColors.current
    val scope = rememberCoroutineScope()
    val rc = config.reportConfig
    var daily by remember { mutableStateOf(rc.dailyEnabled) }
    var weekly by remember { mutableStateOf(rc.weeklyEnabled) }
    var monthly by remember { mutableStateOf(rc.monthlyEnabled) }
    var delivery by remember { mutableStateOf(rc.deliveryMode) }
    var chId by remember { mutableStateOf(rc.channelId) }
    var showUp by remember { mutableStateOf(rc.showUptime) }
    var showRam by remember { mutableStateOf(rc.showRam) }
    var showCpu by remember { mutableStateOf(rc.showCpu) }
    var showPre by remember { mutableStateOf(rc.showPressure) }
    var sendMsg by remember { mutableStateOf("") }

    SecondaryPageScaffold(
        title = "运行监控 & 日/周/月报",
        subtitle = "自定义侧边栏实时指标与周期统计汇报",
        performanceMode = config.performanceMode,
        onBack = onBack,
        bottomBar = {
            Surface(color = c.card, border = BorderStroke(1.dp, c.border)) {
                Button(
                    onClick = {
                        ConfigRepository.updateConfig {
                            it.copy(
                                reportConfig = ReportConfig(
                                    dailyEnabled = daily, weeklyEnabled = weekly, monthlyEnabled = monthly,
                                    deliveryMode = delivery, channelId = chId,
                                    showUptime = showUp, showRam = showRam, showCpu = showCpu, showPressure = showPre
                                )
                            )
                        }
                        Toast.makeText(ctx, "✓ 报告设置已保存", Toast.LENGTH_SHORT).show()
                        onBack()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = c.green, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().padding(14.dp)
                ) { Text("✓ 保存设置", fontWeight = FontWeight.SemiBold) }
            }
        }
    ) {
        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("菜单栏实时展示项", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = showUp, onClick = { showUp = !showUp }, label = { Text("已运行时间", fontSize = 11.sp) })
                    FilterChip(selected = showRam, onClick = { showRam = !showRam }, label = { Text("剩余内存", fontSize = 11.sp) })
                    FilterChip(selected = showCpu, onClick = { showCpu = !showCpu }, label = { Text("CPU", fontSize = 11.sp) })
                    FilterChip(selected = showPre, onClick = { showPre = !showPre }, label = { Text("性能压力", fontSize = 11.sp) })
                }
            }
        }

        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("周期报告开关", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("每日运行日报", fontSize = 13.sp, color = c.textPrimary); Switch(checked = daily, onCheckedChange = { daily = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("每周运行周报", fontSize = 13.sp, color = c.textPrimary); Switch(checked = weekly, onCheckedChange = { weekly = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("每月运行月报", fontSize = 13.sp, color = c.textPrimary); Switch(checked = monthly, onCheckedChange = { monthly = it })
                }
                Text("推送方式：", fontSize = 12.sp, color = c.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("LOCAL" to "本地通知", "REMOTE" to "远程通道", "BOTH" to "两者同时").forEach { (k, lbl) ->
                        FilterChip(selected = delivery == k, onClick = { delivery = k }, label = { Text(lbl, fontSize = 11.sp) })
                    }
                }
                if (delivery != "LOCAL") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        config.channels.forEach { ch ->
                            FilterChip(selected = chId == ch.id, onClick = { chId = ch.id }, label = { Text(ch.name, fontSize = 11.sp) })
                        }
                    }
                }
                OutlinedButton(onClick = {
                    scope.launch {
                        val txt = RuntimeMetrics.buildReportText(ctx, "即时")
                        val ch = config.channels.firstOrNull { it.id == chId } ?: config.channels.firstOrNull { it.enabled }
                        if (delivery != "LOCAL" && ch != null) {
                            val r = ChannelSender.send(ch, "彼信即时运行报告", txt)
                            sendMsg = if (r.isSuccess) "✓ 已推送至 ${ch.name}\n$txt" else "× 推送失败：${r.exceptionOrNull()?.message}"
                        } else {
                            sendMsg = "✓ 本地报告预览：\n$txt"
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("▶ 立即生成并测试发送") }
                if (sendMsg.isNotBlank()) Text(sendMsg, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
            }
        }
    }
}

// =========================================================================
// 9. Full-Screen Global Proxy Settings (HTTP / SOCKS5)
// =========================================================================
@Composable
fun ProxySettingsScreen(
    config: AppConfig,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalAfarColors.current
    val gp = config.globalProxy ?: ProxyConfig()
    var enabled by remember { mutableStateOf(gp.enabled) }
    var type by remember { mutableStateOf(gp.type.ifBlank { "HTTP" }) }
    var host by remember { mutableStateOf(gp.host) }
    var port by remember { mutableStateOf(gp.port.toString()) }
    var username by remember { mutableStateOf(gp.username) }
    var password by remember { mutableStateOf(gp.password) }

    SecondaryPageScaffold(
        title = "分流代理设置",
        subtitle = "支持 HTTP / SOCKS5 · 每个通道可单独设为跟随全局/直连/独立代理",
        performanceMode = config.performanceMode,
        onBack = onBack,
        bottomBar = {
            Surface(color = c.card, border = BorderStroke(1.dp, c.border)) {
                Button(
                    onClick = {
                        ConfigRepository.updateConfig {
                            it.copy(
                                globalProxy = ProxyConfig(
                                    enabled = enabled,
                                    type = type,
                                    host = host.trim(),
                                    port = port.toIntOrNull()?.coerceIn(1, 65535) ?: 7890,
                                    username = username.trim(),
                                    password = password
                                )
                            )
                        }
                        Toast.makeText(ctx, "✓ 全局代理配置已保存", Toast.LENGTH_SHORT).show()
                        onBack()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = c.green, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().padding(14.dp)
                ) { Text("✓ 保存代理配置", fontWeight = FontWeight.SemiBold) }
            }
        }
    ) {
        Surface(shape = RoundedCornerShape(18.dp), color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.fillMaxWidth().afarFloatingShadow()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("启用全局推送代理", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                        Text("开启后，设为「跟随全局」的通道（如 Telegram / ntfy）将通过此代理发送", fontSize = 11.sp, color = c.textSecondary)
                    }
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("HTTP", "SOCKS5").forEach { pt ->
                        FilterChip(selected = type == pt, onClick = { type = pt }, label = { Text(pt, fontSize = 12.sp) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("代理服务器 IP / 域名") }, singleLine = true, modifier = Modifier.weight(1.6f))
                    OutlinedTextField(value = port, onValueChange = { port = it.filter { ch -> ch.isDigit() } }, label = { Text("端口") }, singleLine = true, modifier = Modifier.weight(0.8f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("用户名 (选填)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("密码 (选填)") }, singleLine = true, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}
