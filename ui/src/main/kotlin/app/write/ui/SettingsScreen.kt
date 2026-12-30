package app.write.ui

import androidx.compose.ui.unit.sp

import androidx.compose.ui.graphics.luminance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import app.write.core.Library
import app.write.core.keys.PassphrasePolicy
import app.write.core.keys.WrongPassphraseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SettingsPage(val title: String, val detail: String) {
    APPEARANCE("Appearance", "Theme, colour, style, notes list"),
    NOTES("Notes", "Filing, reading, import"),
    SECURITY("Security", "Phone lock, passphrase, recovery code"),
    VAULT("Vault", "Re-lock time, autofill"),
    REMINDERS("Reminders", "Notifications and watches"),
    PLANNER("Planner", "Work and personal, work hours"),
    DEVICES("Devices", "Pairing and sync on your own network"),
    BACKUP("Backup", "Save, check, restore, automatic"),
    ABOUT("About", "Version, licence, how your data is protected"),
}

private fun pageIcon(pg: SettingsPage) = when (pg) {
    SettingsPage.APPEARANCE -> Icons.palette; SettingsPage.NOTES -> Icons.book; SettingsPage.SECURITY -> Icons.lock; SettingsPage.VAULT -> Icons.key
    SettingsPage.REMINDERS -> Icons.bell; SettingsPage.PLANNER -> Icons.planner; SettingsPage.DEVICES -> Icons.laptop; SettingsPage.BACKUP -> Icons.archive; SettingsPage.ABOUT -> Icons.shield
}

/** Settings: an index of pages; on a wide window the index stays on the left. */
@Composable
fun SettingsScreen(state: AppState, session: Library.Session, compact: Boolean, page: SettingsPage?, onPage: (SettingsPage?) -> Unit, onTab: (Tab) -> Unit = {}) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    if (page != null) platform.BackHandler(compact) { onPage(null) }
    // Simple mode: one page of the settings that matter, and the way back to Everything.
    if (LocalSimple.current) {
        if (page == SettingsPage.DEVICES) DevicesScreen(state, session, compact, onBack = { onPage(null) })
        else SimpleSettings(state, session, compact, onPage, onClose = { onTab(Tab.NOTES) })
        return
    }
    if (compact) {
        if (page == null) SettingsIndex(state, null, Modifier.fillMaxSize().arrive(Unit, Arrive.FROM_LEFT, 6.dp), onPage)
        else if (page == SettingsPage.DEVICES) DevicesScreen(state, session, true, onBack = { onPage(null) })
        else Box(Modifier.fillMaxSize().arrive(page, Arrive.FROM_RIGHT)) { SettingsPageView(state, session, page, true, onTab) { onPage(null) } }
    } else Row(Modifier.fillMaxSize()) {
        val cols = LocalColumns.current
        SettingsIndex(state, page ?: SettingsPage.APPEARANCE, Modifier.width((cols?.list?.coerceAtMost(520f) ?: 300f).dp).fillMaxHeight(), onPage)
        if (cols != null) ColumnDivider("divider-settings", onDrag = cols.onListDrag, onDone = cols.onDone, onReset = cols.onListReset)
        else Box(Modifier.width(1.dp).fillMaxHeight().background(p.line))
        val pg = page ?: SettingsPage.APPEARANCE
        Box(Modifier.weight(1f).fillMaxHeight().arrive(pg, distance = 8.dp)) {
            if (pg == SettingsPage.DEVICES) DevicesScreen(state, session, false, onBack = null)
            else SettingsPageView(state, session, pg, false, onTab, null)
        }
    }
}

