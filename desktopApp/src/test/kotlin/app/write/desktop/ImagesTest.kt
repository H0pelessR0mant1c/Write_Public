package app.write.desktop

import app.write.ui.ExifOrientation
import app.write.ui.ImageRejected
import app.write.ui.Pictures
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImagesTest {
    private fun encode(w: Int, h: Int, fmt: String, alpha: Boolean = false): ByteArray {
        val img = BufferedImage(w, h, if (alpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.dispose()
        // Photo-like content (noise), which is what a camera produces and what compression is for.
        val rnd = java.util.Random(42)
        for (y in 0 until h) for (x in 0 until w) img.setRGB(x, y, (0xFF shl 24) or rnd.nextInt(0xFFFFFF))
        return ByteArrayOutputStream().also { ImageIO.write(img, fmt, it) }.toByteArray()
    }

    @Test fun `large photos are scaled to 2560 px and re-encoded`() {
        val c = DesktopImages.compress(encode(4000, 3000, "png"))
        assertEquals(2560, c.width); assertEquals(1920, c.height)
        assertEquals("image/jpeg", c.mime)
        assertTrue(c.after < c.before)
        val back = ImageIO.read(ByteArrayInputStream(c.bytes))
        assertEquals(2560, back.width)
    }

    @Test fun `small pictures keep their size, transparency keeps PNG`() {
        val c = DesktopImages.compress(encode(300, 200, "png", alpha = true))
        assertEquals(300, c.width); assertEquals("image/png", c.mime)
    }

    @Test fun `re-encoding drops metadata`() {
        // A JPEG with a comment segment standing in for EXIF data: the output must not carry it.
        val base = encode(500, 400, "jpg")
        val marker = "GPS 51.5310 N 0.2140 W".toByteArray()
        val withMeta = base.copyOfRange(0, 2) + byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, (marker.size + 2).toByte()) + marker + base.copyOfRange(2, base.size)
        val out = DesktopImages.compress(withMeta).bytes
        assertTrue(!String(out, Charsets.ISO_8859_1).contains("GPS 51.5310"))
    }

    @Test fun `non-pictures and oversized files are refused`() {
        assertThrows<ImageRejected> { DesktopImages.compress("not a picture".toByteArray()) }
        assertThrows<ImageRejected> { DesktopImages.compress(ByteArray(0)) }
        assertThrows<ImageRejected> { DesktopImages.compress(ByteArray((Pictures.MAX_FILE + 1).toInt())) }
    }

    @Test fun `a picture claiming huge dimensions is refused before decoding`() {
        // A valid PNG header declaring 50000 x 50000 pixels (2.5 gigapixels) with almost no data.
        val png = encode(10, 10, "png")
        // IHDR width/height live at bytes 16..23
        val bomb = png.copyOf().also { b ->
            val w = 50_000
            for (i in 0..3) { b[16 + i] = (w ushr (24 - 8 * i)).toByte(); b[20 + i] = (w ushr (24 - 8 * i)).toByte() }
        }
        assertThrows<ImageRejected> { DesktopImages.compress(bomb) }
    }

    /** Inserts an EXIF APP1 segment carrying only the orientation tag, as phone cameras write it. */
    private fun withOrientation(jpeg: ByteArray, o: Int, littleEndian: Boolean): ByteArray {
        val tiff = java.nio.ByteBuffer.allocate(26).order(if (littleEndian) java.nio.ByteOrder.LITTLE_ENDIAN else java.nio.ByteOrder.BIG_ENDIAN)
        tiff.put((if (littleEndian) "II" else "MM").toByteArray()).putShort(42).putInt(8)
            .putShort(1).putShort(0x0112).putShort(3).putInt(1).putShort(o.toShort()).putShort(0).putInt(0)
        val payload = "Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1) + tiff.array()
        val len = payload.size + 2
        return jpeg.copyOfRange(0, 2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()) + payload + jpeg.copyOfRange(2, jpeg.size)
    }

    @Test fun `sideways phone photos are turned upright`() {
        val base = encode(400, 200, "jpg")
        for (le in listOf(true, false)) {
            assertEquals(6, ExifOrientation.read(withOrientation(base, 6, le)))
            val c = DesktopImages.compress(withOrientation(base, 6, le))
            assertEquals(200, c.width); assertEquals(400, c.height)
            val c3 = DesktopImages.compress(withOrientation(base, 3, le))
            assertEquals(400, c3.width); assertEquals(200, c3.height)
        }
        assertEquals(1, ExifOrientation.read(base))
    }

    @Test fun `the EXIF reader never crashes on damaged data`() {
        val rnd = java.util.Random(7)
        val good = withOrientation(encode(40, 20, "jpg"), 8, true)
        repeat(3000) {
            val b = good.copyOf(rnd.nextInt(good.size + 1))
            repeat(rnd.nextInt(6)) { if (b.isNotEmpty()) b[rnd.nextInt(b.size)] = rnd.nextInt(256).toByte() }
            val o = ExifOrientation.read(b)
            assertTrue(o in 1..8)
        }
        repeat(2000) { val b = ByteArray(rnd.nextInt(200)).also(rnd::nextBytes); assertTrue(ExifOrientation.read(b) in 1..8) }
    }
}
