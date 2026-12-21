package com.afarmessage.app.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.RemoteInput
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.engine.ChannelSender
import com.afarmessage.app.engine.DagExecutor
import com.afarmessage.app.model.IncomingMessage
import com.afarmessage.app.model.LogEntry
import com.afarmessage.app.model.SourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

class AfarNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Short-term 60s content-hash idempotent filter preventing duplicate feeding of recent chat bubbles
    private val recentFullTextHashes = ConcurrentHashMap<String, Long>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        ConfigRepository.addLog(LogEntry(category = "SYSTEM", title = "通知监听服务已连接", detail = "正在实时监听系统通知", success = true))
        if (hadAlertedDisconnect) {
            hadAlertedDisconnect = false
            val now = System.currentTimeMillis()
            if (now - lastRecoverAlertAt >= 180_000L) {
                lastRecoverAlertAt = now
                ConfigRepository.addLog(LogEntry(category = "WATCHDOG", title = "彼信守护已恢复", detail = "通知监听服务已重新连接恢复正常", success = true))
                val wd = ConfigRepository.config.value.watchdog
                if (wd.serviceDisconnectAlert) {
                    val ch = ConfigRepository.config.value.channels.firstOrNull { it.id == wd.alertChannelId }
                        ?: ConfigRepository.config.value.channels.firstOrNull { it.enabled }
                    if (ch != null) {
                        scope.launch { ChannelSender.send(ch, "彼信守护已恢复", "通知监听服务已重新连接并恢复正常监控。") }
                    }
                }
            }
        }
    }

    override fun onListenerDisconnected() {
        isConnected = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { requestRebind(ComponentName(this, AfarNotificationListener::class.java)) }
        }
        // Delay 12s before alerting to avoid false positives during app update or transient rebind!
        scope.launch {
            delay(12_000L)
            if (isConnected) return@launch
            val code = com.afarmessage.app.model.ErrorCodes.E1001_NOTIF_DISCONNECTED
            AppLogger.warn("NotifListener", code, "NotificationListener remained disconnected after 12s")
            ConfigRepository.addLog(LogEntry(category = "WATCHDOG", title = "通知监听已断开", detail = "尝试自动重连 12 秒后仍未恢复，请检查系统通知使用权开关", success = false, errorCode = code))
            val wd = ConfigRepository.config.value.watchdog
            if (wd.serviceDisconnectAlert && !hadAlertedDisconnect) {
                hadAlertedDisconnect = true
                val ch = ConfigRepository.config.value.channels.firstOrNull { it.id == wd.alertChannelId }
                    ?: ConfigRepository.config.value.channels.firstOrNull { it.enabled }
                if (ch != null) {
                    ChannelSender.send(ch, "彼信守护告警 [$code]：通知监听断开", "通知监听服务断开超过 12 秒，请检查系统通知使用权或保活状态。")
                }
            }
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return // Ignore self

        val notification = sbn.notification ?: return
        val isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        // Ignore noisy Android system/IME switcher ongoing notifications (e.g. "选择输入法")
        if ((pkg == "android" || pkg == "com.android.systemui") && isOngoing) return
        val extras = notification.extras ?: Bundle.EMPTY
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val convTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
        val plainText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val body = bigText.ifBlank { plainText }
        if (title.isBlank() && body.isBlank()) return

        // Extract real sender name (WeChat/QQ/WeWork put sender in EXTRA_TITLE or EXTRA_CONVERSATION_TITLE)
        val senderName = when {
            convTitle.isNotBlank() && title.isNotBlank() && convTitle != title -> "$convTitle ($title)"
            title.isNotBlank() -> title
            convTitle.isNotBlank() -> convTitle
            else -> ""
        }

        val appName = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(pkg)

        val baseMsg = IncomingMessage(
            sourceType = SourceType.APP_NOTIFICATION,
            packageName = pkg,
            appName = appName,
            sender = senderName.ifBlank { appName },
            title = title.ifBlank { senderName },
            body = body
        )

        // V2 Extension Point: Cache RemoteInput reply action in memory for future cross-device remote reply
        cacheReplyActionIfPresent(baseMsg.id, notification)

        scope.launch {
            // 1. Dispatch standard notification flows
            DagExecutor.dispatchIncoming(baseMsg)

            // 2. Check if any enabled APP_FULLTEXT flow matches this package
            val fullTextFlows = ConfigRepository.config.value.flows.filter { f ->
                f.enabled && SourceType.APP_FULLTEXT in f.allSourceTypes() &&
                    (f.targetPackages.isEmpty() || f.targetPackages.contains(pkg)) &&
                    (f.preFilterKeyword.isBlank() || "$title\n$body".contains(f.preFilterKeyword, ignoreCase = true))
            }
            if (fullTextFlows.isEmpty()) return@launch

            com.afarmessage.app.engine.AutomationLocks.fullTextMutex.withLock {
                val a11y = AfarAccessibilityService.instance
                if (a11y == null) {
                    val code = com.afarmessage.app.model.ErrorCodes.E2001_FULLTEXT_A11Y_MISSING
                    ConfigRepository.addLog(LogEntry(category = "APP", title = "长文抓取失败 [$code]", detail = "无障碍服务未连接，无法读取 $pkg 全文", success = false, errorCode = code))
                    return@withLock
                }
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                val wasInteractive = pm.isInteractive
                val prevPkg = a11y.currentForegroundPackage()
                val alreadyInTarget = wasInteractive && prevPkg == pkg
                val returnMode = fullTextFlows.first().safeReturnMode().uppercase()

                try {
                    if (!wasInteractive) wakeScreen()
                    if (!alreadyInTarget) {
                        val opened = runCatching {
                            notification.contentIntent?.send()
                            true
                        }.getOrDefault(false)
                        if (!opened) {
                            runCatching {
                                packageManager.getLaunchIntentForPackage(pkg)?.apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }?.let { startActivity(it) }
                            }.onFailure {
                                AppLogger.error("FullText", com.afarmessage.app.model.ErrorCodes.E2003_FULLTEXT_OPEN_FAILED, "Open $pkg failed", it)
                            }
                        }
                    }

                    // Short-poll every 250ms up to 2500ms instead of fixed delay(1400)
                    val nodeId = fullTextFlows.first().fullTextNodeId.ifBlank { "com.tencent.wework:id/iud" }
                    val maxRecent = fullTextFlows.maxOf { it.safeFullTextMaxRecent() }
                    var texts: List<String> = emptyList()
                    val deadline = System.currentTimeMillis() + 2500L
                    while (System.currentTimeMillis() < deadline) {
                        delay(250L)
                        texts = a11y.readRecentTextsById(nodeId, maxRecent = maxRecent)
                        if (texts.isNotEmpty()) break
                    }

                    if (texts.isEmpty()) {
                        val code = com.afarmessage.app.model.ErrorCodes.E2002_FULLTEXT_NODE_TIMEOUT
                        ConfigRepository.addLog(LogEntry(category = "APP", title = "长文抓取超时 [$code]", detail = "2.5秒内未找到控件 $nodeId", success = false, errorCode = code))
                    } else {
                        val now = System.currentTimeMillis()
                        // Evict entries older than 60s
                        recentFullTextHashes.entries.removeIf { now - it.value > 60_000L }
                        for (fullText in texts) {
                            val hash = "$pkg:${fullText.hashCode()}:${fullText.length}"
                            val prevAt = recentFullTextHashes[hash]
                            if (prevAt != null && now - prevAt < 60_000L) continue
                            recentFullTextHashes[hash] = now
                            DagExecutor.dispatchIncoming(
                                baseMsg.copy(
                                    sourceType = SourceType.APP_FULLTEXT,
                                    title = fullText.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty().ifBlank { title },
                                    body = fullText
                                )
                            )
                        }
                    }
                } finally {
                    // Smart scene restoration after reading full text!
                    if (returnMode != "STAY" && !alreadyInTarget) {
                        delay(300L)
                        when {
                            returnMode == "HOME" -> a11y.performHome()
                            !wasInteractive -> {
                                a11y.performHome()
                                delay(200L)
                                a11y.lockScreenIfSupported()
                            }
                            prevPkg.isNotBlank() && prevPkg != pkg -> a11y.performBack()
                            else -> a11y.performHome()
                        }
                    }
                }
            }
        }
    }

    private fun wakeScreen() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "AfarMessage:NotifWake")
            wl.acquire(4000)
            wl.release()
        }
    }

    private fun cacheReplyActionIfPresent(messageId: String, notification: Notification) {
        val actions = notification.actions ?: return
        val replyAction = actions.firstOrNull { act -> act.remoteInputs?.isNotEmpty() == true } ?: return
        replyActionCache[messageId] = replyAction
        if (replyActionCache.size > 50) {
            replyActionCache.keys.firstOrNull()?.let { replyActionCache.remove(it) }
        }
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set

        @Volatile
        private var hadAlertedDisconnect: Boolean = false

        @Volatile
        private var lastRecoverAlertAt: Long = 0L

        // V2 remote reply hook: call replyToCachedMessage(ctx, messageId, "收到")
        private val replyActionCache = ConcurrentHashMap<String, Notification.Action>()

        fun replyToCachedMessage(context: Context, messageId: String, replyText: String): Boolean {
            val action = replyActionCache[messageId] ?: return false
            val remoteInputs = action.remoteInputs ?: return false
            return runCatching {
                val intent = Intent()
                val bundle = Bundle()
                for (ri in remoteInputs) {
                    bundle.putCharSequence(ri.resultKey, replyText)
                }
                android.app.RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
                action.actionIntent.send(context, 0, intent)
                true
            }.getOrDefault(false)
        }
    }
}
