package com.afarmessage.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CallLog
import android.provider.Telephony
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.engine.ChannelSender
import com.afarmessage.app.engine.DagExecutor
import com.afarmessage.app.engine.RhinoJsEngine
import com.afarmessage.app.model.CallEventType
import com.afarmessage.app.model.IncomingMessage
import com.afarmessage.app.model.LogEntry
import com.afarmessage.app.model.SourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Dual-SIM Slot Resolver (Android 7.0 - 16, Xiaomi/MIUI/Huawei/OPPO/Pixel compatible).
 * Resolves exact SIM slot index (0 = 卡1, 1 = 卡2) + carrier display name via SubscriptionManager & Intent extras.
 */
object SimSlotResolver {
    data class SimInfo(val slotIndex: Int, val label: String)

    @SuppressLint("MissingPermission")
    fun resolveFromIntent(context: Context, intent: Intent?, phoneAccountId: String? = null): SimInfo {
        val subs = getActiveSubscriptions(context)

        // 1. Check subscriptionId extras first (Android standard + vendor variants)
        val subId = intent?.let {
            val keys = listOf(
                "android.telephony.extra.SUBSCRIPTION_INDEX",
                "subscription",
                "subId",
                "sub_id",
                "sim_sub_id"
            )
            keys.firstNotNullOfOrNull { k ->
                val v = it.getIntExtra(k, -1)
                if (v >= 0) v else null
            }
        }
        if (subId != null) {
            val matched = subs.firstOrNull { it.subscriptionId == subId }
            if (matched != null) return formatSub(matched)
        }

        // 2. Check direct slot index extras (MIUI / MTK / Qualcomm)
        val rawSlot = intent?.let {
            val keys = listOf(
                "android.telephony.extra.SLOT_INDEX",
                "slot",
                "simId",
                "sim_id",
                "phone",
                "com.android.phone.extra.slot"
            )
            keys.firstNotNullOfOrNull { k ->
                val v = it.getIntExtra(k, -1)
                if (v in 0..1) v else null
            }
        }
        if (rawSlot != null) {
            val matched = subs.firstOrNull { it.simSlotIndex == rawSlot }
            return if (matched != null) formatSub(matched) else SimInfo(rawSlot, "卡${rawSlot + 1}")
        }

        // 3. Match CallLog PHONE_ACCOUNT_ID against SubscriptionInfo (iccId / subscriptionId / slot)
        if (!phoneAccountId.isNullOrBlank()) {
            val matched = subs.firstOrNull { sub ->
                phoneAccountId == sub.subscriptionId.toString() ||
                    (sub.iccId?.isNotBlank() == true && phoneAccountId.contains(sub.iccId, ignoreCase = true)) ||
                    phoneAccountId == sub.simSlotIndex.toString()
            }
            if (matched != null) return formatSub(matched)
        }

        // 4. Single-SIM fallback: if only 1 active SIM exists on the phone, attribute directly to it
        if (subs.size == 1) {
            return formatSub(subs[0])
        }

        return SimInfo(-1, "未知卡槽")
    }

    private fun formatSub(sub: SubscriptionInfo): SimInfo {
        val idx = sub.simSlotIndex.coerceAtLeast(0)
        val carrier = sub.carrierName?.toString()?.trim().orEmpty()
            .ifBlank { sub.displayName?.toString()?.trim().orEmpty() }
        val lbl = if (carrier.isNotBlank()) "卡${idx + 1}($carrier)" else "卡${idx + 1}"
        return SimInfo(idx, lbl)
    }

    @SuppressLint("MissingPermission")
    private fun getActiveSubscriptions(context: Context): List<SubscriptionInfo> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }
        return runCatching {
            val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            sm?.activeSubscriptionInfoList.orEmpty()
        }.getOrDefault(emptyList())
    }
}

private val appDispatchScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return
        val sender = messages[0].originatingAddress.orEmpty()
        val body = messages.joinToString("") { it.messageBody.orEmpty() }
        val sim = SimSlotResolver.resolveFromIntent(context, intent)

        appDispatchScope.launch {
            DagExecutor.dispatchIncoming(
                IncomingMessage(
                    sourceType = SourceType.SMS,
                    appName = "短信",
                    sender = sender,
                    title = "短信[${sim.label}] · $sender",
                    body = body,
                    simSlot = sim.label,
                    simSlotIndex = sim.slotIndex
                )
            )
        }
    }
}

class CallStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        @Suppress("DEPRECATION")
        val rawNum = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
        val intentSim = SimSlotResolver.resolveFromIntent(context, intent)

        when (state) {
            TelephonyManager.EXTRA_STATE_RINGING -> {
                if (rawNum.isNotBlank()) lastNumber = rawNum
                if (intentSim.slotIndex >= 0) lastSim = intentSim
                // Avoid duplicate RINGING broadcasts on Android 9+ (first broadcast has empty number, second has real number)
                if (wasRinging && rawNum.isBlank()) return
                wasRinging = true
                wasOffhook = false
                if (rawNum.isNotBlank()) {
                    dispatchCallAsync(context, CallEventType.INCOMING_RING, rawNum, intentSim, queryCallLog = false)
                }
            }

            TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                if (rawNum.isNotBlank()) lastNumber = rawNum
                if (intentSim.slotIndex >= 0) lastSim = intentSim
                val event = if (wasRinging) CallEventType.ANSWERED else CallEventType.OUTGOING
                wasOffhook = true
                val num = lastNumber.ifBlank { rawNum.ifBlank { "未知号码" } }
                dispatchCallAsync(context, event, num, lastSim ?: intentSim, queryCallLog = false)
            }

            TelephonyManager.EXTRA_STATE_IDLE -> {
                val event = when {
                    wasRinging && !wasOffhook -> CallEventType.MISSED
                    wasOffhook -> CallEventType.ENDED
                    else -> null
                }
                val num = lastNumber.ifBlank { rawNum }
                val cachedSim = lastSim ?: intentSim
                wasRinging = false
                wasOffhook = false
                lastNumber = ""
                lastSim = null
                if (event != null) {
                    // Delay briefly on IDLE so Android writes the CallLog entry (gives us exact SIM slot & duration!)
                    dispatchCallAsync(context, event, num, cachedSim, queryCallLog = true)
                }
            }
        }
    }

    private fun dispatchCallAsync(
        context: Context,
        event: CallEventType,
        fallbackNumber: String,
        fallbackSim: SimSlotResolver.SimInfo,
        queryCallLog: Boolean
    ) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                var finalNum = fallbackNumber
                var finalSim = fallbackSim
                var extraDetail = ""

                if (queryCallLog) {
                    delay(900)
                    val logInfo = readLatestCallLog(context)
                    if (logInfo != null) {
                        if (finalNum.isBlank() || finalNum == "未知号码") finalNum = logInfo.number
                        if (finalSim.slotIndex < 0 && logInfo.phoneAccountId.isNotBlank()) {
                            finalSim = SimSlotResolver.resolveFromIntent(context, null, logInfo.phoneAccountId)
                        }
                        if (logInfo.durationSec > 0) extraDetail = "\n通话时长：${logInfo.durationSec} 秒"
                    }
                }

                val numLabel = finalNum.ifBlank { "未知号码" }
                val simTag = if (finalSim.label.isNotBlank()) "[${finalSim.label}]" else ""
                val body = "电话类型：${event.label}\n对方号码：$numLabel\nSIM 卡槽：${finalSim.label}$extraDetail"

                DagExecutor.dispatchIncoming(
                    IncomingMessage(
                        sourceType = SourceType.CALL,
                        appName = "电话",
                        sender = numLabel,
                        title = "${event.label}$simTag · $numLabel",
                        body = body,
                        simSlot = finalSim.label,
                        simSlotIndex = finalSim.slotIndex,
                        callEventType = event
                    )
                )
            } finally {
                pending.finish()
            }
        }
    }

    private data class LatestCallLog(val number: String, val durationSec: Long, val phoneAccountId: String)

    @SuppressLint("MissingPermission")
    private fun readLatestCallLog(context: Context): LatestCallLog? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        return runCatching {
            val cols = arrayOf(
                CallLog.Calls.NUMBER,
                CallLog.Calls.DURATION,
                CallLog.Calls.PHONE_ACCOUNT_ID
            )
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                cols,
                null,
                null,
                "${CallLog.Calls.DATE} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    LatestCallLog(
                        number = cursor.getString(0).orEmpty(),
                        durationSec = cursor.getLong(1),
                        phoneAccountId = cursor.getString(2).orEmpty()
                    )
                } else null
            }
        }.getOrNull()
    }

    companion object {
        @Volatile private var wasRinging = false
        @Volatile private var wasOffhook = false
        @Volatile private var lastNumber = ""
        @Volatile private var lastSim: SimSlotResolver.SimInfo? = null
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra("taskId") ?: return
        val task = ConfigRepository.config.value.jsTasks.firstOrNull { it.id == taskId && it.enabled } ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                ConfigRepository.emitCardPulse(task.id)
                val res = RhinoJsEngine.runScript(task.script, "", task.name)
                ConfigRepository.updateConfig { cfg ->
                    cfg.copy(jsTasks = cfg.jsTasks.map { t ->
                        if (t.id == task.id) t.copy(lastRunAt = System.currentTimeMillis(), lastStatus = if (res.success) "成功" else "失败: ${res.error}")
                        else t
                    })
                }
                ConfigRepository.addLog(
                    LogEntry(
                        category = "SCRIPT",
                        title = "定时脚本 · ${task.name}",
                        detail = if (res.success) res.logs.joinToString("\n").ifBlank { "执行完成" } else res.error,
                        success = res.success
                    )
                )
                if (!res.success && task.notifyChannelId.isNotBlank()) {
                    ConfigRepository.config.value.channels.firstOrNull { it.id == task.notifyChannelId }?.let { ch ->
                        ChannelSender.send(ch, "彼信脚本异常 · ${task.name}", res.error)
                    }
                }
                TaskScheduler.scheduleTask(context, task)
            } finally {
                pending.finish()
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val act = intent.action ?: return
        if (act != Intent.ACTION_BOOT_COMPLETED && act != Intent.ACTION_MY_PACKAGE_REPLACED) return
        runCatching {
            KeepAliveService.start(context)
        }.onFailure {
            AppLogger.error("BootReceiver", com.afarmessage.app.model.ErrorCodes.E1006_FGS_BOOT_DENIED, "FGS start on boot restricted", it)
        }
        runCatching { TaskScheduler.rescheduleAll(context) }
    }
}
