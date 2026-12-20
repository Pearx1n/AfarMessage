package com.afarmessage.app.ui

import android.Manifest
import android.app.ActivityManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.service.KeepAliveService
import com.afarmessage.app.ui.screens.MainScreen
import com.afarmessage.app.ui.theme.AfarMessageTheme
import com.afarmessage.app.web.LanWebServer

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.afarmessage.app.service.LocaleHelper.wrapContext(newBase))
    }

    private var pendingCardExportPayload: String = ""

    // Global config export (.afarm)
    private val exportConfigLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(ConfigRepository.exportJson(maskSecrets = false).toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, "✓ 全局配置已导出 (.afarm)", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "导出失败: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    // Global config import (.afarm)
    private val importConfigLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val json = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val res = ConfigRepository.importJson(json)
            if (res.isSuccess) {
                Toast.makeText(this, "✓ 全局配置 (.afarm) 已导入生效", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "导入失败: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
            }
        }.onFailure {
            Toast.makeText(this, "读取文件失败: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    // Single card export (.afarc)
    private val exportCardLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri == null || pendingCardExportPayload.isBlank()) return@registerForActivityResult
        runCatching {
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(pendingCardExportPayload.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, "✓ 卡片已导出 (.afarc)", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "卡片导出失败: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    // Single card import (.afarc)
    private val importCardLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val json = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val res = ConfigRepository.importCard(json)
            if (res.isSuccess) {
                Toast.makeText(this, "✓ ${res.getOrThrow()}", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "卡片导入失败: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
            }
        }.onFailure {
            Toast.makeText(this, "读取卡片失败: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    // Diagnostic log export (.log)
    private val exportDiagLogLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val payload = com.afarmessage.app.service.AppLogger.buildExportPayload(this)
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
            }
            Toast.makeText(this, "✓ 脱敏运行日志已导出 (.log)", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "导出日志失败: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private val runtimePermLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        Toast.makeText(this, "权限请求已处理", Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KeepAliveService.start(this)
        val cfg = ConfigRepository.config.value
        if (cfg.lanWebEnabled && !LanWebServer.isRunning()) {
            LanWebServer.start(this, cfg.lanWebPort)
        }

        setContent {
            val state by ConfigRepository.config.collectAsState()
            // Apply "Hide from Recents" toggle natively while KeepAliveService stays running!
            LaunchedEffect(state.hideFromRecents) {
                runCatching {
                    val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
                    am.appTasks.forEach { it.setExcludeFromRecents(state.hideFromRecents) }
                }
            }
            AfarMessageTheme(themeMode = state.themeMode) {
                MainScreen(
                    onRequestExportConfig = { exportConfigLauncher.launch("AfarMessage-backup.afarm") },
                    onRequestImportConfig = { importConfigLauncher.launch(arrayOf("*/*")) },
                    onRequestExportCard = { suggestedName, payload ->
                        pendingCardExportPayload = payload
                        val safe = suggestedName.replace(Regex("""[^\w\u4e00-\u9fa5-]"""), "_").take(24)
                        exportCardLauncher.launch("$safe.afarc")
                    },
                    onRequestImportCard = { importCardLauncher.launch(arrayOf("*/*")) },
                    onRequestExportDiagLog = { exportDiagLogLauncher.launch("AfarMessage-diag.log") },
                    onRequestRuntimePerms = {
                        val perms = mutableListOf(
                            Manifest.permission.RECEIVE_SMS,
                            Manifest.permission.READ_SMS,
                            Manifest.permission.READ_PHONE_STATE,
                            Manifest.permission.READ_CALL_LOG
                        )
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            perms.add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        runtimePermLauncher.launch(perms.toTypedArray())
                    }
                )
            }
        }
    }
}
