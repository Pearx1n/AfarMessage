package com.afarmessage.app.model

import java.util.UUID

enum class ThemeMode { DARK, LIGHT, SYSTEM }

enum class CardLayoutMode(val label: String) {
    WIDE("宽卡片"),
    MEDIUM("中卡片"),
    COMPACT("窄列表"),
    GRID("双列")
}

enum class SourceType(val label: String) {
    APP_NOTIFICATION("App 通知"),
    APP_FULLTEXT("长消息全文抓取"),
    SMS("短信"),
    CALL("来电"),
    SCREEN_WATCH("盯屏监控"),
    SCHEDULE("定时触发")
}

enum class CallEventType(val label: String) {
    INCOMING_RING("来电响铃"),
    MISSED("未接来电"),
    ANSWERED("已接来电"),
    OUTGOING("去电/呼出"),
    ENDED("通话结束")
}

enum class NodeType(val label: String, val category: String, val dslName: String) {
    FILTER_TAGS("关键词筛选", "筛选", "filter.tags"),
    FILTER_LOGIC("同时满足 / 任一满足", "筛选", "filter.logic"),
    FILTER_REGEX("正则规则筛选", "筛选", "filter.regex"),
    FILTER_IP_CIDR("IP 与网段筛选", "筛选", "filter.ip_cidr"),
    FILTER_TIME_WINDOW("按时间段生效", "筛选", "filter.time"),
    FILTER_DEDUP("信息去重", "筛选", "filter.dedup"),
    FILTER_USER_IDLE("人工空闲保护", "筛选", "filter.user_idle"),
    FILTER_FOREGROUND_APP("前台应用判断", "筛选", "filter.foreground_app"),
    AGGREGATE_CORRELATE("多条消息合并比对", "比对", "agg.correlate"),
    TEXT_TRUNCATE("字数精简截断", "加工", "text.truncate"),
    TEXT_SPLIT_JOIN("遇符换行与追加", "加工", "text.split_join"),
    TEXT_INSERT("插入自定义文字", "加工", "text.insert"),
    TEXT_REGEX_REPLACE("替换或清洗文字", "加工", "text.regex_replace"),
    TEXT_REGEX_EXTRACT("提取关键内容", "加工", "text.regex_extract"),
    TEXT_FIELD_EXTRACT("按字段抽取行", "加工", "text.extract"),
    STAT_COUNT("累计次数触发", "统计", "stat.count"),
    FORMAT_TEMPLATE("自定义推送排版", "排版", "format.template"),
    JS_PROCESS("自动执行脚本", "脚本", "js.run"),
    ACTION_DELAY("延迟后再执行", "动作", "action.delay"),
    ACTION_LAUNCH_APP("启动 / 切换应用", "动作", "action.launch_app"),
    ACTION_GO_HOME("返回桌面", "动作", "action.go_home"),
    ACTION_WOL("局域网唤醒 (WoL)", "动作", "action.wol"),
    ACTION_DISCARD("仅记日志不推送", "动作", "action.discard"),
    OUTPUT_CHANNEL("发送通知", "输出", "out.send")
}

enum class ChannelType(val label: String) {
    BARK("Bark 推送"),
    SMTP("SMTP 邮箱"),
    DINGTALK("钉钉 Webhook"),
    FEISHU("飞书 Webhook"),
    WECOM_BOT("企微机器人"),
    TELEGRAM("Telegram Bot"),
    PUSHPLUS("PushPlus"),
    SERVERCHAN("Server酱"),
    NTFY("ntfy"),
    GOTIFY("Gotify"),
    WEBHOOK("自定义 HTTP")
}

data class ProxyConfig(
    val enabled: Boolean = false,
    val type: String = "HTTP", // HTTP or SOCKS5
    val host: String = "",
    val port: Int = 7890,
    val username: String = "",
    val password: String = ""
)

data class KeywordTag(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val value: String,
    val group: String = "默认"
)

data class FlowNode(
    val id: String = UUID.randomUUID().toString().take(8),
    val type: NodeType,
    val label: String = type.label,
    val bypassed: Boolean = false,
    val params: Map<String, String> = emptyMap()
)

data class ScreenWatchConfig(
    val fullScreen: Boolean = true,
    val leftRatio: Float = 0f,
    val topRatio: Float = 0f,
    val rightRatio: Float = 1f,
    val bottomRatio: Float = 1f,
    val watchText: Boolean = true,
    val watchColor: Boolean = false,
    val watchPosition: Boolean = false,
    val watchPixelDiff: Boolean = true,
    val pixelDiffThreshold: Float = 5.0f,
    val matchRegex: String = "",
    val intervalSeconds: Int = 5,
    val foregroundOnly: Boolean = false
)

