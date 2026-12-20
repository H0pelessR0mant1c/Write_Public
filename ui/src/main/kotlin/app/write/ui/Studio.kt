package app.write.ui

import androidx.compose.runtime.rememberCoroutineScope

import kotlinx.coroutines.Dispatchers

import kotlinx.coroutines.withContext

import kotlinx.coroutines.launch

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.write.core.model.Notebook
import app.write.core.notes.NoteRepository

/**
 * The notebook studio: cover (material, finish, colour, stitching, band, title, ribbon), paper, page size,
 * typeface and how it reads as a book. Every choice is drawn live on the preview.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotebookStudio(state: AppState, repo: NoteRepository, target: StudioTarget, onClose: () -> Unit, onCreated: (Notebook) -> Unit, onDeleted: () -> Unit) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val start = remember(target) {
        when (target) {
            is StudioTarget.Edit -> target.book
            StudioTarget.New -> Notebook(id = "", name = "", color = Covers.colours.random(), createdAt = 0, sheet = "lined", seed = kotlin.random.Random.nextInt().let { if (it == 0) 1 else it })
        }
    }
    var b by remember(target) { mutableStateOf(start) }
    // The pour being tried is kept while it's on screen; "Pour again" or closing drops it at once (unless saved).
    androidx.compose.runtime.DisposableEffect(b.cover, b.seed, b.finish, b.color) {
        Pour.preview = if (b.cover == "abstract") Pour.keyOf(b) else null
        Pour.keepOnly(Pour.kept)
        onDispose { Pour.preview = null; Pour.keepOnly(Pour.kept) }
    }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf("cover") }
    platform.BackHandler(true, onClose)
    val editing = target is StudioTarget.Edit
    val name = b.name.trim()
    val clash = repo.notebookList().any { it.id != b.id && it.name.equals(name, ignoreCase = true) }

    fun save() {
        if (name.isEmpty()) { error = "Give the notebook a name."; return }
        if (clash) { error = "There's already a notebook called $name."; return }
        val design = b.copy(paper = PaperStyles.legacy(b.sheet.ifEmpty { "lined" }))
        try {
            if (editing) { repo.updateNotebook(design); onClose() } else onCreated(repo.createNotebook(design))
        } catch (e: Exception) { error = e.message ?: "Couldn't save the notebook." }
    }

    Column(Modifier.fillMaxSize().background(p.bg)) {
        Header(if (editing) "Notebook" else "New notebook", Modifier.padding(horizontal = 8.dp), onBack = onClose, serif = true) {
            Pill(if (editing) "Save" else "Create", on = true, enabled = name.isNotEmpty() && !clash) { save() }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            // Preview: cover and an open page.
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("studio-preview"), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                CoverArt(b.copy(name = name.ifEmpty { "Notebook" }), Modifier.size(width = 150.dp, height = 206.dp).shadow(12.dp, RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp)))
                Spacer(Modifier.width(14.dp))
                PaperSwatch(b, Modifier.size(width = 120.dp, height = 166.dp).shadow(6.dp, RoundedCornerShape(4.dp)), lines = true)
            }
            LabeledField("Name", b.name, { b = b.copy(name = it.take(80)); error = null }, modifier = Modifier.testTag("notebook-name"))
            if (clash) Text("There's already a notebook with that name.", style = Type.small, color = p.warn)
            // Work and personal kept apart, notebooks too: which side this notebook is on.
            if (state.securePrefs.split && state.securePrefs.splitNotebooks && b.planner == null) {
                Spacer(Modifier.height(10.dp))
                Segmented(listOf("" to "Both sides", "personal" to "Personal", "work" to "Work"), b.side, Modifier.testTag("notebook-side"), fill = true) { b = b.copy(side = it) }
            }
            error?.let { Text(it, style = Type.small, color = p.danger) }
            Spacer(Modifier.height(12.dp))
            Segmented(listOf("cover" to "Cover", "paper" to "Paper", "type" to "Writing", "book" to "Reading"), tab, fill = true) { tab = it }
            Spacer(Modifier.height(8.dp))
            when (tab) {
                "cover" -> {
                    SectionLabel("Material")
                    Segmented(Covers.materials, b.cover, fill = true) { m -> b = b.copy(cover = m, finish = "") }
                    SectionLabel("Finish")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Covers.finishes[b.cover].orEmpty().forEach { (k, l) ->
                            if (k == Pour.MIX) Box(Modifier.testTag("pour-mix")) {
                                // Your own mix starts from the pour on screen, so a palette you nearly like is a start.
                                Chip(l, on = Pour.isMix(Covers.finish(b))) {
                                    if (!Pour.isMix(Covers.finish(b))) {
                                        val now = Pour.colours(Covers.finish(b), hexColor(b.color) ?: Color(0xFF8A3329))
                                        b = b.copy(finish = Pour.mixKey(now), color = Pour.toHex(now[1]))
                                    }
                                }
                            } else Chip(l, on = Covers.finish(b) == k) { b = b.copy(finish = k) }
                        }
                    }
                    val mixing = b.cover == "abstract" && Pour.isMix(Covers.finish(b))
                    if (mixing) PourMix(b) { b = it }
                    if (!mixing) SectionLabel("Colour")
                    if (!mixing) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Covers.colours.forEach { c ->
                            val on = b.color.equals(c, ignoreCase = true)
                            Box(Modifier.size(34.dp).clip(CircleShape).background(parseColor(c)).border(if (on) 2.5.dp else 1.dp, if (on) p.fg else p.line, CircleShape)
                                .clickable { b = b.copy(color = c) }.testTag("colour-$c"))
                        }
                    }
                    var more by remember { mutableStateOf(NamedColours.name(b.color) != null) }
                    Row(Modifier.padding(top = 8.dp)) { Pill(if (more) "Fewer colours" else "More colours", icon = Icons.palette) { more = !more } }
                    if (more) NamedColourPicker(b.color, emptyList(), onPick = { b = b.copy(color = it) }, onCustom = { b = b.copy(color = it) })
                    }
                    if (b.cover == "abstract") Row(Modifier.padding(top = 8.dp)) {
                        Pill("Pour again", icon = Icons.undo) { b = b.copy(seed = kotlin.random.Random.nextInt().let { if (it == 0) 1 else it }) }
                    }
                    SectionLabel("Logo")
                    LogoSection(b) { b = it }
                    SectionLabel("Stitching")
                    Options(Covers.stitches, b.stitch) { b = b.copy(stitch = it) }
                    SectionLabel("Elastic band")
                    Options(Covers.bands, b.band) { b = b.copy(band = it) }
                    SectionLabel("Title")
                    Options(Covers.foils, b.foil) { b = b.copy(foil = it) }
                    SettingRow("Ribbon bookmark") { Switch(b.ribbon) { b = b.copy(ribbon = it) } }
                }
                "paper" -> {
                    SectionLabel("Paper")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        PaperStyles.all.forEach { s ->
                            val on = PaperStyles.of(b).key == s.key
                            Column(Modifier.width(76.dp).clip(RoundedCornerShape(8.dp)).clickable { b = b.copy(sheet = s.key) }.testTag("paper-${s.key}"),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                PaperSwatch(b.copy(sheet = s.key), Modifier.size(width = 66.dp, height = 88.dp).border(if (on) 2.dp else 1.dp, if (on) p.fg else p.line, RoundedCornerShape(4.dp)))
                                Text(s.label, style = Type.small, color = if (on) p.fg else p.muted, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                    SectionLabel("Page size")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PageSizes.keys.forEach { k -> Chip(k, on = b.size == k) { b = b.copy(size = k) } }
                    }
                    SettingRow("Landscape") { Switch(b.landscape) { b = b.copy(landscape = it) } }
                }
                "type" -> {
                    SectionLabel("Typeface")
                    NoteFonts.all.forEach { f ->
                        val on = (b.font.ifEmpty { "figtree" }) == f.key
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(if (on) Modifier.background(p.s2) else Modifier).clickable { b = b.copy(font = f.key) }
                            .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (f.key == "kaishu") "永字八法 · 永" else "The quick brown fox", style = Type.body.copy(fontFamily = NoteFonts.family(f.key), fontSize = 19.sp), color = p.fg, maxLines = 1)
                                Text("${f.label} · ${f.kind}", style = Type.small, color = p.muted)
                            }
                            if (on) Icon(Icons.check, p.fg, 18.dp)
                        }
                    }
                    SectionLabel("Text size")
                    val sizes = listOf(13, 15, 17, 19, 22)
                    Segmented(sizes.map { it to "$it" }, b.fontSize.takeIf { it in sizes } ?: 15, fill = true) { b = b.copy(fontSize = it) }
                }
                "book" -> {
                    SectionLabel("On a phone, read it as")
                    Segmented(listOf("pocket" to "Pocket diary", "spiral" to "Spiral pad", "fill" to "Full screen"), b.book, fill = true) { b = b.copy(book = it) }
                    if (b.book != "fill") {
                        SectionLabel("Book size")
                        Segmented(listOf(0.7f to "Small", 0.85f to "Medium", 1f to "Large"), listOf(0.7f, 0.85f, 1f).minBy { kotlin.math.abs(it - b.bookScale) }, fill = true) { b = b.copy(bookScale = it) }
                    }
                    SectionLabel("Two-page spread binding")
                    Segmented(listOf("stitched" to "Stitched leather", "rings" to "Rings"), b.binding, fill = true) { b = b.copy(binding = it) }
                    if (b.book == "spiral" || b.binding == "rings") {
                        SectionLabel("Wire")
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Covers.wires.forEach { (k, c) ->
                                val on = b.wire == k
                                Box(Modifier.size(30.dp).clip(CircleShape).background(if (c == Color.Unspecified) parseColor(b.color) else c)
                                    .border(if (on) 2.5.dp else 1.dp, if (on) p.fg else p.line, CircleShape).clickable { b = b.copy(wire = k) })
                            }
                        }
                    }
                }
            }
            if (editing) {
                Spacer(Modifier.height(24.dp))
                Hairline()
                SettingRow("Delete this notebook", detail = "Its notes move to Unsorted. Nothing is deleted.", onClick = { confirmDelete = true }) { Icon(Icons.trash, p.danger, 18.dp) }
            }
            Spacer(Modifier.height(32.dp).navigationBarsPadding())
        }
    }
    if (confirmDelete) ModalCard(onDismiss = { confirmDelete = false }) {
        Text("Delete “${start.name}”?", style = Type.title, color = p.fg)
        Text("The notebook goes; its notes stay, in Unsorted.", style = Type.body, color = p.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("Delete notebook", danger = true) { confirmDelete = false; repo.deleteNotebook(start.id); onDeleted() }
            Pill("Cancel") { confirmDelete = false }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Options(options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (k, l) -> Chip(l, on = selected == k) { onPick(k) } }
    }
}

/** A small page of the notebook's paper. */
@Composable
fun PaperSwatch(b: Notebook, modifier: Modifier, lines: Boolean = false) {
    val paper = PaperStyles.of(b)
    Box(modifier.clip(RoundedCornerShape(4.dp))) {
        Canvas(Modifier.fillMaxSize()) { drawSheet(paper, pitch = size.height / 14f, top = size.height / 14f, marginX = size.width * 0.16f) }
        if (lines) Text("Aa", style = Type.body.copy(fontFamily = NoteFonts.family(b.font), fontSize = 20.sp), color = PaperStyles.ink(paper, null),
            modifier = Modifier.padding(start = 26.dp, top = 6.dp))
    }
}