@Composable
private fun SettingsIndex(state: AppState, selected: SettingsPage?, modifier: Modifier, onPage: (SettingsPage) -> Unit) {
    val p = LocalPalette.current
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Header("Settings")
        Group {
            SettingsPage.entries.forEachIndexed { i, pg ->
                if (i > 0 && !p.material) Hairline()
                val on = pg == selected
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(if (on) Modifier.background(p.s2) else Modifier).clickable { onPage(pg) }
                    .padding(horizontal = 6.dp, vertical = 12.dp).testTag("settings-${pg.name.lowercase()}"), verticalAlignment = Alignment.CenterVertically) {
                    Icon(pageIcon(pg), p.fg, 20.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(pg.title, style = Type.body.copy(fontWeight = FontWeight.SemiBold), color = p.fg)
                        Text(if (pg == SettingsPage.SECURITY) "${LocalPlatform.current.unlockName().replaceFirstChar { it.uppercase() }}, passphrase, recovery code" else pg.detail,
                            style = Type.small, color = p.muted, maxLines = 2)
                    }
                    Icon(Icons.chevronRight, p.muted, 18.dp)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Group {
            SettingRow("Simple mode", detail = "Just notes and to-dos, nothing to tune. Your notebooks and everything else stay as they are, hidden.") {
                Box(Modifier.testTag("to-simple")) { Pill("Switch") { state.updateSecure { it.copy(mode = "simple") } } }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("Write $VERSION · beta", style = Type.small, color = p.muted)
    }
}

/**
 * Simple mode's settings: one page, only what matters there. How Write looks (light or dark), unlocking, the optional
 * tabs, backups, your devices, reminders on the lock screen, note history, the tour, and the way back to Everything.
 * Everything else keeps its value, unchanged, while Simple mode is on.
 */
@Composable
private fun SimpleSettings(state: AppState, session: Library.Session, compact: Boolean, onPage: (SettingsPage?) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    val prefs = state.securePrefs
    val ui = state.uiPrefs
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (compact) 16.dp else 32.dp, vertical = 8.dp).testTag("simple-settings-page")) {
        Column(Modifier.widthIn(max = 620.dp)) {
            // On a phone Settings is reached from the header, so it has its own way back.
            Header("Settings", onBack = if (compact) onClose else null)
            SectionLabel("Look")
            val (theme, _) = ui.effective()
            Segmented(listOf(ThemeName.PAPER to "Light", ThemeName.BLACK to "Dark", ThemeName.SYSTEM to "Automatic"), if (theme == ThemeName.DIM) ThemeName.BLACK else theme, fill = true) { t ->
                state.setUi { it.copy(theme = t) }
            }
            SectionLabel("Tabs")
            Group {
                SettingRow("Vault", detail = "Passwords, cards and Wi-Fi behind a second lock, and autofill.") {
                    Box(Modifier.testTag("simple-vault")) { Switch(prefs.simpleVault) { v -> state.updateSecure { it.copy(simpleVault = v) } } }
                }
                SettingRow("Planner", detail = "Today and the week: what's on, to-dos, a note for the day, mood and water.") {
                    Box(Modifier.testTag("simple-planner")) { Switch(prefs.simplePlanner) { v -> state.updateSecure { it.copy(simplePlanner = v) } } }
                }
            }
            SectionLabel("Lock automatically after")
            Segmented(listOf(1, 5, 15, 30, 60).map { it to "$it min" }, prefs.autoLockMinutes, fill = true) { state.setAutoLock(it) }
            SectionLabel("Unlocking")
            SecuritySettings(state, session)
            SectionLabel("Reminders")
            Group {
                SettingRow("Show note titles", detail = "On the lock screen and your watch. Off: they just say “Write reminder”.") {
                    Switch(prefs.reminderTitles) { v -> state.updateSecure { it.copy(reminderTitles = v) }; state.refreshReminders() }
                }
            }
            SectionLabel("Your devices")
            Group {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPage(SettingsPage.DEVICES) }.padding(horizontal = 6.dp, vertical = 12.dp).testTag("settings-devices"),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.laptop, p.fg, 20.dp); Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Sync", style = Type.body.copy(fontWeight = FontWeight.SemiBold), color = p.fg)
                        Text("Between your own phone and computer, over your Wi-Fi. No account, no server.", style = Type.small, color = p.muted)
                    }
                    Icon(Icons.chevronRight, p.muted, 18.dp)
                }
            }
            SectionLabel("Backups")
            BackupSection(state, session)
            SectionLabel("Note history")
            HistorySettings(state, session)
            SectionLabel("Tour")
            Group {
                SettingRow("Show the tour again", detail = "The short tour appears again the next time you open each part.") {
                    Pill(if (prefs.toursSeen.isEmpty()) "Will show" else "Show again", enabled = prefs.toursSeen.isNotEmpty()) { state.updateSecure { it.copy(toursSeen = emptySet()) } }
                }
            }
            SectionLabel("Everything")
            Group {
                SettingRow("Switch to Everything", detail = "Notebooks, the full planner, the vault and every setting. Nothing in your notes changes.") {
                    Box(Modifier.testTag("to-everything")) { Pill("Switch") { state.updateSecure { it.copy(mode = "everything") } } }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("Write $VERSION · beta · encrypted on this device, no account, no server.", style = Type.small, color = p.muted)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SettingsPageView(state: AppState, session: Library.Session, page: SettingsPage, compact: Boolean, onTab: (Tab) -> Unit, onBack: (() -> Unit)?) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val prefs = state.securePrefs
    val ui = state.uiPrefs
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = if (compact) 16.dp else 32.dp, vertical = 8.dp)) {
        Column(Modifier.widthIn(max = 620.dp)) {
            Header(page.title, onBack = onBack)
            when (page) {
                SettingsPage.APPEARANCE -> {
                    val (theme, style) = ui.effective()
                    SectionLabel("Theme")
                    Segmented(listOf(ThemeName.BLACK, ThemeName.DIM, ThemeName.PAPER, ThemeName.SYSTEM).map { it to it.label }, theme, fill = true) { t -> state.setUi { it.copy(theme = t, style = style) } }
                    Text(when (theme) { ThemeName.BLACK -> "True black: easiest on OLED screens and batteries."; ThemeName.DIM -> "Dark grey, softer than black."
                        ThemeName.PAPER -> "Warm paper white."; else -> "Follows the system's light or dark setting." }, style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                    SectionLabel("Style")
                    Segmented(UiStyle.entries.map { it to it.label }, style, fill = true) { s -> state.setUi { it.copy(theme = theme, style = s) } }
                    Text(if (style == UiStyle.FLAT) "Flat: hairlines and outlines, no tinted cards." else "Material You: tinted cards and buttons in your colour.",
                        style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                    SectionLabel("Colour")
                    val dynamicOk = remember { platform.dynamicPalette() != null }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Accents.forEach { (k, c) ->
                            val on = ui.accent == k
                            Box(Modifier.size(38.dp).clip(CircleShape).background(if (p.dark) c.first else c.second)
                                .border(if (on) 3.dp else 0.dp, if (on) p.fg else Color.Transparent, CircleShape).clickable { state.setUi { it.copy(accent = k) } }
                                .testTag("accent-$k"), contentAlignment = Alignment.Center) { if (on) Icon(Icons.check, if (p.dark) Color.Black else Color.White, 18.dp) }
                        }
                        if (dynamicOk) Pill("From wallpaper", on = ui.accent == "wallpaper") { state.setUi { it.copy(accent = "wallpaper", style = UiStyle.MATERIAL) } }
                    }
                    var moreColours by remember { mutableStateOf(NamedColours.name(ui.accent) != null) }
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill(if (moreColours) "Fewer colours" else "More colours", icon = Icons.palette) { moreColours = !moreColours }
                    }
                    if (moreColours) NamedColourPicker(ui.accent, ui.yourColours, onPick = { hex -> state.setUi { it.copy(accent = hex) } },
                        onCustom = { hex -> state.setUi { it.copy(accent = hex, yourColours = (listOf(hex) + it.yourColours).distinct().take(8)) } })
                    NamedColours.name(ui.accent)?.let { Text(it, style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp)) }
                    Group(Modifier.padding(top = 10.dp)) {
                        SettingRow("Keep colours readable", detail = if (ui.readableAccents) "Your colour and notebook colours are moved just enough to stand out on this theme."
                            else "Shown exactly as you picked them, even where they're hard to see. Text on them stays black or white.") {
                            Box(Modifier.testTag("readable-accents")) { Switch(ui.readableAccents) { v -> state.setUi { it.copy(readableAccents = v) } } }
                        }
                    }
                    SectionLabel("Colour on")
                    Segmented(ColourOn.entries.map { it to it.label }, ui.colourOn, fill = true) { c -> state.setUi { it.copy(colourOn = c) } }
                    Text(when (ui.colourOn) { ColourOn.TOUCHES -> "Small touches: the selected tab, the i in Write, bells, switches, selected text."
                        ColourOn.PILLS -> "The selected pills are tinted with your colour."; ColourOn.BOTH -> "Tinted pills and the small touches." },
                        style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                    ColourPreview()
                    SectionLabel("Tab pill")
                    Box(Modifier.testTag("pill-motion")) {
                        Segmented(listOf("ink" to "Ink drop", "slide" to "Slide"), ui.pillMotion, fill = true) { v -> state.setUi { it.copy(pillMotion = v) } }
                    }
                    Text(if (ui.pillMotion == "slide") "Glides to the tab you pick and settles into place with a small notch."
                        else "Draws in like a drop of ink as it travels, and swells again at the tab you pick.",
                        style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                    if (p.dark) {
                        SectionLabel("Screen care")
                        Group {
                            SettingRow("OLED care", detail = "Off-white pills; fixed parts drift a pixel or two and dim when idle.") { Switch(ui.oledCare) { v -> state.setUi { it.copy(oledCare = v) } } }
                        }
                    }
                    if (compact) {
                        SectionLabel("Screen edges")
                        ScreenEdges(ui.screenCorner, ui.screenMargin, remember { platform.screenCornerDp() },
                            onCorner = { v -> state.setUi { it.copy(screenCorner = v) } }, onMargin = { v -> state.setUi { it.copy(screenMargin = v) } },
                            onReset = { state.setUi { it.copy(screenCorner = -1f, screenMargin = 0f) } })
                    }
                    SectionLabel("App icon")
                    AppIconPicker(ui.appIcon, remember { platform.dynamicPalette() }?.accent, square = ui.iconShape == "square") { v -> state.setUi { it.copy(appIcon = v) } }
                    // The shape is the launcher's business on Android; on Windows the icon is the window's own.
                    if (platform.name == "Android" || showIconShape) Spacer(Modifier.height(10.dp))
                    if (platform.name == "Android" || showIconShape) Box(Modifier.testTag("icon-shape")) {
                        Segmented(listOf("adaptive" to "Phone's shape", "square" to "Square"), ui.iconShape, fill = true) { v -> state.setUi { it.copy(iconShape = v) } }
                    }
                    if (platform.name == "Android" || showIconShape) Text(when {
                        ui.iconShape == "square" && ui.appIcon == "you" -> "The wallpaper icon follows your phone's shape; the others can be square. Changes the next time Write starts."
                        ui.iconShape == "square" -> "A square picture, edge to edge, for launchers that shrink app icons onto a white tile. Changes the next time Write starts."
                        else -> "Your phone's launcher shapes the icon. Changes the next time Write starts."
                    }, style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                    else Text("Changes the next time Write starts.", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                    SectionLabel("Notes list")
                    Segmented(ListDensity.entries.map { it to it.label }, ui.density, fill = true) { d -> state.setUi { it.copy(density = d) } }
                    if (!compact) {
                        Spacer(Modifier.height(10.dp))
                        Segmented(listOf("column" to "Own column", "sidebar" to "In the sidebar", "auto" to "Automatic"), ui.notesList, fill = true) { v -> state.setUi { it.copy(notesList = v) } }
                        Text(when (ui.notesList) { "sidebar" -> "Each notebook opens like a drop-down in the sidebar to show its notes."
                            "auto" -> "Own column when there's room; in the sidebar when the window is narrower."
                            else -> "The notes list has its own column. Ctrl+\\ folds or hides the sidebar." }, style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                    }
                    SectionLabel("Navigation")
                    Group {
                        SettingRow("Left-handed", detail = "Settings on the left of the bottom bar, tabs on the right.") { Switch(ui.leftHanded) { v -> state.setUi { it.copy(leftHanded = v) } } }
                    }
                    SectionLabel("Bottom bar")
                    BarPicker(state)
                    if (platform.hasWindows) {
                        SectionLabel("Window")
                        val zooms = listOf(0.9f, 1f, 1.1f, 1.25f, 1.5f)
                        Segmented(zooms.map { it to "${Math.round(it * 100)}%" }, zooms.minBy { kotlin.math.abs(it - ui.zoom) }, fill = true) { z -> state.setUi { it.copy(zoom = z) } }
                        Explain("Ctrl + / Ctrl − to zoom.", "Ctrl 0 goes back to 100%. F11 is full screen; Ctrl+Shift+F hides everything but the note; Ctrl+\\ folds or hides the sidebar.")
                        if (platform.supportsBorderless) {
                            Spacer(Modifier.height(10.dp))
                            Segmented(listOf(false to "Windows frame", true to "Write's own"), ui.borderless, fill = true) { v -> state.setUi { it.copy(borderless = v) } }
                            Explain("A slim title bar in Write's colours.", "Drag any edge or corner to resize, the title bar to move. The Windows frame (the default) adds Windows' own snapping when you drag to a screen edge.")
                        }
                    }
                }
                SettingsPage.NOTES -> {
                    SectionLabel("Filing new notes")
                    Segmented(listOf("unsure" to "Ask when unsure", "always" to "Always ask", "never" to "Never"), prefs.autoFile, fill = true) { v -> state.updateSecure { it.copy(autoFile = v) } }
                    Explain("Suggests a notebook when you leave a new note.", "It learns only from your own notebooks and their names, on this device; nothing is sent anywhere. It files on its own only when it's clearly sure, and asks otherwise.")
                    SectionLabel("Scanning")
                    Group {
                        SettingRow("Reminders for events", detail = "A scanned invite or ticket offers reminders two days and two hours before.") { Switch(prefs.scanEvents) { v -> state.updateSecure { it.copy(scanEvents = v) } } }
                    }
                    SectionLabel("Reading")
                    Group {
                        SettingRow("Back opens the book", detail = "On a phone, going back from a note shows its notebook at that page.") { Switch(prefs.backToBook) { v -> state.updateSecure { it.copy(backToBook = v) } } }
                        if (!p.material) Hairline()
                        SettingRow("Page-turn animation", detail = "Pages curl over as you turn them, by hand or with a tap. Off: they fade.") { Switch(prefs.pageCurl) { v -> state.updateSecure { it.copy(pageCurl = v) } } }
                    }
                    SectionLabel("Checklists")
                    Group {
                        SettingRow("Move ticked items to the end", detail = "Unticking moves them back up.") { Switch(prefs.sinkTicked) { v -> state.updateSecure { it.copy(sinkTicked = v) } } }
                    }
                    SectionLabel("History")
                    HistorySettings(state, session)
                    SectionLabel("Tour")
                    Group {
                        SettingRow("Show the tour again", detail = "The short tour of each part of Write appears again the next time you open it.") {
                            Pill(if (prefs.toursSeen.isEmpty()) "Will show" else "Show again", enabled = prefs.toursSeen.isNotEmpty()) { state.updateSecure { it.copy(toursSeen = emptySet()) } }
                        }
                    }
                    SectionLabel("Import")
                    ImportSection(state, session)
                }
                SettingsPage.SECURITY -> {
                    SectionLabel("Lock automatically after")
                    Segmented(listOf(1, 5, 15, 30, 60).map { it to "$it min" }, prefs.autoLockMinutes, fill = true) { state.setAutoLock(it) }
                    Text(platform.shortcutHint + "Locking wipes the keys from memory.", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
                    SecuritySettings(state, session)
                    SectionLabel("Privacy")
                    Group {
                        SettingRow("Hide from screenshots", detail = "Also hides Write from screen recording and sharing. The vault and lock screen are always hidden.") {
                            Switch(prefs.captureProtection) { v -> state.updateSecure { it.copy(captureProtection = v) } }
                        }
                    }
                }
                SettingsPage.VAULT -> {
                    SectionLabel("Ask for the passphrase again after")
                    Segmented(listOf(1, 5, 15).map { it to "$it min" }, prefs.vaultMinutes, fill = true) { m -> state.updateSecure { it.copy(vaultMinutes = m) } }
                    if (platform.canAutofill) {
                        SectionLabel("Autofill")
                        var on by remember { mutableStateOf(platform.autofillIsWrite()) }
                        Text(if (on) "Write fills passwords in other apps and browsers. It asks for your passphrase or fingerprint before showing any, " +
                            "and only offers a login on the site or app it was saved for."
                            else "Let Write fill passwords in other apps and browsers. It asks for your passphrase or fingerprint first, and only " +
                            "offers a login on the site or app it was saved for.", style = Type.small, color = p.muted)
                        Spacer(Modifier.height(8.dp))
                        Pill(if (on) "Autofill is on: change" else "Turn on autofill", on = !on) { platform.openAutofillSettings() }
                        androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); on = platform.autofillIsWrite() } }
                    }
                }
                SettingsPage.REMINDERS -> {
                    Group {
                        SettingRow("Pick times with", detail = if (ui.timePicker == "wheel") "Scrolling hours and minutes, and how long until it rings." else "A clock dial, and buttons for an hour or five minutes either way.") {
                            Segmented(listOf("dial" to "Clock", "wheel" to "Wheel"), ui.timePicker) { v -> state.setUi { it.copy(timePicker = v) } }
                        }
                        SettingRow("Show note titles", detail = "Needed for reminders to say something useful on your watch. Off: they just say “Write reminder”.") {
                            Switch(prefs.reminderTitles) { v -> state.updateSecure { it.copy(reminderTitles = v) }; state.refreshReminders() }
                        }
                    }
                    Text(if (platform.name == "Android") "Reminders are set as alarms with Android, so they arrive on time with Write closed, after a restart, and in battery saving. " +
                        "Watches paired with your phone (Huawei, Honor, Wear OS and others) mirror them like any notification; Write itself never talks to the watch or its app."
                        else if (platform.name == "Windows") "Every reminder is handed to Windows as soon as you set it, so it appears whether Write is open or closed, even after a restart."
                        else "On this system Write shows reminders while it's open.", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 8.dp))
                    NotifyIssues(Modifier.padding(top = 10.dp), showAll = true)
                    val scope = rememberCoroutineScope()
                    Spacer(Modifier.height(8.dp))
                    var test by remember { mutableStateOf<String?>(null) }
                    var failed by remember { mutableStateOf(false) }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill("Test now", icon = Icons.bell) { scope.launch { val e = withContext(Dispatchers.IO) { platform.testReminder(false) }; failed = e != null; test = e?.let { "It didn't show: $it" } ?: "Sent. You should see it now." } }
                        Pill("Test with Write closed", icon = Icons.clock) { scope.launch { val e = withContext(Dispatchers.IO) { platform.testReminder(true) }; failed = e != null; test = e?.let { "It wasn't set: $it" } ?: "Close Write now: the test reminder appears in about a minute." } }
                    }
                    test?.let { Text(it, style = Type.small, color = if (failed) p.warn else p.ok, modifier = Modifier.padding(top = 6.dp).testTag("reminder-test-result")) }
                }
                SettingsPage.PLANNER -> PlannerSettings(state, onTab)
                SettingsPage.BACKUP -> BackupSection(state, session)
                SettingsPage.ABOUT -> {
                    Text("Write $VERSION · beta", style = Type.title, color = p.fg)
                    Text("Free software under the GNU GPL v3 or later. Still in beta: keep a backup of anything you can't lose.", style = Type.body, color = p.muted)
                    Spacer(Modifier.height(12.dp))
                    Credits()
                    SectionLabel("Your data")
                    Explain("Encrypted on this device. No account, no server, no analytics.", "Notes, attachments, the vault and settings are encrypted with AES-256-GCM. Your passphrase is turned into a key with " +
                        "Argon2id; it's never stored and never leaves this device. Write's only network traffic is syncing with your own paired devices on your local network, " +
                        "end-to-end encrypted, and you can switch that off. Text recognition, auto-filing and scanning run on this device.")
                    Spacer(Modifier.height(12.dp))
                    OpenSource()
                    SectionLabel("Library folder")
                    Text("${state.library.dir}", style = Type.small, color = p.muted)
                }
                SettingsPage.DEVICES -> {}
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

const val VERSION = "1.7.1"

/**
 * Anything that would stop reminders from appearing (notifications off, alarms not allowed, battery saving), each with
 * a button that opens the right system setting. Checked again every few seconds, so it clears once fixed.
 * [showAll] includes advice (battery saving); otherwise only what would really stop them.
 */
@Composable
fun NotifyIssues(modifier: Modifier = Modifier, showAll: Boolean = false) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    var issues by remember { mutableStateOf<List<NotifyIssue>>(emptyList()) }
    androidx.compose.runtime.LaunchedEffect(platform) { while (true) { issues = runCatching { platform.notificationIssues() }.getOrDefault(emptyList()); kotlinx.coroutines.delay(3_000) } }
    val shown = issues.filter { showAll || it.serious }
    if (shown.isEmpty()) return
    androidx.compose.foundation.layout.Column(modifier.fillMaxWidth().testTag("notify-issues"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.forEach { i ->
            Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)).background(if (i.serious) p.warn.copy(alpha = 0.14f) else p.s1).padding(12.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.bell, if (i.serious) p.warn else p.muted, 18.dp)
                Text(i.text, style = Type.small, color = p.fg, modifier = Modifier.weight(1f))
                i.fix?.let { f -> Pill(i.fixLabel, on = i.serious) { scope.launch { platform.fixNotifications(f); issues = platform.notificationIssues() } } }
            }
        }
    }
}

