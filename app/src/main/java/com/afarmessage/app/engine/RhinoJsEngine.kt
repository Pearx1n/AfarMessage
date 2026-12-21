package com.afarmessage.app.engine

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.afarmessage.app.AfarMessageApp
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.model.LogEntry
import com.afarmessage.app.service.AfarAccessibilityService
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.afarmessage.app.model.ErrorCodes
import com.afarmessage.app.service.AppLogger
import org.json.JSONObject
import org.mozilla.javascript.Context as RhinoContext
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.ScriptableObject

object RhinoJsEngine {

    private class TimeoutContext(factory: ContextFactory, val deadlineMs: Long) : RhinoContext(factory)
    private class ScriptTimeoutError : Error("[${ErrorCodes.E6002_JS_TIMEOUT}] JS 脚本执行超过 20 秒已自动熔断")

    private val timeoutFactory = object : ContextFactory() {
        override fun makeContext(): RhinoContext {
            val cx = TimeoutContext(this, System.currentTimeMillis() + 20_000L)
            cx.instructionObserverThreshold = 10_000
            return cx
        }
        override fun observeInstructionCount(cx: RhinoContext?, instructionCount: Int) {
            val tcx = cx as? TimeoutContext ?: return
            if (System.currentTimeMillis() > tcx.deadlineMs) {
                throw ScriptTimeoutError()
            }
        }
    }

    data class JsRunResult(
        val success: Boolean,
        val output: String,
        val logs: List<String>,
        val error: String = ""
    )

    fun runScript(script: String, inputText: String = "", taskName: String = "JS脚本", dryRun: Boolean = false): JsRunResult {
        val logs = mutableListOf<String>()
        val rhino = timeoutFactory.enterContext()
        return try {
            rhino.optimizationLevel = -1 // Required on Android (Dalvik/ART)
            val scope = rhino.initStandardObjects()

            val bridge = JsBridge(logs, dryRun)
            ScriptableObject.putProperty(scope, "inputText", inputText)
            ScriptableObject.putProperty(scope, "_b", RhinoContext.javaToJS(bridge, scope))

            val prelude = """
                function log(msg) { _b.log(String(msg)); }
                function sleep(ms) { _b.sleep(Number(ms)); }
                function wakeUp() { return _b.wakeUp(); }
                function launchApp(pkg) { return _b.launchApp(String(pkg)); }
                function back() { return _b.back(); }
                function home() { return _b.home(); }
                function clickText(t) { return _b.clickText(String(t)); }
                function clickTextContains(t) { return _b.clickTextContains(String(t)); }
                function clickId(id) { return _b.clickId(String(id)); }
                function clickXY(x, y) { return _b.clickXY(Number(x), Number(y)); }
                function clickRatio(rx, ry) { return _b.clickRatio(Number(rx), Number(ry)); }
                function swipeRatio(x1, y1, x2, y2, ms) { return _b.swipeRatio(Number(x1), Number(y1), Number(x2), Number(y2), Number(ms || 300)); }
                function findText(t) { return _b.findText(String(t)); }
                function httpGet(url, headersJson) { return _b.httpGet(String(url), headersJson ? String(headersJson) : "{}"); }
                function httpPostJson(url, bodyStr, headersJson) { return _b.httpPostJson(String(url), String(bodyStr), headersJson ? String(headersJson) : "{}"); }
                function wol(mac, broadcastIp) { return _b.wol(String(mac), broadcastIp ? String(broadcastIp) : "255.255.255.255"); }
                function notify(channelName, title, body) { return _b.notify(String(channelName), String(title), String(body)); }
                function kvGet(key) { return _b.kvGet(String(key)); }
                function kvSet(key, val, ttlSec) { _b.kvSet(String(key), String(val), ttlSec ? Number(ttlSec) : 0); }
                function kvDelete(key) { return _b.kvDelete(String(key)); }
                function ipInCidr(text, rules) { return _b.ipInCidr(String(text), String(rules)); }
                function extractIps(text) { return _b.extractIps(String(text)); }
            """.trimIndent()

            rhino.evaluateString(scope, prelude, "prelude.js", 1, null)
            val result = rhino.evaluateString(scope, script, "$taskName.js", 1, null)
            val outStr = if (result == null || result == RhinoContext.getUndefinedValue()) "" else RhinoContext.toString(result)
            JsRunResult(true, outStr, logs)
        } catch (e: Throwable) {
            val err = e.message ?: e.toString()
            logs.add("ERROR: $err")
            JsRunResult(false, "", logs, err)
        } finally {
            RhinoContext.exit()
        }
    }

