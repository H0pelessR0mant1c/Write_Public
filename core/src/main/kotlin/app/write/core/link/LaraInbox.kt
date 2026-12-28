package app.write.core.link

import app.write.core.Library
import app.write.core.model.Block
import app.write.core.model.Notebook
import app.write.core.model.Reminder
import app.write.core.model.Repeat
import app.write.core.notes.Planner
import app.write.core.notes.RepeatRule
import app.write.link.AddNote
import app.write.link.AddReminder
import app.write.link.AddTodo
import app.write.link.Answer
import app.write.link.Change
import app.write.link.Cursor
import app.write.link.Delivery
import app.write.link.ItemRef
import app.write.link.ItemState
import app.write.link.Refusal
import app.write.link.WriteLink
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Where the link keeps its own small state. On a phone: a file sealed with a key from the security chip. */
interface LinkStore {
    fun read(): String?
    fun write(text: String)
}

/** A reminder Lara set while Write was locked: the phone rings it anyway (its alarm is set straight away). */
data class LockedAlarm(val key: String, val at: Long, val title: String, val repeat: Repeat, val days: Set<DayOfWeek>)

/** One of Lara's items as the From Lara inbox shows it. */
data class InboxItem(val id: String, val kind: String, val title: String, val detail: String, val state: ItemState, val delivery: Delivery, val createdAt: Long)

/**
 * Write's side of the link to Lara (1.6.10): the seven tools of [WriteLink], what Lara added, and where each item
 * stands. Lara can add notes, to-dos and reminders, take back what she added while Boss hasn't changed it, and hear
 * how things stand; nothing else. Everything she adds is marked as hers and listed in From Lara, where Boss keeps or
 * undoes it.
 *
 * While Write is locked it can't open the library, so adds are queued (and still get their id at once) and filed the
 * next time it unlocks; a reminder among them rings anyway. The numbers of today's to-dos and reminders are kept when
 * Write locks, so today_counts can answer that day.
 *
 * The state here (queued requests, Lara's items, request ids, the kept numbers) is small and lives in a [LinkStore].
 */