@Composable
fun Toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, style = Type.body, color = p.fg, modifier = Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Pill("On", on = on) { onChange(true) }
            Pill("Off", on = !on) { onChange(false) }
        }
    }
}

@Composable
private fun BackupSection(state: AppState, session: Library.Session) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val scope = rememberCoroutineScope()
    val prefs = state.securePrefs
    var busy by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    // A backup of a different library: which file and what to do with it once its passphrase / recovery code is typed.
    var needSecret by remember { mutableStateOf<Pair<PickedFile, Boolean>?>(null) }
    var secret by remember { mutableStateOf("") }
    var confirmMerge by remember { mutableStateOf<PickedFile?>(null) }

    fun date(ms: Long) = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").format(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), java.time.ZoneId.systemDefault()))

    fun run(f: PickedFile, merge: Boolean, sec: CharArray?) {
        busy = if (merge) "Restoring…" else "Checking…"; msg = null
        scope.launch {
            try {
                if (merge) {
                    state.saveNow()
                    val r = withContext(Dispatchers.IO) { f.open().use { session.mergeBackup(it, sec) } }
                    val parts = listOfNotNull(
                        "${r.notesAdded} note${if (r.notesAdded == 1) "" else "s"} added",
                        r.notesCopied.takeIf { it > 0 }?.let { "$it kept as a second copy (changed since)" },
                        r.notebooksAdded.takeIf { it > 0 }?.let { "$it notebook${if (it == 1) "" else "s"}" },
                        r.vaultAdded.takeIf { it > 0 }?.let { "$it vault item${if (it == 1) "" else "s"}" },
                        r.filesAdded.takeIf { it > 0 }?.let { "$it picture${if (it == 1) "" else "s"} or file${if (it == 1) "" else "s"}" },
                    )
                    msg = ("Restored: " + parts.joinToString(", ") + ". Nothing here was changed or deleted.") to false
                    state.refreshReminders()
                } else {
                    val r = withContext(Dispatchers.IO) { f.open().use { session.checkBackup(it, sec) } }
                    val what = "${r.notes} notes, ${r.notebooks} notebooks, ${r.vaultItems} vault items and ${r.files} pictures and files"
                    msg = if (r.unreadable == 0) "This backup works. Made ${date(r.createdAt)}${if (r.sameLibrary) "" else " (another library)"}; every part opened: $what." to false
                    else "This backup is damaged: ${r.unreadable} part${if (r.unreadable == 1) "" else "s"} couldn't be read. The rest ($what) is fine. Make a new backup." to true
                }
                needSecret = null; secret = ""
            } catch (e: app.write.core.BackupSecretNeededException) {
                needSecret = f to merge
                msg = if (e.wrong) "That isn't the passphrase or recovery code for that backup." to true
                    else "This backup is from another library. Type its passphrase or recovery code to open it." to false
            } catch (e: app.write.core.BackupException) {
                msg = (e.message ?: "That isn't a Write backup.") to true
            } catch (e: Exception) {
                msg = "Couldn't read the backup: ${e.message ?: "unknown error"}" to true
            } finally { sec?.fill('\u0000'); busy = null }
        }
    }

    Explain("One encrypted file with your whole library. Keep one off this device.", "It opens with your passphrase or your recovery code " +
        "(${LocalPlatform.current.unlockName()} belongs to this device, so it doesn't travel with the backup).")
    Spacer(Modifier.height(8.dp))
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill(if (busy == "Saving…") "Saving…" else "Save a backup…", on = true, enabled = busy == null) {
            state.saveNow()
            busy = "Saving…"; msg = null
            scope.launch {
                try {
                    val d = java.time.LocalDate.now().toString()
                    val ok = platform.save("Write backup $d.${app.write.core.Backup.EXTENSION}", "application/octet-stream") { out -> session.exportBackup(out) }
                    if (ok) msg = "Backup saved. Use “Check a backup” on it any time to make sure it opens." to false
                } catch (e: Exception) {
                    msg = "Couldn't save the backup: ${e.message ?: "unknown error"}" to true
                } finally { busy = null }
            }
        }
        Pill(if (busy == "Checking…") "Checking…" else "Check a backup…", enabled = busy == null) {
            scope.launch { platform.pick(PickKind.BACKUP)?.let { run(it, merge = false, sec = null) } }
        }
        Pill(if (busy == "Restoring…") "Restoring…" else "Restore from a backup…", enabled = busy == null) {
            scope.launch { platform.pick(PickKind.BACKUP)?.let { confirmMerge = it; msg = null } }
        }
    }
    confirmMerge?.let { f ->
        Spacer(Modifier.height(8.dp))
        Group {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Restore “${f.name}” into this library?", style = Type.body, color = p.fg)
                Text("Notes, notebooks, vault items and files from the backup that aren't here are added (including ones deleted since). " +
                    "Nothing here is overwritten or deleted; a note changed in both places is kept twice.", style = Type.small, color = p.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill("Restore", on = true) { confirmMerge = null; run(f, merge = true, sec = null) }
                    Pill("Cancel") { confirmMerge = null }
                }
            }
        }
    }
    needSecret?.let { (f, merge) ->
        Spacer(Modifier.height(8.dp))
        Field(secret, { secret = it }, "That library's passphrase or recovery code", secret = true, modifier = Modifier.testTag("backup-secret"))
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(if (merge) "Restore" else "Check", on = true, enabled = secret.isNotEmpty() && busy == null) { val c = secret.toCharArray(); run(f, merge, c) }
            Pill("Cancel") { needSecret = null; secret = "" }
        }
    }
    msg?.let { (t, bad) -> Spacer(Modifier.height(8.dp)); Text(t, style = Type.small, color = if (bad) p.danger else p.muted, modifier = Modifier.testTag("backup-msg")) }

    if (platform.canPickFolder) {
        SectionLabel("Automatic backups")
        val folder = prefs.autoBackupFolder
        Text(if (folder == null) "Write can save an encrypted backup every week, to Documents › Write backups on this device or a folder you choose " +
            "(a USB drive, an SD card or a folder your own PC syncs), while it's open. Nothing is uploaded anywhere by Write."
            else "Saving to “${remember(folder) { platform.folderLabel(folder) }}”. " +
                (if (prefs.lastAutoBackup > 0) "Last backup ${date(prefs.lastAutoBackup)}. " else "No backup yet. ") +
                "Backups run while Write is unlocked; the oldest beyond the number kept are deleted.",
            style = Type.small, color = p.muted)
        prefs.autoBackupError?.let { Spacer(Modifier.height(4.dp)); Text(it, style = Type.small, color = p.danger) }
        Spacer(Modifier.height(8.dp))
        if (folder != null) {
            Segmented(listOf(1 to "Daily", 7 to "Weekly", 30 to "Monthly"), prefs.autoBackupDays, fill = true) { d -> state.updateSecure { it.copy(autoBackupDays = d) } }
            Spacer(Modifier.height(6.dp))
            Segmented(listOf(3, 5, 10, 30).map { it to "Keep $it" }, prefs.autoBackupKeep, fill = true) { k -> state.updateSecure { it.copy(autoBackupKeep = k) } }
            Spacer(Modifier.height(8.dp))
        }
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // The ordinary folder, no questions: Documents › Write backups on this device.
            val docs = remember { platform.defaultBackupFolder() }
            if (folder == null && docs != null) Pill("Use Documents › Write backups", on = true) {
                scope.launch {
                    state.updateSecure { it.copy(autoBackupFolder = docs, lastAutoBackup = 0, autoBackupError = null) }
                    state.autoBackupIfDue(force = true)?.let { e -> msg = e to true } ?: run { msg = "Automatic backups are on. The first one is in Documents › Write backups." to false }
                }
            }
            Pill(if (folder == null) "Choose a folder…" else "Change folder…", on = folder == null && docs == null) {
                scope.launch {
                    val t = platform.pickFolder() ?: return@launch
                    state.updateSecure { it.copy(autoBackupFolder = t, lastAutoBackup = 0, autoBackupError = null) }
                    state.autoBackupIfDue(force = true)?.let { e -> msg = e to true } ?: run { msg = "Automatic backups are on. The first one is saved." to false }
                }
            }
            if (folder != null) {
                Pill(if (state.autoBackupRunning) "Backing up…" else "Back up now", enabled = !state.autoBackupRunning) {
                    scope.launch { state.autoBackupIfDue(force = true)?.let { e -> msg = e to true } ?: run { msg = "Backup saved to the folder." to false } }
                }
                Pill("Turn off") { state.updateSecure { it.copy(autoBackupFolder = null, autoBackupError = null) } }
            }
        }
    }
}

