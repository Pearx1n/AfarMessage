package com.afarmessage.app.data

import android.content.Context
import com.afarmessage.app.model.*
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

object ConfigRepository {
    private const val CONFIG_FILE = "afarmessage_config_v13.json"
    private const val LOGS_FILE = "afarmessage_logs.json"

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private lateinit var appContext: Context
    private lateinit var db: AfarDatabase
    private val dayFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())

    private val _config = MutableStateFlow(defaultConfig())
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val _cardPulseEvents = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val cardPulseEvents = _cardPulseEvents.asSharedFlow()

    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        com.afarmessage.app.service.AppLogger.init(appContext)
        db = AfarDatabase(appContext)
        val cfgFile = File(appContext.filesDir, CONFIG_FILE)
        if (cfgFile.exists()) {
            runCatching {
                val loaded = gson.fromJson(cfgFile.readText(), AppConfig::class.java)
                if (loaded != null) _config.value = sanitizeConfig(loaded)
            }.onFailure {
                com.afarmessage.app.service.AppLogger.error("ConfigRepo", ErrorCodes.E8001_CONFIG_IO_FAIL, "Load config failed", it)
            }
        } else {
            saveConfig(_config.value)
        }

        // One-time migration from legacy JSON logs file into SQLite
        val logFile = File(appContext.filesDir, LOGS_FILE)
        if (logFile.exists()) {
            runCatching {
                val arr = gson.fromJson(logFile.readText(), Array<LogEntry>::class.java)
                arr?.reversed()?.forEach { db.insertLog(it) }
                logFile.delete()
            }
        }
        _logs.value = db.queryLogs(limit = 300)
    }

    @Synchronized
    fun updateConfig(transform: (AppConfig) -> AppConfig) {
        val updated = sanitizeConfig(transform(_config.value))
        _config.value = updated
        saveConfig(updated)
    }

    /** Defensive normalization & automatic migration of legacy screenWatches into unified SCREEN_WATCH cards. */
    private fun sanitizeConfig(cfg: AppConfig): AppConfig {
        val baseFlows = (cfg.flows ?: emptyList()).map { f ->
            f.copy(
                extraSourceTypes = f.extraSourceTypes ?: emptyList(),
                conditionLogic = f.conditionLogic?.ifBlank { "ALL" } ?: "ALL",
                simFilter = f.simFilter.orEmpty(),
                callEventTypes = f.callEventTypes ?: emptyList(),
                targetPackages = f.targetPackages ?: emptyList(),
                nodes = f.nodes ?: emptyList()
            )
        }.toMutableList()

        // One-time migration: convert legacy ScreenWatchRule entries into standard 4-section SCREEN_WATCH cards!
        val legacyWatches = cfg.screenWatches ?: emptyList()
        if (legacyWatches.isNotEmpty()) {
            var nextOrd = ((baseFlows.maxOfOrNull { it.ruleOrder } ?: 0) / 10 + 1) * 10
            for (rule in legacyWatches) {
                if (baseFlows.any { it.id == "sw_${rule.id}" }) continue
                val nodes = mutableListOf<FlowNode>()
                nodes.add(
                    FlowNode(
                        type = NodeType.FORMAT_TEMPLATE,
                        label = "盯屏变化模板",
                        params = mapOf("title" to "盯屏变化 · ${rule.name}", "body" to "{{watch_changes}}")
                    )
                )
                if (rule.channelId.isNotBlank()) {
                    nodes.add(
                        FlowNode(
                            type = NodeType.OUTPUT_CHANNEL,
                            label = "推送",
                            params = mapOf("channelIds" to rule.channelId)
                        )
                    )
                }
                baseFlows.add(
                    FlowPipeline(
                        id = "sw_${rule.id}",
                        ruleOrder = nextOrd,
                        name = rule.name,
                        enabled = rule.enabled,
                        verifiedOnce = true,
                        whisperSignatureApplied = true,
                        sourceType = SourceType.SCREEN_WATCH,
                        targetPackages = if (rule.targetPackage.isNotBlank()) listOf(rule.targetPackage) else emptyList(),
                        screenWatch = ScreenWatchConfig(
                            fullScreen = rule.fullScreen,
                            leftRatio = rule.leftRatio,
                            topRatio = rule.topRatio,
                            rightRatio = rule.rightRatio,
                            bottomRatio = rule.bottomRatio,
                            watchText = rule.watchText,
                            watchColor = rule.watchColor,
                            watchPosition = rule.watchPosition,
                            watchPixelDiff = rule.watchPixelDiff,
                            pixelDiffThreshold = rule.pixelDiffThreshold,
                            matchRegex = rule.matchRegex,
                            intervalSeconds = rule.intervalSeconds.coerceAtLeast(2),
                            foregroundOnly = rule.targetPackage.isNotBlank()
                        ),
                        nodes = nodes
                    )
                )
                nextOrd += 10
            }
        }

        val token = cfg.lanApiToken?.takeIf { it.isNotBlank() }
            ?: UUID.randomUUID().toString().replace("-", "").take(8).uppercase()

        return cfg.copy(
            lanApiToken = token,
            flows = baseFlows,
            screenWatches = emptyList(),
            dndWindows = cfg.dndWindows ?: emptyList(),
            lastReportDates = cfg.lastReportDates ?: emptyMap(),
            channels = cfg.channels ?: emptyList(),
            keywords = cfg.keywords ?: emptyList(),
            jsTasks = cfg.jsTasks ?: emptyList(),
            wolDevices = cfg.wolDevices ?: emptyList(),
            trashFlows = cfg.trashFlows ?: emptyList(),
            trashChannels = cfg.trashChannels ?: emptyList(),
            trashScripts = cfg.trashScripts ?: emptyList(),
            trashLogs = cfg.trashLogs ?: emptyList(),
            watchdog = cfg.watchdog.copy(
                githubRepo = com.afarmessage.app.service.GithubUpdater.OFFICIAL_REPO,
                targetKeepAlive = cfg.watchdog.targetKeepAlive ?: TargetAppKeepAliveConfig()
            )
        )
    }

    private fun saveConfig(cfg: AppConfig) {
        if (!::appContext.isInitialized) return
        runCatching {
            File(appContext.filesDir, CONFIG_FILE).writeText(gson.toJson(cfg))
        }
    }

    @Synchronized
    fun addLog(entry: LogEntry) {
        if (::db.isInitialized) {
            db.insertLog(entry)
            _logs.value = db.queryLogs(limit = 300)
        } else {
            _logs.value = (listOf(entry) + _logs.value).take(300)
        }
        if (!entry.success) {
            com.afarmessage.app.service.AppLogger.warn("AppLog", entry.errorCode, "${entry.title} | ${entry.detail.take(160)}")
        } else {
            com.afarmessage.app.service.AppLogger.info("AppLog", "${entry.title} | ${entry.detail.take(120)}")
        }
    }

    fun enqueueRetry(channelId: String, channelName: String, title: String, body: String, errorMsg: String) {
        if (!::db.isInitialized) return
        db.enqueueRetry(
            RetryTaskRecord(
                channelId = channelId,
                channelName = channelName,
                title = title,
                body = body,
                attempts = 0,
                nextRetryAt = System.currentTimeMillis() + AfarDatabase.BACKOFF_MS[0],
                lastError = errorMsg
            )
        )
        com.afarmessage.app.service.AppLogger.warn("RetryQueue", ErrorCodes.E5001_CHANNEL_NETWORK, "Queued retry for $channelName: $errorMsg")
    }

    suspend fun processDueRetries(forceAll: Boolean = false) {
        if (!::db.isInitialized) return
        val due = db.queryDueRetries(includeAll = forceAll)
        if (due.isEmpty()) return
        val channels = _config.value.channels
        for (task in due) {
            val ch = channels.firstOrNull { it.id == task.channelId && it.enabled }
            if (ch == null) {
                db.removeRetry(task.id)
                continue
            }
            val res = com.afarmessage.app.engine.ChannelSender.send(ch, task.title, task.body, allowEnqueueRetry = false)
            if (res.isSuccess) {
                db.removeRetry(task.id)
                addLog(LogEntry(category = "SYSTEM", title = "离线补发成功 → ${ch.name}", detail = task.title, success = true))
            } else {
                val nextAttempts = task.attempts + 1
                val err = res.exceptionOrNull()?.message ?: "重试失败"
                if (nextAttempts >= AfarDatabase.MAX_RETRY_ATTEMPTS) {
                    db.removeRetry(task.id)
                    addLog(
                        LogEntry(
                            category = "SYSTEM",
                            title = "离线补发已放弃 → ${ch.name}",
                            detail = "已重试 ${AfarDatabase.MAX_RETRY_ATTEMPTS} 次仍失败：$err",
                            success = false,
                            errorCode = ErrorCodes.E5005_RETRY_EXHAUSTED
                        )
                    )
                } else {
                    val delayMs = AfarDatabase.BACKOFF_MS[nextAttempts.coerceAtMost(AfarDatabase.BACKOFF_MS.lastIndex)]
                    db.updateRetryAttempt(task.id, nextAttempts, System.currentTimeMillis() + delayMs, err)
                }
            }
        }
    }

    fun nextRuleOrder(): Int {
        val maxOrder = _config.value.flows.maxOfOrNull { it.ruleOrder } ?: 0
        return ((maxOrder / 10) + 1) * 10
    }

    /** Returns list of flow names currently referencing this channel (prevents deleting in-use channels!) */
    fun getFlowsUsingChannel(channel: ChannelConfig): List<String> {
        return _config.value.flows.filter { f ->
            f.nodes.any { n ->
                if (n.type != NodeType.OUTPUT_CHANNEL) return@any false
                val allRefs = buildList {
                    addAll(n.params["channelIds"].orEmpty().split(","))
                    add(n.params["primaryChannelId"].orEmpty())
                    addAll(n.params["standbyChannelIds"].orEmpty().split(","))
                }.map { it.trim() }.filter { it.isNotEmpty() }
                allRefs.any { it == channel.id || it == channel.name }
            }
        }.map { "#${it.ruleOrder} ${it.name}" }
    }

    // Soft-delete into Recycle Bin
    fun trashFlow(flow: FlowPipeline) {
        updateConfig { cfg ->
            cfg.copy(
                flows = cfg.flows.filterNot { it.id == flow.id },
                trashFlows = listOf(flow) + cfg.trashFlows.filterNot { it.id == flow.id }
            )
        }
    }

    fun trashChannel(channel: ChannelConfig) {
        updateConfig { cfg ->
            cfg.copy(
                channels = cfg.channels.filterNot { it.id == channel.id },
                trashChannels = listOf(channel) + cfg.trashChannels.filterNot { it.id == channel.id }
            )
        }
    }

    fun trashScript(task: JsTask) {
        updateConfig { cfg ->
            cfg.copy(
                jsTasks = cfg.jsTasks.filterNot { it.id == task.id },
                trashScripts = listOf(task) + cfg.trashScripts.filterNot { it.id == task.id }
            )
        }
    }

    fun trashLogsByIds(ids: Set<String>) {
        if (ids.isEmpty()) return
        val toTrash = _logs.value.filter { it.id in ids }
        if (::db.isInitialized) {
            db.deleteLogsByIds(ids)
            _logs.value = db.queryLogs(limit = 300)
        } else {
            _logs.value = _logs.value.filterNot { it.id in ids }
        }
        updateConfig { cfg -> cfg.copy(trashLogs = (toTrash + cfg.trashLogs).take(100)) }
    }

    fun restoreTrashedFlow(flow: FlowPipeline) {
        updateConfig { cfg ->
            cfg.copy(
                trashFlows = cfg.trashFlows.filterNot { it.id == flow.id },
                flows = (cfg.flows + flow).sortedBy { it.ruleOrder }
            )
        }
    }

    fun restoreTrashedChannel(ch: ChannelConfig) {
        updateConfig { cfg ->
            cfg.copy(
                trashChannels = cfg.trashChannels.filterNot { it.id == ch.id },
                channels = cfg.channels + ch
            )
        }
    }

    fun restoreTrashedScript(task: JsTask) {
        updateConfig { cfg ->
            cfg.copy(
                trashScripts = cfg.trashScripts.filterNot { it.id == task.id },
                jsTasks = cfg.jsTasks + task
            )
        }
    }

    fun restoreTrashedLog(log: LogEntry) {
        updateConfig { cfg -> cfg.copy(trashLogs = cfg.trashLogs.filterNot { it.id == log.id }) }
        addLog(log)
    }

    fun deletePermanently(kind: String, id: String) {
        updateConfig { cfg ->
            when (kind) {
                "flow" -> cfg.copy(trashFlows = cfg.trashFlows.filterNot { it.id == id })
                "channel" -> cfg.copy(trashChannels = cfg.trashChannels.filterNot { it.id == id })
                "script" -> cfg.copy(trashScripts = cfg.trashScripts.filterNot { it.id == id })
                "log" -> cfg.copy(trashLogs = cfg.trashLogs.filterNot { it.id == id })
                else -> cfg
            }
        }
    }

    fun emptyTrash() {
        updateConfig { it.copy(trashFlows = emptyList(), trashChannels = emptyList(), trashScripts = emptyList(), trashLogs = emptyList()) }
    }

    fun clearLogs() {
        if (::db.isInitialized) db.clearAllLogs()
        _logs.value = emptyList()
    }

    fun emitCardPulse(cardId: String) {
        _cardPulseEvents.tryEmit(cardId)
    }

    fun incrementFlowCount(flowId: String) {
        val today = synchronized(dayFmt) { dayFmt.format(java.util.Date()) }
        updateConfig { cfg ->
            cfg.copy(
                flows = cfg.flows.map { f ->
                    if (f.id == flowId) {
                        val nextCount = if (f.lastCountDate == today) f.todayCount + 1 else 1
                        f.copy(todayCount = nextCount, lastCountDate = today, lastTriggeredAt = System.currentTimeMillis())
                    } else f
                }
            )
        }
        emitCardPulse(flowId)
    }

    fun resetFlowCount(flowId: String) {
        updateConfig { cfg ->
            cfg.copy(flows = cfg.flows.map { f -> if (f.id == flowId) f.copy(todayCount = 0) else f })
        }
    }

    // Global config export (.afarm)
    fun exportJson(maskSecrets: Boolean = false): String {
        val cfg = if (!maskSecrets) _config.value else {
            _config.value.copy(
                channels = _config.value.channels.map { ch ->
                    ch.copy(settings = ch.settings.mapValues { (k, v) ->
                        if (k.contains("pwd", true) || k.contains("secret", true) || k.contains("token", true) || k.contains("key", true)) "***MASKED***" else v
                    })
                }
            )
        }
        return gson.toJson(cfg)
    }

    fun importJson(json: String): Result<AppConfig> = runCatching {
        val parsed = gson.fromJson(json, AppConfig::class.java)
            ?: throw IllegalArgumentException("配置文件为空或格式不正确")
        val clean = sanitizeConfig(parsed)
        _config.value = clean
        saveConfig(clean)
        if (::appContext.isInitialized) {
            com.afarmessage.app.service.TaskScheduler.rescheduleAll(appContext)
        }
        clean
    }

    // Single card export / import (.afarc)
    fun exportCard(flow: FlowPipeline? = null, jsTask: JsTask? = null): String =
        gson.toJson(CardExportEnvelope(flow = flow, jsTask = jsTask))

    fun importCard(json: String): Result<String> = runCatching {
        val env = gson.fromJson(json, CardExportEnvelope::class.java)
            ?: throw IllegalArgumentException("卡片文件 (.afarc) 格式不正确")
        when {
            env.flow != null -> {
                val copy = env.flow.copy(id = UUID.randomUUID().toString().take(8), locked = false)
                updateConfig { it.copy(flows = it.flows + copy) }
                "已导入任务卡片：${copy.name}"
            }
            env.jsTask != null -> {
                val copy = env.jsTask.copy(id = UUID.randomUUID().toString().take(8), locked = false)
                updateConfig { it.copy(jsTasks = it.jsTasks + copy) }
                "已导入脚本卡片：${copy.name}"
            }
            else -> throw IllegalArgumentException("卡片文件中未包含有效任务或脚本")
        }
    }

    /**
     * Clean first-launch defaults for public builds.
     * Contains NO personal keys, accounts or real data. Every example card and channel ships DISABLED;
     * users fill in their own Bark key / mailbox / webhook and enable what they need.
     */
    private fun defaultConfig(): AppConfig {
        val kwCode = KeywordTag(id = "kw_code", name = "验证码", value = "验证码", group = "短信")
        val kwAd = KeywordTag(id = "kw_ad", name = "营销广告", value = "退订", group = "屏蔽词")
        val kwAlert = KeywordTag(id = "kw_alert", name = "告警", value = "告警", group = "通用")

        val chBark = ChannelConfig(
            id = "ch_bark",
            name = "Bark 推送（示例）",
            type = ChannelType.BARK,
            enabled = false,
            settings = mapOf(
                "url" to "",
                "group" to "彼信",
                "level" to "active"
            )
        )
        val chSmtp = ChannelConfig(
            id = "ch_mail",
            name = "邮箱推送（示例）",
            type = ChannelType.SMTP,
            enabled = false,
            settings = mapOf(
                "host" to "",
                "port" to "465",
                "ssl" to "true",
                "username" to "",
                "password" to "",
                "to" to "",
                "subject" to "彼信通知 - {{line1}}"
            )
        )

        val smsCodeFlow = FlowPipeline(
            id = "flow_sms_code",
            ruleOrder = 10,
            continueOnMatch = false,
            name = "示例 · 短信验证码转发",
            enabled = false,
            sourceType = SourceType.SMS,
            nodes = listOf(
                FlowNode(id = "sc_1", type = NodeType.FILTER_TAGS, label = "包含验证码", params = mapOf("matchAction" to "PARTIAL", "expr" to "验证码")),
                FlowNode(id = "sc_2", type = NodeType.FILTER_DEDUP, label = "字段去重", params = mapOf("windowMinutes" to "3")),
                FlowNode(id = "sc_3", type = NodeType.FORMAT_TEMPLATE, label = "排版模板", params = mapOf("title" to "短信{{sim}} · {{sender}}", "body" to "{{text}}")),
                FlowNode(id = "sc_4", type = NodeType.OUTPUT_CHANNEL, label = "推送", params = mapOf("channelIds" to "ch_bark"))
            )
        )

        val appNotifyFlow = FlowPipeline(
            id = "flow_app_notify",
            ruleOrder = 20,
            continueOnMatch = false,
            name = "示例 · 微信/企业微信消息转发",
            enabled = false,
            sourceType = SourceType.APP_NOTIFICATION,
            targetPackages = listOf("com.tencent.mm", "com.tencent.wework"),
            nodes = listOf(
                FlowNode(id = "an_1", type = NodeType.FILTER_TAGS, label = "屏蔽营销", params = mapOf("matchAction" to "IGNORE", "expr" to "退订")),
                FlowNode(id = "an_2", type = NodeType.FILTER_DEDUP, label = "字段去重", params = mapOf("windowMinutes" to "3")),
                FlowNode(id = "an_3", type = NodeType.FORMAT_TEMPLATE, label = "发信人模板", params = mapOf("title" to "{{app}} · {{sender}}", "body" to "{{text}}")),
                FlowNode(id = "an_4", type = NodeType.OUTPUT_CHANNEL, label = "推送", params = mapOf("channelIds" to "ch_bark", "includeBattery" to "true"))
            )
        )

        val missedCallFlow = FlowPipeline(
            id = "flow_missed_call",
            ruleOrder = 30,
            continueOnMatch = false,
            name = "示例 · 未接来电提醒",
            enabled = false,
            sourceType = SourceType.CALL,
            callEventTypes = listOf(CallEventType.MISSED),
            nodes = listOf(
                FlowNode(id = "mc_1", type = NodeType.FORMAT_TEMPLATE, label = "排版模板", params = mapOf("title" to "{{call_type}}{{sim}} · {{sender}}", "body" to "{{text}}")),
                FlowNode(id = "mc_2", type = NodeType.OUTPUT_CHANNEL, label = "推送", params = mapOf("channelIds" to "ch_bark", "includeBattery" to "true", "includeSignal" to "true"))
            )
        )

        val sampleScript = JsTask(
            id = "js_checkin_1",
            name = "示例 · 每日自动签到",
            enabled = false,
            hour = 8,
            minute = 0,
            jitterMinutes = 5,
            notifyChannelId = "ch_bark",
            script = """
                // 彼信 Rhino JS 定时脚本示例
                log("开始执行每日签到任务");
                // var res = httpGet("https://example.com/api/checkin");
                notify("Bark 推送（示例）", "彼信签到回执", "示例脚本运行完成");
            """.trimIndent()
        )

        return AppConfig(
            themeMode = ThemeMode.DARK,
            cardLayoutMode = CardLayoutMode.WIDE,
            keywords = listOf(kwCode, kwAd, kwAlert),
            channels = listOf(chBark, chSmtp),
            flows = listOf(smsCodeFlow, appNotifyFlow, missedCallFlow),
            jsTasks = listOf(sampleScript)
        )
    }
}
