package app.write.core.notes

import app.write.core.model.Note
import java.text.Normalizer
import kotlin.math.ln

/**
 * Guesses which notebook a new note belongs in, from the words in the notes you've already filed and the notebooks'
 * own names.
 *
 * Rebuilt in memory from your own notes whenever it's needed, so it "learns" from every note you move. It reads only
 * the note's own words on this device: nothing is sent anywhere, nothing is kept outside the encrypted library, and
 * there's no shared or downloaded model.
 *
 * How it scores (changed in 1.6 after a naive Bayes model kept picking near-empty notebooks): only words the library
 * already knows count. Each such word gives its weight to the notebooks that use it, shared by how often each uses it
 * (relative to the notebook's size), and rarer words weigh more. A notebook's name in the note counts strongly; titles
 * of its notes count double. Write files on its own only when the winner has a telling word (one used mostly there),
 * a clear lead over the runner-up and enough evidence; otherwise it asks.
 */
class AutoFile private constructor(
    private val books: List<String>,
    private val counts: List<Map<String, Double>>,
    private val totals: DoubleArray,
    private val names: List<Set<String>>,
) {
    /**
     * A guess: the notebook, how sure (0–1, its share of the evidence), the words that tipped it (shown so the guess can
     * be understood), the next best notebooks, and whether it's [sure] enough to file without asking.
     */
    data class Guess(val notebookId: String, val confidence: Double, val because: List<String>, val runnersUp: List<String>, val sure: Boolean)

    fun guess(note: Note): Guess? {
        if (books.size < 2) return null
        val words = tokens(note.title + "\n" + note.plainText())
        if (words.isEmpty()) return null
        val freq = words.groupingBy { it }.eachCount()
        val scores = DoubleArray(books.size)
        val telling = Array(books.size) { LinkedHashSet<String>() }
        for ((w, n) in freq) {
            val rates = DoubleArray(books.size) { b -> (counts[b][w] ?: 0.0) / totals[b] }
            val sum = rates.sum()
            val inBooks = rates.count { it > 0 }
            if (inBooks > 0) {
                val idf = ln(1.0 + books.size.toDouble() / inBooks)
                val reps = 1.0 + ln(n.coerceAtMost(3).toDouble())
                for (b in books.indices) if (rates[b] > 0) {
                    val share = rates[b] / sum
                    scores[b] += idf * share * reps
                    if (share >= 0.75) telling[b] += w
                }
            }
            for (b in books.indices) if (w in names[b]) { scores[b] += NAME; telling[b] += w }
        }
        val total = scores.sum()
        if (total <= 0.0) return null
        val order = scores.indices.sortedByDescending { scores[it] }
        val best = order[0]; val second = scores[order[1]]
        val conf = scores[best] / total
        val sure = conf >= SURE && telling[best].isNotEmpty() && scores[best] >= MIN_EVIDENCE && scores[best] >= second * LEAD
        val because = words.distinct().filter { it in telling[best] }.take(2)
        return Guess(books[best], conf, because, order.drop(1).filter { scores[it] > 0 }.take(2).map { books[it] }, sure)
    }

    companion object {
        /** Filing on its own needs at least this share of the evidence... */
        const val SURE = 0.8
        /** ...this many times the runner-up's score... */
        private const val LEAD = 3.0
        /** ...and at least this much evidence (about two telling words, or the notebook's name). */
        private const val MIN_EVIDENCE = 1.5
        /** Weight of the notebook's own name appearing in the note. */
        private const val NAME = 2.5

        /**
         * Builds the model from notes that are already in notebooks and from the notebooks' names (id → name). Needs at
         * least two notebooks that have a note or a usable name, and at least two filed notes in all.
         */
        fun train(notes: Collection<Note>, notebookNames: Map<String, String> = emptyMap()): AutoFile? {
            val filed = notes.filter { it.notebookId != null && !it.isTrashed }
            if (filed.size < 2) return null
            val byBook = filed.groupBy { it.notebookId!! }
            val nameTokens = notebookNames.mapValues { tokens(it.value).toSet() }.filterValues { it.isNotEmpty() }
            val books = (byBook.keys + nameTokens.keys).distinct()
            if (books.size < 2) return null
            val counts = books.map { b ->
                HashMap<String, Double>().also { m ->
                    byBook[b].orEmpty().forEach { n ->
                        tokens(n.title).forEach { w -> m.merge(w, 2.0, Double::plus) }
                        tokens(n.plainText()).forEach { w -> m.merge(w, 1.0, Double::plus) }
                    }
                    nameTokens[b].orEmpty().forEach { w -> m.merge(w, 2.0, Double::plus) }
                }
            }
            return AutoFile(books, counts, DoubleArray(books.size) { counts[it].values.sum().coerceAtLeast(1.0) }, books.map { nameTokens[it].orEmpty() })
        }

        private val stop = setOf(
            "the", "a", "an", "and", "or", "of", "to", "in", "on", "at", "for", "with", "is", "it", "be", "by", "from", "as", "this", "that",
            "we", "i", "you", "my", "our", "your", "are", "was", "were", "will", "not", "no", "yes", "do", "did", "have", "has", "had",
            "but", "if", "so", "up", "out", "about", "into", "than", "then", "there", "their", "they", "them", "he", "she", "his", "her",
            "can", "just", "get", "got", "all", "any", "one", "two", "also", "more", "some", "what", "when", "who", "how", "which",
        )

        fun tokens(text: String): List<String> =
            Normalizer.normalize(text.lowercase(), Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "")
                .split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length in 3..24 && it !in stop && !it.all(Char::isDigit) }
                .map { if (it.length > 4 && it.endsWith("s") && !it.endsWith("ss")) it.dropLast(1) else it }
                .take(400)
    }
}
