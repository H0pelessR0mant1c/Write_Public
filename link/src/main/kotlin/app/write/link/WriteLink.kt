// SPDX-License-Identifier: MIT
// write-link: shared by Write and the assistant app that talks to it (Lara). See link/LICENSE.
package app.write.link

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The link between Write and an assistant app (Lara): seven tools, their requests and answers. The final list agreed
 * on 28 Dec 2026. Requests and answers are JSON text; on a phone they go through Write's private connection
 * ([Android]), on the Ally later through Write's tool program.
 *
 * What the tools may do: add notes, to-dos and reminders; take back what Lara added while Boss hasn't changed it;
 * say where her items stand; give today's counts. Never read, change or delete anything else.
 */
object WriteLink {
    const val VERSION = 1

    /** How Lara's app reaches Write on the same phone. */
    object Android {
        /** Write's package, and the action of its private connection (a bound service). */
        const val PACKAGE = "app.write"
        const val ACTION = "app.write.LINK"
        /** The one call: a request as JSON text in, an answer as JSON text out (Parcel.writeString / readString). */
        const val DESCRIPTOR = "app.write.link.v1"
        const val CALL = 1   // IBinder.FIRST_CALL_TRANSACTION
    }

    object Tools {
        const val ADD_NOTE = "add_note"
        const val ADD_TODO = "add_todo"
        const val ADD_REMINDER = "add_reminder"
        const val UNDO_ITEM = "undo_item"
        const val DELIVERY_STATUS = "delivery_status"
        const val CHANGES_SINCE = "changes_since"
        const val TODAY_COUNTS = "today_counts"
        val all = listOf(ADD_NOTE, ADD_TODO, ADD_REMINDER, UNDO_ITEM, DELIVERY_STATUS, CHANGES_SINCE, TODAY_COUNTS)
    }

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    fun request(tool: String, args: JsonObject = JsonObject(emptyMap())): String = json.encodeToString(Request.serializer(), Request(tool, args))
    fun parseRequest(text: String): Request = json.decodeFromString(Request.serializer(), text)
    fun answer(a: Answer): String = json.encodeToString(Answer.serializer(), a)
    fun parseAnswer(text: String): Answer = json.decodeFromString(Answer.serializer(), text)

    /**
     * The tools as Ollama's chat API takes them ("tools": [{"type": "function", "function": {...}}]), for Lara Core to
     * hand to the model as they are.
     */
    fun ollamaTools(): JsonElement = buildJsonArray {
        fun tool(name: String, description: String, required: List<String>, props: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = add(buildJsonObject {
            put("type", "function")
            putJsonObject("function") {
                put("name", name); put("description", description)
                putJsonObject("parameters") {
                    put("type", "object")
                    putJsonObject("properties", props)
                    putJsonArray("required") { required.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
                }
            }
        })
        fun kotlinx.serialization.json.JsonObjectBuilder.str(name: String, description: String) = putJsonObject(name) { put("type", "string"); put("description", description) }
        val side = "work or personal; leave out unless Boss said which"
        tool(Tools.ADD_NOTE, "Save a note in the From Lara notebook.", listOf("request_id", "title", "text")) {
            str("request_id", "A new unique id for this request; the same id when retrying it"); str("title", "The note's title"); str("text", "The note's text"); str("side", side)
        }
        tool(Tools.ADD_TODO, "Add a to-do on the planner's day (today if no day). It is also listed in From Lara.", listOf("request_id", "text")) {
            str("request_id", "A new unique id for this request; the same id when retrying it"); str("text", "The to-do"); str("day", "YYYY-MM-DD, optional"); str("side", side)
        }
        tool(Tools.ADD_REMINDER, "Set a reminder, optionally repeating. It rings even while Write is locked.", listOf("request_id", "title", "at")) {
            str("request_id", "A new unique id for this request; the same id when retrying it"); str("title", "What to remind Boss of")
            str("at", "YYYY-MM-DDTHH:MM in the phone's time zone, or YYYY-MM-DD for a day with no time (alerts at 09:00)")
            putJsonObject("repeat") {
                put("type", "object")
                put("description", "Optional. every: day, weekdays, week, month or year. days (MON..SUN) only with week.")
                putJsonObject("properties") {
                    putJsonObject("every") { put("type", "string"); putJsonArray("enum") { listOf("day", "weekdays", "week", "month", "year").forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } } }
                    putJsonObject("days") { put("type", "array"); putJsonObject("items") { put("type", "string"); putJsonArray("enum") { DAYS.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } } } }
                }
            }
            str("side", side)
        }
        tool(Tools.UNDO_ITEM, "Take back an item Lara added, queued or filed, only if Boss hasn't changed it.", listOf("id")) { str("id", "The item's id") }
        tool(Tools.DELIVERY_STATUS, "Where one of Lara's items stands.", listOf("id")) { str("id", "The item's id") }
        tool(Tools.CHANGES_SINCE, "What changed on Lara's own items since she last asked.", emptyList()) { str("cursor", "The cursor from the last answer; empty the first time") }
        tool(Tools.TODAY_COUNTS, "To-dos due today and all of Lara's reminders due today, and how many are done. Numbers only.", emptyList()) {}
    }

