package dev.ide.core.backend

import dev.ide.ui.backend.DraftService
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

/**
 * On-disk [DraftService]: one file per dirty buffer under `<home>/drafts`, named by the SHA-256 of the tab path
 * (a path is not a safe file name — Windows reserves characters and caps the length), with the original path as
 * the first line so a hash collision can never hand a tab someone else's text. Written through a temp file and
 * an atomic rename, so a crash mid-write leaves the previous draft rather than half a buffer.
 */
class DraftBackend(home: Path) : DraftService {
    private val dir = home.resolve("drafts")

    override fun write(path: String, text: String) {
        runCatching {
            Files.createDirectories(dir)
            val target = fileFor(path)
            val tmp = target.resolveSibling(target.fileName.toString() + ".tmp")
            Files.writeString(tmp, path + "\n" + text, UTF_8)
            try {
                Files.move(tmp, target, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, REPLACE_EXISTING)
            }
        }
    }

    override fun read(path: String): String? = runCatching {
        val file = fileFor(path)
        if (!Files.isRegularFile(file)) return null
        val stored = Files.readString(file, UTF_8)
        val newline = stored.indexOf('\n')
        if (newline < 0 || stored.substring(0, newline) != path) null else stored.substring(newline + 1)
    }.getOrNull()

    override fun discard(path: String) {
        runCatching { Files.deleteIfExists(fileFor(path)) }
    }

    internal fun fileFor(path: String): Path {
        val digest = MessageDigest.getInstance("SHA-256").digest(path.toByteArray(UTF_8))
        return dir.resolve(digest.joinToString("") { "%02x".format(it) } + ".draft")
    }
}
