package app.write.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.write.core.crypto.Rng
import app.write.core.model.Block
import app.write.core.model.Note
import app.write.core.model.Notebook
import app.write.core.model.ParaStyle
import app.write.core.model.Span
import app.write.core.notes.NoteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import app.write.core.model.SpanStyle as Mark

/** Editable copy of one note. Changes are saved after a short pause, when switching notes, and before locking. */
class EditorState(private val repo: NoteRepository, initial: Note) {
    val id = initial.id
    private var base = initial
    var title by mutableStateOf(initial.title)
    val blocks = mutableStateListOf<Block>().apply { addAll(initial.blocks.ifEmpty { listOf(Block.Paragraph(Rng.id(), "")) }) }
    val values = mutableStateMapOf<String, TextFieldValue>()
    val focus = HashMap<String, FocusRequester>()
    var focused by mutableStateOf<String?>(null)
    var pendingFocus by mutableStateOf<Pair<String, Int>?>(null)
    var edits by mutableIntStateOf(0)
        private set
    var saveError by mutableStateOf<String?>(null)
    /** The drawing open full screen, if any. */
    var inking by mutableStateOf<String?>(null)
    /** Wide screens: writing on the left, the drawing [inking] on the right. */
    var split by mutableStateOf(false)

    /** Opens the split view with the note's last free drawing, or a new one at the end. */
    fun openSplit() {
        val d = blocks.lastOrNull { it is Block.Drawing && it.guide.isEmpty() } as? Block.Drawing
            ?: Block.Drawing(Rng.id(), height = 1400).also { insertAfter(blocks.lastOrNull()?.id, it, null) }
        split = true; inking = d.id
    }
    fun closeSplit() { split = false; inking = null; flush() }
    /** Reading mode: the note is shown as text, nothing can be changed by accident. */
    var reading by mutableStateOf(false)
    /**
     * A table, picture, file or drawing marked for removal by Backspace from the line below it. The first Backspace
     * marks it, the second removes it, so one stray key can't wipe a table full of data. Anything else unmarks it.
     */
    var marked by mutableStateOf<String?>(null)
    /** Table cell to focus next: (table id, row, column). */
    var pendingCell by mutableStateOf<Triple<String, Int, Int>?>(null)

    /**
     * Backspace in an empty table cell. An empty row is removed, then an empty column, and a table with nothing left
     * in it is removed; otherwise the caret moves back one cell. Returns true if handled. All of it can be undone.
     */
    fun tableBackspace(tableId: String, r: Int, c: Int): Boolean {
        val i = index(tableId); if (i < 0) return false
        val t = blocks[i] as? Block.Table ?: return false
        val cols = t.rows.maxOfOrNull { it.size } ?: 0
        fun cell(rr: Int, cc: Int) = t.rows.getOrNull(rr)?.getOrNull(cc).orEmpty()
        if (cell(r, c).isNotEmpty()) return false
        lastSnap = 0  // each removal is its own undo step
        val rowEmpty = (0 until cols).all { cell(r, it).isEmpty() }
        val colEmpty = t.rows.indices.all { cell(it, c).isEmpty() }
        when {
            rowEmpty && t.rows.size == 1 -> {
                // Nothing left: the table goes, and the caret moves to the text next to it.
                val after = blocks.getOrNull(i + 1)?.takeIf { it is Block.Paragraph || it is Block.Check }
                val before = blocks.getOrNull(i - 1)?.takeIf { it is Block.Paragraph || it is Block.Check }
                remove(tableId)
                when {
                    before != null -> pendingFocus = before.id to textOf(before).length
                    after != null -> pendingFocus = after.id to 0
                }
            }
            rowEmpty -> { replace(i, t.copy(rows = t.rows.filterIndexed { k, _ -> k != r })); pendingCell = Triple(tableId, maxOf(0, r - 1), c) }
            colEmpty && cols > 1 -> { replace(i, t.copy(rows = t.rows.map { row -> row.filterIndexed { k, _ -> k != c } })); pendingCell = Triple(tableId, r, maxOf(0, c - 1)) }
            c > 0 -> pendingCell = Triple(tableId, r, c - 1)
            r > 0 -> pendingCell = Triple(tableId, r - 1, cols - 1)
            else -> return false
        }
        return true
    }

    /**
     * Backspace at the start of a plain line right below a table, picture, file or drawing: the first press marks it,
     * the second removes it. Returns false if the line isn't below one (normal Backspace applies).
     */
    fun backspaceBelowBlock(lineId: String): Boolean {
        val i = index(lineId); if (i < 1) return false
        val cur = blocks[i]
        val above = blocks[i - 1]
        if (above is Block.Paragraph || above is Block.Check || cur is Block.Check || (cur is Block.Paragraph && cur.style != ParaStyle.BODY)) return false
        if (marked == above.id) { marked = null; remove(above.id); pendingFocus = cur.id to 0 } else marked = above.id
        return true
    }

    /** Styles to apply to the next typed text (bold pressed with nothing selected). */
    var typing by mutableStateOf<Set<Mark>>(emptySet())

    // ---- undo ----
    private data class Snapshot(val title: String, val blocks: List<Block>)
    private val undoStack = ArrayList<Snapshot>()
    private val redoStack = ArrayList<Snapshot>()
    private var lastSnap = 0L
    private var restoring = false
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    private fun snap() = Snapshot(title, blocks.toList())
    init { undoStack += snap() }

    fun changed() {
        edits++
        if (restoring) return
        val now = System.currentTimeMillis()
        val s = snap()
        // Typing is grouped: a pause of a second, or a structural change, starts a new undo step.
        if (now - lastSnap > 1000 || undoStack.lastOrNull()?.blocks?.size != s.blocks.size) { undoStack += s; if (undoStack.size > 100) undoStack.removeAt(0) }
        else undoStack[undoStack.size - 1] = s
        lastSnap = now
        redoStack.clear()
        canUndo = undoStack.size > 1; canRedo = false
    }

    private fun restore(s: Snapshot) {
        restoring = true
        title = s.title
        blocks.clear(); blocks.addAll(s.blocks)
        values.clear()
        edits++
        restoring = false
    }

    fun undo() {
        if (undoStack.size < 2) return
        redoStack += undoStack.removeAt(undoStack.size - 1)
        restore(undoStack.last()); lastSnap = 0
        canUndo = undoStack.size > 1; canRedo = true
    }

    fun redo() {
        val s = redoStack.removeLastOrNull() ?: return
        undoStack += s; restore(s); lastSnap = 0
        canUndo = true; canRedo = redoStack.isNotEmpty()
    }

    fun value(b: Block): TextFieldValue = values.getOrPut(b.id) { TextFieldValue(textOf(b)) }
    fun requester(id: String) = focus.getOrPut(id) { FocusRequester() }

    fun build(): Note {
        var l = blocks.toList()
        fun emptyPara(b: Block) = b is Block.Paragraph && b.text.isEmpty() && b.style == ParaStyle.BODY
        // An empty trailing line is just where the cursor sits; it isn't stored.
        if (l.size > 1 && emptyPara(l.last())) l = l.dropLast(1)
        if (l.size == 1 && emptyPara(l[0])) l = emptyList()
        // The editor owns only the title and content; notebook, pin, trash state etc. come from the latest saved copy,
        // so changes made elsewhere (e.g. the notebook being deleted) are never overwritten by a stale editor.
        return (repo.get(id) ?: base).copy(title = title.trim().take(500), blocks = l)
    }

    /** Saves if anything changed. Returns false if the note no longer exists (e.g. deleted elsewhere). */
    fun flush(): Boolean {
        val current = repo.get(id) ?: return false
        val n = build()
        if (n == current) return true
        return try {
            base = repo.update(n); saveError = null; true
        } catch (e: NoSuchElementException) { false } catch (e: Exception) {
            saveError = "Couldn't save: ${e.message ?: "unknown error"}"; false
        }
    }

    fun setPinned(p: Boolean) { base = repo.update(build().copy(pinned = p)) }

    /** Rolls the note back to how it was at [at] (from its history); what it is now becomes a version too. */
    fun restoreVersion(at: Long): Boolean {
        flush()
        val n = repo.restoreVersion(id, at) ?: return false
        base = n; title = n.title
        values.clear(); focused = null; marked = null; inking = null; split = false
        blocks.clear(); blocks.addAll(n.blocks.ifEmpty { listOf(Block.Paragraph(Rng.id(), "")) })
        return true
    }
    fun setReminder(r: app.write.core.model.Reminder?) { base = repo.update(build().copy(reminder = r)) }
    fun setNotebook(id: String?) { base = repo.update(build().copy(notebookId = id)) }
    /** The saved note, kept in step with the repository so pin, reminder and notebook changes from anywhere show at once. */
    var live by mutableStateOf(initial)
    val note: Note get() = live

    // ---- block operations ----

    fun index(id: String) = blocks.indexOfFirst { it.id == id }

