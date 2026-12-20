package app.write.desktop

import app.write.core.scan.TextLine
import app.write.ui.OnnxOcr
import kotlin.test.Test
import kotlin.test.assertEquals

/** Lone Chinese characters read from keycaps or specks on an English page are dropped; Chinese pages keep them. */
class OcrStraysTest {
    private val ocr = OnnxOcr(load = { null }, decode = { null })
    private fun l(t: String, c: Float = 1f) = TextLine(0f, 0f, 1f, 0.1f, t, c)

    @Test fun `strays on an English page go, everything else stays`() {
        val page = listOf(l("Weekend in the hills"), l("Leaving Friday after work; back Sunday evening."), l("国", 0.4f), l("家一", 0.3f),
            l("F10"), l("£35"), l("☑", 0.26f), l("Tea 茶 with Mei"))
        assertEquals(listOf("Weekend in the hills", "Leaving Friday after work; back Sunday evening.", "F10", "£35", "☑", "Tea 茶 with Mei"),
            ocr.dropStrays(page).map { it.text })
    }

    @Test fun `a Chinese page keeps its characters`() {
        val page = listOf(l("永字八法"), l("书法练习"), l("天"), l("Practice sheet"))
        assertEquals(page, ocr.dropStrays(page))
    }
}
