package app.write.desktop

import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.*
import app.write.core.crypto.Argon2Params
import app.write.ui.*
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A pour of your own colours: picked in the notebook studio, kept with the notebook, poured dark to light. */
@OptIn(ExperimentalTestApi::class)
class PourMixTest {
    init { Fonts.install { file, weight -> androidx.compose.ui.text.platform.Font("fonts/$file", weight) } }
    private val pass = "amber quill folio"

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val out = Paths.get(System.getProperty("user.dir"), "build", "shots").also { Files.createDirectories(it) }
        val img = onAllNodes(isRoot())[0].captureToImage()
        Files.write(out.resolve("$name.png"), Image.makeFromBitmap(img.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test fun `the mix is read back in pouring order, and a broken one falls back`() {
        val cs = listOf("#F2EAD8", "#1B2A4A", "#C2603F", "#9CAF88").map { hexColor(it)!! }
        val key = Pour.mixKey(cs)
        assertEquals("mix:#F2EAD8,#1B2A4A,#C2603F,#9CAF88", key)
        val pal = Pour.colours(key, hexColor("#8A3329")!!)
        assertEquals(listOf("#1B2A4A", "#C2603F", "#9CAF88", "#F2EAD8"), pal.map { Pour.toHex(it) })
        assertEquals(4, Pour.colours("mix:#zz,#00", hexColor("#8A3329")!!).size, "a damaged mix pours from the notebook's colour")
        assertTrue(Pour.isMix("mix") && Pour.isMix(key) && !Pour.isMix("ocean"))
    }

    @Test fun `make a notebook with your own pour mix`() {
        for ((theme, w, h) in listOf(Triple(ThemeName.BLACK, 1200, 860), Triple(ThemeName.PAPER, 420, 900))) runDesktopComposeUiTest(w, h) {
            val d = Files.createTempDirectory("mix")
            val state = AppState(d, argon2 = Argon2Params.FLOOR, networkSync = false)
            state.setTheme(theme)
            setContent { App(state, DesktopPlatform()) }
            val s = state.library.create(pass.toCharArray(), Argon2Params.FLOOR)
            state.attach(s)
            waitUntil(timeoutMillis = 15_000) { onAllNodesWithText("New notebook").fetchSemanticsNodes().isNotEmpty() || onAllNodesWithContentDescription("Notebooks").fetchSemanticsNodes().isNotEmpty() }
            if (onAllNodesWithText("New notebook").fetchSemanticsNodes().isEmpty()) {
                onAllNodesWithContentDescription("Notebooks")[0].performClick(); waitForIdle()
            }
            onAllNodesWithText("New notebook")[0].performClick()
            waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("notebook-name").fetchSemanticsNodes().isNotEmpty() }
            onAllNodes(hasSetTextAction() and hasAnyAncestor(hasTestTag("notebook-name")))[0].performTextInput("Studio")
            onNodeWithText("Abstract").performClick(); waitForIdle()
            onNodeWithTag("pour-mix").performScrollTo().performClick(); waitForIdle()
            onNodeWithTag("mix-slot-0").performScrollTo().performClick()
            onNodeWithTag("colour-Navy").performScrollTo().performClick()
            onNodeWithTag("mix-slot-1").performScrollTo().performClick()
            onNodeWithTag("colour-Terracotta").performScrollTo().performClick()
            onNodeWithTag("mix-slot-2").performScrollTo().performClick()
            onNodeWithTag("colour-Sage").performScrollTo().performClick()
            onNodeWithTag("mix-slot-3").performScrollTo().performClick()
            onNodeWithTag("colour-Ivory").performScrollTo().performClick()
            onNodeWithTag("pour-mix").performScrollTo()
            shot("81-pour-mix-${theme.name.lowercase()}-$w")
            onNodeWithText("Create").performClick()
            waitUntil(timeoutMillis = 5_000) { s.notes.notebookList().any { it.name == "Studio" } }
            val b = s.notes.notebookList().single { it.name == "Studio" }
            assertEquals("abstract", b.cover)
            assertEquals("mix:#1B2A4A,#C2603F,#9CAF88,#F2EAD8", b.finish)
            assertNotNull(Pour.mixOf(b.finish))
            state.lock()
        }
    }
}
