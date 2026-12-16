package app.write.core.notes

import app.write.core.model.Repeat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/**
 * Reads a reminder typed in plain words, e.g. "call Sam fri 9am", "renew parking permit tomorrow 13:30",
 * "bins every monday 7pm", "dentist 24 dec at 10". Runs on the device; nothing is sent anywhere.
 *
 * The words that set the time are taken out and what's left is the reminder's title. If no time of day is given,
 * 09:00 is used; if no day is given, the next time that hour comes round.
 */
object QuickReminder {
    data class Parsed(val title: String, val at: ZonedDateTime?, val repeat: Repeat,
        /** A time of day (or "in 2 hours") was named, not just a day: in the planner that makes it an event. */
        val timed: Boolean = false)

    private val days = mapOf(
        "mon" to DayOfWeek.MONDAY, "monday" to DayOfWeek.MONDAY, "tue" to DayOfWeek.TUESDAY, "tues" to DayOfWeek.TUESDAY, "tuesday" to DayOfWeek.TUESDAY,
        "wed" to DayOfWeek.WEDNESDAY, "weds" to DayOfWeek.WEDNESDAY, "wednesday" to DayOfWeek.WEDNESDAY, "thu" to DayOfWeek.THURSDAY, "thur" to DayOfWeek.THURSDAY,
        "thurs" to DayOfWeek.THURSDAY, "thursday" to DayOfWeek.THURSDAY, "fri" to DayOfWeek.FRIDAY, "friday" to DayOfWeek.FRIDAY,
        "sat" to DayOfWeek.SATURDAY, "saturday" to DayOfWeek.SATURDAY, "sun" to DayOfWeek.SUNDAY, "sunday" to DayOfWeek.SUNDAY,
    )
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val parts = mapOf("morning" to LocalTime.of(9, 0), "noon" to LocalTime.of(12, 0), "midday" to LocalTime.of(12, 0),
        "afternoon" to LocalTime.of(15, 0), "evening" to LocalTime.of(18, 0), "tonight" to LocalTime.of(20, 0), "night" to LocalTime.of(20, 0))
    private val filler = setOf("remind", "me", "to", "at", "on", "by", "the", "this", "next", "in", "every", "each")

    fun parse(input: String, now: ZonedDateTime): Parsed {
        val raw = input.trim().replace(Regex("\\s+"), " ")
        val words = raw.split(' ').toMutableList()
        val used = BooleanArray(words.size)
        fun w(i: Int) = words.getOrNull(i)?.lowercase()?.trim(',', '.', '!', '?') ?: ""
        var date: LocalDate? = null
        var time: LocalTime? = null
        var repeat = Repeat.NONE
        var weekday: DayOfWeek? = null
        var relative: java.time.Duration? = null

        var i = 0
        while (i < words.size) {
            val x = w(i)
            when {
                x == "today" -> { date = now.toLocalDate(); used[i] = true }
                x == "tomorrow" || x == "tmrw" || x == "tmr" -> { date = now.toLocalDate().plusDays(1); used[i] = true }
                x in parts && !(x == "night" && i > 0 && w(i - 1) !in setOf("at", "tonight", "tomorrow")) -> {
                    if (time == null) time = parts[x]
                    if (x == "tonight" && date == null) date = now.toLocalDate()
                    used[i] = true
                }
                x == "daily" -> { repeat = Repeat.DAILY; used[i] = true }
                x == "weekdays" -> { repeat = Repeat.WEEKDAYS; used[i] = true }
                x == "weekly" -> { repeat = Repeat.WEEKLY; used[i] = true }
                x == "monthly" -> { repeat = Repeat.MONTHLY; used[i] = true }
                x == "yearly" || x == "annually" -> { repeat = Repeat.YEARLY; used[i] = true }
                (x == "every" || x == "each") && i + 1 < words.size -> {
                    val y = w(i + 1)
                    val r = when {
                        y == "day" || y == "morning" || y == "evening" || y == "night" -> Repeat.DAILY
                        y == "weekday" || y == "weekdays" -> Repeat.WEEKDAYS
                        y == "week" || y in days -> Repeat.WEEKLY
                        y == "month" -> Repeat.MONTHLY
                        y == "year" -> Repeat.YEARLY
                        else -> null
                    }
                    if (r != null) {
                        repeat = r; used[i] = true
                        if (y in days) weekday = days[y]
                        if (y in parts) time = parts[y]
                        used[i + 1] = true; i++
                    }
                }
                x in days -> { weekday = days[x]; used[i] = true; if (i > 0 && w(i - 1) in setOf("on", "next", "this")) used[i - 1] = true }
                x == "in" && i + 2 < words.size && w(i + 1).toLongOrNull() != null -> {
                    val n = w(i + 1).toLong().coerceIn(1, 100_000)
                    val unit = w(i + 2)
                    val d = when {
                        unit.startsWith("min") -> java.time.Duration.ofMinutes(n)
                        unit.startsWith("h") -> java.time.Duration.ofHours(n)
                        unit.startsWith("day") -> java.time.Duration.ofDays(n)
                        unit.startsWith("week") -> java.time.Duration.ofDays(7 * n)
                        else -> null
                    }
                    if (d != null) { relative = d; used[i] = true; used[i + 1] = true; used[i + 2] = true; i += 2 }
                }
                else -> {
                    clock(x, if (i + 1 < words.size) w(i + 1) else "")?.let { (t, both) ->
                        time = t; used[i] = true; if (both) { used[i + 1] = true; i++ }
                    } ?: dayMonth(x, if (i + 1 < words.size) w(i + 1) else "", now)?.let { (d, both) ->
                        date = d; used[i] = true; if (both) { used[i + 1] = true; i++ }
                    } ?: isoDate(x)?.let { d -> date = d; used[i] = true }
                }
            }
            i++
        }

        // Words like "at", "on", "every" are dropped when they sit next to a time word.
        for (k in words.indices) if (!used[k] && w(k) in filler) {
            val near = (k + 1 < words.size && used[k + 1]) || (k == 0 && w(k) == "remind") || (k <= 2 && w(0) == "remind" && w(k) in setOf("me", "to"))
            if (near) used[k] = true
        }
        val title = words.filterIndexed { k, _ -> !used[k] }.joinToString(" ").trim().trim(',', '-').trim()
            .replaceFirstChar { it.uppercase() }

        val zone: ZoneId = now.zone
        val at: ZonedDateTime? = when {
            relative != null -> now.plus(relative).withSecond(0).withNano(0)
            date == null && weekday == null && time == null && repeat == Repeat.NONE -> null
            else -> {
                val t = time ?: LocalTime.of(9, 0)
                var d = date ?: weekday?.let { now.toLocalDate().with(TemporalAdjusters.nextOrSame(it)) } ?: now.toLocalDate()
                var z = ZonedDateTime.of(d, t, zone)
                if (!z.isAfter(now)) {
                    d = when {
                        date != null && repeat == Repeat.NONE && date != now.toLocalDate() -> d     // a date in the past stays (flagged by the UI)
                        weekday != null -> d.plusWeeks(1)
                        date != null && d.isBefore(now.toLocalDate()) && d.year == now.year -> d.plusYears(1)
                        else -> d.plusDays(1)
                    }
                    z = ZonedDateTime.of(d, t, zone)
                }
                z
            }
        }
        return Parsed(title.ifBlank { "Reminder" }, at, repeat, timed = time != null || relative != null)
    }

