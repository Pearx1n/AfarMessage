package com.afarmessage.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.afarmessage.app.BuildConfig
import com.afarmessage.app.R
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.engine.ChannelSender
import com.afarmessage.app.engine.RhinoJsEngine
import com.afarmessage.app.model.*
import com.afarmessage.app.service.*
import com.afarmessage.app.ui.components.AppRoute
import com.afarmessage.app.ui.components.BookPageRouter
import com.afarmessage.app.ui.components.ConstellationStarsCanvas
import com.afarmessage.app.ui.components.EnteCardBottomSheet
import com.afarmessage.app.ui.components.afarFloatingShadow
import com.afarmessage.app.ui.components.formatDurationSeconds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import com.afarmessage.app.ui.components.LocalListScrollVelocity
import com.afarmessage.app.ui.components.PulseTaskCard
import com.afarmessage.app.ui.components.RecycleBinPiPDialog
import com.afarmessage.app.ui.components.ReportServiceDialog
import com.afarmessage.app.ui.components.ScreenWatchDialog
import com.afarmessage.app.ui.components.rubberVerticalOverscroll
import com.afarmessage.app.ui.components.WolManagerDialog
import com.afarmessage.app.ui.components.triggerHaptic
import com.afarmessage.app.ui.theme.LocalEnteColors
import com.afarmessage.app.web.LanWebServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class TopToolbarMode(val label: String, val icon: ImageVector) {
    TYPES("通知类型", Icons.Default.NotificationsActive),
    CHANNELS("转发通道", Icons.AutoMirrored.Filled.Send),
    LOGS("日志", Icons.Default.ReceiptLong)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MainScreen(
    onRequestExportConfig: () -> Unit,
    onRequestImportConfig: () -> Unit,
    onRequestExportCard: (String, String) -> Unit,
    onRequestImportCard: () -> Unit,
    onRequestExportDiagLog: () -> Unit = {},
    onRequestRuntimePerms: () -> Unit
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val c = LocalEnteColors.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    val config by ConfigRepository.config.collectAsState()
    val logs by ConfigRepository.logs.collectAsState()

    // Toolbar 3-mode switcher: 通知类型 / 转发通道 / 日志
    var toolbarMode by remember { mutableStateOf(TopToolbarMode.TYPES) }
    var modeDropdownExpanded by remember { mutableStateOf(false) }

    // Sub-filters for each mode
    var typeFilter by remember { mutableStateOf("all") }       // all, app, sms, call, script
    var channelFilter by remember { mutableStateOf("ALL") }    // ALL, BARK, SMTP, WECOM_BOT, DINGTALK, FEISHU, OTHER
    var logFilter by remember { mutableStateOf("ALL") }        // ALL, APP, SMS, CALL, SCRIPT, WATCHDOG

    // Ente Auth style collapsible search bar triggered by right magnifying glass
    var searchExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    var editingFlowId by remember { mutableStateOf<String?>(null) }

    // Per-card pulse trigger map
    val pulseCounts = remember { mutableStateMapOf<String, Int>() }
    LaunchedEffect(Unit) {
        ConfigRepository.cardPulseEvents.collect { cardId ->
            pulseCounts[cardId] = (pulseCounts[cardId] ?: 0) + 1
        }
    }

    // Auto-refresh permissions silently EVERY time the user returns to the app (ON_RESUME)!
    var permItems by remember { mutableStateOf(PermissionChecker.inspectAll(ctx)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permItems = PermissionChecker.inspectAll(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val missingRequired = permItems.count { it.required && !it.granted }

    // Dialogs & Sheets
    var showPermDialog by remember { mutableStateOf(!config.hasCompletedOnboarding) }
    var showWatchdogDialog by remember { mutableStateOf(false) }
    var showKeywordsDialog by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var showFabMenu by remember { mutableStateOf(false) }
    var showRecycleBin by remember { mutableStateOf(false) }
    var showLayoutMenu by remember { mutableStateOf(false) }
    var showWolDialog by remember { mutableStateOf(false) }
    var showScreenWatchDialog by remember { mutableStateOf(false) }
    var lastPickedRegion by remember { mutableStateOf<PickedRegionResult?>(null) }
    var showReportDialog by remember { mutableStateOf(false) }
    var showProxyDialog by remember { mutableStateOf(false) }
    var showLangDialog by remember { mutableStateOf(false) }

    // Auto-reopen ScreenWatchDialog when user finishes drawing a box on another App!
    val incomingRegion by RegionOverlayController.pickedRegion.collectAsState()
    LaunchedEffect(incomingRegion) {
        if (incomingRegion != null) {
            lastPickedRegion = RegionOverlayController.consumePickedRegion()
            showScreenWatchDialog = true
        }
    }
    var runtimeSnap by remember { mutableStateOf(RuntimeMetrics.sample(ctx)) }
    var editingChannel by remember { mutableStateOf<ChannelConfig?>(null) }
    var editingJsTask by remember { mutableStateOf<JsTask?>(null) }
    var selectedLogDetail by remember { mutableStateOf<LogEntry?>(null) }

    // Log multi-select state (triggered by long-press on any log item)
    var logMultiSelect by remember { mutableStateOf(false) }
    var selectedLogIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    // Delete confirmation state (moves to Recycle Bin!)
    var pendingDeleteFlow by remember { mutableStateOf<FlowPipeline?>(null) }
    var pendingDeleteTask by remember { mutableStateOf<JsTask?>(null) }
    var pendingDeleteChannel by remember { mutableStateOf<ChannelConfig?>(null) }
    val trashTotalCount = config.trashFlows.size + config.trashChannels.size + config.trashScripts.size + config.trashLogs.size

    // Long-press card action dialogs
    var longPressedFlow by remember { mutableStateOf<FlowPipeline?>(null) }
    var longPressedTask by remember { mutableStateOf<JsTask?>(null) }
    var quickRenameFlow by remember { mutableStateOf<FlowPipeline?>(null) }
    val expandedGroups = remember { mutableStateMapOf<String, Boolean>() }

    fun colorForSource(st: SourceType): Color = when (st) {
        SourceType.APP_NOTIFICATION, SourceType.APP_FULLTEXT -> c.green
        SourceType.SMS -> c.blue
        SourceType.CALL -> c.amber
        SourceType.SCREEN_WATCH -> c.purple
        SourceType.SCHEDULE -> c.blue
    }

    fun iconForSource(st: SourceType): ImageVector = when (st) {
        SourceType.APP_NOTIFICATION, SourceType.APP_FULLTEXT -> Icons.Default.Apps
        SourceType.SMS -> Icons.Default.Sms
        SourceType.CALL -> Icons.Default.Call
        SourceType.SCREEN_WATCH -> Icons.Default.Visibility
        SourceType.SCHEDULE -> Icons.Default.Schedule
    }

    fun colorForLogCategory(cat: String): Pair<String, Color> = when (cat) {
        "APP", "FLOW" -> "软件" to c.green
        "SMS" -> "短信" to c.blue
        "CALL" -> "电话" to c.amber
        "WATCH" -> "盯屏" to c.purple
        "SCRIPT" -> "脚本" to c.purple
        "WATCHDOG" -> "守护" to c.danger
        else -> "系统" to c.textSecondary
    }

    fun isChannelUsable(ch: ChannelConfig): Boolean = when (ch.type) {
        ChannelType.BARK, ChannelType.WEBHOOK -> !ch.settings["url"].isNullOrBlank()
        ChannelType.SMTP -> !ch.settings["username"].isNullOrBlank() && !ch.settings["password"].isNullOrBlank() && !ch.settings["to"].isNullOrBlank()
        ChannelType.DINGTALK, ChannelType.FEISHU, ChannelType.WECOM_BOT -> !ch.settings["webhook"].isNullOrBlank()
        ChannelType.TELEGRAM -> !ch.settings["token"].isNullOrBlank() && !ch.settings["chatId"].isNullOrBlank()
        ChannelType.PUSHPLUS -> !ch.settings["token"].isNullOrBlank()
        ChannelType.SERVERCHAN -> !ch.settings["sendKey"].isNullOrBlank()
        ChannelType.NTFY -> !ch.settings["topic"].isNullOrBlank()
        ChannelType.GOTIFY -> !ch.settings["url"].isNullOrBlank() && !ch.settings["token"].isNullOrBlank()
    }

    fun isFlowUsable(flow: FlowPipeline): Boolean {
        val activeActions = flow.nodes.filter { !it.bypassed }
        val hasValidWol = activeActions.any { it.type == NodeType.ACTION_WOL && (!it.params["mac"].isNullOrBlank() || !it.params["wolDeviceId"].isNullOrBlank()) }
        val hasDiscard = activeActions.any { it.type == NodeType.ACTION_DISCARD }
        val hasAppControl = activeActions.any { it.type == NodeType.ACTION_LAUNCH_APP || it.type == NodeType.ACTION_GO_HOME }
        val outNodes = activeActions.filter { it.type == NodeType.OUTPUT_CHANNEL }
        val hasValidChannel = outNodes.any { n ->
            val refs = if ((n.params["dispatchMode"] ?: "BROADCAST").equals("ACTIVE_STANDBY", true)) {
                (listOf(n.params["primaryChannelId"].orEmpty()) + n.params["standbyChannelIds"].orEmpty().split(","))
            } else {
                n.params["channelIds"].orEmpty().split(",")
            }.map { it.trim() }.filter { it.isNotEmpty() }
            refs.any { id ->
                val ch = config.channels.firstOrNull { it.id == id || it.name == id }
                ch != null && ch.enabled && isChannelUsable(ch)
            }
        }
        return hasValidChannel || hasValidWol || hasDiscard || hasAppControl
    }

    val activeRoute: AppRoute = when {
        editingFlowId != null -> AppRoute.FlowEditor(editingFlowId!!)
        editingChannel != null -> AppRoute.ChannelEditor(editingChannel!!)
        editingJsTask != null -> AppRoute.ScriptEditor(editingJsTask!!)
        selectedLogDetail != null -> AppRoute.LogDetail(selectedLogDetail!!)
        showWolDialog -> AppRoute.WolManager
        showWatchdogDialog -> AppRoute.WatchdogSettings
        showPermDialog -> AppRoute.PermissionsGuide
        showKeywordsDialog -> AppRoute.KeywordsManager
        showReportDialog -> AppRoute.ReportSettings
        showProxyDialog -> AppRoute.ProxySettings
        else -> AppRoute.Home
    }
    SideEffect {
        com.afarmessage.app.engine.AutomationLocks.isOnHomeScreen =
            (activeRoute == AppRoute.Home && !drawerState.isOpen && !showRecycleBin && !showUpdateDialog && !showLangDialog)
    }

    fun closeSecondaryRoute() {
        if (showPermDialog && !config.hasCompletedOnboarding) {
            ConfigRepository.updateConfig { it.copy(hasCompletedOnboarding = true) }
        }
        editingFlowId = null
        editingChannel = null
        editingJsTask = null
        selectedLogDetail = null
        showWolDialog = false
        showWatchdogDialog = false
        showPermDialog = false
        showKeywordsDialog = false
        showReportDialog = false
        showProxyDialog = false
    }

    BookPageRouter(
        currentRoute = activeRoute,
        performanceMode = config.performanceMode,
        onBack = { closeSecondaryRoute() }
    ) { route ->
        when (route) {
            is AppRoute.FlowEditor -> FlowEditorScreen(flowId = route.flowId, onBack = { editingFlowId = null })
            is AppRoute.ChannelEditor -> ChannelEditorScreen(initialChannel = route.channel, performanceMode = config.performanceMode, onBack = { editingChannel = null })
            is AppRoute.ScriptEditor -> ScriptEditorScreen(initialTask = route.task, performanceMode = config.performanceMode, onBack = { editingJsTask = null })
            is AppRoute.LogDetail -> LogDetailScreen(log = route.log, performanceMode = config.performanceMode, onBack = { selectedLogDetail = null })
            AppRoute.WolManager -> WolManagerScreen(config = config, onBack = { showWolDialog = false })
            AppRoute.WatchdogSettings -> WatchdogSettingsScreen(config = config, permItems = permItems, onBack = { showWatchdogDialog = false })
            AppRoute.PermissionsGuide -> PermissionsGuideScreen(
                permItems = permItems,
                performanceMode = config.performanceMode,
                onRequestRuntimePerms = onRequestRuntimePerms,
                onRefresh = { permItems = PermissionChecker.inspectAll(ctx) },
                onBack = {
                    ConfigRepository.updateConfig { it.copy(hasCompletedOnboarding = true) }
                    showPermDialog = false
                }
            )
            AppRoute.KeywordsManager -> KeywordsManagerScreen(config = config, onBack = { showKeywordsDialog = false })
            AppRoute.ReportSettings -> ReportSettingsScreen(config = config, onBack = { showReportDialog = false })
            AppRoute.ProxySettings -> ProxySettingsScreen(config = config, onBack = { showProxyDialog = false })
            AppRoute.Home -> {
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = c.card,
                drawerContentColor = c.textPrimary,
                modifier = Modifier.width(292.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .rubberVerticalOverscroll(enabled = !config.performanceMode)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(painterResource(R.drawable.ic_launcher_background), contentDescription = null, modifier = Modifier.fillMaxSize())
                            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = "彼信图标", modifier = Modifier.fillMaxSize())
                        }
                        Column {
                            Text("彼信 · AfarMessage", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                            Text("v${BuildConfig.VERSION_NAME}", fontSize = 11.sp, color = c.textSecondary)
                        }
                    }

                    HorizontalDivider(color = c.border, modifier = Modifier.padding(vertical = 6.dp))

                    // Top section: Network Wake (WoL) & ScreenWatch separated by divider!
                    DrawerItem(
                        icon = Icons.Default.PowerSettingsNew,
                        title = "局域网设备唤醒 (WoL)",
                        badge = "${config.wolDevices.size} 台",
                        badgeColor = c.green
                    ) {
                        showWolDialog = true
                        scope.launch { drawerState.close() }
                    }
                    // Screen Watch has been unified into the main card categories (全部/软件/短信/电话/盯屏/脚本)
                    val gp = config.globalProxy ?: ProxyConfig()
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.bg,
                        border = BorderStroke(1.dp, if (gp.enabled) c.green.copy(alpha = 0.45f) else c.border),
                        onClick = {
                            showProxyDialog = true
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("分流代理 (HTTP/SOCKS5)", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                                Text(
                                    if (gp.enabled && gp.host.isNotBlank()) "${gp.type} · ${gp.host}:${gp.port} · 点击配置"
                                    else if (gp.host.isNotBlank()) "已关闭 (${gp.host}:${gp.port}) · 点击配置"
                                    else "直连 · 点击配置代理地址",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (gp.enabled) c.green else c.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = gp.enabled,
                                onCheckedChange = { on ->
                                    if (on && gp.host.isBlank()) {
                                        Toast.makeText(ctx, "请先填写代理服务器地址与端口", Toast.LENGTH_SHORT).show()
                                        showProxyDialog = true
                                        scope.launch { drawerState.close() }
                                    } else {
                                        ConfigRepository.updateConfig { it.copy(globalProxy = gp.copy(enabled = on)) }
                                    }
                                },
                                colors = SwitchDefaults.colors(checkedTrackColor = c.green, checkedThumbColor = Color.White)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.bg,
                        border = BorderStroke(1.dp, if (config.dndEnabled) c.green.copy(alpha = 0.45f) else c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("夜间免打扰 (23:00–07:00)", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                                Text("开启后非紧急卡片自动静默降级推送", fontSize = 11.sp, color = c.textSecondary)
                            }
                            Switch(
                                checked = config.dndEnabled,
                                onCheckedChange = { on ->
                                    ConfigRepository.updateConfig { cfg ->
                                        val wins = if (cfg.dndWindows.isNullOrEmpty()) listOf(DndWindow()) else cfg.dndWindows
                                        cfg.copy(dndEnabled = on, dndWindows = wins)
                                    }
                                },
                                colors = SwitchDefaults.colors(checkedTrackColor = c.green, checkedThumbColor = Color.White)
                            )
                        }
                    }

                    HorizontalDivider(color = c.border, modifier = Modifier.padding(vertical = 6.dp))

                    // Live Runtime Telemetry Box inside Drawer (customizable metrics)
                    val rc = config.reportConfig
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.bg,
                        border = BorderStroke(1.dp, c.border),
                        onClick = {
                            runtimeSnap = RuntimeMetrics.sample(ctx)
                            showReportDialog = true
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("运行情况监控", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.green)
                                Text("自定义 / 报告 →", fontSize = 10.sp, color = c.textSecondary)
                            }
                            if (rc.showUptime) Text("已运行：${runtimeSnap.uptimeFormatted}", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                            if (rc.showRam) Text("剩余内存：${runtimeSnap.availMemMb}MB / ${runtimeSnap.totalMemMb}MB", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                            if (rc.showCpu) Text("CPU 使用率：${runtimeSnap.cpuPercent}%", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                            if (rc.showPressure) Text("性能压力：${runtimeSnap.pressureLabel}", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                        }
                    }

                    DrawerItem(
                        icon = Icons.Default.Assessment,
                        title = "日 / 周 / 月报服务",
                        badge = listOfNotNull(if (rc.dailyEnabled) "日" else null, if (rc.weeklyEnabled) "周" else null, if (rc.monthlyEnabled) "月" else null).joinToString("/").ifBlank { "未开启" },
                        badgeColor = c.blue
                    ) {
                        showReportDialog = true
                        scope.launch { drawerState.close() }
                    }

                    HorizontalDivider(color = c.border, modifier = Modifier.padding(vertical = 4.dp))

                    // Permission & Background status live strictly in Left Drawer (auto-refreshed on resume!)
                    DrawerItem(
                        icon = Icons.Default.VerifiedUser,
                        title = "权限与后台引导",
                        badge = if (missingRequired == 0) "全部就绪" else "${missingRequired} 项待开",
                        badgeColor = if (missingRequired == 0) c.green else c.danger
                    ) {
                        permItems = PermissionChecker.inspectAll(ctx)
                        showPermDialog = true
                        scope.launch { drawerState.close() }
                    }

                    DrawerItem(icon = Icons.Default.HealthAndSafety, title = "进程守护 · 自启 · 心跳") {
                        permItems = PermissionChecker.inspectAll(ctx)
                        showWatchdogDialog = true
                        scope.launch { drawerState.close() }
                    }

                    DrawerItem(
                        icon = Icons.AutoMirrored.Filled.Label,
                        title = "关键词标签库",
                        badge = "${config.keywords.size} 个",
                        badgeColor = c.textSecondary
                    ) {
                        showKeywordsDialog = true
                        scope.launch { drawerState.close() }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.bg,
                        border = BorderStroke(1.dp, c.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("局域网网页控制台", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                                Text(
                                    if (config.lanWebEnabled) "http://${LanWebServer.getLocalIp()}:${config.lanWebPort}" else "未开启 · 电脑浏览器编排",
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (config.lanWebEnabled) c.green else c.textSecondary
                                )
                                if (config.lanWebEnabled && !config.lanApiToken.isNullOrBlank()) {
                                    Text(
                                        "API Token: ${config.lanApiToken}",
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = c.textSecondary
                                    )
                                }
                            }
                            Switch(
                                checked = config.lanWebEnabled,
                                onCheckedChange = { on ->
                                    if (on) LanWebServer.start(ctx, config.lanWebPort) else LanWebServer.stop()
                                    ConfigRepository.updateConfig { it.copy(lanWebEnabled = on) }
                                },
                                colors = SwitchDefaults.colors(checkedTrackColor = c.green, checkedThumbColor = Color.White)
                            )
                        }
                    }

                    HorizontalDivider(color = c.border, modifier = Modifier.padding(vertical = 4.dp))

                    DrawerItem(icon = Icons.Default.FileUpload, title = "导出全局配置 (.afarm)") {
                        scope.launch { drawerState.close() }
                        onRequestExportConfig()
                    }
                    DrawerItem(icon = Icons.Default.FileDownload, title = "导入全局配置 (.afarm)") {
                        scope.launch { drawerState.close() }
                        onRequestImportConfig()
                    }
                    DrawerItem(icon = Icons.Default.BugReport, title = "导出脱敏运行日志 (.log)") {
                        scope.launch { drawerState.close() }
                        onRequestExportDiagLog()
                    }

                    DrawerItem(
                        icon = Icons.Default.DarkMode,
                        title = "外观主题",
                        badge = when (config.themeMode) {
                            ThemeMode.DARK -> "极夜黑"
                            ThemeMode.LIGHT -> "纯净白"
                            ThemeMode.SYSTEM -> "跟随系统"
                        },
                        badgeColor = c.textSecondary
                    ) {
                        val next = when (config.themeMode) {
                            ThemeMode.DARK -> ThemeMode.LIGHT
                            ThemeMode.LIGHT -> ThemeMode.SYSTEM
                            ThemeMode.SYSTEM -> ThemeMode.DARK
                        }
                        ConfigRepository.updateConfig { it.copy(themeMode = next) }
                    }

                    // Background Hide (Exclude from Recents) & Performance Mode switches
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("后台隐藏 (最近任务隐身)", fontSize = 13.sp, color = c.textPrimary)
                            Text("小化后在多任务列表隐藏，服务常驻", fontSize = 10.sp, color = c.textSecondary)
                        }
                        Switch(checked = config.hideFromRecents, onCheckedChange = { on -> ConfigRepository.updateConfig { it.copy(hideFromRecents = on) } })
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("性能模式 (关闭交互动画)", fontSize = 13.sp, color = c.textPrimary)
                            Text("优先保证老机响应速度与低耗电", fontSize = 10.sp, color = c.textSecondary)
                        }
                        Switch(checked = config.performanceMode, onCheckedChange = { on -> ConfigRepository.updateConfig { it.copy(performanceMode = on) } })
                    }

                    DrawerItem(
                        icon = Icons.Default.Language,
                        title = "语言 / Language",
                        badge = when (LocaleHelper.getSavedLanguage(ctx)) {
                            "EN" -> "English"
                            "ZH" -> "简体中文"
                            else -> "跟随系统"
                        },
                        badgeColor = c.blue
                    ) {
                        showLangDialog = true
                        scope.launch { drawerState.close() }
                    }
                    DrawerItem(icon = Icons.Default.SystemUpdate, title = "检查 GitHub 更新") {
                        showUpdateDialog = true
                        scope.launch { drawerState.close() }
                    }
                }
            }
        }
    ) {
        Scaffold(
            containerColor = c.bg,
            // Ente Auth Exact Top Bar: [☰ Menu] ---- [彼信 / Search] ---- [Layout] [🔍]
            topBar = {
                CenterAlignedTopAppBar(
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = c.bg,
                        titleContentColor = c.textPrimary
                    ),
                    navigationIcon = {
                        IconButton(onClick = {
                            permItems = PermissionChecker.inspectAll(ctx)
                            runtimeSnap = RuntimeMetrics.sample(ctx)
                            scope.launch { drawerState.open() }
                        }) {
                            Box {
                                Icon(Icons.Default.Menu, contentDescription = "菜单", tint = c.textPrimary)
                                if (missingRequired > 0) {
                                    Box(modifier = Modifier.size(7.dp).align(Alignment.TopEnd).clip(CircleShape).background(c.danger))
                                }
                            }
                        }
                    },
                    title = {
                        if (searchExpanded) {
                            TextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("搜索卡片、渠道、日志...", fontSize = 14.sp, color = c.textSecondary) },
                                singleLine = true,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                    focusedTextColor = c.textPrimary,
                                    unfocusedTextColor = c.textPrimary
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Text("彼信", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp)
                        }
                    },
                    actions = {
                        // Layout Mode Switcher: Single tap cycles; Long-press opens style selector menu!
                        val layoutIcon = when (config.cardLayoutMode) {
                            CardLayoutMode.WIDE -> Icons.Default.ViewAgenda
                            CardLayoutMode.MEDIUM -> Icons.Default.ViewStream
                            CardLayoutMode.COMPACT -> Icons.Default.ViewHeadline
                            CardLayoutMode.GRID -> Icons.Default.GridView
                        }
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .combinedClickable(
                                        onClick = {
                                            val all = CardLayoutMode.entries
                                            val next = all[(all.indexOf(config.cardLayoutMode) + 1) % all.size]
                                            ConfigRepository.updateConfig { it.copy(cardLayoutMode = next) }
                                            triggerHaptic(ctx, strong = false)
                                            Toast.makeText(ctx, "视图：${next.label}", Toast.LENGTH_SHORT).show()
                                        },
                                        onLongClick = {
                                            triggerHaptic(ctx, strong = true)
                                            showLayoutMenu = true
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(layoutIcon, contentDescription = "切换卡片布局", tint = c.textPrimary)
                            }
                            DropdownMenu(expanded = showLayoutMenu, onDismissRequest = { showLayoutMenu = false }) {
                                CardLayoutMode.entries.forEach { mode ->
                                    DropdownMenuItem(
                                        text = { Text("${if (config.cardLayoutMode == mode) "✓ " else ""}${mode.label}") },
                                        onClick = {
                                            ConfigRepository.updateConfig { it.copy(cardLayoutMode = mode) }
                                            showLayoutMenu = false
                                        }
                                    )
                                }
                            }
                        }

                        // Right Magnifying Glass Search Toggle
                        IconButton(onClick = {
                            if (searchExpanded) { searchQuery = ""; searchExpanded = false }
                            else searchExpanded = true
                        }) {
                            Icon(if (searchExpanded) Icons.Default.Close else Icons.Default.Search, contentDescription = "搜索", tint = c.textPrimary)
                        }
                    }
                )
            },
            // Ente Auth style bottom-right expandable right-aligned drawer + rotating '+' FAB!
            floatingActionButton = {
                val fabRotation by animateFloatAsState(if (showFabMenu) 45f else 0f, label = "fabRot")
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AnimatedVisibility(
                        visible = showFabMenu,
                        enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
                        exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom)
                    ) {
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            FabDrawerPill("新建转发卡片", Icons.Default.AddCard, c.green) {
                                showFabMenu = false
                                val src = when (typeFilter) {
                                    "sms" -> SourceType.SMS
                                    "call" -> SourceType.CALL
                                    "watch" -> SourceType.SCREEN_WATCH
                                    else -> SourceType.APP_NOTIFICATION
                                }
                                val newFlow = FlowPipeline(
                                    ruleOrder = ConfigRepository.nextRuleOrder(),
                                    name = "新建${src.label}任务",
                                    sourceType = src,
                                    screenWatch = if (src == SourceType.SCREEN_WATCH) ScreenWatchConfig() else null,
                                    nodes = listOf(FlowNode(type = NodeType.OUTPUT_CHANNEL, label = "渠道输出"))
                                )
                                ConfigRepository.updateConfig { it.copy(flows = (it.flows + newFlow).sortedBy { f -> f.ruleOrder }) }
                                editingFlowId = newFlow.id
                            }
                            FabDrawerPill("新建盯屏卡片", Icons.Default.Visibility, c.purple) {
                                showFabMenu = false
                                val newFlow = FlowPipeline(
                                    ruleOrder = ConfigRepository.nextRuleOrder(),
                                    name = "新建盯屏监控任务",
                                    sourceType = SourceType.SCREEN_WATCH,
                                    screenWatch = ScreenWatchConfig(),
                                    nodes = listOf(
                                        FlowNode(type = NodeType.FORMAT_TEMPLATE, label = "盯屏变化模板", params = mapOf("title" to "盯屏变化 · {{sender}}", "body" to "{{watch_changes}}")),
                                        FlowNode(type = NodeType.OUTPUT_CHANNEL, label = "渠道输出")
                                    )
                                )
                                ConfigRepository.updateConfig { it.copy(flows = (it.flows + newFlow).sortedBy { f -> f.ruleOrder }) }
                                editingFlowId = newFlow.id
                            }
                            FabDrawerPill("新建转发通道", Icons.AutoMirrored.Filled.Send, c.blue) {
                                showFabMenu = false
                                editingChannel = ChannelConfig(name = "新建通道", type = ChannelType.BARK)
                            }
                            FabDrawerPill("新建定时脚本", Icons.Default.Code, c.purple) {
                                showFabMenu = false
                                editingJsTask = JsTask(name = "新建定时脚本", script = "log(\"hello 彼信\");")
                            }
                            FabDrawerPill("导入卡片 (.afarc)", Icons.Default.FileDownload, c.textPrimary) {
                                showFabMenu = false
                                onRequestImportCard()
                            }
                            FabDrawerPill("回收站 ($trashTotalCount)", Icons.Default.DeleteOutline, c.amber) {
                                showFabMenu = false
                                showRecycleBin = true
                            }
                            FabDrawerPill("使用教程", Icons.Default.MenuBook, c.green) {
                                showFabMenu = false
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Pearx1n/AfarMessage/wiki")))
                                }
                            }
                        }
                    }

                    FloatingActionButton(
                        onClick = {
                            triggerHaptic(ctx, strong = false)
                            showFabMenu = !showFabMenu
                        },
                        containerColor = c.green,
                        contentColor = Color.Black,
                        shape = RoundedCornerShape(16.dp),
                        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 7.dp, pressedElevation = 10.dp)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "展开菜单", modifier = Modifier.rotate(fabRotation))
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // Separated 3-Mode Toolbar: [Left Mode Switcher] | [Right Sub-category Chips with Icons]
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box {
                        Surface(
                            shape = CircleShape,
                            color = c.card,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier.afarFloatingShadow(
                                cornerRadius = 20.dp,
                                blurRadius = 10.dp,
                                offsetY = 3.dp
                            ),
                            onClick = { modeDropdownExpanded = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(toolbarMode.icon, contentDescription = null, tint = c.green, modifier = Modifier.size(14.dp))
                                Text(toolbarMode.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                        DropdownMenu(expanded = modeDropdownExpanded, onDismissRequest = { modeDropdownExpanded = false }) {
                            TopToolbarMode.entries.forEach { m ->
                                DropdownMenuItem(
                                    leadingIcon = { Icon(m.icon, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                    text = { Text(m.label, fontWeight = if (m == toolbarMode) FontWeight.Bold else FontWeight.Normal) },
                                    onClick = {
                                        toolbarMode = m
                                        modeDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    // Dynamic Sub-Category Chips for the active Toolbar Mode
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        when (toolbarMode) {
                            TopToolbarMode.TYPES -> {
                                listOf(
                                    Triple("all", "全部", Icons.Default.Dashboard to c.textPrimary),
                                    Triple("app", "软件", Icons.Default.Apps to c.green),
                                    Triple("sms", "短信", Icons.Default.Sms to c.blue),
                                    Triple("call", "电话", Icons.Default.Call to c.amber),
                                    Triple("schedule", "定时", Icons.Default.Schedule to c.blue),
                                    Triple("watch", "盯屏", Icons.Default.Visibility to c.purple),
                                    Triple("script", "脚本", Icons.Default.Code to c.purple)
                                ).forEach { (k, lbl, iconColor) ->
                                    val on = typeFilter == k
                                    SubChip(lbl, iconColor.first, iconColor.second, on) { typeFilter = k }
                                }
                            }
                            TopToolbarMode.CHANNELS -> {
                                listOf(
                                    Triple("ALL", "全部", Icons.Default.Hub to c.textPrimary),
                                    Triple("BARK", "Bark", Icons.Default.Notifications to c.green),
                                    Triple("SMTP", "邮箱", Icons.Default.Email to c.blue),
                                    Triple("WECOM_BOT", "企微", Icons.Default.Work to c.amber),
                                    Triple("DINGTALK", "钉钉", Icons.Default.Forum to c.blue),
                                    Triple("FEISHU", "飞书", Icons.Default.Flight to c.purple),
                                    Triple("OTHER", "其他", Icons.Default.Webhook to c.textSecondary)
                                ).forEach { (k, lbl, iconColor) ->
                                    val on = channelFilter == k
                                    SubChip(lbl, iconColor.first, iconColor.second, on) { channelFilter = k }
                                }
                            }
                            TopToolbarMode.LOGS -> {
                                listOf(
                                    Triple("ALL", "全部", Icons.Default.List to c.textPrimary),
                                    Triple("APP", "软件", Icons.Default.Apps to c.green),
                                    Triple("SMS", "短信", Icons.Default.Sms to c.blue),
                                    Triple("CALL", "电话", Icons.Default.Call to c.amber),
                                    Triple("SCRIPT", "脚本", Icons.Default.Code to c.purple),
                                    Triple("WATCHDOG", "守护", Icons.Default.Shield to c.danger)
                                ).forEach { (k, lbl, iconColor) ->
                                    val on = logFilter == k
                                    SubChip(lbl, iconColor.first, iconColor.second, on) { logFilter = k }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Track vertical scroll velocity for firefly directional inertia (read only inside Canvas draw)
                var listScrollVel by remember { mutableFloatStateOf(0f) }
                LaunchedEffect(Unit) {
                    while (true) {
                        kotlinx.coroutines.delay(16L)
                        if (kotlin.math.abs(listScrollVel) > 0.5f) {
                            listScrollVel *= 0.85f
                        } else if (listScrollVel != 0f) {
                            listScrollVel = 0f
                        }
                    }
                }
                val scrollInertiaConn = remember {
                    object : NestedScrollConnection {
                        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                            val dy = consumed.y
                            if (kotlin.math.abs(dy) > 0.2f) {
                                listScrollVel = (listScrollVel + dy * 12f).coerceIn(-520f, 520f)
                            }
                            return Offset.Zero
                        }
                    }
                }

                // Main Content Body with tactile rubber-band overscroll + unclipped Apple shadow padding!
                CompositionLocalProvider(LocalListScrollVelocity provides { listScrollVel }) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .nestedScroll(scrollInertiaConn)
                        .rubberVerticalOverscroll(enabled = !config.performanceMode),
                    verticalArrangement = Arrangement.spacedBy(if (config.cardLayoutMode == CardLayoutMode.COMPACT) 10.dp else 16.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp)
                ) {
                    when (toolbarMode) {
                        TopToolbarMode.LOGS -> {
                            val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
                            val filteredLogs = logs.filter { log ->
                                val matchSub = when (logFilter) {
                                    "ALL" -> true
                                    "APP" -> log.category == "APP" || log.category == "FLOW"
                                    else -> log.category == logFilter
                                }
                                matchSub && (searchQuery.isBlank() || log.title.contains(searchQuery, true) || log.detail.contains(searchQuery, true))
                            }
                            if (logMultiSelect) {
                                item {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = c.card,
                                        border = BorderStroke(1.dp, c.green.copy(alpha = 0.45f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("已选 ${selectedLogIds.size} 条", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                                            Row {
                                                TextButton(onClick = {
                                                    selectedLogIds = if (selectedLogIds.size == filteredLogs.size) emptySet() else filteredLogs.map { it.id }.toSet()
                                                }) { Text("全选", fontSize = 12.sp) }
                                                TextButton(onClick = {
                                                    ConfigRepository.trashLogsByIds(selectedLogIds)
                                                    Toast.makeText(ctx, "已移入回收站 (${selectedLogIds.size} 条)", Toast.LENGTH_SHORT).show()
                                                    selectedLogIds = emptySet()
                                                    logMultiSelect = false
                                                }) { Text("删除", color = c.danger, fontSize = 12.sp) }
                                                TextButton(onClick = {
                                                    selectedLogIds = emptySet()
                                                    logMultiSelect = false
                                                }) { Text("取消", fontSize = 12.sp) }
                                            }
                                        }
                                    }
                                }
                            }
                            items(filteredLogs, key = { it.id }) { log ->
                                val (catLabel, catColor) = colorForLogCategory(log.category)
                                val checked = log.id in selectedLogIds
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = if (checked) c.green.copy(alpha = 0.08f) else c.card,
                                    border = BorderStroke(1.dp, if (checked) c.green else if (log.success) c.border else c.danger.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .afarFloatingShadow(cornerRadius = 18.dp, blurRadius = 18.dp, offsetY = 5.dp)
                                        .combinedClickable(
                                            onClick = {
                                                if (logMultiSelect) {
                                                    selectedLogIds = if (checked) selectedLogIds - log.id else selectedLogIds + log.id
                                                } else {
                                                    selectedLogDetail = log
                                                }
                                            },
                                            onLongClick = {
                                                triggerHaptic(ctx, strong = true)
                                                logMultiSelect = true
                                                selectedLogIds = selectedLogIds + log.id
                                            }
                                        )
                                ) {
                                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Box(modifier = Modifier.width(4.dp).height(64.dp).background(if (log.success) catColor else c.danger))
                                        if (logMultiSelect) {
                                            Checkbox(
                                                checked = checked,
                                                onCheckedChange = { on -> selectedLogIds = if (on) selectedLogIds + log.id else selectedLogIds - log.id }
                                            )
                                        }
                                        Column(modifier = Modifier.padding(12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                                    Box(modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(catColor.copy(alpha = 0.16f)).padding(horizontal = 5.dp, vertical = 1.dp)) {
                                                        Text(catLabel, fontSize = 10.sp, color = catColor, fontWeight = FontWeight.Medium)
                                                    }
                                                    Text(
                                                        "${if (log.success) "✓" else "×"} ${log.title}",
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (log.success) c.textPrimary else c.danger,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Text(fmt.format(Date(log.timestamp)), fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.textMuted)
                                            }
                                            if (log.detail.isNotBlank()) {
                                                Text(log.detail, fontSize = 12.sp, color = c.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        TopToolbarMode.CHANNELS -> {
                            val filteredCh = config.channels.filter { ch ->
                                val matchPlat = when (channelFilter) {
                                    "ALL" -> true
                                    "OTHER" -> ch.type in listOf(ChannelType.TELEGRAM, ChannelType.PUSHPLUS, ChannelType.SERVERCHAN, ChannelType.WEBHOOK)
                                    else -> ch.type.name == channelFilter
                                }
                                matchPlat && (searchQuery.isBlank() || ch.name.contains(searchQuery, true) || ch.type.label.contains(searchQuery, true))
                            }
                            items(filteredCh, key = { it.id }) { ch ->
                                val usable = isChannelUsable(ch)
                                val chColor = when (ch.type) {
                                    ChannelType.BARK -> c.green
                                    ChannelType.SMTP -> c.blue
                                    ChannelType.WECOM_BOT -> c.amber
                                    ChannelType.FEISHU -> c.purple
                                    else -> c.green
                                }
                                PulseTaskCard(
                                    category = ch.type.label,
                                    categoryIcon = if (ch.type == ChannelType.SMTP) Icons.Default.Email else Icons.AutoMirrored.Filled.Send,
                                    title = ch.name,
                                    tags = listOf((if (usable) "配置完整" else "参数未填完整") to !usable),
                                    footerLeft = ch.settings["url"] ?: ch.settings["webhook"] ?: ch.settings["username"] ?: "点击编辑并测试连通",
                                    footerRight = "已发 ${config.channelSendCounts[ch.id] ?: 0} 次",
                                    enabled = ch.enabled,
                                    usable = usable,
                                    locked = ch.locked,
                                    performanceMode = config.performanceMode,
                                    accentColor = chColor,
                                    layoutMode = if (config.cardLayoutMode == CardLayoutMode.GRID) CardLayoutMode.MEDIUM else config.cardLayoutMode,
                                    pulseTrigger = pulseCounts[ch.id] ?: 0,
                                    onToggle = { on ->
                                        ConfigRepository.updateConfig { cfg -> cfg.copy(channels = cfg.channels.map { if (it.id == ch.id) it.copy(enabled = on) else it }) }
                                        if (on) ConfigRepository.emitCardPulse(ch.id)
                                    },
                                    onToggleLock = {
                                        val nextLock = !ch.locked
                                        ConfigRepository.updateConfig { cfg -> cfg.copy(channels = cfg.channels.map { if (it.id == ch.id) it.copy(locked = nextLock) else it }) }
                                        Toast.makeText(ctx, if (nextLock) "🔒 已锁定通道「${ch.name}」" else "🔓 已解锁通道", Toast.LENGTH_SHORT).show()
                                    },
                                    onRequestDelete = {
                                        if (ch.locked) {
                                            Toast.makeText(ctx, "通道已锁定，请先左滑解锁", Toast.LENGTH_SHORT).show()
                                        } else {
                                            val callers = ConfigRepository.getFlowsUsingChannel(ch)
                                            if (callers.isNotEmpty()) {
                                                Toast.makeText(ctx, "无法删除：正被 ${callers.joinToString()} 调用，请先解绑！", Toast.LENGTH_LONG).show()
                                            } else {
                                                pendingDeleteChannel = ch
                                            }
                                        }
                                    },
                                    onClick = { editingChannel = ch },
                                    onLongClick = { ConfigRepository.emitCardPulse(ch.id); editingChannel = ch }
                                )
                            }
                        }

                        TopToolbarMode.TYPES -> {
                            val matchingFlows = if (typeFilter == "script") emptyList() else config.flows.filter { f ->
                                val srcs = f.allSourceTypes()
                                val matchT = when (typeFilter) {
                                    "all" -> true
                                    "app" -> SourceType.APP_NOTIFICATION in srcs || SourceType.APP_FULLTEXT in srcs
                                    "sms" -> SourceType.SMS in srcs
                                    "call" -> SourceType.CALL in srcs
                                    "schedule" -> SourceType.SCHEDULE in srcs
                                    "watch" -> SourceType.SCREEN_WATCH in srcs
                                    else -> false
                                }
                                matchT && (searchQuery.isBlank() || f.name.contains(searchQuery, true) || f.safeGroupName().contains(searchQuery, true))
                            }.sortedBy { it.ruleOrder }
                            val matchingScripts = if (typeFilter == "all" || typeFilter == "script") {
                                config.jsTasks.filter { searchQuery.isBlank() || it.name.contains(searchQuery, true) }
                            } else emptyList()

                            if (config.cardLayoutMode == CardLayoutMode.GRID) {
                                val flowPairs = matchingFlows.chunked(2)
                                items(flowPairs) { pair ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pair.forEach { flow ->
                                            Box(Modifier.weight(1f)) {
                                                FlowCardItem(
                                                    flow, config, c, CardLayoutMode.GRID,
                                                    colorForSource(flow.sourceType), iconForSource(flow.sourceType),
                                                    isFlowUsable(flow), pulseCounts[flow.id] ?: 0,
                                                    onClick = { editingFlowId = flow.id },
                                                    onLongClick = { longPressedFlow = flow },
                                                    onRequestDelete = {
                                                        if (flow.locked) Toast.makeText(ctx, "已锁定，请先解锁", Toast.LENGTH_SHORT).show()
                                                        else pendingDeleteFlow = flow
                                                    }
                                                )
                                            }
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            } else {
                                // Group flows with the same non-blank groupName into Style B Guided Tree Group Cards
                                val seenGroups = mutableSetOf<String>()
                                val displayItems = mutableListOf<Any>()
                                matchingFlows.forEach { f ->
                                    val g = f.safeGroupName()
                                    if (g.isBlank()) {
                                        displayItems.add(f)
                                    } else if (seenGroups.add(g)) {
                                        val members = matchingFlows.filter { it.safeGroupName() == g }
                                        displayItems.add(g to members)
                                    }
                                }

                                items(displayItems, key = { item ->
                                    when (item) {
                                        is FlowPipeline -> "flow_${item.id}"
                                        is Pair<*, *> -> "group_${item.first}"
                                        else -> item.hashCode()
                                    }
                                }) { entry ->
                                    if (entry is FlowPipeline) {
                                        FlowCardItem(
                                            entry, config, c, config.cardLayoutMode,
                                            colorForSource(entry.sourceType), iconForSource(entry.sourceType),
                                            isFlowUsable(entry), pulseCounts[entry.id] ?: 0,
                                            onClick = { editingFlowId = entry.id },
                                            onLongClick = { longPressedFlow = entry },
                                            onRequestDelete = {
                                                if (entry.locked) Toast.makeText(ctx, "卡片已锁定，请先左滑解锁", Toast.LENGTH_SHORT).show()
                                                else pendingDeleteFlow = entry
                                            }
                                        )
                                    } else if (entry is Pair<*, *>) {
                                        val groupName = entry.first as String
                                        @Suppress("UNCHECKED_CAST")
                                        val members = entry.second as List<FlowPipeline>
                                        val isExp = expandedGroups[groupName] ?: false
                                        GuidedCardGroupItem(
                                            groupName = groupName,
                                            members = members,
                                            expanded = isExp,
                                            performanceMode = config.performanceMode,
                                            pulseCounts = pulseCounts,
                                            c = c,
                                            colorForSource = ::colorForSource,
                                            onToggleExpand = { expandedGroups[groupName] = !isExp },
                                            onMasterToggle = { on ->
                                                val ids = members.map { it.id }.toSet()
                                                ConfigRepository.updateConfig { cfg ->
                                                    cfg.copy(flows = cfg.flows.map { if (it.id in ids) it.copy(enabled = on) else it })
                                                }
                                                if (on) members.forEach { ConfigRepository.emitCardPulse(it.id) }
                                            },
                                            onToggleMember = { m, on ->
                                                ConfigRepository.updateConfig { cfg ->
                                                    cfg.copy(flows = cfg.flows.map { if (it.id == m.id) it.copy(enabled = on) else it })
                                                }
                                                if (on) ConfigRepository.emitCardPulse(m.id)
                                            },
                                            onClickMember = { m -> editingFlowId = m.id },
                                            onLongClickMember = { m -> longPressedFlow = m }
                                        )
                                    }
                                }
                            }

                            items(matchingScripts, key = { "js_${it.id}" }) { task ->
                                PulseTaskCard(
                                    category = "定时脚本 · ${"%02d:%02d".format(task.hour, task.minute)}",
                                    categoryIcon = Icons.Default.Code,
                                    title = task.name,
                                    tags = listOf("Rhino JS" to false, task.lastStatus to task.lastStatus.startsWith("失败")),
                                    footerLeft = "长按可导出 .afarc 或试跑",
                                    footerRight = "定时中",
                                    enabled = task.enabled,
                                    usable = task.script.isNotBlank(),
                                    locked = task.locked,
                                    accentColor = c.purple,
                                    layoutMode = if (config.cardLayoutMode == CardLayoutMode.GRID) CardLayoutMode.MEDIUM else config.cardLayoutMode,
                                    pulseTrigger = pulseCounts[task.id] ?: 0,
                                    onToggle = { on ->
                                        ConfigRepository.updateConfig { cfg -> cfg.copy(jsTasks = cfg.jsTasks.map { if (it.id == task.id) it.copy(enabled = on) else it }) }
                                        TaskScheduler.rescheduleAll(ctx)
                                        if (on) ConfigRepository.emitCardPulse(task.id)
                                    },
                                    onToggleLock = {
                                        val nextLock = !task.locked
                                        ConfigRepository.updateConfig { cfg -> cfg.copy(jsTasks = cfg.jsTasks.map { if (it.id == task.id) it.copy(locked = nextLock) else it }) }
                                        Toast.makeText(ctx, if (nextLock) "🔒 已锁定脚本" else "🔓 已解锁脚本", Toast.LENGTH_SHORT).show()
                                    },
                                    onRequestDelete = {
                                        if (task.locked) Toast.makeText(ctx, "脚本已锁定，请先左滑解锁", Toast.LENGTH_SHORT).show()
                                        else pendingDeleteTask = task
                                    },
                                    onClick = { editingJsTask = task },
                                    onLongClick = { longPressedTask = task }
                                )
                            }
                        }
                    }
                }
                }
            }
        }
    }

    // ==================== RECYCLE BIN PiP WINDOW ====================
    if (showRecycleBin) {
        RecycleBinPiPDialog(config = config, onDismiss = { showRecycleBin = false })
    }

    // ==================== ENTE AUTH STYLE BOTTOM LONG-PRESS MENU ====================
    longPressedFlow?.let { f ->
        EnteCardBottomSheet(
            title = "#${f.ruleOrder} ${f.name}",
            locked = f.locked,
            accentColor = colorForSource(f.sourceType),
            onDismiss = { longPressedFlow = null },
            onEdit = { longPressedFlow = null; quickRenameFlow = f },
            onExport = { longPressedFlow = null; onRequestExportCard(f.name, ConfigRepository.exportCard(flow = f)) },
            onToggleLock = {
                val nextLock = !f.locked
                ConfigRepository.updateConfig { cfg -> cfg.copy(flows = cfg.flows.map { if (it.id == f.id) it.copy(locked = nextLock) else it }) }
                longPressedFlow = null
            },
            onPinTop = {
                val minOrd = (config.flows.minOfOrNull { it.ruleOrder } ?: 10)
                val newOrd = (minOrd - 5).coerceAtLeast(1)
                ConfigRepository.updateConfig { cfg -> cfg.copy(flows = cfg.flows.map { if (it.id == f.id) it.copy(ruleOrder = newOrd) else it }.sortedBy { it.ruleOrder }) }
                Toast.makeText(ctx, "已置顶为 #$newOrd", Toast.LENGTH_SHORT).show()
                longPressedFlow = null
            },
            onResetCount = {
                ConfigRepository.resetFlowCount(f.id)
                Toast.makeText(ctx, "✓ 「${f.name}」命中计数已清零", Toast.LENGTH_SHORT).show()
                longPressedFlow = null
            },
            onPulseTest = { ConfigRepository.emitCardPulse(f.id); longPressedFlow = null },
            onMoveToTrash = {
                longPressedFlow = null
                if (f.locked) Toast.makeText(ctx, "卡片已锁定，请先解锁", Toast.LENGTH_SHORT).show()
                else pendingDeleteFlow = f
            }
        )
    }

    if (showScreenWatchDialog) ScreenWatchDialog(config = config, pickedRegion = lastPickedRegion, onDismiss = { showScreenWatchDialog = false })

    quickRenameFlow?.let { f ->
        var title by remember { mutableStateOf(f.name) }
        AlertDialog(
            onDismissRequest = { quickRenameFlow = null },
            shape = RoundedCornerShape(20.dp),
            containerColor = c.card,
            title = { Text("修改卡片名称", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = { OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("卡片名称") }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(onClick = {
                    ConfigRepository.updateConfig { cfg -> cfg.copy(flows = cfg.flows.map { if (it.id == f.id) it.copy(name = title.ifBlank { f.name }) else it }) }
                    quickRenameFlow = null
                }) { Text("保存", color = c.green, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { quickRenameFlow = null }) { Text("取消", color = c.textSecondary) } }
        )
    }

    // ==================== LONG-PRESS SCRIPT CARD MENU ====================
    longPressedTask?.let { t ->
        AlertDialog(
            onDismissRequest = { longPressedTask = null },
            containerColor = c.card,
            title = { Text("脚本操作 · ${t.name}", color = c.textPrimary, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        longPressedTask = null
                        ConfigRepository.emitCardPulse(t.id)
                        scope.launch(Dispatchers.IO) {
                            val res = RhinoJsEngine.runScript(t.script, "", t.name)
                            ConfigRepository.addLog(LogEntry(category = "SCRIPT", title = "手动试跑 · ${t.name}", detail = if (res.success) res.logs.joinToString("\n").ifBlank { "完成" } else res.error, success = res.success))
                            withContext(Dispatchers.Main) { Toast.makeText(ctx, if (res.success) "✓ 脚本执行完成" else "× ${res.error}", Toast.LENGTH_SHORT).show() }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("▶ 立即试跑脚本") }
                    OutlinedButton(onClick = {
                        longPressedTask = null
                        onRequestExportCard(t.name, ConfigRepository.exportCard(jsTask = t))
                    }, modifier = Modifier.fillMaxWidth()) { Text("导出脚本卡片 (.afarc)") }
                }
            },
            confirmButton = { TextButton(onClick = { longPressedTask = null }) { Text("关闭") } }
        )
    }

    // ==================== CONFIRM DELETE DIALOGS (SOFT-DELETE TO RECYCLE BIN) ====================
    pendingDeleteFlow?.let { f ->
        AlertDialog(
            onDismissRequest = { pendingDeleteFlow = null },
            containerColor = c.card,
            title = { Text("移入回收站？", color = c.textPrimary, fontSize = 16.sp) },
            text = { Text("确定将「#${f.ruleOrder} ${f.name}」移入回收站吗？可在右下角「+ → 回收站」中恢复。", fontSize = 13.sp, color = c.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    ConfigRepository.trashFlow(f)
                    pendingDeleteFlow = null
                    Toast.makeText(ctx, "已移入回收站", Toast.LENGTH_SHORT).show()
                }) { Text("移入回收站", color = c.danger, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteFlow = null }) { Text("取消") } }
        )
    }

    pendingDeleteTask?.let { t ->
        AlertDialog(
            onDismissRequest = { pendingDeleteTask = null },
            containerColor = c.card,
            title = { Text("移入回收站？", color = c.textPrimary, fontSize = 16.sp) },
            text = { Text("确定将脚本「${t.name}」移入回收站吗？", fontSize = 13.sp, color = c.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    ConfigRepository.trashScript(t)
                    TaskScheduler.cancelTask(ctx, t.id)
                    pendingDeleteTask = null
                    Toast.makeText(ctx, "已移入回收站", Toast.LENGTH_SHORT).show()
                }) { Text("移入回收站", color = c.danger, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteTask = null }) { Text("取消") } }
        )
    }

    pendingDeleteChannel?.let { ch ->
        AlertDialog(
            onDismissRequest = { pendingDeleteChannel = null },
            containerColor = c.card,
            title = { Text("确认删除转发通道？", color = c.textPrimary, fontSize = 16.sp) },
            text = { Text("确定将通道「${ch.name}」移入回收站吗？", fontSize = 13.sp, color = c.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    ConfigRepository.trashChannel(ch)
                    pendingDeleteChannel = null
                    Toast.makeText(ctx, "通道已移入回收站", Toast.LENGTH_SHORT).show()
                }) { Text("确认删除", color = c.danger, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteChannel = null }) { Text("取消") } }
        )
    }

    if (showLangDialog) {
        val curLang = LocaleHelper.getSavedLanguage(ctx)
        var picked by remember { mutableStateOf(curLang) }
        val langOptions = listOf(
            Triple("SYSTEM", "跟随系统", "自动匹配手机系统语言与桌面名称"),
            Triple("ZH", "简体中文", "界面显示中文，桌面图标显示「彼信」"),
            Triple("EN", "English", "English UI, launcher icon shows \"AfarMessage\"")
        )
        AlertDialog(
            onDismissRequest = { showLangDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = c.card,
            title = { Text("语言 / Language", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("切换后将同步刷新桌面图标名称（桌面刷新约需 2–5 秒）。", fontSize = 12.sp, color = c.textSecondary)
                    langOptions.forEach { (code, titleLbl, subLbl) ->
                        val isSel = picked == code
                        Surface(
                            onClick = { picked = code },
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSel) c.green.copy(alpha = 0.14f) else c.bg,
                            border = BorderStroke(1.dp, if (isSel) c.green else c.border),
                            modifier = Modifier.fillMaxWidth().height(60.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(titleLbl, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (isSel) c.green else c.textPrimary)
                                    Text(subLbl, fontSize = 11.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (isSel) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = c.green, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    LocaleHelper.saveLanguage(ctx, picked)
                    ConfigRepository.updateConfig { it.copy(appLanguage = picked) }
                    val useEn = when (picked) {
                        "EN" -> true
                        "ZH" -> false
                        else -> !java.util.Locale.getDefault().language.startsWith("zh", ignoreCase = true)
                    }
                    LocaleHelper.applyLauncherAlias(ctx, useEn)
                    showLangDialog = false
                    Toast.makeText(ctx, "✓ 已切换语言，桌面图标名称将在数秒内同步刷新", Toast.LENGTH_LONG).show()
                    (ctx as? android.app.Activity)?.recreate()
                }) { Text("确认切换", color = c.green, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { showLangDialog = false }) { Text("取消", color = c.textSecondary) } }
        )
    }

    // ==================== BUILT-IN GITHUB AUTO-UPDATE (NO MANUAL REPO INPUT!) ====================
    if (showUpdateDialog) {
        val builtInRepo = GithubUpdater.OFFICIAL_REPO
        var mirror by remember { mutableStateOf(config.watchdog.githubMirrorPrefix) }
        var status by remember { mutableStateOf("当前版本：v${BuildConfig.VERSION_NAME}") }
        var latestInfo by remember { mutableStateOf<GithubReleaseInfo?>(null) }

        AlertDialog(
            onDismissRequest = { showUpdateDialog = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = c.card,
            title = { Text("检查更新", color = c.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(status, fontSize = 12.sp, color = c.textSecondary)
                    OutlinedTextField(value = mirror, onValueChange = { mirror = it }, label = { Text("国内镜像加速前缀 (可选)") }, singleLine = true)
                    latestInfo?.let { info ->
                        if (info.hasUpdate && info.apkUrl.isNotBlank()) {
                            Button(onClick = {
                                status = "正在下载 ${info.tagName}..."
                                scope.launch {
                                    val res = GithubUpdater.downloadAndInstall(ctx, info.apkUrl)
                                    status = if (res.isSuccess) "已拉起系统安装器" else "下载失败: ${res.exceptionOrNull()?.message}"
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("下载并安装 ${info.tagName}") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    ConfigRepository.updateConfig { it.copy(watchdog = it.watchdog.copy(githubRepo = builtInRepo, githubMirrorPrefix = mirror.trim())) }
                    status = "正在检查最新版本..."
                    scope.launch {
                        val res = GithubUpdater.checkLatest(mirror)
                        if (res.isSuccess) {
                            val info = res.getOrThrow()
                            latestInfo = info
                            status = if (info.hasUpdate) {
                                "发现新版本 ${info.tagName}\n${info.changelog.take(150)}"
                            } else {
                                "当前已是最新版本 (v${BuildConfig.VERSION_NAME})"
                            }
                        } else {
                            status = "暂无正式版本或网络受限：${res.exceptionOrNull()?.message}"
                        }
                    }
                }) { Text("立即检查") }
            },
            dismissButton = { TextButton(onClick = { showUpdateDialog = false }) { Text("关闭") } }
        )
    }
            } // end AppRoute.Home
        } // end when (route)
    } // end BookPageRouter
}

@Composable
private fun SubChip(label: String, icon: ImageVector, accent: Color, active: Boolean, onClick: () -> Unit) {
    val c = LocalEnteColors.current
    val perf = ConfigRepository.config.collectAsState().value.performanceMode
    // Mac Dock style subtle magnification on active selection (disabled in Performance Mode)
    val dockScale by animateFloatAsState(targetValue = if (active && !perf) 1.07f else 1f, label = "dockScale")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .scale(dockScale)
            .clip(CircleShape)
            .background(if (active) c.textPrimary else c.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = if (active) c.bg else accent, modifier = Modifier.size(if (active && !perf) 15.dp else 13.dp))
        Text(label, fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, color = if (active) c.bg else c.textSecondary)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GuidedCardGroupItem(
    groupName: String,
    members: List<FlowPipeline>,
    expanded: Boolean,
    performanceMode: Boolean,
    pulseCounts: Map<String, Int>,
    c: com.afarmessage.app.ui.theme.EnteColors,
    colorForSource: (SourceType) -> Color,
    onToggleExpand: () -> Unit,
    onMasterToggle: (Boolean) -> Unit,
    onToggleMember: (FlowPipeline, Boolean) -> Unit,
    onClickMember: (FlowPipeline) -> Unit,
    onLongClickMember: (FlowPipeline) -> Unit
) {
    val activeCount = members.count { it.enabled }
    val allEnabled = activeCount == members.size && members.isNotEmpty()
    val anyEnabled = activeCount > 0
    val totalToday = members.sumOf { it.todayCount }
    val groupPulse = members.sumOf { pulseCounts[it.id] ?: 0 }
    var headerTopY by remember { mutableFloatStateOf(0f) }
    val statusText = when {
        allEnabled -> "全部运行中"
        anyEnabled -> "运行中 ($activeCount/${members.size})"
        else -> "已暂停"
    }
    val chevronRot by animateFloatAsState(targetValue = if (expanded) 180f else 0f, label = "groupChevron")

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Style B Group Header Card with Style 5 Breathing Micro-Star Constellation
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (anyEnabled) c.card else c.cardDisabled,
            border = BorderStroke(1.dp, c.border),
            modifier = Modifier
                .fillMaxWidth()
                .afarFloatingShadow(cornerRadius = 18.dp, blurRadius = 18.dp, offsetY = 5.dp)
                .onGloballyPositioned { coords -> headerTopY = coords.positionInWindow().y }
                .clickable(onClick = onToggleExpand)
        ) {
            Box(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                ConstellationStarsCanvas(
                    active = anyEnabled,
                    performanceMode = performanceMode,
                    accentColor = c.green,
                    pulseTrigger = groupPulse,
                    cardWindowTopY = headerTopY,
                    modifier = Modifier.matchParentSize()
                )
                Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                Box(
                    modifier = Modifier
                        .padding(vertical = 14.dp)
                        .width(3.5.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp))
                        .background(if (anyEnabled) c.green else c.textMuted)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 13.dp, end = 14.dp, top = 14.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(c.green.copy(alpha = 0.14f))
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text("场景组 · ${members.size} 张", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = c.green)
                                }
                                Text(statusText, fontSize = 11.sp, color = if (anyEnabled) c.textSecondary else c.textMuted)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    groupName,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = c.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription = if (expanded) "折叠" else "展开",
                                    tint = c.textSecondary,
                                    modifier = Modifier.size(18.dp).rotate(chevronRot)
                                )
                            }
                        }
                        Switch(
                            checked = anyEnabled,
                            onCheckedChange = onMasterToggle,
                            colors = SwitchDefaults.colors(checkedTrackColor = c.green, checkedThumbColor = Color.White)
                        )
                    }

                    // Mini status pills for each child card
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        members.forEach { m ->
                            val dotColor = if (m.enabled) colorForSource(m.sourceType) else c.textMuted
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = c.bg,
                                border = BorderStroke(1.dp, c.border)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                                    Text(m.name, fontSize = 11.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = c.border)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (expanded) "点击收起子卡片" else "点击展开子卡片", fontSize = 11.sp, color = c.textSecondary)
                        Text("今日 $totalToday 次", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (anyEnabled) c.green else c.textMuted)
                    }
                }
                }
            }
        }

        // Style B Guided Tree Children with left vertical guide line
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(start = 12.dp)) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(c.green.copy(alpha = 0.28f))
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    members.forEach { m ->
                        val accent = colorForSource(m.sourceType)
                        val srcBadge = if (m.isScheduleCard()) "每 ${formatDurationSeconds(m.safeScheduleIntervalSeconds())}" else m.sourceType.label
                        val subSummary = m.nodes.take(3).joinToString(" → ") { it.label }.ifBlank { "未配置积木" }
                        var childTopY by remember(m.id) { mutableFloatStateOf(0f) }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (m.enabled) c.card else c.cardDisabled,
                            border = BorderStroke(1.dp, c.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .afarFloatingShadow(cornerRadius = 16.dp, blurRadius = 12.dp, offsetY = 3.dp)
                                .onGloballyPositioned { coords -> childTopY = coords.positionInWindow().y }
                                .combinedClickable(
                                    onClick = { onClickMember(m) },
                                    onLongClick = { onLongClickMember(m) }
                                )
                        ) {
                            Box(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                                ConstellationStarsCanvas(
                                    active = m.enabled,
                                    performanceMode = performanceMode,
                                    accentColor = accent,
                                    pulseTrigger = pulseCounts[m.id] ?: 0,
                                    cardWindowTopY = childTopY,
                                    modifier = Modifier.matchParentSize()
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(accent.copy(alpha = 0.14f))
                                                .padding(horizontal = 7.dp, vertical = 1.dp)
                                        ) {
                                            Text(srcBadge, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = accent)
                                        }
                                        if (m.freePipeline) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(c.purple.copy(alpha = 0.14f))
                                                    .padding(horizontal = 7.dp, vertical = 1.dp)
                                            ) {
                                                Text("自由流水线", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = c.purple)
                                            }
                                        }
                                        Text("#${m.ruleOrder}", fontSize = 10.sp, color = c.textMuted)
                                    }
                                    Text(
                                        m.name,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = c.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "$subSummary · 今日 ${m.todayCount} 次",
                                        fontSize = 11.sp,
                                        color = c.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Switch(
                                    checked = m.enabled,
                                    onCheckedChange = { on -> onToggleMember(m, on) },
                                    colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = Color.White)
                                )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FlowCardItem(
    flow: FlowPipeline,
    config: AppConfig,
    c: com.afarmessage.app.ui.theme.EnteColors,
    layoutMode: CardLayoutMode,
    accent: Color,
    icon: ImageVector,
    usable: Boolean,
    pulseCount: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val ctx = LocalContext.current
    val tagChips = flow.nodes.take(3).map { it.label to false }
    val outNames = flow.nodes.filter { it.type == NodeType.OUTPUT_CHANNEL }
        .mapNotNull { n ->
            if ((n.params["dispatchMode"] ?: "BROADCAST").equals("ACTIVE_STANDBY", true)) {
                val pId = n.params["primaryChannelId"].orEmpty().trim()
                val pName = config.channels.firstOrNull { it.id == pId || it.name == pId }?.name
                val sNames = n.params["standbyChannelIds"].orEmpty().split(",").map { it.trim() }
                    .mapNotNull { id -> config.channels.firstOrNull { it.id == id || it.name == id }?.name }
                    .distinct()
                when {
                    pName != null && sNames.isNotEmpty() -> "主:$pName / 备:${sNames.joinToString(",")}"
                    pName != null -> "主:$pName"
                    sNames.isNotEmpty() -> "备:${sNames.joinToString(",")}"
                    else -> null
                }
            } else {
                val names = n.params["channelIds"].orEmpty().split(",").map { it.trim() }
                    .mapNotNull { id -> config.channels.firstOrNull { it.id == id || it.name == id }?.name }
                    .distinct()
                if (names.isNotEmpty()) names.joinToString(" · ") else null
            }
        }
        .distinct()
        .joinToString(" · ")
        .ifBlank {
            when {
                flow.nodes.any { it.type == NodeType.ACTION_LAUNCH_APP || it.type == NodeType.ACTION_GO_HOME } -> "应用调度"
                flow.nodes.any { it.type == NodeType.ACTION_WOL } -> "局域网唤醒"
                flow.nodes.any { it.type == NodeType.ACTION_DISCARD } -> "静默记录"
                else -> "未绑定渠道"
            }
        }

    PulseTaskCard(
        category = "#${flow.ruleOrder} · ${flow.sourceType.label} · ${if (flow.continueOnMatch) "继续→" else "命中即停"}",
        categoryIcon = icon,
        title = flow.name,
        tags = tagChips,
        footerLeft = "输出：$outNames",
        footerRight = "今日 ${flow.todayCount} 次",
        enabled = flow.enabled,
        usable = usable,
        locked = flow.locked,
        performanceMode = config.performanceMode,
        accentColor = accent,
        layoutMode = layoutMode,
        pulseTrigger = pulseCount,
        onToggle = { on ->
            ConfigRepository.updateConfig { cfg -> cfg.copy(flows = cfg.flows.map { if (it.id == flow.id) it.copy(enabled = on) else it }) }
            if (on) ConfigRepository.emitCardPulse(flow.id)
        },
        onToggleLock = {
            val nextLock = !flow.locked
            ConfigRepository.updateConfig { cfg -> cfg.copy(flows = cfg.flows.map { if (it.id == flow.id) it.copy(locked = nextLock) else it }) }
            Toast.makeText(ctx, if (nextLock) "🔒 已锁定「${flow.name}」" else "🔓 已解锁「${flow.name}」", Toast.LENGTH_SHORT).show()
        },
        onRequestDelete = onRequestDelete,
        onClick = onClick,
        onLongClick = onLongClick
    )
}

@Composable
private fun FabDrawerPill(label: String, icon: ImageVector, tint: Color, onClick: () -> Unit) {
    val c = LocalEnteColors.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier.afarFloatingShadow(cornerRadius = 16.dp, blurRadius = 14.dp, offsetY = 4.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DrawerItem(
    icon: ImageVector,
    title: String,
    badge: String = "",
    badgeColor: Color = Color.Gray,
    onClick: () -> Unit
) {
    val c = LocalEnteColors.current
    Surface(shape = RoundedCornerShape(12.dp), color = Color.Transparent, onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(icon, contentDescription = title, tint = c.textSecondary, modifier = Modifier.size(20.dp))
                Text(title, fontSize = 14.sp, color = c.textPrimary)
            }
            if (badge.isNotBlank()) Text(badge, fontSize = 11.sp, color = badgeColor, fontWeight = FontWeight.Medium)
        }
    }
}
