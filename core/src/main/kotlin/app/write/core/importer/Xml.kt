package app.write.core.importer

/**
 * A small, forgiving XML/HTML tokenizer. It never resolves DTDs, external entities or includes (so no XXE), has
 * hard limits, and tolerates the broken markup real exports contain.
 */
internal object Xml {
    sealed interface Tok
    data class Open(val name: String, val attrs: Map<String, String>, val selfClosing: Boolean) : Tok
    data class Close(val name: String) : Tok
    data class Text(val text: String) : Tok

    const val MAX_TOKENS = 2_000_000

    fun tokenize(s: String, html: Boolean = false): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        val n = s.length
        val text = StringBuilder()
        fun flush() { if (text.isNotEmpty()) { out += Text(decode(text.toString())); text.setLength(0) } }
        while (i < n) {
            if (out.size > MAX_TOKENS) throw ImportFailure("This file is too complex to import.")
            val c = s[i]
            if (c != '<') { text.append(c); i++; continue }
            when {
                s.startsWith("<!--", i) -> { flush(); i = s.indexOf("-->", i + 4).let { if (it < 0) n else it + 3 } }
                s.startsWith("<![CDATA[", i) -> { flush(); val e = s.indexOf("]]>", i + 9).let { if (it < 0) n else it }; out += Text(s.substring(i + 9, e)); i = minOf(n, e + 3) }
                s.startsWith("<!", i) || s.startsWith("<?", i) -> { flush(); i = s.indexOf('>', i).let { if (it < 0) n else it + 1 } }
                i + 1 < n && s[i + 1] == '/' -> {
                    flush()
                    val e = s.indexOf('>', i).let { if (it < 0) n else it }
                    out += Close(s.substring(i + 2, e).trim().let { if (html) it.lowercase() else it })
                    i = e + 1
                }
                i + 1 < n && (s[i + 1].isLetter() || s[i + 1] == '_') -> {
                    flush()
                    val (tok, end) = openTag(s, i, html)
                    out += tok
                    i = end
                    if (html && (tok.name == "script" || tok.name == "style") && !tok.selfClosing) {
                        val close = s.indexOf("</${tok.name}", i, ignoreCase = true)
                        i = if (close < 0) n else s.indexOf('>', close).let { if (it < 0) n else it + 1 }
                        out += Close(tok.name)
                    }
                }
                else -> { text.append(c); i++ }
            }
        }
        flush()
        return out
    }

    private fun openTag(s: String, start: Int, html: Boolean): Pair<Open, Int> {
        var i = start + 1
        val n = s.length
        val nameStart = i
        while (i < n && !s[i].isWhitespace() && s[i] != '>' && s[i] != '/') i++
        val rawName = s.substring(nameStart, i)
        val name = if (html) rawName.lowercase() else rawName
        val attrs = LinkedHashMap<String, String>()
        var selfClosing = false
        while (i < n) {
            while (i < n && s[i].isWhitespace()) i++
            if (i >= n) break
            if (s[i] == '>') { i++; break }
            if (s[i] == '/') { selfClosing = true; i++; continue }
            val ks = i
            while (i < n && !s[i].isWhitespace() && s[i] != '=' && s[i] != '>' && s[i] != '/') i++
            val key = s.substring(ks, i).let { if (html) it.lowercase() else it }
            while (i < n && s[i].isWhitespace()) i++
            var value = ""
            if (i < n && s[i] == '=') {
                i++
                while (i < n && s[i].isWhitespace()) i++
                if (i < n && (s[i] == '"' || s[i] == '\'')) {
                    val q = s[i]; val e = s.indexOf(q, i + 1).let { if (it < 0) n else it }
                    value = s.substring(i + 1, e); i = minOf(n, e + 1)
                } else {
                    val vs = i
                    while (i < n && !s[i].isWhitespace() && s[i] != '>') i++
                    value = s.substring(vs, i)
                }
            }
            if (key.isNotEmpty() && attrs.size < 64) attrs[key] = decode(value)
        }
        if (html && name in VOID) selfClosing = true
        return Open(name, attrs, selfClosing) to i
    }

    private val VOID = setOf("br", "img", "input", "hr", "meta", "link", "col", "area", "base", "wbr", "source")
    private val named = mapOf("lt" to "<", "gt" to ">", "amp" to "&", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–", "mdash" to "—",
        "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "bull" to "•", "middot" to "·", "copy" to "©", "reg" to "®", "euro" to "€", "pound" to "£")

    fun decode(s: String): String {
        if ('&' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val e = s.indexOf(';', i)
                if (e in (i + 2)..(i + 10)) {
                    val ent = s.substring(i + 1, e)
                    val rep = when {
                        ent.startsWith("#x") || ent.startsWith("#X") -> ent.substring(2).toIntOrNull(16)?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }
                        ent.startsWith("#") -> ent.substring(1).toIntOrNull()?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }
                        else -> named[ent]
                    }
                    if (rep != null) { sb.append(rep); i = e + 1; continue }
                }
            }
            sb.append(c); i++
        }
        return sb.toString()
    }
}
