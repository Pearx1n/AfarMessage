package com.afarmessage.app.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.afarmessage.app.AfarMessageApp
import com.afarmessage.app.data.ChannelHealthState
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.data.StateStore
import com.afarmessage.app.model.ChannelConfig
import com.afarmessage.app.model.FlowNode
import com.afarmessage.app.model.LogEntry
import com.afarmessage.app.service.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.ConcurrentHashMap

/** Shared automation mutex, Home-screen timer gate, and app-switch cooldown preventing overlapping background switches. */
object AutomationLocks {
    val fullTextMutex = Mutex()
    @Volatile var isEditingCard: Boolean = false
    @Volatile var isOnHomeScreen: Boolean = true
    @Volatile var lastAppSwitchAt: Long = 0L
    const val APP_SWITCH_COOLDOWN_MS: Long = 5_000L
}

data class FailoverDispatchResult(
    val ok: Boolean,
    val sentChannelNames: List<String> = emptyList(),
    val sentChannelIds: List<String> = emptyList(),
    val degraded: Boolean = false,
    val note: String = ""
)

/**
 * Supports BROADCAST (parallel multi-channel) and ACTIVE_STANDBY (primary/standby failover
 * with silent background probe & automatic failback).
 */
object ChannelFailoverRouter {

    private val routerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val healthStates = ConcurrentHashMap<String, ChannelHealthState>()
    private val probeJobs = ConcurrentHashMap<String, Job>()

    fun initAndResumeProbes() {
        val persisted = StateStore.getAllFailoverStates()
        healthStates.clear()
        healthStates.putAll(persisted)
        persisted.forEach { (primaryId, st) ->
            if (st.inFailover) {
                startProbeJob(
                    primaryId = primaryId,
                    intervalSec = st.probeIntervalSeconds,
                    probeMode = st.probeMode,
                    threshold = st.recoverSuccessThreshold,
                    notifyOnRecover = st.notifyOnRecover
                )
            }
        }
    }

    fun getHealthSnapshot(): Map<String, ChannelHealthState> {
        val out = linkedMapOf<String, ChannelHealthState>()
        StateStore.getAllFailoverStates().forEach { (k, v) -> out[k] = v }
        healthStates.forEach { (k, v) -> out[k] = v }
        return out
    }

