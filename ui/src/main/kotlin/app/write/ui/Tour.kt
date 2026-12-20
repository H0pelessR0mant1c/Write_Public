package app.write.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/** One step of a tour: what it points at (a [tourTarget] key), and what it says. */
class TourStep(val target: String?, val title: String, val text: String)

/**
 * A short tour the first time each part of Write is opened: a few steps, each lighting up the real thing on screen.
 * Skippable, shown once per part (Settings › "Show the tour again" brings them back).
 */
object Tours {
    /** Where things are on screen, by key, as last laid out. */
    val targets = mutableStateMapOf<String, Rect>()

    val parts: Map<String, List<TourStep>> = mapOf(
        "notes" to listOf(
            TourStep("new-note", "Start a note", "The + starts a note. The pen beside it starts a drawing; the scanner reads text from a photo, on this device."),
            TourStep("notes-search", "Find anything", "Search covers every note, including text read from pictures."),
            TourStep("notebook-chips", "Notebooks", "Keep things apart in notebooks, each with its own paper and cover. Open one as a book to turn its pages."),
        ),
        "reminders" to listOf(
            TourStep("quick-reminder", "Type a to-do", "“Call Sam fri 9am” becomes a reminder; “buy stamps” a to-do with no alarm. Press Enter."),
            TourStep("todo-handle", "All the details", "Swipe the field up (or tap here) for the full card: date, repeats, alerts, a notebook, a picture."),
        ),
        "planner" to listOf(
            TourStep("plan-views", "Day, week, month, year", "Each day is a page you can write on; the month and year show how it's going."),
            TourStep("plan-add-handle", "Add in one line", "Swipe up here to add a to-do, an event (“lunch 1pm” also reminds you) or a note to the day you're on."),
            TourStep("edit-trackers", "Keep track", "Pick what you track: mood, water, sleep, spending and more, or your own. The gear on a tracker sets its goal or limit."),
            TourStep("plan-scan-open", "Scan it in", "A receipt goes into Spending, a bill becomes a reminder, a list becomes to-dos."),
        ),
        "vault" to listOf(
            TourStep("vault-new", "Your passwords", "Logins, cards, Wi-Fi and PINs, behind a second lock. Write can fill them into apps and sites."),
        ),
        // Simple mode's own tour: shorter, and only about what's there.
        "simple-notes" to listOf(
            TourStep("new-note", "Start a note", "Tap + and type. A list, a picture, a drawing, scanned text or a reminder are one tap away in the note's bar."),
            TourStep("notes-search", "Find anything", "Search covers every note, including text read from pictures."),
            TourStep("simple-view", "List or cards", "Switch how your notes look. Settings and the lock are beside it."),
        ),
        "simple-planner" to listOf(
            TourStep("plan-views", "Today and the week", "What's on, your to-dos, a note for the day, and how you're doing for mood and water."),
            TourStep("plan-add-handle", "Add in one line", "Swipe up here to add a to-do, or an event: “lunch 1pm” also reminds you."),
        ),
        "devices" to listOf(
            TourStep("pair-code", "Your other devices", "Show a code here and enter it on your other device. They sync over your own Wi-Fi, encrypted end to end; nothing goes through a server."),
        ),
    )
}

/** Marks something a tour step can point at. */
fun Modifier.tourTarget(key: String): Modifier = onGloballyPositioned { Tours.targets[key] = it.boundsInRoot() }

/** Shows [part]'s tour over everything if it hasn't been seen; marks it seen when finished or skipped. */
@Composable
fun TourHost(state: AppState, part: String?) {
    val steps = part?.let { Tours.parts[it] } ?: return
    if (part in state.securePrefs.toursSeen || state.session == null) return
    var at by remember(part) { mutableIntStateOf(0) }
    fun done() = state.updateSecure { it.copy(toursSeen = it.toursSeen + part) }
    val step = steps.getOrNull(at) ?: run { done(); return }
    val p = LocalPalette.current
    val density = LocalDensity.current
    // Targets are measured from the window's top-left; the tour may sit lower (below a status bar, say), so they're
    // moved into the tour's own coordinates. Without this the ring landed one status bar too low on phones.
    var origin by remember { mutableStateOf(Offset.Zero) }
    val target = step.target?.let { Tours.targets[it] }?.takeIf { it.width > 0f }?.translate(-origin)
    LocalPlatform.current.BackHandler(true) { done() }
    // Taps outside the card do nothing (they don't reach the screen beneath), without merging the card into the backdrop.
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.boundsInRoot().topLeft }.testTag("tour").pointerInput(Unit) { detectTapGestures { } }) {
        val hole = target?.inflate(with(density) { 6.dp.toPx() })
        Canvas(Modifier.fillMaxSize()) {
            val dim = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                hole?.let { addRoundRect(RoundRect(it, CornerRadius(with(density) { 14.dp.toPx() }))) }
            }
            drawPath(dim, Color.Black.copy(alpha = 0.62f))
            hole?.let { drawRoundRect(p.accent, it.topLeft, it.size, CornerRadius(with(density) { 14.dp.toPx() }), style = Stroke(with(density) { 2.dp.toPx() })) }
        }
        // The card sits below what's lit up, or above it when that's near the bottom; centred without a target.
        val boxH = with(density) { maxHeight.toPx() }
        val cardW = minOf(maxWidth - 32.dp, 360.dp)
        val below = hole == null || hole.bottom < boxH * 0.6f
        val y = when { hole == null -> with(density) { (maxHeight / 2 - 90.dp).toPx() }; below -> hole.bottom + with(density) { 12.dp.toPx() }; else -> hole.top - with(density) { 190.dp.toPx() } }
        val x = with(density) { ((maxWidth - cardW) / 2).toPx() }
        Column(Modifier.offset { IntOffset(x.toInt(), y.toInt().coerceAtLeast(0)) }.width(cardW).clip(RoundedCornerShape(16.dp)).background(p.bg)
            .border(1.dp, p.line, RoundedCornerShape(16.dp)).padding(16.dp).testTag("tour-card")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(step.title, style = Type.h2, color = p.fg, modifier = Modifier.weight(1f))
                Text("${at + 1} of ${steps.size}", style = Type.small, color = p.muted)
            }
            Text(step.text, style = Type.body, color = p.fg, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Skip", style = Type.label, color = p.muted, modifier = Modifier.clip(RoundedCornerShape(99.dp)).clickable { done() }.padding(horizontal = 10.dp, vertical = 8.dp).testTag("tour-skip"))
                Spacer(Modifier.weight(1f))
                PrimaryButton(if (at == steps.lastIndex) "Got it" else "Next", modifier = Modifier.testTag("tour-next")) { if (at == steps.lastIndex) done() else at++ }
            }
        }
    }
}
