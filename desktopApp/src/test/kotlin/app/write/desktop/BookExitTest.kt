package app.write.desktop

import androidx.compose.ui.test.*
import app.write.core.crypto.Argon2Params
import app.write.core.model.Block
import androidx.compose.ui.graphics.asSkiaBitmap
import app.write.ui.App
import app.write.ui.AppState
import app.write.ui.Fonts
import app.write.ui.ThemeName
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Paths

/** Frames of a book leaving for the list, in Black and Paper, to see that it goes as one solid piece. */
@OptIn(ExperimentalTestApi::class)
class BookExitTest {
    init { Fonts.install { file, weight -> androidx.compose.ui.text.platform.Font("fonts/$file", weight) } }
    private val pass = "amber quill folio"

    private fun ComposeUiTest.frame(name: String) {
        val out = Paths.get(System.getProperty("user.dir"), "build", "shots").also { Files.createDirectories(it) }
        val img = onAllNodes(isRoot())[0].captureToImage()
        Files.write(out.resolve("$name.png"), Image.makeFromBitmap(img.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test fun `a closing book leaves as one solid piece`() {
        for ((theme, w, h) in listOf(Triple(ThemeName.BLACK, 400, 860), Triple(ThemeName.PAPER, 400, 860), Triple(ThemeName.BLACK, 1200, 760))) runDesktopComposeUiTest(w, h) {
            val d = Files.createTempDirectory("bx")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
            state.setTheme(theme)
            setContent { App(state, DesktopPlatform()) }
            val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
            val book = s.notes.createNotebook("Field notes", "#2E4A31")
            s.notes.create("Day one", listOf(Block.Paragraph("a", "Walked the ridge.")), book.id)
            s.notes.create("Groceries", listOf(Block.Paragraph("b", "Bread, eggs.")), null)
            state.attach(s)
            waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("Day one").fetchSemanticsNodes().isNotEmpty() }
            if (w < 600) {
                // On a phone, back from a notebook's note opens its book.
                onNodeWithText("Day one").performClick()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("note-title").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithContentDescription("Back").performClick()
            } else {
                onAllNodesWithText("Field notes")[0].performClick(); waitForIdle()
                val byText = onAllNodesWithText("Read through")
                if (byText.fetchSemanticsNodes().isNotEmpty()) byText[0].performClick() else onAllNodesWithContentDescription("Read through")[0].performClick()
            }
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithContentDescription("Close book").fetchSemanticsNodes().isNotEmpty() }
            mainClock.advanceTimeBy(1500); waitForIdle()
            val tag = "${theme.name.lowercase()}-$w"
            mainClock.autoAdvance = false
            onNodeWithContentDescription("Close book").performClick()
            for ((i, t) in listOf(60, 90, 90, 90).withIndex()) { mainClock.advanceTimeBy(t.toLong()); frame("80-book-exit-$tag-$i") }
            mainClock.advanceTimeBy(1000); mainClock.autoAdvance = true; waitForIdle()
            frame("80-book-exit-$tag-done")
            state.lock()
        }
    }
}