/** Who made Write, and what each did. */
object Credits {
    val people = listOf(
        "Hopeless Romantic" to listOf("Ideation & Product Direction", "Design", "QA & Real-World Testing"),
        "Claude (Anthropic)" to listOf("Development", "Security Design & Review", "Test Tooling", "OCR Model Evaluation"),
    )
}

@Composable
private fun Credits() {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).border(1.dp, p.line, RoundedCornerShape(18.dp)).padding(horizontal = 20.dp, vertical = 18.dp)
        .testTag("credits"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Made by", style = Type.title, color = p.fg)
        for ((who, roles) in Credits.people) {
            Spacer(Modifier.height(4.dp))
            Text(who, style = Type.body.copy(fontSize = Type.body.fontSize * 1.15f, fontWeight = FontWeight.Medium), color = p.fg)
            Text(roles.joinToString(" · "), style = Type.body, color = p.muted)
        }
    }
}

/** The open-source projects inside Write, with their licences. */
object OpenSourceList {
    /** (project, licence, what Write uses it for). */
    val projects = listOf(
        Triple("Kotlin and kotlinx (coroutines, serialization)", "Apache-2.0", "the language and its libraries"),
        Triple("Jetpack Compose and AndroidX", "Apache-2.0", "the Android interface"),
        Triple("Compose Multiplatform", "Apache-2.0", "the Windows interface"),
        Triple("Bouncy Castle", "MIT-style Bouncy Castle Licence", "Argon2id, ML-KEM and the other cryptography"),
        Triple("PaddleOCR models", "Apache-2.0", "reading text in pictures, on the device"),
        Triple("ONNX Runtime", "MIT", "running the text-recognition models"),
        Triple("ZXing", "Apache-2.0", "reading pairing QR codes"),
        Triple("Material Symbols (Google)", "Apache-2.0", "the planner icon"),
        Triple("Simple Icons", "CC0-1.0", "logos for vault entries; the logos stay the trademarks of their owners"),
        Triple("JNA", "Apache-2.0", "Windows Hello and window features on Windows"),
        Triple("Young Serif, Figtree, Caveat, JetBrains Mono, Tinos, EB Garamond, Literata, Atkinson Hyperlegible, Lexend, " +
            "Pinyon Script, IM Fell and Ma Shan Zheng", "SIL Open Font License 1.1", "the bundled fonts"),
    )
}

