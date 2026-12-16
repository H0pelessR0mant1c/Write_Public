package app.write.core.store

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Crash-safe file writes: write a temp file, flush it to disk, then atomically rename over the target. */
internal object SafeFiles {
    fun writeAtomic(target: Path, bytes: ByteArray) {
        val dir = target.parent
        Files.createDirectories(dir)
        val tmp = dir.resolve(".${target.fileName}.${System.nanoTime()}.tmp")
        try {
            FileChannel.open(tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { ch ->
                val buf = ByteBuffer.wrap(bytes)
                while (buf.hasRemaining()) ch.write(buf)
                ch.force(true)
            }
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
            syncDir(dir)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    fun readOrNull(path: Path): ByteArray? = try { Files.readAllBytes(path) } catch (_: java.nio.file.NoSuchFileException) { null }

    /** Makes the rename itself durable. Not possible on Windows, where NTFS journals metadata anyway. */
    private fun syncDir(dir: Path) {
        try { FileChannel.open(dir, StandardOpenOption.READ).use { it.force(true) } } catch (_: IOException) { }
    }

    /** Leftover temp files from a crash mid-write are incomplete by definition. */
    fun removeTempFiles(dir: Path) {
        if (!Files.isDirectory(dir)) return
        Files.list(dir).use { s -> s.filter { it.fileName.toString().endsWith(".tmp") }.forEach { Files.deleteIfExists(it) } }
    }
}

/** Public entry point for other packages (the keyring file uses the same crash-safe write). */
object SafeFilesAccess {
    fun writeAtomic(target: Path, bytes: ByteArray) = SafeFiles.writeAtomic(target, bytes)
}