    val DAYS = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
}

@Serializable
data class Request(val tool: String, val args: JsonObject = JsonObject(emptyMap()))

// ---- arguments ----

@Serializable data class AddNote(@SerialName("request_id") val requestId: String, val title: String = "", val text: String = "", val side: String = "")
@Serializable data class AddTodo(@SerialName("request_id") val requestId: String, val text: String, val day: String? = null, val side: String = "")
@Serializable data class RepeatSpec(val every: String, val days: List<String>? = null)
@Serializable data class AddReminder(@SerialName("request_id") val requestId: String, val title: String, val at: String, val repeat: RepeatSpec? = null, val side: String = "")
@Serializable data class ItemRef(val id: String)
@Serializable data class Cursor(val cursor: String = "")

// ---- answers ----

/** How an item got to Boss. */
enum class Delivery { QUEUED, IN_WRITE, ON_PHONE }

/** What Boss did with it. */
enum class ItemState { NEW, KEPT, EDITED, MOVED, DONE, UNDONE, DELETED }

/** Why a request was refused. */
enum class Refusal {
    /** Not one of Lara's items. */ NOT_HERS,
    /** Boss changed it, so it's Boss's now. */ CHANGED_BY_BOSS,
    /** The date or time couldn't be read. */ BAD_DATE,
    /** "days" given without "every": "week". */ DAYS_NEED_WEEK,
    /** The same request_id with different content. */ REQUEST_ID_REUSED,
    /** Too many requests in the last hour. */ TOO_MANY,
    /** This needs Write unlocked (an item already filed, or reading states). */ LOCKED,
    /** The request couldn't be read, or Lara isn't allowed in. */ BAD_REQUEST,
}

@Serializable
data class Change(val id: String, val state: ItemState, val day: String? = null, val at: String? = null, @SerialName("changed_at") val changedAt: String)

/**
 * One answer for every tool. [result]: "ID" (an add: [id]), "UNDONE" (an undone item, or a retry of one), "OK"
 * (status, changes, counts), "UNKNOWN" (counts while locked, none kept for today) or "REFUSED" ([refused]).
 */
@Serializable
data class Answer(
    val result: String,
    val id: String? = null,
    val refused: Refusal? = null,
    val message: String? = null,
    val delivery: Delivery? = null,
    val state: ItemState? = null,
    @SerialName("changed_at") val changedAt: String? = null,
    val cursor: String? = null,
    val changes: List<Change>? = null,
    val due: Int? = null,
    val done: Int? = null,
    @SerialName("as_of") val asOf: String? = null,
) {
    companion object {
        fun id(id: String) = Answer("ID", id = id)
        fun undone(id: String) = Answer("UNDONE", id = id)
        fun refused(r: Refusal, message: String, delivery: Delivery? = null) = Answer("REFUSED", refused = r, message = message, delivery = delivery)
        val unknown = Answer("UNKNOWN")
    }
}
