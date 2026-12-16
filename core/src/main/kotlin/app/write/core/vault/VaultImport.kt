package app.write.core.vault

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class ImportException(message: String) : Exception(message)

data class VaultImportResult(val items: List<VaultItem>, val source: String, val skipped: Int)

/**
 * Reads password exports from Chrome, Edge, Firefox, Bitwarden (CSV and unencrypted JSON), KeePass/KeePassXC CSV,
 * 1Password CSV and generic CSV with recognisable headers. Input is treated as untrusted: size and row limits,
 * no formula evaluation, nothing executed.
 */
object VaultImport {
    const val MAX_BYTES = 32L * 1024 * 1024
    const val MAX_ROWS = 100_000

    fun read(bytes: ByteArray, fileName: String = ""): VaultImportResult {
        if (bytes.size > MAX_BYTES) throw ImportException("That file is too large to be a password export.")
        val text = bytes.toString(Charsets.UTF_8).removePrefix("﻿")
        val trimmed = text.trimStart()
        return if (trimmed.startsWith("{") || fileName.endsWith(".json", true)) bitwardenJson(trimmed) else csv(text)
    }

    // ---- CSV ----

    private val aliases: Map<String, List<String>> = mapOf(
        "title" to listOf("name", "title", "account", "item name"),
        "url" to listOf("url", "login_uri", "web site", "website", "uri", "urls", "origin"),
        "username" to listOf("username", "login_username", "login name", "user name", "email", "login", "user"),
        "password" to listOf("password", "login_password", "pass"),
        "totp" to listOf("totp", "login_totp", "otpauth", "one-time password", "otp"),
        "notes" to listOf("note", "notes", "comments", "extra", "comment"),
        "type" to listOf("type"),
        "favorite" to listOf("favorite", "favourite"),
    )

    private fun csv(text: String): VaultImportResult {
        val rows = Csv.parse(text, MAX_ROWS + 1)
        if (rows.size < 2) throw ImportException("No entries found in this file.")
        val header = rows[0].map { it.trim().lowercase() }
        fun col(field: String): Int = aliases[field]!!.firstNotNullOfOrNull { a -> header.indexOf(a).takeIf { it >= 0 } } ?: -1
        val ci = aliases.keys.associateWith { col(it) }
        if (ci["password"]!! < 0 && ci["username"]!! < 0) throw ImportException("This doesn't look like a password export: no username or password column.")
        val source = when {
            "login_uri" in header -> "Bitwarden"
            "httprealm" in header -> "Firefox"
            "web site" in header || "login name" in header -> "KeePass"
            "group" in header && "title" in header -> "KeePassXC"
            header == listOf("name", "url", "username", "password") || header.take(4) == listOf("name", "url", "username", "password") -> "Chrome / Edge"
            else -> "CSV"
        }
        var skipped = 0
        val items = rows.drop(1).mapNotNull { r ->
            fun v(f: String) = ci[f]!!.let { if (it >= 0 && it < r.size) clean(r[it]) else "" }
            val type = v("type").lowercase()
            val url = v("url")
            val user = v("username"); val pass = v("password")
            val title = v("title").ifBlank { url.let(VaultItem::hostOf) ?: user }
            when {
                type == "note" || type == "securenote" -> VaultItem(id = "", kind = VaultKind.NOTE, title = title, notes = v("notes"), createdAt = 0, updatedAt = 0)
                user.isBlank() && pass.isBlank() && v("notes").isBlank() -> { skipped++; null }
                else -> VaultItem(
                    id = "", kind = VaultKind.LOGIN, title = title.take(200), username = user, password = pass,
                    urls = url.split(Regex("[,\\s]+")).filter { it.isNotBlank() }.take(20), totp = v("totp"), notes = v("notes"),
                    favorite = v("favorite") in setOf("1", "true", "yes"), createdAt = 0, updatedAt = 0,
                )
            }
        }
        return VaultImportResult(items, source, skipped)
    }

    // Cells starting with these could run as formulas if the export is opened in a spreadsheet; they are kept
    // verbatim here (Write never evaluates them), only surrounding whitespace is trimmed for non-secret fields.
    private fun clean(s: String) = s.trim().take(10_000)

    // ---- Bitwarden JSON (unencrypted export) ----

