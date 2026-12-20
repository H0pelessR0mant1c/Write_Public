package app.write.ui

import androidx.compose.ui.text.withStyle

import androidx.compose.ui.graphics.luminance

import androidx.compose.ui.semantics.role

import androidx.compose.ui.semantics.stateDescription

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Text pill buttons, all the same height (the concept's "uniform bubbles"). Flat: outlined; Material You: tinted. */
@Composable
fun Pill(text: String, on: Boolean = false, enabled: Boolean = true, danger: Boolean = false, icon: ImageVector? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(99.dp)
    Row(
        Modifier.heightIn(min = 34.dp).clip(shape)
            .then(when { on -> Modifier.background(p.pill); p.material -> Modifier.background(p.s1); else -> Modifier.border(1.dp, p.line, shape) })
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        val c = when { !enabled -> p.muted; on -> p.onPill; danger -> p.danger; else -> p.fg }
        if (icon != null) { Icon(icon, c, 16.dp); Spacer(Modifier.width(6.dp)) }
        Text(text, style = Type.label.copy(fontWeight = if (p.material || on) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.SemiBold), color = c, maxLines = 1)
    }
}

/** The main action of a sheet: filled with the pill colour (Flat) or the accent (Material You). */
@Composable
fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    val bg = if (p.material) p.accent else p.pill
    val fg = if (p.material) p.onAccent else p.onPill
    Row(modifier.heightIn(min = 42.dp).clip(RoundedCornerShape(99.dp)).background(if (enabled) bg else p.s2)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) { Icon(icon, if (enabled) fg else p.muted, 18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, style = Type.label.copy(fontSize = Type.body.fontSize), color = if (enabled) fg else p.muted, maxLines = 1)
    }
}

/** A second-rank action next to [PrimaryButton]. */
@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(99.dp)
    Row(modifier.heightIn(min = 42.dp).clip(shape).then(if (p.material) Modifier.background(p.s2) else Modifier.border(1.dp, p.line, shape))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) { Icon(icon, if (enabled) p.fg else p.muted, 18.dp); Spacer(Modifier.width(8.dp)) }
        Text(text, style = Type.label.copy(fontSize = Type.body.fontSize), color = if (enabled) p.fg else p.muted, maxLines = 1)
    }
}

/** A round icon button (the concept's `.ibtn`). */
@Composable
fun IconButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, on: Boolean = false, tint: Color? = null,
               size: Dp = 38.dp, filled: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    Box(modifier.size(size).clip(CircleShape)
        .then(when { on -> Modifier.background(p.pill); filled || p.material -> Modifier.background(p.s1); else -> Modifier })
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center) {
        Icon(icon, when { !enabled -> p.line; on -> p.onPill; else -> tint ?: p.fg }, size * 0.53f)
    }
}

/** A row of options where exactly one is selected, in a rounded track (the concept's `.pills` / `.seg2`). */
@Composable
fun <T> Segmented(options: List<Pair<T, String>>, selected: T, modifier: Modifier = Modifier, fill: Boolean = false, onSelect: (T) -> Unit) {
    PillTrack(options.map { it.second }, options.indexOfFirst { it.first == selected }, { i -> onSelect(options[i].first) },
        modifier, fill = fill, itemPadding = PaddingValues(horizontal = if (fill) 6.dp else 14.dp, vertical = 7.dp), outlined = true)
}

/** Filter chip with an optional colour bar (notebook chips above the notes list). */
@Composable
fun Chip(text: String, on: Boolean, color: Color? = null, count: Int? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(99.dp)
    Row(Modifier.height(32.dp).clip(shape).then(when { on -> Modifier.background(p.pill); p.material -> Modifier.background(p.s1); else -> Modifier.border(1.dp, p.line, shape) })
        .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (color != null) { Box(Modifier.size(width = 3.dp, height = 13.dp).background(color, RoundedCornerShape(2.dp))); Spacer(Modifier.width(7.dp)) }
        Text(text, style = Type.label, color = if (on) p.onPill else if (p.material) p.fg else p.muted, maxLines = 1)
        if (count != null) { Spacer(Modifier.width(5.dp)); Text("$count", style = Type.small, color = if (on) p.onPill.copy(alpha = 0.7f) else p.muted) }
    }
}

