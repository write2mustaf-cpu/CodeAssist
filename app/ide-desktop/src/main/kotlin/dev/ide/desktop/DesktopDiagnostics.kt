package dev.ide.desktop

import dev.ide.platform.log.Log
import java.awt.GraphicsEnvironment
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The report a user (or a bug report) needs to explain a problem: versions, paths, memory, monitors and the
 * recent log. Written by `CodeAssist --diagnostics` and attached to every crash file.
 */
internal object DesktopDiagnostics {

    private val stamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    /** `<logs>/diagnostics-<timestamp>.txt`. */
    fun defaultFile(home: Path, now: Long = System.currentTimeMillis()): Path =
        DesktopPaths.logsDir(home).resolve("diagnostics-${stamp.format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))}.txt")

    /** `<logs>/crash-<timestamp>.log`. */
    fun crashFile(home: Path, now: Long = System.currentTimeMillis()): Path =
        DesktopPaths.logsDir(home).resolve("crash-${stamp.format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))}.log")

    /** The copy under a stable name, so a user who does not know the timestamp can still find the report. */
    fun latestFile(home: Path): Path = DesktopPaths.logsDir(home).resolve("diagnostics-latest.txt")

    /**
     * Shows the user where the report went. A packaged Windows build is a GUI program with no console attached,
     * so a printed path would be lost; opening the folder is what makes the flag usable there.
     */
    fun reveal(file: Path) {
        runCatching {
            if (GraphicsEnvironment.isHeadless()) return
            val dir = file.parent ?: return
            val desktop = java.awt.Desktop.getDesktop()
            if (java.awt.Desktop.isDesktopSupported() && desktop.isSupported(java.awt.Desktop.Action.OPEN)) {
                desktop.open(dir.toFile())
            }
        }
    }

    fun report(
        home: Path,
        projectsRoot: Path?,
        logFile: Path? = null,
        recentRecords: Int = 400,
    ): String = buildString {
        appendLine("CodeAssist diagnostics")
        appendLine("Generated: ${Instant.now()}")
        appendLine("Version: ${runCatching { BuildInfo.VERSION }.getOrDefault("unknown")}")
        appendLine("Build date: ${runCatching { BuildInfo.BUILD_DATE }.getOrDefault("unknown")}")
        appendLine()
        appendLine("System")
        appendLine("  os.name: ${System.getProperty("os.name")} ${System.getProperty("os.version")}")
        appendLine("  os.arch: ${System.getProperty("os.arch")}")
        appendLine("  java.version: ${System.getProperty("java.version")} (${System.getProperty("java.vendor")})")
        appendLine("  java.home: ${System.getProperty("java.home")}")
        appendLine("  locale: ${Locale.getDefault().toLanguageTag()}")
        appendLine("  processors: ${Runtime.getRuntime().availableProcessors()}")
        val runtime = Runtime.getRuntime()
        appendLine("  heap: used=${runtime.totalMemory() - runtime.freeMemory()} of max=${runtime.maxMemory()} bytes")
        appendLine()
        appendLine("Paths")
        appendLine("  app home: $home")
        appendLine("  projects root: ${projectsRoot ?: "(unknown)"}")
        appendLine("  log file: ${logFile ?: "(none)"}")
        appendLine()
        appendLine("Displays")
        val screens = screenBounds()
        if (screens.isEmpty()) appendLine("  (headless or unavailable)")
        else screens.forEachIndexed { index, b ->
            appendLine("  [$index] ${b.width}x${b.height} at (${b.x}, ${b.y})")
        }
        appendLine()
        // The file first: a report is written by a fresh process (or after a crash), whose own ring is empty,
        // and the history that explains the problem is the previous run's.
        val lines = logFile?.let { tailOf(it, recentRecords) }.orEmpty()
        if (lines.isNotEmpty()) {
            appendLine("Recent log (last ${lines.size} lines of $logFile)")
            lines.forEach { appendLine("  $it") }
        } else {
            val records = Log.recent().takeLast(recentRecords)
            appendLine("Recent log (${records.size} records, no log file)")
            if (records.isEmpty()) appendLine("  (empty)") else records.forEach { append(formatLogRecord(it)) }
        }
    }

    /**
     * The last [max] lines of [file], read line by line so a multi-megabyte log does not land in memory.
     *
     * Decoded with replacement, not strictly: a tool's output that is not UTF-8 (a Windows console codepage, a
     * truncated multi-byte character from a kill) would otherwise make `useLines` throw mid-file and the report
     * fall back to "no log file" — losing the entire history over one bad byte.
     */
    private fun tailOf(file: Path, max: Int): List<String> = runCatching {
        if (!Files.isRegularFile(file)) return@runCatching emptyList<String>()
        val kept = ArrayDeque<String>(max)
        val decoder = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE)
        java.io.InputStreamReader(Files.newInputStream(file), decoder).buffered().useLines { lines ->
            lines.forEach {
                kept.addLast(it)
                if (kept.size > max) kept.removeFirst()
            }
        }
        kept.toList()
    }.getOrDefault(emptyList())

    /** Writes [text] to [file], creating the directory; returns [file] (or null when it could not be written). */
    fun write(file: Path, text: String): Path? = runCatching {
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
        file
    }.getOrNull()

    /** The current monitors' bounds, empty when the JVM is headless. */
    fun screenBounds(): List<ScreenBounds> = runCatching {
        GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map {
            val bounds = it.defaultConfiguration.bounds
            ScreenBounds(bounds.x, bounds.y, bounds.width, bounds.height)
        }
    }.getOrDefault(emptyList())
}

/**
 * Writes a crash file and tells the user where it is, instead of a window that simply disappears.
 *
 * AWT exceptions are already contained by [AwtThreadGuard]; this covers everything else (the build engine, the
 * agent, an uncaught exception on a worker thread), which on a console-less Windows launch would otherwise be
 * lost. The handler never throws and never blocks the dying thread for long.
 */
internal object DesktopCrashReporter {

    fun install(home: Path, projectsRoot: () -> Path?) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { writeCrash(home, projectsRoot(), thread, error) }
            runCatching { previous?.uncaughtException(thread, error) }
        }
    }

    /** Writes the crash report and shows a dialog; returns the file when it was written. */
    fun writeCrash(home: Path, projectsRoot: Path?, thread: Thread, error: Throwable): Path? {
        val file = DesktopDiagnostics.crashFile(home)
        val text = buildString {
            appendLine("CodeAssist crashed")
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(stackTraceOf(error))
            appendLine()
            appendLine("--- diagnostics ---")
            append(DesktopDiagnostics.report(home, projectsRoot))
        }
        val written = DesktopDiagnostics.write(file, text) ?: return null
        runCatching { System.err.println("CodeAssist crashed: ${error.message} (report: $written)") }
        showDialog(written)
        return written
    }

    private fun showDialog(file: Path) {
        runCatching {
            if (GraphicsEnvironment.isHeadless()) return
            javax.swing.SwingUtilities.invokeLater {
                runCatching {
                    javax.swing.JOptionPane.showMessageDialog(
                        null,
                        "CodeAssist hit an unexpected error and has written a report to:\n\n$file\n\n" +
                            "Attach that file to a bug report.",
                        "CodeAssist",
                        javax.swing.JOptionPane.ERROR_MESSAGE,
                    )
                }
            }
        }
    }
}
