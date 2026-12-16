package app.write.desktop

import app.write.core.model.Block
import app.write.core.model.SpanStyle
import app.write.ui.Argb
import app.write.ui.PictureAdvice
import app.write.ui.paragraphs
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanReviewTest {
    @Test fun `transcript lines become one paragraph each with the speaker's colour on the name`() {
        val blocks = paragraphs("Ava: Tea?\nBo: No thanks.\nAva: Fine.\n\nA closing remark.", mapOf("Ava" to 0xFFD7D5D8, "Bo" to 0xFF56ACF9))
        val ps = blocks.filterIsInstance<Block.Paragraph>()
        assertEquals(listOf("Ava: Tea?", "Bo: No thanks.", "Ava: Fine.", "A closing remark."), ps.map { it.text })
        val bo = ps[1].spans.single()
        assertEquals(0 to 2, bo.start to bo.end)
        assertEquals(SpanStyle.BOLD, bo.style)
        assertEquals(0xFF56ACF9, bo.color)
        assertTrue(ps[3].spans.isEmpty())
    }

    @Test fun `plain text without speakers stays as paragraphs`() {
        val ps = paragraphs("Line one\nline two\n\nNext: part", emptyMap()).filterIsInstance<Block.Paragraph>()
        assertEquals(listOf("Line one\nline two", "Next: part"), ps.map { it.text })
    }

    @Test fun `a QR code on an invite is found and cropped`() {
        val m = QRCodeWriter().encode("https://example.org/ticket/123", BarcodeFormat.QR_CODE, 300, 300)
        val w = 1200; val h = 900
        val px = IntArray(w * h) { 0xFFF5F2EA.toInt() }
        for (y in 0 until 300) for (x in 0 until 300) if (m[x, y]) px[(500 + y) * w + 800 + x] = 0xFF000000.toInt()
        val a = assertNotNull(PictureAdvice.of(emptyList(), Argb(w, h, px)))
        assertEquals(PictureAdvice.Kind.CODE, a.kind)
        assertEquals("https://example.org/ticket/123", a.code)
        val q = assertNotNull(a.crop)
        // The whole code (its modules sit about 815..1085 in this 300 px drawing, inside the quiet zone).
        assertTrue(q.tlx < 815f / w && q.brx > 1085f / w && q.tly < 515f / h && q.bry > 785f / h, q.toString())
    }

    @Test fun `a page that is nearly all text gets no picture prompt`() {
        val w = 600; val h = 800
        val px = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val lines = (0 until 20).map { i -> app.write.core.scan.TextLine(0.05f, 0.04f + i * 0.047f, 0.95f, 0.08f + i * 0.047f, "line $i") }
        assertNull(PictureAdvice.of(lines, Argb(w, h, px)))
    }
}
