package app.write.core.model

import kotlinx.serialization.Serializable

/**
 * 1.6.4: one day in the planner. The page itself is an ordinary note in a planner notebook, so it syncs, searches,
 * backs up and reads like a book; its to-dos are the note's checks and its notes the paragraphs. This holds what
 * the trackers recorded that day.
 */
@Serializable
data class DayPage(
    /** The day, as yyyy-MM-dd. */
    val date: String,
    /** Tracker id → what was recorded (see [TrackerKind] for how each kind writes its value). */
    val values: Map<String, String> = emptyMap(),
    /** Amounts for money trackers (spending, income, savings). */
    val money: List<MoneyEntry> = emptyList(),
)

/** An amount on a day: [cents] in the planner's currency, e.g. 1420 for £14.20. */
@Serializable
data class MoneyEntry(val id: String, val tracker: String, val what: String, val cents: Long, val category: String = "", val scanned: Boolean = false)

/**
 * What a tracker records, and how its value is written in [DayPage.values]:
 * MOOD "1"–"5" (awful … great); WATER millilitres; NUMBER, HOURS, MINUTES and SCALE a number; YESNO "1" when yes;
 * TEXT the text; CHECKS the indexes of [Tracker.options] ticked, e.g. "0,2"; CHIPS the option picked;
 * CYCLE "1" on a period day; MONEY uses [DayPage.money] instead.
 */
@Serializable
enum class TrackerKind { MOOD, WATER, NUMBER, HOURS, MINUTES, YESNO, SCALE, TEXT, MONEY, CHECKS, CHIPS, CYCLE }

@Serializable
data class Tracker(
    val id: String,
    val name: String,
    val kind: TrackerKind,
    /** Shown after the number ("kg", "pages", "steps"). */
    val unit: String = "",
    /** A daily goal, 0 for none. */
    val goal: Double = 0.0,
    /** Kept out of sharing, widgets and the lock screen. */
    val private: Boolean = false,
    /** CHECKS: the items (e.g. "Vitamin D · morning"); CHIPS: the choices. */
    val options: List<String> = emptyList(),
    // ---- 1.6.6 ----
    /** A daily limit to keep under (caffeine, alcohol, screen time), 0 for none. MONEY: the budget, per [unit] ("day", "week", "month"). */
    val limit: Double = 0.0,
    /** CHECKS: a time for each item ("08:00"), or "" (taken any time). */
    val times: List<String> = emptyList(),
)

/** A planner notebook's settings: its trackers, in order, and how water is counted. */
@Serializable
data class PlannerSetup(
    val trackers: List<Tracker> = emptyList(),
    /** "glass", "bottle", "tumbler" or "mug". */
    val vessel: String = "glass",
    /** Millilitres a day. */
    val waterGoal: Int = 2000,
    val currency: String = "£",
    // ---- 1.6.6 ----
    /** The day's sections in the order you chose: "schedule", "top", "todos", "notes", "trackers". */
    val sections: List<String> = DEFAULT_SECTIONS,
    /** Sections you've hidden. */
    val hidden: Set<String> = emptySet(),
) {
    /** The sections to show, in order (any new section joins at the end). */
    fun shownSections(): List<String> = (sections + DEFAULT_SECTIONS).distinct().filter { it in DEFAULT_SECTIONS && it !in hidden }

    companion object { val DEFAULT_SECTIONS = listOf("schedule", "top", "todos", "notes", "trackers") }
}

/** Everything people keep track of, by group, for "Edit trackers". Ids are stable so values stay with them. */
object TrackerCatalogue {
    private fun t(id: String, name: String, kind: TrackerKind, unit: String = "", private: Boolean = false, options: List<String> = emptyList(), goal: Double = 0.0) =
        Tracker(id, name, kind, unit, goal, private, options)

    val groups: List<Pair<String, List<Tracker>>> = listOf(
        "Body" to listOf(
            t("mood", "Mood", TrackerKind.MOOD), t("sleep", "Sleep", TrackerKind.HOURS), t("water", "Water", TrackerKind.WATER),
            t("steps", "Steps", TrackerKind.NUMBER, "steps", goal = 8000.0), t("workout", "Workout", TrackerKind.CHIPS, options = listOf("Walk", "Run", "Gym", "Yoga", "Swim", "Cycle")),
            t("weight", "Weight", TrackerKind.NUMBER, "kg"), t("meals", "Meals", TrackerKind.TEXT),
            t("meds", "Medication", TrackerKind.CHECKS, private = true, options = listOf("Morning", "Evening")),
            t("cycle", "Cycle", TrackerKind.CYCLE, private = true),
            t("symptoms", "Symptoms", TrackerKind.CHIPS, private = true, options = listOf("Headache", "Tired", "Cramps", "Cold", "Sore")),
            t("caffeine", "Caffeine", TrackerKind.NUMBER, "cups"), t("alcohol", "Alcohol", TrackerKind.NUMBER, "drinks", private = true),
        ),
        "Mind" to listOf(
            t("energy", "Energy", TrackerKind.SCALE), t("stress", "Stress", TrackerKind.SCALE), t("gratitude", "Gratitude", TrackerKind.TEXT),
            t("journal", "Journal", TrackerKind.TEXT), t("meditate", "Meditation", TrackerKind.MINUTES), t("screen", "Screen time", TrackerKind.HOURS),
        ),
        "Money" to listOf(
            t("spend", "Spending", TrackerKind.MONEY, private = true), t("income", "Income", TrackerKind.MONEY, private = true),
            t("save", "Savings", TrackerKind.MONEY, private = true), t("bills", "Bills due", TrackerKind.CHECKS, options = listOf("Rent", "Phone", "Energy")),
        ),
        "Growth" to listOf(
            t("reading", "Reading", TrackerKind.NUMBER, "pages", goal = 30.0), t("learn", "Learning", TrackerKind.MINUTES),
            t("practice", "Practice", TrackerKind.MINUTES), t("language", "Language", TrackerKind.MINUTES),
        ),
        "Home and life" to listOf(
            t("chores", "Chores", TrackerKind.CHECKS, options = listOf("Dishes", "Laundry", "Tidy")), t("plants", "Plants watered", TrackerKind.YESNO),
            t("pet", "Pet care", TrackerKind.CHECKS, options = listOf("Fed", "Walked")), t("groceries", "Groceries", TrackerKind.TEXT),
            t("social", "Saw friends", TrackerKind.YESNO),
        ),
        "Work" to listOf(
            t("focus", "Focus hours", TrackerKind.HOURS), t("meetings", "Meetings", TrackerKind.NUMBER), t("wins", "Wins", TrackerKind.TEXT),
        ),
    )

    val all: Map<String, Tracker> = groups.flatMap { it.second }.associateBy { it.id }

    /** What a new planner starts with: personal, or work when work and personal are kept apart. */
    fun starters(side: String): List<Tracker> =
        (if (side == "work") listOf("focus", "meetings", "wins", "screen") else listOf("mood", "water", "sleep", "steps", "spend", "reading", "meds", "gratitude"))
            .mapNotNull { all[it] }
}