    /** "9", "9am", "9:30", "21:30", "9.30pm", "9 am", "noon" … Returns the time and whether the next word was used ("9 am"). */
    private fun clock(x: String, next: String): Pair<LocalTime, Boolean>? {
        val m = Regex("^(\\d{1,2})(?:[:.](\\d{2}))?(am|pm|a|p|h)?$").matchEntire(x) ?: return null
        var h = m.groupValues[1].toInt(); val min = m.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 0
        var suffix = m.groupValues[3]
        var both = false
        if (suffix.isEmpty() && (next == "am" || next == "pm")) { suffix = next; both = true }
        // A bare number counts as a time only with ":" (9:30) or am/pm; "call 3 people" stays text.
        if (suffix.isEmpty() && m.groupValues[2].isEmpty()) return null
        if (min > 59) return null
        when (suffix) {
            "am", "a" -> { if (h !in 1..12) return null; if (h == 12) h = 0 }
            "pm", "p" -> { if (h !in 1..12) return null; if (h != 12) h += 12 }
            else -> if (h > 23) return null
        }
        return LocalTime.of(h, min) to both
    }

    /** "24 dec", "dec 24", "24/12" (day first). */
    private fun dayMonth(x: String, next: String, now: ZonedDateTime): Pair<LocalDate, Boolean>? {
        fun month(s: String) = months.indexOfFirst { s.startsWith(it) && s.length <= 9 }.takeIf { it >= 0 }?.plus(1)
        fun build(d: Int, mo: Int): LocalDate? = runCatching { LocalDate.of(now.year, mo, d) }.getOrNull()
            ?.let { if (it.isBefore(now.toLocalDate())) it.plusYears(1) else it }
        x.removeSuffix("st").removeSuffix("nd").removeSuffix("rd").removeSuffix("th").toIntOrNull()?.let { d ->
            if (d in 1..31) month(next)?.let { mo -> return build(d, mo)?.let { it to true } }
        }
        month(x)?.let { mo -> next.removeSuffix("st").removeSuffix("nd").removeSuffix("rd").removeSuffix("th").toIntOrNull()?.takeIf { it in 1..31 }?.let { d -> return build(d, mo)?.let { it to true } } }
        Regex("^(\\d{1,2})/(\\d{1,2})$").matchEntire(x)?.let { m -> return build(m.groupValues[1].toInt(), m.groupValues[2].toInt().takeIf { it in 1..12 } ?: return null)?.let { it to false } }
        return null
    }

    private fun isoDate(x: String): LocalDate? = Regex("^\\d{4}-\\d{2}-\\d{2}$").matchEntire(x)?.let { runCatching { LocalDate.parse(x) }.getOrNull() }
}
