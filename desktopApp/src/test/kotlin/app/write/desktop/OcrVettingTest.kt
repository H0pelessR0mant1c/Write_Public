package app.write.desktop

import app.write.ui.Argb
import app.write.ui.OnnxOcr
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * OCR vetting on the owner's private photos: each set-up reads every photo, and is scored by word recall (how many of
 * the words typed out by hand for that photo it reads correctly). Runs only with WRITE_SCAN_SET pointing to a local
 * copy of the private set (with expected-text.json); optional WRITE_OCR_DET_V5 is a path to a PP-OCRv5 detector to
 * compare. Writes build/scan-set/ocr-vetting.txt.
 */
class OcrVettingTest {
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    @Test fun `ocr vetting`() {
        val dir = System.getenv("WRITE_SCAN_SET")?.let(::File)?.takeIf { File(it, "expected-text.json").isFile } ?: return
        val expected = (kotlinx.serialization.json.Json.parseToJsonElement(File(dir, "expected-text.json").readText()) as kotlinx.serialization.json.JsonObject)
            .mapValues { (_, v) -> (v as kotlinx.serialization.json.JsonArray).joinToString(" ") { (it as kotlinx.serialization.json.JsonPrimitive).content } }
        val res: (String) -> ByteArray? = { n -> javaClass.getResourceAsStream("/$n")?.use { it.readBytes() } }
        val models = System.getenv("WRITE_OCR_MODELS")?.let(::File)?.takeIf { it.isDirectory }
        fun sum(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { x -> "%02x".format(x) }
        // Extra models from a local folder (never bundled until they win here): name in the app -> file in the folder.
        val extra = if (models == null) emptyMap() else mapOf(
            "det-v5m.onnx" to "PP-OCRv5_mobile_det_onnx/inference.onnx", "rec-v5m.onnx" to "PP-OCRv5_mobile_rec_onnx/inference.onnx",
            "dict-v5.txt" to "PP-OCRv5_mobile_rec_onnx/dict.txt", "rec-v5s.onnx" to "PP-OCRv5_server_rec_onnx/inference.onnx",
            "hand-enc.onnx" to "trocr-small/onnx/encoder_model.onnx", "hand-dec.onnx" to "trocr-small/onnx/decoder_model.onnx",
            "hand-enc-q.onnx" to "trocr-small/onnx/encoder_model_quantized.onnx", "hand-dec-q.onnx" to "trocr-small/onnx/decoder_model_quantized.onnx",
            "hand-vocab.txt" to "trocr-small/vocab.txt", "words-en.txt" to "words-en.txt",
            "handb-enc-q.onnx" to "trocr-base/onnx/encoder_model_quantized.onnx", "handb-dec-q.onnx" to "trocr-base/onnx/decoder_model_quantized.onnx",
            "handb-vocab.txt" to "trocr-base/vocab.txt",
            "det.onnx" to "v3old/det.onnx", "rec-en.onnx" to "v3old/rec-en.onnx", "dict-en.txt" to "v3old/dict-en.txt",
            "det-v6t.onnx" to "v6/tiny_det/inference.onnx", "rec-v6t.onnx" to "v6/tiny_rec/inference.onnx", "dict-v6t.txt" to "v6/tiny_rec/dict.txt",
            "det-v6s.onnx" to "v6/small_det/inference.onnx", "rec-v6s.onnx" to "v6/small_rec/inference.onnx", "dict-v6s.txt" to "v6/small_rec/dict.txt",
            "det-v6m.onnx" to "v6/medium_det/inference.onnx", "rec-v6m.onnx" to "v6/medium_rec/inference.onnx", "dict-v6m.txt" to "v6/medium_rec/dict.txt",
        ).mapValues { (_, f) -> File(models, f) }.filterValues { it.isFile }
        val load: (String) -> ByteArray? = { n -> extra[n.removePrefix("ocr/")]?.readBytes() ?: res(n) }
        val pins = OnnxOcr.PINNED + extra.mapValues { (_, f) -> sum(f.readBytes()) }
        fun ocr(det: String = "det.onnx", rec: String = "rec-en.onnx", dict: String = "dict-en.txt", bgr: Boolean = false, limit: Int = 1920, rotated: Boolean = true,
                tiles: Boolean = false, turn: Boolean = false, unclip: Float = 1.5f, endPad: Float = 0f,
                hand: Triple<String, String, String>? = null, handBelow: Float = 0.93f, words: String? = null, sideways: Boolean = false) =
            OnnxOcr(load, { null }, detLimit = limit, rotated = rotated, detFile = det, recFile = rec, dictFile = dict, pinned = pins, bgr = bgr, tiles = tiles, turn = turn,
                unclip = unclip, endPad = endPad, hand = hand, handBelow = handBelow, wordsFile = words, sideways = sideways)
        val setups = buildList<Pair<String, OnnxOcr>> {
            add("APP as shipped (PP-OCRv6 small)" to OnnxOcr(load, { null }, pinned = pins))
            add("A v3 det, en v5 rec, RGB, 960, upright (1.6.0)" to ocr(limit = 960, rotated = false))
            add("B v3 det, en v5 rec, RGB, 1920, slanted" to ocr())
            add("C v3 det, en v5 rec, BGR, 1920, slanted" to ocr(bgr = true))
            add("K unclip 1.8" to ocr(unclip = 1.8f))
            add("L unclip 2.0" to ocr(unclip = 2.0f))
            add("M unclip 1.5, ends +0.4" to ocr(endPad = 0.4f))
            add("N unclip 1.8, ends +0.4" to ocr(unclip = 1.8f, endPad = 0.4f))
            add("O unclip 2.0, ends +0.6" to ocr(unclip = 2.0f, endPad = 0.6f))
            add("G B + turn" to ocr(turn = true))
            add("H B + tiles" to ocr(tiles = true))
            add("I B + tiles + turn" to ocr(tiles = true, turn = true))
            add("J B + tiles + turn at 1280" to ocr(limit = 1280, tiles = true, turn = true))
            add("U N + sideways pages" to ocr(unclip = 1.8f, endPad = 0.4f, sideways = true))
            add("W U, page flattened first (flat)" to ocr(unclip = 1.8f, endPad = 0.4f, sideways = true))
            if ("words-en.txt" in extra) add("V N + sideways pages + word list" to ocr(unclip = 1.8f, endPad = 0.4f, sideways = true, words = "words-en.txt"))
            if ("hand-enc.onnx" in extra) {
                val h = Triple("hand-enc.onnx", "hand-dec.onnx", "hand-vocab.txt"); val hq = Triple("hand-enc-q.onnx", "hand-dec-q.onnx", "hand-vocab.txt")
                add("P N + handwriting (TrOCR small) per line" to ocr(unclip = 1.8f, endPad = 0.4f, hand = h, words = "words-en.txt"))
                add("Q N + handwriting (TrOCR small, quantised) per line" to ocr(unclip = 1.8f, endPad = 0.4f, hand = hq, words = "words-en.txt"))
                add("R P, tried below 0.97" to ocr(unclip = 1.8f, endPad = 0.4f, hand = h, handBelow = 0.97f, words = "words-en.txt"))
                add("S P + turn" to ocr(unclip = 1.8f, endPad = 0.4f, hand = h, words = "words-en.txt", turn = true))
                if ("handb-enc-q.onnx" in extra) add("X sideways + handwriting (TrOCR base, quantised)" to ocr(unclip = 1.8f, endPad = 0.4f, sideways = true, hand = Triple("handb-enc-q.onnx", "handb-dec-q.onnx", "handb-vocab.txt"), words = "words-en.txt"))
                if ("handb-enc-q.onnx" in extra) add("T N + handwriting (TrOCR base, quantised)" to ocr(unclip = 1.8f, endPad = 0.4f, hand = Triple("handb-enc-q.onnx", "handb-dec-q.onnx", "handb-vocab.txt"), words = "words-en.txt"))
            }
            // PP-OCRv6 (June 2026): same detector and reader design, newer and trained on more (screens included).
            for ((k, label) in listOf("s" to "small", "t" to "tiny", "m" to "medium")) if ("rec-v6$k.onnx" in extra) {
                add("6${k.uppercase()} v6 $label det + rec, BGR, as U" to ocr("det-v6$k.onnx", "rec-v6$k.onnx", "dict-v6$k.txt", bgr = true, unclip = 1.8f, endPad = 0.4f, sideways = true))
                add("6${k.uppercase()}r v6 $label det + rec, RGB, as U" to ocr("det-v6$k.onnx", "rec-v6$k.onnx", "dict-v6$k.txt", unclip = 1.8f, endPad = 0.4f, sideways = true))
                add("6${k.uppercase()}u v6 $label det + rec, BGR, unclip 1.5" to ocr("det-v6$k.onnx", "rec-v6$k.onnx", "dict-v6$k.txt", bgr = true, unclip = 1.5f, endPad = 0.4f, sideways = true))
                add("6${k.uppercase()}a v6 $label, BGR, unclip 1.4" to ocr("det-v6$k.onnx", "rec-v6$k.onnx", "dict-v6$k.txt", bgr = true, unclip = 1.4f, endPad = 0.4f, sideways = true))
                add("6${k.uppercase()}b v6 $label, RGB, unclip 1.5" to ocr("det-v6$k.onnx", "rec-v6$k.onnx", "dict-v6$k.txt", unclip = 1.5f, endPad = 0.4f, sideways = true))
                add("6${k.uppercase()}c v6 $label, BGR, unclip 1.5, ends +0.2" to ocr("det-v6$k.onnx", "rec-v6$k.onnx", "dict-v6$k.txt", bgr = true, unclip = 1.5f, endPad = 0.2f, sideways = true))
                add("6${k.uppercase()}d v6 $label, BGR, unclip 1.6" to ocr("det-v6$k.onnx", "rec-v6$k.onnx", "dict-v6$k.txt", bgr = true, unclip = 1.6f, endPad = 0.4f, sideways = true))
                add("6${k.uppercase()}e v6 $label, BGR, unclip 1.5, 2400" to ocr("det-v6$k.onnx", "rec-v6$k.onnx", "dict-v6$k.txt", bgr = true, unclip = 1.5f, endPad = 0.4f, sideways = true, limit = 2400))
                add("6${k.uppercase()}3 v3 det + v6 $label rec, BGR, as U" to ocr(rec = "rec-v6$k.onnx", dict = "dict-v6$k.txt", bgr = true, unclip = 1.8f, endPad = 0.4f, sideways = true))
            }
            if ("det-v5m.onnx" in extra && "rec-v5m.onnx" in extra) add("D v5 mobile det + v5 mobile rec (multi), BGR, 1920" to ocr("det-v5m.onnx", "rec-v5m.onnx", "dict-v5.txt", bgr = true))
            if ("rec-v5m.onnx" in extra) add("E v3 det + v5 mobile rec (multi), BGR, 1920" to ocr(rec = "rec-v5m.onnx", dict = "dict-v5.txt", bgr = true))
            if ("rec-v5s.onnx" in extra) add("F v3 det + v5 server rec (multi), BGR, 1920" to ocr(rec = "rec-v5s.onnx", dict = "dict-v5.txt", bgr = true))
        }
        val only = System.getenv("WRITE_OCR_ONLY")
        // One photo in memory at a time (12-megapixel photos are about 48 MB each as pixels).
        val files = System.getenv("WRITE_OCR_FILES")?.split(",")
        val names = expected.keys.sorted().filter { File(dir, it).isFile && (files == null || files.any { p -> it.startsWith("owner-$p") }) }
        fun loadImage(f: String) = ImageIO.read(File(dir, f)).let { Argb(it.width, it.height, it.getRGB(0, 0, it.width, it.height, null, 0, it.width)) }
        val out = StringBuilder()
        for ((name, ocr) in setups.filter { only == null || only.split(",").any { o -> it.first.startsWith(o) } }) {
            var found = 0; var total = 0; val t0 = System.nanoTime()
            val per = StringBuilder()
            for (f in names) {
                val raw = loadImage(f)
                // "flat": find the page and flatten it first, as Scan does in the app.
                val img = if (name.contains("flat")) app.write.ui.DocumentScan.detect(raw)?.let { q -> app.write.ui.DocumentScan.warp(raw, q) } ?: raw else raw
                val lines = kotlinx.coroutines.runBlocking { ocr.readLines(img) }
                if (System.getenv("WRITE_OCR_DUMP") != null) File("build/scan-set/dump-${f.take(9)}.txt").writeText(lines.sortedBy { it.y0 }.joinToString("\n") { "%.2f %s".format(it.confidence, it.text) })
                val got = words(lines.joinToString(" ") { it.text }).groupingBy { it }.eachCount().toMutableMap()
                val want = words(expected.getValue(f))
                var hit = 0
                val missed = ArrayList<String>()
                for (w in want) { val c = got[w] ?: 0; if (c > 0) { hit++; got[w] = c - 1 } else missed += w }
                found += hit; total += want.size
                per.append("   %-50s %3d/%3d  %3.0f%%\n".format(f.removePrefix("owner-").take(50), hit, want.size, 100.0 * hit / want.size))
                if (missed.isNotEmpty()) per.append("      missed: ${missed.joinToString(" ")}\n")
            }
            val secs = (System.nanoTime() - t0) / 1e9
            out.append("== $name: $found/$total words (%.1f%%), %.1f s for ${names.size} photos\n".format(100.0 * found / total, secs)).append(per)
        }
        File("build/scan-set").mkdirs()
        File("build/scan-set/ocr-vetting.txt").writeText(out.toString())
    }
}
