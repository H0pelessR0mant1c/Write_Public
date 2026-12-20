package app.write.desktop

import app.write.core.model.Notebook
import app.write.ui.Pour
import java.awt.BasicStroke
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Every pour, in every palette, marks its notes with its own most involved part: the slice lies inside the cover and
 * is busier than the pour as a whole. Writes build/shots/pour-slices.png: each palette with the chosen window outlined
 * and the bar it makes.
 */
class PourSliceTest {
    @Test fun `each palette's slice is its busiest part`() {
        val keys = Pour.palettes.map { it.first }
        val cw = 120; val ch = 170
        val sheet = BufferedImage(keys.size * (cw + 40) + 20, ch * 2 + 60, BufferedImage.TYPE_INT_RGB)
        val g = sheet.createGraphics(); g.color = java.awt.Color(24, 24, 26); g.fillRect(0, 0, sheet.width, sheet.height)
        for ((i, key) in keys.withIndex()) for (row in 0..1) {
            val b = Notebook("b$i$row", key, color = "#2E4A31", cover = "abstract", finish = key, createdAt = 0, seed = 7 + row * 101)
            val pal = Pour.colours(key, androidx.compose.ui.graphics.Color(0xFF2E4A31))
            val px = Pour.render(Pour.seedOf(b), pal, cw, ch)
            val sl = Pour.slice(b)
            assertTrue(sl.x >= 0 && sl.y >= 0 && sl.x + sl.w <= 1.0001f && sl.y + sl.h <= 1.0001f, key)
            // Busier inside the slice than across the whole pour.
            fun busy(x0: Int, y0: Int, x1: Int, y1: Int): Double {
                var e = 0.0; var n = 0
                for (y in y0 until y1 - 1) for (x in x0 until x1 - 1) {
                    val a = px[y * cw + x]; val r = px[y * cw + x + 1]; val d = px[(y + 1) * cw + x]
                    fun diff(p: Int, q: Int) = (0..2).sumOf { s -> kotlin.math.abs(((p shr (s * 8)) and 255) - ((q shr (s * 8)) and 255)) }
                    e += diff(a, r) + diff(a, d); n++
                }
                return e / maxOf(1, n)
            }
            val sx = (sl.x * cw).toInt(); val sy = (sl.y * ch).toInt(); val sw = maxOf(2, (sl.w * cw).toInt()); val sh = (sl.h * ch).toInt()
            assertTrue(busy(sx, sy, sx + sw, sy + sh) >= busy(0, 0, cw, ch), "$key seed ${7 + row * 101}: the slice should be busier than the whole")
            val img = BufferedImage(cw, ch, BufferedImage.TYPE_INT_ARGB); img.setRGB(0, 0, cw, ch, px, 0, cw)
            val ox = 10 + i * (cw + 40); val oy = 10 + row * (ch + 20)
            g.drawImage(img, ox, oy, null)
            g.color = java.awt.Color.WHITE; g.stroke = BasicStroke(2f); g.drawRect(ox + sx, oy + sy, sw, sh)
            // The bar: the slice stretched to a bar's shape.
            g.drawImage(img.getSubimage(sx, sy, minOf(sw, cw - sx), minOf(sh, ch - sy)), ox + cw + 10, oy, 8, ch, null)
        }
        g.dispose()
        val out = java.nio.file.Paths.get(System.getProperty("user.dir"), "build", "shots").also { java.nio.file.Files.createDirectories(it) }
        javax.imageio.ImageIO.write(sheet, "png", out.resolve("pour-slices.png").toFile())
    }
}
