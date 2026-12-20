package com.afarmessage.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.afarmessage.app.model.ChannelConfig
import com.afarmessage.app.model.JsTask
import com.afarmessage.app.model.LogEntry
import com.afarmessage.app.ui.theme.LocalAfarColors

sealed class AppRoute {
    data object Home : AppRoute()
    data class FlowEditor(val flowId: String) : AppRoute()
    data class ChannelEditor(val channel: ChannelConfig) : AppRoute()
    data class ScriptEditor(val task: JsTask) : AppRoute()
    data object WolManager : AppRoute()
    data object WatchdogSettings : AppRoute()
    data object PermissionsGuide : AppRoute()
    data object KeywordsManager : AppRoute()
    data object ReportSettings : AppRoute()
    data object ProxySettings : AppRoute()
    data class LogDetail(val log: LogEntry) : AppRoute()
}

/**
 * Lightweight full-screen router with tactile book-page-flip transition.
 * Forward: new page glides in from right with subtle depth; home steps back (scale 1.0 -> 0.94, shift -15%) and dims.
 * Backward: exact mirror reverse; automatically drops to 0ms when [performanceMode] is enabled.
 */
@Composable
fun BookPageRouter(
    currentRoute: AppRoute,
    performanceMode: Boolean,
    onBack: () -> Unit,
    content: @Composable (AppRoute) -> Unit
) {
    val c = LocalAfarColors.current
    BackHandler(enabled = currentRoute !is AppRoute.Home) {
        onBack()
    }

    AnimatedContent(
        targetState = currentRoute,
        modifier = Modifier.fillMaxSize().background(c.bg),
        transitionSpec = {
            if (performanceMode) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val enteringSecondary = targetState !is AppRoute.Home
                val dur = 310
                if (enteringSecondary) {
                    val enter = slideInHorizontally(
                        animationSpec = tween(dur, easing = FastOutSlowInEasing),
                        initialOffsetX = { fullWidth -> fullWidth }
                    ) + fadeIn(tween(dur / 2))
                    val exit = slideOutHorizontally(
                        animationSpec = tween(dur, easing = FastOutSlowInEasing),
                        targetOffsetX = { fullWidth -> -(fullWidth * 0.16f).toInt() }
                    ) + scaleOut(
                        animationSpec = tween(dur, easing = FastOutSlowInEasing),
                        targetScale = 0.94f
                    ) + fadeOut(tween(dur), targetAlpha = 0.55f)
                    ContentTransform(enter, exit, targetContentZIndex = 2f)
                } else {
                    val enter = slideInHorizontally(
                        animationSpec = tween(dur, easing = FastOutSlowInEasing),
                        initialOffsetX = { fullWidth -> -(fullWidth * 0.16f).toInt() }
                    ) + scaleIn(
                        animationSpec = tween(dur, easing = FastOutSlowInEasing),
                        initialScale = 0.94f
                    ) + fadeIn(tween(dur), initialAlpha = 0.55f)
                    val exit = slideOutHorizontally(
                        animationSpec = tween(dur, easing = FastOutSlowInEasing),
                        targetOffsetX = { fullWidth -> fullWidth }
                    ) + fadeOut(tween(dur))
                    ContentTransform(enter, exit, targetContentZIndex = 1f)
                }
            }
        },
        label = "BookPageRouter"
    ) { route ->
        Box(modifier = Modifier.fillMaxSize().background(c.bg)) {
            content(route)
            // Soft left-edge paper shadow on secondary pages for book-page tactile depth
            if (!performanceMode && route !is AppRoute.Home) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0.0f to Color.Black.copy(alpha = if (c.isDark) 0.24f else 0.09f),
                                0.03f to Color.Transparent
                            )
                        )
                )
            }
        }
    }
}
