package app.write.desktop

import androidx.compose.ui.test.*
import app.write.core.crypto.Argon2Params
import app.write.core.model.Block
import app.write.core.model.Notebook
import app.write.ui.*
import org.junit.jupiter.api.Test
import java.nio.file.Files

/**
 * Ink-pour covers draw their full-size image on a background thread. Many finishing while the screen draws (as on a
 * slow CI machine) must never trip Compose's checks: the pour tells Compose about a new image the normal way, never
 * from the background thread itself.
 */
@OptIn(ExperimentalTestApi::class)
class PourRaceTest {
    init { Fonts.install { file, weight -> androidx.compose.ui.text.platform.Font("fonts/$file", weight) } }

    @Test fun `many pours finishing in the background while the list draws`() {
        for (round in 0 until 3) runDesktopComposeUiTest(1280, 820) {
            val state = AppState(Files.createTempDirectory("race"), argon2 = Argon2Params.FLOOR, networkSync = false)
            setContent { App(state, DesktopPlatform()) }
            val s = state.library.create("amber quill folio".toCharArray(), Argon2Params.FLOOR)
            val palettes = Pour.palettes.map { it.first }.filter { it != "mix" }
            repeat(40) { i ->
                val b = s.notes.createNotebook(Notebook("", "Pour $round-$i", color = "#556B2F", cover = "abstract", finish = palettes[i % palettes.size], createdAt = 0, seed = 1000 * round + i + 1))
                s.notes.create("Note $i", listOf(Block.Paragraph("a", "Text $i")), b.id)
            }
            state.attach(s)
            waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("Note 1", substring = true).fetchSemanticsNodes().isNotEmpty() }
            val start = Pour.ready.intValue
            val end = System.currentTimeMillis() + 8_000
            while (System.currentTimeMillis() < end && Pour.ready.intValue < start + 30) {
                mainClock.advanceTimeBy(16); onAllNodes(isRoot())[0].captureToImage()
            }
            state.lock()
        }
    }
}