    fun setText(b: Block, v: TextFieldValue) {
        val i = index(b.id); if (i < 0) return
        val cur = blocks[i]
        // A new line typed in a checklist or list item starts the next item (or ends the list if the item was empty).
        val listStyle = (cur as? Block.Paragraph)?.style?.takeIf { it == ParaStyle.BULLET || it == ParaStyle.NUMBERED }
        if ((cur is Block.Check || listStyle != null) && v.text.contains('\n')) {
            val cut = v.text.indexOf('\n')
            val before = v.text.substring(0, cut); val after = v.text.substring(cut + 1).replace("\n", " ")
            if (before.isEmpty() && textOf(cur).isEmpty()) { values[cur.id] = TextFieldValue(after); replace(i, Block.Paragraph(cur.id, after)); return }
            values[cur.id] = TextFieldValue(before, TextRange(before.length))
            val spans = Spans.clamp(spansOf(cur), before.length)
            blocks[i] = if (cur is Block.Check) cur.copy(text = before, spans = spans) else (cur as Block.Paragraph).copy(text = before, spans = spans)
            insertAfter(cur.id, if (cur is Block.Check) Block.Check(Rng.id(), after) else Block.Paragraph(Rng.id(), after, listStyle!!), 0)
            return
        }
        val old = textOf(cur)
        if (v.text != old) marked = null
        values[cur.id] = v
        var spans = Spans.adjust(spansOf(cur), old, v.text)
        if (typing.isNotEmpty() && v.text.length > old.length) {
            val (start, len) = Spans.inserted(old, v.text)
            if (len > 0) typing.forEach { st -> spans = Spans.add(spans, start, start + len, st) }
        }
        val updated = when (cur) {
            is Block.Paragraph -> cur.copy(text = v.text, spans = spans)
            is Block.Check -> cur.copy(text = v.text, spans = spans)
            else -> return
        }
        if (updated != blocks[i]) { blocks[i] = updated; changed() }
    }

    /** Turns a style on or off for the selected text; with nothing selected, for what's typed next. */
    fun toggleMark(st: Mark) {
        val id = focused ?: return
        val i = index(id); if (i < 0) return
        val b = blocks[i]
        val v = value(b)
        val s = v.selection.min; val e = v.selection.max
        if (s == e) { typing = if (st in typing) typing - st else typing + st; return }
        val spans = spansOf(b)
        val next = if (Spans.covers(spans, s, e, st)) Spans.remove(spans, s, e, st) else Spans.add(spans, s, e, st)
        replace(i, when (b) { is Block.Paragraph -> b.copy(spans = next); is Block.Check -> b.copy(spans = next); else -> b })
    }

    fun marksAtCursor(): Set<Mark> {
        val id = focused ?: return typing
        val b = blocks.getOrNull(index(id)) ?: return typing
        val v = value(b)
        val s = v.selection.min; val e = v.selection.max
        if (s == e) return typing
        return Mark.entries.filter { Spans.covers(spansOf(b), s, e, it) }.toSet()
    }

    fun replace(i: Int, b: Block) { blocks[i] = b; changed() }

    /** Settings › Notes: ticked items move to the end of their checklist (and back up when unticked). */
    var sinkTicked = true

    fun toggleCheck(id: String) {
        val i = index(id); if (i < 0) return
        val b = blocks[i] as? Block.Check ?: return
        val t = b.copy(done = !b.done)
        blocks[i] = t
        if (sinkTicked) {
            // The run of checklist items this one belongs to.
            var lo = i; while (lo > 0 && blocks[lo - 1] is Block.Check) lo--
            var hi = i; while (hi < blocks.size - 1 && blocks[hi + 1] is Block.Check) hi++
            val dest = if (t.done) hi else (lo..hi).firstOrNull { it != i && (blocks[it] as Block.Check).done }?.let { if (it > i) it - 1 else it } ?: i
            if (dest != i) { blocks.removeAt(i); blocks.add(dest, t) }
        }
        changed()
    }

    fun insertAfter(id: String?, b: Block, focusAt: Int? = 0) {
        val i = id?.let { index(it) } ?: (blocks.size - 1)
        blocks.add(i + 1, b)
        if (b is Block.Paragraph || b is Block.Check) values[b.id] = TextFieldValue(textOf(b))
        // Keep a text line after a table/picture/file so there's always somewhere to type.
        if (b !is Block.Paragraph && b !is Block.Check && blocks.getOrNull(i + 2).let { it !is Block.Paragraph && it !is Block.Check }) {
            val p = Block.Paragraph(Rng.id(), ""); blocks.add(i + 2, p); values[p.id] = TextFieldValue("")
        }
        if (focusAt != null && (b is Block.Paragraph || b is Block.Check)) pendingFocus = b.id to focusAt
        changed()
    }

    fun remove(id: String) {
        val i = index(id); if (i < 0) return
        blocks.removeAt(i); values.remove(id); focus.remove(id)
        if (blocks.isEmpty()) blocks.add(Block.Paragraph(Rng.id(), ""))
        changed()
    }

    fun toggleChecklist(id: String) {
        val i = index(id); if (i < 0) return
        when (val b = blocks[i]) {
            is Block.Paragraph -> replace(i, Block.Check(b.id, b.text, false, b.spans))
            is Block.Check -> replace(i, Block.Paragraph(b.id, b.text, ParaStyle.BODY, b.spans))
            else -> {}
        }
    }

    fun setStyle(id: String, style: ParaStyle) {
        val i = index(id); if (i < 0) return
        val b = blocks[i] as? Block.Paragraph ?: (blocks[i] as? Block.Check)?.let { Block.Paragraph(it.id, it.text, ParaStyle.BODY, it.spans) } ?: return
        replace(i, b.copy(style = if (b.style == style && style != ParaStyle.BODY) ParaStyle.BODY else style))
    }

    fun cycleHeading(id: String) {
        val b = blocks.getOrNull(index(id)) as? Block.Paragraph
        setStyle(id, when (b?.style) { ParaStyle.BODY, null -> ParaStyle.H1; ParaStyle.H1 -> ParaStyle.H2; ParaStyle.H2 -> ParaStyle.QUOTE; else -> ParaStyle.BODY })
    }

    /** Keyboard behaviour inside text blocks. Returns true if the key was handled. */
    fun onKey(b: Block, e: KeyEvent): Boolean {
        if (e.type != KeyEventType.KeyDown) return false
        if (e.isCtrlPressed) when (e.key) {
            Key.B -> { toggleMark(Mark.BOLD); return true }
            Key.I -> { toggleMark(Mark.ITALIC); return true }
            Key.U -> { toggleMark(Mark.UNDERLINE); return true }
            Key.H -> { toggleMark(Mark.HIGHLIGHT); return true }
            else -> {}
        }
        val v = value(b)
        val i = index(b.id); if (i < 0) return false
        val caret = v.selection.start
        val collapsed = v.selection.collapsed
        if (e.key != Key.Backspace) marked = null
        when {
            e.key == Key.Backspace && collapsed && caret == 0 -> {
                val cur = blocks[i]
                if (backspaceBelowBlock(cur.id)) return true
                if (cur is Block.Check) { replace(i, Block.Paragraph(cur.id, cur.text, ParaStyle.BODY, cur.spans)); return true }
                if (cur is Block.Paragraph && cur.style != ParaStyle.BODY) { replace(i, cur.copy(style = ParaStyle.BODY)); return true }
                val prev = blocks.getOrNull(i - 1)
                if (prev is Block.Paragraph || prev is Block.Check) {
                    val pv = textOf(prev); val joined = pv + v.text
                    val merged = spansOf(prev) + spansOf(cur).map { it.copy(start = it.start + pv.length, end = it.end + pv.length) }
                    values[prev.id] = TextFieldValue(joined, TextRange(pv.length))
                    val pi = index(prev.id)
                    blocks[pi] = when (prev) { is Block.Paragraph -> prev.copy(text = joined, spans = merged); is Block.Check -> prev.copy(text = joined, spans = merged); else -> prev }
                    remove(b.id); pendingFocus = prev.id to pv.length
                    return true
                }
                if (v.text.isEmpty() && prev != null && blocks.size > 1) {
                    val next = blocks.getOrNull(i + 1); remove(b.id)
                    if (next is Block.Paragraph || next is Block.Check) pendingFocus = next.id to 0
                    return true
                }
            }
            e.key == Key.DirectionUp && collapsed && !v.text.substring(0, caret).contains('\n') -> {
                val prev = (i - 1 downTo 0).map { blocks[it] }.firstOrNull { it is Block.Paragraph || it is Block.Check } ?: return false
                pendingFocus = prev.id to textOf(prev).length; return true
            }
            e.key == Key.DirectionDown && collapsed && !v.text.substring(caret).contains('\n') -> {
                val next = (i + 1 until blocks.size).map { blocks[it] }.firstOrNull { it is Block.Paragraph || it is Block.Check } ?: return false
                pendingFocus = next.id to 0; return true
            }
        }
        return false
    }