    private fun bitwardenJson(text: String): VaultImportResult {
        val root = try { Json.parseToJsonElement(text).jsonObject } catch (_: Exception) { throw ImportException("This JSON file couldn't be read.") }
        if ((root["encrypted"] as? JsonPrimitive)?.content == "true") throw ImportException("This is an encrypted Bitwarden export. Export again choosing \"JSON\" (not encrypted), import it, then delete the file.")
        val items = (root["items"] as? JsonArray) ?: throw ImportException("No items found in this JSON file.")
        if (items.size > MAX_ROWS) throw ImportException("Too many entries.")
        var skipped = 0
        val out = items.mapNotNull { e ->
            val o = e as? JsonObject ?: run { skipped++; return@mapNotNull null }
            val name = o.str("name")
            val notes = o.str("notes")
            val fav = (o["favorite"] as? JsonPrimitive)?.content == "true"
            val fields = (o["fields"] as? JsonArray)?.mapNotNull { f ->
                (f as? JsonObject)?.let { CustomField(it.str("name"), it.str("value"), hidden = it.str("type") == "1") }
            } ?: emptyList()
            when ((o["type"] as? JsonPrimitive)?.content) {
                "1" -> {
                    val l = o["login"] as? JsonObject
                    VaultItem(
                        id = "", kind = VaultKind.LOGIN, title = name, username = l?.str("username") ?: "", password = l?.str("password") ?: "",
                        urls = (l?.get("uris") as? JsonArray)?.mapNotNull { (it as? JsonObject)?.str("uri")?.takeIf(String::isNotBlank) } ?: emptyList(),
                        totp = l?.str("totp") ?: "", notes = notes, fields = fields, favorite = fav, createdAt = 0, updatedAt = 0,
                    )
                }
                "2" -> VaultItem(id = "", kind = VaultKind.NOTE, title = name, notes = notes, fields = fields, favorite = fav, createdAt = 0, updatedAt = 0)
                "3" -> {
                    val c = o["card"] as? JsonObject
                    val mm = c?.str("expMonth") ?: ""; val yy = c?.str("expYear") ?: ""
                    VaultItem(
                        id = "", kind = VaultKind.CARD, title = name, cardholder = c?.str("cardholderName") ?: "", cardNumber = c?.str("number") ?: "",
                        expiry = if (mm.isNotBlank() || yy.isNotBlank()) "${mm.padStart(2, '0')}/${yy.takeLast(2)}" else "", cvv = c?.str("code") ?: "",
                        notes = notes, fields = fields, favorite = fav, createdAt = 0, updatedAt = 0,
                    )
                }
                "4" -> {
                    val i = o["identity"] as? JsonObject
                    VaultItem(
                        id = "", kind = VaultKind.IDENTITY, title = name,
                        fullName = listOf("firstName", "middleName", "lastName").mapNotNull { i?.str(it)?.takeIf(String::isNotBlank) }.joinToString(" "),
                        email = i?.str("email") ?: "", phone = i?.str("phone") ?: "",
                        address = listOf("address1", "address2", "city", "state", "postalCode", "country").mapNotNull { i?.str(it)?.takeIf(String::isNotBlank) }.joinToString(", "),
                        notes = notes, fields = fields, favorite = fav, createdAt = 0, updatedAt = 0,
                    )
                }
                else -> { skipped++; null }
            }
        }
        return VaultImportResult(out, "Bitwarden JSON", skipped)
    }

    private fun JsonObject.str(k: String): String = when (val v: JsonElement? = this[k]) {
        null, JsonNull -> ""
        is JsonPrimitive -> v.content.take(10_000)
        else -> ""
    }
}

/** RFC 4180 CSV reader: quoted fields, doubled quotes, newlines inside quotes, CRLF or LF. */
object Csv {
    fun parse(text: String, maxRows: Int = Int.MAX_VALUE): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        // Detect ; or tab separated files (some European spreadsheet exports).
        val firstLine = text.substringBefore('\n')
        val sep = when { firstLine.count { it == ',' } >= 1 -> ','; firstLine.count { it == ';' } >= 1 -> ';'; firstLine.contains('\t') -> '\t'; else -> ',' }
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { field.append('"'); i++ } else quoted = false
                } else field.append(c)
            } else when (c) {
                '"' -> if (field.isEmpty()) quoted = true else field.append(c)
                sep -> { row.add(field.toString()); field.setLength(0) }
                '\r' -> {}
                '\n' -> {
                    row.add(field.toString()); field.setLength(0)
                    if (row.size > 1 || row[0].isNotEmpty()) rows.add(row)
                    if (rows.size >= maxRows) return rows
                    row = ArrayList()
                }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); if (row.size > 1 || row[0].isNotEmpty()) rows.add(row) }
        return rows
    }

    fun escape(s: String): String = if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