class LaraInbox(
    private val store: LinkStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val json = WriteLink.json
    private var st: LinkState = store.read()?.let { runCatching { json.decodeFromString(LinkState.serializer(), it) }.getOrNull() } ?: LinkState()

    /** Called with each reminder queued while locked, so the platform can set its alarm now. */
    @Volatile var onLockedAlarm: (LockedAlarm) -> Unit = {}

    // ---- the tools ----

    /** One request from Lara (JSON text), with the library if Write is unlocked. Always answers, never throws. */
    @Synchronized fun handle(text: String, session: Library.Session?): String = WriteLink.answer(try {
        val req = WriteLink.parseRequest(text)
        if (limited(req.tool)) Answer.refused(Refusal.TOO_MANY, "Too many requests in the last hour; try again later.")
        else when (req.tool) {
            WriteLink.Tools.ADD_NOTE -> add(req.args, Kind.NOTE, session)
            WriteLink.Tools.ADD_TODO -> add(req.args, Kind.TODO, session)
            WriteLink.Tools.ADD_REMINDER -> add(req.args, Kind.REMINDER, session)
            WriteLink.Tools.UNDO_ITEM -> undo(json.decodeFromJsonElement(ItemRef.serializer(), req.args).id, session)
            WriteLink.Tools.DELIVERY_STATUS -> status(json.decodeFromJsonElement(ItemRef.serializer(), req.args).id, session)
            WriteLink.Tools.CHANGES_SINCE -> changes(json.decodeFromJsonElement(Cursor.serializer(), req.args).cursor, session)
            WriteLink.Tools.TODAY_COUNTS -> counts(session)
            else -> Answer.refused(Refusal.BAD_REQUEST, "Write doesn't have a tool called ${req.tool}.")
        }
    } catch (e: kotlinx.serialization.SerializationException) {
        Answer.refused(Refusal.BAD_REQUEST, "The request couldn't be read: ${e.message?.take(120)}")
    } catch (e: IllegalArgumentException) {
        Answer.refused(Refusal.BAD_REQUEST, "The request couldn't be read: ${e.message?.take(120)}")
    })

    private enum class Kind { NOTE, TODO, REMINDER }

    private fun add(args: JsonObject, kind: Kind, session: Library.Session?): Answer {
        val requestId: String
        val parsed: Parsed
        when (kind) {
            Kind.NOTE -> { val a = json.decodeFromJsonElement(AddNote.serializer(), args); requestId = a.requestId; parsed = Parsed(a.title.trim().ifEmpty { a.text.lineSequence().firstOrNull()?.take(60).orEmpty() }, a.text.trim(), null, null, Repeat.NONE, emptySet(), false, side(a.side)) }
            Kind.TODO -> { val a = json.decodeFromJsonElement(AddTodo.serializer(), args); requestId = a.requestId
                val day = a.day?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() ?: return Answer.refused(Refusal.BAD_DATE, "\"${a.day}\" isn't a date (YYYY-MM-DD).") }
                if (a.text.isBlank()) return Answer.refused(Refusal.BAD_REQUEST, "The to-do has no text.")
                parsed = Parsed(a.text.trim(), "", day ?: today(), null, Repeat.NONE, emptySet(), false, side(a.side)) }
            Kind.REMINDER -> { val a = json.decodeFromJsonElement(AddReminder.serializer(), args); requestId = a.requestId
                if (a.title.isBlank()) return Answer.refused(Refusal.BAD_REQUEST, "The reminder has no title.")
                parsed = parseReminder(a) ?: return Answer.refused(Refusal.BAD_DATE, "\"${a.at}\" isn't a date and time (YYYY-MM-DDTHH:MM, or YYYY-MM-DD).")
                parsed.error?.let { return it } }
        }
        if (requestId.isBlank() || requestId.length > 200) return Answer.refused(Refusal.BAD_REQUEST, "Every add needs a request_id.")
        // The same request again (a retry): the same answer, never a second copy; an id reused for something else: no.
        val hash = hash(kind.name, args.filterKeys { it != "request_id" }.toString())
        st.requests[requestId]?.let { seen ->
            if (seen.hash != hash) return Answer.refused(Refusal.REQUEST_ID_REUSED, "This request_id was already used for a different request.")
            val item = st.items[seen.id]
            return if (item?.undone == true) Answer.undone(seen.id) else Answer.id(seen.id)
        }
        val id = newId()
        val item = Item(id = id, kind = kind.name, requestId = requestId, createdAt = clock(), title = parsed.title, baseText = parsed.text,
            day = parsed.day?.toString(), at = parsed.at, repeat = parsed.repeat.name, days = parsed.days.map { it.value }, allDay = parsed.allDay, side = parsed.side)
        st.requests[requestId] = RequestSeen(id, hash)
        st.recent = st.recent + clock()     // only adds that go in count towards the hourly limit
        if (session == null) {
            // Locked: queued, filed at the next unlock. A reminder rings anyway; anything due today counts already.
            st.items[id] = item.copy(delivery = Delivery.QUEUED)
            if (kind == Kind.REMINDER && parsed.at != null) onLockedAlarm(LockedAlarm("lara-$id", parsed.at, parsed.title, parsed.repeat, parsed.days))
            if (dueToday(item)) st.kept?.let { k -> if (k.date == today().toString()) st.kept = k.copy(due = k.due + 1) }
        } else {
            st.items[id] = file(item, session)
        }
        save()
        return Answer.id(id)
    }

    private data class Parsed(val title: String, val text: String, val day: LocalDate?, val at: Long?, val repeat: Repeat, val days: Set<DayOfWeek>, val allDay: Boolean, val side: String, val error: Answer? = null)

    private fun parseReminder(a: AddReminder): Parsed? {
        val z = zone()
        val s = a.at.trim()
        val dateOnly = Regex("""\d{4}-\d{2}-\d{2}""").matches(s)
        var t = if (dateOnly) runCatching { LocalDate.parse(s).atTime(9, 0) }.getOrNull() ?: return null
            else runCatching { LocalDateTime.parse(s) }.getOrNull() ?: return null
        val rep = a.repeat
        val repeat = when (rep?.every?.trim()?.lowercase()) { null, "" -> Repeat.NONE; "day", "daily" -> Repeat.DAILY; "weekdays" -> Repeat.WEEKDAYS
            "week", "weekly" -> Repeat.WEEKLY; "month", "monthly" -> Repeat.MONTHLY; "year", "yearly" -> Repeat.YEARLY
            else -> return Parsed("", "", null, null, Repeat.NONE, emptySet(), false, "", Answer.refused(Refusal.BAD_REQUEST, "repeat.every must be day, weekdays, week, month or year.")) }
        val days = rep?.days.orEmpty().map { RepeatRule.dayOf(it) ?: return Parsed("", "", null, null, Repeat.NONE, emptySet(), false, "", Answer.refused(Refusal.BAD_REQUEST, "\"$it\" isn't a day (MON..SUN).")) }.toSet()
        if (days.isNotEmpty() && repeat != Repeat.WEEKLY) return Parsed("", "", null, null, Repeat.NONE, emptySet(), false, "", Answer.refused(Refusal.DAYS_NEED_WEEK, "\"days\" goes only with \"every\": \"week\"."))
        // Not on one of the chosen days: it starts on the next one that is.
        if (days.isNotEmpty()) t = RepeatRule.firstOn(t.atZone(z), days).toLocalDateTime()
        var at = t.atZone(z).toInstant().toEpochMilli()
        val now = clock()
        if (at <= now) {
            if (repeat != Repeat.NONE) at = RepeatRule.next(Reminder(at = at, repeat = repeat), now, z, days)!!.at
            else if (dateOnly && t.toLocalDate() == today()) at = now + 60_000   // today, no time, 09:00 gone: in a minute
            else return Parsed("", "", null, null, Repeat.NONE, emptySet(), false, "", Answer.refused(Refusal.BAD_DATE, "That time has already passed."))
        }
        return Parsed(a.title.trim(), "", Instant.ofEpochMilli(at).atZone(z).toLocalDate(), at, repeat, days, dateOnly, side(a.side))
    }

    /** Puts an item into the library: a note in From Lara, a to-do on the planner's day, or a reminder. */
    private fun file(item: Item, s: Library.Session): Item {
        val repo = s.notes
        return when (item.kind) {
            Kind.NOTE.name -> {
                val book = fromLaraBook(s)
                val n = repo.create(title = item.title, blocks = if (item.baseText.isEmpty()) emptyList() else item.baseText.split("\n").map { Block.Paragraph(app.write.core.crypto.Rng.id(), it) }, notebookId = book.id)
                val saved = if (item.side.isNotEmpty()) repo.update(n.copy(side = item.side)) else n
                item.copy(noteId = saved.id, bookId = book.id, delivery = Delivery.ON_PHONE, baseTitle = saved.title, baseText = saved.plainText(), filedAt = clock())
            }
            Kind.TODO.name -> {
                val planner = Planner(repo)
                val book = (if (item.side == "work") planner.book("work") else null) ?: planner.ensureBook("")
                val page = planner.addTodo(book.id, LocalDate.parse(item.day), item.title)
                val block = page.blocks.last { it is Block.Check } as Block.Check
                item.copy(noteId = page.id, blockId = block.id, bookId = book.id, delivery = Delivery.ON_PHONE, baseTitle = block.text, filedAt = clock())
            }
            else -> {
                val due = item.at ?: clock()
                val rem = Reminder.of(due, listOf(0), Repeat.valueOf(item.repeat), allDay = item.allDay, kind = item.side)
                val n = repo.create(title = item.title)
                repo.update(n.copy(reminder = rem, reminderOnly = true, side = item.side))
                if (item.days.isNotEmpty()) repo.reminderExtras.setDays(n.id, item.days.mapNotNull { runCatching { DayOfWeek.of(it) }.getOrNull() }.toSet(), due, zone())
                item.copy(noteId = n.id, delivery = Delivery.ON_PHONE, baseTitle = item.title, filedAt = clock())
            }
        }
    }

    private fun fromLaraBook(s: Library.Session): Notebook {
        st.bookId?.let { id -> s.notes.notebooks.value[id]?.let { return it } }
        val existing = s.notes.notebookList().firstOrNull { it.name == FROM_LARA && it.planner == null }
        val b = existing ?: s.notes.createNotebook(Notebook(id = "", name = FROM_LARA, color = "#8E5BB5", cover = "cloth", createdAt = 0))
        st.bookId = b.id
        return b
    }

    private fun undo(id: String, session: Library.Session?): Answer {
        val item = st.items[id] ?: return Answer.refused(Refusal.NOT_HERS, "That isn't one of Lara's items.")
        if (item.undone) return Answer.undone(id)
        if (item.delivery == Delivery.QUEUED) {
            // Still queued: it simply never goes in (and stops counting for today).
            st.items[id] = item.copy(undone = true, undoneBy = "lara", lastState = ItemState.UNDONE, seq = nextSeq(), changedAt = clock())
            if (dueToday(item)) st.kept?.let { k -> if (k.date == today().toString()) st.kept = k.copy(due = (k.due - 1).coerceAtLeast(0)) }
            save(); return Answer.undone(id)
        }
        val s = session ?: return Answer.refused(Refusal.LOCKED, "Write is locked, so it can't check whether Boss changed it. Try again once it's open.", item.delivery)
        val now = stateOf(item, s)
        if (now.state != ItemState.NEW) return Answer.refused(Refusal.CHANGED_BY_BOSS, "Boss has ${describe(now.state)} it, so it's Boss's now.")
        takeOut(item, s)
        st.items[id] = item.copy(undone = true, undoneBy = "lara", lastState = ItemState.UNDONE, seq = nextSeq(), changedAt = clock())
        save()
        return Answer.undone(id)
    }

    /** Takes an item out: a note or reminder to Recently deleted, a to-do off its day page. */
    private fun takeOut(item: Item, s: Library.Session) {
        val repo = s.notes
        val nid = item.noteId ?: return
        if (item.kind == Kind.TODO.name) {
            val page = findTodo(item, s)?.first ?: return
            repo.update(page.copy(blocks = page.blocks.filter { it.id != item.blockId }))
        } else repo.moveToTrash(nid)
    }

    private fun status(id: String, session: Library.Session?): Answer {
        val item = st.items[id] ?: return Answer.refused(Refusal.NOT_HERS, "That isn't one of Lara's items.")
        if (item.undone) return Answer("OK", id = id, delivery = item.delivery, state = ItemState.UNDONE, changedAt = stamp(item.changedAt))
        if (item.delivery == Delivery.QUEUED) return Answer("OK", id = id, delivery = Delivery.QUEUED, state = ItemState.NEW, changedAt = stamp(item.createdAt))
        val s = session ?: return Answer.refused(Refusal.LOCKED, "Write is locked; what Boss did with it can't be read until it's open.", item.delivery)
        val now = observe(item, s)
        save()
        return Answer("OK", id = id, delivery = item.delivery, state = now.lastState, changedAt = stamp(now.changedAt))
    }

    private fun changes(cursor: String, session: Library.Session?): Answer {
        val s = session ?: return Answer.refused(Refusal.LOCKED, "Write is locked; changes can be read once it's open.")
        for (item in st.items.values.toList()) if (!item.undone && item.delivery != Delivery.QUEUED) observe(item, s)
        save()
        val from = cursor.toLongOrNull() ?: 0L
        val out = st.items.values.filter { it.seq > from }.sortedBy { it.seq }.map { Change(it.id, it.lastState, it.lastDay, it.lastAt?.let(::stamp), stamp(it.changedAt)) }
        return Answer("OK", cursor = st.seq.toString(), changes = out)
    }

    private fun counts(session: Library.Session?): Answer {
        if (session == null) {
            val k = st.kept ?: return Answer.unknown
            if (k.date != today().toString()) return Answer.unknown
            return Answer("OK", due = k.due, done = k.done, asOf = stamp(k.at))
        }
        val (due, done) = countsNow(session)
        return Answer("OK", due = due, done = done, asOf = stamp(clock()))
    }

    /** To-dos due today (on the planner's day pages) and Lara's reminders that ring today, and how many are done. */
    private fun countsNow(s: Library.Session): Pair<Int, Int> {
        val day = today()
        val planner = Planner(s.notes)
        var due = 0; var done = 0
        for (b in s.notes.notebookList().filter { it.planner != null }) {
            val checks = planner.page(b.id, day)?.blocks?.filterIsInstance<Block.Check>().orEmpty()
            due += checks.size; done += checks.count { it.done }
        }
        for (item in st.items.values) {
            if (item.kind != Kind.REMINDER.name || item.undone) continue
            if (item.delivery == Delivery.QUEUED) { if (dueToday(item)) due++; continue }
            val n = item.noteId?.let { s.notes.get(it) }?.takeIf { !it.isTrashed } ?: continue
            val r = n.reminder ?: continue
            val days = s.notes.reminderExtras.daysFor(n, zone())
            if (!RepeatRule.occursOn(r, day, zone(), days) && !(r.done && r.repeat == Repeat.NONE && Instant.ofEpochMilli(r.dueAt).atZone(zone()).toLocalDate() == day)) continue
            due++
            if (if (r.repeat == Repeat.NONE) r.done else s.notes.reminderExtras.doneOn(n.id, day)) done++
        }
        return due to done
    }

    // ---- Write's side ----

    /** Write unlocked: file what was queued, in order. Returns how many went in. */
    @Synchronized fun fileQueued(s: Library.Session): Int {
        var n = 0
        for (item in st.items.values.filter { it.delivery == Delivery.QUEUED && !it.undone }.sortedBy { it.createdAt }) {
            st.items[item.id] = try { file(item, s) } catch (_: Exception) { continue }
            n++
        }
        st.kept = null
        if (n > 0) save()
        return n
    }

    /** Write is locking: keep today's numbers (for today_counts while locked) and whether titles may show. */
    @Synchronized fun keepCountsAtLock(s: Library.Session, titles: Boolean) {
        val (due, done) = countsNow(s)
        st.kept = Kept(today().toString(), due, done, clock())
        st.titles = titles
        save()
    }

    /** Whether reminder titles may show on the lock screen (kept from Settings at the last lock). */
    val titlesAllowed: Boolean get() = st.titles

    /** Lara's items for the From Lara inbox, newest first, with their current state. */
    @Synchronized fun items(s: Library.Session?): List<InboxItem> = st.items.values.sortedByDescending { it.createdAt }.map { item ->
        val cur = if (s != null && !item.undone && item.delivery != Delivery.QUEUED) observe(item, s) else item
        InboxItem(item.id, item.kind.lowercase(), item.title, detail(cur), cur.lastState, item.delivery, item.createdAt)
    }.also { save() }

    /** New items (not yet kept, changed or undone) waiting for Boss. */
    @Synchronized fun waiting(s: Library.Session?): Int = items(s).count { it.state == ItemState.NEW }

    /** Boss keeps it: it's Boss's now (Lara's undo is refused from here on). */
    @Synchronized fun keep(id: String) {
        val item = st.items[id] ?: return
        if (item.kept || item.undone) return
        st.items[id] = item.copy(kept = true)
        save()
    }

    /** Boss undoes it: taken out, and a retry of Lara's request gets UNDONE back. */
    @Synchronized fun undoByBoss(id: String, s: Library.Session) {
        val item = st.items[id] ?: return
        if (item.undone) return
        if (item.delivery != Delivery.QUEUED) takeOut(item, s)
        st.items[id] = item.copy(undone = true, undoneBy = "boss", lastState = ItemState.UNDONE, seq = nextSeq(), changedAt = clock())
        save()
    }

    /** Reminders queued while locked, still waiting: their alarms, for the platform to keep set. */
    @Synchronized fun lockedAlarms(): List<LockedAlarm> = st.items.values.filter { it.kind == Kind.REMINDER.name && it.delivery == Delivery.QUEUED && !it.undone && it.at != null }
        .map { LockedAlarm("lara-${it.id}", it.at!!, it.title, Repeat.valueOf(it.repeat), it.days.mapNotNull { d -> runCatching { DayOfWeek.of(d) }.getOrNull() }.toSet()) }

    // ---- states ----

    private data class Now(val state: ItemState, val day: String?, val at: Long?)

    /** Works out where an item stands now and records a change (with a new sequence number) if it moved on. */
    private fun observe(item: Item, s: Library.Session): Item {
        val now = stateOf(item, s)
        if (now.state == item.lastState && now.day == item.lastDay && now.at == item.lastAt) return item
        val next = item.copy(lastState = now.state, lastDay = now.day, lastAt = now.at, seq = nextSeq(), changedAt = clock())
        st.items[item.id] = next
        return next
    }

    private fun stateOf(item: Item, s: Library.Session): Now {
        if (item.undone) return Now(ItemState.UNDONE, null, null)
        val repo = s.notes
        val z = zone()
        when (item.kind) {
            Kind.TODO.name -> {
                val (page, block) = findTodo(item, s) ?: return Now(ItemState.DELETED, null, null)
                val day = page.day?.date
                return when {
                    block.done -> Now(ItemState.DONE, day.takeIf { it != item.day }, null)
                    day != item.day -> Now(ItemState.MOVED, day, null)
                    block.text != item.baseTitle -> Now(ItemState.EDITED, null, null)
                    item.kept -> Now(ItemState.KEPT, null, null)
                    else -> Now(ItemState.NEW, null, null)
                }
            }
            Kind.REMINDER.name -> {
                val n = item.noteId?.let { repo.get(it) }?.takeIf { !it.isTrashed } ?: return Now(ItemState.DELETED, null, null)
                val r = n.reminder ?: return Now(ItemState.DELETED, null, null)
                val repeat = Repeat.valueOf(item.repeat)
                val oneOffMoved = repeat == Repeat.NONE && r.dueAt != item.at
                // A repeating one moves on by itself each time; only its time of day or its repeat changing is a move.
                val timeOf = { at: Long -> Instant.ofEpochMilli(at).atZone(z).toLocalTime().withSecond(0).withNano(0) }
                val repeatMoved = repeat != Repeat.NONE && (r.repeat != repeat || item.at?.let { timeOf(it) != timeOf(r.dueAt) } == true)
                val doneToday = if (r.repeat == Repeat.NONE) r.done else repo.reminderExtras.doneOn(n.id, today())
                return when {
                    doneToday -> Now(ItemState.DONE, null, null)
                    oneOffMoved || repeatMoved -> Now(ItemState.MOVED, Instant.ofEpochMilli(r.dueAt).atZone(z).toLocalDate().toString(), r.dueAt)
                    n.title != item.baseTitle -> Now(ItemState.EDITED, null, null)
                    item.kept -> Now(ItemState.KEPT, null, null)
                    else -> Now(ItemState.NEW, null, null)
                }
            }
            else -> {
                val n = item.noteId?.let { repo.get(it) }?.takeIf { !it.isTrashed } ?: return Now(ItemState.DELETED, null, null)
                return when {
                    n.notebookId != item.bookId -> Now(ItemState.MOVED, null, null)
                    n.title != item.baseTitle || n.plainText() != item.baseText -> Now(ItemState.EDITED, null, null)
                    item.kept -> Now(ItemState.KEPT, null, null)
                    else -> Now(ItemState.NEW, null, null)
                }
            }
        }
    }

    /** A to-do's page and block, wherever it is now (it may have been moved to another day). */
    private fun findTodo(item: Item, s: Library.Session): Pair<app.write.core.model.Note, Block.Check>? {
        val repo = s.notes
        item.noteId?.let { repo.get(it) }?.takeIf { !it.isTrashed }?.let { p -> (p.blocks.firstOrNull { it.id == item.blockId } as? Block.Check)?.let { return p to it } }
        for (b in repo.notebookList().filter { it.planner != null }) for (p in repo.inNotebook(b.id)) {
            (p.blocks.firstOrNull { it.id == item.blockId } as? Block.Check)?.let { return p to it }
        }
        return null
    }

    private fun describe(st: ItemState) = when (st) { ItemState.KEPT -> "kept"; ItemState.EDITED -> "changed"; ItemState.MOVED -> "moved"; ItemState.DONE -> "ticked off"
        ItemState.DELETED -> "deleted"; ItemState.UNDONE -> "undone"; ItemState.NEW -> "seen" }

    private fun detail(item: Item): String = when (item.kind) {
        Kind.TODO.name -> "To-do · " + (item.lastDay ?: item.day)?.let { runCatching { LocalDate.parse(it).format(DAY) }.getOrNull() ?: it }.orEmpty()
        Kind.REMINDER.name -> "Reminder · " + (item.lastAt ?: item.at)?.let { Instant.ofEpochMilli(it).atZone(zone()).format(SHOW) }.orEmpty() +
            if (Repeat.valueOf(item.repeat) != Repeat.NONE) " · repeats" else ""
        else -> "Note · From Lara"
    }

    // ---- helpers ----

    private fun dueToday(item: Item): Boolean {
        val d = today()
        return when (item.kind) {
            Kind.TODO.name -> item.day == d.toString()
            Kind.REMINDER.name -> item.at?.let { at -> RepeatRule.occursOn(Reminder(at = at, repeat = Repeat.valueOf(item.repeat)), d, zone(), item.days.mapNotNull { runCatching { DayOfWeek.of(it) }.getOrNull() }.toSet()) } ?: false
            else -> false
        }
    }

    private fun limited(tool: String): Boolean {
        val now = clock()
        st.recent = st.recent.filter { now - it < HOUR }
        val adds = tool in setOf(WriteLink.Tools.ADD_NOTE, WriteLink.Tools.ADD_TODO, WriteLink.Tools.ADD_REMINDER)
        return adds && st.recent.size >= ADDS_PER_HOUR
    }

    private fun side(s: String) = s.trim().lowercase().takeIf { it == "work" || it == "personal" }.orEmpty()
    private fun today(): LocalDate = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate()
    private fun stamp(ms: Long): String = Instant.ofEpochMilli(ms).atZone(zone()).format(STAMP)
    private fun nextSeq(): Long { st.seq += 1; return st.seq }
    private fun newId(): String = "l" + app.write.core.crypto.Rng.id().take(16)
    private fun hash(vararg parts: String): String = MessageDigest.getInstance("SHA-256").digest(parts.joinToString("\u0000").toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    private fun save() = store.write(json.encodeToString(LinkState.serializer(), st))

    companion object {
        const val FROM_LARA = "From Lara"
        const val ADDS_PER_HOUR = 60
        private const val HOUR = 3_600_000L
        private val SHOW = DateTimeFormatter.ofPattern("d MMM, HH:mm")
        private val DAY = DateTimeFormatter.ofPattern("d MMM")
        private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
    }
}