    companion object {
        fun textOf(b: Block) = when (b) { is Block.Paragraph -> b.text; is Block.Check -> b.text; else -> "" }
        fun spansOf(b: Block) = when (b) { is Block.Paragraph -> b.spans; is Block.Check -> b.spans; else -> emptyList() }
        fun clamp(spans: List<Span>, len: Int) = Spans.clamp(spans, len)
    }
}

/** Inline formatting ranges: kept in step with edits, merged, split and toggled. */
object Spans {
    fun clamp(spans: List<Span>, len: Int) = spans.mapNotNull { s ->
        val st = minOf(s.start, len); val en = minOf(s.end, len)
        if (st < en) s.copy(start = st, end = en) else null
    }

    /** Where text was inserted going from [old] to [new]: (start, length). */
    fun inserted(old: String, new: String): Pair<Int, Int> {
        var p = 0; val max = minOf(old.length, new.length)
        while (p < max && old[p] == new[p]) p++
        var s = 0
        while (s < max - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
        return p to (new.length - s - p).coerceAtLeast(0)
    }

    /** Moves spans to follow an edit (found as the common start and end of the two texts). */
    fun adjust(spans: List<Span>, old: String, new: String): List<Span> {
        if (spans.isEmpty() || old == new) return clamp(spans, new.length)
        var p = 0; val max = minOf(old.length, new.length)
        while (p < max && old[p] == new[p]) p++
        var s = 0
        while (s < max - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
        val oldEnd = old.length - s            // removed: [p, oldEnd)
        val delta = new.length - old.length
        return spans.mapNotNull { sp ->
            fun move(x: Int) = when { x <= p -> x; x >= oldEnd -> x + delta; else -> p }
            val a = move(sp.start); val b = if (sp.end > p && sp.end >= oldEnd && sp.start < p) sp.end + delta else move(sp.end)
            if (a < b) Span(a, minOf(b, new.length), sp.style).takeIf { it.start < it.end } else null
        }
    }

    fun covers(spans: List<Span>, s: Int, e: Int, st: Mark): Boolean {
        if (s >= e) return false
        val ranges = spans.filter { it.style == st }.sortedBy { it.start }
        var pos = s
        for (r in ranges) { if (r.start > pos) break; if (r.end > pos) pos = r.end; if (pos >= e) return true }
        return pos >= e
    }

    fun add(spans: List<Span>, s: Int, e: Int, st: Mark): List<Span> {
        val same = spans.filter { it.style == st } + Span(s, e, st)
        val merged = ArrayList<Span>()
        for (r in same.sortedBy { it.start }) {
            val last = merged.lastOrNull()
            if (last != null && r.start <= last.end) merged[merged.size - 1] = last.copy(end = maxOf(last.end, r.end)) else merged += r
        }
        return spans.filter { it.style != st } + merged
    }

    fun remove(spans: List<Span>, s: Int, e: Int, st: Mark): List<Span> = spans.flatMap { r ->
        if (r.style != st || r.end <= s || r.start >= e) listOf(r)
        else listOfNotNull(if (r.start < s) r.copy(end = s) else null, if (r.end > e) r.copy(start = e) else null)
    }

    /**
     * A span's own colour, kept readable: the page is taken to be the opposite of the text colour (light paper under
     * dark ink and the other way round), and the colour is nudged just enough to keep 4.5:1 against it.
     */
    fun tint(c: Color, ink: Color): Color = PaperStyles.readable(c.copy(alpha = 1f), if (ink.luminance() < 0.5f) Color(0xFFF7F4EC) else Color(0xFF141414))

    fun annotate(text: String, spans: List<Span>, p: Palette, ink: Color? = null): AnnotatedString = AnnotatedString(text, spans.filter { it.end <= text.length && it.start < it.end }.map {
        AnnotatedString.Range(when (it.style) {
            Mark.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
            Mark.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
            Mark.UNDERLINE -> SpanStyle(textDecoration = TextDecoration.Underline)
            Mark.STRIKE -> SpanStyle(textDecoration = TextDecoration.LineThrough)
            Mark.HIGHLIGHT -> SpanStyle(background = Color(0x8CF5D04A))
            Mark.CODE -> SpanStyle(fontFamily = Fonts.mono, background = ink?.copy(alpha = 0.10f) ?: p.s2)
        }.let { st -> it.color?.let { c -> st.merge(SpanStyle(color = tint(Color(c.toInt()), ink ?: p.fg))) } ?: st }, it.start, it.end)
    })
}

private class SpanTransformation(private val spans: List<Span>, private val p: Palette, private val ink: Color? = null) : VisualTransformation {
    override fun filter(text: AnnotatedString) = TransformedText(Spans.annotate(text.text, spans, p, ink), OffsetMapping.Identity)
    override fun equals(other: Any?) = other is SpanTransformation && other.spans == spans && other.p == p && other.ink == ink
    override fun hashCode() = spans.hashCode()
}

private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")
fun fullTime(ms: Long): String = DAY.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
private val CHIP = DateTimeFormatter.ofPattern("EEE HH:mm")
fun chipTime(ms: Long): String {
    val t = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val days = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(), t.toLocalDate())
    return when { days == 0L -> "Today " + DateTimeFormatter.ofPattern("HH:mm").format(t); days == 1L -> "Tomorrow " + DateTimeFormatter.ofPattern("HH:mm").format(t)
        days in 2..6 -> CHIP.format(t); else -> DateTimeFormatter.ofPattern("d MMM HH:mm").format(t) }
}

/** Rounds a block's height up to whole ruled lines, so text below always sits on the paper's lines. */
internal fun Modifier.onLines(pitch: Float) = layout { m, c ->
    val pl = m.measure(c)
    // Whole rules; a pixel or two over (rounding in the text's own measure) doesn't take another line.
    val h = (kotlin.math.ceil((pl.height - 2f) / pitch).coerceAtLeast(1f) * pitch).toInt()
    layout(pl.width, h) { pl.place(0, 0) }
}

/** The note on its page: top bar, the paper, and the tool bar at the bottom. */
@Composable
fun EditorPane(state: AppState, ed: EditorState, books: Map<String, Notebook>, compact: Boolean, onBack: (() -> Unit)?, onNotice: (String) -> Unit,
               onTrash: () -> Unit, onReminder: () -> Unit, onRead: () -> Unit, onScan: () -> Unit, inWindow: Boolean = false) {
    val p = LocalPalette.current
    val repo = LocalRepo.current
    LaunchedEffect(ed) { repo.notes.collect { m -> m[ed.id]?.let { ed.live = it } } }
    ed.sinkTicked = state.securePrefs.sinkTicked
    val book = books[ed.note.notebookId]
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().onPreviewKeyEvent { e ->
        // Ctrl+V (or Shift+Insert) with a picture, a screenshot or copied files on the clipboard adds them to the note;
        // with text on the clipboard, the text field pastes as usual.
        val pasteKey = e.type == KeyEventType.KeyDown && ((e.isCtrlPressed && e.key == Key.V) || (e.isShiftPressed && e.key == Key.Insert))
        if (!pasteKey || ed.reading) return@onPreviewKeyEvent false
        val items = platform.clipboardFiles() ?: return@onPreviewKeyEvent false
        val after = ed.focused?.takeIf { id -> ed.blocks.any { it.id == id } } ?: ed.blocks.lastOrNull { it is Block.Paragraph || it is Block.Check }?.id
        scope.launch { onNotice(Adding.pasted(ed, repo, platform, after, items)) }
        true
    }) {
        EditorTopBar(state, ed, book, books, compact, onBack, onNotice, onTrash, onReminder, onRead, inWindow)
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = if (compact) 10.dp else 22.dp)) {
            NoteEditor(state, ed, state.images, compact, book, onNotice, onReminder)
        }
        FormatBar(ed, compact, onNotice, onReminder, onScan)
    }
}

