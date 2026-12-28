package app.write.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * One set of motion rules for the whole app: how long things take and how they move. With the system's "reduce
 * motion" (Android: animations off; Windows: "Animation effects" off) everything becomes a quick fade.
 */
object Motion {
    /** Set at start-up from the platform. */
    @Volatile var reduced = false
    const val ENTER = 300
    const val EXIT = 300
    const val PAGE = 380
    const val COVER = 640
    const val QUICK = 120

    /** Full screens (a book, the notebook studio, scanning) over the notes, and back. */
    fun screens(opening: Boolean, closing: Boolean): androidx.compose.animation.ContentTransform {
        if (reduced) return androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(QUICK)) togetherWith
            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(QUICK))
        val enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(ENTER, delayMillis = 40)) +
            androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(ENTER, easing = androidx.compose.animation.core.FastOutSlowInEasing), initialScale = if (opening) 0.94f else 1.02f)
        if (closing && !opening) {
            // Back to the notes: the full screen (a book, the studio) leaves as one solid sheet, sliding down and away
            // over the notes, which settle in underneath. Nothing half-transparent is ever laid over the list.
            val under = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(EXIT), initialAlpha = 0.55f) +
                androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(EXIT, easing = androidx.compose.animation.core.FastOutSlowInEasing), initialScale = 0.97f)
            val away = androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(EXIT, easing = androidx.compose.animation.core.FastOutLinearInEasing)) { it }
            return (under togetherWith away).apply { targetContentZIndex = 0f }
        }
        val exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(EXIT)) +
            androidx.compose.animation.scaleOut(androidx.compose.animation.core.tween(EXIT, easing = androidx.compose.animation.core.FastOutSlowInEasing), targetScale = if (closing) 0.94f else 1.02f)
        return (enter togetherWith exit).apply { targetContentZIndex = if (opening) 1f else 0f }
    }

    /** Tabs and pages that sit side by side. */
    fun tabs(): androidx.compose.animation.ContentTransform =
        if (reduced) androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(QUICK)) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(QUICK))
        else androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 60)) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(180))
}

private infix fun androidx.compose.animation.EnterTransition.togetherWith(exit: androidx.compose.animation.ExitTransition) =
    androidx.compose.animation.ContentTransform(this, exit)

/** How a screen arrives. */
enum class Arrive { RISE, FROM_RIGHT, FROM_LEFT, GROW }

/**
 * Animates content in whenever [key] changes: a short fade with a soft spring, rising, sliding or growing a little.
 * Runs in the draw phase only (graphicsLayer), so it never re-lays-out what's inside.
 */
@Composable
fun Modifier.arrive(key: Any?, how: Arrive = Arrive.RISE, distance: Dp = 18.dp): Modifier {
    val a = remember(key) { Animatable(if (Motion.reduced) 0.4f else 0f) }
    LaunchedEffect(key) { if (Motion.reduced) a.animateTo(1f, androidx.compose.animation.core.tween(Motion.QUICK)) else a.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)) }
    return graphicsLayer {
        val t = a.value
        val rest = if (Motion.reduced) 0f else 1f - t
        alpha = (t * 1.6f).coerceAtMost(1f)
        when (how) {
            Arrive.RISE -> translationY = rest * distance.toPx()
            Arrive.FROM_RIGHT -> translationX = rest * distance.toPx() * 2.5f
            Arrive.FROM_LEFT -> translationX = -rest * distance.toPx() * 2.5f
            Arrive.GROW -> {
                val s = 0.94f + 0.06f * t
                scaleX = s; scaleY = s
                transformOrigin = TransformOrigin(0.5f, 0.35f)
                translationY = rest * distance.toPx() * 0.6f
            }
        }
    }
}

/**
 * Content that folds open and shut downwards, from the top edge (a list under its heading, more text under "More"):
 * it grows down and fades in, and folds back up. Never sideways. With "reduce motion", a quick fade.
 */
@Composable
fun Unfold(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val enter = if (Motion.reduced) androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(Motion.QUICK))
        else androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(Motion.ENTER, easing = androidx.compose.animation.core.FastOutSlowInEasing), expandFrom = androidx.compose.ui.Alignment.Top) +
            androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(Motion.ENTER - 60, delayMillis = 60))
    val exit = if (Motion.reduced) androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(Motion.QUICK))
        else androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(Motion.EXIT - 60, easing = androidx.compose.animation.core.FastOutSlowInEasing), shrinkTowards = androidx.compose.ui.Alignment.Top) +
            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(Motion.QUICK))
    androidx.compose.animation.AnimatedVisibility(visible, modifier, enter = enter, exit = exit) { content() }
}