@Serializable
internal data class Item(
    val id: String,
    val kind: String,
    val requestId: String,
    val createdAt: Long,
    val title: String,
    val baseText: String = "",
    val baseTitle: String = "",
    val day: String? = null,
    val at: Long? = null,
    val repeat: String = "NONE",
    val days: List<Int> = emptyList(),
    val allDay: Boolean = false,
    val side: String = "",
    val delivery: Delivery = Delivery.QUEUED,
    val noteId: String? = null,
    val blockId: String? = null,
    val bookId: String? = null,
    val filedAt: Long = 0,
    val kept: Boolean = false,
    val undone: Boolean = false,
    val undoneBy: String = "",
    val lastState: ItemState = ItemState.NEW,
    val lastDay: String? = null,
    val lastAt: Long? = null,
    val seq: Long = 0,
    val changedAt: Long = 0,
)

@Serializable internal data class RequestSeen(val id: String, val hash: String)
@Serializable internal data class Kept(val date: String, val due: Int, val done: Int, val at: Long)

@Serializable
internal data class LinkState(
    val items: MutableMap<String, Item> = LinkedHashMap(),
    val requests: MutableMap<String, RequestSeen> = LinkedHashMap(),
    var seq: Long = 0,
    var kept: Kept? = null,
    var bookId: String? = null,
    var titles: Boolean = true,
    var recent: List<Long> = emptyList(),
)