data class DndWindow(
    val id: String = UUID.randomUUID().toString().take(8),
    val startTime: String = "23:00",
    val endTime: String = "07:00",
    val days: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7),
    val mode: String = "SILENT" // QUEUE, SILENT, LOG_ONLY
)

data class FlowPipeline(
    val id: String = UUID.randomUUID().toString().take(8),
    val ruleOrder: Int = 10,
    val continueOnMatch: Boolean = false,
    val whisperSignatureApplied: Boolean = false,
    val verifiedOnce: Boolean = false,
    val urgentBypassDnd: Boolean = false,
    val name: String,
    val groupName: String? = "",
    val freePipeline: Boolean = false,
    val scheduleIntervalSeconds: Int? = 60,
    val enabled: Boolean = true,
    val locked: Boolean = false,
    val sourceType: SourceType = SourceType.APP_NOTIFICATION,
    val extraSourceTypes: List<SourceType>? = emptyList(),
    val conditionLogic: String? = "ALL",
    val simFilter: String? = "",
    val callEventTypes: List<CallEventType>? = emptyList(),
    val screenWatch: ScreenWatchConfig? = null,
    val targetPackages: List<String> = emptyList(),
    val fullTextNodeId: String = "com.tencent.wework:id/iud",
    val fullTextReturnMode: String? = "SMART",
    val fullTextMaxRecent: Int? = 3,
    val preFilterKeyword: String = "",
    val nodes: List<FlowNode> = emptyList(),
    val todayCount: Int = 0,
    val lastCountDate: String? = "",
    val lastTriggeredAt: Long = 0L
) {
    fun allSourceTypes(): Set<SourceType> =
        ((extraSourceTypes ?: emptyList()) + (sourceType ?: SourceType.APP_NOTIFICATION)).toSet()
    fun safeConditionLogic(): String = conditionLogic?.ifBlank { "ALL" } ?: "ALL"
    fun safeSimFilter(): String = simFilter.orEmpty()
    fun safeCallEventTypes(): List<CallEventType> = callEventTypes ?: emptyList()
    fun safeReturnMode(): String = fullTextReturnMode?.ifBlank { "SMART" } ?: "SMART"
    fun safeFullTextMaxRecent(): Int = (fullTextMaxRecent ?: 3).coerceIn(1, 15)
    fun safeGroupName(): String = groupName.orEmpty().trim()
    fun safeScheduleIntervalSeconds(): Int = (scheduleIntervalSeconds ?: 60).coerceIn(5, 86400)
    fun isScreenWatchCard(): Boolean = sourceType == SourceType.SCREEN_WATCH
    fun isScheduleCard(): Boolean = SourceType.SCHEDULE in allSourceTypes()
}

data class ChannelConfig(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val type: ChannelType,
    val enabled: Boolean = true,
    val locked: Boolean = false,
    val proxyMode: String? = "GLOBAL", // GLOBAL, DIRECT, CUSTOM
    val customProxy: ProxyConfig? = null,
    val settings: Map<String, String> = emptyMap()
) {
    fun safeProxyMode(): String = proxyMode?.ifBlank { "GLOBAL" } ?: "GLOBAL"
}

data class JsTask(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val groupName: String? = "",
    val freePipeline: Boolean = false,
    val scheduleIntervalSeconds: Int? = 60,
    val enabled: Boolean = true,
    val locked: Boolean = false,
    val hour: Int = 8,
    val minute: Int = 0,
    val jitterMinutes: Int = 5,
    val script: String = "",
    val notifyChannelId: String = "",
    val lastRunAt: Long = 0L,
    val lastStatus: String = "待执行"
)

data class LogEntry(
    val id: String = UUID.randomUUID().toString().take(8),
    val timestamp: Long = System.currentTimeMillis(),
    val category: String, // FLOW, SCRIPT, WATCHDOG, SYSTEM
    val title: String,
    val detail: String,
    val success: Boolean = true,
    val rawMessage: String = "",
    val errorCode: String = "",
    val traceJson: String = ""
)

data class TargetAppKeepAliveConfig(
    val enabled: Boolean = false,
    val targetPackages: List<String> = listOf("com.tencent.wework"),
    val checkIntervalSeconds: Int = 45,
    val forceBackgroundIfForeground: Boolean = true,
    val recoverOnFreezeOrCrash: Boolean = true,
    val userIdleGraceSeconds: Int = 20
)

