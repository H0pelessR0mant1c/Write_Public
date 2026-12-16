package app.write.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupException(message: String) : Exception(message)

/**
 * Encrypted backups: a zip of the library's files exactly as they are on disk. Every file is already encrypted,
 * so a backup is as safe as the library itself and opens with the same passphrase or recovery code.
 *
 * Restoring treats the zip as untrusted input: only the known file names are accepted (no path traversal), sizes and
 * counts are capped (no zip bombs), and nothing is written into place until the whole backup has been read.
 */
object Backup {
    const val EXTENSION = "writebackup"
    private const val INFO = "write-backup.json"
    private const val MAX_ENTRIES = 500_000
    private const val MAX_ENTRY = 512L * 1024 * 1024
    private const val MAX_TOTAL = 16L * 1024 * 1024 * 1024
    private val ALLOWED = Regex(
        "^(keyring\\.json|manifest\\.wr|$INFO|rec/[a-z0-9][a-z0-9_-]{0,63}/[a-z0-9][a-z0-9_-]{0,63}\\.wr|blob/[0-9a-f]{2}/[0-9a-f]{64}\\.wb)$"
    )

    @Serializable
    data class Info(val format: Int = 1, val app: String = "Write", val createdAt: Long)

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    internal fun write(dir: Path, out: OutputStream, now: Long) {
        val zip = ZipOutputStream(out)
        zip.putNextEntry(ZipEntry(INFO))
        zip.write(json.encodeToString(Info.serializer(), Info(createdAt = now)).toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        val files = Files.walk(dir).use { s -> s.filter { Files.isRegularFile(it) }.collect(java.util.stream.Collectors.toList()) }
            .map { dir.relativize(it).toString().replace('\\', '/') }
            .filter { it != INFO && ALLOWED.matches(it) }
            .sorted()
        for (rel in files) {
            zip.putNextEntry(ZipEntry(rel))
            Files.copy(dir.resolve(rel), zip)
            zip.closeEntry()
        }
        zip.finish()
        zip.flush()
    }

    /** Restores into [dir], which must not already hold a library. */
    internal fun restore(input: InputStream, dir: Path) {
        if (Files.exists(dir.resolve("keyring.json"))) throw BackupException("A library already exists here.")
        val parent = dir.toAbsolutePath().parent ?: throw BackupException("Bad location.")
        val staged = stage(input, parent)
        try {
            if (Files.exists(dir)) {
                // An empty folder (e.g. only a stale lock file) is fine to replace.
                Files.walk(dir).use { s -> s.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
            }
            try { Files.move(staged.dir, dir, StandardCopyOption.ATOMIC_MOVE) } catch (_: Exception) { Files.move(staged.dir, dir) }
        } finally {
            delete(staged.dir)
        }
    }

    /** A backup unpacked and checked into a private temporary folder next to the library. Delete [dir] when done. */
    internal class Staged(val dir: Path, val info: Info, val keyring: app.write.core.keys.KeyringFile)

    /**
     * Unpacks [input] into a new folder under [parent], treating it as untrusted: only known names, capped sizes,
     * a valid keyring. The phone-lock slot is dropped: it belongs to the security chip of the device that made the
     * backup and can never work anywhere else (or after a reset), so the restored library opens with the passphrase or
     * recovery code and the phone lock is set up again.
     */
    internal fun stage(input: InputStream, parent: Path): Staged {
        Files.createDirectories(parent)
        val staging = Files.createTempDirectory(parent, ".restore-")
        try {
            var count = 0; var total = 0L; var info: Info? = null; var sawKeyring = false
            val seen = HashSet<String>()
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) continue
                    val name = e.name
                    if (!ALLOWED.matches(name) || !seen.add(name)) throw BackupException("This isn't a Write backup, or it's damaged.")
                    if (++count > MAX_ENTRIES) throw BackupException("This backup has too many files.")
                    val target = staging.resolve(name).normalize()
                    if (!target.startsWith(staging)) throw BackupException("This isn't a Write backup, or it's damaged.")
                    Files.createDirectories(target.parent)
                    var size = 0L
                    Files.newOutputStream(target).use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buf); if (n < 0) break
                            size += n; total += n
                            if (size > MAX_ENTRY || total > MAX_TOTAL) throw BackupException("This backup is too large.")
                            o.write(buf, 0, n)
                        }
                    }
                    if (name == INFO) {
                        val i = try { json.decodeFromString(Info.serializer(), String(Files.readAllBytes(target), Charsets.UTF_8)) } catch (_: Exception) { null }
                        if (i == null || i.app != "Write") throw BackupException("This isn't a Write backup, or it's damaged.")
                        if (i.format != 1) throw BackupException("This backup was made by a newer version of Write.")
                        info = i
                    }
                    if (name == "keyring.json") sawKeyring = true
                }
            }
            val inf = info
            if (inf == null || !sawKeyring) throw BackupException("This isn't a Write backup, or it's damaged.")
            Files.deleteIfExists(staging.resolve(INFO))
            val keyringPath = staging.resolve("keyring.json")
            val kr = try { app.write.core.keys.Keyring.decode(Files.readAllBytes(keyringPath)) } catch (e: app.write.core.crypto.CryptoException) {
                throw BackupException("This isn't a Write backup, or it's damaged.")
            }
            val clean = kr.copy(device = null)
            if (kr.device != null) app.write.core.store.SafeFilesAccess.writeAtomic(keyringPath, app.write.core.keys.Keyring.encode(clean))
            return Staged(staging, inf, clean)
        } catch (e: java.util.zip.ZipException) {
            delete(staging); throw BackupException("This isn't a Write backup, or it's damaged.")
        } catch (e: Throwable) {
            delete(staging); throw e
        }
    }

    internal fun delete(dir: Path) {
        if (Files.exists(dir)) Files.walk(dir).use { s -> s.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } }
    }
}
