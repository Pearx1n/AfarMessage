package com.afarmessage.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/**
 * Tactile rubber-band overscroll modifier for vertical scroll containers (LazyColumn / verticalScroll).
 * Works consistently across Android 7.0 - 16 with damped elastic pull and spring-back physics.
 * Automatically becomes a no-op when [enabled] is false (e.g. Performance Mode).
 */
fun Modifier.rubberVerticalOverscroll(
    enabled: Boolean = true,
    maxStretchPx: Float = 135f,
    resistance: Float = 360f
): Modifier = composed {
    if (!enabled) return@composed this

    val scope = rememberCoroutineScope()
    val rawPull = remember { Animatable(0f) }

    fun dampedOffset(pull: Float): Float {
        if (pull == 0f) return 0f
        val s = sign(pull)
        val mag = abs(pull)
        return s * maxStretchPx * (1f - exp(-mag / resistance))
    }

    val connection = remember(maxStretchPx, resistance) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                val cur = rawPull.value
                // If currently stretched and user reverses direction, consume delta to smoothly relax stretch first
                if (cur != 0f && sign(available.y) != sign(cur)) {
                    val next = cur + available.y
                    val clamped = if (sign(next) != sign(cur)) 0f else next
                    val consumedY = clamped - cur
                    scope.launch { rawPull.snapTo(clamped) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.y != 0f) {
                    val next = (rawPull.value + available.y * 0.72f).coerceIn(-maxStretchPx * 4f, maxStretchPx * 4f)
                    scope.launch { rawPull.snapTo(next) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (rawPull.value != 0f) {
                    rawPull.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (rawPull.value != 0f) {
                    rawPull.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
                return Velocity.Zero
            }
        }
    }

    this
        .nestedScroll(connection)
        .graphicsLayer {
            val offset = dampedOffset(rawPull.value)
            translationY = offset
            // Subtle rubber-like vertical stretch (1.0 -> 1.032) for organic elasticity
            val stretch = 1f + (abs(offset) / maxStretchPx) * 0.032f
            scaleY = stretch
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(
                pivotFractionX = 0.5f,
                pivotFractionY = if (offset >= 0f) 0f else 1f
            )
        }
}
