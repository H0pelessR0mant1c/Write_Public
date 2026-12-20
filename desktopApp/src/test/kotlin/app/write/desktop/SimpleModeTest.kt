package app.write.desktop

import androidx.compose.ui.test.*
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asSkiaBitmap
import app.write.core.crypto.Argon2Params
import app.write.core.model.Block
import app.write.ui.*
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Simple mode: chosen on the first run (nothing picked for you), notes and to-dos, Settings and lock in the header,
 * the vault and planner as optional tabs, and back to Everything with nothing lost. These pin its screens.
 */
@OptIn(ExperimentalTestApi::class)
class SimpleModeTest {
    @TempDir lateinit var dir: Path
    private val pass = "amber quill folio"

    init { Fonts.install { file, weight -> androidx.compose.ui.text.platform.Font("fonts/$file", weight) } }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val out = Paths.get(System.getProperty("user.dir"), "build", "shots").also { Files.createDirectories(it) }
        val roots = onAllNodes(isRoot())
        val count = roots.fetchSemanticsNodes().size
        val base = roots[0].captureToImage()
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(base.width, base.height)
        surface.canvas.drawImage(Image.makeFromBitmap(base.asSkiaBitmap()), 0f, 0f)
        for (i in 1 until count) surface.canvas.drawImage(Image.makeFromBitmap(roots[i].captureToImage().asSkiaBitmap()), 0f, 0f)
        Files.write(out.resolve("$name.png"), surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun ComposeUiTest.waitForText(t: String, ms: Long = 15_000) =
        waitUntil(timeoutMillis = ms) { onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** A few made-up notes, in two notebooks (Simple mode shows them all in one list). */
    private fun sample(s: app.write.core.Library.Session) {
        val home = s.notes.createNotebook("Home", "#2E4A31")
        s.notes.create("Weekend in the hills", listOf(Block.Paragraph("a", "Leaving Friday after work; back Sunday evening.")), home.id)
        s.notes.create("Gift ideas", listOf(Block.Check("a", "A fountain pen for Sam"), Block.Check("b", "Tea for Mei", done = true)))
        s.notes.create("Bike service", listOf(Block.Paragraph("a", "Brakes and chain, before the spring rides.")), home.id)
            .let { s.notes.update(it.copy(pinned = true)) }
    }

    @Test fun `first run asks Simple or Everything, with nothing picked, then shows notes and to-dos`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false, askMode = true, askModeOnWindows = true)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        sample(s)
        state.attach(s)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("mode-chooser").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("mode-continue").assertIsNotEnabled()
        shot("s01-phone-choose")
        onNodeWithTag("mode-simple").performClick()
        onNodeWithTag("mode-continue").assertIsEnabled()
        shot("s02-phone-choose-simple")
        onNodeWithTag("mode-continue").performClick()
        waitUntil(timeoutMillis = 5_000) { state.securePrefs.mode == "simple" }
        waitForText("Gift ideas")
        // Two tabs, no Settings in the bar: it's in the header.
        onNodeWithTag("tab-notes").assertExists(); onNodeWithTag("tab-reminders").assertExists()
        assertTrue(onAllNodesWithTag("tab-settings").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithText("Unsorted").fetchSemanticsNodes().isEmpty(), "no notebooks in Simple mode")
        shot("s03-phone-notes")
        onNodeWithTag("simple-view").performClick()
        waitUntil(timeoutMillis = 5_000) { state.securePrefs.simpleCards }
        shot("s04-phone-notes-cards")
        onNodeWithTag("simple-view").performClick()
        onNodeWithTag("tab-reminders").performClick()
        waitForText("To-dos")
        shot("s05-phone-todos")
        state.lock()
    }

