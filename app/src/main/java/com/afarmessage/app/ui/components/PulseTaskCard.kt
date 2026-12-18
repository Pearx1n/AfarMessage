package com.afarmessage.app.ui.components

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.afarmessage.app.model.CardLayoutMode
import com.afarmessage.app.ui.theme.LocalEnteColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
        // Card surface is ALWAYS 100% opaque so swipe background NEVER bleeds through!
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(bgColor)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        triggerHaptic(ctx, strong = true)
                        onLongClick()
                    }
                )
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val radiusPx = (if (layoutMode == CardLayoutMode.COMPACT) 12.dp else 16.dp).toPx()
                val rA = tideA.value; val aA = alphaA.value
                val rB = tideB.value; val aB = alphaB.value
                val sweeping = (rA > 0.01f && aA > 0.01f) || (rB > 0.01f && aB > 0.01f)

                if (rA > 0.01f && aA > 0.01f) {
                    val wA = (size.width * rA).coerceAtLeast(1f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                accentColor.copy(alpha = 0.02f * aA),
                                accentColor.copy(alpha = 0.16f * aA),
                                accentColor.copy(alpha = 0.32f * aA)
                            ),
                            startX = 0f,
                            endX = wA
                        ),
                        size = Size(wA, size.height)
                    )
                }
                if (rB > 0.01f && aB > 0.01f) {
                    val wB = (size.width * rB).coerceAtLeast(1f)
                    drawRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                accentColor.copy(alpha = 0.12f * aB),
                                Color.White.copy(alpha = 0.34f * aB)
                            ),
                            startX = 0f,
                            endX = wB
                        ),
                        size = Size(wB, size.height)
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
