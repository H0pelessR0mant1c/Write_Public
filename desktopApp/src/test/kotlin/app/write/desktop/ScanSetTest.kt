package app.write.desktop

import app.write.ui.Argb
import app.write.ui.DocumentScan
import java.awt.BasicStroke
import java.awt.Color
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Runs the page finder over the owner's private test photos and draws what it found, for checking by eye against the
 * expected outlines in the set's manifest. The photos are never in this repository: the test runs only when
 * WRITE_SCAN_SET points to a local copy of the private set, and writes its pictures next to the build.
 */
class ScanSetTest {
    @Test fun `page finding on the private set`() {
        val dir = System.getenv("WRITE_SCAN_SET")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val out = File("build/scan-set").apply { mkdirs() }
        val report = StringBuilder()
        dir.listFiles { f -> f.name.startsWith("owner-") && f.extension in setOf("jpg", "png") }!!.sorted().forEach { f ->
            val img = ImageIO.read(f) ?: return@forEach
            val px = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
            val t0 = System.nanoTime()
            val q = DocumentScan.detect(Argb(img.width, img.height, px))
            val ms = (System.nanoTime() - t0) / 1_000_000
            report.append("${f.name}\t${if (q == null) "none" else "%.3f,%.3f %.3f,%.3f %.3f,%.3f %.3f,%.3f".format(q.tlx, q.tly, q.trx, q.try_, q.brx, q.bry, q.blx, q.bly)}\t${ms}ms\n")
            val scale = 400.0 / maxOf(img.width, img.height)
            val small = java.awt.image.BufferedImage((img.width * scale).toInt(), (img.height * scale).toInt(), java.awt.image.BufferedImage.TYPE_INT_RGB)
            small.createGraphics().apply {
                drawImage(img, 0, 0, small.width, small.height, null)
                if (q != null) {
                    color = Color(0, 255, 120); stroke = BasicStroke(3f)
                    val xs = q.xs.map { (it * small.width).toInt() }.toIntArray(); val ys = q.ys.map { (it * small.height).toInt() }.toIntArray()
                    drawPolygon(xs, ys, 4)
                }
                color = Color.YELLOW; drawString(f.name.take(9), 6, 16)
                dispose()
            }
            ImageIO.write(small, "jpg", File(out, f.nameWithoutExtension + ".jpg"))
        }
        File(out, "report.tsv").writeText(report.toString())
    }

    /** Reads every photo's text and lays it out; the dialogue logs are checked against their expected transcripts. */
    @Test fun `reading on the private set`() {
        val dir = System.getenv("WRITE_SCAN_SET")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val out = File("build/scan-set").apply { mkdirs() }
        val ocr = app.write.ui.OnnxOcr(load = { n -> javaClass.getResourceAsStream("/$n")?.use { it.readBytes() } }, decode = { null })
        val manifest = kotlinx.serialization.json.Json.parseToJsonElement(File(dir, "manifest.json").readText()) as kotlinx.serialization.json.JsonArray
        val report = StringBuilder()
        val now = java.time.ZonedDateTime.of(2026, 11, 20, 12, 0, 0, 0, java.time.ZoneId.of("Asia/Dubai"))
        for (e in manifest) {
            val o = e as kotlinx.serialization.json.JsonObject
            val name = (o["file"] as kotlinx.serialization.json.JsonPrimitive).content
            if ((o["set"] as? kotlinx.serialization.json.JsonPrimitive)?.content != "text-reading") continue
            val img = ImageIO.read(File(dir, name)) ?: continue
            val argb = Argb(img.width, img.height, img.getRGB(0, 0, img.width, img.height, null, 0, img.width))
            val lines = kotlinx.coroutines.runBlocking { ocr.readLines(argb) }
            val reading = app.write.core.scan.Layout.read(lines)
            val advice = if (reading is app.write.core.scan.Reading.Plain) app.write.ui.PictureAdvice.of(lines, argb) else app.write.ui.PictureAdvice.codes(argb).firstOrNull()
            val event = app.write.core.scan.Events.find(lines, now)
            report.append("=== $name  [${reading::class.simpleName}]  picture: ${advice?.kind ?: "none"}  event: ${event?.let { "${it.title} @ ${it.start}" } ?: "none"}\n")
            report.append(reading.text().take(1500)).append("\n")
            if (reading is app.write.core.scan.Reading.Conversation) reading.messages.forEach { m -> report.append("   ${m.speaker} ${m.colour?.let { "#%06X".format(it and 0xFFFFFF) }}\n") }
            (o["expected_transcript"] as? kotlinx.serialization.json.JsonArray)?.let { exp ->
                val want = exp.map { val j = it as kotlinx.serialization.json.JsonObject; "${(j["speaker"] as kotlinx.serialization.json.JsonPrimitive).content}: ${(j["line"] as kotlinx.serialization.json.JsonPrimitive).content}" }
                val got = reading.text().lines()
                val hits = want.count { w -> got.any { g -> similar(g, w) } }
                report.append("   transcript lines matched: $hits / ${want.size}\n")
            }
        }
        File(out, "reading.txt").writeText(report.toString())
    }

    private fun similar(a: String, b: String): Boolean {
        val x = a.lowercase().filter { it.isLetterOrDigit() || it == ':' }; val y = b.lowercase().filter { it.isLetterOrDigit() || it == ':' }
        if (x.isEmpty() || y.isEmpty()) return false
        val d = Array(x.length + 1) { IntArray(y.length + 1) }
        for (i in 0..x.length) d[i][0] = i; for (j in 0..y.length) d[0][j] = j
        for (i in 1..x.length) for (j in 1..y.length) d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
        return d[x.length][y.length] <= maxOf(2, y.length / 12)
    }
}
