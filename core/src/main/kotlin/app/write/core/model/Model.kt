package app.write.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class ParaStyle { BODY, H1, H2, QUOTE, BULLET, NUMBERED }

/**
 * Inline formatting over [start, end) of a block's text. [color] (0xAARRGGBB, since 1.6) tints the text, e.g. a
 * speaker's name in a transcript read from a picture; older copies ignore it and show the style alone.
 */
@Serializable
data class Span(val start: Int, val end: Int, val style: SpanStyle, val color: Long? = null) {
    init { require(start in 0..end) { "bad span" } }
}

@Serializable
enum class SpanStyle { BOLD, ITALIC, UNDERLINE, STRIKE, HIGHLIGHT, CODE }

@Serializable
sealed interface Block {
    val id: String

    @Serializable @SerialName("p")
    data class Paragraph(override val id: String, val text: String, val style: ParaStyle = ParaStyle.BODY, val spans: List<Span> = emptyList()) : Block

    @Serializable @SerialName("check")
    data class Check(override val id: String, val text: String, val done: Boolean = false, val spans: List<Span> = emptyList()) : Block

    @Serializable @SerialName("table")
    data class Table(override val id: String, val rows: List<List<String>>, val header: Boolean = true) : Block

    @Serializable @SerialName("image")
    data class Image(override val id: String, val blob: String, val width: Int, val height: Int, val caption: String = "", /** Text recognised in the picture (OCR), for search and copying. */ val text: String = "") : Block

    @Serializable @SerialName("file")
    data class Attachment(override val id: String, val blob: String, val name: String, val mime: String, val size: Long) : Block

    /**
     * Handwriting or a drawing: vector strokes on a canvas of [width] × [height] units, so it stays sharp at any
     * zoom. [text] holds recognised text (from OCR) so handwriting is searchable.
     */
    @Serializable @SerialName("ink")
    data class Drawing(
        override val id: String, val width: Int = 1000, val height: Int = 600, val strokes: List<Stroke> = emptyList(), val paper: Paper = Paper.PLAIN, val text: String = "",
        /** 1.3 practice sheets: "mi" (米字格), "tian" (田字格), "copperplate", "italic"; with [model] the character or word to trace. */
        val guide: String = "", val model: String = "",
    ) : Block
}

@Serializable
enum class InkTool { PEN, PENCIL, MARKER, HIGHLIGHTER, CALLIGRAPHY }

/**
 * One stroke. [points] packs x, y (canvas units × 10) and pressure (0–1000) as consecutive ints, base64-encoded
 * little-endian shorts/ints via [StrokeCodec], so a page of handwriting stays a few kilobytes.
 */
@Serializable
data class Stroke(
    val tool: InkTool, val color: Long, val width: Float, val points: String,
    /** 1.3 brushes ("fountain", "ballpoint", "broadnib", "pointed", "brush", "quill", "watercolour"); drawn as [tool] by older copies. */
    val brush: String = "",
)

/**
 * A note's reminder at [at]. [also] (since 1.6) holds extra, earlier alerts, e.g. two days before an event found in a
 * scanned invite when [at] is two hours before it; older copies ignore them and keep the main one.
 */
@Serializable
data class Reminder(
    val at: Long, val repeat: Repeat = Repeat.NONE, val done: Boolean = false, val also: List<Long> = emptyList(),
    // ---- 1.6.2: the reminder sheet. Older copies ignore these and keep [at] and [also]. ----
    /** When the thing itself is (the event, the deadline); 0 means [at]. Alerts are counted back from it. */
    val due: Long = 0,
    /** Alerts, in minutes before [due] (0 = at the time). [at] and [also] are worked out from these. */
    val alerts: List<Int> = emptyList(),
    /** A date without a time: alerts come at 09:00 on their day. */
    val allDay: Boolean = false,
    /** "event", "personal", "work" or "" (none chosen). */
    val kind: String = "",
    /** 0 low, 1 medium, 2 high. */
    val priority: Int = 1,
    /** A note this reminder belongs with (e.g. the handwritten page it was read from), or null. */
    val link: String? = null,
    /** 1.6.4: its icon ("medicine", "water", "call", ...; "" none). */
    val icon: String = "",
) {
    /** The moment the reminder is about. */
    val dueAt: Long get() = if (due > 0) due else at

    /** A to-do with no time (typed into the to-do bar without one): listed, never alerted. */
    val untimed: Boolean get() = at >= UNTIMED

    companion object {
        /**
         * The time a to-do without one carries: 31 Dec 9999. Far in the future rather than in the past, because every
         * copy of Write (including ones before 1.6.3, which don't know about to-dos) ticks off reminders whose time has
         * passed; this way older copies just list it as far off and never alert.
         */
        const val UNTIMED = 253_402_214_400_000L

        /** A to-do with no time. */
        fun todo(priority: Int = 1): Reminder = Reminder(at = UNTIMED, priority = priority)

        /**
         * A reminder for [due] with [alerts] (minutes before): the latest alert becomes [at] and the others [also], which
         * is what the phone's and Windows' schedulers use (and what copies before 1.6.2 understand).
         */
        fun of(due: Long, alerts: List<Int>, repeat: Repeat = Repeat.NONE, allDay: Boolean = false, kind: String = "", priority: Int = 1, link: String? = null): Reminder {
            val offs = alerts.distinct().sorted().ifEmpty { listOf(0) }
            val times = offs.map { due - it * 60_000L }
            return Reminder(at = times.first(), repeat = repeat, also = times.drop(1), due = due, alerts = offs, allDay = allDay, kind = kind, priority = priority, link = link)
        }
    }
}