@Composable
private fun OpenSource() {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).border(1.dp, p.line, RoundedCornerShape(18.dp))) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide" else "Show") { open = !open }.testTag("open-source")
            .padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Open-source projects", style = Type.body.copy(fontWeight = FontWeight.Medium), color = p.fg)
                Text("${OpenSourceList.projects.size} projects Write is built with", style = Type.small, color = p.muted)
            }
            Icon(if (open) Icons.chevronDown else Icons.chevronRight, p.muted, 18.dp)
        }
        Unfold(open) {
            Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((name, licence, use) in OpenSourceList.projects) Column {
                    Text(name, style = Type.label, color = p.fg)
                    Text("$licence · $use", style = Type.small, color = p.muted)
                }
            }
        }
    }
}

/** Every named colour, by family, with its name; plus a custom colour by hex and the colours picked before. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun NamedColourPicker(selected: String?, yours: List<String>, onPick: (String) -> Unit, onCustom: (String) -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        NamedColours.families.forEach { (family, colours) ->
            Text(family, style = Type.caps, color = p.muted)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                colours.forEach { (name, hex) -> Swatch(name, hex, selected.equals(hex, true)) { onPick(hex) } }
            }
        }
        if (yours.isNotEmpty()) {
            Text("Your colours", style = Type.caps, color = p.muted)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) { yours.forEach { hex -> Swatch(hex, hex, selected.equals(hex, true)) { onPick(hex) } } }
        }
        var custom by remember { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(160.dp)) { Field(custom, { custom = it.take(7) }, "Custom… #RRGGBB") }
            val ok = hexColor(custom.trim().let { if (it.startsWith("#")) it else "#$it" }) != null
            hexColor(custom.trim().let { if (it.startsWith("#")) it else "#$it" })?.let { Box(Modifier.size(28.dp).clip(CircleShape).background(it)) }
            Pill("Use", enabled = ok) { onCustom(custom.trim().let { if (it.startsWith("#")) it else "#$it" }.uppercase()); custom = "" }
        }
        Text("Colours are adjusted slightly when needed so they stay readable in each theme, unless Settings › Appearance › Keep colours readable is off.", style = Type.small, color = p.muted)
    }
}

@Composable
private fun Swatch(name: String, hex: String, on: Boolean, onClick: () -> Unit) {
    val p = LocalPalette.current
    val c = hexColor(hex) ?: return
    Column(Modifier.width(64.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(2.dp).testTag("colour-$name"), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(c).border(if (on) 3.dp else 1.dp, if (on) p.fg else p.line, CircleShape), contentAlignment = Alignment.Center) {
            if (on) Icon(Icons.check, if (c.luminance() > 0.5f) Color.Black else Color.White, 16.dp)
        }
        Text(name, style = Type.small.copy(fontSize = 10.5.sp, lineHeight = 13.sp), color = p.muted, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** A small live preview of where the colour shows. */
