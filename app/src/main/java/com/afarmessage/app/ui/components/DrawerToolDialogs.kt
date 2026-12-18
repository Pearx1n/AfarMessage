package com.afarmessage.app.ui.components

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.model.*
import com.afarmessage.app.service.LanDeviceInfo
import com.afarmessage.app.service.LanScanner
import com.afarmessage.app.service.PickedRegionResult
import com.afarmessage.app.service.RegionOverlayController
import com.afarmessage.app.service.RuntimeMetrics
import com.afarmessage.app.service.WolService
import com.afarmessage.app.ui.theme.LocalEnteColors
import kotlinx.coroutines.launch

@Composable
fun WolManagerDialog(config: AppConfig, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalEnteColors.current
    val scope = rememberCoroutineScope()
    val liveCfg by ConfigRepository.config.collectAsState()
    var name by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    var bcast by remember { mutableStateOf(LanScanner.detectLocalSubnet().second) }
    var hostIp by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("已保存设备置顶显示；支持局域网扫描一键添加") }

    var scanning by remember { mutableStateOf(false) }
    var scanProgress by remember { mutableStateOf(0) }
    var discovered by remember { mutableStateOf<List<LanDeviceInfo>>(emptyList()) }
    var pendingSaveDevice by remember { mutableStateOf<LanDeviceInfo?>(null) }

    fun iconForDevType(type: String) = when {
        type.contains("NAS") || type.contains("飞牛") -> Icons.Default.Storage
        type.contains("Windows") -> Icons.Default.Computer
        type.contains("路由") -> Icons.Default.Router
        else -> Icons.Default.Dns
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = { Text("⚡ 局域网扫描 & 设备唤醒 (WoL)", color = c.textPrimary, fontSize = 15.sp) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(status, fontSize = 11.sp, color = c.green)

                // Saved WoL devices ALWAYS shown right at the top!
                Text("已保存的唤醒设备 (${liveCfg.wolDevices.size})：", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                if (liveCfg.wolDevices.isEmpty()) {
                    Text("暂无已保存设备，请点击下方扫描或手动添加。", fontSize = 11.sp, color = c.textSecondary)
                }
                liveCfg.wolDevices.forEachIndexed { idx, dev ->
                    Surface(shape = RoundedCornerShape(12.dp), color = c.bg, border = BorderStroke(1.dp, c.green.copy(alpha = 0.4f))) {
                        Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(iconForDevType(dev.name), contentDescription = null, tint = c.green, modifier = Modifier.size(20.dp))
                                Column {
                                    Text("#${idx + 1} ${dev.name}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                                    Text("${dev.mac} ${if (dev.hostIp.isNotBlank()) "· ${dev.hostIp}" else ""}", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                                }
                            }
                            Row {
                                TextButton(onClick = {
                                    status = "正在广播唤醒 ${dev.name}..."
                                    scope.launch {
                                        val r = WolService.wake(dev.mac, dev.broadcastIp, dev.port)
                                        if (r.isSuccess && dev.hostIp.isNotBlank()) {
                                            val online = WolService.pingHost(dev.hostIp)
                                            status = "${r.getOrNull()} | Ping: ${if (online) "✓ 在线" else "启动中"}"
                                        } else {
                                            status = r.getOrElse { "× 失败: ${it.message}" }
                                        }
                                    }
                                }) { Text("唤醒", color = c.green, fontSize = 12.sp) }
                                IconButton(onClick = {
                                    ConfigRepository.updateConfig { it.copy(wolDevices = it.wolDevices.filterNot { d -> d.id == dev.id }) }
                                }) { Icon(Icons.Default.Delete, contentDescription = "删除", tint = c.danger, modifier = Modifier.size(16.dp)) }
                            }
                        }
                    }
                }

                HorizontalDivider(color = c.border)

                // fnOS-style LAN Subnet Scanner Button & Results
                Button(
                    enabled = !scanning,
                    onClick = {
                        scanning = true
                        scanProgress = 0
                        discovered = emptyList()
                        val (prefix, _) = LanScanner.detectLocalSubnet()
                        status = "正在扫描 $prefix.1 ~ 254 (TCP/NetBIOS/ARP)..."
                        scope.launch {
                            val list = LanScanner.scanSubnet { scanned, found ->
                                scanProgress = scanned
                                status = "扫描进度 $scanned/254 · 已发现 $found 台在线设备"
                            }
                            discovered = list
                            scanning = false
                            status = "扫描完成：共发现 ${list.size} 台局域网设备"
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (scanning) "扫描中 ($scanProgress/254)..." else "🔍 扫描当前局域网设备")
                }

                if (scanning) {
                    LinearProgressIndicator(progress = { (scanProgress / 254f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                }

                if (discovered.isNotEmpty()) {
                    Text("局域网发现设备 (${discovered.size})：", fontSize = 11.sp, color = c.textSecondary)
                    discovered.forEachIndexed { idx, d ->
                        Surface(shape = RoundedCornerShape(10.dp), color = c.bg, border = BorderStroke(1.dp, c.border)) {
                            Row(Modifier.fillMaxWidth().padding(9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(iconForDevType(d.deviceType), contentDescription = null, tint = c.blue, modifier = Modifier.size(18.dp))
                                    Column {
                                        Text("#${idx + 1} ${d.hostname} · ${d.deviceType}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                                        Text(
                                            "${d.ip}${if (d.mac.isNotBlank()) " · ${d.mac}" else " · 点填入补MAC"}${if (d.openPorts.isNotEmpty()) " · 端口:${d.openPorts.joinToString(",")}" else ""}",
                                            fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary
                                        )
                                    }
                                }
                                TextButton(onClick = {
                                    if (d.mac.isNotBlank()) {
                                        ConfigRepository.updateConfig { it.copy(wolDevices = it.wolDevices + WolDevice(name = d.hostname, mac = d.mac, broadcastIp = d.broadcastIp, hostIp = d.ip)) }
                                        status = "✓ 已直接保存到顶部列表：${d.hostname} (${d.mac})"
                                        Toast.makeText(ctx, "✓ 已保存「${d.hostname}」", Toast.LENGTH_SHORT).show()
                                    } else {
                                        pendingSaveDevice = d
                                    }
                                }) { Text(if (d.mac.isNotBlank()) "+ 保存" else "填入", color = c.green, fontSize = 11.sp) }
                            }
                        }
                    }
                }

                HorizontalDivider(color = c.border)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("设备名称 (如 飞牛NAS / 办公电脑)") }, singleLine = true)
                OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text("MAC 地址 (AA:BB:CC:DD:EE:FF)") }, singleLine = true)
                OutlinedTextField(value = hostIp, onValueChange = { hostIp = it }, label = { Text("局域网 IP (用于 Ping 检测)") }, singleLine = true)
                OutlinedTextField(value = bcast, onValueChange = { bcast = it }, label = { Text("子网广播地址") }, singleLine = true)
                Button(onClick = {
                    if (name.isNotBlank() && mac.isNotBlank()) {
                        ConfigRepository.updateConfig { it.copy(wolDevices = it.wolDevices + WolDevice(name = name.trim(), mac = mac.trim(), broadcastIp = bcast.trim(), hostIp = hostIp.trim())) }
                        status = "✓ 已添加到顶部唤醒列表：${name.trim()}"
                        name = ""; mac = ""; hostIp = ""
                    } else {
                        Toast.makeText(ctx, "请填写设备名称和 MAC 地址", Toast.LENGTH_SHORT).show()
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("+ 保存到唤醒列表") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    )

    // Pop-up MAC completion dialog when tapping "填入" on a discovered LAN device!
    pendingSaveDevice?.let { d ->
        var devName by remember(d) { mutableStateOf(d.hostname) }
        var devMac by remember(d) { mutableStateOf(d.mac) }
        AlertDialog(
            onDismissRequest = { pendingSaveDevice = null },
            containerColor = c.card,
            title = { Text("添加到唤醒列表 · ${d.ip}", color = c.textPrimary, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Android 11+ 系统限制读取非 Windows 设备的 ARP MAC，请补填 MAC 地址后一键保存：", fontSize = 11.sp, color = c.textSecondary)
                    OutlinedTextField(value = devName, onValueChange = { devName = it }, label = { Text("设备名称") }, singleLine = true)
                    OutlinedTextField(value = devMac, onValueChange = { devMac = it }, label = { Text("MAC 地址 (AA:BB:CC:DD:EE:FF)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (devMac.isNotBlank()) {
                        ConfigRepository.updateConfig { it.copy(wolDevices = it.wolDevices + WolDevice(name = devName.ifBlank { d.ip }, mac = devMac.trim(), broadcastIp = d.broadcastIp, hostIp = d.ip)) }
                        status = "✓ 已保存到顶部唤醒列表：$devName"
                        pendingSaveDevice = null
                    } else {
                        Toast.makeText(ctx, "请填写 MAC 地址", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("✓ 保存设备", color = c.green) }
            },
            dismissButton = { TextButton(onClick = { pendingSaveDevice = null }) { Text("取消") } }
        )
    }
}

@Composable
fun ScreenWatchDialog(
    config: AppConfig,
    pickedRegion: PickedRegionResult? = null,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalEnteColors.current
    val liveCfg by ConfigRepository.config.collectAsState()

    var editingId by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf("") }
    var watchText by remember { mutableStateOf(true) }
    var watchColor by remember { mutableStateOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) }
    var watchPos by remember { mutableStateOf(false) }
    var chId by remember { mutableStateOf(liveCfg.channels.firstOrNull { it.enabled }?.id.orEmpty()) }
    var localRegion by remember(pickedRegion) { mutableStateOf(pickedRegion) }

    val regionDesc = if (localRegion == null || localRegion!!.fullScreen) {
        "当前区域：全屏 (0,0 → 1,1)"
    } else {
        val r = localRegion!!
        "已框选：(${"%.2f".format(r.leftRatio)}, ${"%.2f".format(r.topRatio)}) → (${"%.2f".format(r.rightRatio)}, ${"%.2f".format(r.bottomRatio)})" +
            if (r.targetPackage.isNotBlank()) "\n目标应用：${r.targetPackage}" else ""
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = { Text("🗿 123木头人 (跨App区域变化监控)", color = c.textPrimary, fontSize = 15.sp) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Saved rules shown cleanly at top & CLICKABLE TO EDIT!
                if (liveCfg.screenWatches.isNotEmpty()) {
                    Text("已保存的 123木头人 规则（点击可编辑调整）：", fontSize = 11.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                    liveCfg.screenWatches.forEach { rule ->
                        val isEditing = editingId == rule.id
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.bg,
                            border = BorderStroke(1.dp, if (isEditing) c.green else c.border),
                            onClick = {
                                editingId = rule.id
                                name = rule.name
                                regex = rule.matchRegex
                                watchText = rule.watchText
                                watchColor = rule.watchColor
                                watchPos = rule.watchPosition
                                chId = rule.channelId
                                localRegion = PickedRegionResult(rule.fullScreen, rule.leftRatio, rule.topRatio, rule.rightRatio, rule.bottomRatio, rule.targetPackage)
                            }
                        ) {
                            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text("${if (isEditing) "✎ " else ""}${rule.name}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                                    val dims = listOfNotNull(if (rule.watchText) "文本" else null, if (rule.watchColor) "颜色" else null, if (rule.watchPosition) "位置" else null).joinToString("/")
                                    Text("${if (rule.fullScreen) "全屏" else "框选"} · $dims · 值:${rule.lastValue.ifBlank { "-" }} ${rule.lastColorHex}", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = c.textSecondary)
                                }
                                Switch(checked = rule.enabled, onCheckedChange = { on ->
                                    ConfigRepository.updateConfig { it.copy(screenWatches = it.screenWatches.map { r -> if (r.id == rule.id) r.copy(enabled = on) else r }) }
                                })
                                IconButton(onClick = {
                                    ConfigRepository.updateConfig { it.copy(screenWatches = it.screenWatches.filterNot { r -> r.id == rule.id }) }
                                    if (editingId == rule.id) editingId = null
                                }) { Icon(Icons.Default.Delete, contentDescription = "删除", tint = c.danger, modifier = Modifier.size(16.dp)) }
                            }
                        }
                    }
                    HorizontalDivider(color = c.border)
                }

                Text(if (editingId != null) "正在编辑规则（修改完点下方保存）：" else "新建 123木头人 规则（每 5 秒自动检测变化）：", fontSize = 11.sp, color = c.textSecondary)

                Button(
                    onClick = {
                        if (!Settings.canDrawOverlays(ctx)) {
                            Toast.makeText(ctx, "请先开启「悬浮窗」权限以在别的 App 上划框", Toast.LENGTH_LONG).show()
                            ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        } else {
                            onDismiss()
                            RegionOverlayController.startGuidedPick(ctx)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("🎯 切到目标 App 划框选区域") }

                Surface(shape = RoundedCornerShape(10.dp), color = c.bg, border = BorderStroke(1.dp, c.green.copy(alpha = 0.4f))) {
                    Text(regionDesc, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = c.green, modifier = Modifier.padding(10.dp))
                }

                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = watchText, onClick = { watchText = !watchText }, label = { Text("数值/文本", fontSize = 11.sp) })
                    FilterChip(selected = watchColor, onClick = { watchColor = !watchColor }, label = { Text("区域颜色(A11+)", fontSize = 11.sp) })
                    FilterChip(selected = watchPos, onClick = { watchPos = !watchPos }, label = { Text("位置坐标", fontSize = 11.sp) })
                }

                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("规则名称 (如 价格监控)") }, singleLine = true)
                OutlinedTextField(value = regex, onValueChange = { regex = it }, label = { Text("提取正则 (留空监控区域内全部文字)") }, singleLine = true)

                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    liveCfg.channels.forEach { ch ->
                        FilterChip(selected = chId == ch.id, onClick = { chId = ch.id }, label = { Text(ch.name, fontSize = 11.sp) })
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val ruleName = name.ifBlank { "123木头人 ${liveCfg.screenWatches.size + 1}" }
                            val pr = localRegion
                            val built = ScreenWatchRule(
                                id = editingId ?: java.util.UUID.randomUUID().toString().take(8),
                                name = ruleName,
                                enabled = true,
                                targetPackage = pr?.targetPackage.orEmpty(),
                                fullScreen = pr?.fullScreen ?: true,
                                leftRatio = pr?.leftRatio ?: 0f,
                                topRatio = pr?.topRatio ?: 0f,
                                rightRatio = pr?.rightRatio ?: 1f,
                                bottomRatio = pr?.bottomRatio ?: 1f,
                                watchText = watchText,
                                watchColor = watchColor,
                                watchPosition = watchPos,
                                matchRegex = regex.trim(),
                                channelId = chId
                            )
                            ConfigRepository.updateConfig { cfg ->
                                val exists = cfg.screenWatches.any { it.id == built.id }
                                cfg.copy(screenWatches = if (exists) cfg.screenWatches.map { if (it.id == built.id) built else it } else cfg.screenWatches + built)
                            }
                            editingId = null; name = ""; regex = ""
                            Toast.makeText(ctx, "✓ 123木头人规则已保存并生效", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (editingId != null) "✓ 保存修改" else "+ 保存并启用") }
                    if (editingId != null) {
                        OutlinedButton(onClick = { editingId = null; name = ""; regex = "" }) { Text("取消编辑") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    )
}

@Composable
fun ReportServiceDialog(config: AppConfig, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalEnteColors.current
    val scope = rememberCoroutineScope()
    val rc = config.reportConfig
    var daily by remember { mutableStateOf(rc.dailyEnabled) }
    var weekly by remember { mutableStateOf(rc.weeklyEnabled) }
    var monthly by remember { mutableStateOf(rc.monthlyEnabled) }
    var delivery by remember { mutableStateOf(rc.deliveryMode) }
    var chId by remember { mutableStateOf(rc.channelId) }
    var showUp by remember { mutableStateOf(rc.showUptime) }
    var showRam by remember { mutableStateOf(rc.showRam) }
    var showCpu by remember { mutableStateOf(rc.showCpu) }
    var showPre by remember { mutableStateOf(rc.showPressure) }
    var sendMsg by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = c.card,
        title = { Text("📊 运行展示 & 日/周/月报服务", color = c.textPrimary, fontSize = 15.sp) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("菜单栏实时展示项勾选：", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = showUp, onClick = { showUp = !showUp }, label = { Text("运行时间", fontSize = 11.sp) })
                    FilterChip(selected = showRam, onClick = { showRam = !showRam }, label = { Text("剩余内存", fontSize = 11.sp) })
                    FilterChip(selected = showCpu, onClick = { showCpu = !showCpu }, label = { Text("CPU", fontSize = 11.sp) })
                    FilterChip(selected = showPre, onClick = { showPre = !showPre }, label = { Text("性能压力", fontSize = 11.sp) })
                }
                HorizontalDivider(color = c.border)
                Text("定期报告开关：", fontSize = 12.sp, color = c.green, fontWeight = FontWeight.SemiBold)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("开启日报", fontSize = 13.sp, color = c.textPrimary); Switch(checked = daily, onCheckedChange = { daily = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("开启周报", fontSize = 13.sp, color = c.textPrimary); Switch(checked = weekly, onCheckedChange = { weekly = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("开启月报", fontSize = 13.sp, color = c.textPrimary); Switch(checked = monthly, onCheckedChange = { monthly = it })
                }
                Text("发送方式：", fontSize = 12.sp, color = c.textSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("LOCAL" to "本地通知", "REMOTE" to "远程推送", "BOTH" to "本地+远程").forEach { (k, lbl) ->
                        FilterChip(selected = delivery == k, onClick = { delivery = k }, label = { Text(lbl, fontSize = 11.sp) })
                    }
                }
                if (delivery != "LOCAL") {
                    Text("远程推送通道：", fontSize = 12.sp, color = c.textSecondary)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        config.channels.forEach { ch ->
                            FilterChip(selected = chId == ch.id, onClick = { chId = ch.id }, label = { Text(ch.name, fontSize = 11.sp) })
                        }
                    }
                }
                OutlinedButton(onClick = {
                    sendMsg = "正在生成并发送报告..."
                    scope.launch {
                        val r = RuntimeMetrics.deliverReport(ctx, "即时运行报告")
                        sendMsg = r.getOrElse { "× 失败: ${it.message}" }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("▶ 立即生成并发送报告预览") }
                if (sendMsg.isNotBlank()) Text(sendMsg, fontSize = 11.sp, color = c.green)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ConfigRepository.updateConfig {
                    it.copy(
                        reportConfig = ReportConfig(
                            dailyEnabled = daily,
                            weeklyEnabled = weekly,
                            monthlyEnabled = monthly,
                            deliveryMode = delivery,
                            channelId = chId,
                            showUptime = showUp,
                            showRam = showRam,
                            showCpu = showCpu,
                            showPressure = showPre
                        )
                    )
                }
                onDismiss()
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
