package app.write.core.search

import app.write.core.model.Note
import java.text.Normalizer
import java.util.Locale

data class SearchHit(val note: Note, val score: Int, val snippet: String)

/**
 * In-memory search over decrypted notes. Nothing is indexed to disk, so there is no plaintext index to leak.
 * Matching is accent- and case-insensitive, and works for languages without spaces (Chinese) because it
 * matches substrings rather than whole words. Every term must match (AND).
 */
object Search {
    private val MARKS = Regex("\\p{Mn}+")
    private val SPACE = Regex("\\s+")

    fun fold(s: String): String = MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFKD), "").lowercase(Locale.ROOT)

    fun query(notes: Collection<Note>, query: String, limit: Int = 200): List<SearchHit> {
        val terms = fold(query).trim().split(SPACE).filter { it.isNotEmpty() }.distinct()
        if (terms.isEmpty()) return emptyList()
        val hits = ArrayList<SearchHit>()
        for (n in notes) {
            val title = fold(n.title)
            val bodyRaw = n.plainText()
            val body = fold(bodyRaw)
            val tags = n.tags.joinToString(" ") { fold(it) }
            var score = 0
            var ok = true
            for (t in terms) {
                val s = (if (title.contains(t)) 6 else 0) + (if (tags.contains(t)) 3 else 0) + (if (body.contains(t)) 1 else 0)
                if (s == 0) { ok = false; break }
                score += s
            }
            if (ok) hits += SearchHit(n, score, snippet(bodyRaw, body, terms.first()))
        }
        return hits.sortedWith(compareByDescending<SearchHit> { it.score }.thenByDescending { it.note.updatedAt }).take(limit)
    }

    /** A short excerpt around the first match. Folding can change string length, so positions are mapped roughly. */
    private fun snippet(raw: String, folded: String, term: String): String {
        val flat = raw.replace('\n', ' ')
        val i = folded.indexOf(term)
        if (i < 0 || folded.length != raw.length) return flat.take(120)
        val start = maxOf(0, i - 40)
        val end = minOf(flat.length, i + term.length + 80)
        return (if (start > 0) "…" else "") + flat.substring(start, end) + (if (end < flat.length) "…" else "")
    }
}
