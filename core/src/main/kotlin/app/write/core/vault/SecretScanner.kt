package app.write.core.vault

import app.write.core.model.Block
import app.write.core.model.Note

/** A credential-looking line found in a note. Nothing is moved until the user says so, one finding at a time. */
data class SecretFinding(
    val noteId: String,
    val blockId: String,
    /** The exact text matched in the block (one or two lines), so it can be removed after moving. */
    val matched: String,
    val kind: VaultKind,
    val label: String,
    val username: String = "",
    val secret: String = "",
    val ssid: String = "",
)

/**
 * Looks for passwords, PINs and Wi-Fi keys written into notes, e.g. `password: hunter22`, `wifi: Home / key: …`,
 * `pin 4821`, or an email line followed by a password line. Runs entirely on the device.
 */
object SecretScanner {
    private const val SEP = "\\s*[:=\\-–]\\s*"
    private val password = Regex("(?i)^\\s*(?:password|passwd|pass|pwd|passcode|kennwort|mot de passe)$SEP(\\S.{2,127})$")
    private val user = Regex("(?i)^\\s*(?:user(?:name)?|login|e-?mail|account|id)$SEP(\\S.{0,127})$")
    private val pin = Regex("(?i)^(?:[^:=\\n]{0,30}\\s)?(?:pin|pin code|pincode)(?:$SEP|\\s+)(\\d{4,12})\\s*$")
    private val wifiName = Regex("(?i)^\\s*(?:wi-?fi|ssid|network)(?:\\s+name)?$SEP(\\S.{0,63})$")
    private val wifiKey = Regex("(?i)^\\s*(?:wi-?fi\\s+)?(?:key|wpa2?|wpa3|psk|network key|wi-?fi password)$SEP(\\S.{7,63})$")
    private val email = Regex("^\\s*([A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,190}\\.[A-Za-z]{2,24})\\s*$")
    private val looksLikePassword = Regex("^\\S{6,64}$")

    fun scan(notes: List<Note>): List<SecretFinding> = notes.flatMap { scan(it) }

    fun scan(note: Note): List<SecretFinding> {
        val out = ArrayList<SecretFinding>()
        val site = note.title.ifBlank { "Untitled" }
        for (b in note.blocks) {
            val text = when (b) { is Block.Paragraph -> b.text; is Block.Check -> b.text; else -> continue }
            val lines = text.split('\n')
            var i = 0
            while (i < lines.size) {
                val line = lines[i]
                val next = lines.getOrNull(i + 1)
                val pw = password.find(line)
                val us = user.find(line)
                val wn = wifiName.find(line)
                when {
                    wn != null && next != null && (wifiKey.find(next) ?: password.find(next)) != null -> {
                        val key = (wifiKey.find(next) ?: password.find(next))!!.groupValues[1].trim()
                        out += SecretFinding(note.id, b.id, line + "\n" + next, VaultKind.WIFI, "Wi-Fi ${wn.groupValues[1].trim()}", ssid = wn.groupValues[1].trim(), secret = key)
                        i += 2; continue
                    }
                    wifiKey.find(line) != null && Regex("(?i)wi-?fi|wpa|psk").containsMatchIn(line) -> {
                        out += SecretFinding(note.id, b.id, line, VaultKind.WIFI, "Wi-Fi key in “$site”", secret = wifiKey.find(line)!!.groupValues[1].trim())
                    }
                    us != null && next != null && password.find(next) != null -> {
                        out += SecretFinding(note.id, b.id, line + "\n" + next, VaultKind.LOGIN, "Login in “$site”", username = us.groupValues[1].trim(), secret = password.find(next)!!.groupValues[1].trim())
                        i += 2; continue
                    }
                    email.find(line) != null && next != null && (password.find(next) != null || (looksLikePassword.matches(next.trim()) && email.find(next) == null && next.any(Char::isDigit))) -> {
                        val secret = password.find(next)?.groupValues?.get(1)?.trim() ?: next.trim()
                        out += SecretFinding(note.id, b.id, line + "\n" + next, VaultKind.LOGIN, "Login in “$site”", username = email.find(line)!!.groupValues[1], secret = secret)
                        i += 2; continue
                    }
                    pw != null -> out += SecretFinding(note.id, b.id, line, VaultKind.LOGIN, "Password in “$site”", secret = pw.groupValues[1].trim())
                    pin.find(line) != null -> out += SecretFinding(note.id, b.id, line, VaultKind.PIN, "PIN in “$site”", secret = pin.find(line)!!.groupValues[1])
                }
                i++
            }
        }
        return out
    }

    /** The vault item a finding becomes. */
    fun toItem(f: SecretFinding, noteTitle: String): VaultItem = when (f.kind) {
        VaultKind.WIFI -> VaultItem(id = "", kind = VaultKind.WIFI, title = f.ssid.ifBlank { noteTitle.ifBlank { "Wi-Fi" } }, ssid = f.ssid, password = f.secret, createdAt = 0, updatedAt = 0)
        VaultKind.PIN -> VaultItem(id = "", kind = VaultKind.PIN, title = noteTitle.ifBlank { "PIN" }, pin = f.secret, createdAt = 0, updatedAt = 0)
        else -> VaultItem(id = "", kind = VaultKind.LOGIN, title = noteTitle.ifBlank { "Login" }, username = f.username, password = f.secret, createdAt = 0, updatedAt = 0)
    }

    /** The note with the matched text removed from its block (used after the user moves it to the vault). */
    fun removeFrom(note: Note, f: SecretFinding): Note = note.copy(blocks = note.blocks.map { b ->
        if (b.id != f.blockId) b else when (b) {
            is Block.Paragraph -> b.copy(text = cut(b.text, f.matched), spans = emptyList())
            is Block.Check -> b.copy(text = cut(b.text, f.matched), spans = emptyList())
            else -> b
        }
    })

    private fun cut(text: String, matched: String): String {
        val i = text.indexOf(matched)
        if (i < 0) return text
        var start = i; var end = i + matched.length
        if (end < text.length && text[end] == '\n') end++ else if (start > 0 && text[start - 1] == '\n') start--
        return text.removeRange(start, end)
    }
}
