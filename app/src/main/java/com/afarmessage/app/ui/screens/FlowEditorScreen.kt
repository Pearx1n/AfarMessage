package com.afarmessage.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.engine.DagExecutor
import com.afarmessage.app.engine.PipelineDsl
import com.afarmessage.app.model.*
import com.afarmessage.app.ui.components.rubberVerticalOverscroll
import com.afarmessage.app.ui.theme.LocalEnteColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledAppInfo(val label: String, val pkg: String, val icon: ImageBitmap? = null)

private data class EditorRefSnapshot(
    val keywords: List<KeywordTag>,
    val channels: List<ChannelConfig>,
    val wolDevices: List<WolDevice>,
    val jsTasks: List<JsTask>,
    val performanceMode: Boolean
)

private enum class EditorSection { COND, PROC, ACT }

private fun isCondNodeType(t: NodeType): Boolean = t in setOf(
    NodeType.FILTER_TAGS, NodeType.FILTER_LOGIC, NodeType.FILTER_REGEX, NodeType.FILTER_TIME_WINDOW, NodeType.FILTER_DEDUP, NodeType.STAT_COUNT
)

private fun isActionNodeType(t: NodeType): Boolean = t in setOf(
    NodeType.OUTPUT_CHANNEL, NodeType.ACTION_DELAY, NodeType.ACTION_WOL, NodeType.ACTION_DISCARD
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FlowEditorScreen(
    flowId: String,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalEnteColors.current
    // Precision subscription: ignore unrelated background changes (todayCount, channelSendCounts, screenWatches)
    // so typing in FlowEditorScreen is NEVER interrupted by background recompositions!
    val refFlow = remember {
        ConfigRepository.config.map {
            EditorRefSnapshot(it.keywords, it.channels, it.wolDevices, it.jsTasks, it.performanceMode)
        }.distinctUntilChanged()
    }
    val initialSnap = remember {
        val cur = ConfigRepository.config.value
        EditorRefSnapshot(cur.keywords, cur.channels, cur.wolDevices, cur.jsTasks, cur.performanceMode)
    }
    val config by refFlow.collectAsState(initial = initialSnap)
    val savedFlow = remember(flowId) { ConfigRepository.config.value.flows.firstOrNull { it.id == flowId } } ?: return
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var draft by remember(flowId) { mutableStateOf(savedFlow) }
    var testPassed by remember(flowId) { mutableStateOf(savedFlow.verifiedOnce || savedFlow.whisperSignatureApplied) }
    var lastRunResult by remember { mutableStateOf<PipelineRunResult?>(null) }
    var showUnsavedExitDialog by remember { mutableStateOf(false) }
    val isDirty = draft != savedFlow

    // Listen for guided screen-watch region pick returning directly into this FlowEditor!
    val incomingPick by com.afarmessage.app.service.RegionOverlayController.pickedRegion.collectAsState()
    LaunchedEffect(incomingPick) {
        if (incomingPick != null) {
            val pr = com.afarmessage.app.service.RegionOverlayController.consumePickedRegion()
            if (pr != null) {
                val curSw = draft.screenWatch ?: ScreenWatchConfig()
                val nextPkgs = if (pr.targetPackage.isNotBlank() && pr.targetPackage !in draft.targetPackages) {
                    draft.targetPackages + pr.targetPackage
                } else draft.targetPackages
                draft = draft.copy(
                    sourceType = SourceType.SCREEN_WATCH,
                    targetPackages = nextPkgs,
                    screenWatch = curSw.copy(
                        fullScreen = pr.fullScreen,
                        leftRatio = pr.leftRatio,
                        topRatio = pr.topRatio,
                        rightRatio = pr.rightRatio,
                        bottomRatio = pr.bottomRatio,
                        foregroundOnly = pr.targetPackage.isNotBlank() || curSw.foregroundOnly
                    )
                )
            }
        }
    }

    fun requestExit() {
        if (isDirty) showUnsavedExitDialog = true else onBack()
    }

    BackHandler(enabled = isDirty) {
        showUnsavedExitDialog = true
    }

    var addPickerSection by remember { mutableStateOf<EditorSection?>(null) }
    var replaceTargetIndex by remember { mutableStateOf<Int?>(null) }
    var longPressIndex by remember { mutableStateOf<Int?>(null) }
    var editNodeIndex by remember { mutableStateOf<Int?>(null) }
    var showAppPickerDialog by remember { mutableStateOf(false) }
    var showDslDialog by remember { mutableStateOf(false) }
    var showTestDialog by remember { mutableStateOf(false) }

    // Load installed launchable apps with real icons
    var installedApps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) {
            val pm = ctx.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(intent, 0)
                .map { ri ->
                    val bmp = runCatching { ri.loadIcon(pm).toBitmap(64, 64).asImageBitmap() }.getOrNull()
                    InstalledAppInfo(
                        label = ri.loadLabel(pm)?.toString() ?: ri.activityInfo.packageName,
                        pkg = ri.activityInfo.packageName,
                        icon = bmp
                    )
                }
                .distinctBy { it.pkg }
                .sortedBy { it.label.lowercase() }
        }
    }

    fun mutateDraft(transform: (FlowPipeline) -> FlowPipeline) {
        draft = transform(draft)
    }

    // Partition draft.nodes with remember(draft.nodes) so typing in Card Info never recalculates indices!
    val partitions = remember(draft.nodes) {
        val firstAct = draft.nodes.indexOfFirst { isActionNodeType(it.type) }.let { if (it < 0) draft.nodes.size else it }
        val condEnd = draft.nodes.take(firstAct).takeWhile { isCondNodeType(it.type) }.size
        Triple(condEnd, firstAct, Triple((0 until condEnd).toList(), (condEnd until firstAct).toList(), (firstAct until draft.nodes.size).toList()))
    }
    val condEndIdx = partitions.first
    val firstActionIdx = partitions.second
    val (condIndices, procIndices, actIndices) = partitions.third

    fun sectionOfIndex(idx: Int): EditorSection = when {
        idx < condEndIdx -> EditorSection.COND
        idx < firstActionIdx -> EditorSection.PROC
        else -> EditorSection.ACT
    }

    fun commitSave() {
        // First-save-only default signature: "—— 来自彼信的悄悄话" (only when card actually pushes to a channel!)
        val hasPush = draft.nodes.any { it.type == NodeType.OUTPUT_CHANNEL }
        val finalFlow = if (!draft.whisperSignatureApplied && hasPush) {
            val sig = "\n—— 来自彼信的悄悄话"
            val updatedNodes = draft.nodes.toMutableList()
            val tplIdx = updatedNodes.indexOfLast { it.type == NodeType.FORMAT_TEMPLATE }
            if (tplIdx >= 0) {
                val oldBody = updatedNodes[tplIdx].params["body"].orEmpty().ifBlank { "{{text}}" }
                if (!oldBody.contains("来自彼信的悄悄话")) {
                    updatedNodes[tplIdx] = updatedNodes[tplIdx].copy(params = updatedNodes[tplIdx].params + ("body" to (oldBody + sig)))
                }
            } else {
                val outIdx = updatedNodes.indexOfFirst { isActionNodeType(it.type) }.let { if (it < 0) updatedNodes.size else it }
                updatedNodes.add(
                    outIdx,
                    FlowNode(
                        type = NodeType.FORMAT_TEMPLATE,
                        label = "彼信尾注",
                        params = mapOf("title" to "{{app}} · {{sender}}", "body" to "{{text}}$sig")
                    )
                )
            }
            draft.copy(nodes = updatedNodes, whisperSignatureApplied = true, verifiedOnce = true)
        } else if (!draft.whisperSignatureApplied) {
            draft.copy(whisperSignatureApplied = true, verifiedOnce = true)
        } else draft.copy(verifiedOnce = true)

        ConfigRepository.updateConfig { cfg ->
            cfg.copy(flows = cfg.flows.map { if (it.id == finalFlow.id) finalFlow else it })
        }
        Toast.makeText(ctx, "✓ 流程已保存生效", Toast.LENGTH_SHORT).show()
        onBack()
    }

    val activeSources = draft.allSourceTypes()
    val needsAppPicker = SourceType.APP_NOTIFICATION in activeSources || SourceType.APP_FULLTEXT in activeSources
    val needsFullTextCfg = SourceType.APP_FULLTEXT in activeSources

    fun toggleSource(st: SourceType) {
        val next = activeSources.toMutableSet()
        if (st in next) {
            if (next.size <= 1) {
                Toast.makeText(ctx, "至少保留 1 个触发来源", Toast.LENGTH_SHORT).show()
                return
            }
            next.remove(st)
        } else {
            next.add(st)
        }
        val primary = next.first()
        val extras = next.drop(1)
        mutateDraft { it.copy(sourceType = primary, extraSourceTypes = extras) }
    }

    Scaffold(
        containerColor = c.bg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = c.bg, titleContentColor = c.textPrimary),
                navigationIcon = {
                    IconButton(onClick = { requestExit() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = c.textPrimary)
                    }
                },
                title = {
                    Column {
                        Text(draft.name.ifBlank { "未命名规则" }, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (testPassed) "✓ 可直接保存 · 也可随时点 ▶ 手动测试" else "新建卡片 · 请先点 ▶ 测试通过一次后保存",
                            fontSize = 11.sp,
                            color = if (testPassed) c.green else c.textSecondary
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showDslDialog = true }) {
                        Icon(Icons.Default.Code, contentDescription = "规范代码", tint = c.textPrimary)
                    }
                    IconButton(onClick = { showTestDialog = true }) {
                        Icon(Icons.Default.PlayArrow, contentDescription = "测试流程", tint = c.green)
                    }
                }
            )
        },
        bottomBar = {
            Surface(color = c.card, border = BorderStroke(1.dp, c.border), modifier = Modifier.imePadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(onClick = { showTestDialog = true }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("测试流程")
                    }
                    Button(
                        onClick = {
                            if (testPassed) commitSave()
                            else {
                                Toast.makeText(ctx, "请先点击「测试流程」验证通过", Toast.LENGTH_SHORT).show()
                                showTestDialog = true
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (testPassed) c.green else c.chipBg,
                            contentColor = if (testPassed) Color.Black else c.textSecondary
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (testPassed) "✓ 保存卡片" else "首次测试后保存", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .rubberVerticalOverscroll(enabled = !config.performanceMode)
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp)
        ) {
            // Test Result Summary Banner
            lastRunResult?.let { res ->
                item(key = "test_banner") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (res.passed) c.green.copy(alpha = 0.12f) else c.danger.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, if (res.passed) c.green.copy(alpha = 0.45f) else c.danger.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = if (res.passed) "✓ 全部流程测试通过（可点击底部保存）" else "× 测试未通过：下方标红积木拦截了消息",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (res.passed) c.green else c.danger
                            )
                            if (res.passed) {
                                Text("动作结果：${res.sentChannels.joinToString(" + ").ifBlank { "通过" }}\n输出预览：${res.finalTitle} | ${res.finalBody.take(120)}", fontSize = 11.sp, color = c.textSecondary)
                            }
                        }
                    }
                }
            }

            // =========================================================================
            // SECTION ① 卡片信息 (Isolated composable to prevent full-page recomposition while typing)
            // =========================================================================
            item(key = "sec_1_info") {
                Section1CardInfo(
                    initialName = draft.name,
                    initialRuleOrder = draft.ruleOrder,
                    todayCount = draft.todayCount,
                    isScreenWatch = draft.isScreenWatchCard(),
                    continueOnMatch = draft.continueOnMatch,
                    urgentBypassDnd = draft.urgentBypassDnd,
                    onNameChange = { v -> mutateDraft { it.copy(name = v) } },
                    onOrderChange = { num -> mutateDraft { it.copy(ruleOrder = num) } },
                    onResetCount = {
                        ConfigRepository.resetFlowCount(draft.id)
                        draft = draft.copy(todayCount = 0)
                        Toast.makeText(ctx, "✓ 今日命中计数已清零", Toast.LENGTH_SHORT).show()
                    },
                    onModeSwitch = { toWatch ->
                        mutateDraft {
                            if (toWatch) it.copy(sourceType = SourceType.SCREEN_WATCH, extraSourceTypes = emptyList(), screenWatch = it.screenWatch ?: ScreenWatchConfig())
                            else it.copy(sourceType = SourceType.APP_NOTIFICATION, screenWatch = null)
                        }
                    },
                    onContinueChange = { on -> mutateDraft { it.copy(continueOnMatch = on) } },
                    onUrgentChange = { on -> mutateDraft { it.copy(urgentBypassDnd = on) } }
                )
            }

            // =========================================================================
            // SECTION ② 如果（触发来源 + 匹配条件） (Strict Position 2)
            // =========================================================================
            item(key = "sec_2_if") {
                SectionContainer(
                    stepBadge = "②",
                    title = if (draft.isScreenWatchCard()) "如果（盯屏区域与变化条件）" else "如果（触发 + 匹配）",
                    subtitle = if (draft.isScreenWatchCard()) "悬浮划框选区，支持像素/颜色/文本/位置变化检测" else "来源支持多选(或)，条件支持与/或/非及通配符",
                    accent = if (draft.isScreenWatchCard()) c.purple else c.green
                ) {
                    if (draft.isScreenWatchCard()) {
                        val sw = draft.screenWatch ?: ScreenWatchConfig()
                        val regionDesc = if (sw.fullScreen) "当前监控区域：全屏 (0,0 → 1,1)"
                        else "已框选区域：(${"%.2f".format(sw.leftRatio)}, ${"%.2f".format(sw.topRatio)}) → (${"%.2f".format(sw.rightRatio)}, ${"%.2f".format(sw.bottomRatio)})"

                        Button(
                            onClick = {
                                if (!Settings.canDrawOverlays(ctx)) {
                                    Toast.makeText(ctx, "请先开启「悬浮窗」权限以在目标 App 上划框", Toast.LENGTH_LONG).show()
                                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } else {
                                    com.afarmessage.app.service.RegionOverlayController.startGuidedPick(ctx)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = c.purple, contentColor = Color.White),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("🎯 切到目标 App 划框选区域") }

                        Surface(shape = RoundedCornerShape(10.dp), color = c.bg, border = BorderStroke(1.dp, c.purple.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth()) {
                            Text(regionDesc, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.purple, modifier = Modifier.padding(10.dp))
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (draft.targetPackages.isEmpty()) "目标应用：任意前台 App" else "限定目标应用 (${draft.targetPackages.size})", fontSize = 11.sp, color = c.textSecondary)
                            TextButton(onClick = { showAppPickerDialog = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) { Text("+ 选择应用", fontSize = 12.sp, color = c.purple) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("仅目标 App 在前台时监测", fontSize = 12.sp, color = c.textPrimary)
                            Switch(checked = sw.foregroundOnly, onCheckedChange = { on -> mutateDraft { it.copy(screenWatch = sw.copy(foregroundOnly = on)) } })
                        }

                        Text("监测变化维度（变量 {{watch_changes}} / {{watch_text}} / {{watch_diff}}）：", fontSize = 11.sp, color = c.textSecondary)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = sw.watchText, onClick = { mutateDraft { it.copy(screenWatch = sw.copy(watchText = !sw.watchText)) } }, label = { Text("数值/文本", fontSize = 11.sp) })
                            FilterChip(selected = sw.watchPixelDiff, onClick = { mutateDraft { it.copy(screenWatch = sw.copy(watchPixelDiff = !sw.watchPixelDiff)) } }, label = { Text("画面像素差(A11+)", fontSize = 11.sp) })
                            FilterChip(selected = sw.watchColor, onClick = { mutateDraft { it.copy(screenWatch = sw.copy(watchColor = !sw.watchColor)) } }, label = { Text("区域颜色(A11+)", fontSize = 11.sp) })
                            FilterChip(selected = sw.watchPosition, onClick = { mutateDraft { it.copy(screenWatch = sw.copy(watchPosition = !sw.watchPosition)) } }, label = { Text("位置坐标", fontSize = 11.sp) })
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = sw.intervalSeconds.toString(),
                                onValueChange = { v ->
                                    val sec = v.filter { it.isDigit() }.toIntOrNull()?.coerceIn(2, 3600) ?: 5
                                    mutateDraft { it.copy(screenWatch = sw.copy(intervalSeconds = sec)) }
                                },
                                label = { Text("检测间隔(秒)", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = sw.pixelDiffThreshold.toString(),
                                onValueChange = { v ->
                                    val pct = v.toFloatOrNull()?.coerceIn(0.5f, 100f) ?: 5f
                                    mutateDraft { it.copy(screenWatch = sw.copy(pixelDiffThreshold = pct)) }
                                },
                                label = { Text("像素阈值(%)", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        OutlinedTextField(
                            value = sw.matchRegex,
                            onValueChange = { v -> mutateDraft { it.copy(screenWatch = sw.copy(matchRegex = v)) } },
                            label = { Text("提取正则 (选填，留空监控区域内全部文字)", fontSize = 11.sp) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                    // 2A. Multi-source OR selector
                    Text("触发来源（可多选 · 任一触发即生效）", fontSize = 11.sp, color = c.textSecondary, fontWeight = FontWeight.Medium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            SourceType.APP_NOTIFICATION to "App通知",
                            SourceType.APP_FULLTEXT to "长消息全文",
                            SourceType.SMS to "短信",
                            SourceType.CALL to "来电"
                        ).forEach { (st, lbl) ->
                            val selected = st in activeSources
                            FilterChip(
                                selected = selected,
                                onClick = { toggleSource(st) },
                                label = { Text(lbl, fontSize = 12.sp) }
                            )
                        }
                    }

                    // 2B. App package multi-selector (OR) with real icons
                    if (needsAppPicker) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (draft.targetPackages.isEmpty()) "目标应用：全部 App" else "目标应用（任一命中即触发）：",
                                fontSize = 11.sp,
                                color = c.textSecondary
                            )
                            TextButton(
                                onClick = { showAppPickerDialog = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) { Text("+ 选择应用", fontSize = 12.sp, color = c.green) }
                        }
                        if (draft.targetPackages.isNotEmpty()) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                draft.targetPackages.forEach { pkg ->
                                    val appInfo = installedApps.firstOrNull { it.pkg == pkg }
                                    InputChip(
                                        selected = true,
                                        onClick = { mutateDraft { it.copy(targetPackages = it.targetPackages - pkg) } },
                                        avatar = appInfo?.icon?.let { bmp ->
                                            { Image(bmp, contentDescription = appInfo.label, modifier = Modifier.size(18.dp).clip(RoundedCornerShape(4.dp))) }
                                        },
                                        label = { Text("${appInfo?.label ?: pkg} ×", fontSize = 11.sp) }
                                    )
                                }
                            }
                        }
                    }

                    if (needsFullTextCfg) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = draft.fullTextNodeId,
                                onValueChange = { v -> mutateDraft { it.copy(fullTextNodeId = v) } },
                                label = { Text("长文正文控件 ID", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1.2f)
                            )
                            OutlinedTextField(
                                value = draft.preFilterKeyword,
                                onValueChange = { v -> mutateDraft { it.copy(preFilterKeyword = v) } },
                                label = { Text("通知栏初筛词(选填)", fontSize = 11.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        val retMode = draft.safeReturnMode().uppercase()
                        Text("长文读取后动作（默认智能返回原应用或息屏锁屏）", fontSize = 11.sp, color = c.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("SMART" to "智能恢复现场", "HOME" to "返回桌面", "STAY" to "原地不动").forEach { (code, lbl) ->
                                FilterChip(
                                    selected = retMode == code,
                                    onClick = { mutateDraft { it.copy(fullTextReturnMode = code) } },
                                    label = { Text(lbl, fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    // 2B-2. SIM Slot filter when SMS or CALL is selected
                    if (SourceType.SMS in activeSources || SourceType.CALL in activeSources) {
                        val curSim = draft.safeSimFilter().uppercase()
                        Text("SIM 卡槽筛选（短信/电话自动读取卡1/卡2及运营商，变量 {{sim}}）", fontSize = 11.sp, color = c.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("" to "全部卡槽", "SIM1" to "仅卡1", "SIM2" to "仅卡2").forEach { (code, lbl) ->
                                FilterChip(
                                    selected = curSim == code,
                                    onClick = { mutateDraft { it.copy(simFilter = code) } },
                                    label = { Text(lbl, fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    // 2B-3. Call event type filter when CALL is selected
                    if (SourceType.CALL in activeSources) {
                        val curCalls = draft.safeCallEventTypes().toSet()
                        Text("电话类型筛选（可多选，不选表示全部；变量 {{call_type}}）", fontSize = 11.sp, color = c.textSecondary)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CallEventType.entries.forEach { ct ->
                                val isOn = ct in curCalls
                                FilterChip(
                                    selected = isOn,
                                    onClick = {
                                        val next = curCalls.toMutableSet()
                                        if (isOn) next.remove(ct) else next.add(ct)
                                        mutateDraft { it.copy(callEventTypes = next.toList()) }
                                    },
                                    label = { Text(ct.label, fontSize = 11.sp) }
                                )
                            }
                        }
                    }

                    } // end else (non-ScreenWatch sources)

                    HorizontalDivider(color = c.border)

                    // 2C. Condition AND / OR Toggle
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("下方匹配条件逻辑", fontSize = 12.sp, color = c.textPrimary, fontWeight = FontWeight.Medium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val isAll = !draft.safeConditionLogic().equals("ANY", true)
                            FilterChip(
                                selected = isAll,
                                onClick = { mutateDraft { it.copy(conditionLogic = "ALL") } },
                                label = { Text("满足全部 (与)", fontSize = 11.sp) }
                            )
                            FilterChip(
                                selected = !isAll,
                                onClick = { mutateDraft { it.copy(conditionLogic = "ANY") } },
                                label = { Text("满足任一 (或)", fontSize = 11.sp) }
                            )
                        }
                    }

                    // 2D. Free-order Condition Blocks inside Section ②
                    if (condIndices.isEmpty()) {
                        Text("暂无匹配条件（将放行所选来源的全部消息）", fontSize = 11.sp, color = c.textMuted)
                    } else {
                        condIndices.forEachIndexed { localPos, globalIdx ->
                            val node = draft.nodes[globalIdx]
                            SectionNodeBlock(
                                node = node,
                                trace = lastRunResult?.traces?.firstOrNull { it.nodeId == node.id },
                                badgeText = conditionBadgeLabel(node),
                                accentColor = c.green,
                                canMoveUp = localPos > 0,
                                canMoveDown = localPos < condIndices.lastIndex,
                                onMoveUp = {
                                    mutateDraft { f ->
                                        val list = f.nodes.toMutableList()
                                        val item = list.removeAt(globalIdx)
                                        list.add(globalIdx - 1, item)
                                        f.copy(nodes = list)
                                    }
                                },
                                onMoveDown = {
                                    mutateDraft { f ->
                                        val list = f.nodes.toMutableList()
                                        val item = list.removeAt(globalIdx)
                                        list.add(globalIdx + 1, item)
                                        f.copy(nodes = list)
                                    }
                                },
                                onClick = { editNodeIndex = globalIdx },
                                onMore = { longPressIndex = globalIdx }
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            replaceTargetIndex = null
                            addPickerSection = EditorSection.COND
                        },
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, c.green.copy(alpha = 0.45f))
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = c.green, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("添加匹配条件（关键词/与或非/正则/去重）", fontSize = 12.sp, color = c.green)
                    }
                }
            }

            // =========================================================================
            // SECTION ③ 内容加工（段内自由插拔 · 可选） (Strict Position 3)
            // =========================================================================
            item(key = "sec_3_proc") {
                SectionContainer(
                    stepBadge = "③",
                    title = "内容加工（自由积木 · 可选）",
                    subtitle = "截取、插入字段、遇符换行、排版，支持截取后再二次过滤",
                    accent = c.purple
                ) {
                    if (procIndices.isEmpty()) {
                        Text("未添加加工积木（将直接保留原文进入下一步执行）", fontSize = 11.sp, color = c.textMuted)
                    } else {
                        procIndices.forEachIndexed { localPos, globalIdx ->
                            val node = draft.nodes[globalIdx]
                            SectionNodeBlock(
                                node = node,
                                trace = lastRunResult?.traces?.firstOrNull { it.nodeId == node.id },
                                badgeText = if (isCondNodeType(node.type)) "二次匹配" else node.type.category,
                                accentColor = c.purple,
                                canMoveUp = localPos > 0,
                                canMoveDown = localPos < procIndices.lastIndex,
                                onMoveUp = {
                                    mutateDraft { f ->
                                        val list = f.nodes.toMutableList()
                                        val item = list.removeAt(globalIdx)
                                        list.add(globalIdx - 1, item)
                                        f.copy(nodes = list)
                                    }
                                },
                                onMoveDown = {
                                    mutateDraft { f ->
                                        val list = f.nodes.toMutableList()
                                        val item = list.removeAt(globalIdx)
                                        list.add(globalIdx + 1, item)
                                        f.copy(nodes = list)
                                    }
                                },
                                onClick = { editNodeIndex = globalIdx },
                                onMore = { longPressIndex = globalIdx }
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            replaceTargetIndex = null
                            addPickerSection = EditorSection.PROC
                        },
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, c.purple.copy(alpha = 0.45f))
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = c.purple, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("添加加工积木（插入内容/截取/换行/排版/再匹配）", fontSize = 12.sp, color = c.purple)
                    }
                }
            }

            // =========================================================================
            // SECTION ④ 就执行（动作与推送 · 永远在最后） (Strict Position 4)
            // =========================================================================
            item(key = "sec_4_act") {
                SectionContainer(
                    stepBadge = "④",
                    title = "就执行（动作与推送）",
                    subtitle = "可只唤醒电脑、只静默记日志，或唤醒+推送多动作并行",
                    accent = c.amber
                ) {
                    if (actIndices.isEmpty()) {
                        Text("⚠ 尚未添加执行动作，请点击下方添加推送通道 / 局域网唤醒 / 静默记录", fontSize = 11.sp, color = c.amber)
                    } else {
                        actIndices.forEachIndexed { localPos, globalIdx ->
                            val node = draft.nodes[globalIdx]
                            SectionNodeBlock(
                                node = node,
                                trace = lastRunResult?.traces?.firstOrNull { it.nodeId == node.id },
                                badgeText = when (node.type) {
                                    NodeType.OUTPUT_CHANNEL -> "推送"
                                    NodeType.ACTION_DELAY -> "延迟"
                                    NodeType.ACTION_WOL -> "唤醒"
                                    NodeType.ACTION_DISCARD -> "静默"
                                    else -> "动作"
                                },
                                accentColor = c.amber,
                                canMoveUp = localPos > 0,
                                canMoveDown = localPos < actIndices.lastIndex,
                                onMoveUp = {
                                    mutateDraft { f ->
                                        val list = f.nodes.toMutableList()
                                        val item = list.removeAt(globalIdx)
                                        list.add(globalIdx - 1, item)
                                        f.copy(nodes = list)
                                    }
                                },
                                onMoveDown = {
                                    mutateDraft { f ->
                                        val list = f.nodes.toMutableList()
                                        val item = list.removeAt(globalIdx)
                                        list.add(globalIdx + 1, item)
                                        f.copy(nodes = list)
                                    }
                                },
                                onClick = { editNodeIndex = globalIdx },
                                onMore = { longPressIndex = globalIdx }
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            replaceTargetIndex = null
                            addPickerSection = EditorSection.ACT
                        },
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, c.amber.copy(alpha = 0.5f))
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = c.amber, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("添加执行动作（推送渠道 / 局域网唤醒 / 静默丢弃）", fontSize = 12.sp, color = c.amber)
                    }
                }
            }
        }
    }

    // =========================================================================
    // Section-scoped Add / Replace Node Picker Dialog
    // =========================================================================
    addPickerSection?.let { sec ->
        val options: List<Pair<NodeType, String>> = when (sec) {
            EditorSection.COND -> listOf(
                NodeType.FILTER_TAGS to "支持 部分匹配 / 全部匹配 / 反向匹配(非) / 忽略丢弃 及 *通配符*",
                NodeType.FILTER_TIME_WINDOW to "仅在指定时段/星期内匹配，或屏蔽某时段（支持跨午夜）",
                NodeType.FILTER_LOGIC to "A 且 (B 或 C) / A 且 B 且 C 复合条件",
                NodeType.FILTER_REGEX to "标准正则表达式过滤",
                NodeType.FILTER_DEDUP to "按正文或指定字段防重复触发",
                NodeType.STAT_COUNT to "累计达到第 N 次才放行"
            )
            EditorSection.PROC -> listOf(
                NodeType.TEXT_INSERT to "在开头、指定字段中间或末尾插入文字/电量/信号",
                NodeType.TEXT_REGEX_EXTRACT to "用正则截取关键片段存为变量 (如 *6a22*)",
                NodeType.TEXT_SPLIT_JOIN to "遇到指定字符(如、)自动换行，支持末尾追加",
                NodeType.TEXT_FIELD_EXTRACT to "按字段名抽取多行核心信息",
                NodeType.TEXT_REGEX_REPLACE to "正则替换/清洗多余字符",
                NodeType.TEXT_TRUNCATE to "限制最大字数或行数",
                NodeType.FORMAT_TEMPLATE to "自定义推送标题与正文排版模板",
                NodeType.FILTER_TAGS to "后续再匹配：对截取加工后的内容做二次过滤",
                NodeType.JS_PROCESS to "自定义或全局 Rhino JS 脚本加工"
            )
            EditorSection.ACT -> listOf(
                NodeType.OUTPUT_CHANNEL to "发送到 Bark / 邮箱 / 钉钉 / 飞书 / 企微等，可选附带电量与信号",
                NodeType.ACTION_DELAY to "延迟 1～3600 秒后再执行后续动作（如延时补发/延时唤醒）",
                NodeType.ACTION_WOL to "发送局域网魔术包唤醒电脑或飞牛 NAS（可单独执行或搭配推送）",
                NodeType.ACTION_DISCARD to "匹配成功后不推送，仅静默记日志或直接丢弃"
            )
        }
        val titleText = when (sec) {
            EditorSection.COND -> if (replaceTargetIndex == null) "② 添加匹配条件" else "替换为其他匹配条件"
            EditorSection.PROC -> if (replaceTargetIndex == null) "③ 添加内容加工积木" else "替换为其他加工积木"
            EditorSection.ACT -> if (replaceTargetIndex == null) "④ 添加执行动作" else "替换为其他执行动作"
        }

        AlertDialog(
            onDismissRequest = { addPickerSection = null; replaceTargetIndex = null },
            containerColor = c.card,
            title = { Text(titleText, color = c.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    options.forEach { (nt, desc) ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.bg,
                            border = BorderStroke(1.dp, c.border),
                            onClick = {
                                val initParams = when {
                                    nt == NodeType.FILTER_TAGS -> mapOf("matchAction" to "PARTIAL")
                                    nt == NodeType.ACTION_DISCARD -> mapOf("silentLog" to "true")
                                    nt == NodeType.TEXT_INSERT -> mapOf("position" to "after")
                                    else -> emptyMap()
                                }
                                val newNode = FlowNode(
                                    type = nt,
                                    label = if (sec == EditorSection.PROC && nt == NodeType.FILTER_TAGS) "后续再匹配" else nt.label,
                                    params = initParams
                                )
                                val repIdx = replaceTargetIndex
                                val targetIdx: Int
                                if (repIdx != null && repIdx in draft.nodes.indices) {
                                    targetIdx = repIdx
                                    mutateDraft { f ->
                                        val list = f.nodes.toMutableList()
                                        list[repIdx] = newNode
                                        f.copy(nodes = list)
                                    }
                                } else {
                                    targetIdx = when (sec) {
                                        EditorSection.COND -> condEndIdx
                                        EditorSection.PROC -> firstActionIdx
                                        EditorSection.ACT -> draft.nodes.size
                                    }
                                    mutateDraft { f ->
                                        val list = f.nodes.toMutableList()
                                        list.add(targetIdx.coerceIn(0, list.size), newNode)
                                        f.copy(nodes = list)
                                    }
                                }
                                addPickerSection = null
                                replaceTargetIndex = null
                                editNodeIndex = targetIdx
                            }
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Text(
                                    if (sec == EditorSection.PROC && nt == NodeType.FILTER_TAGS) "后续再匹配 (二次过滤)" else nt.label,
                                    fontSize = 14.sp, color = c.textPrimary, fontWeight = FontWeight.Medium
                                )
                                Text(desc, fontSize = 11.sp, color = c.textSecondary)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { addPickerSection = null; replaceTargetIndex = null }) { Text("关闭") } }
        )
    }

    // Searchable Multi-App Picker Dialog with Real App Icons
    if (showAppPickerDialog) {
        var appSearch by remember { mutableStateOf("") }
        var selectedPkgs by remember { mutableStateOf(draft.targetPackages.toMutableSet()) }
        AlertDialog(
            onDismissRequest = { showAppPickerDialog = false },
            containerColor = c.card,
            title = { Text("选择触发应用（多选 · 任一触发）", color = c.textPrimary, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = appSearch,
                        onValueChange = { appSearch = it },
                        label = { Text("搜索应用名称或包名（如 微信 / 企微）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val matches = installedApps.filter {
                        appSearch.isBlank() || it.label.contains(appSearch, true) || it.pkg.contains(appSearch, true)
                    }.take(30)
                    Column(
                        modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        matches.forEach { app ->
                            val chosen = app.pkg in selectedPkgs
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (chosen) c.green.copy(alpha = 0.14f) else c.bg,
                                border = BorderStroke(1.dp, if (chosen) c.green else c.border),
                                onClick = {
                                    val next = selectedPkgs.toMutableSet()
                                    if (chosen) next.remove(app.pkg) else next.add(app.pkg)
                                    selectedPkgs = next
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (app.icon != null) {
                                        Image(app.icon, contentDescription = app.label, modifier = Modifier.size(28.dp).clip(RoundedCornerShape(6.dp)))
                                    }
                                    Column(Modifier.weight(1f)) {
                                        Text(app.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.textPrimary)
                                        Text(app.pkg, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (chosen) Icon(Icons.Default.CheckCircle, contentDescription = null, tint = c.green, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    mutateDraft { it.copy(targetPackages = selectedPkgs.toList()) }
                    showAppPickerDialog = false
                }) { Text("确定 (${selectedPkgs.size})", color = c.green) }
            },
            dismissButton = {
                TextButton(onClick = {
                    mutateDraft { it.copy(targetPackages = emptyList()) }
                    showAppPickerDialog = false
                }) { Text("清空(全部App)") }
            }
        )
    }

    // Long-press / More Menu (Replace / Bypass / Delete)
    longPressIndex?.let { idx ->
        if (idx in draft.nodes.indices) {
            val node = draft.nodes[idx]
            val sec = sectionOfIndex(idx)
            AlertDialog(
                onDismissRequest = { longPressIndex = null },
                containerColor = c.card,
                title = { Text("积木操作 · ${node.label}", color = c.textPrimary, fontSize = 16.sp) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            replaceTargetIndex = idx
                            longPressIndex = null
                            addPickerSection = sec
                        }, modifier = Modifier.fillMaxWidth()) { Text("⇄ 替换为同段其他积木") }
                        OutlinedButton(onClick = {
                            mutateDraft { f ->
                                f.copy(nodes = f.nodes.mapIndexed { i, n -> if (i == idx) n.copy(bypassed = !n.bypassed) else n })
                            }
                            longPressIndex = null
                        }, modifier = Modifier.fillMaxWidth()) { Text(if (node.bypassed) "恢复启用此积木" else "暂时旁路跳过 (Bypass)") }
                        Button(
                            onClick = {
                                mutateDraft { f -> f.copy(nodes = f.nodes.filterIndexed { i, _ -> i != idx }) }
                                longPressIndex = null
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = c.danger),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("删除此积木", color = Color.White) }
                    }
                },
                confirmButton = { TextButton(onClick = { longPressIndex = null }) { Text("取消") } }
            )
        }
    }

    // Node Parameter Editor Dialog
    editNodeIndex?.let { idx ->
        if (idx in draft.nodes.indices) {
            val node = draft.nodes[idx]
            NodeParamEditDialogV2(
                node = node,
                keywords = config.keywords,
                channels = config.channels,
                wolDevices = config.wolDevices,
                globalScripts = config.jsTasks,
                trace = lastRunResult?.traces?.firstOrNull { it.nodeId == node.id },
                onDismiss = { editNodeIndex = null },
                onSave = { updated ->
                    mutateDraft { f -> f.copy(nodes = f.nodes.mapIndexed { i, n -> if (i == idx) updated else n }) }
                    editNodeIndex = null
                }
            )
        }
    }

    // Bidirectional DSL Export / Import Dialog
    if (showDslDialog) {
        var dslText by remember { mutableStateOf(PipelineDsl.export(draft)) }
        var dslErr by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showDslDialog = false },
            containerColor = c.card,
            title = { Text("彼信规范代码行 (导出 / 导入生成模板)", color = c.textPrimary, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = dslText,
                        onValueChange = { dslText = it; dslErr = "" },
                        modifier = Modifier.fillMaxWidth().height(220.dp),
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    )
                    if (dslErr.isNotBlank()) Text(dslErr, fontSize = 12.sp, color = c.danger)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val res = PipelineDsl.import(dslText, existingId = draft.id)
                    if (res.isSuccess) {
                        mutateDraft { res.getOrThrow() }
                        showDslDialog = false
                    } else {
                        dslErr = res.exceptionOrNull()?.message ?: "解析失败"
                    }
                }) { Text("导入并生成积木") }
            },
            dismissButton = { TextButton(onClick = { showDslDialog = false }) { Text("关闭") } }
        )
    }

    // Test-Before-Save Dialog
    if (showTestDialog) {
        var sample by remember {
            mutableStateOf(
                """【服务器告警】CPU 使用率过高
告警机房：示例机房A
告警时间：2026-01-01 08:00:00
alert_id: 1001,
rule_code: demo-a1b2c3d4,
start_time: 2026-01-01 07:55:00,
end_time: 2026-01-01 13:55:00,
持续时长: 6.0 小时"""
            )
        }
        AlertDialog(
            onDismissRequest = { showTestDialog = false },
            containerColor = c.card,
            title = { Text("测试流程（可随时手动试跑）", color = c.textPrimary, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { sample = "" },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp)
                        ) { Text("清空", fontSize = 11.sp, color = c.danger) }
                        OutlinedButton(
                            onClick = {
                                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
                                if (clipText.isNotBlank()) sample = clipText
                                else Toast.makeText(ctx, "剪贴板为空", Toast.LENGTH_SHORT).show()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(32.dp)
                        ) { Text("粘贴剪贴板", fontSize = 11.sp, color = c.green) }
                    }
                    OutlinedTextField(
                        value = sample,
                        onValueChange = { sample = it },
                        label = { Text("样本消息（支持一键清空或粘贴）") },
                        modifier = Modifier.fillMaxWidth().height(150.dp)
                    )
                    lastRunResult?.let { r ->
                        Text(
                            text = if (r.passed) "✓ 全部通过！执行：${r.sentChannels.joinToString(" + ").ifBlank { "完成" }}\n${r.finalTitle}\n${r.finalBody.take(150)}"
                            else "× 未通过：请关闭弹窗查看标红积木",
                            fontSize = 12.sp,
                            color = if (r.passed) c.green else c.danger
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val r = DagExecutor.execute(
                            draft,
                            IncomingMessage(
                                sourceType = draft.sourceType,
                                appName = "测试应用",
                                sender = "测试发信人",
                                title = sample.lines().firstOrNull().orEmpty(),
                                body = sample
                            ),
                            dryRun = true
                        )
                        lastRunResult = r
                        if (r.passed) testPassed = true
                    }
                }) { Text("▶ 运行测试", color = c.green) }
            },
            dismissButton = {
                TextButton(onClick = { showTestDialog = false }) { Text("返回编排") }
            }
        )
    }

    // Unsaved changes guard dialog
    if (showUnsavedExitDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedExitDialog = false },
            containerColor = c.card,
            title = { Text("有未保存的修改", color = c.textPrimary, fontSize = 15.sp) },
            text = { Text("当前规则卡片已修改但尚未保存，确定直接退出吗？", fontSize = 13.sp, color = c.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    showUnsavedExitDialog = false
                    onBack()
                }) { Text("放弃修改退出", color = c.danger) }
            },
            dismissButton = {
                TextButton(onClick = { showUnsavedExitDialog = false }) { Text("继续编辑") }
            }
        )
    }
}

@Composable
private fun Section1CardInfo(
    initialName: String,
    initialRuleOrder: Int,
    todayCount: Int,
    isScreenWatch: Boolean,
    continueOnMatch: Boolean,
    urgentBypassDnd: Boolean,
    onNameChange: (String) -> Unit,
    onOrderChange: (Int) -> Unit,
    onResetCount: () -> Unit,
    onModeSwitch: (Boolean) -> Unit,
    onContinueChange: (Boolean) -> Unit,
    onUrgentChange: (Boolean) -> Unit
) {
    val c = LocalEnteColors.current
    var nameText by remember(initialName.isEmpty()) { mutableStateOf(initialName) }
    var orderText by remember { mutableStateOf(initialRuleOrder.toString()) }

    SectionContainer(
        stepBadge = "①",
        title = "卡片信息",
        subtitle = "类型、名称、规则序号与免打扰策略",
        accent = c.blue
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !isScreenWatch, onClick = { onModeSwitch(false) }, label = { Text("消息转发卡片", fontSize = 11.sp) })
                FilterChip(selected = isScreenWatch, onClick = { onModeSwitch(true) }, label = { Text("盯屏监控卡片", fontSize = 11.sp) })
            }
            OutlinedButton(
                onClick = onResetCount,
                enabled = todayCount > 0,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.height(30.dp)
            ) {
                Text("命中 $todayCount · 清零", fontSize = 11.sp, color = if (todayCount > 0) c.amber else c.textMuted)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = nameText,
                onValueChange = { v ->
                    nameText = v
                    onNameChange(v)
                },
                label = { Text("卡片名称", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1.7f)
            )
            OutlinedTextField(
                value = orderText,
                onValueChange = { v ->
                    val digits = v.filter { it.isDigit() }
                    orderText = digits
                    val num = digits.toIntOrNull()
                    if (num != null && num >= 1) onOrderChange(num)
                },
                label = { Text("序号 #", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(0.75f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("命中后继续向后匹配", fontSize = 13.sp, color = c.textPrimary, fontWeight = FontWeight.Medium)
                Text(
                    if (continueOnMatch) "开启：命中本卡后，继续把消息交给后面序号的卡片"
                    else "关闭(默认)：命中本卡后停止，不再触发后续序号卡片",
                    fontSize = 11.sp, color = c.textSecondary
                )
            }
            Switch(checked = continueOnMatch, onCheckedChange = onContinueChange)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("紧急穿透免打扰", fontSize = 13.sp, color = c.textPrimary, fontWeight = FontWeight.Medium)
                Text("开启后，即使在夜间免打扰时段也立即正常推送", fontSize = 11.sp, color = c.textSecondary)
            }
            Switch(checked = urgentBypassDnd, onCheckedChange = onUrgentChange)
        }
    }
}

@Composable
private fun SectionContainer(
    stepBadge: String,
    title: String,
    subtitle: String,
    accent: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    val c = LocalEnteColors.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = c.card,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier.size(26.dp).clip(CircleShape).background(accent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(stepBadge, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = accent)
                }
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                    Text(subtitle, fontSize = 11.sp, color = c.textSecondary)
                }
            }
            content()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SectionNodeBlock(
    node: FlowNode,
    trace: NodeStepTrace?,
    badgeText: String,
    accentColor: Color,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onClick: () -> Unit,
    onMore: () -> Unit
) {
    val c = LocalEnteColors.current
    val isFail = trace?.status == "DROP" || trace?.status == "ERROR"
    val isPass = trace?.status == "PASS"
    val borderColor = when {
        isFail -> c.danger
        isPass -> c.green
        else -> c.border
    }

    Surface(
        shape = RoundedCornerShape(13.dp),
        color = when {
            node.bypassed -> c.cardDisabled
            isFail -> c.danger.copy(alpha = 0.08f)
            else -> c.bg
        },
        border = BorderStroke(if (isFail) 1.5.dp else 1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (node.bypassed) 0.5f else 1f)
            .combinedClickable(onClick = onClick, onLongClick = onMore)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background((if (isFail) c.danger else accentColor).copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(badgeText, fontSize = 10.sp, color = if (isFail) c.danger else accentColor, fontWeight = FontWeight.Medium)
                    }
                    Text(
                        text = node.label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (canMoveUp) {
                        IconButton(onClick = onMoveUp, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上移", tint = c.textSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                    if (canMoveDown) {
                        IconButton(onClick = onMoveDown, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下移", tint = c.textSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                    IconButton(onClick = onMore, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "更多", tint = c.textSecondary, modifier = Modifier.size(15.dp))
                    }
                }
            }

            val paramSummary = summarizeNodeParams(node)
            if (paramSummary.isNotBlank()) {
                Text(paramSummary, fontSize = 11.sp, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (trace != null && trace.note.isNotBlank()) {
                Text(
                    text = "${if (isFail) "× " else "✓ "}${trace.note}",
                    fontSize = 11.sp,
                    fontWeight = if (isFail) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isFail) c.danger else c.green
                )
            }
        }
    }
}

private fun conditionBadgeLabel(node: FlowNode): String = when (node.type) {
    NodeType.FILTER_TAGS -> when (node.params["matchAction"]?.uppercase()) {
        "EXACT" -> "全部匹配"
        "NOT" -> "反向(非)"
        "IGNORE" -> "忽略丢弃"
        "PARTIAL" -> "部分匹配"
        else -> "关键词"
    }
    NodeType.FILTER_LOGIC -> "复合与或"
    NodeType.FILTER_REGEX -> "正则"
    NodeType.FILTER_DEDUP -> "字段去重"
    NodeType.STAT_COUNT -> "计数"
    else -> node.type.category
}

private fun summarizeNodeParams(node: FlowNode): String = when (node.type) {
    NodeType.FILTER_TAGS -> {
        val expr = node.params["expr"].orEmpty()
        if (expr.isNotBlank()) "${conditionBadgeLabel(node)}: $expr"
        else node.params.entries.filter { it.value.isNotBlank() && it.key != "matchAction" }.joinToString(" | ") { "${it.key}=${it.value.take(28)}" }
    }
    NodeType.TEXT_INSERT -> {
        val pos = when (node.params["position"]) {
            "start" -> "开头"
            "after" -> "在「${node.params["anchor"].orEmpty()}」后"
            else -> "末尾"
        }
        "$pos 插入: ${node.params["content"].orEmpty().take(36)}"
    }
    NodeType.ACTION_DISCARD -> if (node.params["silentLog"] != "false") "匹配后静默记日志，不推送" else "匹配后直接丢弃"
    else -> node.params.entries.filter { it.value.isNotBlank() }.joinToString(" | ") { "${it.key}=${it.value.take(28)}" }
}

@Composable
private fun NodeParamEditDialogV2(
    node: FlowNode,
    keywords: List<KeywordTag>,
    channels: List<ChannelConfig>,
    wolDevices: List<WolDevice>,
    globalScripts: List<JsTask>,
    trace: NodeStepTrace?,
    onDismiss: () -> Unit,
    onSave: (FlowNode) -> Unit
) {
    val c = LocalEnteColors.current
    var label by remember { mutableStateOf(node.label) }
    val p = remember { mutableStateMapOf<String, String>().apply { putAll(node.params) } }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = { Text("配置 · ${node.type.label}", color = c.textPrimary, fontSize = 16.sp) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("积木显示名称") }, singleLine = true)
                when (node.type) {
                    NodeType.FILTER_TAGS -> {
                        val action = (p["matchAction"] ?: if (p["expr"] != null || (p["any"].isNullOrBlank() && p["all"].isNullOrBlank() && p["not"].isNullOrBlank())) "PARTIAL" else "LEGACY").uppercase()
                        Text("选择匹配动作（支持 *6a22* 通配符与 /正则/）：", fontSize = 11.sp, color = c.green)
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                "PARTIAL" to "部分匹配",
                                "EXACT" to "全部匹配",
                                "NOT" to "反向匹配(非)",
                                "IGNORE" to "忽略(直接丢弃)"
                            ).forEach { (code, lbl) ->
                                FilterChip(
                                    selected = action == code,
                                    onClick = { p["matchAction"] = code },
                                    label = { Text(lbl, fontSize = 11.sp) }
                                )
                            }
                        }
                        if (action != "LEGACY") {
                            if (keywords.isNotEmpty()) {
                                Text("点选快捷词库：", fontSize = 11.sp, color = c.textSecondary)
                                val curList = p["expr"].orEmpty().split(",").filter { it.isNotBlank() }.toMutableSet()
                                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    keywords.forEach { kw ->
                                        val isOn = kw.id in curList || kw.name in curList
                                        FilterChip(
                                            selected = isOn,
                                            onClick = {
                                                if (isOn) { curList.remove(kw.id); curList.remove(kw.name) }
                                                else curList.add(kw.name)
                                                p["expr"] = curList.joinToString(",")
                                            },
                                            label = { Text(kw.name, fontSize = 11.sp) }
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = p["expr"].orEmpty(),
                                onValueChange = { p["expr"] = it },
                                label = { Text("匹配词 / *通配符* / /正则/ (逗号分隔)") },
                                singleLine = true
                            )
                        } else {
                            // Legacy compatibility for older cards using any/all/not
                            OutlinedTextField(value = p["any"].orEmpty(), onValueChange = { p["any"] = it }, label = { Text("包含任意词即放行 (OR)") }, singleLine = true)
                            OutlinedTextField(value = p["all"].orEmpty(), onValueChange = { p["all"] = it }, label = { Text("必须全部包含 (AND)") }, singleLine = true)
                            OutlinedTextField(value = p["not"].orEmpty(), onValueChange = { p["not"] = it }, label = { Text("排除词 (NOT)") }, singleLine = true)
                        }
                    }
                    NodeType.FILTER_LOGIC -> {
                        Text("支持 A 且 (B 或 C) 与 A 且 (B 且 C)，支持通配符 *6a22* 或 /正则/：", fontSize = 11.sp, color = c.green)
                        OutlinedTextField(value = p["mustA"].orEmpty(), onValueChange = { p["mustA"] = it }, label = { Text("主条件 A (必须满足)") }, singleLine = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val mode = (p["mode"] ?: "OR").uppercase()
                            FilterChip(selected = mode == "OR", onClick = { p["mode"] = "OR" }, label = { Text("B 或 C (OR)", fontSize = 11.sp) })
                            FilterChip(selected = mode == "AND", onClick = { p["mode"] = "AND" }, label = { Text("B 且 C (AND)", fontSize = 11.sp) })
                        }
                        OutlinedTextField(value = p["condB"].orEmpty(), onValueChange = { p["condB"] = it }, label = { Text("条件 B") }, singleLine = true)
                        OutlinedTextField(value = p["condC"].orEmpty(), onValueChange = { p["condC"] = it }, label = { Text("条件 C") }, singleLine = true)
                    }
                    NodeType.FILTER_REGEX -> {
                        OutlinedTextField(value = p["pattern"].orEmpty(), onValueChange = { p["pattern"] = it }, label = { Text("正则表达式 (如 /demo-\\w+/i)") }, singleLine = true)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("反向匹配 (不命中正则才放行)", fontSize = 12.sp, color = c.textPrimary)
                            Switch(checked = p["invert"] == "true", onCheckedChange = { p["invert"] = it.toString() })
                        }
                    }
                    NodeType.FILTER_TIME_WINDOW -> {
                        val mode = (p["mode"] ?: "ALLOW").uppercase()
                        Text("支持跨午夜时段（如 22:00 至 07:00）：", fontSize = 11.sp, color = c.green)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = mode == "ALLOW", onClick = { p["mode"] = "ALLOW" }, label = { Text("仅时段内放行", fontSize = 11.sp) })
                            FilterChip(selected = mode == "BLOCK", onClick = { p["mode"] = "BLOCK" }, label = { Text("时段内拦截", fontSize = 11.sp) })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = p["start"] ?: "08:00", onValueChange = { p["start"] = it }, label = { Text("开始 (HH:mm)") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(value = p["end"] ?: "22:00", onValueChange = { p["end"] = it }, label = { Text("结束 (HH:mm)") }, singleLine = true, modifier = Modifier.weight(1f))
                        }
                        OutlinedTextField(value = p["days"] ?: "1,2,3,4,5,6,7", onValueChange = { p["days"] = it }, label = { Text("生效星期 (1=周一..7=周日)") }, singleLine = true)
                    }
                    NodeType.FILTER_DEDUP -> {
                        Text("防止短时间内重复推送相同内容：", fontSize = 11.sp, color = c.textSecondary)
                        OutlinedTextField(value = p["dedupField"].orEmpty(), onValueChange = { p["dedupField"] = it }, label = { Text("去重依据字段 (留空=正文，填 title 或 msg_no)") }, singleLine = true)
                        OutlinedTextField(value = p["windowMinutes"] ?: "10", onValueChange = { p["windowMinutes"] = it }, label = { Text("去重时间窗 (分钟)") }, singleLine = true)
                    }
                    NodeType.TEXT_TRUNCATE -> {
                        OutlinedTextField(value = p["maxChars"] ?: "200", onValueChange = { p["maxChars"] = it }, label = { Text("最大字符数 (0不限)") }, singleLine = true)
                        OutlinedTextField(value = p["maxLines"] ?: "0", onValueChange = { p["maxLines"] = it }, label = { Text("最大行数 (0不限)") }, singleLine = true)
                        OutlinedTextField(value = p["suffix"] ?: "...", onValueChange = { p["suffix"] = it }, label = { Text("截断省略后缀") }, singleLine = true)
                    }
                    NodeType.TEXT_SPLIT_JOIN -> {
                        Text("例：填「、」即可在每次遇到「、」时自动换行", fontSize = 11.sp, color = c.green)
                        OutlinedTextField(value = p["split"].orEmpty(), onValueChange = { p["split"] = it }, label = { Text("遇到什么字符就换行 (如 、 或 |)") }, singleLine = true)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text("换行后保留原分隔符", fontSize = 12.sp, color = c.textPrimary)
                            Switch(checked = p["keepSep"] == "true", onCheckedChange = { p["keepSep"] = it.toString() })
                        }
                        OutlinedTextField(value = p["appendText"].orEmpty(), onValueChange = { p["appendText"] = it }, label = { Text("在文本后方追加字段 (支持 {{battery}})") })
                        OutlinedTextField(value = p["exempt"].orEmpty(), onValueChange = { p["exempt"] = it }, label = { Text("豁免词：包含这些词的行不拆分 (逗号分隔)") }, singleLine = true)
                    }
                    NodeType.TEXT_INSERT -> {
                        Text("支持在开头、指定字段中间或末尾插入自定义内容及 {{battery}} / {{signal}}：", fontSize = 11.sp, color = c.green)
                        val pos = p["position"] ?: "after"
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = pos == "start", onClick = { p["position"] = "start" }, label = { Text("文本开头", fontSize = 11.sp) })
                            FilterChip(selected = pos == "after", onClick = { p["position"] = "after" }, label = { Text("字段中间", fontSize = 11.sp) })
                            FilterChip(selected = pos == "end", onClick = { p["position"] = "end" }, label = { Text("末尾小尾巴", fontSize = 11.sp) })
                        }
                        if (pos == "after") {
                            OutlinedTextField(value = p["anchor"].orEmpty(), onValueChange = { p["anchor"] = it }, label = { Text("插入在哪个关键词/字段之后 (如 告警机房：示例机房A)") }, singleLine = true)
                        }
                        OutlinedTextField(value = p["content"].orEmpty(), onValueChange = { p["content"] = it }, label = { Text("要插入的内容 (如  | 电量:{{battery}})") })
                    }
                    NodeType.TEXT_REGEX_REPLACE -> {
                        OutlinedTextField(value = p["pattern"].orEmpty(), onValueChange = { p["pattern"] = it }, label = { Text("正则 (如 /,\\s*$/gm)") }, singleLine = true)
                        OutlinedTextField(value = p["replace"].orEmpty(), onValueChange = { p["replace"] = it }, label = { Text("替换为 (支持 $1)") }, singleLine = true)
                    }
                    NodeType.TEXT_REGEX_EXTRACT -> {
                        OutlinedTextField(value = p["name"] ?: "code", onValueChange = { p["name"] = it }, label = { Text("输出变量名 (下游用 {{name}})") }, singleLine = true)
                        OutlinedTextField(value = p["pattern"].orEmpty(), onValueChange = { p["pattern"] = it }, label = { Text("正则 (如 /【(\\d+)】/)") }, singleLine = true)
                        OutlinedTextField(value = p["group"] ?: "1", onValueChange = { p["group"] = it }, label = { Text("捕获组序号") }, singleLine = true)
                    }
                    NodeType.TEXT_FIELD_EXTRACT -> {
                        OutlinedTextField(value = p["fields"].orEmpty(), onValueChange = { p["fields"] = it }, label = { Text("抽取字段名 (逗号分隔)") })
                    }
                    NodeType.STAT_COUNT -> {
                        OutlinedTextField(value = p["minThreshold"] ?: "1", onValueChange = { p["minThreshold"] = it }, label = { Text("达到第 N 次才放行 (默认1)") }, singleLine = true)
                    }
                    NodeType.FORMAT_TEMPLATE -> {
                        Text("可用变量：{{sender}}(发信人/号码) {{sim}}(SIM卡槽) {{call_type}}(电话类型) {{app}}(应用) {{title}} {{text}} {{battery}} {{signal}}", fontSize = 11.sp, color = c.textSecondary)
                        OutlinedTextField(value = p["title"].orEmpty(), onValueChange = { p["title"] = it }, label = { Text("推送标题模板 (如 {{app}} · {{sender}})") })
                        OutlinedTextField(value = p["body"].orEmpty(), onValueChange = { p["body"] = it }, label = { Text("推送正文模板 (支持 {{text}})") })
                    }
                    NodeType.JS_PROCESS -> {
                        Text("可直接引用「全局脚本库」或编写本节点专属加工脚本：", fontSize = 11.sp, color = c.textSecondary)
                        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(selected = p["globalTaskId"].isNullOrBlank(), onClick = { p["globalTaskId"] = "" }, label = { Text("本节点脚本", fontSize = 11.sp) })
                            globalScripts.forEach { gs ->
                                FilterChip(selected = p["globalTaskId"] == gs.id, onClick = { p["globalTaskId"] = gs.id }, label = { Text("全局: ${gs.name.take(10)}", fontSize = 11.sp) })
                            }
                        }
                        if (p["globalTaskId"].isNullOrBlank()) {
                            OutlinedTextField(value = p["script"].orEmpty(), onValueChange = { p["script"] = it }, label = { Text("JS 加工代码 (inputText -> 返回新文本)") }, modifier = Modifier.height(120.dp))
                        }
                    }
                    NodeType.ACTION_DELAY -> {
                        Text("延迟指定秒数后继续执行后续动作（试跑时自动跳过等待）：", fontSize = 11.sp, color = c.amber)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("5", "15", "30", "60").forEach { s ->
                                FilterChip(selected = p["seconds"] == s, onClick = { p["seconds"] = s }, label = { Text("${s}秒", fontSize = 11.sp) })
                            }
                        }
                        OutlinedTextField(value = p["seconds"] ?: "5", onValueChange = { p["seconds"] = it.filter { ch -> ch.isDigit() } }, label = { Text("自定义延迟秒数 (1-3600)") }, singleLine = true)
                    }
                    NodeType.ACTION_WOL -> {
                        Text("点选已保存的局域网设备，或手动填写 MAC 地址：", fontSize = 11.sp, color = c.green)
                        if (wolDevices.isNotEmpty()) {
                            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                wolDevices.forEach { dev ->
                                    FilterChip(
                                        selected = p["wolDeviceId"] == dev.id || p["mac"].equals(dev.mac, true),
                                        onClick = {
                                            p["wolDeviceId"] = dev.id
                                            p["mac"] = dev.mac
                                            p["broadcastIp"] = dev.broadcastIp
                                            p["port"] = dev.port.toString()
                                            if (label == NodeType.ACTION_WOL.label) label = "唤醒 ${dev.name}"
                                        },
                                        label = { Text(dev.name, fontSize = 11.sp) }
                                    )
                                }
                            }
                        }
                        OutlinedTextField(value = p["mac"].orEmpty(), onValueChange = { p["mac"] = it; p["wolDeviceId"] = "" }, label = { Text("目标设备 MAC") }, singleLine = true)
                        OutlinedTextField(value = p["broadcastIp"] ?: "255.255.255.255", onValueChange = { p["broadcastIp"] = it }, label = { Text("广播地址") }, singleLine = true)
                        OutlinedTextField(value = p["port"] ?: "9", onValueChange = { p["port"] = it }, label = { Text("UDP 端口 (默认 9)") }, singleLine = true)
                    }
                    NodeType.ACTION_DISCARD -> {
                        Text("命中规则后不向任何外部通道推送：", fontSize = 11.sp, color = c.amber)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("静默记入本地日志", fontSize = 13.sp, color = c.textPrimary)
                            Switch(checked = p["silentLog"] != "false", onCheckedChange = { p["silentLog"] = it.toString() })
                        }
                    }
                    NodeType.OUTPUT_CHANNEL -> {
                        Text("勾选推送渠道（可多选并发推送）：", fontSize = 12.sp, color = c.textSecondary)
                        val sel = p["channelIds"].orEmpty().split(",").filter { it.isNotBlank() }.toMutableSet()
                        channels.forEach { ch ->
                            val isOn = ch.id in sel
                            FilterChip(
                                selected = isOn,
                                onClick = {
                                    if (isOn) sel.remove(ch.id) else sel.add(ch.id)
                                    p["channelIds"] = sel.joinToString(",")
                                },
                                label = { Text("${ch.name} (${ch.type.label})", fontSize = 12.sp) }
                            )
                        }
                        HorizontalDivider(color = c.border)
                        Text("附带设备状态参数：", fontSize = 12.sp, color = c.textSecondary)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("附带设备电量 & 充电状态", fontSize = 12.sp, color = c.textPrimary)
                            Switch(checked = p["includeBattery"] == "true", onCheckedChange = { p["includeBattery"] = it.toString() })
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("附带网络类型 & 信号质量", fontSize = 12.sp, color = c.textPrimary)
                            Switch(checked = p["includeSignal"] == "true", onCheckedChange = { p["includeSignal"] = it.toString() })
                        }
                    }
                }
                if (trace != null) {
                    HorizontalDivider(color = c.border)
                    Text("最近试跑输出预览：", fontSize = 11.sp, color = if (trace.status == "PASS") c.green else c.danger)
                    Text(trace.outputPreview.take(200).ifBlank { trace.note }, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(node.copy(label = label.ifBlank { node.type.label }, params = p.toMap())) }) { Text("应用", color = c.green) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
