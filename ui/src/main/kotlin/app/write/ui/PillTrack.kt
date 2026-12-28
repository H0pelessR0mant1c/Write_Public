package app.write.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * How the highlight pill moves (1.6.10, Settings › Appearance): "ink" draws in to a dot and swells again at the new
 * label; "slide" keeps its size, glides across and settles into place with a small notch (a hair past, back, and a
 * light tick), for people who'd rather it didn't react so much.
 */
val LocalPillMotion = androidx.compose.runtime.staticCompositionLocalOf { "ink" }

/**
 * A row of labels with one highlighted by a pill that moves like a drop of ink: on a change it draws in to a dot,
 * glides across and swells again at the new label; it can be dragged along the row with a finger (snapping to the
 * nearest label on release, with a tick of haptics at each one). Labels under the pill are drawn in the pill's own
 * colour, clipped to its shape, so a label is half light and half dark as the pill passes over it.
 * [selected] -1 means none of them (the pill is hidden until one is picked).
 */
@Composable
fun PillTrack(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fill: Boolean = true,
    tags: List<String> = labels.map { "seg-$it" },
    dots: List<Boolean> = emptyList(),
    style: TextStyle = Type.label,
    itemPadding: PaddingValues = PaddingValues(horizontal = 6.dp, vertical = 7.dp),
    outlined: Boolean = false,
) {
    val p = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val slide = LocalPillMotion.current == "slide"
    val shape = RoundedCornerShape(99.dp)
    val bounds = remember(labels.size) { mutableStateListOf<Rect?>().apply { repeat(labels.size) { add(null) } } }
    val progress = remember { Animatable(1f) }
    var from by remember { mutableStateOf<Rect?>(null) }
    var target by remember { mutableIntStateOf(selected) }
    var dragX by remember { mutableStateOf<Float?>(null) }
    var dragNearest by remember { mutableIntStateOf(-1) }

    fun nearest(x: Float): Int = bounds.withIndex().filter { it.value != null }.minByOrNull { abs(it.value!!.center.x - x) }?.index ?: selected

    fun pill(): Rect? {
        if (target < 0 && dragX == null) return null
        val to = bounds.getOrNull(target.coerceAtLeast(0)) ?: return null
        dragX?.let { x ->
            val w = to.width * 0.78f; val h = to.height * 0.86f
            val lo = bounds.firstOrNull()?.left ?: 0f; val hi = bounds.lastOrNull()?.right ?: x
            val cx = x.coerceIn(lo + w / 2, hi - w / 2)
            return Rect(cx - w / 2, to.center.y - h / 2, cx + w / 2, to.center.y + h / 2)
        }
        val t = progress.value
        val a = from?.takeIf { !it.isEmpty } ?: return to
        if (slide) {
            // Same size all the way; [t] runs a hair past 1 and back (the notch), so the centre does too.
            val k = t.coerceIn(0f, 1f)
            val cx = a.center.x + (to.center.x - a.center.x) * t
            val cy = a.center.y + (to.center.y - a.center.y) * k
            val w = a.width + (to.width - a.width) * k; val h = a.height + (to.height - a.height) * k
            return Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        }
        val e = FastOutSlowInEasing.transform(t)
        val cx = a.center.x + (to.center.x - a.center.x) * e
        // How far it travels decides how far it draws in: next door barely shrinks, across the bar becomes a dot.
        val reach = (abs(to.center.x - a.center.x) / to.width.coerceAtLeast(1f)).coerceIn(0f, 1.6f) / 1.6f
        val bump = sin(PI * t).toFloat() * reach
        val dot = to.height * 0.42f
        val w0 = a.width + (to.width - a.width) * e
        val h0 = a.height + (to.height - a.height) * e
        val w = w0 + (dot - w0) * bump * 0.92f
        val h = h0 + (dot - h0) * bump * 0.8f
        val cy = a.center.y + (to.center.y - a.center.y) * e
        return Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    fun glideTo(i: Int) {
        from = pill()
        target = i
        if (i < 0) { dragX = null; return }
        dragX = null
        scope.launch {
            progress.snapTo(0f)
            if (slide) {
                // A quick glide that runs a few per cent past and settles back: the notch. Then a light tick.
                progress.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 700f))
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            } else progress.animateTo(1f, tween(480))
        }
    }

    LaunchedEffect(selected) { if (selected != target) glideTo(selected) else if (dragX != null) glideTo(selected) }

    val track = if (outlined && !p.material) Modifier.border(1.dp, p.line, shape) else Modifier.background(p.s1)
    Row(
        modifier.then(if (fill) Modifier.fillMaxWidth() else Modifier).clip(shape).then(track).padding(3.dp)
            .drawBehind {
                val r = pill() ?: return@drawBehind
                drawRoundRect(p.pill, r.topLeft, r.size, CornerRadius(r.height / 2))
            }
            .pointerInput(labels.size) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> dragX = o.x; dragNearest = nearest(o.x) },
                    onHorizontalDrag = { ch, dx ->
                        ch.consume()
                        val x = (dragX ?: ch.position.x) + dx
                        dragX = x
                        val n = nearest(x)
                        if (n != dragNearest) { dragNearest = n; haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                    },
                    onDragEnd = {
                        val n = nearest(dragX ?: 0f)
                        glideTo(n)
                        if (n != selected) onSelect(n)
                    },
                    onDragCancel = { if (selected >= 0) glideTo(selected) else { dragX = null } },
                )
            },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        labels.forEachIndexed { i, label ->
            Box(
                Modifier.then(if (fill) Modifier.weight(1f) else Modifier)
                    .onPlaced { c -> bounds[i] = Rect(c.positionInParent(), c.size.toSize()) }
                    .clip(shape)
                    .clickable(role = Role.Tab) { if (i != selected) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onSelect(i) } }
                    .testTag(tags.getOrElse(i) { "seg-$label" })
                    .padding(itemPadding),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = style, color = p.muted, maxLines = 1)
                // The same label in the pill's colour, visible only where the pill is.
                Text(label, style = style, color = p.accentOnPill, maxLines = 1, modifier = Modifier.drawWithContent {
                    val r = pill() ?: return@drawWithContent
                    val me = bounds.getOrNull(i) ?: return@drawWithContent
                    // This text sits inside the item's padding: work out its offset from the item's own box.
                    val ox = me.left + (me.width - size.width) / 2
                    val oy = me.top + (me.height - size.height) / 2
                    val local = r.translate(Offset(-ox, -oy))
                    if (local.right <= 0f || local.left >= size.width) return@drawWithContent
                    val path = Path().apply { addRoundRect(RoundRect(local, CornerRadius(local.height / 2))) }
                    clipPath(path) { this@drawWithContent.drawContent() }
                })
                if (dots.getOrElse(i) { false } && i != selected) Box(Modifier.align(Alignment.TopEnd).size(6.dp).clip(CircleShape).background(p.accent))
            }
        }
    }
}
