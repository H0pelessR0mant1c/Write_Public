package app.write.core

import app.write.core.model.Block
import app.write.core.sync.HandshakeException
import app.write.core.sync.PairingCode
import app.write.core.sync.SecureChannel
import app.write.core.sync.SyncService
import app.write.core.vault.VaultItem
import app.write.core.vault.VaultKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.net.InetAddress
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import kotlin.random.Random
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Timeout(120)
class SyncTest {
    @TempDir lateinit var dirA: Path
    @TempDir lateinit var dirB: Path
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pass = pw("iron ledger satchel")

    @AfterEach fun tearDown() = scope.cancel()

    /**
     * An in-memory byte pipe. Unlike java.io.Piped*Stream it doesn't fail ("Read end dead") when the thread that last
     * read has finished, which made this test flaky on CI.
     */
    private class Pipe {
        private val q = java.util.concurrent.LinkedBlockingQueue<Int>()
        @Volatile private var closed = false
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

    private fun pipePair(): Pair<Pair<java.io.InputStream, java.io.OutputStream>, Pair<java.io.InputStream, java.io.OutputStream>> {
        val ab = Pipe(); val ba = Pipe()
        return (ba.input to ab.output) to (ab.input to ba.output)
    }

    @Test fun `channel works with the same key and refuses a different one`() {
        val key = Random.nextBytes(32)
        val (a, b) = pipePair()
        val server = CompletableFuture.supplyAsync { SecureChannel.accept(b.first, b.second) { _, m -> key.takeIf(m) } }
        val c = SecureChannel.connect(a.first, a.second, SecureChannel.MODE_SYNC, key)
        val s = server.get()
        assertEquals(c.safetyCode, s.safetyCode)
        c.send("hello".toByteArray()); assertEquals("hello", String(s.receive()))
        s.send(ByteArray(100_000) { 7 }); assertEquals(100_000, c.receive().size)

        val (a2, b2) = pipePair()
        val server2 = CompletableFuture.supplyAsync { runCatching { SecureChannel.accept(b2.first, b2.second) { _, _ -> key } }.also { b2.second.close() } }
        assertThrows<HandshakeException> { SecureChannel.connect(a2.first, a2.second, SecureChannel.MODE_SYNC, Random.nextBytes(32)) }
        assertTrue(server2.get().isFailure)

        val (a3, b3) = pipePair()
        CompletableFuture.runAsync { try { SecureChannel.accept(b3.first, b3.second) { _, _ -> null } } catch (_: IOException) { b3.second.close() } }
        assertThrows<IOException> { SecureChannel.connect(a3.first, a3.second, SecureChannel.MODE_SYNC, key) }
    }

    @Test fun `pairing code round trips and rejects junk`() {
        val c = PairingCode(id = "ab".repeat(16), name = "Amber Quill", color = "#8A3329", addrs = listOf("192.168.1.5"), port = 47820, secret = java.util.Base64.getEncoder().encodeToString(ByteArray(32)))
        assertEquals(c, PairingCode.decode(c.encode()))
        assertNull(PairingCode.decode("WRITE1:not-base64!!"))
        assertNull(PairingCode.decode("hello"))
    }

    @Test fun `only private network addresses are allowed`() {
        assertTrue(SyncService.isPrivate(InetAddress.getByName("192.168.1.4")))
        assertTrue(SyncService.isPrivate(InetAddress.getByName("10.0.0.2")))
        assertTrue(SyncService.isPrivate(InetAddress.getByName("172.20.1.1")))
        assertTrue(SyncService.isPrivate(InetAddress.getByName("100.101.2.3")))
        assertTrue(SyncService.isPrivate(InetAddress.getByName("fd12::1")))
        assertFalse(SyncService.isPrivate(InetAddress.getByName("8.8.8.8")))
        assertFalse(SyncService.isPrivate(InetAddress.getByName("100.200.1.1")))
        assertFalse(SyncService.isPrivate(InetAddress.getByName("2001:4860::8888")))
    }

    @Test fun `pair, sync both ways, conflicts and deletions`() { runBlocking { syncScenario() } }