@Serializable
enum class Repeat { NONE, DAILY, WEEKDAYS, WEEKLY, MONTHLY, YEARLY }

@Serializable
data class Note(
    val id: String,
    val title: String = "",
    val blocks: List<Block> = emptyList(),
    val notebookId: String? = null,
    val tags: List<String> = emptyList(),
    val pinned: Boolean = false,
    val color: String? = null,
    val reminder: Reminder? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val trashedAt: Long? = null,
    /** 1.6.2: a reminder on its own (made in the Reminders tab): shown there, not among the notes. */
    val reminderOnly: Boolean = false,
    /** 1.6.4: a planner page for one day (its to-dos are the checks, its notes the paragraphs), or null. */
    val day: DayPage? = null,
    /** 1.6.4, with work and personal kept apart: "work", "personal", or "" (either). */
    val side: String = "",
) {
    val isTrashed get() = trashedAt != null

    /** Everything a person would read, as plain text: for search, previews and export. */
    fun plainText(): String = buildString {
        for (b in blocks) {
            val t = when (b) {
                is Block.Paragraph -> b.text
                is Block.Check -> b.text
                is Block.Table -> b.rows.joinToString("\n") { it.joinToString("\t") }
                is Block.Image -> listOf(b.caption, b.text).filter { it.isNotEmpty() }.joinToString("\n")
                is Block.Attachment -> b.name
                is Block.Drawing -> b.text
            }
            if (t.isNotEmpty()) { if (isNotEmpty()) append('\n'); append(t) }
        }
    }

    fun blobRefs(): Set<String> = blocks.mapNotNullTo(HashSet()) {
        when (it) { is Block.Image -> it.blob; is Block.Attachment -> it.blob; else -> null }
    }

    fun checklistProgress(): Pair<Int, Int>? {
        val checks = blocks.filterIsInstance<Block.Check>()
        return if (checks.isEmpty()) null else checks.count { it.done } to checks.size
    }
}

@Serializable
enum class Paper { PLAIN, LINED, GRID, DOTTED }

@Serializable
data class Notebook(
    val id: String,
    val name: String,
    val color: String = "#8A3329",
    /** Cover material: "leather", "cloth" or "art". */
    val cover: String = "leather",
    val paper: Paper = Paper.LINED,
    val order: Int = 0,
    val createdAt: Long,
    /** Last change, for sync. Older libraries didn't store it; their notebooks count as last changed when created. */
    val updatedAt: Long = createdAt,
    // ---- 1.3: the notebook studio. All optional; older copies of Write ignore them. ----
    /** Surface of the cover, e.g. "pebbled", "saffiano", "linen", "marbled". Empty: the material's first finish. */
    val finish: String = "",
    /** "none", "tonal", "gold", "white", "red". */
    val stitch: String = "tonal",
    /** Elastic band: "none", "black", "tonal", "red", "cream". */
    val band: String = "none",
    /** Title on the cover: "gold", "silver", "debossed" or "none". */
    val foil: String = "gold",
    val ribbon: Boolean = true,
    /** Paper by name (see the app's paper list): "ivory", "lined", "grid", "dot", "cornell", "kraft", "midnight"… Empty: [paper]. */
    val sheet: String = "",
    /** Page size: "A4", "A5", "B5", "Letter", "Square", "Endless". */
    val size: String = "A5",
    val landscape: Boolean = false,
    /** Typeface key for text written in this notebook, and its size in points. */
    val font: String = "",
    val fontSize: Int = 0,
    /** Reading: "pocket" (a diary in your hand), "spiral" (top-bound notepad) or "fill" (whole screen). */
    val book: String = "pocket",
    /** Book size on screen, 0.5–1 of the default. */
    val bookScale: Float = 1f,
    /** Spiral wire: "silver", "gold", "black", "white", "copper", "match". */
    val wire: String = "silver",
    /** Two-page spread binding: "stitched" leather or "rings". */
    val binding: String = "stitched",
    // ---- 1.6 ----
    /** Abstract covers: the pour's seed, so each notebook's pattern is its own; "Pour again" picks a new one. */
    val seed: Int = 0,
    /** A logo on the cover: a picture in the library (blob id, encrypted like any picture), or empty. */
    val logo: String = "",
    /** Where: "tl", "tc", "tr", "c", "bl", "bc", "br", "above" or "below" the title, or "spine". */
    val logoAt: String = "br",
    /** Size as a fraction of the cover's width. */
    val logoSize: Float = 0.22f,
    /** "print" (full colour), "gold", "silver", "deboss", "white" or "black". */
    val logoFinish: String = "print",
    // ---- 1.6.4 ----
    /** A planner: its day pages live in this notebook, with these trackers. Null for an ordinary notebook. */
    val planner: PlannerSetup? = null,
    /** With work and personal kept apart: "work", "personal", or "" (shown on both sides). */
    val side: String = "",
) {
    fun blobRefs(): Set<String> = if (logo.isEmpty()) emptySet() else setOf(logo)
}