    @Test fun `a new note opens ready to type, with one bar, plain reminders, and share and history in its menu`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        sample(s)
        state.attach(s)
        state.updateSecure { it.copy(mode = "simple") }
        waitForText("Gift ideas")
        onNodeWithContentDescription("New note").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("simple-list").fetchSemanticsNodes().isNotEmpty() }
        // Ready to type: the text goes straight into the note.
        waitForIdle()
        onAllNodesWithTag("block")[0].performTextInput("Call the plumber about the boiler")
        waitUntil(timeoutMillis = 5_000) { s.notes.active().any { it.plainText().contains("plumber") } }
        // One bar: no table, no text styles, no split.
        assertTrue(onAllNodesWithContentDescription("Table").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithContentDescription("Text style").fetchSemanticsNodes().isEmpty())
        shot("s07-phone-new-note")
        onNodeWithTag("simple-remind").performClick()
        waitForText("Tomorrow morning")
        shot("s08-phone-remind")
        onNodeWithTag("remind-tomorrow").performClick()
        waitUntil(timeoutMillis = 5_000) { s.notes.active().first { it.plainText().contains("plumber") }.reminder?.done == false }
        val due = java.time.Instant.ofEpochMilli(s.notes.active().first { it.plainText().contains("plumber") }.reminder!!.due).atZone(java.time.ZoneId.systemDefault())
        assertEquals(java.time.LocalDate.now().plusDays(1), due.toLocalDate()); assertEquals(9, due.hour)
        // The note's menu: share, history and the rest, no notebooks or book view.
        onAllNodesWithContentDescription("More")[0].performClick()
        waitForText("Share…")
        onNodeWithText("History").assertExists()
        assertTrue(onAllNodesWithText("Save as Markdown…").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithContentDescription("Read").fetchSemanticsNodes().isEmpty())
        shot("s09-phone-note-menu")
        onNodeWithText("Share…").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("share-sheet").fetchSemanticsNodes().isNotEmpty() }
        state.lock()
    }

    @Test fun `settings, the optional vault and planner tabs, and back to everything with nothing lost`() = runDesktopComposeUiTest(400, 860) {
        val docs = Files.createDirectories(dir.resolve("Documents"))
        System.setProperty("write.documents", docs.toString())
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        sample(s)
        state.attach(s)
        state.updateSecure { it.copy(mode = "simple") }
        waitForText("Gift ideas")
        // Backups on from the start: asked once. "Turn on" uses Documents › Write backups and saves the first one now.
        onNodeWithTag("simple-backup-ask").assertExists()
        shot("s10-phone-backup-ask")
        onNodeWithTag("simple-backup-on").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("simple-backup-ask").fetchSemanticsNodes().isEmpty() }
        val folder = docs.resolve("Write backups")
        assertEquals(folder.toAbsolutePath().toString(), state.securePrefs.autoBackupFolder)
        waitUntil(timeoutMillis = 15_000) { Files.isDirectory(folder) && Files.list(folder).use { it.anyMatch { f -> f.fileName.toString().endsWith(".writebackup") } } }
        // Encrypted: none of the notes' words appear in the file.
        val backup = Files.list(folder).use { it.filter { f -> f.fileName.toString().endsWith(".writebackup") }.findFirst().get() }
        assertTrue(!String(Files.readAllBytes(backup), Charsets.ISO_8859_1).contains("fountain pen"))
        onNodeWithTag("simple-settings").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("simple-settings-page").fetchSemanticsNodes().isNotEmpty() }
        shot("s11-phone-settings")
        onNodeWithTag("simple-planner").performScrollTo().performClick()
        onNodeWithTag("simple-vault").performClick()
        waitUntil(timeoutMillis = 5_000) { state.securePrefs.simplePlanner && state.securePrefs.simpleVault }
        onNodeWithContentDescription("Back").performClick()
        waitForText("Gift ideas")
        // Four tabs now: Notes, To-dos, Planner, Vault.
        onNodeWithTag("tab-planner").assertExists(); onNodeWithTag("tab-vault").assertExists()
        onNodeWithTag("tab-planner").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("planner").fetchSemanticsNodes().isNotEmpty() }
        waitForText("Mood")
        // Today and Week only; mood and water; nothing to tune.
        assertTrue(onAllNodesWithText("Month").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithTag("edit-trackers").fetchSemanticsNodes().isEmpty())
        assertTrue(onAllNodesWithTag("arrange").fetchSemanticsNodes().isEmpty())
        shot("s12-phone-planner")
        // Back to Everything: the notebook and every note are still there.
        onNodeWithTag("tab-notes").performClick()
        onNodeWithTag("simple-settings").performClick()
        onNodeWithTag("to-everything").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { state.securePrefs.mode == "everything" }
        waitForText("Appearance")
        onNodeWithTag("tab-notes").performClick()
        waitForText("Home")
        assertEquals(3, s.notes.active().count { !it.reminderOnly && it.day == null })
        assertTrue(s.notes.notebookList().any { it.name == "Home" })
        state.lock()
    }

    @Test fun `the tour points at the right thing below a status bar, tall and wide phones`() {
        // The two ends the owner picked: Sony Xperia 1 IV (21:9) and Huawei Pura X Max's cover screen.
        for ((w, h, name) in listOf(Triple(411, 960, "xperia"), Triple(460, 672, "pura"))) runDesktopComposeUiTest(w, h) {
            val d = Files.createTempDirectory("tour")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false, showTours = true)
            // A strip at the top, as Android draws its status bar above the app.
            setContent { App(state, DesktopPlatform(), titleBar = { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxWidth().height(32.dp)) }) }
            val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
            sample(s)
            state.attach(s)
            state.updateSecure { it.copy(mode = "simple", simpleBackupAsked = true) }
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("tour-card").fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            shot("s13-tour-$name-new-note")
            onNodeWithTag("tour-next").performClick(); waitForIdle()
            shot("s14-tour-$name-search")
            state.lock()
        }
    }

    @Test fun `simple mode on paper`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        state.setTheme(ThemeName.PAPER)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        sample(s)
        state.attach(s)
        state.updateSecure { it.copy(mode = "simple", simpleBackupAsked = true, simplePlanner = true) }
        waitForText("Gift ideas")
        shot("s15-phone-paper-notes")
        onAllNodesWithText("Gift ideas")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("simple-list").fetchSemanticsNodes().isNotEmpty() }
        shot("s16-phone-paper-note")
        onNodeWithContentDescription("Back").performClick()
        onNodeWithTag("tab-planner").performClick()
        waitForText("Mood")
        shot("s17-phone-paper-planner")
        state.lock()
    }

    @Test fun `on a narrower window the notes list folds into the sidebar, and folds away to icons`() = runDesktopComposeUiTest(1000, 760) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        sample(s)
        state.attach(s)
        state.updateSecure { it.copy(mode = "simple", simpleBackupAsked = true) }
        // As on the owner's PC: the notes list folds into the sidebar when the window gets narrower (set in Everything).
        state.setUi { it.copy(notesList = "auto") }
        waitForIdle()
        // The list moved into the sidebar: every note is still there to open.
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("side-note").fetchSemanticsNodes().size == 3 }
        shot("s18-medium-list-in-sidebar")
        onAllNodesWithText("Gift ideas")[0].performClick()
        waitForText("Tea for Mei")
        // Folded to icons (Ctrl+\): the note gets the room; the list comes back over it.
        state.setUi { it.copy(sidebar = "icons") }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("sidebar-folded").fetchSemanticsNodes().isNotEmpty() }
        shot("s19-medium-folded")
        state.setUi { it.copy(sidebar = "open") }
        state.lock()
    }

    @Test fun `simple mode on a wide window`() = runDesktopComposeUiTest(1280, 820) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        sample(s)
        state.attach(s)
        state.updateSecure { it.copy(mode = "simple") }
        waitForText("Gift ideas")
        onNodeWithTag("simple-sidebar").assertExists()
        shot("s06-wide-notes")
        state.lock()
    }
}