    private suspend fun syncScenario() {
        val clockA = FakeClock(); val clockB = FakeClock(1_700_000_000_500L)
        val a = Library(dirA, clockA).create(pass, FAST)
        val b = Library(dirB, clockB).create(pass, FAST)
        val pic = Random.nextBytes(300_000)
        val logo = Random.nextBytes(4_000)
        val book = a.notes.createNotebook("Work").let { nb -> nb.copy(logo = a.notes.putBlob(logo)).also { a.notes.updateNotebook(it) } }
        val blob = a.notes.putBlob(pic)
        val n1 = a.notes.create("Groceries", listOf(Block.Paragraph("p", "milk"), Block.Image("i", blob, 10, 10)), book.id)
        val n2 = a.notes.create("Shared", listOf(Block.Paragraph("p", "v1")))
        a.vault.create(VaultItem(id = "", kind = VaultKind.LOGIN, title = "Bank", username = "me", password = "pw-123456", createdAt = 0, updatedAt = 0))
        b.notes.create("From B")

        val sa = SyncService(a, scope, tcpPort = 0, udpPort = 0)
        val sb = SyncService(b, scope, tcpPort = 0, udpPort = 0)
        sa.start(); sb.start()
        try {
            val code = sa.startPairing()
            val loopCode = code.copy(addrs = listOf("127.0.0.1"))
            val (peerA, safety) = sb.pairWith(PairingCode.decode(loopCode.encode())!!)
            assertEquals(a.devices.me.value.id, peerA.id)
            assertEquals(6, safety.length)
            waitFor { a.devices.peers.value.isNotEmpty() && sa.status.value.syncing == null && sb.status.value.syncing == null }

            // B now has everything from A, including the picture and the vault item.
            val got = assertNotNull(b.notes.get(n1.id))
            assertEquals(book.id, got.notebookId)
            val img = got.blocks[1] as Block.Image
            assertContentEquals(pic, b.notes.getBlob(img.blob))
            // The notebook's cover logo comes along too, as a picture of B's own.
            val bLogo = assertNotNull(b.notes.notebooks.value[book.id]).logo
            assertContentEquals(logo, b.notes.getBlob(bLogo))
            assertEquals("pw-123456", b.vault.active().single().password)
            assertNotNull(a.notes.active().find { it.title == "From B" })

            // Edit on both sides → both versions kept. Delete on A → gone on B.
            clockA.advance(10_000); clockB.advance(20_000)
            a.notes.update(a.notes.get(n2.id)!!.copy(blocks = listOf(Block.Paragraph("p", "edited on A"))))
            b.notes.update(b.notes.get(n2.id)!!.copy(blocks = listOf(Block.Paragraph("p", "edited on B"))))
            a.notes.moveToTrash(n1.id); a.notes.purge(n1.id)
            // A learns B's port as it would from a beacon.
            a.devices.savePeer(a.devices.peer(b.devices.me.value.id)!!.copy(lastAddress = "127.0.0.1", lastPort = sb.status.value.port))
            val r = sa.syncNow(b.devices.me.value.id)
            assertEquals(1, r.conflicts)
            assertNull(b.notes.get(n1.id))
            assertEquals("edited on B", (a.notes.get(n2.id)!!.blocks[0] as Block.Paragraph).text)
            val copies = a.notes.active().filter { it.title.startsWith("Shared (conflict") }
            assertEquals("edited on A", (copies.single().blocks[0] as Block.Paragraph).text)
            // The conflict copy reaches B on the next sync; nothing is lost on either side.
            sa.syncNow(b.devices.me.value.id)
            assertEquals(a.notes.active().map { it.id }.toSet(), b.notes.active().map { it.id }.toSet())

            // Vault left out when one side says so.
            a.devices.savePeer(a.devices.peer(b.devices.me.value.id)!!.copy(includeVault = false))
            clockA.advance(1000)
            a.vault.create(VaultItem(id = "", kind = VaultKind.PIN, title = "Door", pin = "4821", createdAt = 0, updatedAt = 0))
            sa.syncNow(b.devices.me.value.id)
            assertEquals(1, b.vault.active().size)

            // A connection that isn't a paired device (it never says anything) doesn't hold up syncing.
            val bId = b.devices.me.value.id
            java.net.Socket("127.0.0.1", sb.status.value.port).use { stranger ->
                Thread.sleep(200)
                val t0 = System.currentTimeMillis()
                sa.syncNow(bId)
                assertTrue(System.currentTimeMillis() - t0 < 5_000, "a stranger's connection held up the sync")
                assertTrue(stranger.isConnected)
            }

            // A device that can't be reached: each Sync now says why (never "Already syncing"), and it clears once it works.
            val good = a.devices.peer(bId)!!
            val closed = java.net.ServerSocket(0).use { it.localPort }
            a.devices.savePeer(good.copy(lastAddress = "127.0.0.1", lastPort = closed))
            repeat(2) {
                val e = assertThrows<IOException> { runBlocking { sa.syncNow(bId) } }
                assertTrue("didn't accept the connection" in e.message!!, e.message)
            }
            assertNotNull(sa.status.value.failures[bId])
            assertNull(sa.status.value.connecting)
            a.devices.savePeer(a.devices.peer(bId)!!.copy(lastAddress = "127.0.0.1", lastPort = sb.status.value.port))
            sa.syncNow(bId)
            assertNull(sa.status.value.failures[bId])

            // Unpaired devices can't sync.
            b.devices.removePeer(a.devices.me.value.id)
            assertThrows<IOException> { runBlocking { sa.syncNow(b.devices.me.value.id) } }
        } finally { sa.stop(); sb.stop(); a.close(); b.close() }
    }

    private fun waitFor(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!cond()) { check(System.currentTimeMillis() < end) { "timed out" }; Thread.sleep(20) }
    }
}
