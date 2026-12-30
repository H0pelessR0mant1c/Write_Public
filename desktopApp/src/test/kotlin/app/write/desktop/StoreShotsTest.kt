package app.write.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import app.write.core.crypto.Argon2Params
import app.write.core.model.Block
import app.write.core.model.Notebook
import app.write.core.model.ParaStyle
import app.write.core.model.Reminder
import app.write.core.vault.VaultItem
import app.write.core.vault.VaultKind
import app.write.ui.App
import app.write.ui.AppState
import app.write.ui.Fonts
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test

/**
 * Screens for the store-style slides (tools/make_slides.py), made from made-up sample notes so they can be remade
 * exactly for every release. Runs only with WRITE_STORE_SHOTS=1.
 */
@OptIn(ExperimentalTestApi::class)
class StoreShotsTest {
    @TempDir lateinit var dir: Path
    private val pass = "amber quill folio"
    init { Fonts.install { file, weight -> androidx.compose.ui.text.platform.Font("fonts/$file", weight) } }

    private fun ComposeUiTest.shot(set: String, name: String) {
        waitForIdle()
        val out = Paths.get(System.getProperty("user.dir"), "build", "store-shots", set).also { Files.createDirectories(it) }
        // The window, with any pop-ups (menus, sheets) laid on top.
        val roots = onAllNodes(isRoot())
        val count = roots.fetchSemanticsNodes().size
        val base = roots[0].captureToImage()
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(base.width, base.height)
        surface.canvas.drawImage(Image.makeFromBitmap(base.asSkiaBitmap()), 0f, 0f)
        for (i in 1 until count) {
            val b = roots[i].fetchSemanticsNode().boundsInRoot
            surface.canvas.drawImage(Image.makeFromBitmap(roots[i].captureToImage().asSkiaBitmap()), b.left, b.top)
        }
        Files.write(out.resolve("$name.png"), surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    /** Sharing a note: the sheet over the note, on the note's own (ruled) paper. */
    private fun ComposeUiTest.shareShot(set: String, title: String) {
        onAllNodesWithText(title)[0].performClick(); waitForIdle()
        onAllNodesWithContentDescription("More")[0].performClick(); waitForIdle()
        onAllNodesWithText("Share…")[0].performClick()
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithContentDescription("Preview").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle(); shot(set, "15-share")
        onAllNodesWithContentDescription("Close").onLast().performClick(); waitForIdle()
    }

    /** Simple mode's slides: the first-run choice, notes, a new note with its reminder choices, and settings. */
    private fun ComposeUiTest.simpleShots(set: String, state: AppState, phone: Boolean) {
        if (phone) {
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("mode-chooser").fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithTag("mode-simple")[0].performClick(); waitForIdle(); shot(set, "20-simple-choose")
            onAllNodesWithTag("mode-continue")[0].performClick()
        } else state.updateSecure { it.copy(mode = "simple") }
        state.updateSecure { it.copy(simpleBackupAsked = true, simplePlanner = !phone) }
        waitForText("Brand refresh")
        if (!phone) { onAllNodesWithText("Lisbon, day two")[0].performClick(); waitForIdle() }
        shot(set, "21-simple-notes")
        onAllNodesWithContentDescription("New note")[0].performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("simple-list").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        onAllNodesWithTag("block")[0].performTextInput("Call the plumber about the boiler")
        // Saved (the list shows it) before the picture is taken.
        waitUntil(timeoutMillis = 10_000) { state.session!!.notes.active().any { it.plainText().contains("plumber") } }
        Thread.sleep(300); waitForIdle()
        onAllNodesWithTag("simple-remind")[0].performClick(); waitForText("Tomorrow morning")
        shot(set, "22-simple-note")
        onAllNodesWithTag("remind-tomorrow")[0].performClick(); waitForIdle()
        if (phone) { onAllNodesWithContentDescription("Back")[0].performClick(); waitForIdle(); onAllNodesWithTag("simple-settings")[0].performClick() }
        else onAllNodesWithTag("tab-settings")[0].performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("simple-settings-page").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle(); shot(set, "23-simple-settings")
    }

    /** Your own pour: a new notebook in the studio, an abstract cover poured from four picked colours. */
    private fun ComposeUiTest.mixShot(set: String, phone: Boolean) {
        if (phone) { onAllNodesWithContentDescription("Notebooks")[0].performClick(); waitForIdle() }
        onAllNodesWithText("New notebook")[0].performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("notebook-name").fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(hasSetTextAction() and hasAnyAncestor(hasTestTag("notebook-name")))[0].performTextInput("Sketches")
        onAllNodesWithText("Abstract")[0].performClick(); waitForIdle()
        onNodeWithTag("pour-mix").performScrollTo().performClick(); waitForIdle()
        for ((i, name) in listOf("Navy", "Teal", "Coral", "Champagne").withIndex()) {
            onNodeWithTag("mix-slot-$i").performScrollTo().performClick()
            onNodeWithTag("colour-$name").performScrollTo().performClick()
        }
        onNodeWithTag("mix-slot-2").performScrollTo().performClick()
        // The big cover at the top with the mix under it on a PC; on a phone, the mix with its small cover.
        if (phone) onNodeWithTag("mix-preview").performScrollTo() else onNodeWithTag("studio-preview").performScrollTo()
        Thread.sleep(800); waitForIdle(); shot(set, "16-pour-mix")
        onAllNodesWithContentDescription("Back")[0].performClick(); waitForIdle()
    }

    /**
     * Note history from two devices: a note's earlier versions, some kept here and some on the laptop (as a sync
     * brings them), and one kept just before a sync replaced the note.
     */
    private fun ComposeUiTest.historyShot(set: String, state: AppState, title: String) {
        val s = state.session!!
        // The phone is Midnight Nib, the laptop Amber Quill; each shows the other's versions by name.
        val phone = set == "phone"
        s.devices.rename(if (phone) "Midnight Nib" else "Amber Quill")
        val n = s.notes.active().first { it.title == title }
        val other = "laptop-sample-id"
        s.devices.savePeer(app.write.core.devices.Peer(id = other, name = if (phone) "Amber Quill" else "Midnight Nib", key = "k", pairedAt = 0))
        val now = System.currentTimeMillis(); val hour = 3_600_000L
        val me = s.devices.me.value.id
        fun v(text: String, ago: Long, dev: String, why: String = "") =
            app.write.core.notes.NoteVersion(now - ago, n.copy(blocks = listOf(Block.Paragraph("a", text))), why, dev)
        s.notes.history.merge(n.id, listOf(
            v("Tram 28 up to the castle at eight. Coffee somewhere with tiles.", 26 * hour, other),
            v("Tram 28 up to the castle at eight, before the crowds. Coffee at a tiny place with blue tiles.", 22 * hour, me),
            v("Tram 28 up to the castle at eight, before the crowds. Coffee at a tiny place with blue tiles. Sunset at the miradouro.", 3 * hour, other, "Before a sync replaced it"),
            v("Tram 28, castle, coffee. Fado in Alfama?", 50 * hour, me),
        ), n.updatedAt)
        onAllNodesWithText(title)[0].performClick(); waitForIdle()
        onAllNodesWithContentDescription("More")[0].performClick(); waitForIdle()
        onAllNodesWithText("History")[0].performClick()
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithTag("history-version").fetchSemanticsNodes().size >= 4 }
        waitForIdle(); shot(set, "17-history")
        onAllNodesWithContentDescription("Close").onLast().performClick(); waitForIdle()
    }

    @Test fun `history screens`() {
        if (System.getenv("WRITE_STORE_SHOTS") != "1") return
        runDesktopComposeUiTest(1200, 1920) {
            val state = AppState(Files.createTempDirectory("hist-phone"), argon2 = Argon2Params.FLOOR, networkSync = false)
            setContent { CompositionLocalProvider(LocalDensity provides Density(2.625f)) { App(state, platform()) } }
            val s = sample(state); state.attach(s); waitForText("Brand refresh")
            historyShot("phone", state, "Lisbon, day two"); state.lock()
        }
        runDesktopComposeUiTest(1920, 1080) {
            val state = AppState(Files.createTempDirectory("hist-win"), argon2 = Argon2Params.FLOOR, networkSync = false)
            setContent { CompositionLocalProvider(LocalDensity provides Density(1.25f)) { App(state, platform()) } }
            val s = sample(state); state.attach(s); waitForText("Brand refresh")
            historyShot("windows", state, "Lisbon, day two"); state.lock()
        }
    }

    /** A reminder every Monday and Thursday, in the reminder sheet. */
    private fun ComposeUiTest.daysShot(set: String) {
        onAllNodesWithTag("tab-reminders")[0].performClick(); waitForIdle()
        onNodeWithTag("todo-handle").performClick()
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("reminder-sheet").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("reminder-title").performTextInput("Gym before work")
        onNodeWithTag("reminder-repeat").performScrollTo().performClick(); waitForIdle()
        onNodeWithText("Every week").performClick(); waitForIdle()
        val start = java.time.LocalDate.now().dayOfWeek
        for (c in listOf("MON", "THU")) if (app.write.core.notes.RepeatRule.dayOf(c) != start) onNodeWithTag("day-$c", useUnmergedTree = true).performClick()
        if (start != java.time.DayOfWeek.MONDAY && start != java.time.DayOfWeek.THURSDAY)
            onNodeWithTag("day-${app.write.core.notes.RepeatRule.DAY_CODES[start.value - 1]}", useUnmergedTree = true).performClick()
        waitForText("Every Mon, Thu")
        Thread.sleep(400); waitForIdle(); shot(set, "18-reminder-days")
        onAllNodesWithContentDescription("Close without saving")[0].performClick(); waitForIdle()
    }

    @Test fun `reminder days screens`() {
        if (System.getenv("WRITE_STORE_SHOTS") != "1") return
        runDesktopComposeUiTest(1200, 1920) {
            val state = AppState(Files.createTempDirectory("days-phone"), argon2 = Argon2Params.FLOOR, networkSync = false)
            setContent { CompositionLocalProvider(LocalDensity provides Density(2.625f)) { App(state, platform()) } }
            val s = sample(state); state.attach(s); waitForText("Brand refresh")
            daysShot("phone"); state.lock()
        }
        runDesktopComposeUiTest(1920, 1080) {
            val state = AppState(Files.createTempDirectory("days-win"), argon2 = Argon2Params.FLOOR, networkSync = false)
            setContent { CompositionLocalProvider(LocalDensity provides Density(1.25f)) { App(state, platform()) } }
            val s = sample(state); state.attach(s); waitForText("Brand refresh")
            daysShot("windows"); state.lock()
        }
    }

    @Test fun `pour mix screens`() {
        if (System.getenv("WRITE_STORE_SHOTS") != "1") return
        runDesktopComposeUiTest(1200, 1920) {
            val state = AppState(Files.createTempDirectory("mix-phone"), argon2 = Argon2Params.FLOOR, networkSync = false)
            setContent { CompositionLocalProvider(LocalDensity provides Density(2.625f)) { App(state, platform()) } }
            val s = sample(state); state.attach(s); waitForText("Brand refresh")
            mixShot("phone", phone = true); state.lock()
        }
        runDesktopComposeUiTest(1920, 1080) {
            val state = AppState(Files.createTempDirectory("mix-win"), argon2 = Argon2Params.FLOOR, networkSync = false)
            setContent { CompositionLocalProvider(LocalDensity provides Density(1.25f)) { App(state, platform()) } }
            val s = sample(state); state.attach(s); waitForText("Brand refresh")
            mixShot("windows", phone = false); state.lock()
        }
    }

    @Test fun `simple mode screens`() {
        if (System.getenv("WRITE_STORE_SHOTS") != "1") return
        runDesktopComposeUiTest(1200, 1920) {
            val d = Files.createTempDirectory("simple-phone")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false, askMode = true, askModeOnWindows = true)
            setContent { CompositionLocalProvider(LocalDensity provides Density(2.625f)) { App(state, platform()) } }
            val s = sample(state); state.attach(s)
            simpleShots("phone", state, phone = true)
            state.lock()
        }
        runDesktopComposeUiTest(1920, 1080) {
            val d = Files.createTempDirectory("simple-win")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
            setContent { CompositionLocalProvider(LocalDensity provides Density(1.25f)) { App(state, platform()) } }
            val s = sample(state); state.attach(s)
            simpleShots("windows", state, phone = false)
            state.lock()
        }
    }

