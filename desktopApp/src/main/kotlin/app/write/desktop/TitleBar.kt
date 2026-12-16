package app.write.desktop

import androidx.compose.foundation.layout.size

import androidx.compose.ui.platform.testTag

import androidx.compose.foundation.gestures.awaitFirstDown

import androidx.compose.foundation.gestures.awaitEachGesture

import androidx.compose.ui.input.pointer.pointerInput

import androidx.compose.ui.input.pointer.pointerHoverIcon

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import app.write.ui.Icon
import app.write.ui.Icons
import app.write.ui.LocalPalette
import app.write.ui.Type

/**
 * Write's own slim title bar for the borderless window. The empty part is the caption (Windows handles dragging,
 * double-click and snapping there, see [Borderless]); the three buttons at the right are ordinary buttons.
 */
@Composable
fun TitleBar(ws: WindowState, frame: Borderless, onMinimise: () -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().height(34.dp).background(p.bg).onGloballyPositioned { frame.titleHeight = it.size.height },
        verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(14.dp))
        Text("Write", style = Type.small, color = p.muted)
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxHeight().onGloballyPositioned { frame.buttonsWidth = it.size.width }) {
            CaptionButton(Icons.minus, "Minimise", onClick = onMinimise)
            val max = ws.placement == WindowPlacement.Maximized
            CaptionButton(if (max) Icons.winRestore else Icons.winMax, if (max) "Restore" else "Maximise") {
                ws.placement = if (max) WindowPlacement.Floating else WindowPlacement.Maximized
            }
            CaptionButton(Icons.close, "Close", close = true, onClick = onClose)
        }
    }
}

@Composable
private fun CaptionButton(icon: ImageVector, description: String, close: Boolean = false, onClick: () -> Unit) {
    val p = LocalPalette.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    Box(Modifier.width(46.dp).fillMaxHeight()
        .background(when { hovered && close -> Color(0xFFC42B1C); hovered -> p.s2; else -> Color.Transparent })
        .hoverable(source).clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Icon(icon, if (hovered && close) Color.White else p.fg, 15.dp)
    }
}

/**
 * Invisible strips along the window's edges and corners (about 6 px) with the matching resize pointers. Dragging one
 * resizes the window directly: the new bounds follow the pointer's position on screen, and the window's minimum size
 * is kept. (Asking Windows to run its own sizing loop, as 1.6.0 did, didn't follow the mouse with Compose's window.)
 */
@Composable
fun androidx.compose.foundation.layout.BoxScope.ResizeEdges(window: java.awt.Window) {
    val edge = 6.dp; val corner = 12.dp
    @Composable fun strip(m: Modifier, e: Borderless.Edge, cursor: Int) = Box(m
        .pointerHoverIcon(androidx.compose.ui.input.pointer.PointerIcon(java.awt.Cursor(cursor)))
        .pointerInput(e) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val start = window.bounds
                val p0 = java.awt.MouseInfo.getPointerInfo()?.location ?: return@awaitEachGesture
                while (true) {
                    val ev = awaitPointerEvent()
                    val c = ev.changes.firstOrNull() ?: break
                    if (!c.pressed) break
                    c.consume()
                    val p = java.awt.MouseInfo.getPointerInfo()?.location ?: continue
                    window.bounds = Resize.bounds(start, e, p.x - p0.x, p.y - p0.y, window.minimumSize.width, window.minimumSize.height)
                }
            }
        }
        .testTag("resize-${e.name.lowercase()}"))
    strip(Modifier.align(Alignment.CenterStart).width(edge).fillMaxHeight(), Borderless.Edge.LEFT, java.awt.Cursor.W_RESIZE_CURSOR)
    strip(Modifier.align(Alignment.CenterEnd).width(edge).fillMaxHeight(), Borderless.Edge.RIGHT, java.awt.Cursor.E_RESIZE_CURSOR)
    strip(Modifier.align(Alignment.TopCenter).height(edge).fillMaxWidth(), Borderless.Edge.TOP, java.awt.Cursor.N_RESIZE_CURSOR)
    strip(Modifier.align(Alignment.BottomCenter).height(edge).fillMaxWidth(), Borderless.Edge.BOTTOM, java.awt.Cursor.S_RESIZE_CURSOR)
    strip(Modifier.align(Alignment.TopStart).size(corner), Borderless.Edge.TOPLEFT, java.awt.Cursor.NW_RESIZE_CURSOR)
    strip(Modifier.align(Alignment.TopEnd).size(corner), Borderless.Edge.TOPRIGHT, java.awt.Cursor.NE_RESIZE_CURSOR)
    strip(Modifier.align(Alignment.BottomStart).size(corner), Borderless.Edge.BOTTOMLEFT, java.awt.Cursor.SW_RESIZE_CURSOR)
    strip(Modifier.align(Alignment.BottomEnd).size(corner), Borderless.Edge.BOTTOMRIGHT, java.awt.Cursor.SE_RESIZE_CURSOR)
}

/** New window bounds for a drag of ([dx], [dy]) screen pixels on [edge], never smaller than the minimum size. */
object Resize {
    fun bounds(start: java.awt.Rectangle, edge: Borderless.Edge, dx: Int, dy: Int, minW: Int, minH: Int): java.awt.Rectangle {
        var x = start.x; var y = start.y; var w = start.width; var h = start.height
        val left = edge in setOf(Borderless.Edge.LEFT, Borderless.Edge.TOPLEFT, Borderless.Edge.BOTTOMLEFT)
        val right = edge in setOf(Borderless.Edge.RIGHT, Borderless.Edge.TOPRIGHT, Borderless.Edge.BOTTOMRIGHT)
        val top = edge in setOf(Borderless.Edge.TOP, Borderless.Edge.TOPLEFT, Borderless.Edge.TOPRIGHT)
        val bottom = edge in setOf(Borderless.Edge.BOTTOM, Borderless.Edge.BOTTOMLEFT, Borderless.Edge.BOTTOMRIGHT)
        if (right) w = maxOf(minW, start.width + dx)
        if (bottom) h = maxOf(minH, start.height + dy)
        if (left) { w = maxOf(minW, start.width - dx); x = start.x + start.width - w }
        if (top) { h = maxOf(minH, start.height - dy); y = start.y + start.height - h }
        return java.awt.Rectangle(x, y, w, h)
    }
}
