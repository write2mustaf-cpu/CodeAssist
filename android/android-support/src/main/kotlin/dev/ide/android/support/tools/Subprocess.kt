package dev.ide.android.support.tools

import java.nio.file.Path

/** Runs an external tool, merging stdout/stderr and capturing it as [ToolResult.log] for the build console. */
internal object Subprocess {
    /** Wall-clock budget for one tool. A native tool that wedges (a truncated download, a lock held on Windows,
     *  a driver hang) would otherwise block the build thread forever: the pipe never reaches EOF, so the read
     *  loop below cannot return. Generous enough for a large `aapt2`/`R8` pass on a slow device. */
    const val DEFAULT_TIMEOUT_MS: Long = 15 * 60_000

    /**
     * [fatalLine] marks output after which the tool cannot succeed (an `OutOfMemoryError` in a forked VM). The
     * process normally exits on its own right after printing it, but a VM whose worker thread died that way can
     * sit forever on a lock nobody will release, and this call would then never return: so once such a line is
     * seen the process gets [fatalGraceMs] to exit and is killed if it has not.
     */
    fun run(
        command: List<String>,
        workingDir: Path? = null,
        fatalLine: ((String) -> Boolean)? = null,
        fatalGraceMs: Long = 20_000,
        /** Overall wall-clock budget; null disables it (callers that know a tool may legitimately run longer). */
        timeoutMs: Long? = DEFAULT_TIMEOUT_MS,
    ): ToolResult {
        val pb = ProcessBuilder(command).redirectErrorStream(true)
        workingDir?.let { pb.directory(it.toFile()) }
        val proc = try {
            pb.start()
        } catch (t: Throwable) {
            return ToolResult(false, listOf("could not launch ${command.firstOrNull()}: ${t.message}"), processFailed = true)
        }
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        val timeoutWatchdog = timeoutMs?.let { budget ->
            Thread({
                try {
                    if (!proc.waitFor(budget, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        timedOut.set(true)
                        killTree(proc)
                    }
                } catch (_: InterruptedException) {
                }
            }, "tool-timeout").apply { isDaemon = true; start() }
        }
        // Read to EOF first (drains the merged stream), then await exit — no pipe-buffer deadlock.
        val out = ArrayList<String>()
        var reaper: Thread? = null
        proc.inputStream.bufferedReader().useLines { lines ->
            for (line in lines) {
                out.add(line)
                if (reaper == null && fatalLine != null && fatalLine(line)) {
                    reaper = Thread({
                        try {
                            if (!proc.waitFor(fatalGraceMs, java.util.concurrent.TimeUnit.MILLISECONDS)) killTree(proc)
                        } catch (_: InterruptedException) {
                        }
                    }, "tool-reaper").apply { isDaemon = true; start() }
                }
            }
        }
        val code = proc.waitFor()
        timeoutWatchdog?.interrupt()
        reaper?.interrupt()
        val tool = command.first().substringAfterLast('/')
        if (timedOut.get()) {
            val label = (timeoutMs ?: 0L) / 1000
            return ToolResult(false, out + "$tool timed out after ${label}s and was killed", processFailed = true)
        }
        if (code == 0) return ToolResult.ok(out)
        // A process killed by signal N exits with 128+N. Decode it: a bare "code 139" is opaque, but
        // "SIGSEGV" tells the reader the native tool crashed (vs. a clean non-zero error exit), which on a
        // bundled aapt2/zipalign prebuilt usually means an ABI/page-size/kernel mismatch on this device.
        val signal = signalName(code)
        val detail = signal?.let { "$it (code $code), the native binary crashed" } ?: "code $code"
        return ToolResult(false, out + "$tool exited with $detail", processFailed = signal != null || mainClassNotLoaded(out))
    }

    /**
     * Whether a VM launch failed before the tool ran at all, because its main class could not be loaded:
     * ART's `Unable to locate class '…'` and the JVM's `Could not find or load main class …`. That is a broken
     * launch (a tool classpath that went missing under the process), not a verdict about the inputs, so like a
     * signal death it lets the caller run the same work another way. Reported by a user as
     * `ClassNotFoundException: com.android.tools.r8.D8` failing dexExtLibs outright, where an in-process dex
     * would have succeeded.
     */
    internal fun mainClassNotLoaded(out: List<String>): Boolean =
        out.any { it.startsWith("Unable to locate class '") || it.startsWith("Error: Could not find or load main class") }

    /**
     * Kill [proc] AND its descendants. `destroyForcibly()` alone leaves children running on Windows
     * (`TerminateProcess` does not walk the tree), so a tool that spawns a worker would leak processes after a
     * timeout. `ProcessHandle` is a JDK API that Android's `java.lang.Process` lacks, hence the guarded call.
     */
    private fun killTree(proc: Process) {
        runCatching { proc.toHandle().descendants().forEach { it.destroyForcibly() } }
        proc.destroyForcibly()
    }

    /** Map a 128+N shell exit status to its POSIX signal name, or null if [code] is not a signal death. */
    private fun signalName(code: Int): String? = when (code - 128) {
        4 -> "SIGILL"; 6 -> "SIGABRT"; 7 -> "SIGBUS"; 8 -> "SIGFPE"; 9 -> "SIGKILL"; 11 -> "SIGSEGV"
        else -> null
    }
}