@Composable
private fun EditorTopBar(state: AppState, ed: EditorState, book: Notebook?, books: Map<String, Notebook>, compact: Boolean, onBack: (() -> Unit)?, onNotice: (String) -> Unit,
                         onTrash: () -> Unit, onReminder: () -> Unit, onRead: () -> Unit, inWindow: Boolean) {
    val repo = LocalRepo.current
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var moveMenu by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var shareOpen by remember { mutableStateOf(false) }
    val simple = LocalSimple.current
    val cols = LocalColumns.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(Icons.back, "Back", onClick = onBack)
        val switcher = LocalNoteSwitcher.current
        var notesMenu by remember { mutableStateOf(false) }
        switcher?.showList?.let { show -> IconButton(Icons.layout, "Show the notes list (Esc)", size = 38.dp, onClick = show) }
        Box(Modifier.weight(1f)) {
            // With the list out of sight, the breadcrumb's notebook opens its notes as a drop-down for switching.
            // Simple mode: no notebooks to move between, so the breadcrumb just says where you are.
            Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !simple || switcher != null) { if (switcher != null) notesMenu = true else moveMenu = true }.padding(horizontal = 8.dp, vertical = 6.dp).testTag("breadcrumb"), verticalAlignment = Alignment.CenterVertically) {
                if (book != null && !simple) { BookMark(book, Modifier.size(width = 3.dp, height = 14.dp)); Spacer(Modifier.width(7.dp)) }
                Text(if (simple) "Notes" else book?.name ?: "Unsorted", style = Type.label, color = p.muted, maxLines = 1)
                Text("  ▸  ", style = Type.small, color = p.muted)
                Text(ed.title.ifBlank { "New note" }, style = Type.label, color = p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
            if (switcher != null) DropdownMenu(notesMenu, { notesMenu = false }, containerColor = p.s1) {
                Text(book?.name ?: "Notes", style = Type.caps, color = p.muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                switcher.notes.take(60).forEach { n ->
                    DropdownMenuItem(text = {
                        Column {
                            Text(n.title.ifBlank { "Untitled" }, color = if (n.id == ed.id) p.accent else p.fg, style = Type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(shortTime(n.updatedAt), color = p.muted, style = Type.small)
                        }
                    }, onClick = { notesMenu = false; if (n.id != ed.id) switcher.open(n.id) })
                }
                if (!simple) DropdownMenuItem(text = { Text("Move this note to…", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.book, p.muted, 18.dp) },
                    onClick = { notesMenu = false; moveMenu = true })
            }
            DropdownMenu(moveMenu, { moveMenu = false }, containerColor = p.s1) {
                Text("Move to", style = Type.caps, color = p.muted, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                (listOf<Notebook?>(null) + books.values.sortedBy { it.order }).forEach { b ->
                    DropdownMenuItem(text = { Text(b?.name ?: "Unsorted", color = p.fg, style = Type.body) }, onClick = { moveMenu = false; ed.flush(); ed.setNotebook(b?.id) },
                        leadingIcon = { BookMark(b, Modifier.size(width = 3.dp, height = 14.dp)) })
                }
            }
        }
        if (state.focusMode && !compact && !inWindow) { Pill("Leave focus (Esc)", icon = Icons.focus) { state.focusMode = false }; Spacer(Modifier.width(4.dp)) }
        IconButton(Icons.undo, "Undo", enabled = ed.canUndo, size = 38.dp) { ed.undo() }
        if (!compact) IconButton(Icons.redo, "Redo", enabled = ed.canRedo, size = 38.dp) { ed.redo() }
        if (!simple) IconButton(Icons.bookOpen, "Read", size = 38.dp, onClick = onRead)
        Box {
            IconButton(Icons.more, "More", size = 38.dp) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = p.s1) {
                @Composable fun item(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, danger: Boolean = false, f: () -> Unit) =
                    DropdownMenuItem(text = { Text(label, color = if (danger) p.danger else p.fg, style = Type.body) }, leadingIcon = { Icon(icon, if (danger) p.danger else p.muted, 18.dp) },
                        onClick = { menu = false; f() })
                if (compact) item("Redo", Icons.redo) { ed.redo() }
                item(if (ed.note.pinned) "Unpin" else "Pin to the top", Icons.pin) { ed.flush(); ed.setPinned(!ed.note.pinned) }
                // Simple mode: the few things people use: pin, remind, share, history, copy, delete.
                if (simple) {
                    item(if (ed.note.reminder?.done == false) "Change reminder" else "Remind me", Icons.bell, f = onReminder)
                    item("Share…", Icons.share) { ed.flush(); shareOpen = true }
                    item("History", Icons.clock) { ed.flush(); historyOpen = true }
                    item("Copy as text", Icons.copy) { ed.flush(); platform.copyText(Markdown.plain(ed.note)); onNotice("Copied. Clipboard is cleared in 30 seconds.") }
                    item("Move to Recently deleted", Icons.trash, danger = true, f = onTrash)
                    return@DropdownMenu
                }
                if (!compact && !inWindow) item(if (state.focusMode) "Leave focus mode" else "Focus mode (Ctrl+Shift+F)", Icons.focus) { state.focusMode = !state.focusMode }
                if (platform.hasWindows && !inWindow) {
                    item("Open in its own window", Icons.window) { ed.flush(); state.openInWindow(ed.id) }
                    item("Fit window to page", Icons.layout) {
                        val (w, h) = PageSizes[book?.size?.ifBlank { null } ?: "A5"] ?: (148f to 210f)
                        platform.fitWindow(w / h, cols?.besidePage ?: 0f)
                    }
                    item(if (platform.isFullScreen) "Leave full screen (F11)" else "Full screen (F11)", Icons.winMax) { platform.toggleFullScreen() }
                }
                item(if (ed.note.reminder?.done == false) "Change reminder" else "Remind me", Icons.bell, f = onReminder)
                item("Share…", Icons.share) { ed.flush(); shareOpen = true }
                item("Copy as text", Icons.copy) { ed.flush(); platform.copyText(Markdown.plain(ed.note)); onNotice("Copied. Clipboard is cleared in 30 seconds.") }
                item("Save as Markdown…", Icons.download) {
                    ed.flush()
                    scope.launch {
                        val n = ed.note
                        val ok = runCatching { platform.save((n.title.ifBlank { "Note" }).replace(Regex("[\\\\/:*?\"<>|]"), " ").take(80) + ".md", "text/markdown") {
                            it.write(Markdown.of(n).toByteArray(Charsets.UTF_8)) } }.getOrDefault(false)
                        if (ok) onNotice("Saved. That copy is not encrypted.")
                    }
                }
                item("Save as web page…", Icons.file) {
                    ed.flush()
                    scope.launch {
                        val n = ed.note
                        val ok = runCatching { platform.save((n.title.ifBlank { "Note" }).replace(Regex("[\\\\/:*?\"<>|]"), " ").take(80) + ".html", "text/html") { out ->
                            out.write(Html.of(n) { id -> repo.getBlob(id) }.toByteArray(Charsets.UTF_8)) } }.getOrDefault(false)
                        if (ok) onNotice("Saved with its pictures. That copy is not encrypted.")
                    }
                }
                item("History", Icons.clock) { ed.flush(); historyOpen = true }
                item("Move to Recently deleted", Icons.trash, danger = true, f = onTrash)
            }
        }
    }
    if (shareOpen) NoteShareSheet(repo, ed.note, book, onClose = { shareOpen = false })
    if (historyOpen) NoteHistorySheet(repo, ed.id, onRestore = { at -> if (ed.restoreVersion(at)) onNotice("Restored. What it was a moment ago is in History too.") }, onClose = { historyOpen = false },
        deviceName = { id -> state.session?.devices?.let { d -> if (id == d.me.value.id) null else d.peer(id)?.displayName ?: "another device" } })
}

@Composable
private fun FormatBar(ed: EditorState, compact: Boolean, onNotice: (String) -> Unit, onReminder: () -> Unit, onScan: () -> Unit) {
    val p = LocalPalette.current
    val repo = LocalRepo.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var textMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    val focusedId = ed.focused?.takeIf { id -> ed.blocks.any { it.id == id } } ?: ed.blocks.lastOrNull { it is Block.Paragraph || it is Block.Check }?.id

    fun addPicture() = scope.launch {
        val f = try { platform.pick(PickKind.IMAGE) } catch (e: Exception) { onNotice("The file picker couldn't open: ${Adding.reason(e)}"); null } ?: return@launch
        busy = true
        try { onNotice(Adding.picture(ed, repo, platform, focusedId, f)) } finally { busy = false }
    }

    fun attachFile() = scope.launch {
        val f = try { platform.pick(PickKind.ANY) } catch (e: Exception) { onNotice("The file picker couldn't open: ${Adding.reason(e)}"); null } ?: return@launch
        busy = true
        try { onNotice(Adding.file(ed, repo, focusedId, f)) } finally { busy = false }
    }

    fun paste() = scope.launch {
        val items = platform.clipboardFiles()
        if (items == null) { onNotice("There's no picture or file on the clipboard. Text pastes with Ctrl+V as usual."); return@launch }
        busy = true
        try { onNotice(Adding.pasted(ed, repo, platform, focusedId, items)) } finally { busy = false }
    }

    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp).let { if (!compact) it.widthIn(max = 640.dp) else it }
        .clip(shape).then(if (p.material) Modifier.background(p.s1) else Modifier.border(1.dp, p.line, shape)).padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        val sz = 40.dp
        // Simple mode: one bar, the things people reach for: a list, a picture, a drawing, scanning text, a reminder.
        if (LocalSimple.current) {
            IconButton(Icons.checklist, "List", size = sz, enabled = focusedId != null, modifier = Modifier.testTag("simple-list")) { focusedId?.let(ed::toggleChecklist) }
            IconButton(Icons.image, if (busy) "Adding…" else "Picture", size = sz, enabled = !busy) { addPicture() }
            IconButton(Icons.pen, "Draw", size = sz) { val d = Block.Drawing(Rng.id()); ed.insertAfter(focusedId, d, null); ed.inking = d.id }
            IconButton(Icons.scan, "Scan text", size = sz, onClick = onScan)
            SimpleRemind(ed, sz, onReminder)
            return@Row
        }
        IconButton(Icons.pen, "Draw", size = sz) { val d = Block.Drawing(Rng.id()); ed.insertAfter(focusedId, d, null); ed.inking = d.id }
        if (LocalCanSplit.current) IconButton(Icons.columns, if (ed.split) "Close split" else "Split: write and draw", size = sz, on = ed.split) { if (ed.split) ed.closeSplit() else ed.openSplit() }
        Box {
            IconButton(Icons.text, "Text style", size = sz, on = textMenu) { textMenu = true }
            DropdownMenu(textMenu, { textMenu = false }, containerColor = p.s1) {
                val marks = ed.marksAtCursor()
                Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    listOf(Mark.BOLD to "B", Mark.ITALIC to "I", Mark.UNDERLINE to "U", Mark.STRIKE to "S", Mark.HIGHLIGHT to "H", Mark.CODE to "<>").forEach { (m, l) ->
                        val on = m in marks
                        Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(if (on) p.pill else Color.Transparent).clickable { ed.toggleMark(m) },
                            contentAlignment = Alignment.Center) {
                            Text(l, color = if (on) p.onPill else p.fg, style = Type.label.copy(
                                fontWeight = if (m == Mark.BOLD) FontWeight.ExtraBold else FontWeight.SemiBold, fontStyle = if (m == Mark.ITALIC) FontStyle.Italic else FontStyle.Normal,
                                textDecoration = when (m) { Mark.UNDERLINE -> TextDecoration.Underline; Mark.STRIKE -> TextDecoration.LineThrough; else -> null },
                                background = if (m == Mark.HIGHLIGHT && !on) Color(0x8CF5D04A) else Color.Transparent, fontFamily = if (m == Mark.CODE) Fonts.mono else Fonts.ui))
                        }
                    }
                }
                Hairline(Modifier.padding(vertical = 6.dp))
                listOf(ParaStyle.H1 to "Heading", ParaStyle.H2 to "Subheading", ParaStyle.BODY to "Body text", ParaStyle.QUOTE to "Quote",
                    ParaStyle.BULLET to "• Bulleted list", ParaStyle.NUMBERED to "1. Numbered list").forEach { (st, l) ->
                    DropdownMenuItem(text = { Text(l, color = p.fg, style = when (st) { ParaStyle.H1 -> Type.h1; ParaStyle.H2 -> Type.h2; ParaStyle.QUOTE -> Type.quote; else -> Type.body }) },
                        onClick = { textMenu = false; focusedId?.let { ed.setStyle(it, st) } })
                }
            }
        }
        IconButton(Icons.checklist, "Checklist", size = sz, enabled = focusedId != null) { focusedId?.let(ed::toggleChecklist) }
        IconButton(Icons.image, if (busy) "Adding…" else "Picture", size = sz, enabled = !busy) { addPicture() }
        IconButton(Icons.table, "Table", size = sz) { ed.insertAfter(focusedId, Block.Table(Rng.id(), listOf(listOf("", "", ""), listOf("", "", "")))) }
        IconButton(Icons.scan, "Scan text", size = sz, onClick = onScan)
        IconButton(Icons.bell, "Reminder", size = sz, on = ed.note.reminder?.done == false, onClick = onReminder)
        Box {
            IconButton(Icons.plus, "More", size = sz) { moreMenu = true }
            DropdownMenu(moreMenu, { moreMenu = false }, containerColor = p.s1) {
                DropdownMenuItem(text = { Text("Attach a file", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.attach, p.muted, 18.dp) }, onClick = { moreMenu = false; attachFile() })
                if (platform.hasWindows) DropdownMenuItem(text = { Text("Paste a picture or file (Ctrl+V)", color = p.fg, style = Type.body) },
                    leadingIcon = { Icon(Icons.image, p.muted, 18.dp) }, onClick = { moreMenu = false; paste() })
                DropdownMenuItem(text = { Text("Practice sheet (米字格)", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.brush, p.muted, 18.dp) },
                    onClick = { moreMenu = false; val d = Block.Drawing(Rng.id(), 1000, 1000, guide = "mi", model = "永"); ed.insertAfter(focusedId, d, null); ed.inking = d.id })
                DropdownMenuItem(text = { Text("Copperplate guide sheet", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.pen, p.muted, 18.dp) },
                    onClick = { moreMenu = false; val d = Block.Drawing(Rng.id(), 1000, 700, guide = "copperplate", model = "Write"); ed.insertAfter(focusedId, d, null); ed.inking = d.id })
                DropdownMenuItem(text = { Text("Date stamp", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.calendar, p.muted, 18.dp) }, onClick = {
                    moreMenu = false
                    ed.insertAfter(focusedId, Block.Paragraph(Rng.id(), java.time.LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")), ParaStyle.H2))
                })
            }
        }
    }
}

