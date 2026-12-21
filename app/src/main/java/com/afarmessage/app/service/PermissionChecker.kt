package com.afarmessage.app.service

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.afarmessage.app.data.ConfigRepository

data class PermissionStatusItem(
    val key: String,
    val title: String,
    val subtitle: String,
    val granted: Boolean,
    val required: Boolean,
    val statusText: String
)

object PermissionChecker {

    fun inspectAll(context: Context): List<PermissionStatusItem> {
        val list = mutableListOf<PermissionStatusItem>()

        // 1. Notification Listener (Live check)
        val notifPkgEnabled = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        val notifAlive = notifPkgEnabled && AfarNotificationListener.isConnected
        list.add(
            PermissionStatusItem(
                key = "notif_listener",
                title = "通知使用权",
                subtitle = "监听企业微信及其他 App 通知",
                granted = notifAlive,
                required = true,
                statusText = when {
                    notifAlive -> "正常连接"
                    notifPkgEnabled -> "已授权但服务未连接（建议开关重连）"
                    else -> "未授权"
                }
            )
        )

        // 2. Accessibility Service: only required when user has enabled APP_FULLTEXT / SCREEN_WATCH / jsTasks!
        val cfg = ConfigRepository.config.value
        val needsA11y = cfg.flows.any {
            it.enabled && (com.afarmessage.app.model.SourceType.APP_FULLTEXT in it.allSourceTypes() ||
                com.afarmessage.app.model.SourceType.SCREEN_WATCH in it.allSourceTypes())
        } || cfg.jsTasks.any { it.enabled }
        val a11ySettingOn = isAccessibilitySettingEnabled(context)
        val a11yAlive = AfarAccessibilityService.instance != null
        list.add(
            PermissionStatusItem(
                key = "accessibility",
                title = "无障碍服务",
                subtitle = if (needsA11y) "当前有长文/盯屏/脚本任务依赖无障碍" else "按需开启（用于长文抓取、盯屏与自动脚本）",
                granted = a11yAlive,
                required = needsA11y,
                statusText = when {
                    a11yAlive -> "运行正常"
                    a11ySettingOn -> "检测到假死（开关亮但进程未连）"
                    else -> if (needsA11y) "未开启" else "未开启（按需）"
                }
            )
        )

        // 3. Battery optimization & Background running check
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)
        val bgRestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.isBackgroundRestricted
        } else false
        val bgOk = batteryIgnored && !bgRestricted
        list.add(
            PermissionStatusItem(
                key = "battery",
                title = "允许后台无限制运行",
                subtitle = "关闭电池优化并允许后台常驻",
                granted = bgOk,
                required = true,
                statusText = when {
                    bgOk -> "已允许后台运行"
                    bgRestricted -> "系统已限制后台活动"
                    else -> "受省电策略限制"
                }
            )
        )

        // 3b. Vendor AutoStart check: auto-detect on Xiaomi/Redmi MIUI via AppOps OP_AUTO_START (10008)!
        val miuiAutoStart = queryMiuiAutoStartState(context)
        val autoStartOk = miuiAutoStart ?: ConfigRepository.config.value.autoStartConfirmed
        list.add(
            PermissionStatusItem(
                key = "autostart",
                title = "应用自启动 (${Build.MANUFACTURER})",
                subtitle = if (miuiAutoStart != null) "MIUI 系统实时自动检测" else "开机自动拉起守护服务（点此直达设置）",
                granted = autoStartOk,
                required = true,
                statusText = when (miuiAutoStart) {
                    true -> "已开启自启动 (系统自动识别)"
                    false -> "未开启自启动 (点击前往开启)"
                    null -> if (autoStartOk) "已确认开启自启动" else "未确认（请点击前往开启）"
                }
            )
        )

        // 3c. Background Activity Start / Popup permission (MIUI OP 10021 / Android 10+ Overlay)
        val needsBgPopup = cfg.flows.any { f ->
            f.enabled && f.nodes.any { it.type == com.afarmessage.app.model.NodeType.ACTION_LAUNCH_APP }
        }
        val miuiBgPopup = queryMiuiOpState(context, 10021)
        val bgPopupOk = miuiBgPopup ?: Settings.canDrawOverlays(context)
        list.add(
            PermissionStatusItem(
                key = "bg_popup",
                title = "后台弹出界面 (${if (miuiBgPopup != null) "MIUI/HyperOS" else "悬浮窗"})",
                subtitle = "允许从后台自动切回彼信或唤醒目标 App",
                granted = bgPopupOk,
                required = needsBgPopup,
                statusText = when (miuiBgPopup) {
                    true -> "已允许后台弹出界面 (系统自动识别)"
                    false -> "未允许（点击前往开启「后台弹出界面」）"
                    null -> if (bgPopupOk) "已允许悬浮窗/后台切屏" else "未允许（按需开启）"
                }
            )
        )

        // 4. SMS & Phone permissions (optional)
        val smsOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        list.add(
            PermissionStatusItem(
                key = "sms",
                title = "短信读取权限",
                subtitle = "用于短信验证码与通知转发",
                granted = smsOk,
                required = false,
                statusText = if (smsOk) "已授权" else "未授权（按需开启）"
            )
        )

        val phoneOk = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        list.add(
            PermissionStatusItem(
                key = "phone",
                title = "通话状态权限",
                subtitle = "用于未接来电自动转发",
                granted = phoneOk,
                required = false,
                statusText = if (phoneOk) "已授权" else "未授权（按需开启）"
            )
        )

        // 5. Android 12+ Exact Alarm
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val exactOk = am.canScheduleExactAlarms()
            list.add(
                PermissionStatusItem(
                    key = "exact_alarm",
                    title = "精确闹钟权限 (Android 12+)",
                    subtitle = "保证每日定时签到准时触发",
                    granted = exactOk,
                    required = false,
                    statusText = if (exactOk) "已允许" else "未允许"
                )
            )
        }

        // 6. Android 13+ Post Notifications
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val postOk = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            list.add(
                PermissionStatusItem(
                    key = "post_notif",
                    title = "通知显示权限 (Android 13+)",
                    subtitle = "维持前台守护通知常驻",
                    granted = postOk,
                    required = true,
                    statusText = if (postOk) "已允许" else "未允许"
                )
            )
        }

        return list
    }

    /** Real-time MIUI/HyperOS AutoStart detection via AppOpsManager.checkOpNoThrow(10008) */
    private fun queryMiuiAutoStartState(context: Context): Boolean? = queryMiuiOpState(context, 10008)

    /** Generic real-time MIUI/HyperOS AppOps check (10008 = AutoStart, 10021 = Background Start Activity) */
    private fun queryMiuiOpState(context: Context, opCode: Int): Boolean? {
        val brand = Build.MANUFACTURER.lowercase()
        if (!brand.contains("xiaomi") && !brand.contains("redmi") && !brand.contains("poco")) return null
        return runCatching {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as android.app.AppOpsManager
            val method = appOps.javaClass.getMethod(
                "checkOpNoThrow",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java
            )
            val result = method.invoke(appOps, opCode, android.os.Process.myUid(), context.packageName) as Int
            result == android.app.AppOpsManager.MODE_ALLOWED
        }.getOrNull()
    }

    private fun isAccessibilitySettingEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val expected = "${context.packageName}/${AfarAccessibilityService::class.java.name}"
        val expectedShort = "${context.packageName}/.service.AfarAccessibilityService"
        return enabled.contains(expected) || enabled.contains(expectedShort)
    }

    fun openPermissionPage(context: Context, key: String) {
        if (key == "autostart") {
            openVendorAutoStart(context)
            return
        }
        if (key == "bg_popup") {
            openBgPopupSettings(context)
            return
        }
        val intent = when (key) {
            "notif_listener" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "battery" -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            "exact_alarm" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
            } else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        }
    }

    fun openBgPopupSettings(context: Context) {
        val brand = Build.MANUFACTURER.lowercase()
        if (brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco")) {
            val miuiIntent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                putExtra("extra_pkgname", context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(miuiIntent); true }.getOrDefault(false)) return
        }
        val overlayIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(overlayIntent); true }.getOrDefault(false)) return
        openPermissionPage(context, "app_details")
    }

    fun openVendorAutoStart(context: Context) {
        val brand = Build.MANUFACTURER.lowercase()
        val candidates = when {
            brand.contains("xiaomi") || brand.contains("redmi") -> listOf(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
            )
            brand.contains("huawei") || brand.contains("honor") -> listOf(
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
            )
            brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme") -> listOf(
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")
            )
            brand.contains("vivo") || brand.contains("iqoo") -> listOf(
                ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")
            )
            else -> emptyList()
        }
        for (cn in candidates) {
            val ok = runCatching {
                context.startActivity(Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
            if (ok) return
        }
        openPermissionPage(context, "app_details")
    }
}
