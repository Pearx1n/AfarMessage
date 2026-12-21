package com.afarmessage.app.service

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.afarmessage.app.BuildConfig
import com.afarmessage.app.engine.ChannelSender
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File

data class GithubReleaseInfo(
    val tagName: String,
    val changelog: String,
    val apkUrl: String,
    val hasUpdate: Boolean
)

object GithubUpdater {

    /** Hardcoded immutable official GitHub Releases source — do not allow external override. */
    const val OFFICIAL_REPO = "Pearx1n/AfarMessage"
    const val OFFICIAL_RELEASES_API = "https://api.github.com/repos/$OFFICIAL_REPO/releases/latest"

    suspend fun checkLatest(mirrorPrefix: String = ""): Result<GithubReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val apiUrl = OFFICIAL_RELEASES_API
            val req = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "AfarMessage/${BuildConfig.VERSION_NAME}")
                .build()
            ChannelSender.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("GitHub API HTTP ${resp.code}")
                val root = JsonParser.parseString(resp.body?.string().orEmpty()).asJsonObject
                val tag = root.get("tag_name")?.asString.orEmpty()
                val body = root.get("body")?.asString.orEmpty()
                var apkUrl = ""
                root.getAsJsonArray("assets")?.forEach { el ->
                    val obj = el.asJsonObject
                    val name = obj.get("name")?.asString.orEmpty()
                    if (name.endsWith(".apk", ignoreCase = true) && apkUrl.isBlank()) {
                        apkUrl = obj.get("browser_download_url")?.asString.orEmpty()
                    }
                }
                if (mirrorPrefix.isNotBlank() && apkUrl.isNotBlank()) {
                    apkUrl = mirrorPrefix.trimEnd('/') + "/" + apkUrl
                }
                val hasUpdate = isNewerVersion(tag, BuildConfig.VERSION_NAME)
                GithubReleaseInfo(tag, body, apkUrl, hasUpdate)
            }
        }
    }

    /** Semantic version comparison: returns true only when remote > local (e.g. 2.0.2 > 2.0.1; 1.9.1 > 2.0.1 is false). */
    fun isNewerVersion(remote: String, local: String): Boolean {
        val rParts = parseVersionSegments(remote)
        val lParts = parseVersionSegments(local)
        if (rParts.isEmpty()) return false
        val len = maxOf(rParts.size, lParts.size)
        for (i in 0 until len) {
            val rv = rParts.getOrElse(i) { 0 }
            val lv = lParts.getOrElse(i) { 0 }
            if (rv != lv) return rv > lv
        }
        return false
    }

    private fun parseVersionSegments(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.').map { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
    }

    suspend fun downloadAndInstall(context: Context, apkUrl: String): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(apkUrl.isNotBlank()) { "Release 中未找到 APK 下载链接" }
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val outFile = File(dir, "AfarMessage-update.apk")
            val req = Request.Builder().url(apkUrl).build()
            ChannelSender.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("下载失败 HTTP ${resp.code}")
                resp.body?.byteStream()?.use { input ->
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
            outFile
        }
    }
}
