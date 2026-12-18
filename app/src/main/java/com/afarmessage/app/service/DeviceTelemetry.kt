package com.afarmessage.app.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.telephony.TelephonyManager

data class DeviceTelemetrySnapshot(
    val batteryPercent: Int,
    val isCharging: Boolean,
    val networkType: String,
    val signalQuality: String
) {
    fun formatSummary(includeBattery: Boolean, includeSignal: Boolean): String {
        val parts = mutableListOf<String>()
        if (includeBattery) {
            parts.add("电量 ${batteryPercent}%${if (isCharging) "(充电中)" else ""}")
        }
        if (includeSignal) {
            parts.add("$networkType · $signalQuality")
        }
        return if (parts.isEmpty()) "" else "设备状态：${parts.joinToString(" | ")}"
    }
}

object DeviceTelemetry {

    fun capture(context: Context): DeviceTelemetrySnapshot {
        val (pct, charging) = readBattery(context)
        val (netType, sig) = readNetworkAndSignal(context)
        return DeviceTelemetrySnapshot(pct, charging, netType, sig)
    }

    private fun readBattery(context: Context): Pair<Int, Boolean> {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return -1 to false
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100) / scale else -1
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return pct to charging
    }

    private fun readNetworkAndSignal(context: Context): Pair<String, String> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "未知网络" to "信号未知"
        val active = cm.activeNetwork
        val caps = if (active != null) cm.getNetworkCapabilities(active) else null

        if (caps == null) return "无网络" to "离线"

        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            val rssi = runCatching {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                wm.connectionInfo?.rssi ?: -127
            }.getOrDefault(-127)
            val quality = when {
                rssi == -127 -> "已连接"
                rssi >= -55 -> "信号极佳 (${rssi}dBm)"
                rssi >= -70 -> "信号良好 (${rssi}dBm)"
                rssi >= -82 -> "信号一般 (${rssi}dBm)"
                else -> "信号较弱 (${rssi}dBm)"
            }
            return "WiFi" to quality
        }

        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            val level = runCatching {
                val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    tm.signalStrength?.level ?: -1
                } else -1
            }.getOrDefault(-1)
            val quality = when (level) {
                4 -> "信号满格 (4/4)"
                3 -> "信号良好 (3/4)"
                2 -> "信号一般 (2/4)"
                1 -> "信号较弱 (1/4)"
                0 -> "信号极弱 (0/4)"
                else -> "移动数据在线"
            }
            return "蜂窝网络" to quality
        }

        return "其他网络" to "在线"
    }
}
