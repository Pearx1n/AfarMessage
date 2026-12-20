package com.afarmessage.app.service

import android.content.Context
import android.os.Build
import com.afarmessage.app.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Rolling local diagnostic logger (`afarmessage_syslog.log`, max 2 MB + 1 `.bak`).
 * Automatically masks passwords, tokens, secrets, webhook keys and Bark device keys before writing/exporting.
 */
object AppLogger {
    private const val LOG_FILE_NAME = "afarmessage_syslog.log"
    private const val BACKUP_FILE_NAME = "afarmessage_syslog.log.bak"
    private const val MAX_BYTES = 2L * 1024L * 1024L

    private lateinit var appContext: Context
    private val lock = Any()
    private val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

    private val maskPatterns = listOf(
        Regex("""(https?://api\.day\.app/)([A-Za-z0-9_-]{6,})""", RegexOption.IGNORE_CASE) to "$1***MASKED***",
        Regex("""(key=|access_token=|token=|secret=|sendKey=)([^&\s"']+)""", RegexOption.IGNORE_CASE) to "$1***MASKED***",
        Regex("""("?(?:password|pwd|token|secret|sendKey|webhook|authorization)"?\s*[:=]\s*"?)([^",\s}]+)""", RegexOption.IGNORE_CASE) to "$1***MASKED***",
        Regex("""(bot)(\d{6,}:[A-Za-z0-9_-]{12,})""", RegexOption.IGNORE_CASE) to "$1***MASKED***"
    )

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun info(tag: String, msg: String) = write("INFO", tag, "", msg)
    fun warn(tag: String, code: String, msg: String) = write("WARN", tag, code, msg)
    fun error(tag: String, code: String, msg: String, t: Throwable? = null) {
        val stack = t?.let { "\n  ${it::class.java.simpleName}: ${it.message}" }.orEmpty()
        write("ERROR", tag, code, "$msg$stack")
    }

    fun maskSecrets(raw: String): String {
        var out = raw
        for ((rx, rep) in maskPatterns) {
            out = rx.replace(out, rep)
        }
        return out
    }

    private fun write(level: String, tag: String, code: String, rawMsg: String) {
        if (!::appContext.isInitialized) return
        val safeMsg = maskSecrets(rawMsg)
        val ts = synchronized(timeFmt) { timeFmt.format(Date()) }
        val codePart = if (code.isNotBlank()) " [$code]" else ""
        val line = "$ts $level/$tag$codePart: $safeMsg\n"
        synchronized(lock) {
            runCatching {
                val file = File(appContext.filesDir, LOG_FILE_NAME)
                if (file.exists() && file.length() > MAX_BYTES) {
                    val bak = File(appContext.filesDir, BACKUP_FILE_NAME)
                    if (bak.exists()) bak.delete()
                    file.renameTo(bak)
                }
                file.appendText(line, Charsets.UTF_8)
            }
        }
    }

    fun buildExportPayload(context: Context): String {
        val sb = StringBuilder()
        sb.appendLine("================ AfarMessage Diagnostic Log ================")
        sb.appendLine("ExportedAt : ${synchronized(timeFmt) { timeFmt.format(Date()) }}")
        sb.appendLine("AppVersion : ${BuildConfig.VERSION_NAME} (code=${BuildConfig.VERSION_CODE})")
        sb.appendLine("Android    : ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("Device     : ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("---------------- Permission Snapshot ----------------")
        runCatching {
            PermissionChecker.inspectAll(context).forEach { p ->
                sb.appendLine("  [${if (p.granted) "OK" else if (p.required) "MISSING" else "OPT"}] ${p.title}: ${p.statusText}")
            }
        }
        sb.appendLine("---------------- System Log Tail ----------------")
        synchronized(lock) {
            val bak = File(context.filesDir, BACKUP_FILE_NAME)
            val cur = File(context.filesDir, LOG_FILE_NAME)
            if (bak.exists()) {
                sb.appendLine("--- previous log (.bak) ---")
                sb.append(maskSecrets(bak.readText(Charsets.UTF_8).takeLast(120_000)))
            }
            if (cur.exists()) {
                sb.appendLine("--- current log ---")
                sb.append(maskSecrets(cur.readText(Charsets.UTF_8).takeLast(300_000)))
            } else {
                sb.appendLine("(no log entries yet)")
            }
        }
        return sb.toString()
    }
}