data class WatchdogConfig(
    val lowBatteryEnabled: Boolean = true,
    val lowBatteryThreshold: Int = 20,
    val serviceDisconnectAlert: Boolean = true,
    val permissionRevokeAlert: Boolean = true,
    val alertChannelId: String = "",
    val heartbeatEnabled: Boolean = false,
    val heartbeatUrl: String = "",
    val heartbeatIntervalMinutes: Int = 20,
    val githubRepo: String = "Pearx1n/AfarMessage",
    val githubMirrorPrefix: String = "",
    val targetKeepAlive: TargetAppKeepAliveConfig? = null
) {
    fun safeTargetKeepAlive(): TargetAppKeepAliveConfig = targetKeepAlive ?: TargetAppKeepAliveConfig()
}

data class CardExportEnvelope(
    val format: String = "afarmessage-card-v1",
    val flow: FlowPipeline? = null,
    val jsTask: JsTask? = null
)

data class WolDevice(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val mac: String,
    val broadcastIp: String = "255.255.255.255",
    val hostIp: String = "",
    val port: Int = 9
)

data class ScreenWatchRule(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val enabled: Boolean = false,
    val targetPackage: String = "",
    val fullScreen: Boolean = true,
    val leftRatio: Float = 0f,
    val topRatio: Float = 0f,
    val rightRatio: Float = 1f,
    val bottomRatio: Float = 1f,
    val watchText: Boolean = true,
    val watchColor: Boolean = false,
    val watchPosition: Boolean = false,
    val watchPixelDiff: Boolean = true,
    val pixelDiffThreshold: Float = 5.0f,
    val matchRegex: String = "",
    val intervalSeconds: Int = 5,
    val channelId: String = "",
    val lastValue: String = "",
    val lastColorHex: String = "",
    val lastPosition: String = "",
    val lastDiffPercent: Float = 0f
)

data class ReportConfig(
    val dailyEnabled: Boolean = false,
    val weeklyEnabled: Boolean = false,
    val monthlyEnabled: Boolean = false,
    val deliveryMode: String = "BOTH", // LOCAL, REMOTE, BOTH
    val channelId: String = "",
    val showUptime: Boolean = true,
    val showRam: Boolean = true,
    val showCpu: Boolean = true,
    val showPressure: Boolean = true
)

data class AppConfig(
    val version: Int = 4,
    val hasCompletedOnboarding: Boolean = false,
    val autoStartConfirmed: Boolean = false,
    val performanceMode: Boolean = false,
    val hideFromRecents: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val appLanguage: String? = "SYSTEM", // SYSTEM, ZH, EN
    val globalProxy: ProxyConfig? = ProxyConfig(),
    val cardLayoutMode: CardLayoutMode = CardLayoutMode.WIDE,
    val lanWebEnabled: Boolean = false,
    val lanWebPort: Int = 8899,
    val lanApiToken: String? = "",
    val keywords: List<KeywordTag> = emptyList(),
    val channels: List<ChannelConfig> = emptyList(),
    val flows: List<FlowPipeline> = emptyList(),
    val jsTasks: List<JsTask> = emptyList(),
    val wolDevices: List<WolDevice> = emptyList(),
    val screenWatches: List<ScreenWatchRule> = emptyList(),
    val dndEnabled: Boolean = false,
    val dndWindows: List<DndWindow>? = emptyList(),
    val lastReportDates: Map<String, String>? = emptyMap(),
    val channelSendCounts: Map<String, Int> = emptyMap(),
    val reportConfig: ReportConfig = ReportConfig(),
    val trashFlows: List<FlowPipeline> = emptyList(),
    val trashChannels: List<ChannelConfig> = emptyList(),
    val trashScripts: List<JsTask> = emptyList(),
    val trashLogs: List<LogEntry> = emptyList(),
    val watchdog: WatchdogConfig = WatchdogConfig()
)

data class NodeStepTrace(
    val nodeId: String,
    val nodeLabel: String,
    val nodeType: NodeType,
    val status: String, // PASS, DROP, BYPASS, ERROR
    val inputPreview: String,
    val outputPreview: String,
    val note: String = ""
)

data class PipelineRunResult(
    val flowId: String,
    val passed: Boolean,
    val held: Boolean = false,
    val finalTitle: String,
    val finalBody: String,
    val traces: List<NodeStepTrace>,
    val sentChannels: List<String> = emptyList()
)

data class IncomingMessage(
    val id: String = UUID.randomUUID().toString().take(10),
    val sourceType: SourceType,
    val packageName: String = "",
    val appName: String = "",
    val sender: String = "",
    val title: String = "",
    val body: String = "",
    val simSlot: String = "",
    val simSlotIndex: Int = -1, // 0 = 卡1, 1 = 卡2, -1 = 未知
    val callEventType: CallEventType? = null,
    val extraVars: Map<String, String> = emptyMap(),
    val timestamp: Long = System.currentTimeMillis()
)