@Composable
fun NoteEditor(state: AppState, ed: EditorState, images: ImageCache, compact: Boolean, book: Notebook? = null, onNotice: (String) -> Unit, onReminder: () -> Unit = {}) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    // Autosave 600 ms after the last change.
    LaunchedEffect(ed.edits) { if (ed.edits > 0) { delay(600); ed.flush() } }
    DisposableEffect(ed) {
        val hook = { ed.flush(); Unit }
        state.beforeLock += hook
        state.openNotes += ed.id
        onDispose { state.beforeLock -= hook; state.openNotes -= ed.id; if (state.session?.isOpen == true) ed.flush() }
    }
    // Simple mode: a new, empty note opens ready to type.
    val simple = LocalSimple.current
    LaunchedEffect(ed.id) {
        val first = ed.blocks.firstOrNull()
        if (simple && !ed.reading && ed.title.isBlank() && ed.blocks.size == 1 && first is Block.Paragraph && first.text.isEmpty()) ed.pendingFocus = first.id to 0
    }
    LaunchedEffect(ed.pendingFocus) {
        val (id, at) = ed.pendingFocus ?: return@LaunchedEffect
        val b = ed.blocks.firstOrNull { it.id == id } ?: return@LaunchedEffect
        val v = ed.value(b); ed.values[id] = v.copy(selection = TextRange(at.coerceIn(0, v.text.length)))
        runCatching { ed.requester(id).requestFocus() }
        ed.pendingFocus = null
    }
    val paper = PaperStyles.of(book)
    // One rule for every paper and theme: the page's real colour, and ink that always reads on it.
    val ink = PaperStyles.ink(paper, p)
    val family = NoteFonts.family(book?.font)
    val body = Type.body.copy(fontFamily = family, fontSize = (book?.fontSize?.takeIf { it in 10..32 } ?: 15).sp, color = ink)
    // Rules a whole number of pixels apart, and every line of text exactly one rule tall, so text stays on them.
    val pitch = Ruled.pitchPx(body.fontSize.value, density)
    val pitchSp = Ruled.pitchSp(pitch, density)
    val line = body.copy(lineHeight = pitchSp, lineHeightStyle = Ruled.lineStyle)
    val titleStyle = Type.title.copy(color = ink, lineHeight = (pitchSp.value * 2).sp, fontSize = (pitchSp.value * 1.12f).sp, lineHeightStyle = Ruled.lineStyle)
    val titleShift = rememberRuleShift(titleStyle, 2, pitch)
    val marginDp = if (compact) 30.dp else 44.dp
    val ctx = EditorCtx(line, ink, pitch, pitchSp)

    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(if (p.material) 14.dp else 6.dp))) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .drawBehind { drawSheet(paper, pitch, top = pitch, marginX = (marginDp - 10.dp).toPx(), themed = p) }
            .padding(start = marginDp, end = if (compact) 14.dp else 32.dp, top = with(density) { pitch.toDp() })) {
            Column(Modifier.widthIn(max = 760.dp)) {
                BasicTextField(
                    ed.title, { ed.title = it.replace("\n", " "); ed.changed() }, singleLine = true, readOnly = ed.reading,
                    textStyle = titleStyle,
                    cursorBrush = SolidColor(p.accent), modifier = Modifier.fillMaxWidth().onLines(pitch).onRule(titleShift).testTag("note-title"),
                    decorationBox = { inner -> Box { if (ed.title.isEmpty()) Text("Title", style = titleStyle, color = ink.copy(alpha = 0.35f)); inner() } },
                )
                // Meta chips: when, reminder, checklist progress (the concept's `.ed-meta`).
                Row(Modifier.fillMaxWidth().onLines(pitch).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(shortTime(ed.note.updatedAt), style = Type.small, color = ink.copy(alpha = 0.55f))
                    ed.note.reminder?.takeIf { !it.done }?.let { r ->
                        Tag(chipTime(r.at) + if (r.repeat != app.write.core.model.Repeat.NONE) " · ${Reminders.repeatText(r, (state.session?.notes?.reminderExtras?.daysFor(ed.note) ?: emptySet()))}" else "", icon = Icons.bell, onClick = onReminder)
                    }
                    ed.note.checklistProgress()?.let { (d, t) -> Tag("$d/$t done", color = p.ok) }
                    if (ed.reading) Tag("Reading", icon = Icons.bookOpen) { ed.reading = false }
                }
                ed.saveError?.let { Text(it, style = Type.small, color = p.danger) }
                var number = 0
                for (b in ed.blocks.toList()) {
                    number = if (b is Block.Paragraph && b.style == ParaStyle.NUMBERED) number + 1 else 0
                    val n = number
                    androidx.compose.runtime.key(b.id) { Box(Modifier.onLines(pitch)) { BlockView(ed, b, images, ctx, n, onNotice) } }
                }
                // Clicking the empty space below the last block puts the cursor at the end.
                Box(Modifier.fillMaxWidth().heightIn(min = 220.dp).clickable(indication = null, interactionSource = null) {
                    val last = ed.blocks.last()
                    if (last is Block.Paragraph || last is Block.Check) ed.pendingFocus = last.id to EditorState.textOf(last).length
                    else ed.insertAfter(last.id, Block.Paragraph(Rng.id(), ""))
                })
            }
        }
    }
}