/**
 * A logo on the cover: picked from the device, stored encrypted in the library like any picture, then placed, sized
 * and finished. A logo on one flat background colour can have that colour removed.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun LogoSection(b: Notebook, onChange: (Notebook) -> Unit) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    var flat by remember(b.logo) { mutableStateOf(false) }
    var original by remember { mutableStateOf<Argb?>(null) }
    fun store(a: Argb, removeBg: Boolean) {
        val prepared = CoverLogos.prepare(a, removeBg)
        val bytes = platform.encodePng(prepared) ?: platform.encodeJpeg(prepared) ?: run { error = "That picture couldn't be used."; return }
        onChange(b.copy(logo = repo.putBlob(bytes)))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(if (b.logo.isEmpty()) "Add a logo" else "Change logo", icon = Icons.image) {
            scope.launch {
                val f = platform.pick(PickKind.IMAGE) ?: return@launch
                val a = withContext(Dispatchers.Default) { runCatching { platform.pixels(Pictures.readLimited(f.open(), Pictures.MAX_FILE)) }.getOrNull() }
                    ?: run { error = "That picture couldn't be opened."; return@launch }
                error = null; original = a
                flat = CoverLogos.flatBackground(a.px, a.width, a.height)
                store(a, removeBg = false)
            }
        }
        if (b.logo.isNotEmpty()) Pill("Remove", danger = true) { onChange(b.copy(logo = "")); original = null }
    }
    error?.let { Text(it, style = Type.small, color = p.warn) }
    if (b.logo.isEmpty()) return
    if (flat) original?.let { a -> Row(Modifier.padding(top = 6.dp)) { Pill("Remove its background", icon = Icons.crop) { store(a, removeBg = true); flat = false } } }
    Text("Where", style = Type.caps, color = p.muted, modifier = Modifier.padding(top = 8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Covers.logoPlaces.forEach { (k, l) -> Chip(l, on = b.logoAt == k) { onChange(b.copy(logoAt = k)) } }
    }
    Text("Size", style = Type.caps, color = p.muted, modifier = Modifier.padding(top = 8.dp))
    androidx.compose.material3.Slider(b.logoSize, { onChange(b.copy(logoSize = it)) }, valueRange = 0.08f..0.6f)
    Text("Finish", style = Type.caps, color = p.muted)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Covers.logoFinishes.forEach { (k, l) -> Chip(l, on = b.logoFinish == k) { onChange(b.copy(logoFinish = k)) } }
    }
}


/**
 * Your own pour: four colours of your choosing, poured together the same way as the ready-made palettes. Tap a
 * colour to change it, from the named colours or any colour by its code; "Pour again" (below) folds them anew.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PourMix(b: Notebook, onChange: (Notebook) -> Unit) {
    val p = LocalPalette.current
    val cs = Pour.mixOf(Covers.finish(b)) ?: Pour.colours(Covers.finish(b), hexColor(b.color) ?: Color(0xFF8A3329))
    var slot by remember { mutableStateOf(0) }
    fun set(i: Int, hex: String) {
        val c = hexColor(hex) ?: return
        val next = cs.toMutableList().also { it[i] = c }
        onChange(b.copy(finish = Pour.mixKey(next), color = Pour.toHex(Pour.ordered(next)[1])))
    }
    SectionLabel("Your mix")
    Text("Four colours, poured together. They run from the darkest to the lightest, whatever order you pick them in.",
        style = Type.small, color = p.muted)
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        // The pour itself, small, so it can be watched while colours change (the big cover is scrolled away by now).
        CoverArt(b.copy(name = ""), Modifier.size(width = 58.dp, height = 80.dp).shadow(6.dp, RoundedCornerShape(topEnd = 5.dp, bottomEnd = 5.dp)).testTag("mix-preview"))
        cs.forEachIndexed { i, c ->
            val on = i == slot
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(44.dp).clip(CircleShape).background(c).border(if (on) 3.dp else 1.dp, if (on) p.fg else p.line, CircleShape)
                    .clickable { slot = i }.testTag("mix-slot-$i"))
                Text(Pour.toHex(c), style = Type.small.copy(fontSize = 10.5.sp), color = if (on) p.fg else p.muted, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
    Text("Changing colour ${slot + 1}:", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 10.dp))
    NamedColourPicker(Pour.toHex(cs[slot]), emptyList(), onPick = { set(slot, it) }, onCustom = { set(slot, it) })
}