/** Small tinted label, e.g. "Locks in 4:52", "Synced", "Fix" (the concept's `.achip`). */
@Composable
fun Tag(text: String, color: Color? = null, icon: ImageVector? = null, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val p = LocalPalette.current
    val c = color ?: p.accent
    Row(modifier.clip(RoundedCornerShape(99.dp)).background(c.copy(alpha = 0.16f)).border(1.dp, c.copy(alpha = 0.35f), RoundedCornerShape(99.dp))
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, c, 13.dp); Spacer(Modifier.width(5.dp)) }
        Text(text, style = Type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), color = c, maxLines = 1)
    }
}

/** "THEME", "PAPER": small uppercase heading above a group of settings. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Text(text.uppercase(), style = Type.caps, color = p.muted, modifier = modifier.padding(top = 18.dp, bottom = 8.dp))
}

/** A group of rows: a tinted rounded card in Material You, plain (rows divided by hairlines) in Flat. */
@Composable
fun Group(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().then(if (p.material) Modifier.clip(RoundedCornerShape(16.dp)).background(p.s1).padding(horizontal = 12.dp) else Modifier), content = content)
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(LocalPalette.current.line))
}

/** A settings-style row: label on the left, value or control on the right. */
@Composable
fun SettingRow(label: String, modifier: Modifier = Modifier, detail: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.body, color = p.fg)
            if (detail != null) Text(detail, style = Type.small, color = p.muted)
        }
        Spacer(Modifier.width(10.dp))
        trailing()
    }
}

/** On/off switch drawn in the app's own style. */
/** A tick box with a spoken name for screen readers. */
@Composable
fun Checkbox(on: Boolean, description: String, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp))
        .background(if (on) p.accent else Color.Transparent)
        .border(1.5.dp, if (on) p.accent else p.muted, RoundedCornerShape(6.dp))
        .semantics { contentDescription = description; stateDescription = if (on) "Ticked" else "Not ticked"; role = Role.Checkbox }
        .clickable(enabled = enabled) { onChange(!on) }, contentAlignment = Alignment.Center) {
        if (on) Icon(Icons.check, if (p.accent.luminance() > 0.5f) Color.Black else Color.White, 16.dp)
    }
}

@Composable
fun Switch(on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    val track = if (on) (if (p.material || p.touches) p.accent else p.pill) else p.s2
    Box(Modifier.size(width = 46.dp, height = 28.dp).clip(RoundedCornerShape(99.dp)).background(track)
        .then(if (!on && !p.material) Modifier.border(1.dp, p.line, RoundedCornerShape(99.dp)) else Modifier)
        .clickable(enabled = enabled, role = Role.Switch) { onChange(!on) }.padding(3.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.size(22.dp).clip(CircleShape).background(if (on) (if (p.material || p.touches) p.onAccent else p.onPill) else p.muted))
    }
}

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    secret: Boolean = false, singleLine: Boolean = true, style: TextStyle = Type.body, leading: ImageVector? = null, round: Boolean = false,
    /** The keyboard's Done / Enter key, if it should do something (e.g. add the typed to-do). */
    onDone: (() -> Unit)? = null,
) {
    val p = LocalPalette.current
    val shape = RoundedCornerShape(if (round) 99.dp else 10.dp)
    BasicTextField(
        value = value, onValueChange = onChange, singleLine = singleLine,
        textStyle = style.copy(color = p.fg), cursorBrush = SolidColor(p.accent),
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        // Password fields: no autocorrect/learning (MASVS-STORAGE: keyboard caches).
        keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
            else if (onDone != null) KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done) else KeyboardOptions.Default,
        keyboardActions = if (onDone != null) androidx.compose.foundation.text.KeyboardActions(onDone = { onDone() }) else androidx.compose.foundation.text.KeyboardActions.Default,
        modifier = modifier.fillMaxWidth().clip(shape).then(if (p.material) Modifier.background(p.s1) else Modifier.border(1.dp, p.line, shape))
            .padding(horizontal = if (round) 16.dp else 12.dp, vertical = 11.dp),
        decorationBox = { inner ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (leading != null) { Icon(leading, p.muted, 18.dp); Spacer(Modifier.width(10.dp)) }
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, style = style, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            }
        },
    )
}

