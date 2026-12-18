package com.afarmessage.app.service

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.afarmessage.app.R
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.engine.ChannelSender
import com.afarmessage.app.model.LogEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.RandomAccessFile

data class RuntimeStatusSnapshot(
    val uptimeFormatted: String,
    val availMemMb: Long,
    val totalMemMb: Long,
    val cpuPercent: Int,
    val pressureScore: Int,
    val pressureLabel: String,
    val minPressure: Int,
    val maxPressure: Int
)

object RuntimeMetrics {
    val serviceStartTimeMs: Long = System.currentTimeMillis()
    private var minPressureSeen = 100
    private var maxPressureSeen = 0
    private var lastProcCpuMs = 0L
    private var lastWallMs = 0L

    fun sample(context: Context): RuntimeStatusSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val availMb = mi.availMem / (1024 * 1024)
        val totalMb = (mi.totalMem / (1024 * 1024)).coerceAtLeast(1)
        val memUsedPct = (((totalMb - availMb) * 100) / totalMb).toInt().coerceIn(0, 100)

        val cpuPct = estimateCpuPercent()
        val pressure = ((memUsedPct * 0.55) + (cpuPct * 0.45)).toInt().coerceIn(1, 100)
        if (pressure < minPressureSeen) minPressureSeen = pressure
        if (pressure > maxPressureSeen) maxPressureSeen = pressure

        val label = when {
            pressure < 45 -> "流畅 ($pressure%)"
            pressure < 75 -> "适中 ($pressure%)"
            else -> "较高 ($pressure%)"
        }

        return RuntimeStatusSnapshot(
            uptimeFormatted = formatDuration(System.currentTimeMillis() - serviceStartTimeMs),
            availMemMb = availMb,
            totalMemMb = totalMb,
            cpuPercent = cpuPct,
            pressureScore = pressure,
            pressureLabel = label,
            minPressure = minPressureSeen.coerceAtMost(pressure),
            maxPressure = maxPressureSeen.coerceAtLeast(pressure)
        )
    }

    private fun estimateCpuPercent(): Int {
        // Safe Android 7~16 CPU estimation (tries /proc/stat, falls back to app thread CPU time)
        runCatching {
            RandomAccessFile("/proc/stat", "r").use { raf ->
                val toks = raf.readLine().split(Regex("\\s+"))
                if (toks.size >= 5) {
                    val idle = toks[4].toLong()
                    val total = toks.drop(1).take(7).sumOf { it.toLongOrNull() ?: 0L }.coerceAtLeast(1)
                    return (((total - idle) * 100) / total).toInt().coerceIn(1, 100)
                }
            }
        }
        val nowWall = SystemClock.elapsedRealtime()
        val nowCpu = Debug.threadCpuTimeNanos() / 1_000_000L
        val pct = if (lastWallMs > 0 && nowWall > lastWallMs) {
            (((nowCpu - lastProcCpuMs) * 100) / (nowWall - lastWallMs)).toInt().coerceIn(1, 99)
        } else 6
        lastWallMs = nowWall
        lastProcCpuMs = nowCpu
        return pct
    }

    fun formatDuration(ms: Long): String {
        val sec = (ms / 1000).coerceAtLeast(0)
        val d = sec / 86400
        val h = (sec % 86400) / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return buildString {
            if (d > 0) append("${d}天 ")
            if (h > 0 || d > 0) append("${h}时 ")
            append("${m}分 ${s}秒")
        }
    }

    fun buildReportText(context: Context, periodTitle: String): String {
        val snap = sample(context)
        val cfg = ConfigRepository.config.value
        val sb = StringBuilder()
        sb.appendLine("【彼信 · $periodTitle】")
        sb.appendLine("设备总运行时间：${snap.uptimeFormatted}")
        sb.appendLine("系统剩余内存：${snap.availMemMb} MB / ${snap.totalMemMb} MB")
        sb.appendLine("服务性能压力：当前 ${snap.pressureScore}%（峰值 ${snap.maxPressure}% / 最低 ${snap.minPressure}%）")
        sb.appendLine()
        sb.appendLine("通道发送统计：")
        if (cfg.channels.isEmpty()) {
            sb.appendLine("  暂无通道")
        } else {
            cfg.channels.forEach { ch ->
                val cnt = cfg.channelSendCounts[ch.id] ?: 0
                sb.appendLine("  • ${ch.name}：已发送 $cnt 次")
            }
        }
        sb.appendLine()
        sb.appendLine("卡片触发统计：")
        if (cfg.flows.isEmpty()) {
            sb.appendLine("  暂无卡片")
        } else {
            cfg.flows.sortedBy { it.ruleOrder }.forEach { f ->
                sb.appendLine("  • #${f.ruleOrder} ${f.name}：已触发 ${f.todayCount} 次")
            }
        }
        sb.append("\n—— 来自彼信的悄悄话")
        return sb.toString()
    }

    suspend fun deliverReport(context: Context, periodTitle: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = ConfigRepository.config.value
            val rc = cfg.reportConfig
            val body = buildReportText(context, periodTitle)
            val results = mutableListOf<String>()

            if (rc.deliveryMode == "LOCAL" || rc.deliveryMode == "BOTH") {
                showLocalReportNotification(context, "彼信 · $periodTitle", body)
                results.add("本地通知已发送")
            }
            if (rc.deliveryMode == "REMOTE" || rc.deliveryMode == "BOTH") {
                val ch = cfg.channels.firstOrNull { it.id == rc.channelId }
                    ?: cfg.channels.firstOrNull { it.enabled }
                if (ch != null) {
                    val r = ChannelSender.send(ch, "彼信 · $periodTitle", body)
                    if (r.isSuccess) results.add("远程(${ch.name})已发送")
                    else results.add("远程失败: ${r.exceptionOrNull()?.message}")
                } else {
                    results.add("未找到可用远程通道")
                }
            }
            ConfigRepository.addLog(LogEntry(category = "SYSTEM", title = "$periodTitle 已生成", detail = results.joinToString(" | "), success = true))
            results.joinToString(" | ")
        }
    }

    private fun showLocalReportNotification(context: Context, title: String, body: String) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val cid = "afarmessage_reports"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(cid, "彼信运行报告", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val n = NotificationCompat.Builder(context, cid)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body.lines().take(2).joinToString(" "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()
        nm.notify(2002, n)
    }
}
