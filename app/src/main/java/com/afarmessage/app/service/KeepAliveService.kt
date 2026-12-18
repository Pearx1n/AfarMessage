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
import okhttp3.Request

class KeepAliveService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastLowBatteryAlertLevel = 100
    private var lastPermWarnHash = ""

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

        scope.launch {
            while (isActive) {
                RuntimeMetrics.sample(this@KeepAliveService)
                runPermissionAudit()
                runHeartbeatPing()
                val intervalMin = ConfigRepository.config.value.watchdog.heartbeatIntervalMinutes.coerceIn(5, 180)
                delay(intervalMin * 60_000L)
            }
        }

        // Dedicated fast loop for 「123木头人」 screen watch (checks every 5 seconds!)
        scope.launch {
            while (isActive) {
                val hasActive = ConfigRepository.config.value.screenWatches.any { it.enabled }
                if (hasActive) {
                    runCatching { runScreenWatchCycle() }
                }
                delay(5_000L)
            }
        }
    }

    private suspend fun runScreenWatchCycle() {
        val a11y = AfarAccessibilityService.instance ?: return
        val cfg = ConfigRepository.config.value
        val activeRules = cfg.screenWatches.filter { it.enabled }
        if (activeRules.isEmpty()) return

        for (rule in activeRules) {
            val l = if (rule.fullScreen) 0f else rule.leftRatio
            val t = if (rule.fullScreen) 0f else rule.topRatio
            val r = if (rule.fullScreen) 1f else rule.rightRatio
            val b = if (rule.fullScreen) 1f else rule.bottomRatio

            val changes = mutableListOf<String>()
            var nextVal = rule.lastValue
            var nextPos = rule.lastPosition
            var nextColor = rule.lastColorHex

            if (rule.watchText || rule.watchPosition) {
                val regionNodes = a11y.readRegionNodes(l, t, r, b)
                val combined = regionNodes.joinToString("\n") { it.first }
                if (rule.watchText && combined.isNotBlank()) {
                    val extracted = if (rule.matchRegex.isNotBlank()) {
                        runCatching { Regex(rule.matchRegex).find(combined)?.value.orEmpty() }.getOrDefault("")
                    } else combined.take(80)
                    if (extracted.isNotBlank() && extracted != rule.lastValue) {
                        if (rule.lastValue.isNotBlank()) changes.add("数值/文本：${rule.lastValue} → $extracted")
                        nextVal = extracted
                    }
                }
                if (rule.watchPosition && regionNodes.isNotEmpty()) {
                    val targetNode = if (rule.matchRegex.isNotBlank()) {
                        regionNodes.firstOrNull { runCatching { Regex(rule.matchRegex).containsMatchIn(it.first) }.getOrDefault(false) }
                    } else regionNodes.first()
                    val pos = targetNode?.second.orEmpty()
                    if (pos.isNotBlank() && pos != rule.lastPosition) {
                        if (rule.lastPosition.isNotBlank()) changes.add("位置坐标：(${rule.lastPosition}) → ($pos)")
                        nextPos = pos
                    }
                }
            }

            var nextDiff = rule.lastDiffPercent
            if (rule.watchColor || rule.watchPixelDiff) {
                val (hex, diffPct) = a11y.sampleRegionVisual(rule.id, l, t, r, b)
                nextDiff = diffPct
                if (rule.watchColor && hex.isNotBlank() && hex != rule.lastColorHex) {
                    if (rule.lastColorHex.isNotBlank()) changes.add("区域颜色：${rule.lastColorHex} → $hex")
                    nextColor = hex
                }
                if (rule.watchPixelDiff && diffPct >= rule.pixelDiffThreshold) {
                    changes.add("画面像素变化：${"%.1f".format(diffPct)}% (阈值 ${rule.pixelDiffThreshold}%)")
                }
            }

            if (nextVal != rule.lastValue || nextPos != rule.lastPosition || nextColor != rule.lastColorHex || nextDiff != rule.lastDiffPercent) {
                ConfigRepository.updateConfig { c ->
                    c.copy(screenWatches = c.screenWatches.map {
                        if (it.id == rule.id) it.copy(lastValue = nextVal, lastPosition = nextPos, lastColorHex = nextColor, lastDiffPercent = nextDiff) else it
                    })
                }
            }

            if (changes.isNotEmpty()) {
                val detail = changes.joinToString("\n")
                val ch = cfg.channels.firstOrNull { it.id == rule.channelId } ?: cfg.channels.firstOrNull { it.enabled }
                if (ch != null) {
                    ChannelSender.send(ch, "彼信盯屏变化 · ${rule.name}", "$detail\n\n—— 来自彼信的悄悄话")
                }
                ConfigRepository.addLog(LogEntry(category = "APP", title = "盯屏变化 · ${rule.name}", detail = detail, success = true))
            }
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
            val detail = broken.joinToString("\n") { "• ${it.title}: ${it.statusText}" }
            sendWatchdogAlert("彼信权限异常提醒", "检测到关键权限被系统撤回或服务假死：\n$detail")
        } else if (broken.isEmpty()) {
            lastPermWarnHash = ""
        }
    }

    private fun runHeartbeatPing() {
        val wd = ConfigRepository.config.value.watchdog
        if (!wd.heartbeatEnabled || wd.heartbeatUrl.isBlank()) return
        runCatching {
            val req = Request.Builder().url(wd.heartbeatUrl.trim()).get().build()
            ChannelSender.httpClient.newCall(req).execute().close()
        }.onFailure {
            ConfigRepository.addLog(LogEntry(category = "WATCHDOG", title = "心跳上报失败", detail = it.message.orEmpty(), success = false))
        }
    }

    private fun sendWatchdogAlert(title: String, body: String) {
        ConfigRepository.addLog(LogEntry(category = "WATCHDOG", title = title, detail = body, success = false))
        val cfg = ConfigRepository.config.value
        val ch = cfg.channels.firstOrNull { it.id == cfg.watchdog.alertChannelId }
            ?: cfg.channels.firstOrNull { it.enabled }
            ?: return
        scope.launch { ChannelSender.send(ch, title, body) }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val wd = ConfigRepository.config.value.watchdog
        if (wd.serviceDisconnectAlert) {
            sendWatchdogAlert("彼信后台任务被清理", "检测到应用从最近任务被移除，请将「彼信」锁定在后台并关闭省电限制。")
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        runCatching { unregisterReceiver(batteryReceiver) }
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
