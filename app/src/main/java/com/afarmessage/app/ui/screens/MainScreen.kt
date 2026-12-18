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
import com.afarmessage.app.ui.components.EnteCardBottomSheet
import com.afarmessage.app.ui.components.PulseTaskCard
import com.afarmessage.app.ui.components.RecycleBinPiPDialog
import com.afarmessage.app.ui.components.ReportServiceDialog
import com.afarmessage.app.ui.components.ScreenWatchDialog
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

    fun colorForSource(st: SourceType): Color = when (st) {
        SourceType.APP_NOTIFICATION, SourceType.APP_FULLTEXT -> c.green
        SourceType.SMS -> c.blue
        SourceType.CALL -> c.amber
        SourceType.SCHEDULE -> c.purple
    }

    fun iconForSource(st: SourceType): ImageVector = when (st) {
        SourceType.APP_NOTIFICATION, SourceType.APP_FULLTEXT -> Icons.Default.Apps
        SourceType.SMS -> Icons.Default.Sms
        SourceType.CALL -> Icons.Default.Call
        SourceType.SCHEDULE -> Icons.Default.Code
    }

    fun colorForLogCategory(cat: String): Pair<String, Color> = when (cat) {
        "APP", "FLOW" -> "软件" to c.green
        "SMS" -> "短信" to c.blue
        "CALL" -> "电话" to c.amber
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
    }

    fun isFlowUsable(flow: FlowPipeline): Boolean {
        val outNodes = flow.nodes.filter { it.type == NodeType.OUTPUT_CHANNEL && !it.bypassed }
        if (outNodes.isEmpty()) return false
        val targetIds = outNodes.flatMap { it.params["channelIds"].orEmpty().split(",") }.filter { it.isNotBlank() }
        return targetIds.any { id ->
            val ch = config.channels.firstOrNull { it.id == id || it.name == id }
            ch != null && ch.enabled && isChannelUsable(ch)
        }
    }

    editingFlowId?.let { fid ->
        FlowEditorScreen(flowId = fid, onBack = { editingFlowId = null })
        return
    }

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
                    DrawerItem(
                        icon = Icons.Default.Visibility,
                        title = "123木头人 (盯屏监控)",
                        badge = "${config.screenWatches.count { it.enabled }} 运行",
                        badgeColor = c.purple
                    ) {
                        showScreenWatchDialog = true
                        scope.launch { drawerState.close() }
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
                                    else -> SourceType.APP_NOTIFICATION
                                }
                                val newFlow = FlowPipeline(
                                    ruleOrder = ConfigRepository.nextRuleOrder(),
                                    name = "新建${src.label}任务",
                                    sourceType = src,
                                    nodes = listOf(FlowNode(type = NodeType.OUTPUT_CHANNEL, label = "渠道输出"))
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
                        shape = RoundedCornerShape(16.dp)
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
                    .padding(horizontal = 16.dp)
            ) {
                // Separated 3-Mode Toolbar: [Left Mode Switcher] | [Right Sub-category Chips with Icons]
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box {
                        Surface(
                            shape = CircleShape,
                            color = c.pineGreen.copy(alpha = 0.22f),
                            border = BorderStroke(1.dp, c.green.copy(alpha = 0.45f)),
                            onClick = { modeDropdownExpanded = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(toolbarMode.icon, contentDescription = null, tint = c.green, modifier = Modifier.size(14.dp))
                                Text(toolbarMode.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.green)
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = c.green, modifier = Modifier.size(16.dp))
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

                // Main Content Body
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(if (config.cardLayoutMode == CardLayoutMode.COMPACT) 6.dp else 10.dp),
                    contentPadding = PaddingValues(bottom = 86.dp)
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
                                    shape = RoundedCornerShape(14.dp),
                                    color = if (checked) c.green.copy(alpha = 0.08f) else c.card,
                                    border = BorderStroke(1.dp, if (checked) c.green else if (log.success) c.border else c.danger.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .combinedClickable(
                                            onClick = {
                                                if (logMultiSelect) {
                                                    selectedLogIds = if (checked) selectedLogIds - log.id else selectedLogIds + log.id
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
                                val matchT = when (typeFilter) {
                                    "all" -> true
                                    "app" -> f.sourceType == SourceType.APP_NOTIFICATION || f.sourceType == SourceType.APP_FULLTEXT
                                    "sms" -> f.sourceType == SourceType.SMS
                                    "call" -> f.sourceType == SourceType.CALL
                                    else -> false
                                }
                                matchT && (searchQuery.isBlank() || f.name.contains(searchQuery, true))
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
                                items(matchingFlows, key = { "flow_${it.id}" }) { flow ->
                                    FlowCardItem(
                                        flow, config, c, config.cardLayoutMode,
                                        colorForSource(flow.sourceType), iconForSource(flow.sourceType),
                                        isFlowUsable(flow), pulseCounts[flow.id] ?: 0,
                                        onClick = { editingFlowId = flow.id },
                                        onLongClick = { longPressedFlow = flow },
                                        onRequestDelete = {
                                            if (flow.locked) Toast.makeText(ctx, "卡片已锁定，请先左滑解锁", Toast.LENGTH_SHORT).show()
                                            else pendingDeleteFlow = flow
                                        }
                                    )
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
            onPulseTest = { ConfigRepository.emitCardPulse(f.id); longPressedFlow = null },
            onMoveToTrash = {
                longPressedFlow = null
                if (f.locked) Toast.makeText(ctx, "卡片已锁定，请先解锁", Toast.LENGTH_SHORT).show()
                else pendingDeleteFlow = f
            }
        )
    }

    if (showWolDialog) WolManagerDialog(config = config, onDismiss = { showWolDialog = false })
    if (showScreenWatchDialog) ScreenWatchDialog(config = config, pickedRegion = lastPickedRegion, onDismiss = { showScreenWatchDialog = false })
    if (showReportDialog) ReportServiceDialog(config = config, onDismiss = { showReportDialog = false })

    quickRenameFlow?.let { f ->
        var title by remember { mutableStateOf(f.name) }
        AlertDialog(
            onDismissRequest = { quickRenameFlow = null },
            containerColor = c.card,
            title = { Text("修改卡片名称", color = c.textPrimary, fontSize = 15.sp) },
            text = { OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("卡片名称") }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    ConfigRepository.updateConfig { cfg -> cfg.copy(flows = cfg.flows.map { if (it.id == f.id) it.copy(name = title.ifBlank { f.name }) else it }) }
                    quickRenameFlow = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { quickRenameFlow = null }) { Text("取消") } }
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

    // ==================== PERMISSION GUIDE (AUTO-REFRESHED ON RESUME) ====================
    if (showPermDialog) {
        AlertDialog(
            onDismissRequest = {
                ConfigRepository.updateConfig { it.copy(hasCompletedOnboarding = true) }
                showPermDialog = false
            },
            containerColor = c.card,
            title = { Text(if (!config.hasCompletedOnboarding) "欢迎使用彼信 · 权限引导" else "权限与后台状态（切回自动刷新）", color = c.textPrimary, fontSize = 15.sp) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    permItems.forEach { item ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.bg,
                            border = BorderStroke(1.dp, if (item.granted) c.green.copy(alpha = 0.35f) else c.danger.copy(alpha = 0.4f)),
                            onClick = { PermissionChecker.openPermissionPage(ctx, item.key) }
                        ) {
                            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                                    Text(item.statusText, fontSize = 11.sp, color = if (item.granted) c.green else c.danger)
                                }
                                Text(if (item.granted) "✓" else "去开启 →", fontSize = 12.sp, color = if (item.granted) c.green else c.danger)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("已开启系统「应用自启动」", fontSize = 12.sp, color = c.textPrimary)
                        Switch(checked = config.autoStartConfirmed, onCheckedChange = { ok ->
                            ConfigRepository.updateConfig { it.copy(autoStartConfirmed = ok) }
                            permItems = PermissionChecker.inspectAll(ctx)
                        })
                    }
                    OutlinedButton(onClick = { onRequestRuntimePerms() }, modifier = Modifier.fillMaxWidth()) { Text("一键申请短信 / 通话 / 通知权限") }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    ConfigRepository.updateConfig { it.copy(hasCompletedOnboarding = true) }
                    showPermDialog = false
                }) { Text("完成") }
            }
        )
    }

    // ==================== WATCHDOG DIALOG ====================
    if (showWatchdogDialog) {
        val wd = config.watchdog
        var lowBat by remember { mutableStateOf(wd.lowBatteryEnabled) }
        var threshold by remember { mutableStateOf(wd.lowBatteryThreshold.toString()) }
        var discAlert by remember { mutableStateOf(wd.serviceDisconnectAlert) }
        var permAlert by remember { mutableStateOf(wd.permissionRevokeAlert) }
        var alertChId by remember { mutableStateOf(wd.alertChannelId) }
        var hbOn by remember { mutableStateOf(wd.heartbeatEnabled) }
        var hbUrl by remember { mutableStateOf(wd.heartbeatUrl) }
        var hbMin by remember { mutableStateOf(wd.heartbeatIntervalMinutes.toString()) }
        val bgItem = permItems.firstOrNull { it.key == "battery" }
        val autoItem = permItems.firstOrNull { it.key == "autostart" }

        AlertDialog(
            onDismissRequest = { showWatchdogDialog = false },
            containerColor = c.card,
            title = { Text("进程守护 · 自启动 · 心跳", color = c.textPrimary, fontSize = 16.sp) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(shape = RoundedCornerShape(10.dp), color = c.bg, border = BorderStroke(1.dp, c.border)) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("允许后台无限制运行", fontSize = 12.sp, color = c.textPrimary)
                                Text(bgItem?.statusText ?: "待检测", fontSize = 11.sp, color = if (bgItem?.granted == true) c.green else c.danger)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("应用自启动状态", fontSize = 12.sp, color = c.textPrimary)
                                Text(autoItem?.statusText ?: "待确认", fontSize = 11.sp, color = if (autoItem?.granted == true) c.green else c.danger)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { PermissionChecker.openPermissionPage(ctx, "battery") }, modifier = Modifier.weight(1f)) { Text("后台设置", fontSize = 11.sp) }
                                OutlinedButton(onClick = { PermissionChecker.openVendorAutoStart(ctx) }, modifier = Modifier.weight(1f)) { Text("自启动", fontSize = 11.sp) }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("低电量预警", fontSize = 13.sp, color = c.textPrimary)
                        Switch(checked = lowBat, onCheckedChange = { lowBat = it })
                    }
                    OutlinedTextField(value = threshold, onValueChange = { threshold = it }, label = { Text("低电量阈值 (%)") }, singleLine = true)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("服务断开 / 划掉告警", fontSize = 13.sp, color = c.textPrimary)
                        Switch(checked = discAlert, onCheckedChange = { discAlert = it })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("权限撤回巡检告警", fontSize = 13.sp, color = c.textPrimary)
                        Switch(checked = permAlert, onCheckedChange = { permAlert = it })
                    }
                    Text("守护告警接收通道（低电量/断开/权限撤回推送到此通道）：", fontSize = 11.sp, color = c.green)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = alertChId.isBlank(),
                            onClick = { alertChId = "" },
                            label = { Text("默认首条启用通道", fontSize = 11.sp) }
                        )
                        config.channels.forEach { ch ->
                            FilterChip(
                                selected = alertChId == ch.id,
                                onClick = { alertChId = ch.id },
                                label = { Text(ch.name, fontSize = 11.sp) }
                            )
                        }
                    }
                    HorizontalDivider(color = c.border)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("外部心跳上报", fontSize = 13.sp, color = c.textPrimary)
                        Switch(checked = hbOn, onCheckedChange = { hbOn = it })
                    }
                    OutlinedTextField(value = hbUrl, onValueChange = { hbUrl = it }, label = { Text("心跳 URL") }, singleLine = true)
                    OutlinedTextField(value = hbMin, onValueChange = { hbMin = it }, label = { Text("上报间隔 (分钟)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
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
                                heartbeatIntervalMinutes = hbMin.toIntOrNull() ?: 20
                            )
                        )
                    }
                    showWatchdogDialog = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showWatchdogDialog = false }) { Text("取消") } }
        )
    }

    // ==================== KEYWORD LIBRARY ====================
    if (showKeywordsDialog) {
        var newName by remember { mutableStateOf("") }
        var newVal by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showKeywordsDialog = false },
            containerColor = c.card,
            title = { Text("常用关键词库", color = c.textPrimary, fontSize = 16.sp) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    config.keywords.forEach { kw ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(kw.name, fontSize = 13.sp, color = c.textPrimary, fontWeight = FontWeight.Medium)
                                Text(kw.value, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = {
                                ConfigRepository.updateConfig { cfg -> cfg.copy(keywords = cfg.keywords.filterNot { it.id == kw.id }) }
                            }) { Icon(Icons.Default.Delete, contentDescription = "删除", tint = c.danger, modifier = Modifier.size(18.dp)) }
                        }
                    }
                    HorizontalDivider(color = c.border)
                    OutlinedTextField(value = newName, onValueChange = { newName = it }, label = { Text("关键词别名") }, singleLine = true)
                    OutlinedTextField(value = newVal, onValueChange = { newVal = it }, label = { Text("实际匹配内容") }, singleLine = true)
                    Button(onClick = {
                        if (newName.isNotBlank() && newVal.isNotBlank()) {
                            ConfigRepository.updateConfig { cfg -> cfg.copy(keywords = cfg.keywords + KeywordTag(name = newName.trim(), value = newVal.trim())) }
                            newName = ""; newVal = ""
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("+ 添加到词库") }
                }
            },
            confirmButton = { TextButton(onClick = { showKeywordsDialog = false }) { Text("完成") } }
        )
    }

    // ==================== CHANNEL EDIT (TEST-BEFORE-SAVE) ====================
    editingChannel?.let { ch ->
        var name by remember { mutableStateOf(ch.name) }
        var type by remember { mutableStateOf(ch.type) }
        val s = remember { mutableStateMapOf<String, String>().apply { putAll(ch.settings) } }
        var testOk by remember { mutableStateOf(false) }
        var testMsg by remember { mutableStateOf("请先点击「▶ 测试通道」验证连通后再保存") }
        fun buildCandidate() = ch.copy(name = name.ifBlank { type.label }, type = type, settings = s.toMap())

        AlertDialog(
            onDismissRequest = { editingChannel = null },
            containerColor = c.card,
            title = { Text("配置转发通道", color = c.textPrimary, fontSize = 16.sp) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it; testOk = false }, label = { Text("通道名称") }, singleLine = true)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ChannelType.entries.forEach { ct ->
                            FilterChip(selected = type == ct, onClick = { type = ct; testOk = false }, label = { Text(ct.label, fontSize = 11.sp) })
                        }
                    }
                    when (type) {
                        ChannelType.BARK -> {
                            OutlinedTextField(value = s["url"].orEmpty(), onValueChange = { s["url"] = it; testOk = false }, label = { Text("Bark URL (含 Key)") }, singleLine = true)
                            OutlinedTextField(value = s["group"] ?: "彼信", onValueChange = { s["group"] = it }, label = { Text("分组") }, singleLine = true)
                        }
                        ChannelType.SMTP -> {
                            OutlinedTextField(value = s["host"] ?: "smtp.163.com", onValueChange = { s["host"] = it; testOk = false }, label = { Text("SMTP 服务器") }, singleLine = true)
                            OutlinedTextField(value = s["port"] ?: "465", onValueChange = { s["port"] = it; testOk = false }, label = { Text("端口") }, singleLine = true)
                            OutlinedTextField(value = s["username"].orEmpty(), onValueChange = { s["username"] = it; testOk = false }, label = { Text("发件邮箱") }, singleLine = true)
                            OutlinedTextField(value = s["password"].orEmpty(), onValueChange = { s["password"] = it; testOk = false }, label = { Text("授权码") }, singleLine = true)
                            OutlinedTextField(
                                value = s["to"].orEmpty(),
                                onValueChange = { s["to"] = it; testOk = false },
                                label = { Text("收件人邮箱 (不限人数，逗号/分号/换行分隔)") },
                                singleLine = false,
                                minLines = 2,
                                maxLines = 5
                            )
                            OutlinedTextField(value = s["subject"] ?: "彼信通知 - {{line1}}", onValueChange = { s["subject"] = it }, label = { Text("动态主题模板") }, singleLine = true)
                        }
                        ChannelType.DINGTALK, ChannelType.FEISHU -> {
                            OutlinedTextField(value = s["webhook"].orEmpty(), onValueChange = { s["webhook"] = it; testOk = false }, label = { Text("Webhook URL") }, singleLine = true)
                            OutlinedTextField(value = s["secret"].orEmpty(), onValueChange = { s["secret"] = it; testOk = false }, label = { Text("加签 Secret (可选)") }, singleLine = true)
                        }
                        ChannelType.WECOM_BOT -> OutlinedTextField(value = s["webhook"].orEmpty(), onValueChange = { s["webhook"] = it; testOk = false }, label = { Text("企微 Webhook URL") }, singleLine = true)
                        ChannelType.TELEGRAM -> {
                            OutlinedTextField(value = s["token"].orEmpty(), onValueChange = { s["token"] = it; testOk = false }, label = { Text("Bot Token") }, singleLine = true)
                            OutlinedTextField(value = s["chatId"].orEmpty(), onValueChange = { s["chatId"] = it; testOk = false }, label = { Text("Chat ID") }, singleLine = true)
                        }
                        ChannelType.PUSHPLUS -> OutlinedTextField(value = s["token"].orEmpty(), onValueChange = { s["token"] = it; testOk = false }, label = { Text("PushPlus Token") }, singleLine = true)
                        ChannelType.SERVERCHAN -> OutlinedTextField(value = s["sendKey"].orEmpty(), onValueChange = { s["sendKey"] = it; testOk = false }, label = { Text("Server酱 SendKey") }, singleLine = true)
                        ChannelType.WEBHOOK -> OutlinedTextField(value = s["url"].orEmpty(), onValueChange = { s["url"] = it; testOk = false }, label = { Text("HTTP POST URL") }, singleLine = true)
                    }

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (testOk) c.green.copy(alpha = 0.12f) else c.bg,
                        border = BorderStroke(1.dp, if (testOk) c.green else if (testMsg.startsWith("×")) c.danger else c.border)
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(testMsg, fontSize = 11.sp, color = if (testOk) c.green else if (testMsg.startsWith("×")) c.danger else c.textSecondary)
                            OutlinedButton(onClick = {
                                testMsg = "正在发送测试消息..."
                                scope.launch {
                                    val tel = DeviceTelemetry.capture(ctx)
                                    val res = ChannelSender.send(buildCandidate(), "彼信通道测试", "通道连通正常！\n${tel.formatSummary(true, true)}")
                                    testOk = res.isSuccess
                                    testMsg = if (res.isSuccess) "✓ 测试通过，可以保存" else "× 失败: ${res.exceptionOrNull()?.message}"
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("▶ 测试通道连通性") }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = testOk, onClick = {
                    val saved = buildCandidate()
                    ConfigRepository.updateConfig { cfg ->
                        val exists = cfg.channels.any { it.id == saved.id }
                        cfg.copy(channels = if (exists) cfg.channels.map { if (it.id == saved.id) saved else it } else cfg.channels + saved)
                    }
                    editingChannel = null
                }) { Text(if (testOk) "✓ 保存" else "测试通过后保存", color = if (testOk) c.green else c.textMuted) }
            },
            dismissButton = {
                val callers = ConfigRepository.getFlowsUsingChannel(ch)
                TextButton(onClick = {
                    if (callers.isNotEmpty()) {
                        Toast.makeText(ctx, "无法删除：当前正被 ${callers.joinToString()} 调用，仅允许修改！", Toast.LENGTH_LONG).show()
                    } else {
                        editingChannel = null
                        pendingDeleteChannel = ch
                    }
                }) { Text(if (callers.isNotEmpty()) "被调用中" else "删除", color = if (callers.isNotEmpty()) c.textMuted else c.danger) }
            }
        )
    }

    // ==================== JS TASK EDIT ====================
    editingJsTask?.let { task ->
        var name by remember { mutableStateOf(task.name) }
        var hour by remember { mutableStateOf(task.hour.toString()) }
        var minute by remember { mutableStateOf(task.minute.toString()) }
        var jitter by remember { mutableStateOf(task.jitterMinutes.toString()) }
        var script by remember { mutableStateOf(task.script) }
        AlertDialog(
            onDismissRequest = { editingJsTask = null },
            containerColor = c.card,
            title = { Text("编辑定时 JS 脚本", color = c.textPrimary, fontSize = 16.sp) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("脚本名称") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = hour, onValueChange = { hour = it }, label = { Text("时") }, modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(value = minute, onValueChange = { minute = it }, label = { Text("分") }, modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(value = jitter, onValueChange = { jitter = it }, label = { Text("随机±分") }, modifier = Modifier.weight(1f), singleLine = true)
                    }
                    OutlinedTextField(value = script, onValueChange = { script = it }, label = { Text("Rhino JS 代码") }, modifier = Modifier.fillMaxWidth().height(180.dp), textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val saved = task.copy(name = name.ifBlank { "定时脚本" }, hour = hour.toIntOrNull()?.coerceIn(0, 23) ?: 8, minute = minute.toIntOrNull()?.coerceIn(0, 59) ?: 0, jitterMinutes = jitter.toIntOrNull()?.coerceIn(0, 60) ?: 5, script = script)
                    ConfigRepository.updateConfig { cfg ->
                        val exists = cfg.jsTasks.any { it.id == saved.id }
                        cfg.copy(jsTasks = if (exists) cfg.jsTasks.map { if (it.id == saved.id) saved else it } else cfg.jsTasks + saved)
                    }
                    TaskScheduler.rescheduleAll(ctx)
                    editingJsTask = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingJsTask = null }) { Text("取消") } }
        )
    }

    // ==================== BUILT-IN GITHUB AUTO-UPDATE (NO MANUAL REPO INPUT!) ====================
    if (showUpdateDialog) {
        val builtInRepo = "Pearx1n/AfarMessage"
        var mirror by remember { mutableStateOf(config.watchdog.githubMirrorPrefix) }
        var status by remember { mutableStateOf("当前版本：v${BuildConfig.VERSION_NAME}\n官方仓库：github.com/$builtInRepo") }
        var latestInfo by remember { mutableStateOf<GithubReleaseInfo?>(null) }

        AlertDialog(
            onDismissRequest = { showUpdateDialog = false },
            containerColor = c.card,
            title = { Text("检查更新 · GitHub", color = c.textPrimary, fontSize = 16.sp) },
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
                    status = "正在连接 GitHub Releases..."
                    scope.launch {
                        val res = GithubUpdater.checkLatest(builtInRepo, mirror)
                        if (res.isSuccess) {
                            val info = res.getOrThrow()
                            latestInfo = info
                            status = if (info.hasUpdate) "发现新版本 ${info.tagName}\n${info.changelog.take(150)}" else "已是最新版本 (${info.tagName})"
                        } else {
                            status = "暂无正式 Release 或网络受限：${res.exceptionOrNull()?.message}"
                        }
                    }
                }) { Text("立即检查") }
            },
            dismissButton = { TextButton(onClick = { showUpdateDialog = false }) { Text("关闭") } }
        )
    }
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
        .flatMap { it.params["channelIds"].orEmpty().split(",") }
        .mapNotNull { id -> config.channels.firstOrNull { it.id == id || it.name == id }?.name }
        .distinct()
        .joinToString(" · ")
        .ifBlank { "未绑定渠道" }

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
        shape = RoundedCornerShape(14.dp),
        color = c.card,
        border = BorderStroke(1.dp, c.border),
        shadowElevation = 8.dp,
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
