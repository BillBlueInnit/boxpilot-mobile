package io.github.billblueinnit.boxpilot

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import io.github.billblueinnit.boxpilot.design.pageColor

/**
 * How pages move, after Material's "forward and backward" pattern: a page lies
 * on the one it was opened from. It comes in from the right, and that is where
 * it goes back to, whichever edge a back gesture starts from. A gesture lifts
 * it off first: it shrinks a little, gets round corners and shows the page
 * below; letting go sends it away.
 *
 * The page below is dimmed while it is covered. All pages have the same colour,
 * so without that nobody could tell where one ends.
 */
private class PageMotion {
    enum class Kind { OPEN, BACK, GESTURE }

    /** Set when a transition is chosen, before the pages it moves are drawn. */
    var kind = Kind.OPEN
}

/** Absent beside a list, where pages replace each other and only fade. */
private val LocalPageMotion = staticCompositionLocalOf<PageMotion?> { null }

/** The share of its width a page has left the screen by, [away] being how far the transition is. */
private fun gone(kind: PageMotion.Kind, away: Float) =
    // Slow at first under a finger: the page is held, not pushed, until it lets go.
    if (kind == PageMotion.Kind.GESTURE) away * away * away else away

/** Pages of [navigation]. Beside a list ([slides] false) they only fade. */
@Composable
internal fun PageHost(
    navigation: NavHostController,
    start: Any,
    modifier: Modifier = Modifier,
    slides: Boolean = true,
    graph: NavGraphBuilder.() -> Unit,
) {
    if (!slides) {
        CompositionLocalProvider(LocalPageMotion provides null) {
            NavHost(
                navController = navigation,
                startDestination = start,
                modifier = modifier,
                enterTransition = { fadeIn(tween(160)) },
                exitTransition = { fadeOut(tween(80)) },
                predictivePopEnterTransition = { fadeIn(tween(160)) },
                predictivePopExitTransition = { fadeOut(tween(80)) },
                builder = graph,
            )
        }
        return
    }
    val motion = remember { PageMotion() }
    // The pages move themselves, see [Page]; here is only noted which way.
    fun enter(kind: PageMotion.Kind): EnterTransition {
        motion.kind = kind
        return EnterTransition.None
    }

    fun exit(kind: PageMotion.Kind): ExitTransition {
        motion.kind = kind
        return ExitTransition.None
    }
    CompositionLocalProvider(LocalPageMotion provides motion) {
        NavHost(
            navController = navigation,
            startDestination = start,
            modifier = modifier.clipToBounds(),
            enterTransition = { enter(PageMotion.Kind.OPEN) },
            exitTransition = { exit(PageMotion.Kind.OPEN) },
            popEnterTransition = { enter(PageMotion.Kind.BACK) },
            popExitTransition = { exit(PageMotion.Kind.BACK) },
            predictivePopEnterTransition = { enter(PageMotion.Kind.GESTURE) },
            predictivePopExitTransition = { exit(PageMotion.Kind.GESTURE) },
            builder = graph,
        )
    }
}

/** A destination that moves the way [PageMotion] describes. Use it for every page. */
internal inline fun <reified T : Any> NavGraphBuilder.page(noinline content: @Composable (NavBackStackEntry) -> Unit) =
    composable<T> { entry -> Page { content(entry) } }

@Composable
internal fun AnimatedContentScope.Page(content: @Composable () -> Unit) {
    val motion = LocalPageMotion.current
    if (motion == null) {
        content()
        return
    }
    // Material: slow for what fills the screen.
    val spatial = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val away by transition.animateFloat(
        // Under a finger time stands for distance, so it has to be even.
        transitionSpec = { if (motion.kind == PageMotion.Kind.GESTURE) tween(400, easing = LinearEasing) else spatial },
        label = "page",
    ) { if (it == EnterExitState.Visible) 0f else 1f }
    // The one on top is the one that comes when opening, and that leaves when going back.
    val leaving = transition.targetState == EnterExitState.PostExit
    fun onTop() = leaving == (motion.kind != PageMotion.Kind.OPEN)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                // The spring swings past its end; a page must not come off the edge for that.
                val at = away.coerceIn(0f, 1f)
                if (at == 0f) return@graphicsLayer
                if (onTop()) {
                    translationX = size.width * gone(motion.kind, at)
                    if (motion.kind == PageMotion.Kind.GESTURE) {
                        val lift = 1 - (1 - at) * (1 - at) * (1 - at)
                        scaleX = 1 - 0.1f * lift
                        scaleY = scaleX
                    }
                    clip = true
                    shape = RoundedCornerShape((32.dp.toPx() * (at * 8).coerceAtMost(1f)))
                } else if (motion.kind != PageMotion.Kind.GESTURE) {
                    translationX = -size.width * at / 4
                }
            }
            .background(pageColor)
            .drawWithContent {
                drawContent()
                val at = away.coerceIn(0f, 1f)
                if (at > 0f && !onTop()) {
                    drawRect(Color.Black, alpha = 0.32f * (1 - gone(motion.kind, 1 - at)))
                }
            },
    ) { content() }
}