/** An underlined field with a small label above, as in the vault and save sheets (`.field`). */
@Composable
fun LabeledField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, secret: Boolean = false,
                 singleLine: Boolean = true, style: TextStyle = Type.body, trailing: @Composable RowScope.() -> Unit = {}) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, style = Type.small, color = p.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(value, onChange, singleLine = singleLine, textStyle = style.copy(color = p.fg), cursorBrush = SolidColor(p.accent),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = if (secret) KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false) else KeyboardOptions.Default,
                modifier = Modifier.weight(1f).padding(vertical = 6.dp))
            trailing()
        }
        Hairline()
    }
}

/** A floating rounded panel (snackbar, save sheet). */
@Composable
fun Floating(modifier: Modifier = Modifier, inverted: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Column(modifier.shadow(18.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
        .background(if (inverted) p.pill else if (p.material) p.s1 else p.bg)
        .then(if (!inverted && !p.material) Modifier.border(1.dp, p.line, RoundedCornerShape(16.dp)) else Modifier), content = content)
}

/** A toolbar of pills: wraps onto more lines on wide screens, scrolls sideways on narrow phones. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ToolBar(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth >= 600.dp) androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) { content() }
        else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { content() }
    }
}

/** A screen header: optional back arrow, a title, a small note after it, and actions on the right. */
@Composable
fun Header(title: String, modifier: Modifier = Modifier, note: String? = null, onBack: (() -> Unit)? = null, serif: Boolean = false,
           noteBelow: Boolean = false, actions: @Composable RowScope.() -> Unit = {}) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) { IconButton(Icons.back, "Back", size = 40.dp, onClick = onBack); Spacer(Modifier.width(4.dp)) }
        if (noteBelow) androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(title, style = if (serif) Type.title else Type.screen, color = p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, style = Type.small, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = if (serif) Type.title else Type.screen, color = p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            if (note != null) { Spacer(Modifier.width(8.dp)); Text(note, style = Type.small, color = p.muted, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 4.dp)) }
        }
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Coloured square with initials, for vault items and devices. */
@Composable
fun Monogram(text: String, color: Color, size: Dp = 38.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(color), contentAlignment = Alignment.Center) {
        Text(text.take(2).uppercase(), style = Type.label.copy(fontSize = (size.value * 0.4f).let { androidx.compose.ui.unit.TextUnit(it, androidx.compose.ui.unit.TextUnitType.Sp) }), color = Color.White)
    }
}

/**
 * A line between two columns that can be dragged to resize them (wide screens). Double-click puts the default width
 * back. [onDrag] gets the movement in dp.
 */