    fun isNetworkOnline(): Boolean {
        return runCatching {
            val cm = AfarMessageApp.instance.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val net = cm.activeNetwork ?: return false
                val caps = cm.getNetworkCapabilities(net) ?: return false
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.isConnected == true
            }
        }.getOrDefault(true)
    }

    suspend fun dispatch(
        node: FlowNode,
        allChannels: List<ChannelConfig>,
        title: String,
        body: String,
        dryRun: Boolean = false
    ): FailoverDispatchResult {
        val mode = node.params["dispatchMode"]?.uppercase()?.ifBlank { "BROADCAST" } ?: "BROADCAST"
        if (mode != "ACTIVE_STANDBY") {
            return dispatchBroadcast(node, allChannels, title, body, dryRun)
        }
        return dispatchActiveStandby(node, allChannels, title, body, dryRun)
    }

    private suspend fun dispatchBroadcast(
        node: FlowNode,
        allChannels: List<ChannelConfig>,
        title: String,
        body: String,
        dryRun: Boolean
    ): FailoverDispatchResult {
        val rawIds = node.params["channelIds"].orEmpty()
        val ids = parseIds(rawIds)
        val targets = allChannels.filter { it.enabled && it.id in ids }
        if (targets.isEmpty()) {
            return FailoverDispatchResult(false, note = "未绑定可用推送通道")
        }
        if (dryRun) {
            return FailoverDispatchResult(
                ok = true,
                sentChannelNames = targets.map { it.name },
                sentChannelIds = targets.map { it.id },
                note = "试跑模拟并发推送至: ${targets.joinToString { it.name }}"
            )
        }
        val sentNames = mutableListOf<String>()
        val sentIds = mutableListOf<String>()
        val errs = mutableListOf<String>()
        coroutineScope {
            targets.map { ch ->
                async { ch to ChannelSender.send(ch, title, body, allowEnqueueRetry = true) }
            }.awaitAll().forEach { (ch, res) ->
                if (res.isSuccess) {
                    sentNames.add(ch.name)
                    sentIds.add(ch.id)
                } else {
                    errs.add("${ch.name}: ${res.exceptionOrNull()?.message}")
                }
            }
        }
        return if (errs.isEmpty()) {
            FailoverDispatchResult(true, sentNames, sentIds, note = "已发送至: ${sentNames.joinToString()}")
        } else {
            FailoverDispatchResult(
                ok = sentNames.isNotEmpty(),
                sentChannelNames = sentNames,
                sentChannelIds = sentIds,
                note = "部分或全部通道失败: ${errs.joinToString("; ")}"
            )
        }
    }

    private suspend fun dispatchActiveStandby(
        node: FlowNode,
        allChannels: List<ChannelConfig>,
        title: String,
        body: String,
        dryRun: Boolean
    ): FailoverDispatchResult {
        val primaryId = node.params["primaryChannelId"]?.trim().orEmpty()
        val standbyIds = parseIds(node.params["standbyChannelIds"].orEmpty())
        val primary = allChannels.firstOrNull { it.id == primaryId && it.enabled }
        val standbys = standbyIds.mapNotNull { sid -> allChannels.firstOrNull { it.id == sid && it.enabled } }

        if (primary == null && standbys.isEmpty()) {
            return FailoverDispatchResult(false, note = "主备模式未配置有效主用或备用通道")
        }
        if (dryRun) {
            val st = if (primaryId.isNotBlank()) healthStates[primaryId] else null
            val activeName = if (st?.inFailover == true) {
                "备援态 → ${standbys.firstOrNull()?.name ?: "无备用"}"
            } else {
                "主用态 → ${primary?.name ?: "未配置"}"
            }
            return FailoverDispatchResult(
                ok = true,
                sentChannelNames = listOfNotNull(primary?.name ?: standbys.firstOrNull()?.name),
                sentChannelIds = listOfNotNull(primary?.id ?: standbys.firstOrNull()?.id),
                degraded = st?.inFailover == true,
                note = "试跑模拟主备路由 ($activeName，备用: ${standbys.joinToString { it.name }.ifBlank { "无" }})"
            )
        }

        // 0. Device offline: enqueue directly without tripping failover state
        if (!isNetworkOnline()) {
            val queueCh = primary ?: standbys.first()
            ConfigRepository.enqueueRetry(queueCh.id, queueCh.name, title, body, "当前设备无网络")
            return FailoverDispatchResult(false, note = "当前设备无网络，已直接入离线补发队列（保持原主备状态不变）")
        }

        if (primary == null) {
            // Primary disabled/deleted: fall back to standbys
            for (sb in standbys) {
                val r = ChannelSender.send(sb, title, body, allowEnqueueRetry = false)
                if (r.isSuccess) return FailoverDispatchResult(true, listOf(sb.name), listOf(sb.id), degraded = true, note = "主用未启用，已由备用 ${sb.name} 发送")
            }
            val first = standbys.first()
            ConfigRepository.enqueueRetry(first.id, first.name, title, body, "备用通道均发送失败")
            return FailoverDispatchResult(false, note = "备用通道均发送失败，已入离线队列")
        }

        val state = healthStates.getOrPut(primary.id) {
            StateStore.getFailoverState(primary.id) ?: ChannelHealthState()
        }
        val failoverNotice = node.params["failoverNotice"] != "false"
        val probeInterval = (node.params["probeIntervalSeconds"]?.toIntOrNull() ?: 60).coerceIn(15, 300)
        val probeMode = node.params["probeMode"]?.uppercase()?.ifBlank { "LIGHT_PING" } ?: "LIGHT_PING"
        val threshold = (node.params["recoverSuccessThreshold"]?.toIntOrNull() ?: 1).coerceIn(1, 10)
        val notifyRecover = node.params["notifyOnRecover"] != "false"

        // 1. Primary active mode
        if (!state.inFailover) {
            val pRes = ChannelSender.send(primary, title, body, allowEnqueueRetry = false)
            if (pRes.isSuccess) {
                return FailoverDispatchResult(true, listOf(primary.name), listOf(primary.id), note = "主用通道已发送: ${primary.name}")
            }

            val errMsg = pRes.exceptionOrNull()?.message ?: "未知错误"
            val prefix = if (failoverNotice) {
                "【通道降级提醒】主用通道(${primary.name})发送失败（$errMsg），已自动切换至备用通道（后台探活恢复后将自动切回）\n\n"
            } else ""

            for (sb in standbys) {
                val fbRes = ChannelSender.send(sb, title, prefix + body, allowEnqueueRetry = false)
                if (fbRes.isSuccess) {
                    // Only confirm single-channel failure and enter failover when standby SUCCEEDS
                    state.inFailover = true
                    state.lastError = errMsg.take(180)
                    state.failedAt = System.currentTimeMillis()
                    state.consecutiveProbeSuccess = 0
                    state.probeIntervalSeconds = probeInterval
                    state.probeMode = probeMode
                    state.recoverSuccessThreshold = threshold
                    state.notifyOnRecover = notifyRecover
                    StateStore.saveFailoverState(primary.id, state)
                    ConfigRepository.addLog(
                        LogEntry(
                            category = "WATCHDOG",
                            title = "主用通道降级切换",
                            detail = "主用(${primary.name})失败: $errMsg；已由备用(${sb.name})补发并启动后台探活",
                            success = false
                        )
                    )
                    startProbeJob(primary.id, probeInterval, probeMode, threshold, notifyRecover)
                    return FailoverDispatchResult(
                        ok = true,
                        sentChannelNames = listOf(sb.name),
                        sentChannelIds = listOf(sb.id),
                        degraded = true,
                        note = "主用失败，已切备(${sb.name})补发并开启探活"
                    )
                }
            }

            // Both primary and ALL standbys failed -> treat as device network outage; do NOT flip failover state
            ConfigRepository.enqueueRetry(primary.id, primary.name, title, body, "主备均失败: $errMsg")
            return FailoverDispatchResult(false, note = "主备通道均发送失败（疑似网络波动），已入离线队列，保持主用状态不变")
        }

        // 2. Already in failover mode: send directly via standby (avoid primary timeout)
        val prefix = if (failoverNotice) {
            "【备用通道运行中】主用通道(${primary.name})尚未恢复（上次异常：${state.lastError}）\n\n"
        } else ""
        for (sb in standbys) {
            val fbRes = ChannelSender.send(sb, title, prefix + body, allowEnqueueRetry = false)
            if (fbRes.isSuccess) {
                return FailoverDispatchResult(
                    ok = true,
                    sentChannelNames = listOf(sb.name),
                    sentChannelIds = listOf(sb.id),
                    degraded = true,
                    note = "备援态直发备用通道: ${sb.name}"
                )
            }
        }
        ConfigRepository.enqueueRetry(primary.id, primary.name, title, body, "备援态下备用通道发送失败")
        return FailoverDispatchResult(false, note = "备援态下备用通道发送失败，已进入离线队列")
    }

    /** Manual or API-triggered active probe on a channel. */
    suspend fun probeNow(channelId: String, modeOverride: String? = null): Result<String> {
        val ch = ConfigRepository.config.value.channels.firstOrNull { it.id == channelId }
            ?: return Result.failure(IllegalArgumentException("未找到通道 $channelId"))
        val state = healthStates.getOrPut(channelId) {
            StateStore.getFailoverState(channelId) ?: ChannelHealthState()
        }
        val mode = modeOverride?.uppercase()?.ifBlank { null } ?: state.probeMode.ifBlank { "LIGHT_PING" }
        state.lastProbedAt = System.currentTimeMillis()
        val res = ChannelSender.probe(ch, mode)
        if (res.isSuccess) {
            if (state.inFailover) {
                state.consecutiveProbeSuccess += 1
                if (state.consecutiveProbeSuccess >= state.recoverSuccessThreshold.coerceAtLeast(1)) {
                    recoverToPrimary(ch, state)
                } else {
                    StateStore.saveFailoverState(channelId, state)
                }
            }
        } else {
            state.consecutiveProbeSuccess = 0
            state.lastError = res.exceptionOrNull()?.message?.take(180) ?: "探活失败"
            StateStore.saveFailoverState(channelId, state)
        }
        return res
    }

    private suspend fun recoverToPrimary(ch: ChannelConfig, state: ChannelHealthState) {
        state.inFailover = false
        state.lastError = ""
        state.consecutiveProbeSuccess = 0
        StateStore.saveFailoverState(ch.id, state)
        probeJobs.remove(ch.id)?.cancel()
        ConfigRepository.addLog(
            LogEntry(
                category = "WATCHDOG",
                title = "主用通道探活恢复",
                detail = "主用通道(${ch.name})已通过探活检测，转发已自动切回主用",
                success = true
            )
        )
        if (state.notifyOnRecover) {
            ChannelSender.send(ch, "彼信通道恢复通知", "主用通道（${ch.name}）已通过探活检测，转发已自动切回主用。", allowEnqueueRetry = false)
        }
    }

    private fun startProbeJob(
        primaryId: String,
        intervalSec: Int,
        probeMode: String,
        threshold: Int,
        notifyOnRecover: Boolean
    ) {
        if (probeJobs[primaryId]?.isActive == true) return
        val baseIntervalMs = intervalSec.coerceIn(15, 300) * 1000L
        probeJobs[primaryId] = routerScope.launch {
            var currentDelayMs = baseIntervalMs
            while (isActive) {
                delay(currentDelayMs)
                val state = healthStates[primaryId] ?: break
                if (!state.inFailover) break
                val ch = ConfigRepository.config.value.channels.firstOrNull { it.id == primaryId && it.enabled } ?: break
                if (!isNetworkOnline()) continue

                state.lastProbedAt = System.currentTimeMillis()
                val res = ChannelSender.probe(ch, probeMode)
                if (res.isSuccess) {
                    state.consecutiveProbeSuccess += 1
                    currentDelayMs = baseIntervalMs
                    if (state.consecutiveProbeSuccess >= threshold.coerceAtLeast(1)) {
                        state.notifyOnRecover = notifyOnRecover
                        recoverToPrimary(ch, state)
                        break
                    } else {
                        StateStore.saveFailoverState(primaryId, state)
                    }
                } else {
                    state.consecutiveProbeSuccess = 0
                    state.lastError = res.exceptionOrNull()?.message?.take(180) ?: "探活失败"
                    StateStore.saveFailoverState(primaryId, state)
                    AppLogger.warn("FailoverProbe", "E4099", "Probe failed for ${ch.name}: ${state.lastError}")
                    // Gentle exponential backoff up to 300s
                    currentDelayMs = (currentDelayMs * 3 / 2).coerceAtMost(300_000L)
                }
            }
            probeJobs.remove(primaryId)
        }
    }

    private fun parseIds(raw: String): List<String> =
        raw.split(Regex("""[,;，；\s]+""")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}