    class JsBridge(private val logs: MutableList<String>, private val dryRun: Boolean = false) {
        private val kvNs = if (dryRun) "test:js:" else "js:"

        fun kvGet(key: String): String = com.afarmessage.app.data.StateStore.kvGet(key, kvNs)
        fun kvSet(key: String, value: String, ttlSec: Int = 0) = com.afarmessage.app.data.StateStore.kvSet(key, value, ttlSec, kvNs)
        fun kvDelete(key: String): Boolean = com.afarmessage.app.data.StateStore.kvDelete(key, kvNs)
        fun ipInCidr(text: String, rules: String): Boolean = IpCidrMatcher.matchText(text, rules).matched
        fun extractIps(text: String): String = IpCidrMatcher.extractIpTokens(text).joinToString(",")

        fun log(msg: String) {
            logs.add(msg)
        }

        fun sleep(ms: Long) {
            runCatching { Thread.sleep(ms.coerceIn(0, 60_000)) }
        }

        fun wakeUp(): Boolean = runCatching {
            val pm = AfarMessageApp.instance.getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "AfarMessage:JsWake")
            wl.acquire(5000)
            wl.release()
            true
        }.getOrDefault(false)

        fun launchApp(pkg: String): Boolean = runCatching {
            val ctx = AfarMessageApp.instance
            val intent = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            true
        }.getOrDefault(false)

        fun back(): Boolean = AfarAccessibilityService.instance?.performBack() ?: false
        fun home(): Boolean = AfarAccessibilityService.instance?.performHome() ?: false
        fun clickText(text: String): Boolean = AfarAccessibilityService.instance?.clickByText(text, exact = true) ?: false
        fun clickTextContains(text: String): Boolean = AfarAccessibilityService.instance?.clickByText(text, exact = false) ?: false
        fun clickId(resId: String): Boolean = AfarAccessibilityService.instance?.clickById(resId) ?: false
        fun clickXY(x: Float, y: Float): Boolean = AfarAccessibilityService.instance?.tapXY(x, y) ?: false
        fun clickRatio(rx: Float, ry: Float): Boolean = AfarAccessibilityService.instance?.tapRatio(rx, ry) ?: false
        fun swipeRatio(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long): Boolean =
            AfarAccessibilityService.instance?.swipeRatio(x1, y1, x2, y2, ms) ?: false
        fun findText(text: String): Boolean = AfarAccessibilityService.instance?.hasText(text) ?: false

        private fun applyHeaders(builder: Request.Builder, headersJson: String) {
            if (headersJson.isBlank() || headersJson.trim() == "{}") return
            runCatching {
                val obj = JSONObject(headersJson)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotBlank() && v.isNotBlank()) builder.header(k, v)
                }
            }
        }

        fun httpGet(url: String, headersJson: String): String = runCatching {
            val builder = Request.Builder().url(url).get()
            applyHeaders(builder, headersJson)
            ChannelSender.httpClient.newCall(builder.build()).execute().use { it.body?.string().orEmpty() }
        }.getOrElse {
            AppLogger.warn("RhinoJs", ErrorCodes.E6003_JS_HTTP_FAIL, "httpGet failed: ${it.message}")
            "ERR: ${it.message}"
        }

        fun httpPostJson(url: String, body: String, headersJson: String): String = runCatching {
            val builder = Request.Builder()
                .url(url)
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            applyHeaders(builder, headersJson)
            ChannelSender.httpClient.newCall(builder.build()).execute().use { it.body?.string().orEmpty() }
        }.getOrElse {
            AppLogger.warn("RhinoJs", ErrorCodes.E6003_JS_HTTP_FAIL, "httpPostJson failed: ${it.message}")
            "ERR: ${it.message}"
        }

        fun wol(mac: String, broadcastIp: String): Boolean {
            val res = runBlocking { com.afarmessage.app.service.WolService.wake(mac, broadcastIp) }
            logs.add(if (res.isSuccess) res.getOrDefault("WoL OK") else "WoL ERR: ${res.exceptionOrNull()?.message}")
            return res.isSuccess
        }

        fun notify(channelNameOrId: String, title: String, body: String): Boolean {
            val ch = ConfigRepository.config.value.channels.firstOrNull {
                it.id == channelNameOrId || it.name.equals(channelNameOrId, ignoreCase = true)
            } ?: return false
            val res = runBlocking { ChannelSender.send(ch, title, body) }
            ConfigRepository.addLog(
                LogEntry(
                    category = "SCRIPT",
                    title = "脚本通知 → ${ch.name}",
                    detail = if (res.isSuccess) title else (res.exceptionOrNull()?.message ?: "失败"),
                    success = res.isSuccess
                )
            )
            return res.isSuccess
        }
    }
}