@Composable
fun ColumnDivider(tag: String, onDrag: (Float) -> Unit, onDone: () -> Unit, onReset: () -> Unit) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    var active by remember { mutableStateOf(false) }
    // The handlers change as the columns do; the gesture keeps running, so it must always call the latest ones (in
    // 1.5 it kept the first, and each drag step only nudged the original width).
    val drag by androidx.compose.runtime.rememberUpdatedState(onDrag)
    val done by androidx.compose.runtime.rememberUpdatedState(onDone)
    val reset by androidx.compose.runtime.rememberUpdatedState(onReset)
    Box(Modifier.width(7.dp).fillMaxHeight()
        .then(platform.resizePointer?.let { Modifier.pointerHoverIcon(it) } ?: Modifier)
        .pointerInput(Unit) {
            detectHorizontalDragGestures(onDragStart = { active = true }, onDragEnd = { active = false; done() }, onDragCancel = { active = false; done() }) { c, d ->
                c.consume(); drag(with(density) { d.toDp().value })
            }
        }
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { reset(); done() }) }
        .testTag(tag), contentAlignment = Alignment.Center) {
        Box(Modifier.width(if (active) 2.dp else 1.dp).fillMaxHeight().background(if (active) p.accent else p.line))
    }
}

/** Widths of the resizable columns, and how to change them, for the screens inside the main layout. */
class ColumnsState(val list: Float, val besidePage: Float, val onListDrag: (Float) -> Unit, val onDone: () -> Unit, val onListReset: () -> Unit,
                   /** The notes list's own divider: like [onListDrag], but dragged past its least width it folds into the sidebar. */
                   val onNotesListDrag: (Float) -> Unit = onListDrag)

val LocalColumns = androidx.compose.runtime.compositionLocalOf<ColumnsState?> { null }

/**
 * How the wide layout is arranged right now: whether the notes list lives in the sidebar, and whether the window is
 * narrow enough for the list to step aside while a note is open.
 */
data class LayoutMode(val listInSidebar: Boolean = false, val narrow: Boolean = false)

val LocalLayoutMode = androidx.compose.runtime.compositionLocalOf { LayoutMode() }

/** Lets the note's breadcrumb switch notes when the list isn't on screen: the notes beside this one and how to open one. */
class NoteSwitcher(val notes: List<app.write.core.model.Note>, val open: (String) -> Unit, val showList: (() -> Unit)?)

val LocalNoteSwitcher = androidx.compose.runtime.compositionLocalOf<NoteSwitcher?> { null }

/** The Write wordmark; with colour touches on, its "i" takes the chosen colour (one small detail, not the word). */
@Composable
fun Wordmark(style: androidx.compose.ui.text.TextStyle = Type.wordmark, color: Color = LocalPalette.current.fg, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Text(androidx.compose.ui.text.buildAnnotatedString {
        append("Wr")
        if (p.touches) withStyle(androidx.compose.ui.text.SpanStyle(color = p.accent)) { append("i") } else append("i")
        append("te")
    }, style = style, color = color, modifier = modifier.semantics { contentDescription = "Write" })
}

/**
 * One short line, with the longer explanation behind "More" (expands in place). Used in Settings so each setting
 * reads in a glance; warnings that matter stay visible.
 */
@Composable
fun Explain(short: String, more: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    if (more.isBlank()) { Text(short, style = Type.small, color = p.muted, modifier = modifier.padding(top = 6.dp)); return }
    Column(modifier.padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(short, style = Type.small, color = p.muted, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(6.dp))
            Text(if (open) "Less" else "More", style = Type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = p.accent,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { open = !open }.padding(horizontal = 4.dp, vertical = 2.dp).testTag("more"))
        }
        androidx.compose.animation.AnimatedVisibility(open) { Text(more, style = Type.small, color = p.muted, modifier = Modifier.padding(top = 4.dp)) }
    }
}

/**
 * The screen's real shape: its corner radius (what the phone reports, or the person's own setting under Settings ›
 * Appearance › Screen edges) and an extra edge margin, both in dp. 0 on Windows and on square screens.
 */
data class ScreenShape(val corner: Float = 0f, val margin: Float = 0f) {
    /** Side and bottom inset for a floating pill of height [pillDp], so its ends sit concentric with the screen's corners. */
    fun inset(pillDp: Float, min: Float): Float = maxOf(min, corner - pillDp / 2f) + margin
}

val LocalScreenShape = androidx.compose.runtime.compositionLocalOf { ScreenShape() }
