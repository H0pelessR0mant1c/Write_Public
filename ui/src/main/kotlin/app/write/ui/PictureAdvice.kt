package app.write.ui

import app.write.core.scan.TextLine
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.GenericMultipleBarcodeReader
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Whether a picture's text alone would lose something, decided on the device from the layout:
 * - a QR code or barcode (an invite's entry code) can't be replaced by text, so its crop is offered;
 * - a picture that is mostly drawing or photograph with a little text (a meme, a comic, game art, a street sign)
 *   gets "Add the picture too?", with a suggested crop around the part that isn't text;
 * - a picture that is nearly all text (an email, a recap card) gets no prompt.
 * The code's content is shown as text too, but a link inside it is never opened by Write.
 */
data class PictureAdvice(val kind: Kind, val crop: Quad?, val code: String? = null) {
    enum class Kind { CODE, PICTURE }

    companion object {
        fun of(lines: List<TextLine>, img: Argb): PictureAdvice? {
            codes(img).firstOrNull()?.let { return it }
            return picture(lines, img)
        }

        /** QR codes and barcodes in the picture, each with a crop around it (a little margin kept so it still scans). */
        fun codes(img: Argb): List<PictureAdvice> {
            val step = max(1, max(img.width, img.height) / 1600)
            val w = img.width / step; val h = img.height / step
            val px = IntArray(w * h) { i -> img.px[(i / w) * step * img.width + (i % w) * step] }
            val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, px)))
            val hints = mapOf(DecodeHintType.TRY_HARDER to true)
            val found = runCatching { GenericMultipleBarcodeReader(MultiFormatReader()).decodeMultiple(bitmap, hints).toList() }.getOrNull()
                ?: runCatching { listOf(MultiFormatReader().decode(bitmap, hints)) }.getOrNull()
                ?: runCatching { listOf(com.google.zxing.qrcode.QRCodeReader().decode(BinaryBitmap(com.google.zxing.common.GlobalHistogramBinarizer(RGBLuminanceSource(w, h, px))), hints)) }.getOrNull()
                ?: return emptyList()
            return found.mapNotNull { r ->
                val pts = r.resultPoints?.filterNotNull()?.takeIf { it.size >= 2 } ?: return@mapNotNull null
                val x0 = pts.minOf { it.x } / w; val x1 = pts.maxOf { it.x } / w; val y0 = pts.minOf { it.y } / h; val y1 = pts.maxOf { it.y } / h
                // The points are the finder patterns' centres, a few modules in from the edges: pad enough to take in the whole code and its quiet zone.
                val pad = max(x1 - x0, y1 - y0) * 0.35f + 0.01f
                val l = (x0 - pad).coerceAtLeast(0f); val t = (y0 - pad).coerceAtLeast(0f); val rr = (x1 + pad).coerceAtMost(1f); val b = (y1 + pad).coerceAtMost(1f)
                PictureAdvice(Kind.CODE, Quad(l, t, rr, t, rr, b, l, b), r.text)
            }
        }

        private const val GRID = 24

        /**
         * A picture with little text and a lot of drawn or photographed detail elsewhere. The suggested crop is the
         * tallest band of the picture without text in it (the photo under a meme's caption), when there is one.
         */
        internal fun picture(lines: List<TextLine>, img: Argb): PictureAdvice? {
            val covered = Array(GRID) { BooleanArray(GRID) }
            for (l in lines) for (gy in (l.y0 * GRID).toInt().coerceIn(0, GRID - 1)..(l.y1 * GRID).toInt().coerceIn(0, GRID - 1))
                for (gx in (l.x0 * GRID).toInt().coerceIn(0, GRID - 1)..(l.x1 * GRID).toInt().coerceIn(0, GRID - 1)) covered[gy][gx] = true
            val cw = img.width / GRID; val ch = img.height / GRID
            if (cw < 2 || ch < 2) return null
            // Detail away from the text: cells with strong light-dark changes, as in a photo or a line drawing, rather
            // than a flat or gently shaded background.
            var text = 0; var rich = 0; var shaded = 0
            for (gy in 0 until GRID) for (gx in 0 until GRID) {
                if (covered[gy][gx]) { text++; continue }
                var lo = 255; var hi = 0
                val sx = max(1, cw / 40); val sy = max(1, ch / 40)
                var y = gy * ch; while (y < (gy + 1) * ch) { var x = gx * cw; while (x < (gx + 1) * cw) {
                    val c = img.px[y * img.width + x]
                    val v = (((c shr 16) and 0xff) * 299 + ((c shr 8) and 0xff) * 587 + (c and 0xff) * 114) / 1000
                    if (v < lo) lo = v; if (v > hi) hi = v; x += sx }; y += sy }
                if (hi - lo > 60) rich++
                if (hi - lo > 25) shaded++
            }
            val all = GRID * GRID
            // Either lots of strong detail beside a moderate amount of text, or little text with most of the rest not
            // flat (a dim photo under a meme's caption, a drawing on white).
            val detailed = text <= all * 0.45f && rich >= all * 0.22f
            val mostlyPicture = text < all * 0.3f && shaded >= all * 0.2f
            if (!detailed && !mostlyPicture) return null
            // The tallest run of rows with no text, if it's a sizeable part of the picture.
            var bestStart = 0; var bestLen = 0; var start = 0; var len = 0
            for (gy in 0 until GRID) {
                if (covered[gy].none { it }) { if (len == 0) start = gy; len++; if (len > bestLen) { bestLen = len; bestStart = start } } else len = 0
            }
            val crop = if (bestLen >= GRID / 3 && bestLen < GRID) {
                val t = bestStart.toFloat() / GRID; val b = min(1f, (bestStart + bestLen).toFloat() / GRID)
                Quad(0f, t, 1f, t, 1f, b, 0f, b)
            } else null
            return PictureAdvice(Kind.PICTURE, crop)
        }
    }
}
