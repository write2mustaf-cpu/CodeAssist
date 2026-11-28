package dev.ide.desktop

import dev.ide.platform.log.LogRecord
import dev.ide.platform.log.LogSink
import java.io.BufferedWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.ZoneId

/**
 * Writes the IDE's log to a file, so a crash or a misbehaving build can be diagnosed after the window is gone.
 *
 * The desktop IDE otherwise logs to the console only: when it is launched from Explorer or a shortcut there is
 * no console, so nothing survives the process. This sink appends to `<logs>/codeassist.log` and rotates it to
 * `codeassist.1.log`…`codeassist.<maxFiles>.log` once it passes [maxBytes], keeping the total bounded.
 *
 * Thread-safe and non-throwing by construction: a log sink that can break the caller is worse than no sink, so
 * every I/O failure is swallowed (after one attempt to close the broken writer) and logging carries on.
 */
class RotatingFileLogSink(
    private val dir: Path,
    private val fileName: String = "codeassist.log",
    private val maxBytes: Long = 4L * 1024 * 1024,
    private val maxFiles: Int = 5,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : LogSink, AutoCloseable {

    private val lock = Any()
    private var writer: BufferedWriter? = null
    private var written: Long = 0L

    private val file: Path get() = dir.resolve(fileName)

    override fun log(record: LogRecord) {
        synchronized(lock) {
            runCatching {
                val out = writer ?: open()
                val line = formatLogRecord(record, zone)
                out.write(line)
                out.flush()
                written += line.length.toLong()
                if (written >= maxBytes) rotate(out)
            }.onFailure { dropWriter() }
        }
    }

    /** The file this sink appends to; the host shows it when the user asks for the logs. */
    fun currentFile(): Path = file

    override fun close() {
        synchronized(lock) { dropWriter() }
    }

    private fun open(): BufferedWriter {
        Files.createDirectories(dir)
        val out = Files.newBufferedWriter(
            file,
            StandardCharsets.UTF_8,
            java.nio.file.StandardOpenOption.CREATE,
            java.nio.file.StandardOpenOption.APPEND,
        )
        written = runCatching { Files.size(file) }.getOrDefault(0L)
        writer = out
        return out
    }

    private fun dropWriter() {
        runCatching { writer?.flush() }
        runCatching { writer?.close() }
        writer = null
    }

    /** `codeassist.log` → `codeassist.1.log`, shifting the older ones down and dropping the last. */
    private fun rotate(out: BufferedWriter) {
        runCatching { out.flush() }
        runCatching { out.close() }
        writer = null
        written = 0L
        val base = fileName.substringBeforeLast('.')
        val extension = fileName.substringAfterLast('.', "")
        fun name(n: Int) = if (extension.isEmpty()) "$base.$n" else "$base.$n.$extension"
        runCatching {
            if (maxFiles <= 1) {
                Files.deleteIfExists(file)
                return@runCatching
            }
            Files.deleteIfExists(dir.resolve(name(maxFiles - 1)))
            for (n in (maxFiles - 2) downTo 1) {
                val from = dir.resolve(name(n))
                if (Files.exists(from)) {
                    Files.move(from, dir.resolve(name(n + 1)), StandardCopyOption.REPLACE_EXISTING)
                }
            }
            Files.move(file, dir.resolve(name(1)), StandardCopyOption.REPLACE_EXISTING)
            // Recreate it right away: the live file is what a diagnostics report and the user look at.
            writer = open()
        }
    }
}