    private fun ComposeUiTest.waitForText(t: String) = waitUntil(timeoutMillis = 15_000) { onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /** A made-up invitation photographed on a desk: a page with an event, a date and a QR code. */
    private fun invite(): ByteArray {
        val img = java.awt.image.BufferedImage(1400, 1800, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = java.awt.Color(52, 40, 30); g.fillRect(0, 0, 1400, 1800)
        g.rotate(Math.toRadians(-3.0), 700.0, 900.0)
        g.color = java.awt.Color(247, 243, 234); g.fillRect(200, 220, 1000, 1360)
        g.color = java.awt.Color(30, 30, 34)
        g.font = java.awt.Font(java.awt.Font.SERIF, java.awt.Font.BOLD, 76); g.drawString("Garden Party", 300, 420)
        g.font = java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.PLAIN, 44)
        g.drawString("14 January 2027 · Riverside Hall", 300, 540)
        g.drawString("Doors open 7:30 PM", 300, 610)
        g.drawString("Show this code at the door", 300, 720)
        val qr = com.google.zxing.qrcode.QRCodeWriter().encode("https://example.org/invite/garden-party", com.google.zxing.BarcodeFormat.QR_CODE, 360, 360)
        g.color = java.awt.Color.BLACK
        for (y in 0 until 360) for (x in 0 until 360) if (qr[x, y]) g.fillRect(300 + x, 800 + y, 1, 1)
        g.dispose()
        return java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
    }

    private fun platform(): app.write.ui.Platform {
        val base = DesktopPlatform()
        val png = invite()
        return object : app.write.ui.Platform by base {
            override suspend fun pick(kind: app.write.ui.PickKind) = app.write.ui.PickedFile("invite.png", "image/png", png.size.toLong()) { java.io.ByteArrayInputStream(png) }
        }
    }

    private fun ComposeUiTest.scanShot(set: String) {
        val tab = onAllNodesWithTag("tab-notes").fetchSemanticsNodes()
        if (tab.isNotEmpty()) onAllNodesWithTag("tab-notes")[0].performClick() else onAllNodesWithText("Notes")[0].performClick()
        waitForIdle()
        onAllNodesWithContentDescription("Scan text")[0].performClick()
        waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("Choose a picture").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText("Choose a picture")[0].performClick()
        waitUntil(timeoutMillis = 60_000) { onAllNodesWithText("Use this page").fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText("Use this page")[0].performClick()
        waitUntil(timeoutMillis = 120_000) { onAllNodesWithTag("scan-text").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle(); shot(set, "08-scan")
        onAllNodesWithContentDescription("Back")[0].performClick(); waitForIdle()
    }

    private fun sample(state: AppState): app.write.core.Library.Session {
        val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
        val n = s.notes
        val work = n.createNotebook(Notebook("", "Studio work", color = "#1F4E9C", cover = "abstract", finish = "sapphire", createdAt = 0, seed = 7, sheet = "lined"))
        val travel = n.createNotebook(Notebook("", "Travel journal", color = "#7A1F2B", cover = "leather", finish = "saffiano", stitch = "gold", createdAt = 0, sheet = "ivory"))
        val home = n.createNotebook(Notebook("", "Home", color = "#2E4A31", cover = "cloth", finish = "linen", createdAt = 0, sheet = "dot"))
        n.create("Brand refresh: kickoff", listOf(Block.Paragraph("a", "Goals", ParaStyle.H2), Block.Check("b", "Moodboard by Friday", true),
            Block.Check("c", "Two logo directions"), Block.Check("d", "Type pairing: serif headings, clean body"),
            Block.Paragraph("e", "Keep it calm and readable. Fewer colours, more space.")), work.id)
        n.create("Lisbon, day two", listOf(Block.Paragraph("a", "Tram 28 up to the castle at eight, before the crowds. Coffee at a tiny place with blue tiles."),
            Block.Paragraph("b", "Evening: fado in Alfama. Write down the singer's name.")), travel.id)
        n.create("Lisbon, day three", listOf(Block.Paragraph("a", "Train to Sintra. Pena Palace in the fog, then the long walk down through the forest."),
            Block.Check("b", "Postcards for the family"), Block.Check("c", "Pastéis de nata, again", true)), travel.id)
        n.create("Pasta for four", listOf(Block.Check("a", "Rigatoni"), Block.Check("b", "San Marzano tomatoes"), Block.Check("c", "Basil", true), Block.Check("d", "Parmesan")), home.id)
        n.create("Boiler service", listOf(Block.Paragraph("a", "Book the annual service.")), home.id).let { x -> n.update(x.copy(reminder = Reminder(System.currentTimeMillis() + 86_400_000))) }
        n.create("Reading list", listOf(Block.Paragraph("a", "The Name of the Rose · Middlemarch · A Pattern Language")))
        s.vault.create(VaultItem(id = "", kind = VaultKind.LOGIN, title = "Example Mail", username = "sam@example.org", password = "correct-horse-battery-staple", urls = listOf("mail.example.org"), createdAt = 0, updatedAt = 0))
        s.vault.create(VaultItem(id = "", kind = VaultKind.LOGIN, title = "Hugging Face", username = "sam@example.org", password = "made-up-sample-passphrase-42", urls = listOf("huggingface.co"), createdAt = 0, updatedAt = 0))
        s.vault.create(VaultItem(id = "", kind = VaultKind.LOGIN, title = "GitHub", username = "sam-example", password = "another-made-up-passphrase", urls = listOf("github.com"), createdAt = 0, updatedAt = 0))
        s.vault.create(VaultItem(id = "", kind = VaultKind.WIFI, title = "Home Wi-Fi", ssid = "Lantern", password = "a-long-made-up-passphrase", createdAt = 0, updatedAt = 0))
        s.vault.create(VaultItem(id = "", kind = VaultKind.CARD, title = "Travel card", cardholder = "Sam Example", cardNumber = "4111111111111111", expiry = "08/29", createdAt = 0, updatedAt = 0))
        // The planner: made-up to-dos, an event, trackers, and a few earlier days for the month view.
        val pl = app.write.core.notes.Planner(n)
        val pb = pl.ensureBook("").id
        val today = java.time.LocalDate.now()
        pl.addTodo(pb, today, "Send the deck to Priya").let { x -> pl.toggle(x.id, x.blocks.last().id) }
        pl.addTodo(pb, today, "Book the dentist")
        pl.addTodo(pb, today, "Pick up the dry cleaning")
        pl.addNote(pb, today, "Slept well; the new pillow helps.")
        mapOf("mood" to "4", "water" to "1250", "sleep" to "7.25", "steps" to "6840", "reading" to "34", "meds" to "0",
            "gratitude" to "Coffee with Sam, and the rain stopping in time for the walk.").forEach { (k, v) -> pl.setValue(pb, today, k, v) }
        pl.addMoney(pb, today, "spend", "Groceries", 1420); pl.addMoney(pb, today, "spend", "Coffee", 320)
        val soon = java.time.ZonedDateTime.now().plusHours(2).withMinute(0).withSecond(0).withNano(0)
        n.create("Lunch with Ana").let { x -> n.update(x.copy(reminderOnly = true, reminder = Reminder.of(soon.toInstant().toEpochMilli(), listOf(0), kind = "event").copy(icon = "call"))) }
        for (i in 1..12) {
            val d = today.minusDays(i.toLong())
            pl.setValue(pb, d, "mood", listOf("3", "4", "5", "4", "2", "4", "3", "5", "4", "4", "3", "5")[i - 1])
            pl.addTodo(pb, d, "Tidy the inbox").let { x -> if (i % 3 != 0) pl.toggle(x.id, x.blocks.last().id) }
        }
        // A budget, doses with times and a top-three star, for the trackers slide.
        pl.saveSetup(pb, pl.setup(pb).let { st -> st.copy(trackers = st.trackers.map { t -> when (t.id) {
            "spend" -> t.copy(limit = 300.0, unit = "month"); "meds" -> t.copy(options = listOf("Vitamin D", "Iron"), times = listOf("08:00", "20:00")); else -> t } }) })
        pl.page(pb, today)?.let { pg -> pg.blocks.filterIsInstance<Block.Check>().getOrNull(1)?.let { pl.toggleTop(pb, today, it.id) } }
        // The work side (made-up): its own planner, trackers and an event.
        val wb = pl.ensureBook("work").id
        pl.addTodo(pb.let { wb }, today, "Review the Q1 budget"); pl.addTodo(wb, today, "Reply to the agency")
        pl.setValue(wb, today, "focus", "3.5"); pl.setValue(wb, today, "meetings", "2"); pl.setValue(wb, today, "wins", "Client signed off the first draft.")
        n.create("Design review").let { x -> n.update(x.copy(reminderOnly = true, side = "work", reminder = Reminder.of(soon.plusHours(2).toInstant().toEpochMilli(), listOf(10), kind = "work"))) }
        return s
    }

    /** The planner's slides: adding in one line, the trackers, the month, and the work side. */
    private fun ComposeUiTest.planShots(set: String, state: AppState) {
        onAllNodesWithTag("plan-add-handle")[0].performClick(); waitForIdle()
        onAllNodesWithTag("plan-add")[0].performTextInput("lunch with Ana 1pm"); waitForText("also a reminder"); shot(set, "11-planner-add")
        onAllNodesWithTag("plan-add")[0].performTextClearance(); waitForIdle()
        onAllNodesWithTag("tracker-spend")[0].performScrollTo(); waitForIdle(); shot(set, "12-planner-trackers")
        onAllNodesWithTag("seg-Month")[0].performClick(); waitForIdle(); shot(set, "13-planner-month")
        onAllNodesWithTag("seg-Day")[0].performClick(); waitForIdle()
        state.updateSecure { it.copy(split = true, side = "work") }
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Review the Q1 budget").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle(); shot(set, "14-planner-work")
        state.updateSecure { it.copy(split = false, side = "personal") }; waitForIdle()
    }

    @Test fun `phone screens`() {
        if (System.getenv("WRITE_STORE_SHOTS") != "1") return
        // A wide phone (10:16), like the wide foldables; the slides' phone frame has that shape.
        runDesktopComposeUiTest(1200, 1920) {
            val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
            setContent { CompositionLocalProvider(LocalDensity provides Density(2.625f)) { App(state, platform()) } }
            waitForIdle(); shot("phone", "01-lock-first-run")
            val s = sample(state); state.attach(s)
            waitForText("Brand refresh"); shot("phone", "02-notes")
            shareShot("phone", "Pasta for four"); onAllNodesWithContentDescription("Back")[0].performClick(); waitForIdle()
            // (Back from a note in a notebook opens it as a book on a phone; close it to get back to the list.)
            if (onAllNodesWithContentDescription("Close book").fetchSemanticsNodes().isNotEmpty()) { onAllNodesWithContentDescription("Close book")[0].performClick(); waitForIdle() }
            onAllNodesWithText("Lisbon, day two")[0].performClick(); waitForIdle(); shot("phone", "03-note")
            // Back from a note in a notebook opens the notebook as a book at that page.
            onAllNodesWithContentDescription("Back")[0].performClick(); waitForIdle(); Thread.sleep(600); waitForIdle(); shot("phone", "04-book")
            onAllNodesWithContentDescription("Close book")[0].performClick(); waitForIdle()
            waitForText("Vault")
            onAllNodesWithTag("tab-planner")[0].performClick(); waitForText("Book the dentist"); shot("phone", "10-planner")
            planShots("phone", state)
            state.openVault(); onAllNodesWithText("Vault")[0].performClick(); waitForIdle(); shot("phone", "05-vault")
            onAllNodesWithText("Settings")[0].performClick(); waitForIdle()
            onAllNodesWithTag("settings-appearance")[0].performClick(); waitForIdle(); shot("phone", "06-appearance")
            onAllNodesWithContentDescription("Back")[0].performClick(); waitForIdle()
            onAllNodesWithTag("settings-devices")[0].performClick(); waitForIdle(); shot("phone", "09-devices")
            onAllNodesWithContentDescription("Back")[0].performClick(); waitForIdle()
            scanShot("phone")
            state.lock(); waitForIdle(); shot("phone", "07-locked")
        }
    }

    @Test fun `windows screens`() {
        if (System.getenv("WRITE_STORE_SHOTS") != "1") return
        runDesktopComposeUiTest(1920, 1080) {
            val state = AppState(dir, argon2 = Argon2Params.FLOOR, networkSync = false)
            setContent { CompositionLocalProvider(LocalDensity provides Density(1.25f)) { App(state, platform()) } }
            val s = sample(state); state.attach(s)
            waitForText("Brand refresh")
            onAllNodesWithText("Brand refresh: kickoff")[0].performClick(); waitForIdle(); shot("windows", "02-notes")
            shareShot("windows", "Brand refresh: kickoff")
            onAllNodesWithText("Travel journal")[0].performClick(); waitForIdle()
            onAllNodesWithContentDescription("Read as a book")[0].performClick(); waitForIdle()
            onAllNodesWithContentDescription("Next page")[0].performClick(); waitForIdle(); Thread.sleep(800); waitForIdle(); shot("windows", "04-book")
            onAllNodesWithContentDescription("Close book")[0].performClick(); waitForIdle()
            onAllNodesWithTag("tab-planner")[0].performClick(); waitForText("Book the dentist"); shot("windows", "10-planner")
            planShots("windows", state)
            state.openVault(); onAllNodesWithText("Vault")[0].performClick(); waitForIdle()
            onAllNodesWithText("Example Mail")[0].performClick(); waitForIdle(); shot("windows", "05-vault")
            onAllNodesWithText("Settings")[0].performClick(); waitForIdle(); shot("windows", "06-appearance")
            onAllNodesWithTag("settings-devices")[0].performClick(); waitForIdle(); shot("windows", "09-devices")
            scanShot("windows")
            state.lock(); waitForIdle(); shot("windows", "07-locked")
        }
    }
}
