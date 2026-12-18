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
    private val fullTextMutex = Mutex()

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        ConfigRepository.addLog(LogEntry(category = "SYSTEM", title = "通知监听服务已连接", detail = "正在实时监听系统通知", success = true))
    }

    override fun onListenerDisconnected() {
        isConnected = false
        ConfigRepository.addLog(LogEntry(category = "WATCHDOG", title = "通知监听已断开", detail = "正在尝试自动重连 requestRebind", success = false))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { requestRebind(ComponentName(this, AfarNotificationListener::class.java)) }
        }
        val wd = ConfigRepository.config.value.watchdog
        if (wd.serviceDisconnectAlert) {
            val ch = ConfigRepository.config.value.channels.firstOrNull { it.id == wd.alertChannelId }
                ?: ConfigRepository.config.value.channels.firstOrNull { it.enabled }
            if (ch != null) {
                scope.launch { ChannelSender.send(ch, "彼信守护告警：通知监听断开", "NotificationListenerService 已断开，已尝试自动重连") }
            }
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return // Ignore self

        val notification = sbn.notification ?: return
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

            fullTextMutex.withLock {
                wakeScreen()
                val opened = runCatching {
                    notification.contentIntent?.send()
                    true
                }.getOrDefault(false)
                if (!opened) {
                    runCatching {
                        packageManager.getLaunchIntentForPackage(pkg)?.apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }?.let { startActivity(it) }
                    }
                }
                delay(1400)
                val a11y = AfarAccessibilityService.instance ?: return@withLock
                val nodeId = fullTextFlows.first().fullTextNodeId.ifBlank { "com.tencent.wework:id/iud" }
                val texts = a11y.readRecentTextsById(nodeId, maxRecent = 3)
                for (fullText in texts) {
                    DagExecutor.dispatchIncoming(
                        baseMsg.copy(
                            sourceType = SourceType.APP_FULLTEXT,
                            title = fullText.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty().ifBlank { title },
                            body = fullText
                        )
                    )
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