@Composable
private fun ColourPreview() {
    val p = LocalPalette.current
    Row(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, p.line, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Wordmark(Type.wordmark.copy(fontSize = 20.sp))
        Box(Modifier.clip(RoundedCornerShape(99.dp)).background(p.pill).padding(horizontal = 12.dp, vertical = 5.dp)) { Text("Notes", style = Type.label, color = p.accentOnPill) }
        Icon(Icons.bell, if (p.touches) p.accent else p.fg, 18.dp)
        Tag("2 today")
        Switch(true) {}
    }
}

/** Tests only: show the Android icon-shape choice in the desktop harness, to take its picture. */
@Volatile var showIconShape = false

/** The app icons: the same copperplate W on other papers. */
private val AppIconLooks = listOf(
    Triple("parchment", "Parchment", Color(0xFFE3CF9F) to Color(0xFF24160C)),
    Triple("midnight", "Midnight", Color(0xFF16161A) to Color(0xFFEDE6D6)),
    Triple("gold", "Gold", Color(0xFFD9B77E) to Color(0xFF2A1A0C)),
    Triple("burgundy", "Burgundy", Color(0xFF5E1A27) to Color(0xFFF2E3C8)),
    Triple("ink", "Ink", Color(0xFFF7F5F0) to Color(0xFF111111)),
)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AppIconPicker(selected: String, wallpaper: Color?, square: Boolean, onPick: (String) -> Unit) {
    val p = LocalPalette.current
    // Android 12+: one more, in the wallpaper's colours (shown here as the launcher will draw it, roughly).
    val looks = AppIconLooks + listOfNotNull(wallpaper?.let { Triple("you", "Wallpaper", lerp(it, Color.White, 0.78f) to lerp(it, Color.Black, 0.6f)) })
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        looks.forEach { (key, label, look) ->
            val on = selected == key
            Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable { onPick(key) }.padding(4.dp).testTag("icon-$key"), horizontalAlignment = Alignment.CenterHorizontally) {
                val shape = if (square && key != "you") RoundedCornerShape(3.dp) else RoundedCornerShape(13.dp)
                Box(Modifier.size(52.dp).clip(shape).background(look.first).border(if (on) 3.dp else 1.dp, if (on) p.fg else p.line, shape),
                    contentAlignment = Alignment.Center) {
                    CentredW(look.second, 26.sp)
                }
                Text(label, style = Type.small, color = if (on) p.fg else p.muted, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/**
 * Screen edges: a live outline of the screen with sliders for its corner rounding and an edge margin, for phones that
 * under-report their corners. The bottom bar and floating buttons follow it. Reset goes back to what the phone reports.
 */
@Composable
private fun ScreenEdges(corner: Float, margin: Float, reported: Float, onCorner: (Float) -> Unit, onMargin: (Float) -> Unit, onReset: () -> Unit) {
    val p = LocalPalette.current
    val r = if (corner >= 0f) corner else reported
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Canvas(Modifier.size(width = 90.dp, height = 190.dp)) {
            val k = size.width / 400f   // a phone about 400 dp wide, drawn to scale
            drawRoundRect(p.fg, cornerRadius = androidx.compose.ui.geometry.CornerRadius(r * k), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
            val inset = maxOf(10f, r - 23f) + margin
            val barH = 46f * k
            drawRoundRect(p.accent, topLeft = androidx.compose.ui.geometry.Offset(inset * k, size.height - (inset * k) - barH),
                size = androidx.compose.ui.geometry.Size(size.width - 2 * inset * k, barH), cornerRadius = androidx.compose.ui.geometry.CornerRadius(barH / 2))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text("Corner rounding: ${r.toInt()} dp" + if (corner < 0f) " (as reported)" else "", style = Type.small, color = p.fg)
            androidx.compose.material3.Slider(r, onCorner, valueRange = 0f..80f)
            Text("Edge margin: ${margin.toInt()} dp", style = Type.small, color = p.fg)
            androidx.compose.material3.Slider(margin, onMargin, valueRange = 0f..24f)
            Pill("Reset", enabled = corner >= 0f || margin != 0f) { onReset() }
        }
    }
    Text("Match the outline to your screen's real corners if the bottom bar looks too close to them.", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
}


/** The phone's bottom bar: up to four tabs, in the order you like; Settings always sits at the end (the start, left-handed). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun BarPicker(state: AppState) {
    val p = LocalPalette.current
    val bar = state.securePrefs.bar()
    fun save(tabs: List<Tab>) = state.updateSecure { it.copy(barTabs = tabs.map { t -> t.name.lowercase() }, devicesInBar = Tab.DEVICES in tabs) }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Writing" to listOf(Tab.NOTES, Tab.REMINDERS, Tab.VAULT), "Planning" to listOf(Tab.PLANNER, Tab.NOTES, Tab.REMINDERS),
            "Password manager" to listOf(Tab.VAULT, Tab.NOTES), "Everything" to listOf(Tab.NOTES, Tab.REMINDERS, Tab.PLANNER, Tab.VAULT)).forEach { (name, tabs) ->
            Chip(name, on = bar == tabs) { save(tabs) }
        }
    }
    Spacer(Modifier.height(8.dp))
    Group(Modifier.testTag("bar-picker")) {
        val order = bar + listOf(Tab.NOTES, Tab.REMINDERS, Tab.PLANNER, Tab.VAULT, Tab.DEVICES).filter { it !in bar }
        order.forEachIndexed { i, t ->
            if (i > 0 && !p.material) Hairline()
            val on = t in bar
            SettingRow(t.label, detail = if (on) "In the bar, place ${bar.indexOf(t) + 1}" else "Still one tap away here in Settings") {
                if (on && bar.indexOf(t) > 0) IconButton(Icons.chevronUp, "Move ${t.label} earlier", size = 32.dp) {
                    val k = bar.indexOf(t); save(bar.toMutableList().also { l -> l[k] = l[k - 1]; l[k - 1] = t })
                }
                Switch(on, enabled = !on && bar.size < 4 || on && bar.size > 1) { v -> save(if (v) bar + t else bar - t) }
            }
        }
    }
    Text("Up to four. A tab that's off keeps working: its reminders and syncing carry on, and it's here in Settings.", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
}

/** Planner settings: work and personal kept apart, and work hours. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun PlannerSettings(state: AppState, onTab: (Tab) -> Unit) {
    val p = LocalPalette.current
    val platform = LocalPlatform.current
    val prefs = state.securePrefs
    if (Tab.PLANNER !in prefs.bar()) { Pill("Open the planner", icon = Icons.planner) { onTab(Tab.PLANNER) }; Spacer(Modifier.height(8.dp)) }
    Text("Each day is a page in the Planner notebook, so it syncs between your devices, searches and backs up like any note. Weeks start on Monday.",
        style = Type.small, color = p.muted)
    if (platform.name == "Android") {
        SectionLabel("Home-screen widget")
        Group {
            SettingRow("Show today on the widget", detail = "Today's events, to-dos and water, only while Write is unlocked; locked, it just says so. Private trackers never appear.") {
                Switch(prefs.widget) { v -> state.updateSecure { it.copy(widget = v) } }
            }
        }
    }
    SectionLabel("Adding")
    Group {
        SettingRow("Keep the add field showing", detail = "Off: it waits at the bottom of the planner until you swipe it up.") {
            Switch(prefs.planAddAlways) { v -> state.updateSecure { it.copy(planAddAlways = v) } }
        }
    }
    SectionLabel("Work and personal")
    Group {
        SettingRow("Keep work and personal apart", detail = "Each gets its own planner, to-dos, reminders and trackers, with a switch at the top to change sides.") {
            Switch(prefs.split) { v -> state.updateSecure { it.copy(split = v) }; state.refreshReminders() }
        }
        if (prefs.split) {
            if (!p.material) Hairline()
            SettingRow("Notebooks too", detail = "A notebook marked Work or Personal (in its menu) shows only on that side; unmarked ones show on both.") {
                Switch(prefs.splitNotebooks) { v -> state.updateSecure { it.copy(splitNotebooks = v) } }
            }
            if (!p.material) Hairline()
            SettingRow("Work reminders wait for work hours", detail = "One that would ring outside them rings when they start instead.") {
                Switch(prefs.quietWork) { v -> state.updateSecure { it.copy(quietWork = v) }; state.refreshReminders() }
            }
        }
    }
    if (prefs.split) {
        val wh = prefs.workHours
        fun set(w: app.write.core.notes.WorkHours) { state.updateSecure { it.copy(workHours = w) }; state.refreshReminders() }
        SectionLabel("Work hours · " + wh.label())
        Text("Days", style = Type.small, color = p.muted)
        androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEachIndexed { i, d ->
                Chip(d, on = (i + 1) in wh.days) { set(wh.copy(days = if ((i + 1) in wh.days) wh.days - (i + 1) else wh.days + (i + 1))) }
            }
        }
        fun hm(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        Text("Start", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 10.dp))
        androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(7 * 60, 8 * 60, 8 * 60 + 30, 9 * 60, 10 * 60).forEach { m -> Chip(hm(m), on = wh.start == m) { set(wh.copy(start = m)) } }
        }
        Text("End", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 10.dp))
        androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(16 * 60, 17 * 60, 17 * 60 + 30, 18 * 60, 19 * 60).forEach { m -> Chip(hm(m), on = wh.end == m) { set(wh.copy(end = m)) } }
        }
    }
}


/** Note history: how many days of earlier versions to keep (or everything), how much space it takes, and clearing it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun HistorySettings(state: AppState, session: Library.Session) {
    val p = LocalPalette.current
    val prefs = state.securePrefs
    var size by remember { mutableStateOf(session.notes.history.size()) }
    var custom by remember { mutableStateOf(if (prefs.historyDays !in listOf(1, 3, 7, 14, 30)) prefs.historyDays.toString() else "") }
    var confirmClear by remember { mutableStateOf(false) }
    Text("Each note keeps earlier versions, encrypted like the note: one every few minutes while you write, and always one before a lot is removed at once. They sync with the note, so every device has all of them. Open a note's menu › History to bring one back.",
        style = Type.small, color = p.muted)
    Spacer(Modifier.height(8.dp))
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(1, 3, 7, 14, 30).forEach { d -> Chip(if (d == 1) "1 day" else "$d days", on = !prefs.historyAll && prefs.historyDays == d) { custom = ""; state.updateSecure { it.copy(historyDays = d, historyAll = false) }; size = session.notes.history.size() } }
        Chip("Keep everything", on = prefs.historyAll) { state.updateSecure { it.copy(historyAll = true) }; size = session.notes.history.size() }
    }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Or days:", style = Type.small, color = p.muted)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.width(110.dp)) { Field(custom, { v -> custom = v.filter(Char::isDigit).take(4); custom.toIntOrNull()?.takeIf { it >= 1 }?.let { d -> state.updateSecure { it.copy(historyDays = d, historyAll = false) } } }, "e.g. 60") }
    }
    Text((if (prefs.historyAll) "Everything is kept, nothing is ever trimmed." else "Counted back from each note's last change, not from today, so a note wiped by accident keeps what it held whenever you notice. Trimmed to 16 MB, oldest first.") + " This is this device's setting; each of your devices keeps history by its own.",
        style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("History takes ${Pictures.human(size)}", style = Type.body, color = p.fg, modifier = Modifier.weight(1f).testTag("history-size"))
        Pill("Clear history", danger = true, enabled = size > 0) { confirmClear = true }
    }
    // Over everything (a popup), not inside the scrolling settings page.
    if (confirmClear) androidx.compose.ui.window.Popup(onDismissRequest = { confirmClear = false }, properties = androidx.compose.ui.window.PopupProperties(focusable = true)) {
        ModalCard({ confirmClear = false }) {
            Text("Clear all history?", style = Type.h2, color = p.fg)
            Text("Every earlier version of every note is deleted, here and on your other devices when they next sync. Your notes as they are now aren't touched.", style = Type.body, color = p.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pill("Cancel") { confirmClear = false }
                Pill("Clear", danger = true) { session.notes.history.clear(); size = 0; confirmClear = false }
            }
        }
    }
}


/**
 * The icon's copperplate W, centred on its ink. Pinyon's W leans right and its swash reaches past the letter's own
 * box, so centring the box put the W right of centre with its tail cut off; this measures where the ink really is
 * (once per size and colour) and centres that, as the launcher icons are.
 */
@Composable
internal fun CentredW(color: Color, fontSize: androidx.compose.ui.unit.TextUnit) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = Type.wordmark.copy(fontSize = fontSize, fontFamily = NoteFonts.family("pinyon"))
    val density = androidx.compose.ui.platform.LocalDensity.current
    val layout = remember(style, density) { measurer.measure("W", style) }
    val ink = remember(layout) { inkBounds(layout, density) }
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val dx = size.width / 2f - ink.center.x; val dy = size.height / 2f - ink.center.y
        translate(dx, dy) { drawText(layout, color) }
    }
}

/** Where a laid-out text's ink actually is (its glyphs' pixels), drawn once into a small bitmap. */
private fun inkBounds(layout: androidx.compose.ui.text.TextLayoutResult, density: androidx.compose.ui.unit.Density): androidx.compose.ui.geometry.Rect {
    val pad = (layout.size.height / 2).coerceAtLeast(4)
    val w = layout.size.width + 2 * pad; val h = layout.size.height + 2 * pad
    val bmp = androidx.compose.ui.graphics.ImageBitmap(w, h)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(density, androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(bmp), androidx.compose.ui.geometry.Size(w.toFloat(), h.toFloat())) {
        translate(pad.toFloat(), pad.toFloat()) { drawText(layout, Color.Black) }
    }
    val px = IntArray(w * h); bmp.readPixels(px)
    var l = w; var t = h; var r = -1; var b = -1
    for (y in 0 until h) for (x in 0 until w) if ((px[y * w + x] ushr 24) > 24) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y }
    if (r < 0) return androidx.compose.ui.geometry.Rect(0f, 0f, layout.size.width.toFloat(), layout.size.height.toFloat())
    return androidx.compose.ui.geometry.Rect((l - pad).toFloat(), (t - pad).toFloat(), (r + 1 - pad).toFloat(), (b + 1 - pad).toFloat())
}