/** The note's text style on its paper. */
private class EditorCtx(val body: TextStyle, val ink: Color, val pitch: Float, val pitchSp: androidx.compose.ui.unit.TextUnit)

@Composable
private fun BlockView(ed: EditorState, b: Block, images: ImageCache, c: EditorCtx, number: Int, onNotice: (String) -> Unit) {
    val p = LocalPalette.current
    val density = LocalDensity.current
    val pitchDp: Dp = with(density) { c.pitch.toDp() }
    when (b) {
        is Block.Paragraph -> {
            val style = when (b.style) {
                ParaStyle.H1 -> Type.h1.copy(color = c.ink, fontSize = (c.pitchSp.value * 0.95f).sp, lineHeight = c.pitchSp * 2f, lineHeightStyle = Ruled.lineStyle)
                ParaStyle.H2 -> c.body.copy(fontWeight = FontWeight.Bold, fontSize = c.body.fontSize * 1.08f)
                ParaStyle.QUOTE -> c.body.copy(fontStyle = FontStyle.Italic, fontFamily = Fonts.display)
                else -> c.body
            }
            // On its rule: a heading takes two rules, everything else one.
            val shift = rememberRuleShift(style, if (b.style == ParaStyle.H1) 2 else 1, c.pitch)
            Row(Modifier.fillMaxWidth().onRule(shift)) {
                when (b.style) {
                    ParaStyle.QUOTE -> { Box(Modifier.width(2.dp).height(pitchDp).background(c.ink.copy(alpha = 0.3f))); Spacer(Modifier.width(12.dp)) }
                    ParaStyle.BULLET -> Text("•", style = c.body, modifier = Modifier.width(18.dp))
                    ParaStyle.NUMBERED -> Text("$number.", style = c.body, modifier = Modifier.width(26.dp))
                    else -> {}
                }
                TextBlock(ed, b, style, Modifier.weight(1f))
            }
        }
        is Block.Check -> Row(Modifier.fillMaxWidth().onRule(rememberRuleShift(c.body, 1, c.pitch)), verticalAlignment = Alignment.Top) {
            Box(Modifier.height(pitchDp).clip(RoundedCornerShape(4.dp)).clickable(enabled = !ed.reading) {
                ed.toggleCheck(b.id)
            }, contentAlignment = Alignment.Center) { CheckBox(b.done, border = c.ink.copy(alpha = 0.7f)) }
            Spacer(Modifier.width(10.dp))
            TextBlock(ed, b, c.body.copy(textDecoration = if (b.done) TextDecoration.LineThrough else null), Modifier.weight(1f), dim = b.done)
        }
        else -> Column(Modifier.then(if (ed.marked == b.id) Modifier.border(2.dp, p.accent, RoundedCornerShape(8.dp)).padding(4.dp) else Modifier)) {
            when (b) {
                is Block.Table -> TableView(ed, b, c)
                is Block.Image -> ImageView(ed, b, images, onNotice)
                is Block.Attachment -> AttachmentView(ed, b, onNotice)
                is Block.Drawing -> if (ed.split && ed.inking == b.id && LocalCanSplit.current)
                    Text("Drawing: open on the right →", style = Type.small, color = p.muted, modifier = Modifier.padding(vertical = 6.dp))
                else InkPreview(b) { if (!ed.reading) ed.inking = b.id }
                else -> {}
            }
            if (ed.marked == b.id) Text("Press Backspace again to remove this. Undo brings it back.", style = Type.small, color = p.accent, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun TextBlock(ed: EditorState, b: Block, style: TextStyle, modifier: Modifier, dim: Boolean = false) {
    val p = LocalPalette.current
    val spans = EditorState.spansOf(b)
    val color = if (dim) style.color.copy(alpha = 0.5f) else style.color
    if (ed.reading) {
        val t = EditorState.textOf(b)
        Text(Spans.annotate(t, spans, p, style.color), style = style.copy(color = color), modifier = modifier)
        return
    }
    BasicTextField(
        value = ed.value(b), onValueChange = { ed.setText(b, it) },
        textStyle = style.copy(color = color), cursorBrush = SolidColor(p.accent),
        visualTransformation = if (spans.isEmpty()) VisualTransformation.None else SpanTransformation(spans, p, style.color),
        modifier = modifier.testTag("block").focusRequester(ed.requester(b.id))
            .onFocusChanged { if (it.isFocused) ed.focused = b.id }
            .onPreviewKeyEvent { ed.onKey(b, it) },
        decorationBox = { inner ->
            Box {
                if (ed.value(b).text.isEmpty() && ed.blocks.size == 1) Text("Start writing", style = style, color = style.color.copy(alpha = 0.35f))
                inner()
            }
        },
    )
}

@Composable
private fun TableView(ed: EditorState, t: Block.Table, c: EditorCtx) {
    val p = LocalPalette.current
    val cols = t.rows.maxOfOrNull { it.size } ?: 0
    var menu by remember { mutableStateOf(false) }
    val platform = LocalPlatform.current
    fun update(rows: List<List<String>>) { val i = ed.index(t.id); if (i >= 0) ed.replace(i, t.copy(rows = rows)) }
    LaunchedEffect(ed.pendingCell) {
        val (id, r, col) = ed.pendingCell ?: return@LaunchedEffect
        if (id != t.id) return@LaunchedEffect
        ed.pendingCell = null
        runCatching { ed.requester("$id:$r:$col").requestFocus() }
    }
    val lineC = c.ink.copy(alpha = 0.22f)
    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()).border(1.dp, lineC, RoundedCornerShape(4.dp))) {
            t.rows.forEachIndexed { r, row ->
                Row(Modifier.then(if (r == 0 && t.header) Modifier.background(p.accent.copy(alpha = 0.14f)) else Modifier)) {
                    for (ci in 0 until cols) {
                        val cell = row.getOrElse(ci) { "" }
                        val key = "${t.id}:$r:$ci"
                        BasicTextField(
                            cell, { v -> ed.marked = null; update(t.rows.mapIndexed { ri, rr -> if (ri != r) rr else List(cols) { k -> if (k == ci) v else rr.getOrElse(k) { "" } } }) },
                            readOnly = ed.reading,
                            textStyle = c.body.copy(fontWeight = if (r == 0 && t.header) FontWeight.Bold else FontWeight.Normal, fontSize = c.body.fontSize * 0.93f, lineHeight = c.pitchSp * 0.9f),
                            cursorBrush = SolidColor(p.accent),
                            modifier = Modifier.width(128.dp).border(0.5.dp, lineC).padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("cell-$r-$ci").focusRequester(ed.requester(key))
                                .onPreviewKeyEvent { e ->
                                    e.type == KeyEventType.KeyDown && e.key == Key.Backspace && cell.isEmpty() && !ed.reading && ed.tableBackspace(t.id, r, ci)
                                },
                        )
                    }
                }
            }
        }
        if (!ed.reading) Box {
            IconButton(Icons.more, "Table options", size = 32.dp) { menu = true }
            DropdownMenu(menu, { menu = false }, containerColor = p.s1) {
                @Composable fun item(l: String, enabled: Boolean = true, f: () -> Unit) = DropdownMenuItem(text = { Text(l, color = if (enabled) p.fg else p.muted, style = Type.body) }, enabled = enabled, onClick = { menu = false; f() })
                item("Add a row") { update(t.rows + listOf(List(cols) { "" })) }
                item("Add a column", cols < 8) { update(t.rows.map { it + "" }) }
                item("Remove last row", t.rows.size > 1) { update(t.rows.dropLast(1)) }
                item("Remove last column", cols > 1) { update(t.rows.map { it.dropLast(1) }) }
                item(if (t.header) "Plain first row" else "First row is a header") { val i = ed.index(t.id); if (i >= 0) ed.replace(i, t.copy(header = !t.header)) }
                item("Copy as text") { platform.copyText(t.rows.joinToString("\n") { it.joinToString("\t") }) }
                item("Remove table") { ed.remove(t.id) }
            }
        }
    }
}

/** Decoded pictures for the open library. Cleared on lock so nothing decrypted outlives the session. */
class ImageCache {
    private val map = HashMap<String, ImageBitmap?>()
    fun get(repo: NoteRepository, platform: Platform, blob: String): ImageBitmap? = map.getOrPut(blob) {
        runCatching { repo.getBlob(blob)?.let { platform.decodeImage(it) } }.getOrNull()
    }
    fun clear() = map.clear()
}

@Composable
private fun ImageView(ed: EditorState, b: Block.Image, images: ImageCache, onNotice: (String) -> Unit) {
    val p = LocalPalette.current
    val repo = LocalRepo.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val bmp = remember(b.blob) { images.get(repo, platform, b.blob) }
    Column(Modifier.padding(vertical = 6.dp)) {
        Box {
            if (bmp != null) {
                Image(bmp, contentDescription = b.caption.ifEmpty { "Picture" }, contentScale = ContentScale.Fit,
                    modifier = Modifier.widthIn(max = 560.dp).heightIn(max = 420.dp).clip(RoundedCornerShape(10.dp)).clickable(enabled = !ed.reading) { menu = true })
            } else Text("This picture couldn't be opened.", style = Type.small, color = p.danger)
            DropdownMenu(menu, { menu = false }, containerColor = p.s1) {
                platform.ocr?.let { ocr ->
                    DropdownMenuItem(text = { Text(if (b.text.isEmpty()) "Find text in this picture" else "Read the text again", color = p.fg, style = Type.body) },
                        leadingIcon = { Icon(Icons.scan, p.muted, 18.dp) }, onClick = {
                            menu = false
                            val bytes = repo.getBlob(b.blob) ?: return@DropdownMenuItem
                            reading = true
                            scope.launch {
                                val t = try { withContext(Dispatchers.Default) { ocr.recognise(bytes) } } catch (_: Exception) { null }
                                reading = false
                                if (t == null) onNotice("Text recognition failed.") else if (t.isBlank()) onNotice("No text found in this picture.") else {
                                    val i = ed.index(b.id); if (i >= 0) ed.replace(i, b.copy(text = t.take(50_000)))
                                    onNotice("Text found on this device. It's now searchable.")
                                }
                            }
                        })
                }
                DropdownMenuItem(text = { Text("Remove picture", color = p.danger, style = Type.body) }, leadingIcon = { Icon(Icons.trash, p.danger, 18.dp) }, onClick = { menu = false; ed.remove(b.id) })
            }
            if (reading) Tag("Reading text…", icon = Icons.scan, modifier = Modifier.align(Alignment.BottomStart).padding(8.dp))
        }
        BasicTextField(b.caption, { v -> val i = ed.index(b.id); if (i >= 0) ed.replace(i, b.copy(caption = v.take(300))) }, singleLine = true, readOnly = ed.reading,
            textStyle = Type.small.copy(color = p.muted), cursorBrush = SolidColor(p.accent), modifier = Modifier.widthIn(min = 160.dp, max = 420.dp).padding(top = 6.dp),
            decorationBox = { inner -> Box { if (b.caption.isEmpty() && !ed.reading) Text("Add a caption", style = Type.small, color = p.muted.copy(alpha = 0.7f)); inner() } })
        if (b.text.isNotEmpty()) Column(Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.s1.copy(alpha = 0.6f)).padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Text found", style = Type.label, color = p.fg, modifier = Modifier.weight(1f))
                Tag("On this device", icon = Icons.shield, color = p.ok)
            }
            androidx.compose.foundation.text.selection.SelectionContainer { Text(b.text, style = Type.mono.copy(fontSize = 13.sp), color = p.fg, modifier = Modifier.padding(vertical = 6.dp)) }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("Copy", icon = Icons.copy) { platform.copyText(b.text); onNotice("Copied. Clipboard is cleared in 30 seconds.") }
                Pill("Add to note", icon = Icons.plus) { ed.insertAfter(b.id, Block.Paragraph(Rng.id(), b.text)) }
            }
        }
    }
}

