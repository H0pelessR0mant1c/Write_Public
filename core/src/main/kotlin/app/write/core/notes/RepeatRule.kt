package app.write.core.notes

import app.write.core.model.Reminder
import app.write.core.model.Repeat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * When a repeating reminder rings. Repeats are none, daily, weekdays, weekly, monthly or yearly; since 1.6.10 a weekly
 * one can ring on chosen days of the week ([days], kept beside the reminder in [ReminderExtras]).
 */
object RepeatRule {
    /** The next time after [t]. With [days] (weekly only), the next chosen day at the same time. */
    fun step(t: ZonedDateTime, repeat: Repeat, days: Set<DayOfWeek> = emptySet()): ZonedDateTime = when (repeat) {
        Repeat.DAILY -> t.plusDays(1)
        Repeat.WEEKDAYS -> { var n = t.plusDays(1); while (n.dayOfWeek == DayOfWeek.SATURDAY || n.dayOfWeek == DayOfWeek.SUNDAY) n = n.plusDays(1); n }
        Repeat.WEEKLY -> if (days.isEmpty()) t.plusWeeks(1) else { var n = t.plusDays(1); while (n.dayOfWeek !in days) n = n.plusDays(1); n }
        Repeat.MONTHLY -> t.plusMonths(1)
        Repeat.YEARLY -> t.plusYears(1)
        Repeat.NONE -> t
    }

    /** [t], or if it isn't on one of [days], the next one that is, at the same time ("starts on the next chosen day"). */
    fun firstOn(t: ZonedDateTime, days: Set<DayOfWeek>): ZonedDateTime {
        if (days.isEmpty()) return t
        var n = t; var guard = 0
        while (n.dayOfWeek !in days && guard++ < 7) n = n.plusDays(1)
        return n
    }

    /** The next time a repeating reminder rings after [now], moved along with its alerts; null for a one-time one. */
    fun next(r: Reminder, now: Long, zone: ZoneId = ZoneId.systemDefault(), days: Set<DayOfWeek> = emptySet()): Reminder? {
        if (r.repeat == Repeat.NONE) return null
        var t = Instant.ofEpochMilli(r.at).atZone(zone)
        var guard = 0
        while (t.toInstant().toEpochMilli() <= now && guard++ < 100_000) t = step(t, r.repeat, days)
        val shift = t.toInstant().toEpochMilli() - r.at
        return r.copy(at = t.toInstant().toEpochMilli(), done = false, due = if (r.due > 0) r.due + shift else 0, also = r.also.map { it + shift })
    }

    /** Whether [r] rings on [date]: a one-time reminder on its own day, a repeating one on every day its pattern lands on. */
    fun occursOn(r: Reminder, date: LocalDate, zone: ZoneId = ZoneId.systemDefault(), days: Set<DayOfWeek> = emptySet()): Boolean {
        val first = Instant.ofEpochMilli(r.dueAt).atZone(zone)
        if (r.repeat == Repeat.NONE) return first.toLocalDate() == date
        val d = date
        return when (r.repeat) {
            Repeat.DAILY -> true
            Repeat.WEEKDAYS -> d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY
            Repeat.WEEKLY -> if (days.isNotEmpty()) d.dayOfWeek in days else d.dayOfWeek == first.dayOfWeek
            Repeat.MONTHLY -> d.dayOfMonth == first.dayOfMonth
            Repeat.YEARLY -> d.dayOfMonth == first.dayOfMonth && d.month == first.month
            Repeat.NONE -> false
        }
    }

    val DAY_CODES = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
    fun dayOf(code: String): DayOfWeek? = DAY_CODES.indexOf(code.uppercase().take(3)).takeIf { it >= 0 }?.let { DayOfWeek.of(it + 1) }
}
