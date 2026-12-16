package app.write.core.export

import java.io.ByteArrayOutputStream

/**
 * A minimal PDF writer: one page per picture (JPEG, drawn full page). Enough to share a planner page or a note as a
 * PDF without a PDF library. No author, producer, dates or other metadata are written, so the file says nothing about
 * you or your device.
 */
object Pdf {
    class Page(val jpeg: ByteArray, val width: Int, val height: Int)

    /** Pages [widthPt] points wide (A4 is 595), each as tall as its picture's shape needs. */
    fun ofJpegs(pages: List<Page>, widthPt: Float = 595f): ByteArray {
        require(pages.isNotEmpty()) { "no pages" }
        val out = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        fun w(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        fun obj(n: Int, body: () -> Unit) { while (offsets.size < n) offsets += 0; offsets[n - 1] = out.size(); w("$n 0 obj\n"); body(); w("\nendobj\n") }
        w("%PDF-1.4\n%âãÏÓ\n")
        val n = pages.size
        // 1: catalog, 2: page tree, then for page i: 3+3i page, 4+3i picture, 5+3i drawing.
        obj(1) { w("<< /Type /Catalog /Pages 2 0 R >>") }
        obj(2) { w("<< /Type /Pages /Count $n /Kids [" + (0 until n).joinToString(" ") { "${3 + 3 * it} 0 R" } + "] >>") }
        pages.forEachIndexed { i, p ->
            val hPt = widthPt * p.height / p.width
            val wS = "%.2f".format(java.util.Locale.ROOT, widthPt); val hS = "%.2f".format(java.util.Locale.ROOT, hPt)
            obj(3 + 3 * i) { w("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $wS $hS] /Resources << /XObject << /Im0 ${4 + 3 * i} 0 R >> >> /Contents ${5 + 3 * i} 0 R >>") }
            obj(4 + 3 * i) {
                w("<< /Type /XObject /Subtype /Image /Width ${p.width} /Height ${p.height} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${p.jpeg.size} >>\nstream\n")
                out.write(p.jpeg); w("\nendstream")
            }
            val draw = "q $wS 0 0 $hS 0 0 cm /Im0 Do Q"
            obj(5 + 3 * i) { w("<< /Length ${draw.length} >>\nstream\n$draw\nendstream") }
        }
        val xref = out.size()
        w("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { w("%010d 00000 n \n".format(it)) }
        w("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }
}