@Composable
private fun AttachmentView(ed: EditorState, b: Block.Attachment, onNotice: (String) -> Unit) {
    val p = LocalPalette.current
    val repo = LocalRepo.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    Row(Modifier.padding(vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.s1.copy(alpha = 0.7f)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Icons.file, p.muted, 22.dp)
        Column(Modifier.weight(1f)) {
            Text(b.name, style = Type.label, color = p.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${Pictures.human(b.size)} · encrypted", style = Type.small, color = p.muted)
        }
        IconButton(Icons.download, "Save a copy", size = 36.dp) {
            val bytes = repo.getBlob(b.blob)
            if (bytes == null) { onNotice("That file is missing from the library."); return@IconButton }
            scope.launch {
                runCatching { platform.save(b.name, b.mime) { it.write(bytes) } }
                    .onSuccess { saved -> if (saved) onNotice("Saved a copy. The copy is not encrypted.") }
                    .onFailure { onNotice("Couldn't save the copy.") }
            }
        }
        if (!ed.reading) IconButton(Icons.close, "Remove", size = 36.dp) { ed.remove(b.id) }
    }
}

/** Notes as Markdown or plain text (for "Save as Markdown" and "Copy as text"). */
object Markdown {
    fun of(n: Note): String = buildString {
        if (n.title.isNotBlank()) append("# ").append(n.title).append("\n\n")
        var k = 0
        for (b in n.blocks) {
            k = if (b is Block.Paragraph && b.style == ParaStyle.NUMBERED) k + 1 else 0
            when (b) {
                is Block.Paragraph -> append(when (b.style) {
                    ParaStyle.H1 -> "## "; ParaStyle.H2 -> "### "; ParaStyle.QUOTE -> "> "; ParaStyle.BULLET -> "- "; ParaStyle.NUMBERED -> "$k. "; else -> ""
                }).append(inline(b.text, b.spans)).append("\n\n")
                is Block.Check -> append(if (b.done) "- [x] " else "- [ ] ").append(inline(b.text, b.spans)).append("\n")
                is Block.Table -> {
                    b.rows.forEachIndexed { r, row -> append("| ").append(row.joinToString(" | ") { it.replace("|", "\\|") }).append(" |\n"); if (r == 0) append("|").append(" --- |".repeat(row.size)).append("\n") }
                    append("\n")
                }
                is Block.Image -> { append("*[Picture").append(if (b.caption.isNotEmpty()) ": ${b.caption}" else "").append("]*\n\n"); if (b.text.isNotEmpty()) append("```\n").append(b.text).append("\n```\n\n") }
                is Block.Attachment -> append("*[File: ${b.name}]*\n\n")
                is Block.Drawing -> append("*[Drawing").append(if (b.text.isNotEmpty()) ": ${b.text}" else "").append("]*\n\n")
            }
        }
    }.trimEnd() + "\n"

    private fun inline(text: String, spans: List<Span>): String {
        if (spans.isEmpty()) return text
        val open = HashMap<Int, StringBuilder>(); val close = HashMap<Int, StringBuilder>()
        for (s in spans.sortedBy { it.start }) {
            val m = when (s.style) { Mark.BOLD -> "**"; Mark.ITALIC -> "*"; Mark.STRIKE -> "~~"; Mark.CODE -> "`"; Mark.HIGHLIGHT -> "=="; Mark.UNDERLINE -> "" }
            if (m.isEmpty()) continue
            open.getOrPut(s.start) { StringBuilder() }.append(m); close.getOrPut(s.end) { StringBuilder() }.insert(0, m)
        }
        return buildString { for (i in 0..text.length) { close[i]?.let { append(it) }; open[i]?.let { append(it) }; if (i < text.length) append(text[i]) } }
    }

    fun plain(n: Note) = (if (n.title.isNotBlank()) n.title + "\n\n" else "") + n.plainText()
}

/** A note as one self-contained web page (pictures embedded), readable in any browser or word processor. */
object Html {
    private fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun inline(text: String, spans: List<Span>): String {
        if (spans.isEmpty()) return esc(text)
        val open = HashMap<Int, StringBuilder>(); val close = HashMap<Int, StringBuilder>()
        for (s in spans.sortedBy { it.start }) {
            val tag = when (s.style) { Mark.BOLD -> "strong"; Mark.ITALIC -> "em"; Mark.STRIKE -> "s"; Mark.CODE -> "code"; Mark.HIGHLIGHT -> "mark"; Mark.UNDERLINE -> "u" }
            open.getOrPut(s.start.coerceIn(0, text.length)) { StringBuilder() }.append("<$tag>")
            close.getOrPut(s.end.coerceIn(0, text.length)) { StringBuilder() }.insert(0, "</$tag>")
        }
        return buildString { for (i in 0..text.length) { close[i]?.let { append(it) }; open[i]?.let { append(it) }; if (i < text.length) append(esc(text[i].toString())) } }
    }

    fun of(n: Note, blob: (String) -> ByteArray?): String = buildString {
        append("<!doctype html>\n<html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        append("<title>").append(esc(n.title.ifBlank { "Note" })).append("</title>")
        append("<style>body{font:16px/1.55 Georgia,serif;max-width:720px;margin:40px auto;padding:0 16px;color:#1b1b20;background:#fffdf7}")
        append("h1{font-size:2em;margin:0 0 .6em}table{border-collapse:collapse}td,th{border:1px solid #ccc;padding:4px 8px}img{max-width:100%}")
        append("blockquote{border-left:3px solid #ccc;margin:0;padding-left:12px;color:#555}.done{color:#888;text-decoration:line-through}figure{margin:1em 0}</style></head><body>\n")
        if (n.title.isNotBlank()) append("<h1>").append(esc(n.title)).append("</h1>\n")
        var list: String? = null
        fun closeList() { list?.let { append("</$it>\n") }; list = null }
        fun openList(t: String) { if (list != t) { closeList(); append("<$t>\n"); list = t } }
        for (b in n.blocks) {
            when (b) {
                is Block.Paragraph -> when (b.style) {
                    ParaStyle.BULLET -> { openList("ul"); append("<li>").append(inline(b.text, b.spans)).append("</li>\n") }
                    ParaStyle.NUMBERED -> { openList("ol"); append("<li>").append(inline(b.text, b.spans)).append("</li>\n") }
                    else -> {
                        closeList()
                        val tag = when (b.style) { ParaStyle.H1 -> "h2"; ParaStyle.H2 -> "h3"; ParaStyle.QUOTE -> "blockquote"; else -> "p" }
                        append("<$tag>").append(inline(b.text, b.spans)).append("</$tag>\n")
                    }
                }
                is Block.Check -> { openList("ul"); append("<li").append(if (b.done) " class=\"done\"" else "").append(">").append(if (b.done) "&#9745; " else "&#9744; ").append(inline(b.text, b.spans)).append("</li>\n") }
                is Block.Table -> {
                    closeList(); append("<table>\n")
                    b.rows.forEachIndexed { r, row -> append("<tr>"); row.forEach { c -> val t = if (r == 0) "th" else "td"; append("<$t>").append(esc(c)).append("</$t>") }; append("</tr>\n") }
                    append("</table>\n")
                }
                is Block.Image -> {
                    closeList()
                    val bytes = runCatching { blob(b.blob) }.getOrNull()
                    append("<figure>")
                    if (bytes != null) {
                        val mime = if (bytes.size > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) "image/png" else "image/jpeg"
                        append("<img alt=\"").append(esc(b.caption)).append("\" src=\"data:").append(mime).append(";base64,")
                            .append(java.util.Base64.getEncoder().encodeToString(bytes)).append("\">")
                    } else append("<p><em>[Picture]</em></p>")
                    if (b.caption.isNotEmpty()) append("<figcaption>").append(esc(b.caption)).append("</figcaption>")
                    append("</figure>\n")
                }
                is Block.Attachment -> { closeList(); append("<p><em>[File: ").append(esc(b.name)).append("]</em></p>\n") }
                is Block.Drawing -> { closeList(); append("<p><em>[Drawing").append(if (b.text.isNotEmpty()) ": " + esc(b.text) else "").append("]</em></p>\n") }
            }
        }
        closeList()
        append("</body></html>\n")
    }
}

/** Adding pictures and files to a note, from the picker or the clipboard, with a plain reason when it fails. */
object Adding {
    fun isPicture(f: PickedFile) = f.mime?.startsWith("image/") == true ||
        f.name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "gif", "bmp", "webp", "heic")

    /** Why a file couldn't be read, in words. */
    fun reason(e: Throwable): String = when (e) {
        is java.nio.file.AccessDeniedException -> "Windows didn't allow reading it. Is it open in another app?"
        is java.nio.file.NoSuchFileException -> "it isn't there any more"
        is java.nio.file.InvalidPathException -> "its name or folder can't be read"
        is OutOfMemoryError -> "it's too large to load"
        is java.io.IOException -> e.message?.takeIf { it.isNotBlank() } ?: "it couldn't be read"
        else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }

    suspend fun picture(ed: EditorState, repo: NoteRepository, platform: Platform, after: String?, f: PickedFile): String = try {
        val c = withContext(Dispatchers.Default) {
            val bytes = try { Pictures.readLimited(f.open(), Pictures.MAX_FILE) } catch (e: TooLarge) { throw ImageRejected("That file is over 60 MB.") }
            platform.compressImage(bytes)
        }
        val blob = withContext(Dispatchers.Default) { repo.putBlob(c.bytes) }
        ed.insertAfter(after, Block.Image(Rng.id(), blob, c.width, c.height))
        if (c.after < c.before) "Compressed ${Pictures.human(c.before)} → ${Pictures.human(c.after)}. Location data removed." else "Picture added. Location data removed."
    } catch (e: ImageRejected) { e.message ?: "That picture couldn't be added." }
    catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; "That picture couldn't be added: ${reason(e)}" }

    suspend fun file(ed: EditorState, repo: NoteRepository, after: String?, f: PickedFile): String = try {
        val bytes = withContext(Dispatchers.Default) { Pictures.readLimited(f.open(), Pictures.MAX_ATTACHMENT) }
        val blob = withContext(Dispatchers.Default) { repo.putBlob(bytes) }
        val name = f.name.replace(Regex("[\\u0000-\\u001f]"), "").take(200).ifBlank { "file" }
        ed.insertAfter(after, Block.Attachment(Rng.id(), blob, name, f.mime ?: "application/octet-stream", bytes.size.toLong()))
        "Attached and encrypted. The original file is still where it was."
    } catch (e: TooLarge) { "Files over 100 MB can't be attached yet." }
    catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException) throw e; "That file couldn't be attached: ${reason(e)}" }

    /** Pictures go in as pictures, anything else as attached files. */
    suspend fun pasted(ed: EditorState, repo: NoteRepository, platform: Platform, after: String?, items: List<PickedFile>): String {
        var last = after
        val messages = items.take(20).map { f ->
            val before = ed.blocks.size
            val m = if (isPicture(f)) picture(ed, repo, platform, last, f) else file(ed, repo, last, f)
            if (ed.blocks.size > before) last = ed.blocks.getOrNull(ed.index(last ?: "") + 1)?.id ?: last
            m
        }
        return if (messages.size == 1) messages[0] else "${items.size.coerceAtMost(20)} items added." + messages.filter { "couldn't" in it }.joinToString(" ", prefix = " ")
    }
}


