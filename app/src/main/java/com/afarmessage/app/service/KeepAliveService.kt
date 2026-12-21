package com.afarmessage.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.afarmessage.app.R
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.engine.ChannelSender
import com.afarmessage.app.model.LogEntry
import com.afarmessage.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import okhttp3.Request

class KeepAliveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastLowBatteryAlertLevel = 100
    private var lastPermWarnHash = ""
    private var permHasAlerted = false
    private var lastPermRecoverAt = 0L
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null

    private data class WatchBaseline(
        var initialized: Boolean = false,
        var lastCheckAt: Long = 0L,
        var lastText: String = "",
        var lastColor: String = "",
        var lastPos: String = ""
    )
    private val watchBaselines = java.util.concurrent.ConcurrentHashMap<String, WatchBaseline>()

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val pct = (level * 100) / scale
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

            val wd = ConfigRepository.config.value.watchdog
            if (charging) {
                lastLowBatteryAlertLevel = 100
                return
            }
            if (wd.lowBatteryEnabled && pct <= wd.lowBatteryThreshold && pct < lastLowBatteryAlertLevel - 4) {
                lastLowBatteryAlertLevel = pct
                sendWatchdogAlert("彼信低电量预警 ($pct%)", "设备当前电量仅剩 $pct% 且未充电，请及时接通电源以免监控中断。")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("守护运行中 · 正在监听消息与定时任务"))
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        registerNetworkRetryCallback()

        scope.launch {
            // Startup grace period (15s) so NotificationListener / AccessibilityService finish rebinding after install/restart
            delay(15_000L)
            while (isActive) {
                RuntimeMetrics.sample(this@KeepAliveService)
                runPermissionAudit()
                runHeartbeatPing()
                runCatching { ConfigRepository.processDueRetries(forceAll = false) }
                val intervalMin = ConfigRepository.config.value.watchdog.heartbeatIntervalMinutes.coerceIn(5, 180)
                delay(intervalMin * 60_000L)
            }
        }

        // Fast 30s retry queue + DND flush + scheduled report checker
        scope.launch {
            delay(20_000L)
            while (isActive) {
                runCatching { ConfigRepository.processDueRetries(forceAll = false) }
                runCatching { com.afarmessage.app.engine.DagExecutor.flushDndQueueIfEnded() }
                runCatching { checkScheduledReports() }
                delay(30_000L)
            }
        }

        // Dedicated fast loop for unified 「盯屏监控」 cards (in-memory baseline, zero disk spam!)
        scope.launch {
            while (isActive) {
                val hasActive = ConfigRepository.config.value.flows.any {
                    it.enabled && com.afarmessage.app.model.SourceType.SCREEN_WATCH in it.allSourceTypes()
                }
                if (hasActive) {
                    runCatching { runScreenWatchCycle() }
                }
                delay(2_000L)
            }
        }

        // Non-intrusive TargetAppKeepAlive loop (30~60s read-only foreground & ANR check)
        scope.launch {
            delay(25_000L)
            while (isActive) {
                val ka = ConfigRepository.config.value.watchdog.safeTargetKeepAlive()
                val waitSec = ka.checkIntervalSeconds.coerceIn(30, 60)
                if (ka.enabled && ka.targetPackages.isNotEmpty()) {
                    runCatching { runTargetAppKeepAliveCheck(ka) }
                }
                delay(waitSec * 1000L)
            }
        }

        // Unified Schedule-triggered cards loop (1s tick; freezes app-switch timers on any non-Home AfarMessage screen!)
        scope.launch {
            delay(8_000L)
            val lastRunMap = java.util.concurrent.ConcurrentHashMap<String, Long>()
            var prevTickAt = System.currentTimeMillis()
            while (isActive) {
                val now = System.currentTimeMillis()
                val tickDelta = (now - prevTickAt).coerceIn(0L, 5_000L)
                prevTickAt = now
                val fgPkg = AfarAccessibilityService.instance?.currentForegroundPackage().orEmpty()
                val freezeSwitchTimer = com.afarmessage.app.engine.AutomationLocks.isEditingCard ||
                    (fgPkg.equals(packageName, ignoreCase = true) && !com.afarmessage.app.engine.AutomationLocks.isOnHomeScreen)

                val scheduledFlows = ConfigRepository.config.value.flows
                    .filter { it.enabled && it.isScheduleCard() }
                    .sortedBy { it.ruleOrder }
                if (scheduledFlows.isNotEmpty()) {
                    for (flow in scheduledFlows) {
                        val switchesApp = flow.nodes.any {
                            it.type == com.afarmessage.app.model.NodeType.ACTION_LAUNCH_APP ||
                                it.type == com.afarmessage.app.model.NodeType.ACTION_GO_HOME
                        }
                        if (switchesApp && freezeSwitchTimer) {
                            // Freeze timer countdown while user is on any non-Home page inside AfarMessage!
                            val existing = lastRunMap[flow.id]
                            lastRunMap[flow.id] = if (existing == null || existing == 0L) now else existing + tickDelta
                            continue
                        }
                        val intervalMs = flow.safeScheduleIntervalSeconds() * 1000L
                        val lastAt = lastRunMap[flow.id] ?: now.also { lastRunMap[flow.id] = it }
                        if (now - lastAt < intervalMs) continue
                        if (switchesApp && (now - com.afarmessage.app.engine.AutomationLocks.lastAppSwitchAt < com.afarmessage.app.engine.AutomationLocks.APP_SWITCH_COOLDOWN_MS)) continue
                        if (com.afarmessage.app.engine.AutomationLocks.fullTextMutex.isLocked) continue
                        lastRunMap[flow.id] = now
                        runCatching {
                            com.afarmessage.app.engine.AutomationLocks.fullTextMutex.withLock {
                                val curFg = AfarAccessibilityService.instance?.currentForegroundPackage().orEmpty()
                                val stillFrozen = com.afarmessage.app.engine.AutomationLocks.isEditingCard ||
                                    (curFg.equals(packageName, ignoreCase = true) && !com.afarmessage.app.engine.AutomationLocks.isOnHomeScreen)
                                if (switchesApp && stillFrozen) return@withLock
                                val msg = com.afarmessage.app.model.IncomingMessage(
                                    sourceType = com.afarmessage.app.model.SourceType.SCHEDULE,
                                    appName = "定时触发",
                                    packageName = packageName,
                                    title = flow.name,
                                    body = "定时循环触发（每 ${flow.safeScheduleIntervalSeconds()} 秒）"
                                )
                                com.afarmessage.app.engine.DagExecutor.dispatchSingleFlow(flow, msg)
                            }
                        }
                        lastRunMap[flow.id] = System.currentTimeMillis()
                        if (switchesApp) break // Run at most one app-switching schedule card per tick to prevent overlap
                    }
                }
                delay(1_000L)
            }
        }
    }

    private suspend fun runTargetAppKeepAliveCheck(ka: com.afarmessage.app.model.TargetAppKeepAliveConfig) {
        val fgCheck = AfarAccessibilityService.instance?.currentForegroundPackage().orEmpty()
        if (com.afarmessage.app.engine.AutomationLocks.isEditingCard) return
        if (fgCheck.equals(packageName, ignoreCase = true) && !com.afarmessage.app.engine.AutomationLocks.isOnHomeScreen) return
        if (System.currentTimeMillis() - com.afarmessage.app.engine.AutomationLocks.lastAppSwitchAt < com.afarmessage.app.engine.AutomationLocks.APP_SWITCH_COOLDOWN_MS) return
        if (com.afarmessage.app.engine.AutomationLocks.fullTextMutex.isLocked) return
        com.afarmessage.app.engine.AutomationLocks.fullTextMutex.withLock {
            val a11y = AfarAccessibilityService.instance ?: return
            val now = System.currentTimeMillis()
            if (now - a11y.lastUserInteractionAt < ka.userIdleGraceSeconds.coerceAtLeast(5) * 1000L) {
                return
            }

            // 1. ANR / Crash dialog recovery ONLY when abnormal (never pulls normal background app to foreground)
            if (ka.recoverOnFreezeOrCrash && a11y.detectTargetAnrOrCrashDialog(ka.targetPackages)) {
                a11y.dismissSystemCrashDialog()
                delay(400L)
                for (pkg in ka.targetPackages) {
                    val launched = runCatching {
                        packageManager.getLaunchIntentForPackage(pkg)?.apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }?.let { startActivity(it); true } ?: false
                    }.getOrDefault(false)
                    if (launched) {
                        delay(2000L)
                        a11y.performHome()
                    }
                }
                ConfigRepository.addLog(
                    LogEntry(
                        category = "WATCHDOG",
                        title = "目标 App 异常恢复",
                        detail = "检测到目标 App 卡死/停止运行弹窗，已自动重启并切回后台",
                        success = true
                    )
                )
                return
            }

            // 2. Foreground occupation guard: push target app back to Home so system notification bar fires
            val fgPkg = a11y.currentForegroundPackage()
            if (fgPkg.isNotBlank() && fgPkg in ka.targetPackages && ka.forceBackgroundIfForeground) {
                a11y.performHome()
                ConfigRepository.addLog(
                    LogEntry(
                        category = "WATCHDOG",
                        title = "防前台占位切回后台",
                        detail = "检测到 $fgPkg 停留在前台主页面，已强制切回后台保障通知栏转发",
                        success = true
                    )
                )
            }
        }
    }

    private suspend fun checkScheduledReports() {
        val cfg = ConfigRepository.config.value
        val rc = cfg.reportConfig
        if (!rc.dailyEnabled && !rc.weeklyEnabled && !rc.monthlyEnabled) return
        val cal = java.util.Calendar.getInstance()
        if (cal.get(java.util.Calendar.HOUR_OF_DAY) < 8) return
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(cal.time)
        val weekKey = "${cal.get(java.util.Calendar.YEAR)}-W${cal.get(java.util.Calendar.WEEK_OF_YEAR)}"
        val monthKey = java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.getDefault()).format(cal.time)
        val sent = cfg.lastReportDates ?: emptyMap()

        suspend fun deliver(periodName: String, keyName: String, keyVal: String) {
            val txt = RuntimeMetrics.buildReportText(this, periodName)
            val ch = cfg.channels.firstOrNull { it.id == rc.channelId } ?: cfg.channels.firstOrNull { it.enabled }
            if (rc.deliveryMode != "LOCAL" && ch != null) {
                ChannelSender.send(ch, "彼信${periodName}运行报告", txt)
            }
            ConfigRepository.addLog(LogEntry(category = "SYSTEM", title = "彼信${periodName}运行报告", detail = txt, success = true))
            ConfigRepository.updateConfig { it.copy(lastReportDates = (it.lastReportDates ?: emptyMap()) + (keyName to keyVal)) }
        }

        if (rc.dailyEnabled && sent["daily"] != today) deliver("每日", "daily", today)
        if (rc.weeklyEnabled && cal.get(java.util.Calendar.DAY_OF_WEEK) == java.util.Calendar.MONDAY && sent["weekly"] != weekKey) deliver("每周", "weekly", weekKey)
        if (rc.monthlyEnabled && cal.get(java.util.Calendar.DAY_OF_MONTH) == 1 && sent["monthly"] != monthKey) deliver("每月", "monthly", monthKey)
    }

    private suspend fun runScreenWatchCycle() {
        val a11y = AfarAccessibilityService.instance ?: return
        val fgPkg = a11y.currentForegroundPackage()
        if (fgPkg == packageName) return // Never trigger on AfarMessage itself!

        val cfg = ConfigRepository.config.value
        val activeFlows = cfg.flows.filter {
            it.enabled && com.afarmessage.app.model.SourceType.SCREEN_WATCH in it.allSourceTypes()
        }
        if (activeFlows.isEmpty()) return
        val now = System.currentTimeMillis()

        for (flow in activeFlows) {
            val sw = flow.screenWatch ?: com.afarmessage.app.model.ScreenWatchConfig()
            val base = watchBaselines.getOrPut(flow.id) { WatchBaseline() }
            val intervalMs = sw.intervalSeconds.coerceAtLeast(2) * 1000L
            if (now - base.lastCheckAt < intervalMs) continue
            if (sw.foregroundOnly && flow.targetPackages.isNotEmpty() && fgPkg !in flow.targetPackages) continue
            base.lastCheckAt = now

            val l = if (sw.fullScreen) 0f else sw.leftRatio
            val t = if (sw.fullScreen) 0f else sw.topRatio
            val r = if (sw.fullScreen) 1f else sw.rightRatio
            val b = if (sw.fullScreen) 1f else sw.bottomRatio

            val changes = mutableListOf<String>()
            var nextText = base.lastText
            var nextPos = base.lastPos
            var nextColor = base.lastColor
            var diffPct = 0f

            if (sw.watchText || sw.watchPosition) {
                val regionNodes = a11y.readRegionNodes(l, t, r, b)
                val combined = regionNodes.joinToString("\n") { it.first }
                if (sw.watchText && combined.isNotBlank()) {
                    val extracted = if (sw.matchRegex.isNotBlank()) {
                        runCatching { Regex(sw.matchRegex).find(combined)?.value.orEmpty() }.getOrDefault("")
                    } else combined.take(100)
                    if (extracted.isNotBlank() && extracted != base.lastText) {
                        if (base.initialized && base.lastText.isNotBlank()) changes.add("文本：${base.lastText} → $extracted")
                        nextText = extracted
                    }
                }
                if (sw.watchPosition && regionNodes.isNotEmpty()) {
                    val targetNode = if (sw.matchRegex.isNotBlank()) {
                        regionNodes.firstOrNull { runCatching { Regex(sw.matchRegex).containsMatchIn(it.first) }.getOrDefault(false) }
                    } else regionNodes.first()
                    val pos = targetNode?.second.orEmpty()
                    if (pos.isNotBlank() && pos != base.lastPos) {
                        if (base.initialized && base.lastPos.isNotBlank()) changes.add("位置：(${base.lastPos}) → ($pos)")
                        nextPos = pos
                    }
                }
            }

            if ((sw.watchColor || sw.watchPixelDiff) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val (hex, pct) = a11y.sampleRegionVisual(flow.id, l, t, r, b)
                diffPct = pct
                if (sw.watchColor && hex.isNotBlank() && hex != base.lastColor) {
                    if (base.initialized && base.lastColor.isNotBlank()) changes.add("颜色：${base.lastColor} → $hex")
                    nextColor = hex
                }
                if (sw.watchPixelDiff && base.initialized && pct >= sw.pixelDiffThreshold) {
                    changes.add("画面像素变化：${"%.1f".format(pct)}% (阈值 ${sw.pixelDiffThreshold}%)")
                }
            }

            val oldText = base.lastText
            base.lastText = nextText
            base.lastPos = nextPos
            base.lastColor = nextColor
            if (!base.initialized) {
                base.initialized = true
                continue // First frame establishes baseline without false alert!
            }

            if (changes.isNotEmpty()) {
                val detail = changes.joinToString("\n")
                val msg = com.afarmessage.app.model.IncomingMessage(
                    sourceType = com.afarmessage.app.model.SourceType.SCREEN_WATCH,
                    packageName = fgPkg,
                    appName = "盯屏监控",
                    sender = flow.name,
                    title = "盯屏变化 · ${flow.name}",
                    body = detail,
                    extraVars = mapOf(
                        "watch_changes" to detail,
                        "watch_text" to nextText,
                        "watch_old_text" to oldText,
                        "watch_color" to nextColor,
                        "watch_diff" to "${"%.1f".format(diffPct)}%",
                        "watch_pos" to nextPos
                    )
                )
                com.afarmessage.app.engine.DagExecutor.dispatchSingleFlow(flow, msg)
            }
        }
    }

    private fun registerNetworkRetryCallback() {
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val cb = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    scope.launch {
                        delay(1500L)
                        ConfigRepository.processDueRetries(forceAll = true)
                    }
                }
            }
            networkCallback = cb
            cm.registerDefaultNetworkCallback(cb)
        }
    }

    private fun runPermissionAudit() {
        val wd = ConfigRepository.config.value.watchdog
        if (!wd.permissionRevokeAlert) return
        val report = PermissionChecker.inspectAll(this)
        val broken = report.filter { it.required && !it.granted }
        val hash = broken.joinToString(",") { it.key }
        if (broken.isNotEmpty() && hash != lastPermWarnHash) {
            lastPermWarnHash = hash
            permHasAlerted = true
            val code = com.afarmessage.app.model.ErrorCodes.E1003_PERM_REVOKED
            val detail = broken.joinToString("\n") { "• ${it.title}: ${it.statusText}" }
            sendWatchdogAlert("彼信权限异常提醒 [$code]", "检测到关键权限被系统撤回或服务假死：\n$detail", code)
        } else if (broken.isEmpty()) {
            lastPermWarnHash = ""
            if (permHasAlerted) {
                permHasAlerted = false
                val now = System.currentTimeMillis()
                if (now - lastPermRecoverAt >= 180_000L) {
                    lastPermRecoverAt = now
                    sendWatchdogRecovery("彼信守护已恢复", "所有核心权限与监听服务已恢复正常，守护运行中。")
                }
            }
        }
    }

    private fun runHeartbeatPing() {
        val wd = ConfigRepository.config.value.watchdog
        if (!wd.heartbeatEnabled || wd.heartbeatUrl.isBlank()) return
        runCatching {
            val req = Request.Builder().url(wd.heartbeatUrl.trim()).get().build()
            ChannelSender.httpClient.newCall(req).execute().close()
        }.onFailure {
            ConfigRepository.addLog(LogEntry(category = "WATCHDOG", title = "心跳上报失败", detail = it.message.orEmpty(), success = false, errorCode = com.afarmessage.app.model.ErrorCodes.E5001_CHANNEL_NETWORK))
        }
    }

    private fun sendWatchdogAlert(title: String, body: String, errorCode: String = "") {
        ConfigRepository.addLog(LogEntry(category = "WATCHDOG", title = title, detail = body, success = false, errorCode = errorCode))
        val cfg = ConfigRepository.config.value
        val ch = cfg.channels.firstOrNull { it.id == cfg.watchdog.alertChannelId }
            ?: cfg.channels.firstOrNull { it.enabled }
            ?: return
        scope.launch { ChannelSender.send(ch, title, body) }
    }

    private fun sendWatchdogRecovery(title: String, body: String) {
        ConfigRepository.addLog(LogEntry(category = "WATCHDOG", title = title, detail = body, success = true))
        val cfg = ConfigRepository.config.value
        val ch = cfg.channels.firstOrNull { it.id == cfg.watchdog.alertChannelId }
            ?: cfg.channels.firstOrNull { it.enabled }
            ?: return
        scope.launch { ChannelSender.send(ch, title, body) }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val wd = ConfigRepository.config.value.watchdog
        if (wd.serviceDisconnectAlert) {
            val code = com.afarmessage.app.model.ErrorCodes.E1004_TASK_REMOVED
            sendWatchdogAlert("彼信后台任务被清理 [$code]", "检测到应用从最近任务被移除，请将「彼信」锁定在后台并关闭省电限制。", code)
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        runCatching { unregisterReceiver(batteryReceiver) }
        networkCallback?.let { cb ->
            runCatching { (getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).unregisterNetworkCallback(cb) }
        }
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "彼信守护服务", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("彼信 (AfarMessage)")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "afarmessage_keepalive"
        private const val NOTIF_ID = 1001

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, KeepAliveService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
