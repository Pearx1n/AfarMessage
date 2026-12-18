package com.afarmessage.app.service

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.afarmessage.app.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max
import kotlin.math.min

data class PickedRegionResult(
    val fullScreen: Boolean,
    val leftRatio: Float,
    val topRatio: Float,
    val rightRatio: Float,
    val bottomRatio: Float,
    val targetPackage: String
)

/**
 * Floating Region Picker Overlay:
 * 1. Guides user to switch to any target App (minimizes AfarMessage)
 * 2. Shows a compact Ente-dark floating control bar: [开始框选] [全屏] [取消]
 * 3. Tapping [开始框选] lets user drag a finger to draw a green rectangle on screen
 * 4. Returns normalized ratios (0..1) + detected foreground package back to AfarMessage
 */
object RegionOverlayController {
    private val _pickedRegion = MutableStateFlow<PickedRegionResult?>(null)
    val pickedRegion = _pickedRegion.asStateFlow()

    private var controlBarView: View? = null
    private var drawCanvasView: View? = null

    fun consumePickedRegion(): PickedRegionResult? {
        val v = _pickedRegion.value
        _pickedRegion.value = null
        return v
    }

    fun startGuidedPick(context: Context) {
        val appCtx = context.applicationContext
        dismiss(appCtx)

        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val bar = LinearLayout(appCtx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(28, 20, 28, 20)
            setBackgroundColor(Color.parseColor("#E6121214"))
        }

        val tip = TextView(appCtx).apply {
            text = "切到目标App后："
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        val btnDraw = Button(appCtx).apply {
            text = "框选区域"
            textSize = 12f
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.parseColor("#1DB954"))
            setOnClickListener { openFullScreenDrawCanvas(appCtx, wm, overlayType) }
        }
        val btnFull = Button(appCtx).apply {
            text = "全屏"
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#27272A"))
            setOnClickListener {
                val pkg = AfarAccessibilityService.instance?.rootInActiveWindow?.packageName?.toString().orEmpty()
                finishPick(appCtx, PickedRegionResult(true, 0f, 0f, 1f, 1f, pkg))
            }
        }
        val btnCancel = Button(appCtx).apply {
            text = "✕"
            textSize = 12f
            setTextColor(Color.parseColor("#EF4444"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { dismiss(appCtx) }
        }

        bar.addView(tip)
        bar.addView(btnDraw)
        bar.addView(btnFull)
        bar.addView(btnCancel)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 110
        }

        controlBarView = bar
        wm.addView(bar, params)

        // Minimize AfarMessage so user can immediately switch to target App
        runCatching {
            appCtx.startActivity(Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    private fun openFullScreenDrawCanvas(appCtx: Context, wm: WindowManager, overlayType: Int) {
        drawCanvasView?.let { runCatching { wm.removeView(it) } }
        val targetPkg = AfarAccessibilityService.instance?.rootInActiveWindow?.packageName?.toString().orEmpty()

        val canvasView = object : View(appCtx) {
            private var startX = 0f
            private var startY = 0f
            private var curX = 0f
            private var curY = 0f
            private var dragging = false

            private val maskPaint = Paint().apply { color = Color.parseColor("#66000000") }
            private val fillPaint = Paint().apply { color = Color.parseColor("#261DB954") }
            private val strokePaint = Paint().apply {
                color = Color.parseColor("#1DB954")
                style = Paint.Style.STROKE
                strokeWidth = 6f
                pathEffect = DashPathEffect(floatArrayOf(18f, 10f), 0f)
            }
            private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 38f
                textAlign = Paint.Align.CENTER
            }

            override fun onDraw(canvas: Canvas) {
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), maskPaint)
                if (!dragging) {
                    canvas.drawText("请在屏幕上拖动手指，框选要盯屏的区域", width / 2f, height * 0.45f, textPaint)
                } else {
                    val l = min(startX, curX)
                    val t = min(startY, curY)
                    val r = max(startX, curX)
                    val b = max(startY, curY)
                    canvas.drawRect(l, t, r, b, fillPaint)
                    canvas.drawRect(l, t, r, b, strokePaint)
                }
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = event.rawX; startY = event.rawY
                        curX = startX; curY = startY
                        dragging = true
                        invalidate()
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        curX = event.rawX; curY = event.rawY
                        invalidate()
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        dragging = false
                        val w = width.coerceAtLeast(1).toFloat()
                        val h = height.coerceAtLeast(1).toFloat()
                        val l = (min(startX, curX) / w).coerceIn(0f, 1f)
                        val t = (min(startY, curY) / h).coerceIn(0f, 1f)
                        val r = (max(startX, curX) / w).coerceIn(0f, 1f)
                        val b = (max(startY, curY) / h).coerceIn(0f, 1f)
                        if (r - l > 0.03f && b - t > 0.02f) {
                            finishPick(appCtx, PickedRegionResult(false, l, t, r, b, targetPkg))
                        } else {
                            invalidate()
                        }
                        return true
                    }
                }
                return super.onTouchEvent(event)
            }
        }

        val fullParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        drawCanvasView = canvasView
        wm.addView(canvasView, fullParams)
    }

    private fun finishPick(appCtx: Context, result: PickedRegionResult) {
        dismiss(appCtx)
        _pickedRegion.value = result
        runCatching {
            appCtx.startActivity(Intent(appCtx, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            })
        }
    }

    fun dismiss(context: Context) {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        controlBarView?.let { runCatching { wm.removeView(it) } }
        drawCanvasView?.let { runCatching { wm.removeView(it) } }
        controlBarView = null
        drawCanvasView = null
    }
}