/**
 * Simple mode's reminder button: plain choices (later today, tomorrow morning, Monday) or a date and time of your own,
 * and Remove when one is set. Each rings once, at that time.
 */
@Composable
private fun SimpleRemind(ed: EditorState, sz: Dp, onPick: () -> Unit) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val set = ed.note.reminder?.done == false
    Box {
        IconButton(Icons.bell, if (set) "Reminder set" else "Remind me", size = sz, on = set, modifier = Modifier.testTag("simple-remind")) { open = true }
        DropdownMenu(open, { open = false }, containerColor = p.s1) {
            val zone = java.time.ZoneId.systemDefault()
            val now = java.time.ZonedDateTime.now(zone)
            val fmt = DateTimeFormatter.ofPattern("HH:mm")
            // Later today: 6 pm, or three hours from now (on the hour) once it's past mid-afternoon.
            val later = if (now.hour < 15) now.withHour(18).withMinute(0).withSecond(0).withNano(0)
                else now.plusHours(3).withMinute(0).withSecond(0).withNano(0)
            val tomorrow = now.plusDays(1).withHour(9).withMinute(0).withSecond(0).withNano(0)
            val monday = now.with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.MONDAY)).withHour(9).withMinute(0).withSecond(0).withNano(0)
            @Composable fun choice(label: String, detail: String, at: java.time.ZonedDateTime?, tag: String) = DropdownMenuItem(
                text = { Column { Text(label, color = p.fg, style = Type.body); Text(detail, color = p.muted, style = Type.small) } },
                leadingIcon = { Icon(Icons.clock, p.muted, 18.dp) }, modifier = Modifier.testTag(tag),
                onClick = { open = false; ed.flush(); ed.setReminder(app.write.core.model.Reminder.of(at!!.toInstant().toEpochMilli(), listOf(0))) })
            if (later.toLocalDate() == now.toLocalDate()) choice("Later today", later.format(fmt), later, "remind-later")
            choice("Tomorrow morning", tomorrow.format(DateTimeFormatter.ofPattern("EEEE, HH:mm")), tomorrow, "remind-tomorrow")
            // (On a Sunday, tomorrow morning already is Monday.)
            if (monday.toLocalDate() != tomorrow.toLocalDate()) choice("Monday", monday.format(DateTimeFormatter.ofPattern("d MMMM, HH:mm")), monday, "remind-monday")
            DropdownMenuItem(text = { Text("Pick a date and time…", color = p.fg, style = Type.body) }, leadingIcon = { Icon(Icons.calendar, p.muted, 18.dp) },
                onClick = { open = false; onPick() })
            if (set) DropdownMenuItem(text = { Text("Remove reminder", color = p.danger, style = Type.body) }, leadingIcon = { Icon(Icons.close, p.danger, 18.dp) },
                onClick = { open = false; ed.flush(); ed.setReminder(null) })
        }
    }
}
