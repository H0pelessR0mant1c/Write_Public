package app.write.core

import app.write.core.devices.Peer
import app.write.core.model.Block
import app.write.core.notes.HistoryPolicy
import app.write.core.notes.NoteVersion
import app.write.core.sync.SecureChannel
import app.write.core.sync.SyncEngine
import app.write.core.sync.SyncResult
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Note history across devices (1.6.9): every version either device kept reaches the other, nothing is dropped by a
 * merge, pictures in old versions travel too, and clearing or deleting for good on one device holds on the other.
 */
@Timeout(120)
class HistorySyncTest {
    @TempDir lateinit var dirA: Path
    @TempDir lateinit var dirB: Path
    private val pass = pw("cedar quill ledger")
    private val minute = 60_000L
    private val long = "Walked the ridge at dawn; the fog lifted over the valley by nine and the river shone."

    private class Pipe {
        private val q = java.util.concurrent.LinkedBlockingQueue<Int>()
        @Volatile var closed = false
        val input = object : java.io.InputStream() {
            override fun read(): Int {
                while (true) {
                    q.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS)?.let { return it }
                    if (closed && q.isEmpty()) return -1
                }
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                val first = read(); if (first < 0) return -1
                b[off] = first.toByte(); var n = 1
                while (n < len) { val x = q.poll() ?: break; b[off + n] = x.toByte(); n++ }
                return n
            }
            override fun close() { closed = true }
        }
        val output = object : java.io.OutputStream() {
            override fun write(b: Int) { if (closed) throw IOException("pipe closed"); q.put(b and 0xff) }
            override fun close() { closed = true }
        }
    }

    private val key = Random.nextBytes(32)

    private fun pair(a: Library.Session, b: Library.Session) {
        a.devices.savePeer(Peer(id = b.devices.me.value.id, name = "B", key = "k", pairedAt = 0))
        b.devices.savePeer(Peer(id = a.devices.me.value.id, name = "A", key = "k", pairedAt = 0))
    }

    /** One sync between [a] (starting it) and [b], each speaking the given protocol. */
    private fun sync(a: Library.Session, b: Library.Session, protoA: Int = 2, protoB: Int = 2): SyncResult {
        val ab = Pipe(); val ba = Pipe()
        val server = CompletableFuture.supplyAsync {
            val ch = SecureChannel.accept(ab.input, ba.output) { _, m -> key.takeIf(m) }
            SyncEngine(b, protocol = protoB).run(ch, b.devices.peer(a.devices.me.value.id)!!, initiator = false)
        }
        val ch = SecureChannel.connect(ba.input, ab.output, SecureChannel.MODE_SYNC, key)
        val r = SyncEngine(a, protocol = protoA).run(ch, a.devices.peer(b.devices.me.value.id)!!, initiator = true)
        server.get()
        return r
    }

    private fun texts(s: Library.Session, id: String) = s.notes.history.versions(id).map { it.note.plainText() }.toSet()
    private fun para(t: String) = listOf(Block.Paragraph("a", t))

    @Test fun `both devices' versions of one note end up on both, nothing lost`() {
        val clockA = FakeClock(); val clockB = FakeClock(1_700_000_000_500L)
        Library(dirA, clockA).create(pass, FAST).use { a -> Library(dirB, clockB).create(pass, FAST).use { b ->
            pair(a, b)
            val n = a.notes.create("Trip", para("$long v1"))
            sync(a, b)
            // Edited on A twice, and on B twice, far enough apart to keep versions on each.
            clockA.advance(6 * minute); a.notes.update(a.notes.get(n.id)!!.copy(blocks = para("$long A2")))
            clockA.advance(6 * minute); a.notes.update(a.notes.get(n.id)!!.copy(blocks = para("$long A3")))
            clockB.advance(7 * minute); b.notes.update(b.notes.get(n.id)!!.copy(blocks = para("$long B2")))
            clockB.advance(7 * minute); b.notes.update(b.notes.get(n.id)!!.copy(blocks = para("$long B3")))
            val beforeA = texts(a, n.id); val beforeB = texts(b, n.id)
            assertTrue(beforeA.isNotEmpty() && beforeB.isNotEmpty())
            sync(a, b)
            // The newer edit (B's) is the note on both; A's last text became a version ("before a sync replaced it").
            assertTrue(a.notes.get(n.id)!!.plainText().endsWith("B3"))
            sync(a, b)   // and that version reaches B too
            val all = beforeA + beforeB + "$long A3"
            for (s in listOf(a, b)) assertTrue(texts(s, n.id).containsAll(all), "missing on one device: ${all - texts(s, n.id)}")
            assertEquals(texts(a, n.id), texts(b, n.id))
            // Each version says which device kept it.
            val aId = a.devices.me.value.id; val bId = b.devices.me.value.id
            assertTrue(b.notes.history.versions(n.id).any { it.device == aId } && b.notes.history.versions(n.id).any { it.device == bId })
            // Each content kept once, however many syncs.
            repeat(3) { sync(a, b); sync(b, a) }
            for (s in listOf(a, b)) assertEquals(s.notes.history.versions(n.id).size, texts(s, n.id).size)
            assertEquals(a.notes.history.versions(n.id).map { it.at }, b.notes.history.versions(n.id).map { it.at }, "both agree on when each was kept")
        } }
    }

    @Test fun `the version kept before a sync replaced a note reaches the device that sent it`() {
        val clockA = FakeClock(); val clockB = FakeClock()
        Library(dirA, clockA).create(pass, FAST).use { a -> Library(dirB, clockB).create(pass, FAST).use { b ->
            pair(a, b)
            val n = a.notes.create("Plan", para(long))
            sync(a, b)
            clockB.advance(minute); b.notes.update(b.notes.get(n.id)!!.copy(blocks = para("$long, written on B")))
            clockA.advance(2 * minute); a.notes.update(a.notes.get(n.id)!!.copy(blocks = para("")))   // wiped on A, later
            sync(a, b)
            // B's text was replaced by A's wipe: B kept it as a version, and it's on A now as well.
            sync(a, b)
            for (s in listOf(a, b)) assertTrue("$long, written on B" in texts(s, n.id), "B's text lost on one device")
            assertTrue(b.notes.history.versions(n.id).any { it.why == "Before a sync replaced it" })
        } }
    }

    @Test fun `pictures in earlier versions travel with them`() {
        val clock = FakeClock()
        Library(dirA, clock).create(pass, FAST).use { a -> Library(dirB, clock).create(pass, FAST).use { b ->
            pair(a, b)
            val pic = Random.nextBytes(50_000)
            val blob = a.notes.putBlob(pic)
            val n = a.notes.create("Garden", listOf(Block.Paragraph("a", long), Block.Image("i", blob, 10, 10)))
            clock.advance(minute)
            // The picture is taken out before B ever saw the note; only the version still has it.
            a.notes.update(a.notes.get(n.id)!!.copy(blocks = para(long)))
            sync(a, b)
            val v = b.notes.history.versions(n.id).single { it.note.blocks.any { it is Block.Image } }
            val img = v.note.blocks.filterIsInstance<Block.Image>().single()
            assertContentEquals(pic, assertNotNull(b.notes.getBlob(img.blob)), "the version's picture arrived")
            // Restoring it on B brings the picture back.
            val back = assertNotNull(b.notes.restoreVersion(n.id, v.at))
            assertContentEquals(pic, b.notes.getBlob(back.blocks.filterIsInstance<Block.Image>().single().blob))
        } }
    }

    @Test fun `a note deleted for good takes its history with it on both devices`() {
        val clock = FakeClock()
        Library(dirA, clock).create(pass, FAST).use { a -> Library(dirB, clock).create(pass, FAST).use { b ->
            pair(a, b)
            val n = a.notes.create("Old", para(long))
            clock.advance(minute); a.notes.update(a.notes.get(n.id)!!.copy(blocks = para("")))
            sync(a, b)
            assertTrue(b.notes.history.versions(n.id).isNotEmpty())
            a.notes.moveToTrash(n.id); a.notes.purge(n.id)
            sync(a, b)
            assertTrue(b.notes.history.versions(n.id).isEmpty(), "history of a deleted note left on B")
            // And B never sends it back.
            sync(b, a); sync(a, b)
            assertTrue(a.notes.history.versions(n.id).isEmpty())
        } }
    }

    @Test fun `clearing history on one device clears it on the other, and nothing cleared comes back`() {
        val clock = FakeClock()
        Library(dirA, clock).create(pass, FAST).use { a -> Library(dirB, clock).create(pass, FAST).use { b ->
            pair(a, b)
            val n = a.notes.create("Diary", para(long))
            clock.advance(minute); a.notes.update(a.notes.get(n.id)!!.copy(blocks = para("")))
            sync(a, b)
            assertTrue(b.notes.history.versions(n.id).isNotEmpty())
            clock.advance(minute); a.notes.history.clear()
            sync(b, a)   // B starts it: it would offer its versions back; A must not take them
            assertTrue(a.notes.history.versions(n.id).isEmpty(), "cleared versions came back")
            assertTrue(b.notes.history.versions(n.id).isEmpty(), "B didn't clear")
            // Versions made after the clear are kept and synced as usual.
            clock.advance(minute); b.notes.update(b.notes.get(n.id)!!.copy(blocks = para("$long, after")))
            clock.advance(6 * minute); b.notes.update(b.notes.get(n.id)!!.copy(blocks = para("")))
            sync(a, b)
            assertTrue("$long, after" in texts(a, n.id))
        } }
    }

    @Test fun `each device keeps history by its own settings, and a merge never trims the other's`() {
        val clockA = FakeClock(); val clockB = FakeClock()
        Library(dirA, clockA).create(pass, FAST).use { a -> Library(dirB, clockB).create(pass, FAST).use { b ->
            pair(a, b)
            a.notes.history.policy = HistoryPolicy(keepAll = true)
            b.notes.history.policy = HistoryPolicy(days = 1)
            val n = a.notes.create("Log", para("$long 0"))
            for (i in 1..4) { clockA.advance(2 * 24 * 60 * minute); a.notes.update(a.notes.get(n.id)!!.copy(blocks = para("$long $i"))) }
            val onA = texts(a, n.id)
            assertEquals(4, onA.size)
            clockB.now = clockA.now
            sync(a, b); sync(b, a); sync(a, b)
            assertEquals(onA, texts(a, n.id), "A keeps everything, whatever B keeps")
            // B keeps a day back from the note's last change: only the last version.
            assertEquals(setOf("$long 3"), texts(b, n.id))
        } }
    }

    @Test fun `an older device (protocol 1) gets no history and still syncs notes`() {
        val clock = FakeClock()
        Library(dirA, clock).create(pass, FAST).use { a -> Library(dirB, clock).create(pass, FAST).use { b ->
            pair(a, b)
            val n = a.notes.create("Mixed", para(long))
            clock.advance(minute); a.notes.update(a.notes.get(n.id)!!.copy(blocks = para("$long edited")))
            val r = sync(a, b, protoA = 2, protoB = 1)
            assertTrue(b.notes.get(n.id)!!.plainText().endsWith("edited"))
            assertTrue(b.notes.history.versions(n.id).isEmpty(), "history sent to an old device")
            assertEquals(1, r.sent)
            // Nothing re-sent on later syncs.
            assertEquals("Already up to date", sync(a, b, 2, 1).describe())
            assertEquals("Already up to date", sync(b, a, 1, 2).describe())
        } }
    }

    @Test fun `a merge cut short and done again adds nothing twice and loses nothing`() {
        val clock = FakeClock()
        Library(dirA, clock).create(pass, FAST).use { a ->
            val n = a.notes.create("Notes", para("$long 0"))
            for (i in 1..3) { clock.advance(6 * minute); a.notes.update(a.notes.get(n.id)!!.copy(blocks = para("$long $i"))) }
            val mine = a.notes.history.exportVersions(n.id)
            val other = (1..4).map { NoteVersion(clock.now - it * minute, a.notes.get(n.id)!!.copy(blocks = para("other $it"))) }
            a.notes.history.merge(n.id, other.take(2), a.notes.get(n.id)!!.updatedAt)   // the connection dropped here
            a.notes.history.merge(n.id, other, a.notes.get(n.id)!!.updatedAt)           // the next sync
            a.notes.history.merge(n.id, other, a.notes.get(n.id)!!.updatedAt)
            val now = a.notes.history.versions(n.id)
            assertEquals(mine.size + 4, now.size)
            assertTrue(now.map { it.note.plainText() }.containsAll(mine.map { it.note.plainText() } + other.map { it.note.plainText() }))
        }
    }
}
