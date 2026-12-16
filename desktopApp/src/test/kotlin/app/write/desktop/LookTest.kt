package app.write.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import app.write.core.model.Notebook
import app.write.ui.Argb
import app.write.ui.ColourOn
import app.write.ui.CoverArt
import app.write.ui.CoverLogos
import app.write.ui.Fonts
import app.write.ui.NamedColours
import app.write.ui.PaperStyles
import app.write.ui.Pour
import app.write.ui.ThemeName
import app.write.ui.UiStyle
import app.write.ui.hexColor
import app.write.ui.palette
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class LookTest {
    init { Fonts.install { file, weight -> androidx.compose.ui.text.platform.Font("fonts/$file", weight) } }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val out = Paths.get(System.getProperty("user.dir"), "build", "shots").also { Files.createDirectories(it) }
        Files.write(out.resolve("$name.png"), Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    @Test fun `pours are the same for a seed and different between seeds`() {
        val pal = Pour.colours("ink", Color.Black)
        val a = Pour.render(42, pal, 40, 56); val b = Pour.render(42, pal, 40, 56); val c = Pour.render(43, pal, 40, 56)
        assertTrue(a.contentEquals(b))
        assertFalse(a.contentEquals(c))
        // Several colours, not a flat fill.
        assertTrue(a.toSet().size > 200)
    }

    @Test fun `every accent stays readable and pills keep their label readable`() {
        for ((_, hex) in NamedColours.all) for (theme in listOf(ThemeName.BLACK, ThemeName.DIM, ThemeName.PAPER)) for (on in ColourOn.entries) {
            val p = palette(theme, UiStyle.FLAT, hex, true, null, on)
            assertTrue(PaperStyles.contrast(p.accent, p.bg) >= 2.99f, "$hex on $theme: accent ${PaperStyles.contrast(p.accent, p.bg)}")
            assertTrue(PaperStyles.contrast(p.onPill, p.pill) >= 4.49f, "$hex on $theme $on: pill label ${PaperStyles.contrast(p.onPill, p.pill)}")
            assertTrue(PaperStyles.contrast(p.accentOnPill, p.pill) >= 4.49f, "$hex on $theme $on: accent on pill")
        }
        // OLED care: no pure white pill on black.
        assertNotEquals(Color.White, palette(ThemeName.BLACK, UiStyle.FLAT, "blue", true, null, ColourOn.TOUCHES, oled = true).pill)
        assertEquals(Color(0xFFD9B77E), hexColor(NamedColours.all.first { it.first == "Sunrise gold" }.second))
    }

    @Test fun `a logo on a flat background can lose it`() {
        val w = 40; val h = 20
        val px = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        for (y in 5 until 15) for (x in 10 until 30) px[y * w + x] = 0xFF1F4E9C.toInt()
        val a = Argb(w, h, px)
        assertTrue(CoverLogos.flatBackground(px, w, h))
        val out = CoverLogos.prepare(a, removeBackground = true)
        assertEquals(0, out.px[0])
        assertEquals(0xFF1F4E9C.toInt(), out.px[10 * w + 20])
    }

    @Test fun `abstract covers and a logo, drawn`() = runDesktopComposeUiTest(980, 420) {
        val logo = androidx.compose.ui.graphics.ImageBitmap(64, 64).also { bmp ->
            val c = androidx.compose.ui.graphics.Canvas(bmp)
            c.drawCircle(androidx.compose.ui.geometry.Offset(32f, 32f), 28f, androidx.compose.ui.graphics.Paint().apply { color = Color(0xFF1F4E9C) })
        }
        CoverLogos.loader = { logo }
        val keys = listOf("ink", "ocean", "sunrise", "burgundy", "emerald", "own")
        setContent {
            Row(Modifier.background(Color(0xFF111111)).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                keys.forEachIndexed { i, k ->
                    Column {
                        CoverArt(Notebook("n$i", k.replaceFirstChar { it.uppercase() }, color = "#7A1F2B", cover = "abstract", finish = k, createdAt = 0, seed = 1000 + i,
                            logo = if (i % 2 == 0) "logo" else "", logoAt = listOf("br", "tc", "c")[i % 3], logoFinish = listOf("print", "gold", "silver")[i % 3]),
                            Modifier.size(140.dp, 200.dp))
                    }
                }
            }
        }
        shot("60-abstract-covers")
        CoverLogos.loader = null; CoverLogos.clear()
    }
}
