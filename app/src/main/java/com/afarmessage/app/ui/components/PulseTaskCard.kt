package com.afarmessage.app.ui.components

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.afarmessage.app.model.CardLayoutMode
import com.afarmessage.app.ui.theme.LocalEnteColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shared zero-recomposition scroll velocity provider for vertical particle inertia. */
val LocalListScrollVelocity = compositionLocalOf<() -> Float> { { 0f } }

/**
 * Apple Store style ultra-soft diffused Gaussian shadow (wide 20dp blur, gentle 6dp downward offset).
 * Uses native Paint.setShadowLayer so cards float like porcelain above the canvas without harsh Material edges.
 */
fun Modifier.appleSoftShadow(
    color: Color,
    cornerRadius: Dp = 18.dp,
    blurRadius: Dp = 20.dp,
    offsetX: Dp = 1.dp,
    offsetY: Dp = 6.dp
): Modifier = this.drawBehind {
    val shadowColor = color.toArgb()
    val transparentColor = color.copy(alpha = 0f).toArgb()
    val radPx = cornerRadius.toPx()
    val blurPx = blurRadius.toPx()
    val dxPx = offsetX.toPx()
    val dyPx = offsetY.toPx()
    drawIntoCanvas { canvas ->
        val paint = Paint()
        val fw = paint.asFrameworkPaint()
        fw.isAntiAlias = true
        fw.color = transparentColor
        fw.setShadowLayer(blurPx, dxPx, dyPx, shadowColor)
        canvas.nativeCanvas.drawRoundRect(
            0f, 0f, size.width, size.height,
            radPx, radPx, fw
        )
    }
}

/**
 * Standard unified Apple floating-card shadow for top-level primary cards across the App.
 * Intentionally omitted from nested inner sub-boxes, chips, banners, and inputs to avoid double-shadow clutter.
 */
@Composable
fun Modifier.afarFloatingShadow(
    cornerRadius: Dp = 18.dp,
    blurRadius: Dp = 18.dp,
    offsetY: Dp = 5.dp
): Modifier {
    val c = LocalEnteColors.current
    return this.appleSoftShadow(
        color = if (c.isDark) Color.Black.copy(alpha = 0.36f) else Color.Black.copy(alpha = 0.068f),
        cornerRadius = cornerRadius,
        blurRadius = blurRadius,
        offsetX = 0.dp,
        offsetY = offsetY
    )
}

/**
 * Reusable Style 5 · Quiet Rising Constellation Stars & Links + Scroll Inertia + Breeze Sweep overlay.
 * Used by GuidedCardGroupItem header & expanded child cards so grouped cards share the exact same living rhythm as standalone cards.
 */
