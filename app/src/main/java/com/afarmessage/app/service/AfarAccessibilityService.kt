package com.afarmessage.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.afarmessage.app.data.ConfigRepository
import com.afarmessage.app.engine.ChannelSender
import com.afarmessage.app.model.LogEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

class AfarAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        ConfigRepository.addLog(LogEntry(category = "SYSTEM", title = "无障碍服务已连接", detail = "全文抓取与自动化引擎已就绪", success = true))
        if (hadAlertedDisconnect) {
            hadAlertedDisconnect = false
            notifyRecovered("无障碍服务已重新连接恢复正常")
        }
    }

    @Volatile
    var lastUserInteractionAt: Long = 0L
        private set

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_VIEW_CLICKED || type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            if (!com.afarmessage.app.engine.AutomationLocks.fullTextMutex.isLocked) {
                lastUserInteractionAt = System.currentTimeMillis()
            }
        }
    }

    override fun onInterrupt() {
        notifyDisconnect("无障碍服务被系统中断 (onInterrupt)")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        notifyDisconnect("无障碍服务已退出 (onDestroy)")
        super.onDestroy()
    }

    private fun notifyDisconnect(reason: String) {
        val code = com.afarmessage.app.model.ErrorCodes.E1002_A11Y_DISCONNECTED
        AppLogger.warn("A11yService", code, reason)
        ConfigRepository.addLog(LogEntry(category = "WATCHDOG", title = "无障碍服务异常", detail = reason, success = false, errorCode = code))
        val wd = ConfigRepository.config.value.watchdog
        if (wd.serviceDisconnectAlert && !hadAlertedDisconnect) {
            hadAlertedDisconnect = true
            val ch = ConfigRepository.config.value.channels.firstOrNull { it.id == wd.alertChannelId }
                ?: ConfigRepository.config.value.channels.firstOrNull { it.enabled }
            if (ch != null) {
                CoroutineScope(Dispatchers.IO).launch {
                    ChannelSender.send(ch, "彼信守护告警 [$code]：无障碍断开", reason)
                }
            }
        }
    }

    private fun notifyRecovered(reason: String) {
        AppLogger.info("A11yService", reason)
        ConfigRepository.addLog(LogEntry(category = "WATCHDOG", title = "彼信守护已恢复", detail = reason, success = true))
        val wd = ConfigRepository.config.value.watchdog
        if (wd.serviceDisconnectAlert) {
            val ch = ConfigRepository.config.value.channels.firstOrNull { it.id == wd.alertChannelId }
                ?: ConfigRepository.config.value.channels.firstOrNull { it.enabled }
            if (ch != null) {
                CoroutineScope(Dispatchers.IO).launch {
                    ChannelSender.send(ch, "彼信守护已恢复", reason)
                }
            }
        }
    }

    fun currentForegroundPackage(): String = rootInActiveWindow?.packageName?.toString().orEmpty()

    /** Detect Android / MIUI ANR or "app keeps stopping" system dialog for watched packages. */
    fun detectTargetAnrOrCrashDialog(targetPackages: List<String>): Boolean {
        val root = rootInActiveWindow ?: return false
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != "android" && pkg != "com.android.systemui" && !pkg.contains("miui", true)) return false
        val texts = mutableListOf<String>()
        collectAllDialogTexts(root, texts)
        val joined = texts.joinToString(" ")
        val isCrashOrAnr = joined.contains("无响应", true) ||
            joined.contains("已停止运行", true) ||
            joined.contains("屡次停止运行", true) ||
            joined.contains("not responding", true) ||
            joined.contains("keeps stopping", true)
        if (!isCrashOrAnr) return false
        if (targetPackages.isEmpty()) return true
        // Match either package name or its app label in dialog text
        return targetPackages.any { targetPkg ->
            val label = runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(targetPkg, 0)).toString()
            }.getOrDefault("")
            joined.contains(targetPkg, true) || (label.isNotBlank() && joined.contains(label, true))
        }
    }

    fun dismissSystemCrashDialog(): Boolean {
        return clickByText("关闭应用", exact = false) ||
            clickByText("确定", exact = false) ||
            clickByText("Close app", exact = false) ||
            clickByText("OK", exact = true) ||
            performBack()
    }

    private fun collectAllDialogTexts(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        for (i in 0 until node.childCount) {
            collectAllDialogTexts(node.getChild(i), out)
        }
    }

    fun lockScreenIfSupported(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }.getOrDefault(false)
        } else false
    }

    fun readRecentTextsById(viewId: String, maxRecent: Int = 3): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val nodes = root.findAccessibilityNodeInfosByViewId(viewId)
        if (!nodes.isNullOrEmpty()) {
            return nodes.takeLast(maxRecent).mapNotNull { it.text?.toString()?.trim() }.filter { it.isNotEmpty() }
        }
        // Fallback: collect long text nodes if target app changed viewId after update
        val fallback = mutableListOf<String>()
        collectLongTexts(root, fallback)
        return fallback.takeLast(maxRecent)
    }

    private fun collectLongTexts(node: AccessibilityNodeInfo?, out: MutableList<String>) {
        if (node == null) return
        val txt = node.text?.toString()?.trim().orEmpty()
        if (txt.length >= 25) out.add(txt)
        for (i in 0 until node.childCount) {
            collectLongTexts(node.getChild(i), out)
        }
    }

    fun hasText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return !root.findAccessibilityNodeInfosByText(text).isNullOrEmpty()
    }

    fun clickByText(text: String, exact: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val list = root.findAccessibilityNodeInfosByText(text) ?: return false
        val target = list.firstOrNull { node ->
            val t = node.text?.toString().orEmpty()
            val d = node.contentDescription?.toString().orEmpty()
            if (exact) t == text || d == text else t.contains(text) || d.contains(text)
        } ?: return false
        return clickNodeOrParent(target)
    }

    fun clickById(resId: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = root.findAccessibilityNodeInfosByViewId(resId)?.firstOrNull() ?: return false
        return clickNodeOrParent(target)
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        while (cur != null) {
            if (cur.isClickable) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return tapXY(rect.exactCenterX(), rect.exactCenterY())
    }

    fun tapXY(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun tapRatio(rx: Float, ry: Float): Boolean {
        val dm = resources.displayMetrics
        return tapXY(dm.widthPixels * rx.coerceIn(0f, 1f), dm.heightPixels * ry.coerceIn(0f, 1f))
    }

    fun swipeRatio(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val dm = resources.displayMetrics
        val path = Path().apply {
            moveTo(dm.widthPixels * x1, dm.heightPixels * y1)
            lineTo(dm.widthPixels * x2, dm.heightPixels * y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs.coerceIn(80, 3000)))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    fun performBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun performHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    /** Reads all text nodes intersecting the given normalized screen region, returning Pair(text, "cx,cy") */
    fun readRegionNodes(leftR: Float, topR: Float, rightR: Float, bottomR: Float): List<Pair<String, String>> {
        val root = rootInActiveWindow ?: return emptyList()
        val dm = resources.displayMetrics
        val targetRect = Rect(
            (dm.widthPixels * leftR).toInt(),
            (dm.heightPixels * topR).toInt(),
            (dm.widthPixels * rightR).toInt(),
            (dm.heightPixels * bottomR).toInt()
        )
        val out = mutableListOf<Pair<String, String>>()
        collectRegionNodes(root, targetRect, out)
        return out
    }

    private fun collectRegionNodes(node: AccessibilityNodeInfo?, targetRect: Rect, out: MutableList<Pair<String, String>>) {
        if (node == null) return
        val txt = node.text?.toString()?.trim().orEmpty()
        if (txt.isNotEmpty()) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (Rect.intersects(r, targetRect)) {
                out.add(txt to "${r.centerX()},${r.centerY()}")
            }
        }
        for (i in 0 until node.childCount) {
            collectRegionNodes(node.getChild(i), targetRect, out)
        }
    }

    private val prevFrameSamples = java.util.concurrent.ConcurrentHashMap<String, IntArray>()

    /**
     * 青蛙盯屏 style Android 11+ (API 30+) zero-popup ROI screenshot engine:
     * Returns Pair(averageColorHex, pixelDiffPercent vs previous frame 0f..100f)
     */
    suspend fun sampleRegionVisual(ruleId: String, leftR: Float, topR: Float, rightR: Float, bottomR: Float): Pair<String, Float> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "" to 0f
        return suspendCancellableCoroutine { cont ->
            runCatching {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val res = runCatching {
                            val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            screenshot.hardwareBuffer.close()
                            if (bmp == null) return@runCatching "" to 0f
                            val x1 = (bmp.width * leftR).toInt().coerceIn(0, bmp.width - 1)
                            val y1 = (bmp.height * topR).toInt().coerceIn(0, bmp.height - 1)
                            val x2 = (bmp.width * rightR).toInt().coerceIn(x1 + 1, bmp.width)
                            val y2 = (bmp.height * bottomR).toInt().coerceIn(y1 + 1, bmp.height)
                            val grid = 12
                            val cur = IntArray(grid * grid)
                            var rSum = 0L; var gSum = 0L; var bSum = 0L
                            var idx = 0
                            for (gy in 0 until grid) {
                                val py = (y1 + ((y2 - y1) * gy) / grid).coerceIn(0, bmp.height - 1)
                                for (gx in 0 until grid) {
                                    val px = (x1 + ((x2 - x1) * gx) / grid).coerceIn(0, bmp.width - 1)
                                    val c = bmp.getPixel(px, py)
                                    cur[idx++] = c
                                    rSum += Color.red(c); gSum += Color.green(c); bSum += Color.blue(c)
                                }
                            }
                            bmp.recycle()
                            val hex = "#%02X%02X%02X".format((rSum / cur.size).toInt(), (gSum / cur.size).toInt(), (bSum / cur.size).toInt())
                            val prev = prevFrameSamples.put(ruleId, cur)
                            var diffPct = 0f
                            if (prev != null && prev.size == cur.size) {
                                var changed = 0
                                for (i in cur.indices) {
                                    val dr = kotlin.math.abs(Color.red(cur[i]) - Color.red(prev[i]))
                                    val dg = kotlin.math.abs(Color.green(cur[i]) - Color.green(prev[i]))
                                    val db = kotlin.math.abs(Color.blue(cur[i]) - Color.blue(prev[i]))
                                    if (dr + dg + db > 45) changed++
                                }
                                diffPct = (changed * 100f) / cur.size
                            }
                            hex to diffPct
                        }.getOrDefault("" to 0f)
                        if (cont.isActive) cont.resume(res)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume("" to 0f)
                    }
                })
            }.onFailure {
                if (cont.isActive) cont.resume("" to 0f)
            }
        }
    }

    companion object {
        @Volatile
        var instance: AfarAccessibilityService? = null
            private set

        @Volatile
        private var hadAlertedDisconnect: Boolean = false
    }
}
