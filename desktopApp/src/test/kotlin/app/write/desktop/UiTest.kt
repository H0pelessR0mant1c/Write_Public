package app.write.desktop

import androidx.compose.ui.test.onLast

import androidx.compose.ui.test.rightClick

import androidx.compose.ui.test.performMouseInput

import androidx.compose.runtime.mutableStateOf

import app.write.ui.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.write.core.crypto.Argon2Params
import app.write.core.model.Block
import app.write.core.model.ParaStyle
import app.write.core.model.Note
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class UiTest {
    @TempDir lateinit var dir: Path
    private val pass = "amber quill folio"

    init { Fonts.install { file, weight -> androidx.compose.ui.text.platform.Font("fonts/$file", weight) } }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val out = Paths.get(System.getProperty("user.dir"), "build", "shots").also { Files.createDirectories(it) }
        // The window, with any pop-ups (sheets drawn over everything) laid on top where they sit.
        val roots = onAllNodes(androidx.compose.ui.test.isRoot())
        val count = roots.fetchSemanticsNodes().size
        val base = roots[0].captureToImage()
        val png = if (count == 1) Image.makeFromBitmap(base.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes else {
            val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(base.width, base.height)
            surface.canvas.drawImage(Image.makeFromBitmap(base.asSkiaBitmap()), 0f, 0f)
            for (i in 1 until count) {
                val b = roots[i].fetchSemanticsNode().boundsInRoot
                surface.canvas.drawImage(Image.makeFromBitmap(roots[i].captureToImage().asSkiaBitmap()), b.left, b.top)
            }
            surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes
        }
        Files.write(out.resolve("$name.png"), png)
    }

    private fun ComposeUiTest.waitForText(t: String, ms: Long = 15_000) =
        waitUntil(timeoutMillis = ms) { onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `first run, write a note, lock, wrong passphrase, unlock`() = runDesktopComposeUiTest(1180, 760) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }

        onNodeWithText("Create library").assertIsNotEnabled()
        onNodeWithTag("setup-pass").performTextInput(pass)
        onNodeWithTag("setup-confirm").performTextInput("amber quill foli")
        waitForText("don't match")
        onNodeWithTag("setup-confirm").performTextInput("o")
        onNodeWithText("Create library").assertIsEnabled().performClick()
        // The recovery code is shown once and must be confirmed before Write opens.
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithTag("recovery-code").fetchSemanticsNodes().isNotEmpty() }
        val code = onNodeWithTag("recovery-code").onChildren().fetchSemanticsNodes()
            .joinToString(" ") { it.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { t -> t.text } ?: "" }
        assertEquals(32, code.filter { it.isLetterOrDigit() }.length)
        shot("00-recovery-code")
        onNodeWithTag("recovery-done").assertIsNotEnabled()
        assertNull(state.session)
        onNodeWithTag("recovery-kept").performClick()
        onNodeWithTag("recovery-done").assertIsEnabled().performClick()
        waitUntil(timeoutMillis = 15_000) { state.session != null }

        onNodeWithContentDescription("New note").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("note-title").performTextInput("Site visit")
        onAllNodesWithTag("block")[0].performTextInput("Photograph damp patch")
        onNodeWithContentDescription("Checklist").performClick()
        waitForIdle()
        val note = state.session!!.notes.active().single()
        state.lock()                                              // must save the open edit before wiping keys
        assertNull(state.session)

        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("unlock-pass").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("unlock-pass").performTextInput("not the passphrase")
        onNodeWithText("Unlock").performClick()
        waitForText("isn't right")
        onNodeWithTag("unlock-pass").performTextClearance()
        onNodeWithTag("unlock-pass").performTextInput(pass)
        onNodeWithText("Unlock").performClick()
        waitUntil(timeoutMillis = 15_000) { state.session != null }

        val saved = state.session!!.notes.get(note.id)
        assertNotNull(saved)
        assertEquals("Site visit", saved.title)
        assertEquals(listOf<Block>(Block.Check(saved.blocks[0].id, "Photograph damp patch")), saved.blocks)
        state.lock()

        // The recovery code opens it too, typed in lower case with spaces.
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("use-recovery").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("use-recovery").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("unlock-code").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("unlock-code").performTextInput(code.lowercase())
        shot("08b-unlock-recovery")
        onNodeWithText("Unlock with recovery code").performClick()
        waitUntil(timeoutMillis = 15_000) { state.session != null }
        assertEquals("Site visit", state.session!!.notes.get(note.id)!!.title)
        state.lock()
    }

    @Test fun `security settings, passphrase and recovery code`() = runDesktopComposeUiTest(1180, 900) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val (s, _) = state.library.createWithRecovery(pass.toCharArray(), Argon2Params.FLOOR)
        state.attach(s)
        onNodeWithTag("tab-settings").performClick()
        onNodeWithTag("settings-security").performClick(); waitForIdle()
        waitForText("not confirmed as saved")     // made outside the setup screen, so never confirmed
        shot("15-settings-security")
        // New recovery code: asks for the passphrase first, then shows the code once.
        onNodeWithText("Make a new recovery code").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("reauth-code-pass").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("reauth-code-pass").performTextInput(pass)
        onNodeWithText("Continue").performClick()
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithTag("recovery-code").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("recovery-kept").performClick()
        onNodeWithTag("recovery-done").performClick()
        waitForText("old one no longer works")
        assertEquals("1", s.getMeta("recovery-saved"))
        // No phone lock on this machine, so the passphrase can't be removed.
        waitForText("To go passphrase-free")
        onNodeWithTag("settings-backup").performClick(); waitForIdle()
        waitForText("Check a backup")
        shot("16-settings-backup")
        state.lock()
    }

    @Test fun `security chip test shows results and only then suggests StrongBox`() = runDesktopComposeUiTest(1180, 1400) {
        val calls = ArrayList<ChipMethod>()
        val fake = object : QuickUnlock {
            override val label = "Use phone lock"; override val name = "phone lock"
            override fun available() = true
            override suspend fun enable(session: app.write.core.Library.Session) = false
            override suspend fun unlock(library: app.write.core.Library): app.write.core.Library.Session? = null
            override suspend fun verify(library: app.write.core.Library) = false
            override fun disable(session: app.write.core.Library.Session) {}
            override val canTestChip = true
            override val hasStrongBox = true
            override suspend fun testChip(method: ChipMethod): List<ChipCheck> {
                calls += method
                return listOf(ChipCheck("TEE", "10 seconds", method, true, "worked"), ChipCheck("StrongBox", "10 seconds", method, true, "worked"),
                    ChipCheck("TEE", "each use", method, true, "worked"), ChipCheck("StrongBox", "each use", method, true, "worked"))
            }
        }
        val base = DesktopPlatform()
        val platform = object : Platform by base { override val quickUnlock: QuickUnlock = fake }
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, platform) }
        val (s, _) = state.library.createWithRecovery(pass.toCharArray(), Argon2Params.FLOOR)
        state.attach(s)
        onNodeWithTag("tab-settings").performClick()
        onNodeWithTag("settings-security").performClick(); waitForIdle()
        waitForText("This phone has a StrongBox")
        onNodeWithText("Test with fingerprint").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("chip-results").fetchSemanticsNodes().isNotEmpty() }
        // One check method isn't enough to suggest StrongBox.
        waitForText("Run the test with the other check too")
        onNodeWithText("Test with phone PIN").performClick()
        waitForText("StrongBox passed every test")
        shot("42-chip-test")
        assertEquals(listOf(ChipMethod.FINGERPRINT, ChipMethod.PIN), calls)
        state.lock()
    }

    @Test fun `columns resize, fold and are remembered, focus mode and note windows`() = runDesktopComposeUiTest(1280, 800) {
        val (state, s) = seeded()
        val note = s.notes.active().single()
        // Drag the notes list wider.
        onNodeWithTag("divider-list").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(120f, 0f)); up() }
        waitForIdle()
        val listW = state.uiPrefs.columns["m"]?.get(1) ?: 0f
        assertTrue(listW in 440f..520f, "list width $listW")
        // A long drag in many small steps follows the pointer all the way (1.5 only moved by the last step).
        onNodeWithTag("divider-list").performTouchInput { down(center); repeat(12) { moveBy(androidx.compose.ui.geometry.Offset(25f, 0f)) }; up() }
        waitForIdle()
        val wider = state.uiPrefs.columns["m"]?.get(1) ?: 0f
        assertTrue(wider >= listW + 200f, "list width after a long drag: $wider (was $listW)")
        onNodeWithTag("divider-list").performTouchInput { doubleClick(center) }
        waitForIdle()
        // Drag the sidebar narrow: it folds to icons; double-click brings it back.
        onNodeWithTag("divider-sidebar").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(-160f, 0f)); up() }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("sidebar-folded").fetchSemanticsNodes().isNotEmpty() }
        shot("43-sidebar-folded")
        onNodeWithTag("divider-sidebar").performTouchInput { doubleClick(center) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("sidebar-folded").fetchSemanticsNodes().isEmpty() }
        // Focus mode: just the note.
        onAllNodesWithText("Site visit, Kensal Rd", substring = true)[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        state.focusMode = true; waitForIdle()
        assertTrue(onAllNodesWithTag("search").fetchSemanticsNodes().isEmpty())
        shot("44-focus")
        onNodeWithText("Leave focus (Esc)").performClick(); waitForIdle()
        assertTrue(onAllNodesWithTag("search").fetchSemanticsNodes().isNotEmpty())
        // A note moved to its own window closes in the main window.
        state.openInWindow(note.id); waitForIdle()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isEmpty() }
        assertEquals(listOf(note.id), state.noteWindows.toList())
        state.lock()
        assertTrue(state.noteWindows.isEmpty())
    }

    @Test fun `an empty quick jot is not kept, a written one is`() = runDesktopComposeUiTest(420, 500) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        state.attach(s)
        val empty = s.notes.create(blocks = listOf(Block.Paragraph("p", "")))
        var show by mutableStateOf(true)
        setContent { if (show) NoteWindow(state, DesktopPlatform(), empty.id, jot = true) { show = false } }
        waitForIdle()
        show = false; waitForIdle()
        assertNull(s.notes.get(empty.id))
        val kept = s.notes.create(blocks = listOf(Block.Paragraph("p", "")))
        show = true
        setContent { if (show) NoteWindow(state, DesktopPlatform(), kept.id, jot = true) { show = false } }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("block").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithTag("block")[0].performTextInput("Ring the bank")
        waitForIdle()
        show = false; waitForIdle()
        assertEquals("Ring the bank", (s.notes.get(kept.id)?.blocks?.firstOrNull() as? Block.Paragraph)?.text)
        state.lock()
    }

    @Test fun `ctrl+V pastes a screenshot and copied files, and a locked file says why`() = runDesktopComposeUiTest(1180, 800) {
        val shot = java.awt.image.BufferedImage(640, 360, java.awt.image.BufferedImage.TYPE_INT_RGB).also { val g = it.createGraphics(); g.color = java.awt.Color.ORANGE; g.fillRect(0, 0, 640, 360); g.dispose() }
        val png = assertNotNull(ClipboardImage.png(shot))
        var clip: List<PickedFile>? = null
        var pickResult: PickedFile? = null
        val base = DesktopPlatform()
        val platform = object : Platform by base {
            override fun clipboardFiles() = clip
            override suspend fun pick(kind: PickKind) = pickResult
        }
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, platform) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        s.notes.create("Paste here", listOf(Block.Paragraph("a", "Above")))
        state.attach(s)
        waitForText("Paste here")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("block").fetchSemanticsNodes().isNotEmpty() }
        val id = s.notes.active().single().id
        onAllNodesWithTag("block")[0].performClick()
        // A screenshot on the clipboard becomes a picture.
        clip = listOf(PickedFile("Pasted picture.png", "image/png", png.size.toLong()) { java.io.ByteArrayInputStream(png) })
        onAllNodesWithTag("block")[0].performKeyInput { keyDown(androidx.compose.ui.input.key.Key.CtrlLeft); pressKey(androidx.compose.ui.input.key.Key.V); keyUp(androidx.compose.ui.input.key.Key.CtrlLeft) }
        waitUntil(timeoutMillis = 10_000) { s.notes.get(id)!!.blocks.any { it is Block.Image } }
        // Copied files: a document is attached.
        clip = listOf(PickedFile("quote.pdf", "application/pdf", 4) { java.io.ByteArrayInputStream(byteArrayOf(37, 80, 68, 70)) })
        onAllNodesWithTag("block")[0].performKeyInput { keyDown(androidx.compose.ui.input.key.Key.CtrlLeft); pressKey(androidx.compose.ui.input.key.Key.V); keyUp(androidx.compose.ui.input.key.Key.CtrlLeft) }
        waitUntil(timeoutMillis = 10_000) { s.notes.get(id)!!.blocks.any { it is Block.Attachment && it.name == "quote.pdf" } }
        // Text on the clipboard isn't intercepted.
        clip = null
        // A file Windows won't let Write read: a plain reason, no crash.
        pickResult = PickedFile("locked.xlsx", null, null) { throw java.nio.file.AccessDeniedException("C:/locked.xlsx") }
        onAllNodesWithContentDescription("More")[1].performClick()
        onNodeWithText("Attach a file").performClick()
        waitForText("Windows didn't allow reading it")
        shot("45-paste")
        state.lock()
    }

    @Test fun `about shows the credits and that Write is in beta`() = runDesktopComposeUiTest(1180, 900) {
        val (state, _) = seeded()
        onNodeWithTag("tab-settings").performClick()
        onNodeWithTag("settings-about").performClick(); waitForIdle()
        waitForText("Hopeless Romantic")
        waitForText("Security Design & Review")
        waitForText("· beta")
        assertTrue(onAllNodesWithText("ONNX Runtime").fetchSemanticsNodes().isEmpty())     // folded until opened
        onNodeWithTag("open-source").performClick()
        waitForText("ONNX Runtime")
        shot("46-about")
        state.lock()
    }

    @Test fun `the pill glides between tabs`() = runDesktopComposeUiTest(420, 120) {
        var sel by androidx.compose.runtime.mutableIntStateOf(0)
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalPlatform provides DesktopPlatform()) {
                WriteTheme(UiPrefs(), null) {
                    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(LocalPalette.current.bg).padding(16.dp)) {
                        PillTrack(listOf("Notes", "Reminders", "Vault", "Settings"), sel, { sel = it })
                    }
                }
            }
        }
        waitForIdle(); shot("30-pill-0")
        mainClock.autoAdvance = false
        onNodeWithTag("seg-Settings").performClick()
        for (ms in listOf(80, 160, 240, 320)) { mainClock.advanceTimeBy(80); shot("30-pill-$ms") }
        mainClock.autoAdvance = true
        waitForIdle(); shot("30-pill-end")
        assertEquals(3, sel)
    }

    @Test fun `quick jot opens writing and drawing side by side`() = runDesktopComposeUiTest(1280, 800) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val (s, _) = state.library.createWithRecovery(pass.toCharArray(), Argon2Params.FLOOR)
        state.attach(s)
        waitForIdle()
        onNodeWithContentDescription("Quick jot: write and draw side by side").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Close split").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithTag("block")[0].performTextInput("Call the plumber re boiler")
        waitForIdle(); shot("31-split")
        val n = s.notes.active().single()
        assertTrue(n.blocks.any { it is Block.Drawing })
        onAllNodesWithContentDescription("Close split")[0].performClick()
        waitForIdle()
        assertTrue(onAllNodesWithContentDescription("Close split").fetchSemanticsNodes().isEmpty())
        state.lock()
    }

    @Test fun `automatic backups name and prune only their own files`() {
        val names = listOf("Write auto-backup 2026-12-01 0900.writebackup", "Write auto-backup 2026-12-03 0900.writebackup",
            "Write auto-backup 2026-12-02 0900 (1).writebackup", "Write backup 2026-11-01.writebackup", "holiday.jpg",
            "Write auto-backup 2026-12-04 0900.writebackup")
        assertEquals(listOf("Write auto-backup 2026-12-02 0900 (1).writebackup", "Write auto-backup 2026-12-01 0900.writebackup"), AutoBackups.toDelete(names, 2))
        assertEquals(emptyList(), AutoBackups.toDelete(names, 10))
        assertTrue(AutoBackups.toDelete(names, 0).size == 3)        // always keeps at least one
    }

    @Test fun `screens for review`() = runDesktopComposeUiTest(1180, 760) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        shot("01-setup")
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val r = s.notes
        val work = r.createNotebook("Work · 2026", "#2F5DA8")
        val home = r.createNotebook("Home", "#2C6E62")
        val recipes = r.createNotebook("Recipes", "#9A6A0A")
        r.create("Paella for six", listOf(Block.Paragraph("a", "Saffron, a good pinch. Bomba rice 450 g. Stock 1.2 L, hot."), Block.Paragraph("b", "Rest 5 minutes, covered.")), recipes.id)
        r.create("Gift ideas", listOf(Block.Check("a", "Fountain pen, fine nib", true), Block.Check("b", "Ink sampler (iron gall)"), Block.Check("c", "Leather A5 cover")), home.id)
        r.create("Flights to Lisbon", listOf(Block.Paragraph("a", "TP 1351 · seat 14C. Gate closes 06:35. Hotel: Rua das Flores 12.")))
        r.create("Meeting: supplier rates", listOf(Block.Paragraph("a", "Agreed 4% increase. Send revised quote by Thu. Ask for 60-day terms.")), work.id)
        r.create("Quarter numbers", listOf(Block.Paragraph("a", "Revenue up 6% on Q2."), Block.Table("t", listOf(listOf("Item", "Q2", "Q3"), listOf("Revenue", "41.2k", "43.7k"), listOf("Parts", "9.1k", "10.4k")))), work.id)
        val visit = r.create("Site visit, Kensal Rd", listOf(
            Block.Paragraph("h", "Before we go", ParaStyle.H2),
            Block.Paragraph("a", "Bring the laser measure. Keys from the agent at 8:30."),
            Block.Check("c1", "Photograph damp patch", true), Block.Check("c2", "Check boiler serial", true), Block.Check("c3", "Measure bay window"),
            Block.Paragraph("q", "Ask about the party wall agreement.", ParaStyle.QUOTE),
            Block.Table("t", listOf(listOf("Room", "Size"), listOf("Lounge", "4.20 × 5.65 m"), listOf("Kitchen", "3.10 × 3.85 m"))),
        ), work.id)
        r.update(r.get(visit.id)!!.copy(pinned = true))
        val old = r.create("Old shopping list", listOf(Block.Check("a", "Milk"))); r.moveToTrash(old.id)
        state.attach(s)
        waitForText("Site visit, Kensal Rd")
        shot("02-notes")
        onNodeWithTag("search").performTextInput("lisbon")
        waitForIdle(); shot("03-search")
        onNodeWithTag("search").performTextClearance()
        onNodeWithTag("trash").performClick(); waitForIdle(); shot("04-trash")
        onAllNodesWithText("Work · 2026")[0].performClick(); waitForIdle(); shot("04b-notebook")
        onNodeWithTag("tab-settings").performClick(); waitForIdle(); shot("05-settings")
        onNodeWithTag("seg-Paper").performClick(); waitForIdle(); shot("06-settings-paper")
        onNodeWithTag("settings-notes").performClick(); waitForIdle(); shot("06b-settings-notes")
        onNodeWithTag("seg-Notes").performClick(); waitForIdle(); shot("07-notes-paper")
        onNodeWithTag("tab-reminders").performClick(); waitForIdle(); shot("07b-reminders")
        onNodeWithTag("seg-Notes").performClick()
        onNodeWithContentDescription("Read").performClick(); waitForIdle(); shot("07c-book-spread")
        onNodeWithContentDescription("Close book").performClick()
        onAllNodesWithText("Work · 2026")[0].performClick()
        onNodeWithContentDescription("Notebook settings").performClick(); waitForIdle(); shot("07d-studio")
        onNodeWithTag("seg-Paper").performClick(); waitForIdle(); shot("07e-studio-paper")
        onNodeWithContentDescription("Back").performClick()
        state.lock(); waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("unlock-pass").fetchSemanticsNodes().isNotEmpty() }; shot("08-unlock-paper")
        assertTrue(Files.exists(Paths.get(System.getProperty("user.dir"), "build", "shots", "02-notes.png")))
    }

    @Test fun `big cards pop a note out to read, swipe to the next, edit opens it`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        state.setUi { it.copy(density = ListDensity.BIG) }
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        s.notes.create("Paella for six", listOf(Block.Paragraph("a", "Saffron, a good pinch.")))
        s.notes.create("Gift ideas", listOf(Block.Check("a", "Fountain pen, fine nib")))
        state.attach(s)
        waitForText("Gift ideas")
        shot("14a-phone-big-cards")
        onAllNodesWithTag("big-card")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-peek").fetchSemanticsNodes().isNotEmpty() }
        waitForText("1 of 2")
        shot("14b-phone-note-popped-out")
        onNodeWithTag("note-peek").performTouchInput { swipeLeft(startX = right - 30f, endX = left + 30f) }
        waitForText("2 of 2")
        waitForIdle()
        val visible = onAllNodesWithText("Edit").fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.left >= 0f && it.boundsInRoot.width > 0f }
        onAllNodesWithText("Edit")[visible].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        state.lock()
    }

    @Test fun `reminder icons are guessed from the words, and times can be picked on a wheel`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        state.setUi { it.copy(timePicker = "wheel") }
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        state.attach(s)
        onNodeWithTag("tab-reminders").performClick()
        onNodeWithTag("quick-reminder").performTextInput("take vitamin D tomorrow 9am")
        onNodeWithTag("quick-reminder").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { s.notes.active().any { it.reminder?.icon == "medicine" } }
        onNodeWithTag("quick-reminder").performTextInput("drink water")
        onNodeWithTag("quick-reminder").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { s.notes.active().any { it.reminder?.icon == "water" } }
        onNodeWithText("All").performClick()
        shot("13d-phone-reminder-icons")
        onNodeWithTag("todo-handle").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("time-wheel", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        waitForText("Rings in")
        shot("13e-phone-time-wheel")
        state.lock()
    }

    @Test fun `planner adds to-dos, events and notes to the day, tracks water and mood, and keeps work apart`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        state.attach(s)
        onNodeWithTag("tab-planner").performClick()
        // The add field waits at the bottom until it's swiped up (or tapped).
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("plan-add-handle").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("plan-add-handle").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("plan-add").fetchSemanticsNodes().isNotEmpty() }
        val planner = app.write.core.notes.Planner(s.notes)
        val book = planner.book("")!!
        fun add(text: String) {
            onNodeWithTag("plan-add").performTextInput(text)
            onNodeWithTag("plan-add").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
            waitForIdle()
        }
        add("Book the dentist")
        add("Water the plants")
        waitUntil(timeoutMillis = 5_000) { planner.page(book.id, java.time.LocalDate.now())?.checklistProgress()?.second == 2 }
        onNodeWithTag("plan-add").performTextInput("lunch with Ana 11:59pm")
        waitForText("also a reminder")
        onNodeWithTag("plan-add").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { s.notes.active().any { it.title == "Lunch with Ana" && it.reminder?.kind == "event" } }
        onNodeWithText("Note").performClick()
        add("Slept well; the new pillow helps.")
        waitForText("Slept well; the new pillow helps.")
        onAllNodesWithText("Water the plants")[0].performClick()
        onAllNodesWithTag("to-tomorrow")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { planner.page(book.id, java.time.LocalDate.now().plusDays(1))?.checklistProgress()?.second == 1 }
        onNodeWithTag("mood-4").performClick()
        onNodeWithTag("water-2").performClick()
        waitUntil(timeoutMillis = 5_000) { planner.page(book.id, java.time.LocalDate.now())?.day?.values?.get("water") == "750" }
        shot("15a-phone-planner-day")
        onNodeWithTag("tracker-water").performTouchInput { swipeUp() }
        shot("15b-phone-planner-trackers")
        onNodeWithTag("seg-Month").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("month").fetchSemanticsNodes().isNotEmpty() }
        shot("15c-phone-planner-month")
        onNodeWithTag("seg-Year").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("year").fetchSemanticsNodes().isNotEmpty() }
        shot("15d-phone-planner-year")
        onNodeWithTag("seg-Week").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("week").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("seg-Day").performClick()
        onNodeWithTag("edit-trackers").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("tracker-catalogue").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("Plants watered").performClick()
        waitUntil(timeoutMillis = 5_000) { planner.setup(book.id).trackers.any { it.id == "plants" } }
        shot("15e-phone-planner-catalogue")
        onNodeWithText("Done").performClick()
        // Work and personal apart: the work side has its own planner and trackers, and its reminders stay on it.
        state.updateSecure { it.copy(split = true, side = "work") }
        waitUntil(timeoutMillis = 5_000) { planner.book("work") != null }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("tracker-focus").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText("Slept well; the new pillow helps.").assertCountEquals(0)
        onAllNodesWithText("Lunch with Ana").assertCountEquals(0)
        shot("15f-phone-planner-work")
        onNodeWithText("Personal").performClick()
        waitForText("Slept well; the new pillow helps.")
        state.lock()
    }

    @Test fun `planner top three, a scanned receipt into spending, sharing without private trackers, and the widget`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        val base = DesktopPlatform()
        val today = java.time.LocalDate.now()
        val receipt = listOf("TAX INVOICE", "Corner Grocer", "Date : " + today.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")), "Oat milk 2.40",
            "Sub Total 6.20", "Total Amount 6.51", "Card 6.51").mapIndexed { i, t -> app.write.core.scan.TextLine(0.05f, 0.02f + i * 0.04f, 0.95f, 0.05f + i * 0.04f, t) }
        val saved = ArrayList<Pair<String, ByteArray>>()
        var widget: WidgetDay? = WidgetDay("unset", emptyList())
        val platform = object : Platform by base {
            override suspend fun pick(kind: PickKind) = PickedFile("receipt.jpg", "image/jpeg", 3) { java.io.ByteArrayInputStream(byteArrayOf(1, 2, 3)) }
            override fun pixels(bytes: ByteArray) = Argb(1, 1, IntArray(1))
            override val ocr: Ocr = object : Ocr {
                override suspend fun recognise(image: ByteArray) = ""
                override suspend fun readLines(image: Argb) = receipt
            }
            override suspend fun save(suggestedName: String, mime: String, write: (java.io.OutputStream) -> Unit): Boolean {
                val o = java.io.ByteArrayOutputStream(); write(o); saved += mime to o.toByteArray(); return true
            }
            override fun updateWidget(day: WidgetDay?) { widget = day }
        }
        setContent { App(state, platform) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        state.attach(s)
        onNodeWithTag("tab-planner").performClick()
        // The add field waits at the bottom until it's swiped up (or tapped).
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("plan-add-handle").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("plan-add-handle").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("plan-add").fetchSemanticsNodes().isNotEmpty() }
        val planner = app.write.core.notes.Planner(s.notes)
        val book = planner.book("")!!
        listOf("Send the deck to Priya", "Book the dentist").forEach {
            onNodeWithTag("plan-add").performTextInput(it)
            onNodeWithTag("plan-add").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
            waitForIdle()
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("star").fetchSemanticsNodes().size == 2 }
        onAllNodesWithTag("star")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("top-three").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, app.write.core.notes.Planner.topOf(planner.page(book.id, today)).size)
        // An event in an abstract (ink pour) notebook: its schedule bar is a strip of that pour.
        val pourBook = s.notes.createNotebook(app.write.core.model.Notebook("", "Studio work", color = "#1F4E9C", cover = "abstract", finish = "sapphire", createdAt = 0, seed = 7))
        s.notes.create("Design review", notebookId = pourBook.id).let { x -> s.notes.update(x.copy(reminderOnly = true,
            reminder = app.write.core.model.Reminder.of(java.time.ZonedDateTime.now().withHour(23).withMinute(30).toInstant().toEpochMilli(), listOf(0)))) }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("schedule-pour", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        // The widget gets today's to-dos while unlocked.
        waitUntil(timeoutMillis = 5_000) { widget?.lines?.any { it.contains("Book the dentist") } == true }
        shot("16a-phone-planner-top-three")

        // Scan a receipt: read on the device, checked, then added to Spending.
        onNodeWithTag("plan-scan-open").performClick()
        onNodeWithTag("plan-scan-pick").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("plan-scan-add").fetchSemanticsNodes().isNotEmpty() }
        waitForText("Corner Grocer")
        shot("16b-phone-planner-scan-receipt")
        onNodeWithTag("plan-scan-add").performClick()
        waitUntil(timeoutMillis = 5_000) { planner.page(book.id, today)?.day?.money?.any { it.cents == 651L && it.scanned && it.category == "Groceries" } == true }

        // Share: private trackers (Spending) stay out unless included; a PDF is a PDF.
        onNodeWithTag("plan-share").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("share-sheet").fetchSemanticsNodes().isNotEmpty() }
        shot("16c-phone-planner-share")
        onNodeWithText("Text").performClick()
        onNodeWithTag("share-save").performClick()
        waitUntil(timeoutMillis = 5_000) { saved.isNotEmpty() }
        val text = String(saved.last().second)
        assertTrue("Book the dentist" in text && "Spending" !in text, text)
        onNodeWithText("Include private trackers (medication, cycle, spending…)").performClick()
        onNodeWithTag("share-save").performClick()
        waitUntil(timeoutMillis = 5_000) { saved.size == 2 }
        assertTrue("Spending: £6.51" in String(saved.last().second), String(saved.last().second))
        onNodeWithText("PDF").performClick()
        onNodeWithTag("share-save").performClick()
        waitUntil(timeoutMillis = 10_000) { saved.size == 3 }
        assertEquals("application/pdf", saved.last().first)
        assertTrue(String(saved.last().second, Charsets.ISO_8859_1).startsWith("%PDF-1.4"))
        // On ruled paper the day's page draws the rules, with its text on them.
        onNodeWithText("Image").performClick()
        onNodeWithText("Lined").performScrollTo().performClick()
        onNodeWithTag("share-save").performClick()
        waitUntil(timeoutMillis = 10_000) { saved.size == 4 }
        Files.write(Paths.get(System.getProperty("user.dir"), "build", "shots", "16d-planner-share-ruled.png"), saved.last().second)
        onNodeWithContentDescription("Close").performClick()
        state.lock()
        waitForIdle()
        assertEquals(null, widget)
    }

    @Test fun `planner limits, a budget, doses, the day's water and arranging the page`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val pl = app.write.core.notes.Planner(s.notes)
        val b = pl.ensureBook("").id
        val today = java.time.LocalDate.now()
        pl.saveSetup(b, pl.setup(b).let { st -> st.copy(trackers = st.trackers + app.write.core.model.TrackerCatalogue.all.getValue("caffeine")) })
        pl.setValue(b, today, "caffeine", "4")
        pl.addMoney(b, today, "spend", "Groceries", 4250)
        state.attach(s)
        onNodeWithTag("tab-planner").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("tracker-caffeine").fetchSemanticsNodes().isNotEmpty() }
        // A limit to keep under: over it, the tile says so.
        onNodeWithTag("tracker-settings-caffeine").performScrollTo().performClick()
        onNodeWithTag("limit").performTextInput("3")
        onNodeWithText("Done").performClick()
        waitUntil(timeoutMillis = 5_000) { pl.setup(b).trackers.first { it.id == "caffeine" }.limit == 3.0 }
        waitForText("limit 3")
        // A monthly budget: what's left shows on the tile.
        onNodeWithTag("tracker-settings-spend").performScrollTo().performClick()
        onNodeWithTag("budget").performTextInput("300")
        onNodeWithText("Done").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("budget-left").fetchSemanticsNodes().isNotEmpty() }
        waitForText("£257.50 left this month")
        // Doses with times.
        onNodeWithTag("tracker-settings-meds").performScrollTo().performClick()
        onNodeWithText("Add a dose").performClick()
        waitForIdle()
        onNodeWithText("Done").performClick()
        // The day's water: a goal of your own.
        onNodeWithTag("tracker-settings-water").performScrollTo().performClick()
        onNodeWithText("3.0 L").performClick()
        onNodeWithText("Done").performClick()
        waitUntil(timeoutMillis = 5_000) { pl.setup(b).waterGoal == 3000 }
        // Arranging: notes hidden, trackers first.
        onNodeWithTag("arrange").performScrollTo().performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("arrange-sheet").fetchSemanticsNodes().isNotEmpty() }
        repeat(4) { onNodeWithContentDescription("Move Trackers up").performClick() }
        waitUntil(timeoutMillis = 5_000) { pl.setup(b).shownSections().first() == "trackers" }
        shot("20a-phone-planner-arrange")
        onNodeWithText("Done").performClick()
        pl.saveSetup(b, pl.setup(b).copy(hidden = setOf("notes")))
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("open-day-page").fetchSemanticsNodes().isEmpty() }
        shot("20b-phone-planner-trackers-first")
        state.lock()
    }

    @Test fun `a note wiped by accident comes back from its history`() = runDesktopComposeUiTest(1280, 820) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val text = "Walked the ridge at dawn; the fog lifted over the valley by nine and the river shone."
        val n = s.notes.create("Field notes", listOf(Block.Paragraph("a", text)))
        s.notes.update(s.notes.get(n.id)!!.copy(blocks = listOf(Block.Paragraph("a", ""))))   // wiped, saved
        state.attach(s)
        waitForText("Field notes")
        onAllNodesWithText("Field notes")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithContentDescription("More")[0].performClick()
        onNodeWithText("History").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("history-version").fetchSemanticsNodes().isNotEmpty() }
        waitForText("Before most of it was removed")
        onAllNodesWithTag("history-version")[0].performClick()
        onNodeWithTag("history-restore").performClick()
        onNodeWithTag("history-restore-confirm").performClick()
        waitUntil(timeoutMillis = 5_000) { s.notes.get(n.id)!!.plainText() == text }
        waitForText("the fog lifted")
        // The emptied version is kept too, so the restore can be undone.
        assertTrue(s.notes.history.versions(n.id).any { it.note.plainText().isBlank() })
        state.lock()
    }

    @Test fun `colours can be kept exactly as picked, readability off`() {
        // The palette: a navy accent on black is lightened to stand out, unless that's turned off.
        val navy = hexColor("#1B2A4A")!!
        val on = palette(ThemeName.BLACK, UiStyle.FLAT, "#1B2A4A", true, null)
        val off = palette(ThemeName.BLACK, UiStyle.FLAT, "#1B2A4A", true, null, readable = false)
        assertTrue(on.accent != navy && PaperStyles.contrast(on.accent, on.bg) >= 3f)
        assertEquals(navy, off.accent)
        assertEquals(navy, off.standOut(navy))
        assertTrue(off.onAccent == androidx.compose.ui.graphics.Color.White, "text on the accent still picks white on navy")
        // Oxblood with tinted pills: off, the pill is oxblood itself with white text.
        val ox = hexColor("#5E1914")!!
        val pills = palette(ThemeName.BLACK, UiStyle.FLAT, "#5E1914", true, null, ColourOn.BOTH, readable = false)
        assertEquals(ox, pills.pill); assertEquals(androidx.compose.ui.graphics.Color.White, pills.onPill)
        for ((theme, w) in listOf(ThemeName.BLACK to 400, ThemeName.PAPER to 1280)) runDesktopComposeUiTest(w, 860) {
            val d = java.nio.file.Files.createTempDirectory("exact")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
            state.setTheme(theme)
            // Oxblood on black (the tester's colour) with tinted pills; ivory on paper.
            state.setUi { it.copy(accent = if (theme == ThemeName.BLACK) "#5E1914" else "#F2EAD8", colourOn = ColourOn.BOTH) }
            setContent { App(state, DesktopPlatform()) }
            val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
            val book = s.notes.createNotebook("Night shift", if (theme == ThemeName.BLACK) "#141414" else "#F2EAD8")
            s.notes.create("Rota", listOf(Block.Paragraph("a", "Mon, Wed, Fri.")), book.id)
            state.attach(s)
            waitForText("Rota")
            val t = if (theme == ThemeName.BLACK) "phone-black" else "wide-paper"
            onAllNodesWithText("Settings")[0].performClick(); waitForIdle()
            onNodeWithTag("settings-appearance").performClick(); waitForIdle()
            onNodeWithTag("readable-accents").performScrollTo()
            shot("85a-readable-on-$t")
            onNodeWithTag("readable-accents").performClick()
            waitUntil(timeoutMillis = 5_000) { !state.uiPrefs.readableAccents }
            waitForText("Shown exactly as you picked them")
            shot("85b-readable-off-$t")
            if (w < 600) onAllNodesWithTag("tab-notes")[0].performClick() else onAllNodesWithText("All notes")[0].performClick()
            waitForIdle(); waitForText("Rota")
            shot("85c-readable-off-list-$t")
            state.lock()
        }
    }

    @Test fun `app icons have the W centred on its ink, and a square shape`() {
        showIconShape = true
        try {
            for (theme in listOf(ThemeName.BLACK, ThemeName.PAPER)) runDesktopComposeUiTest(400, 860) {
                val d = java.nio.file.Files.createTempDirectory("icons")
                val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
                state.setTheme(theme)
                state.setUi { it.copy(appIcon = "burgundy") }
                setContent { App(state, DesktopPlatform()) }
                state.attach(state.library.create(pass.toCharArray(), Argon2Params.FLOOR))
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("tab-settings").fetchSemanticsNodes().isNotEmpty() }
                onAllNodesWithTag("tab-settings")[0].performClick(); waitForIdle()
                onNodeWithTag("settings-appearance").performClick(); waitForIdle()
                onNodeWithTag("icon-shape").performScrollTo()
                val t = if (theme == ThemeName.BLACK) "black" else "paper"
                shot("86a-icons-$t")
                onNodeWithText("Square").performClick()
                waitUntil(timeoutMillis = 5_000) { state.uiPrefs.iconShape == "square" }
                waitForText("edge to edge")
                shot("86b-icons-square-$t")
                state.lock()
            }
        } finally { showIconShape = false }
    }

    @Test fun `the tab pill can slide into place instead of drawing in like ink`() {
        for (mode in listOf("ink", "slide")) runDesktopComposeUiTest(400, 860) {
            val d = java.nio.file.Files.createTempDirectory("pill")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
            state.setUi { it.copy(pillMotion = mode) }
            setContent { App(state, DesktopPlatform()) }
            state.attach(state.library.create(pass.toCharArray(), Argon2Params.FLOOR))
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("tab-vault").fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            mainClock.autoAdvance = false
            onAllNodesWithTag("tab-vault")[0].performClick()
            val out = java.nio.file.Paths.get(System.getProperty("user.dir"), "build", "shots").also { java.nio.file.Files.createDirectories(it) }
            for (i in 0 until 8) {
                mainClock.advanceTimeBy(40)
                val img = onAllNodes(androidx.compose.ui.test.isRoot())[0].captureToImage()
                java.nio.file.Files.write(out.resolve("87-pill-$mode-$i.png"), org.jetbrains.skia.Image.makeFromBitmap(img.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
            }
            mainClock.advanceTimeBy(1000); mainClock.autoAdvance = true; waitForIdle()
            state.lock()
        }
    }

    @Test fun `what Lara adds waits in From Lara, to keep or undo`() {
        showLaraSettings = true
        try {
            for ((theme, w, h) in listOf(Triple(ThemeName.BLACK, 400, 860), Triple(ThemeName.PAPER, 1280, 820))) runDesktopComposeUiTest(w, h) {
                val d = java.nio.file.Files.createTempDirectory("lara")
                val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
                state.setTheme(theme)
                val mem = object : app.write.core.link.LinkStore { var t: String? = null; override fun read() = t; override fun write(text: String) { t = text } }
                state.lara = app.write.core.link.LaraInbox(mem)
                setContent { App(state, DesktopPlatform()) }
                val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
                s.notes.create("Groceries", listOf(Block.Paragraph("a", "Bread, eggs.")))
                state.attach(s)
                fun ask(tool: String, json: String) = state.lara!!.handle("""{"tool":"$tool","args":$json}""", s)
                val day = java.time.LocalDate.now().plusDays(2)
                ask(app.write.link.WriteLink.Tools.ADD_NOTE, """{"request_id":"n1","title":"Boiler model","text":"Vaillant 832, serviced in March."}""")
                ask(app.write.link.WriteLink.Tools.ADD_TODO, """{"request_id":"t1","text":"Oat milk and bin bags"}""")
                ask(app.write.link.WriteLink.Tools.ADD_REMINDER, """{"request_id":"r1","title":"Call the plumber","at":"${day}T15:00"}""")
                val meds = app.write.link.WriteLink.parseAnswer(ask(app.write.link.WriteLink.Tools.ADD_REMINDER, """{"request_id":"r2","title":"Gym","at":"${day}T07:30","repeat":{"every":"week","days":["MON","THU"]}}"""))
                state.lara!!.keep(meds.id!!)
                state.laraChanged()
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("lara-banner").fetchSemanticsNodes().isNotEmpty() }
                val t = if (theme == ThemeName.BLACK) "phone-black" else "wide-paper"
                shot("88a-lara-banner-$t")
                onNodeWithTag("lara-banner").performClick()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("lara-inbox").fetchSemanticsNodes().isNotEmpty() }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("lara-item", useUnmergedTree = true).fetchSemanticsNodes().size == 4 }
                shot("88b-lara-inbox-$t")
                // Keep the note, undo the to-do: the to-do comes off today's page, the note stays.
                onAllNodesWithTag("lara-undo", useUnmergedTree = true)[2].performClick(); waitForIdle()
                onAllNodesWithTag("lara-keep", useUnmergedTree = true).onLast().performClick(); waitForIdle()
                shot("88c-lara-inbox-after-$t")
                assertTrue(s.notes.active().none { n -> n.blocks.any { it is Block.Check && it.text == "Oat milk and bin bags" } }, "the undone to-do is off its page")
                assertTrue(s.notes.active().any { it.title == "Boiler model" })
                onAllNodesWithContentDescription("Close").onLast().performClick(); waitForIdle()
                // The repeating reminder shows its days.
                onAllNodesWithTag("tab-reminders")[0].performClick(); waitForIdle()
                onAllNodesWithText("Upcoming")[0].performClick(); waitForIdle()
                waitForText("every Mon, Thu")
                shot("88d-lara-reminders-$t")
                // Settings › Devices › Lara.
                if (w < 600) { onAllNodesWithTag("tab-settings")[0].performClick(); waitForIdle(); onNodeWithTag("settings-devices").performScrollTo().performClick() }
                else { onAllNodesWithText("Settings")[0].performClick(); waitForIdle(); onNodeWithTag("settings-devices").performClick() }
                waitForIdle()
                onNodeWithTag("lara-allow").performScrollTo()
                shot("88e-lara-settings-$t")
                onNodeWithTag("lara-allow").performClick()
                waitUntil(timeoutMillis = 5_000) { state.uiPrefs.laraAllowed }
                state.lock()
            }
        } finally { showLaraSettings = false }
    }

    @Test fun `a weekly reminder on chosen days, set in the reminder sheet`() {
        for ((theme, w, h) in listOf(Triple(ThemeName.BLACK, 400, 860), Triple(ThemeName.PAPER, 1280, 820))) runDesktopComposeUiTest(w, h) {
            val d = java.nio.file.Files.createTempDirectory("days")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
            state.setTheme(theme)
            setContent { App(state, DesktopPlatform()) }
            val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
            state.attach(s)
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("tab-reminders").fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithTag("tab-reminders")[0].performClick(); waitForIdle()
            onNodeWithTag("todo-handle").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("reminder-sheet").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithTag("reminder-title").performTextInput("Gym")
            onNodeWithTag("reminder-repeat").performScrollTo().performClick(); waitForIdle()
            onNodeWithText("Every week").performClick(); waitForIdle()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("reminder-days", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            // Monday and Thursday, and not the day it started on (unless that's one of them).
            val start = java.time.LocalDate.now().dayOfWeek
            for (c in listOf("MON", "THU")) if (app.write.core.notes.RepeatRule.dayOf(c) != start) onNodeWithTag("day-$c", useUnmergedTree = true).performClick()
            if (start != java.time.DayOfWeek.MONDAY && start != java.time.DayOfWeek.THURSDAY)
                onNodeWithTag("day-${app.write.core.notes.RepeatRule.DAY_CODES[start.value - 1]}", useUnmergedTree = true).performClick()
            waitForText("Every Mon, Thu")
            if (start != java.time.DayOfWeek.MONDAY && start != java.time.DayOfWeek.THURSDAY) waitForText("Starts ")
            val t = if (theme == ThemeName.BLACK) "phone-black" else "wide-paper"
            shot("89a-reminder-days-$t")
            onNodeWithContentDescription("Save").performClick()
            waitUntil(timeoutMillis = 5_000) { s.notes.active().any { it.title == "Gym" } }
            val n = s.notes.active().single { it.title == "Gym" }
            assertEquals(setOf(java.time.DayOfWeek.MONDAY, java.time.DayOfWeek.THURSDAY), s.notes.reminderExtras.daysFor(n))
            val due = java.time.Instant.ofEpochMilli(n.reminder!!.dueAt).atZone(java.time.ZoneId.systemDefault()).dayOfWeek
            assertTrue(due == java.time.DayOfWeek.MONDAY || due == java.time.DayOfWeek.THURSDAY, "starts on a chosen day")
            onAllNodesWithText("All")[0].performClick(); waitForIdle()
            waitForText("every Mon, Thu")
            shot("89b-reminder-days-list-$t")
            state.lock()
        }
    }

    @Test fun `folding sections open top-down, never from the side`() {
        for (theme in listOf(ThemeName.BLACK, ThemeName.PAPER)) runDesktopComposeUiTest(400, 860) {
            val d = java.nio.file.Files.createTempDirectory("fold")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
            state.setTheme(theme)
            setContent { App(state, DesktopPlatform()) }
            val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
            state.attach(s)
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("tab-settings").fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithTag("tab-settings")[0].performClick(); waitForIdle()
            onNodeWithTag("settings-about").performScrollTo().performClick(); waitForIdle()
            onNodeWithTag("open-source").performScrollTo()
            val t = if (theme == ThemeName.BLACK) "black" else "paper"
            mainClock.autoAdvance = false
            onNodeWithTag("open-source").performClick()
            for (i in 0 until 4) { mainClock.advanceTimeBy(70); shot("84-unfold-$t-$i") }
            mainClock.advanceTimeBy(600); mainClock.autoAdvance = true; waitForIdle()
            waitForText("Kotlin and kotlinx")
            // Every row starts at the same left edge while it opens: nothing slides in from the side.
            val x0 = onNodeWithText("Kotlin and kotlinx", substring = true).fetchSemanticsNode().boundsInRoot.left
            assertTrue(x0 > 10f, "the list is laid out from its left edge")
            mainClock.autoAdvance = false
            onNodeWithTag("open-source").performClick()
            for (i in 0 until 3) { mainClock.advanceTimeBy(70); shot("84-fold-$t-$i") }
            mainClock.advanceTimeBy(600); mainClock.autoAdvance = true; waitForIdle()
            state.lock()
        }
    }

    @Test fun `history says it syncs, in the sheet and in Settings`() {
        for ((theme, w, h) in listOf(Triple(ThemeName.BLACK, 400, 860), Triple(ThemeName.PAPER, 1280, 820))) runDesktopComposeUiTest(w, h) {
            val d = java.nio.file.Files.createTempDirectory("hist")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
            state.setTheme(theme)
            setContent { App(state, DesktopPlatform()) }
            val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
            val n = s.notes.create("Field notes", listOf(Block.Paragraph("a", "Walked the ridge at dawn; the fog lifted over the valley by nine and the river shone.")))
            s.notes.update(s.notes.get(n.id)!!.copy(blocks = listOf(Block.Paragraph("a", ""))))
            state.attach(s)
            waitForText("Field notes")
            onAllNodesWithText("Field notes")[0].performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithContentDescription("More")[0].performClick()
            onNodeWithText("History").performClick()
            waitForText("from all your devices")
            val tag = if (theme == ThemeName.BLACK) "phone-black" else "wide-paper"
            shot("82a-history-sheet-$tag")
            state.lock()
            // Settings › Notes › History, and the clear question.
            state.library.unlock(pass.toCharArray()).let { state.attach(it) }
            waitForText("Field notes")
            if (w < 600) { onAllNodesWithText("Settings")[0].performClick() } else onAllNodesWithText("Settings")[0].performClick()
            waitForIdle()
            onNodeWithTag("settings-notes").performClick(); waitForIdle()
            onNodeWithTag("history-size").performScrollTo()
            waitForText("each of your devices keeps history")
            shot("82b-history-settings-$tag")
            onNodeWithText("Clear history").performClick()
            waitForText("on your other devices when they next sync")
            shot("82c-history-clear-$tag")
            state.lock()
        }
    }

    @Test fun `a short tour the first time each part opens, once, skippable, and shown again from Settings`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false, showTours = true)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        state.attach(s)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("tour-card").fetchSemanticsNodes().isNotEmpty() }
        waitForText("Start a note")
        shot("21a-phone-tour-notes")
        onNodeWithTag("tour-next").performClick(); waitForText("Find anything")
        onNodeWithTag("tour-next").performClick(); waitForText("Notebooks")
        onNodeWithTag("tour-next").performClick()
        waitUntil(timeoutMillis = 5_000) { "notes" in state.securePrefs.toursSeen }
        onAllNodesWithTag("tour").assertCountEquals(0)
        // The planner's own tour, skipped.
        onNodeWithTag("tab-planner").performClick()
        waitForText("Day, week, month, year")
        shot("21b-phone-tour-planner")
        onNodeWithTag("tour-skip").performClick()
        waitUntil(timeoutMillis = 5_000) { "planner" in state.securePrefs.toursSeen }
        // Not again.
        onNodeWithTag("tab-notes").performClick(); waitForIdle()
        onNodeWithTag("tab-planner").performClick(); waitForIdle()
        onAllNodesWithTag("tour").assertCountEquals(0)
        state.updateSecure { it.copy(toursSeen = emptySet()) }
        waitForText("Day, week, month, year")
        state.lock()
    }

    @Test fun `planner on paper and on a wide window`() = runDesktopComposeUiTest(1280, 820) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        state.setTheme(ThemeName.PAPER)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val pl = app.write.core.notes.Planner(s.notes)
        val b = pl.ensureBook("").id
        val today = java.time.LocalDate.now()
        pl.addTodo(b, today, "Send the deck to Priya").let { x -> pl.toggle(x.id, x.blocks.last().id); pl.toggleTop(b, today, x.blocks.last().id) }
        pl.addTodo(b, today, "Book the dentist")
        pl.addNote(b, today, "Slept well; the new pillow helps.")
        pl.setValue(b, today, "mood", "4"); pl.setValue(b, today, "water", "1250"); pl.setValue(b, today, "sleep", "7.25")
        pl.addMoney(b, today, "spend", "Groceries", 1420)
        state.attach(s)
        onNodeWithTag("tab-planner").performClick()
        waitForText("Book the dentist")
        shot("17a-wide-paper-planner-day")
        onNodeWithTag("seg-Month").performClick(); waitForIdle(); shot("17b-wide-paper-planner-month")
        onNodeWithTag("seg-Day").performClick()
        onNodeWithTag("plan-share").performClick(); waitForIdle(); shot("17c-wide-paper-share")
        state.lock()
    }

    @Test fun `phone layout shows list, opens a note full screen, goes back to the list`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        shot("10-phone-setup")
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val book = s.notes.createNotebook("Work · 2026", "#2F5DA8")
        s.notes.create("Site visit, Kensal Rd", listOf(Block.Paragraph("a", "Bring the laser measure."), Block.Check("c", "Photograph damp patch", true), Block.Check("d", "Measure bay window")), book.id)
        s.notes.create("Gift ideas", listOf(Block.Check("a", "Fountain pen, fine nib")))
        s.notes.create("Paella for six", listOf(Block.Paragraph("a", "Saffron, a good pinch.")))
        state.attach(s)
        waitForText("Gift ideas")
        onAllNodesWithTag("note-title").assertCountEquals(0)          // phone: list only, no editor beside it
        shot("11-phone-list")
        onNodeWithText("Gift ideas").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("note-title").assertExists()
        shot("12-phone-editor")
        onNodeWithContentDescription("Back").performClick()
        waitForText("Gift ideas")
        onAllNodesWithTag("note-title").assertCountEquals(0)
        // A note in a notebook: back opens the notebook as a book at that page, back again returns to the list.
        onNodeWithText("Site visit, Kensal Rd").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Back").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("page-count").fetchSemanticsNodes().isNotEmpty() }
        shot("12b-phone-book")
        onNodeWithContentDescription("Close book").performClick()
        waitForText("Gift ideas")
        onNodeWithContentDescription("New note").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("note-title").performTextInput("Typed on a phone")
        onNodeWithContentDescription("Back").performClick()
        waitForText("Typed on a phone")
        onNodeWithTag("tab-reminders").performClick()
        // The to-do bar: Enter adds at once; words naming a time make it a reminder.
        onNodeWithTag("quick-reminder").performTextInput("call Sam tomorrow 9am")
        waitForText("Reminds you")
        onNodeWithTag("quick-reminder").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { s.notes.active().any { it.title == "Call Sam" && it.reminder != null } }
        val sam = s.notes.active().first { it.title == "Call Sam" }
        assert(sam.reminderOnly)
        val due = java.time.Instant.ofEpochMilli(sam.reminder!!.dueAt).atZone(java.time.ZoneId.systemDefault())
        assert(due.toLocalDate() == java.time.LocalDate.now().plusDays(1) && due.hour == 9 && due.minute == 0) { due.toString() }
        // Without a time it's a to-do: listed under To-do in Today, never alerted.
        onNodeWithTag("quick-reminder").performTextInput("buy stamps")
        onNodeWithTag("quick-reminder").performKeyInput { pressKey(androidx.compose.ui.input.key.Key.Enter) }
        waitUntil(timeoutMillis = 5_000) { s.notes.active().any { it.title == "Buy stamps" } }
        assert(s.notes.active().first { it.title == "Buy stamps" }.reminder!!.untimed)
        onNodeWithText("Today").performClick()
        waitForText("TO-DO"); waitForText("Buy stamps")
        // The handle (like swiping the bar up) opens the card with the words filled in; nothing is made until it's saved.
        onNodeWithTag("quick-reminder").performTextInput("dentist friday 3pm")
        onNodeWithTag("todo-handle").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("reminder-sheet").fetchSemanticsNodes().isNotEmpty() }
        assert(s.notes.active().none { it.title == "Dentist" })
        onNodeWithTag("reminder-time").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("clock-dial", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        shot("13c-phone-reminder-clock")
        onNodeWithContentDescription("Save").performClick()
        waitUntil(timeoutMillis = 5_000) { s.notes.active().any { it.title == "Dentist" && it.reminder?.untimed == false } }
        // The search bar only searches.
        s.notes.create("Water the plants", emptyList()).let { s.notes.update(it.copy(reminder = app.write.core.model.Reminder(System.currentTimeMillis() + 7_200_000), reminderOnly = true)) }
        onNodeWithText("All").performClick()
        waitForText("Call Sam")
        onNodeWithTag("reminder-search").performTextInput("plants")
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Call Sam").fetchSemanticsNodes().isEmpty() }
        waitForText("Water the plants")
        onNodeWithTag("reminder-search").performTextClearance()
        waitForText("Call Sam")
        shot("13a-phone-reminders")
        onNodeWithTag("tab-settings").performClick(); waitForIdle(); shot("13-phone-settings")
        onNodeWithTag("settings-appearance").performClick(); waitForIdle(); shot("13b-phone-appearance")
        state.lock()
    }

    @Test fun `an ink-pour book turns its pour in round the inside covers and down the spine`() = runDesktopComposeUiTest(1280, 820) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val book = s.notes.createNotebook(app.write.core.model.Notebook("", "Personal", color = "#556B2F", cover = "abstract", finish = "sunrise", createdAt = 0, seed = 11))
        s.notes.create("Weekend in the hills", listOf(Block.Paragraph("a", "Leaving Friday after work.")), book.id)
        s.notes.create("Gift ideas", listOf(Block.Paragraph("a", "A fountain pen for Sam.")), book.id)
        state.attach(s)
        waitForText("Personal")
        onAllNodesWithText("Personal")[0].performClick()
        waitForIdle()
        onAllNodesWithContentDescription("Read as a book")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("page-count").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Next page").performClick()
        waitForText("Page 1 of 2")
        waitUntil(timeoutMillis = 10_000) { Pour.ready.intValue > 0 }
        waitForIdle()
        shot("74-pour-book-inside-cover")
        onNodeWithContentDescription("Next page").performClick(); waitForText("Page 2 of 2")
        waitForIdle()
        shot("75-pour-book-inside-back")
        state.lock()
    }

    @Test fun `text sits on the rules of ruled paper, in the editor and in the book`() = runDesktopComposeUiTest(1280, 820) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        state.setTheme(ThemeName.PAPER)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val book = s.notes.createNotebook("Field notes", "#2E4A31")
        s.notes.create("Weekend in the hills", listOf(
            Block.Paragraph("a", "Leaving Friday after work; back Sunday evening if the weather holds and the trains run on time, which they rarely do on a Sunday."),
            Block.Paragraph("b", "Packing", ParaStyle.H1),
            Block.Check("c", "Boots and spare socks", done = true),
            Block.Check("d", "Map of the ridge path"),
            Block.Paragraph("e", "Costs", ParaStyle.H2),
            Block.Paragraph("f", "Cabin for two nights, shared with Sam; fuel split with Alex."),
            Block.Paragraph("g", "Leave the key with the neighbours.", ParaStyle.QUOTE),
        ), book.id)
        state.attach(s)
        waitForText("Weekend in the hills")
        onAllNodesWithText("Weekend in the hills")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        shot("84-ruled-editor")
        onAllNodesWithContentDescription("Read")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("page-count").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        shot("85-ruled-book")
        state.lock()
    }

    @Test fun `a book opens like a printed one, its cover and pages turning, and closes at the back`() = runDesktopComposeUiTest(1280, 820) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val book = s.notes.createNotebook("Field notes", "#2E4A31")
        s.notes.create("Day one", listOf(Block.Paragraph("a", "Walked the ridge.")), book.id)
        s.notes.create("Day two", listOf(Block.Paragraph("a", "Rain.")), book.id)
        s.notes.create("Day three", listOf(Block.Paragraph("a", "Home.")), book.id)
        state.attach(s)
        waitForText("Field notes")
        onAllNodesWithText("Field notes")[0].performClick()
        waitForIdle()
        onAllNodesWithContentDescription("Read as a book")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("page-count").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        shot("70-book-closed-centred")
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Next page").performClick()
        mainClock.advanceTimeBy(260)
        shot("71-book-cover-opening")
        mainClock.advanceTimeBy(800)
        mainClock.autoAdvance = true
        // Laid out like a printed book: the inside of the cover beside page 1.
        waitForText("Page 1 of 3")
        shot("72-book-open")
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Next page").performClick()
        mainClock.advanceTimeBy(200); shot("72b-page-turn-early")
        mainClock.advanceTimeBy(140); shot("72c-page-turn-middle")
        mainClock.advanceTimeBy(140); shot("72d-page-turn-late")
        mainClock.advanceTimeBy(900)
        mainClock.autoAdvance = true
        waitForText("Pages 2–3 of 3")
        onNodeWithContentDescription("Next page").performClick(); waitForText("Inside the back cover")
        // Closing at the back: the back cover swings over as one stiff board, onto the last page.
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Next page").performClick()
        mainClock.advanceTimeBy(180); shot("73a-book-closing-early")
        mainClock.advanceTimeBy(160); shot("73b-book-closing-middle")
        mainClock.advanceTimeBy(160); shot("73c-book-closing-late")
        mainClock.advanceTimeBy(900)
        mainClock.autoAdvance = true
        waitForText("Back cover")
        shot("73-book-back")
        // And back again, a page at a time.
        onNodeWithContentDescription("Previous page").performClick(); waitForText("Inside the back cover")
        onNodeWithContentDescription("Previous page").performClick(); waitForText("Pages 2–3 of 3")
        state.lock()
    }

    @Test fun `in the book on a phone, one tap makes back go to the list`() {
        for (theme in listOf(ThemeName.BLACK, ThemeName.PAPER)) runDesktopComposeUiTest(400, 860) {
            val d = java.nio.file.Files.createTempDirectory("btl")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
            state.setTheme(theme)
            setContent { App(state, DesktopPlatform()) }
            val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
            val book = s.notes.createNotebook("Field notes", "#2E4A31")
            s.notes.create("Day one", listOf(Block.Paragraph("a", "Walked the ridge.")), book.id)
            state.attach(s)
            waitForText("Day one")
            onNodeWithText("Day one").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription("Back").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("back-to-list").fetchSemanticsNodes().isNotEmpty() }
            shot(if (theme == ThemeName.BLACK) "79a-phone-book-back-to-list" else "79b-phone-book-back-to-list-paper")
            onNodeWithTag("back-to-list").performClick()
            waitUntil(timeoutMillis = 5_000) { !state.securePrefs.backToBook }
            waitForText("Back now goes to the list")
            // From now on, back from a note goes straight to the list.
            onNodeWithText("Day one").performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription("Back").performClick()
            waitForIdle()
            assertTrue(onAllNodesWithTag("page-count").fetchSemanticsNodes().isEmpty(), "no book this time")
            state.lock()
        }
    }

    @Test fun `on a phone a page curls over by hand, and falls back if let go early`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val book = s.notes.createNotebook("Field notes", "#2E4A31")
        s.notes.create("Day one", listOf(Block.Paragraph("a", "Walked the ridge.")), book.id)
        s.notes.create("Day two", listOf(Block.Paragraph("a", "Rain.")), book.id)
        state.attach(s)
        waitForText("Field notes")
        // On a phone, going back from a note in a notebook opens the notebook as a book at that page.
        onNodeWithText("Day one").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Back").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("page-count").fetchSemanticsNodes().isNotEmpty() }
        waitForText("Page 1 of 2")
        // Drawn a little way and let go: it falls back.
        val area = onAllNodesWithTag("book-pages")[0]
        // (slowly: a quick flick turns the page, as with paper)
        mainClock.autoAdvance = false
        area.performTouchInput { down(Offset(right - 20f, bottom * 0.8f)) }
        for (x in listOf(40f, 60f, 80f, 90f)) { mainClock.advanceTimeBy(120); area.performTouchInput { moveTo(Offset(right - x, bottom * 0.8f)) } }
        mainClock.advanceTimeBy(300)
        area.performTouchInput { up() }
        mainClock.advanceTimeBy(600)
        mainClock.autoAdvance = true
        waitForIdle(); waitForText("Page 1 of 2")
        // Drawn most of the way across: it turns.
        mainClock.autoAdvance = false
        area.performTouchInput { down(Offset(right - 20f, bottom * 0.8f)) }
        mainClock.advanceTimeBy(64)
        area.performTouchInput { moveTo(Offset(centerX, bottom * 0.75f)) }
        mainClock.advanceTimeBy(64); shot("77-phone-turn-mid")
        mainClock.advanceTimeBy(64); shot("18a-phone-page-held")
        area.performTouchInput { moveTo(Offset(left + 20f, bottom * 0.75f)); up() }
        mainClock.advanceTimeBy(800)
        mainClock.autoAdvance = true
        waitForText("Page 2 of 2")
        state.lock()
    }

    @Test fun `an ink-pour notebook marks its notes with the most involved part of its pour`() {
        for ((theme, w) in listOf(ThemeName.BLACK to 1280, ThemeName.PAPER to 400)) runDesktopComposeUiTest(w, 820) {
            val d = java.nio.file.Files.createTempDirectory("pour")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
            state.setTheme(theme)
            setContent { App(state, DesktopPlatform()) }
            val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
            val book = s.notes.createNotebook(app.write.core.model.Notebook("", "Personal", color = "#556B2F", cover = "abstract", finish = "sunrise", createdAt = 0, seed = 11))
            s.notes.create("Weekend in the hills", listOf(Block.Paragraph("a", "Leaving Friday after work.")), book.id)
            s.notes.create("Gift ideas", listOf(Block.Paragraph("a", "A fountain pen for Sam.")), book.id)
            state.attach(s)
            waitForText("Gift ideas")
            // The pour's own colour, not the plain olive stored underneath.
            val sl = Pour.slice(book)
            val c = sl.colour
            assertTrue(kotlin.math.abs(c.red - 0x55 / 255f) + kotlin.math.abs(c.green - 0x6B / 255f) + kotlin.math.abs(c.blue - 0x2F / 255f) > 0.3f, "not the stored olive")
            assertTrue(maxOf(c.red, c.green, c.blue) - minOf(c.red, c.green, c.blue) > 0.15f, "a colour, not grey")
            assertTrue(sl.w > 0f && sl.h > 0f && sl.x + sl.w <= 1f && sl.y + sl.h <= 1f)
            waitUntil(timeoutMillis = 10_000) { Pour.ready.intValue > 0 }
            waitForIdle()
            shot(if (theme == ThemeName.BLACK) "83-pour-marks-wide" else "23-phone-pour-marks-paper")
            state.lock()
        }
    }

    @Test fun `an ink-pour cover is drawn sharp at the size it's shown`() = runDesktopComposeUiTest(1280, 820) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val book = s.notes.createNotebook(app.write.core.model.Notebook("", "Studio work", color = "#1F4E9C", cover = "abstract", finish = "graphite", createdAt = 0, seed = 7))
        s.notes.create("Day one", listOf(Block.Paragraph("a", "Walked the ridge.")), book.id)
        state.attach(s)
        waitForText("Studio work")
        onAllNodesWithText("Studio work")[0].performClick(); waitForIdle()
        onAllNodesWithContentDescription("Read as a book")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("page-count").fetchSemanticsNodes().isNotEmpty() }
        // Drawn once in the background as a master (not the small one stretched), and kept: it's on a notebook.
        waitUntil(timeoutMillis = 20_000) { Pour.image(s.notes.notebooks.value[book.id]!!, 600f, 850f).width == Pour.MASTER_W }
        waitForIdle(); shot("19-book-pour-cover-sharp")
        // A list-sized cover is scaled down from the master, not drawn again.
        assertTrue(Pour.image(s.notes.notebooks.value[book.id]!!, 40f, 56f).width in 32..64)
        // A pour no notebook has (a "Pour again" not kept) never gets a master.
        val tried = s.notes.notebooks.value[book.id]!!.copy(seed = 99)
        assertTrue(Pour.image(tried, 600f, 850f).width < Pour.MASTER_W)
        state.lock()
    }

    @Test fun `a long note flows onto more pages in the book`() = runDesktopComposeUiTest(1280, 820) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val book = s.notes.createNotebook("Journal", "#5E2A5A")
        val long = (1..40).map { i -> Block.Paragraph("p$i", "Paragraph $i. The quick brown fox jumps over the lazy dog, twice, and then sits down for tea.") }
        s.notes.create("A long day", long, book.id)
        state.attach(s)
        waitForText("Journal")
        onAllNodesWithText("Journal")[0].performClick()
        waitForIdle()
        onAllNodesWithContentDescription("Read as a book")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("page-count").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Next page").performClick()
        waitUntil(timeoutMillis = 8_000) { onAllNodesWithTag("page-footer", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        val footers = onAllNodesWithTag("page-footer", useUnmergedTree = true).fetchSemanticsNodes().map { it.config.getOrNull(SemanticsProperties.Text)?.joinToString("").orEmpty() }
        assertTrue(footers.any { it.startsWith("1 of ") }, footers.toString())
        val parts = footers.first { it.startsWith("1 of ") }.removePrefix("1 of ").takeWhile { it.isDigit() }.toInt()
        assertTrue(parts >= 3, "40 paragraphs should need several pages: $footers")
        shot("74-book-long-note")
        state.lock()
    }

    @Test fun `the layout adapts to the window width, and the notes list can live in the sidebar`() = runDesktopComposeUiTest(1000, 760) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val book = s.notes.createNotebook("Insignia", "#1F4E9C")
        s.notes.create("Launch plan", listOf(Block.Paragraph("a", "Checklist.")), book.id)
        s.notes.create("Client call", listOf(Block.Paragraph("a", "Logo darker.")), book.id)
        state.attach(s)
        waitForIdle()
        // Medium width: the sidebar folds to icons by itself.
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("sidebar-folded").fetchSemanticsNodes().isNotEmpty() }
        shot("80-medium-folded")
        // In the sidebar: the notebook drops down to show its notes, and there's no list column.
        state.setUi { it.copy(notesList = "sidebar", sidebar = "open") }
        waitForIdle()
        onAllNodesWithText("Insignia")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("side-note").fetchSemanticsNodes().size == 2 }
        onAllNodesWithTag("side-note")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(onAllNodesWithTag("search").fetchSemanticsNodes().isEmpty(), "no separate notes list")
        shot("81-list-in-sidebar")
        // Ctrl+\ folds, then hides the sidebar; the breadcrumb then switches notes.
        state.setUi { it.copy(sidebar = "hidden") }
        waitForIdle()
        onNodeWithTag("breadcrumb").performClick()
        waitForText("Move this note to")
        val other = s.notes.active().first { it.id != state.session!!.notes.active().first().id }.title
        onAllNodesWithText(other)[0].performClick()
        waitForIdle()
        state.setUi { it.copy(sidebar = "open", notesList = "column") }
        state.lock()
    }

    /** A made-up note with a heading, a list, a checklist, a table and a picture, for sharing. */
    private fun shareNote(s: app.write.core.Library.Session): Note {
        val img = java.awt.image.BufferedImage(640, 360, java.awt.image.BufferedImage.TYPE_INT_RGB)
        img.createGraphics().apply {
            paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(0x2E, 0x4A, 0x31), 640f, 360f, java.awt.Color(0xC9, 0xA2, 0x4B)); fillRect(0, 0, 640, 360)
            color = java.awt.Color(255, 255, 255, 200); fillOval(420, 60, 120, 120); dispose()
        }
        val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
        val blob = s.notes.putBlob(png)
        return s.notes.create("Weekend in the hills", listOf(
            Block.Paragraph("a", "Leaving Friday after work; back Sunday evening."),
            Block.Paragraph("b", "Packing", ParaStyle.H2),
            Block.Check("c", "Boots and spare socks", done = true),
            Block.Check("d", "Map of the ridge path"),
            Block.Check("e", "Flask and snacks"),
            Block.Paragraph("f", "Costs", ParaStyle.H2),
            Block.Table("g", listOf(listOf("What", "Who", "Cost"), listOf("Cabin", "Sam", "£120"), listOf("Fuel", "Alex", "£35"))),
            Block.Image("h", blob, 640, 360, caption = "The view from the top, last time"),
            Block.Paragraph("i", "Leave the key with the neighbours.", ParaStyle.QUOTE),
        ))
    }

    @Test fun `share a note from its menu, as a picture, a PDF or text`() = runDesktopComposeUiTest(400, 860) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val n = shareNote(s)
        state.attach(s)
        waitForText("Weekend in the hills")
        onAllNodesWithText("Weekend in the hills")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithContentDescription("More")[0].performClick()
        onNodeWithText("Share…").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("share-sheet").fetchSemanticsNodes().isNotEmpty() }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithContentDescription("Preview").fetchSemanticsNodes().isNotEmpty() }
        shot("22a-phone-share-note")
        onNodeWithText("Text").performClick()
        waitForText("☐ Map of the ridge path")
        waitForText("What | Who | Cost")
        shot("22b-phone-share-note-text")
        // A long note as a PDF: A4 pages, split between lines, never through one.
        val long = n.copy(blocks = n.blocks + (1..60).map { Block.Paragraph("x$it", "Line $it of a long note that goes on for a while.") })
        val measurer = androidx.compose.ui.text.TextMeasurer(androidx.compose.ui.text.font.createFontFamilyResolver(), androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr)
        val whole = renderPage(measurer, noteLines(n) { b -> s.notes.getBlob(b)?.let { org.jetbrains.skia.Image.makeFromEncoded(it).toComposeImageBitmap() } }, PaperStyles.of("ivory"), NoteFonts.family("figtree"))
        Files.write(Paths.get(System.getProperty("user.dir"), "build", "shots", "22c-share-note-page.png"),
            Image.makeFromBitmap(whole.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        // On ruled paper, the text sits on the rules: as a picture, and on each A4 page of a PDF.
        val ruled = renderPage(measurer, noteLines(n) { b -> s.notes.getBlob(b)?.let { org.jetbrains.skia.Image.makeFromEncoded(it).toComposeImageBitmap() } }, PaperStyles.of("lined"), NoteFonts.family("figtree"))
        Files.write(Paths.get(System.getProperty("user.dir"), "build", "shots", "22d-share-note-ruled.png"), Image.makeFromBitmap(ruled.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        val ruledPages = renderPages(measurer, noteLines(long) { null }, PaperStyles.of("lined"), NoteFonts.family("figtree"), 1240, 1754)
        assertTrue(ruledPages.size >= 2)
        Files.write(Paths.get(System.getProperty("user.dir"), "build", "shots", "22e-share-pdf-ruled-p2.png"), Image.makeFromBitmap(ruledPages[1].asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        val lines = noteLines(long) { null }
        val pages = renderPages(measurer, lines, PaperStyles.of("ivory"), NoteFonts.family("figtree"), 1240, 1754)
        assertTrue(pages.size >= 2, "a long note spans pages")
        assertTrue(pages.all { it.width == 1240 && it.height == 1754 })
        assertTrue(lines.any { it.kind == PageLine.Kind.SUB && it.text.startsWith("[Picture") }, "a picture that can't be read is named, not dropped")
        state.lock()
    }

    @Test fun `share a note from a right-click in the list, on Paper`() = runDesktopComposeUiTest(1280, 820) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        state.setTheme(ThemeName.PAPER)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        shareNote(s)
        state.attach(s)
        waitForText("Weekend in the hills")
        onAllNodesWithTag("note-menu-area")[0].performMouseInput { rightClick(center) }
        waitForText("Move to notebook")
        onNodeWithTag("note-menu-share").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("share-sheet").fetchSemanticsNodes().isNotEmpty() }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithContentDescription("Preview").fetchSemanticsNodes().isNotEmpty() }
        shot("82-share-note-right-click")
        onNodeWithText("PDF").performClick()
        onNodeWithContentDescription("Close").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("share-sheet").fetchSemanticsNodes().isEmpty() }
        state.lock()
    }

    @Test fun `with the list in the sidebar, notebooks open and close like drop-downs, and folded icons drop down their notes`() = runDesktopComposeUiTest(1000, 760) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        state.setUi { it.copy(notesList = "auto") }
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val home = s.notes.createNotebook("Home", "#2E4A31")
        val work = s.notes.createNotebook("Work", "#1F4E9C")
        s.notes.create("Boiler service", listOf(Block.Paragraph("a", "Call on Monday.")), home.id)
        s.notes.create("Garden plan", listOf(Block.Paragraph("a", "Tulips by the fence.")), home.id)
        s.notes.create("Quarterly figures", listOf(Block.Paragraph("a", "Draft by Friday.")), work.id)
        state.attach(s)
        waitForText("Home")
        fun shown(t: String) = onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
        // Click Home: its notes drop down beneath it. Click Work: both open. Click Home again: it closes.
        onAllNodesWithTag("side-book")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { shown("Garden plan") }
        onAllNodesWithTag("side-book")[1].performClick()
        waitUntil(timeoutMillis = 5_000) { shown("Quarterly figures") && shown("Garden plan") }
        shot("86-sidebar-books-open")
        onAllNodesWithTag("side-book")[0].performClick()   // selects Home (already open)
        onAllNodesWithTag("side-book")[0].performClick()   // and closes it
        // (Selecting Home opens one of its notes in the editor, so count the notes listed in the sidebar.)
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("side-note").fetchSemanticsNodes().size == 1 }
        // Folded to icons: a notebook's cover drops down its notes; pick one to open it.
        state.setUi { it.copy(sidebar = "icons") }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("sidebar-folded").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithTag("folded-book")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { shown("Boiler service") && shown("New note here") }
        shot("87-folded-book-dropdown")
        onAllNodesWithText("Boiler service")[0].performClick()
        waitForText("Call on Monday")
        state.setUi { it.copy(sidebar = "open", notesList = "column") }
        state.lock()
    }

    @Test fun `dragging the notes list narrow folds it into the sidebar under its notebooks, and it comes back`() = runDesktopComposeUiTest(1280, 820) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val home = s.notes.createNotebook("Home", "#2E4A31")
        s.notes.create("Boiler service", listOf(Block.Paragraph("a", "Call on Monday.")), home.id)
        s.notes.create("Garden plan", listOf(Block.Paragraph("a", "Tulips by the fence.")), home.id)
        state.attach(s)
        waitForText("Garden plan")
        onNodeWithTag("divider-list").assertExists()
        // A slow drag a long way left: the list stops at its least width, resists, then folds into the sidebar.
        onNodeWithTag("divider-list").performTouchInput {
            down(center); repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(-25f, 0f)) }; up()
        }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("divider-list").fetchSemanticsNodes().isEmpty() }
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("side-book").fetchSemanticsNodes().isNotEmpty() && onAllNodesWithTag("unfold-list").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithTag("side-book")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("side-note").fetchSemanticsNodes().size == 2 }
        shot("88-list-folded-into-sidebar")
        // Remembered: the width saved is the folded one.
        assertTrue((state.uiPrefs.columns.values.firstOrNull()?.getOrNull(1) ?: 999f) < Columns.LIST_FOLD)
        // And back as its own column.
        onNodeWithTag("unfold-list").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("divider-list").fetchSemanticsNodes().isNotEmpty() }
        state.lock()
    }

    @Test fun `right-click a note to pin, move or delete it, with undo`() = runDesktopComposeUiTest(1280, 800) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val book = s.notes.createNotebook("Home", "#2E4A31")
        val n = s.notes.create("Boiler service", listOf(Block.Paragraph("a", "Call on Monday.")))
        state.attach(s)
        waitForText("Boiler service")
        fun menu() { onAllNodesWithTag("note-menu-area")[0].performMouseInput { rightClick(center) }; waitForText("Move to notebook") }
        menu(); onNodeWithText("Pin").performClick()
        waitUntil(timeoutMillis = 5_000) { s.notes.get(n.id)!!.pinned }
        menu(); onNodeWithText("Move to notebook…").performClick(); onAllNodesWithText("Home").fetchSemanticsNodes()
        onAllNodesWithText("Home").onLast().performClick()
        waitUntil(timeoutMillis = 5_000) { s.notes.get(n.id)!!.notebookId == book.id }
        menu(); onNodeWithText("Delete").performClick()
        waitUntil(timeoutMillis = 5_000) { s.notes.get(n.id)!!.isTrashed }
        onNodeWithText("Undo").performClick()
        waitUntil(timeoutMillis = 5_000) { !s.notes.get(n.id)!!.isTrashed }
        state.lock()
    }

    @Test fun `a reminder made in the sheet stays out of the notes, and tapping it opens the sheet`() = runDesktopComposeUiTest(1280, 900) {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val work = s.notes.createNotebook("Work", "#1F4E9C")
        s.notes.create("Meeting notes", listOf(Block.Paragraph("a", "Agenda")), work.id)
        state.attach(s)
        waitForText("Meeting notes")
        onNodeWithTag("tab-reminders").performClick()
        onNodeWithTag("todo-handle").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("reminder-sheet").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("reminder-title").performTextInput("Renew passport")
        onNodeWithTag("reminder-notebook").performClick(); onAllNodesWithText("Work").onLast().performClick()
        waitForIdle()
        onNodeWithText("Personal").performClick()
        waitForIdle()
        onNodeWithTag("reminder-date").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("month-grid", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Next month").performClick()
        onAllNodesWithText("15")[0].performClick()
        shot("90-reminder-sheet")
        onNodeWithContentDescription("Save").performClick()
        waitUntil(timeoutMillis = 5_000) { s.notes.active().any { it.title == "Renew passport" } }
        val n = s.notes.active().single { it.title == "Renew passport" }
        assertTrue(n.reminderOnly)
        assertEquals(work.id, n.notebookId)
        assertEquals("personal", n.reminder!!.kind)
        assertTrue(s.notes.pages().none { it.id == n.id }, "a reminder of its own isn't a note")
        // Tapping it opens the sheet again, not a note.
        onNodeWithText("Upcoming").performClick()
        waitForText("Renew passport")
        onAllNodesWithTag("reminder-row")[0].performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Edit reminder").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(onAllNodesWithTag("note-title").fetchSemanticsNodes().isEmpty())
        onNodeWithContentDescription("Close without saving").performClick()
        state.lock()
    }

    private fun ComposeUiTest.seeded(): Pair<AppState, app.write.core.Library.Session> {
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, DesktopPlatform()) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        s.notes.create("Site visit, Kensal Rd", listOf(Block.Paragraph("a", "Bring the laser measure.")))
        state.attach(s)
        waitForText("Site visit, Kensal Rd")
        return state to s
    }

    @Test fun `vault asks for the passphrase again, then saves a login`() = runDesktopComposeUiTest(1180, 760) {
        val (state, s) = seeded()
        onNodeWithTag("seg-Vault").performClick()
        waitForText("Open vault")
        shot("20-vault-gate")
        onNodeWithTag("vault-pass").performTextInput("wrong words here")
        onNodeWithText("Open vault").performClick()
        waitForText("isn't right")
        onNodeWithTag("vault-pass").performTextClearance()
        onNodeWithTag("vault-pass").performTextInput(pass)
        onNodeWithText("Open vault").performClick()
        waitForText("Search the vault")
        s.vault.create(app.write.core.vault.VaultItem(id = "", kind = app.write.core.vault.VaultKind.LOGIN, title = "Bank", username = "j.doe", password = "password1", urls = listOf("https://bank.example"), createdAt = 0, updatedAt = 0))
        s.vault.create(app.write.core.vault.VaultItem(id = "", kind = app.write.core.vault.VaultKind.WIFI, title = "Home Wi-Fi", password = "kettle-lamp-orbit-92", createdAt = 0, updatedAt = 0))
        waitForText("Home Wi-Fi")
        onNodeWithText("Bank").performClick()
        waitForIdle(); shot("21-vault-item")
        onAllNodesWithText("Password health", substring = true)[0].performClick(); waitForIdle(); shot("22-vault-health")
        assertEquals(2, s.vault.active().size)
        state.closeVault()
        waitForText("Open vault")
        state.lock()
    }

    @Test fun `devices screen shows this device and a pairing code`() = runDesktopComposeUiTest(1180, 900) {
        val (state, s) = seeded()
        onNodeWithTag("tab-settings").performClick()
        onNodeWithTag("settings-devices").performClick()
        waitForText(s.devices.me.value.name)
        shot("23-devices")
        state.lock()
    }

    @Test fun `draw opens the ink page and keeps the drawing`() = runDesktopComposeUiTest(1180, 760) {
        val (state, s) = seeded()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Draw").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("ink-canvas").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("ink-canvas").performTouchInput { down(center); moveBy(androidx.compose.ui.geometry.Offset(120f, 40f)); moveBy(androidx.compose.ui.geometry.Offset(80f, -60f)); up() }
        shot("24-ink")
        onNodeWithContentDescription("Done").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("ink-preview").fetchSemanticsNodes().isNotEmpty() }
        shot("25-ink-in-note")
        val d = s.notes.active().single().blocks.filterIsInstance<Block.Drawing>().single()
        assertTrue(d.strokes.isNotEmpty())
        state.lock()
    }

    @Test fun `reminder is set from the editor`() = runDesktopComposeUiTest(1180, 760) {
        val (state, s) = seeded()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Reminder").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("reminder-sheet").fetchSemanticsNodes().isNotEmpty() }
        shot("26-reminder")
        onNodeWithContentDescription("Save").performClick()
        waitUntil(timeoutMillis = 5_000) { s.notes.active().single().reminder != null }
        val r = s.notes.active().single().reminder!!
        assertTrue(r.dueAt > System.currentTimeMillis() - 86_400_000L)
        state.lock()
    }

    @Test fun `a photographed page is found, straightened, read and kept as a note`() = runDesktopComposeUiTest(1180, 900) {
        // A page photographed at an angle on a dark desk, with two lines of text.
        val img = java.awt.image.BufferedImage(1200, 1000, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = java.awt.Color(40, 36, 32); g.fillRect(0, 0, 1200, 1000)
        g.rotate(Math.toRadians(4.0), 600.0, 500.0)
        g.color = java.awt.Color(246, 243, 236); g.fillRect(180, 160, 840, 680)
        g.color = java.awt.Color.BLACK; g.font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.PLAIN, 40)
        g.drawString("Invoice 2041 for site works", 240, 360)
        g.drawString("Total due by Friday", 240, 470)
        g.dispose()
        val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
        val base = DesktopPlatform()
        val platform = object : Platform by base {
            override suspend fun pick(kind: PickKind) = PickedFile("page.png", "image/png", png.size.toLong()) { java.io.ByteArrayInputStream(png) }
        }
        val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
        setContent { App(state, platform) }
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        state.attach(s)
        waitForIdle()
        onAllNodesWithContentDescription("Scan text")[0].performClick()
        waitForText("Choose a picture")
        onNodeWithText("Choose a picture").performClick()
        waitForText("Write found the page", 30_000)
        shot("40-scan-corners")
        onNodeWithText("Use this page").performClick()
        waitUntil(timeoutMillis = 60_000) { onAllNodesWithTag("scan-text").fetchSemanticsNodes().isNotEmpty() }
        shot("41-scan-read")
        val found = onNodeWithTag("scan-text").fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
        assertTrue(found.contains("Invoice") && found.contains("Friday"), found)
        // The review: the page is ticked, kept as text and picture.
        onNodeWithContentDescription("Keep page 1").assertExists()
        onNodeWithText("Text and picture").assertExists()
        onNodeWithText("Add to note").performClick()
        waitUntil(timeoutMillis = 10_000) { s.notes.active().isNotEmpty() }
        val n = s.notes.active().single()
        val pic = n.blocks.filterIsInstance<Block.Image>().single()
        // Straightened to the page: much smaller than the 1200×1000 photo, and portrait-ish like the page (840×680).
        assertTrue(pic.width in 700..1000 && pic.height in 560..820, "${pic.width}x${pic.height}")
        state.lock()
    }

    @Test fun `text in a picture is read on this device`() {
        val img = java.awt.image.BufferedImage(900, 260, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = java.awt.Color.WHITE; g.fillRect(0, 0, 900, 260)
        g.color = java.awt.Color.BLACK
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.PLAIN, 38)
        g.drawString("Buy milk and eggs tomorrow", 40, 80)
        g.drawString("Meeting at 10:30 in room 4", 40, 180)
        g.dispose()
        val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
        val text = kotlinx.coroutines.runBlocking { DesktopPlatform().ocr.recognise(png) }
        val lines = text.lines()
        assertEquals(2, lines.size, text)
        assertTrue(lines[0].contains("milk and eggs"), text)
        assertTrue(lines[1].contains("10:30"), text)
    }

    @Test fun `handwriting in a drawing can be read`() {
        // Strokes traced from letter shapes, the way a pen would leave them.
        val font = java.awt.Font(java.awt.Font.SERIF, java.awt.Font.PLAIN, 90)
        val frc = java.awt.font.FontRenderContext(null, true, true)
        val shape = font.createGlyphVector(frc, "call mum").getOutline(60f, 200f)
        val it = shape.getPathIterator(null, 1.0)
        val strokes = ArrayList<app.write.core.model.Stroke>(); var cur = ArrayList<app.write.core.model.InkPoint>()
        val c = FloatArray(6)
        while (!it.isDone) {
            when (it.currentSegment(c)) {
                java.awt.geom.PathIterator.SEG_MOVETO -> { if (cur.size > 1) strokes += app.write.core.model.Stroke(app.write.core.model.InkTool.PEN, 0xFF000000, 3f, app.write.core.model.StrokeCodec.encode(cur)); cur = arrayListOf(app.write.core.model.InkPoint(c[0], c[1])) }
                java.awt.geom.PathIterator.SEG_LINETO -> cur += app.write.core.model.InkPoint(c[0], c[1])
                java.awt.geom.PathIterator.SEG_CLOSE -> cur.firstOrNull()?.let { p -> cur += p }
            }
            it.next()
        }
        if (cur.size > 1) strokes += app.write.core.model.Stroke(app.write.core.model.InkTool.PEN, 0xFF000000, 3f, app.write.core.model.StrokeCodec.encode(cur))
        val img = assertNotNull(InkRaster.render(strokes, 1000, 600))
        val text = kotlinx.coroutines.runBlocking { DesktopPlatform().ocr.recognise(img) }
        assertTrue(text.lowercase().replace(" ", "").contains("callmum"), text)
    }
}