@Composable
fun ConstellationStarsCanvas(
    active: Boolean,
    performanceMode: Boolean,
    accentColor: Color,
    pulseTrigger: Int,
    cardWindowTopY: Float,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val c = LocalEnteColors.current
    val scrollVelProvider = LocalListScrollVelocity.current
    val reduceMotion = remember(ctx, performanceMode) {
        performanceMode || runCatching {
            Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }

    val fireflyPhase = if (active && !reduceMotion) {
        val inf = rememberInfiniteTransition(label = "groupFirefly")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 22_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "groupFireflyPhase"
        ).value
    } else 0f

    val tideR = remember { Animatable(0f) }
    val tideA = remember { Animatable(0f) }
    LaunchedEffect(pulseTrigger) {
        if (pulseTrigger > 0 && !reduceMotion) {
            tideR.snapTo(0f)
            tideA.snapTo(0.85f)
            launch { tideR.animateTo(1.06f, tween(1700, easing = CubicBezierEasing(0.18f, 0.72f, 0.25f, 1f))) }
            delay(650L)
            tideA.animateTo(0f, tween(1100))
        }
    }

    if (!active || reduceMotion) return

    Canvas(modifier = modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val fieldHeightPx = 1750f
        val scrollVel = scrollVelProvider().coerceIn(-520f, 520f)
        val rA = tideR.value
        val aA = tideA.value
        val sweeping = rA > 0.01f && aA > 0.01f
        val breezeFrontX = if (sweeping) size.width * rA else -1f
        val starColor = if (c.isDark) {
            Color(
                red = (accentColor.red + 0.34f).coerceAtMost(1f),
                green = (accentColor.green + 0.34f).coerceAtMost(1f),
                blue = (accentColor.blue + 0.34f).coerceAtMost(1f),
                alpha = 1f
            )
        } else accentColor

        val ptsX = FloatArray(24)
        val ptsY = FloatArray(24)
        val ptsA = FloatArray(24)
        var ptsCount = 0

        for (i in 0 until 24) {
            val s1 = ((i * 37 + 13) % 100) / 100f
            val s2 = ((i * 61 + 29) % 100) / 100f
            val speedMul = 1f + (i % 3) * 0.22f
            val scrollShift = scrollVel * (0.09f + (i % 3) * 0.025f)
            val globalY = (((s2 - fireflyPhase * speedMul) % 1f + 1f) % 1f) * fieldHeightPx + scrollShift
            val localY = globalY - (cardWindowTopY % fieldHeightPx)
            val yInCard = when {
                localY in -12f..(size.height + 12f) -> localY
                (localY + fieldHeightPx) in -12f..(size.height + 12f) -> localY + fieldHeightPx
                (localY - fieldHeightPx) in -12f..(size.height + 12f) -> localY - fieldHeightPx
                else -> continue
            }

            val baseXFrac = if (i % 4 != 0) (0.44f + s1 * 0.49f) else (0.14f + s1 * 0.30f)
            val swayPx = sin((fireflyPhase * 2f * PI * (2 + i % 3) + i * 1.1).toDouble()).toFloat() * 7.dp.toPx()
            var px = size.width * baseXFrac + swayPx

            var windBoost = 0f
            if (breezeFrontX > 0f) {
                val dist = abs(px - breezeFrontX)
                val band = 82.dp.toPx()
                if (dist < band) {
                    val f = (1f - dist / band) * aA
                    px += f * 48.dp.toPx()
                    windBoost = f
                } else if (px < breezeFrontX) {
                    val trail = (1f - ((breezeFrontX - px) / size.width).coerceIn(0f, 1f)) * aA
                    px += trail * 20.dp.toPx()
                    windBoost = trail * 0.45f
                }
            }

            val edgeDist = minOf(yInCard, size.height - yInCard)
            val edgeAlpha = (edgeDist / 12.dp.toPx()).coerceIn(0f, 1f)
            val twinkle = 0.58f + 0.42f * sin((fireflyPhase * 2f * PI * (5 + i % 4) + i * 1.7).toDouble()).toFloat()
            val baseVis = if (c.isDark) 0.56f else 0.50f
            val alpha = ((baseVis + (i % 3) * 0.08f) * twinkle + windBoost * 0.32f).coerceAtMost(0.92f) * edgeAlpha
            if (alpha <= 0.04f) continue

            if (ptsCount < 24) {
                ptsX[ptsCount] = px
                ptsY[ptsCount] = yInCard
                ptsA[ptsCount] = alpha
                ptsCount++
            }

            val nodeR = (1.5f + (i % 3) * 0.38f + windBoost * 0.45f).dp.toPx()
            drawCircle(color = starColor.copy(alpha = alpha), radius = nodeR, center = Offset(px, yInCard))
        }

        val maxLinkDist = 72.dp.toPx()
        for (a in 0 until ptsCount) {
            for (b in a + 1 until ptsCount) {
                val d = hypot(ptsX[a] - ptsX[b], ptsY[a] - ptsY[b])
                if (d < maxLinkDist) {
                    val linkAlpha = (1f - d / maxLinkDist) * minOf(ptsA[a], ptsA[b]) * 0.52f
                    if (linkAlpha > 0.02f) {
                        drawLine(
                            color = accentColor.copy(alpha = linkAlpha),
                            start = Offset(ptsX[a], ptsY[a]),
                            end = Offset(ptsX[b], ptsY[b]),
                            strokeWidth = 0.9.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
        }

        if (sweeping) {
            val frontX = (size.width * rA).coerceIn(0f, size.width)
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, accentColor.copy(alpha = 0.12f * aA), Color.Transparent),
                    startX = (frontX - 72.dp.toPx()).coerceAtLeast(0f),
                    endX = (frontX + 20.dp.toPx()).coerceAtMost(size.width)
                ),
                size = size
            )
            drawLine(
                color = accentColor.copy(alpha = 0.60f * aA),
                start = Offset(0f, size.height - 1.5.dp.toPx()),
                end = Offset(frontX, size.height - 1.5.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

fun triggerHaptic(context: Context, strong: Boolean = false) {
    runCatching {
        @Suppress("DEPRECATION")
        val vib = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
        val ms = if (strong) 32L else 18L
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vib.vibrate(VibrationEffect.createOneShot(ms, if (strong) 180 else 110))
        } else {
            @Suppress("DEPRECATION")
            vib.vibrate(ms)
        }
    }
}

/**
 * Ente Auth style task card (v1.3):
 * - 4 adaptive layouts: WIDE, MEDIUM, COMPACT, GRID
 * - Crisp availability distinction: Active bright card + status badge vs Dimmed dashed card
 * - Left-swipe: Lock/Unlock with clear Lock/Unlock icon + haptic vibration
 * - Right-swipe: Delete request with confirm + haptic vibration
 * - Long-press: Haptic vibration + Quick action sheet (edit tags / export .afarc / lock)
 * - Slow 2.4s left-to-right subtle light pulse sweep on trigger
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PulseTaskCard(
    category: String,
    categoryIcon: ImageVector,
    title: String,
    tags: List<Pair<String, Boolean>>,
    footerLeft: String,
    footerRight: String,
    enabled: Boolean,
    usable: Boolean = true,
    locked: Boolean,
    performanceMode: Boolean = false,
    accentColor: Color,
    layoutMode: CardLayoutMode,
    pulseTrigger: Int,
    onToggle: (Boolean) -> Unit,
    onToggleLock: () -> Unit,
    onRequestDelete: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalEnteColors.current
    val scrollVelProvider = LocalListScrollVelocity.current
    val active = enabled && usable
    // T3: Double-layered straight-edge tide rhythm (3.3s, zero wave curves!)
    val tideA = remember { Animatable(0f) }
    val alphaA = remember { Animatable(0f) }
    val tideB = remember { Animatable(0f) }
    val alphaB = remember { Animatable(0f) }

    LaunchedEffect(pulseTrigger) {
        if (pulseTrigger > 0 && active && !performanceMode) {
            tideA.snapTo(0f); alphaA.snapTo(0.92f)
            tideB.snapTo(0f); alphaB.snapTo(0f)
            launch {
                tideA.animateTo(1f, animationSpec = tween(1450, easing = CubicBezierEasing(0.22f, 0.85f, 0.32f, 1f)))
                alphaA.animateTo(0f, animationSpec = tween(1450, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)))
                tideA.snapTo(0f)
            }
            launch {
                delay(380)
                alphaB.snapTo(0.95f)
                tideB.animateTo(1f, animationSpec = tween(1600, easing = CubicBezierEasing(0.22f, 0.85f, 0.32f, 1f)))
                alphaB.animateTo(0f, animationSpec = tween(1320, easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)))
                tideB.snapTo(0f)
            }
        }
    }

    val dismissState = rememberSwipeToDismissBoxState(
        positionalThreshold = { totalDistance -> totalDistance * 0.5f },
        confirmValueChange = { target ->
            when (target) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    triggerHaptic(ctx, strong = true)
                    onRequestDelete()
                    false
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    triggerHaptic(ctx, strong = false)
                    onToggleLock()
                    false
                }
                else -> false
            }
        }
    )

    // Vibrate once the moment drag crosses 50% card width so user feels the commit threshold!
    var crossedHalf by remember { mutableStateOf(false) }
    LaunchedEffect(dismissState.progress, dismissState.dismissDirection) {
        val dir = dismissState.dismissDirection
        val p = dismissState.progress
        val overHalf = (dir == SwipeToDismissBoxValue.StartToEnd || dir == SwipeToDismissBoxValue.EndToStart) && p >= 0.5f && p < 1f
        if (overHalf && !crossedHalf) {
            crossedHalf = true
            triggerHaptic(ctx, strong = false)
        } else if (p < 0.45f || dir == SwipeToDismissBoxValue.Settled) {
            crossedHalf = false
        }
    }

    val shape = RoundedCornerShape(if (layoutMode == CardLayoutMode.COMPACT) 12.dp else 16.dp)
    val bgColor = if (active) c.card else c.cardDisabled

    // Respect system Reduce Motion (ANIMATOR_DURATION_SCALE == 0) + App performanceMode
    val reduceMotion = remember(ctx, performanceMode) {
        performanceMode || runCatching {
            Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }

    // Shared screen-space continuous rising firefly clock (22s seamless loop, zero GC)
    val fireflyPhase = if (active && !reduceMotion) {
        val inf = rememberInfiniteTransition(label = "fireflyField")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 22_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "fireflyPhase"
        ).value
    } else 0f

    var cardWindowTopY by remember { mutableFloatStateOf(0f) }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = layoutMode != CardLayoutMode.GRID,
        enableDismissFromEndToStart = layoutMode != CardLayoutMode.GRID,
        backgroundContent = {
            val dir = dismissState.dismissDirection
            val isRight = dir == SwipeToDismissBoxValue.StartToEnd
            val isLeft = dir == SwipeToDismissBoxValue.EndToStart
            val reached = dismissState.progress >= 0.5f && dismissState.progress < 1f
            val lidAngle by animateFloatAsState(
                targetValue = if (isRight && !locked && reached) -34f else 0f,
                animationSpec = tween(durationMillis = if (performanceMode) 0 else 220),
                label = "trashLid"
            )
            val bg = when {
                isRight -> c.danger.copy(alpha = if (reached) 0.32f else 0.14f)
                isLeft -> c.amber.copy(alpha = if (reached) 0.32f else 0.14f)
                else -> Color.Transparent
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(bg)
                    .padding(horizontal = 20.dp),
                contentAlignment = if (isRight) Alignment.CenterStart else Alignment.CenterEnd
            ) {
                if (isRight) {
                    if (locked) {
                        // Locked card -> Red Lock Icon + "已锁定" below
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Icon(Icons.Default.Lock, contentDescription = "已锁定", tint = c.danger, modifier = Modifier.size(22.dp))
                            Text("已锁定", fontSize = 11.sp, color = c.danger, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        // Unlocked card -> Animated Trash Can whose lid opens past 50% and closes if pulled back!
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            AnimatedTrashCanIcon(color = c.danger, lidOpenDeg = lidAngle)
                            Text(
                                if (reached) "松手删除" else "右滑删除",
                                fontSize = 11.sp,
                                color = c.danger,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                } else if (isLeft) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Icon(
                            if (locked) Icons.Default.LockOpen else Icons.Default.Lock,
                            contentDescription = null,
                            tint = c.amber,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            when {
                                reached && locked -> "松手解锁"
                                reached && !locked -> "松手锁定"
                                locked -> "左滑解锁"
                                else -> "左滑锁定"
                            },
                            fontSize = 11.sp,
                            color = c.amber,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    ) {
        // Card surface with true Apple-style wide diffused floating shadow (porcelain lift!)
        val cornerDp = if (layoutMode == CardLayoutMode.COMPACT) 12.dp else 18.dp
        val appleShadowColor = if (c.isDark) {
            Color.Black.copy(alpha = if (active) 0.52f else 0.28f)
        } else {
            Color.Black.copy(alpha = if (active) 0.095f else 0.045f)
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .appleSoftShadow(
                    color = appleShadowColor,
                    cornerRadius = cornerDp,
                    blurRadius = if (active) 22.dp else 10.dp,
                    offsetX = 1.dp,
                    offsetY = if (active) 6.dp else 2.dp
                )
                .clip(RoundedCornerShape(cornerDp))
                .background(bgColor)
                .onGloballyPositioned { coords ->
                    cardWindowTopY = coords.positionInWindow().y
                }
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        triggerHaptic(ctx, strong = true)
                        onLongClick()
                    }
                )
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val radiusPx = cornerDp.toPx()
                val rA = tideA.value; val aA = alphaA.value
                val rB = tideB.value; val aB = alphaB.value
                val sweeping = (rA > 0.01f && aA > 0.01f) || (rB > 0.01f && aB > 0.01f)
                val scrollVel = scrollVelProvider().coerceIn(-520f, 520f)

                // 1. PURE Style 5: Quiet Rising Constellation Stars & Links + Scroll Inertia + Breeze Scatter!
                if (active && !reduceMotion && size.width > 0f && size.height > 0f) {
                    val fieldHeightPx = 1750f
                    val breezeFrontX = if (sweeping) size.width * maxOf(rA, rB) else -1f
                    val breezeStrength = maxOf(aA, aB)
                    val starColor = if (c.isDark) {
                        Color(
                            red = (accentColor.red + 0.34f).coerceAtMost(1f),
                            green = (accentColor.green + 0.34f).coerceAtMost(1f),
                            blue = (accentColor.blue + 0.34f).coerceAtMost(1f),
                            alpha = 1f
                        )
                    } else accentColor

                    val ptsX = FloatArray(24)
                    val ptsY = FloatArray(24)
                    val ptsA = FloatArray(24)
                    var ptsCount = 0

                    for (i in 0 until 24) {
                        val s1 = ((i * 37 + 13) % 100) / 100f
                        val s2 = ((i * 61 + 29) % 100) / 100f
                        val speedMul = 1f + (i % 3) * 0.22f
                        val scrollShift = scrollVel * (0.09f + (i % 3) * 0.025f)
                        val globalY = (((s2 - fireflyPhase * speedMul) % 1f + 1f) % 1f) * fieldHeightPx + scrollShift
                        val localY = globalY - (cardWindowTopY % fieldHeightPx)
                        val yInCard = when {
                            localY in -12f..(size.height + 12f) -> localY
                            (localY + fieldHeightPx) in -12f..(size.height + 12f) -> localY + fieldHeightPx
                            (localY - fieldHeightPx) in -12f..(size.height + 12f) -> localY - fieldHeightPx
                            else -> continue
                        }

                        // Distributed mainly across the open blank area (0.44..0.94)
                        val baseXFrac = if (i % 4 != 0) (0.44f + s1 * 0.49f) else (0.14f + s1 * 0.30f)
                        val swayPx = sin((fireflyPhase * 2f * PI * (2 + i % 3) + i * 1.1).toDouble()).toFloat() * 7.dp.toPx()
                        var px = size.width * baseXFrac + swayPx

                        var windBoost = 0f
                        if (breezeFrontX > 0f) {
                            val dist = abs(px - breezeFrontX)
                            val band = 82.dp.toPx()
                            if (dist < band) {
                                val f = (1f - dist / band) * breezeStrength
                                px += f * 48.dp.toPx()
                                windBoost = f
                            } else if (px < breezeFrontX) {
                                val trail = (1f - ((breezeFrontX - px) / size.width).coerceIn(0f, 1f)) * breezeStrength
                                px += trail * 20.dp.toPx()
                                windBoost = trail * 0.45f
                            }
                        }

                        val edgeDist = minOf(yInCard, size.height - yInCard)
                        val edgeAlpha = (edgeDist / 12.dp.toPx()).coerceIn(0f, 1f)
                        val twinkle = 0.58f + 0.42f * sin((fireflyPhase * 2f * PI * (5 + i % 4) + i * 1.7).toDouble()).toFloat()
                        val baseVis = if (c.isDark) 0.56f else 0.50f
                        val alpha = ((baseVis + (i % 3) * 0.08f) * twinkle + windBoost * 0.32f).coerceAtMost(0.92f) * edgeAlpha
                        if (alpha <= 0.04f) continue

                        if (ptsCount < 24) {
                            ptsX[ptsCount] = px
                            ptsY[ptsCount] = yInCard
                            ptsA[ptsCount] = alpha
                            ptsCount++
                        }

                        // Crisp constellation star node (no blurry halo — pure Style 5!)
                        val nodeR = (1.5f + (i % 3) * 0.38f + windBoost * 0.45f).dp.toPx()
                        drawCircle(
                            color = starColor.copy(alpha = alpha),
                            radius = nodeR,
                            center = Offset(px, yInCard)
                        )
                    }

                    // Constellation lines softly connecting nearby rising stars inside the same card
                    val maxLinkDist = 72.dp.toPx()
                    for (a in 0 until ptsCount) {
                        for (b in a + 1 until ptsCount) {
                            val d = hypot(ptsX[a] - ptsX[b], ptsY[a] - ptsY[b])
                            if (d < maxLinkDist) {
                                val linkAlpha = (1f - d / maxLinkDist) * minOf(ptsA[a], ptsA[b]) * 0.52f
                                if (linkAlpha > 0.02f) {
                                    drawLine(
                                        color = accentColor.copy(alpha = linkAlpha),
                                        start = Offset(ptsX[a], ptsY[a]),
                                        end = Offset(ptsX[b], ptsY[b]),
                                        strokeWidth = 0.9.dp.toPx(),
                                        cap = StrokeCap.Round
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. Soft breeze sweep + hairline progress bar on card activation
                if (rA > 0.01f && aA > 0.01f) {
                    val wA = (size.width * rA).coerceAtLeast(1f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.01f * aA),
                                accentColor.copy(alpha = 0.12f * aA),
                                accentColor.copy(alpha = 0.24f * aA)
                            ),
                            startX = 0f,
                            endX = wA
                        ),
                        size = Size(wA, size.height)
                    )
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(accentColor.copy(alpha = 0.06f * aA), accentColor.copy(alpha = 0.78f * aA)),
                            startX = 0f,
                            endX = wA
                        ),
                        topLeft = Offset(0f, size.height - 2.2.dp.toPx()),
                        size = Size(wA, 2.2.dp.toPx())
                    )
                }
                if (rB > 0.01f && aB > 0.01f) {
                    val wB = (size.width * rB).coerceAtLeast(1f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                accentColor.copy(alpha = 0.09f * aB),
                                Color.White.copy(alpha = 0.24f * aB)
                            ),
                            startX = 0f,
                            endX = wB
                        ),
                        size = Size(wB, size.height)
                    )
                }

                // Subtle top specular rim highlight enhancing the floating-above-screen feel
                if (active) {
                    drawLine(
                        color = Color.White.copy(alpha = 0.11f),
                        start = Offset(radiusPx, 0.8.dp.toPx()),
                        end = Offset(size.width - radiusPx, 0.8.dp.toPx()),
                        strokeWidth = 0.8.dp.toPx()
                    )
                }

                // Left 3dp accent bar
                drawRoundRect(
                    color = if (active) accentColor else c.textMuted.copy(alpha = 0.45f),
                    topLeft = Offset(0f, 10.dp.toPx()),
                    size = Size(3.dp.toPx(), (size.height - 20.dp.toPx()).coerceAtLeast(8f)),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                )

                val peakAlpha = maxOf(aA, aB)
                val borderColor = when {
                    sweeping -> accentColor.copy(alpha = (0.55f * peakAlpha).coerceIn(0.15f, 0.65f))
                    active -> c.border
                    else -> c.borderDisabled
                }
                val stroke = if (active) Stroke(width = 1.dp.toPx())
                else Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f))

                drawRoundRect(color = borderColor, cornerRadius = CornerRadius(radiusPx, radiusPx), style = stroke)
            }

            // Status Pill helper
            val statusText = when {
                !usable -> "待配置"
                enabled -> "运行中"
                else -> "已停用"
            }
            val statusColor = when {
                !usable -> c.amber
                enabled -> accentColor
                else -> c.textMuted
            }

            when (layoutMode) {
                CardLayoutMode.COMPACT -> {
                    // Single-row compact strip
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                            Icon(categoryIcon, contentDescription = null, tint = if (active) accentColor else c.textMuted, modifier = Modifier.size(16.dp))
                            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (active) c.textPrimary else c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            if (locked) Icon(Icons.Default.Lock, contentDescription = null, tint = c.amber, modifier = Modifier.size(13.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(statusText, fontSize = 10.sp, color = statusColor)
                            Switch(
                                checked = enabled,
                                onCheckedChange = onToggle,
                                modifier = Modifier.height(22.dp),
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = accentColor)
                            )
                        }
                    }
                }

                CardLayoutMode.GRID -> {
                    // 2-column compact tile
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, top = 12.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(categoryIcon, contentDescription = null, tint = if (active) accentColor else c.textMuted, modifier = Modifier.size(14.dp))
                                Text(statusText, fontSize = 10.sp, color = statusColor, fontWeight = FontWeight.Medium)
                            }
                            if (locked) Icon(Icons.Default.Lock, contentDescription = null, tint = c.amber, modifier = Modifier.size(12.dp))
                        }
                        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (active) c.textPrimary else c.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.heightIn(min = 36.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (active) footerRight else "已暂停", fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = statusColor)
                            Switch(
                                checked = enabled,
                                onCheckedChange = onToggle,
                                modifier = Modifier.height(22.dp),
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = accentColor)
                            )
                        }
                    }
                }

                CardLayoutMode.MEDIUM, CardLayoutMode.WIDE -> {
                    val isWide = layoutMode == CardLayoutMode.WIDE
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = if (isWide) 14.dp else 11.dp, bottom = if (isWide) 12.dp else 10.dp),
                        verticalArrangement = Arrangement.spacedBy(if (isWide) 10.dp else 7.dp)
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Icon(categoryIcon, contentDescription = null, tint = if (active) accentColor else c.textMuted, modifier = Modifier.size(13.dp))
                                    Text(category, fontSize = 11.sp, color = if (active) accentColor else c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Box(
                                        modifier = Modifier.clip(CircleShape).background(statusColor.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 1.dp)
                                    ) { Text(statusText, fontSize = 10.sp, color = statusColor, fontWeight = FontWeight.Medium) }
                                    if (locked) Icon(Icons.Default.Lock, contentDescription = "已锁定", tint = c.amber, modifier = Modifier.size(12.dp))
                                }
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (active) c.textPrimary else c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Switch(
                                checked = enabled,
                                onCheckedChange = onToggle,
                                modifier = Modifier.height(26.dp),
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = accentColor,
                                    uncheckedThumbColor = Color.White.copy(alpha = 0.65f),
                                    uncheckedTrackColor = if (c.isDark) Color(0xFF27272A) else Color(0xFFD4D4D8),
                                    uncheckedBorderColor = Color.Transparent
                                )
                            )
                        }

                        if (isWide && tags.isNotEmpty()) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                tags.take(3).forEach { (text, isNeg) ->
                                    val chipBg = when {
                                        !active -> c.chipBg
                                        isNeg -> c.danger.copy(alpha = 0.14f)
                                        else -> accentColor.copy(alpha = 0.14f)
                                    }
                                    val chipFg = when {
                                        !active -> c.textMuted
                                        isNeg -> c.danger
                                        else -> accentColor
                                    }
                                    Box(modifier = Modifier.clip(CircleShape).background(chipBg).padding(horizontal = 8.dp, vertical = 3.dp)) {
                                        Text(text = text, fontSize = 11.sp, color = chipFg, maxLines = 1)
                                    }
                                }
                            }
                        }

                        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(if (active) c.border else c.borderDisabled))

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(footerLeft, fontSize = 12.sp, color = if (active) c.textSecondary else c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(if (active) footerRight else statusText, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = statusColor)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AnimatedTrashCanIcon(color: Color, lidOpenDeg: Float) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)

        // Trash can body
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.24f, h * 0.36f),
            size = Size(w * 0.52f, h * 0.52f),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            style = stroke
        )
        // Inner vertical ribs
        drawLine(color, Offset(w * 0.41f, h * 0.48f), Offset(w * 0.41f, h * 0.76f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.59f, h * 0.48f), Offset(w * 0.59f, h * 0.76f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)

        // Pivoting lid (hinged on left corner so it lifts open when dragged past 50% and shuts if cancelled!)
        rotate(degrees = lidOpenDeg, pivot = Offset(w * 0.18f, h * 0.30f)) {
            drawLine(color, Offset(w * 0.18f, h * 0.30f), Offset(w * 0.82f, h * 0.30f), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
            drawLine(color, Offset(w * 0.40f, h * 0.21f), Offset(w * 0.60f, h * 0.21f), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}
