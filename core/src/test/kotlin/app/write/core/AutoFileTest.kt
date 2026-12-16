package app.write.core

import app.write.core.model.Block
import app.write.core.model.Note
import app.write.core.notes.AutoFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Small, lopsided libraries like a real one: the case the 1.5 model got confidently wrong. */
class AutoFileTest {
    private fun n(id: String, book: String?, title: String, body: String) =
        Note(id, title, listOf(Block.Paragraph("p", body)), book, createdAt = 0, updatedAt = 0)

    // Two notebooks with two notes each; one of them nearly empty.
    private val small = listOf(
        n("1", "ins", "Insignia launch plan", "Launch checklist for Insignia: brand guidelines, logo files, client sign-off, press kit, website copy, timeline."),
        n("2", "ins", "Insignia client call", "Client wants the logo darker; brand colours revised; website mock-ups due; invoice the deposit."),
        n("3", "per", "Ideas", "gym"),
        n("4", "per", "", "dentist"),
    )
    private val names = mapOf("ins" to "Insignia", "per" to "Personal")

    @Test fun `a note full of one notebook's words goes there, not to the near-empty one`() {
        val m = assertNotNull(AutoFile.train(small, names))
        val g = assertNotNull(m.guess(n("9", null, "Website", "Send the client the revised logo and brand guidelines for the website.")))
        assertEquals("ins", g.notebookId)
        assertTrue(g.sure, "should file on its own: $g")
    }

    @Test fun `words the library has never seen don't count for anyone`() {
        val m = assertNotNull(AutoFile.train(small, names))
        // Nothing here appears in either notebook: no guess, rather than a confident wrong one.
        assertNull(m.guess(n("9", null, "Groceries", "Tomatoes, basil, mozzarella, olive oil.")))
    }

    @Test fun `the notebook's name in a note points to it`() {
        val m = assertNotNull(AutoFile.train(small, names))
        val g = assertNotNull(m.guess(n("9", null, "", "Personal: renew passport next month")))
        assertEquals("per", g.notebookId)
        // A name alone also works for a notebook with no notes yet.
        val withEmpty = assertNotNull(AutoFile.train(small, names + ("rec" to "Recipes")))
        assertEquals("rec", withEmpty.guess(n("9", null, "Recipes to try", "lasagne, curry"))!!.notebookId)
    }

    @Test fun `weak or mixed evidence asks instead of filing`() {
        val m = assertNotNull(AutoFile.train(small, names))
        // One shared-ish word: a guess, but not sure.
        val g = assertNotNull(m.guess(n("9", null, "", "Booked the dentist, also need the launch timeline")))
        assertFalse(g.sure, "mixed note must ask: $g")
        val one = assertNotNull(m.guess(n("9", null, "", "gym at six")))
        assertEquals("per", one.notebookId)
        assertFalse(one.sure, "a single word is not enough to file without asking: $one")
    }

    @Test fun `bigger notebooks don't win just by being bigger`() {
        val big = (1..30).map { n("w$it", "work", "Report $it", "quarterly revenue budget forecast meeting agenda minutes $it") }
        val lib = big + listOf(n("h1", "home", "Recipe", "pasta sauce basil"), n("h2", "home", "Recipe", "soup lentils cumin"))
        val m = assertNotNull(AutoFile.train(lib, mapOf("work" to "Work", "home" to "Home")))
        assertEquals("home", m.guess(n("9", null, "Dinner", "lentils and basil pasta"))!!.notebookId)
        assertEquals("work", m.guess(n("9", null, "Q3", "revenue forecast for the budget meeting"))!!.notebookId)
    }

    @Test fun `too little to learn from gives no model`() {
        assertNull(AutoFile.train(small.take(1)))
        assertNull(AutoFile.train(small.filter { it.notebookId == "ins" }))
    }
}
