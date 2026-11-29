package dev.ide.android.support.tools

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * A forked VM whose worker thread died of an `OutOfMemoryError` can print the error and then never exit.
 * [Subprocess.run] gives a process that printed such a line a grace period and then kills it, so the build
 * fails (or falls back) instead of hanging.
 */
class SubprocessWatchdogTest {

    @Test
    fun aProcessThatHangsAfterAFatalLineIsKilled() {
        assumeTrue(File("/bin/sh").exists())
        val started = System.nanoTime()
        val r = Subprocess.run(
            listOf("/bin/sh", "-c", "echo java.lang.OutOfMemoryError: no heap; exec sleep 60"),
            fatalLine = { DexDiagnostics.OOM_TOKEN in it }, fatalGraceMs = 300,
        )
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0
        assertFalse(r.success, "a killed tool is a failed tool")
        assertTrue(DexDiagnostics.isOutOfMemory(r.log), "the fatal line is kept: ${r.log}")
        assertTrue(seconds < 20, "the hung process must be killed, not waited out (${seconds}s)")
    }

    @Test
    fun aProcessThatExitsOnItsOwnIsLeftAlone() {
        assumeTrue(File("/bin/sh").exists())
        val r = Subprocess.run(listOf("/bin/sh", "-c", "echo fine"), fatalLine = { DexDiagnostics.OOM_TOKEN in it }, fatalGraceMs = 300)
        assertTrue(r.success, "an ordinary run is unaffected: ${r.log}")
    }

    /** A wedged tool with no output at all (a lock held on Windows, a hung driver) must not block the build
     *  thread forever: the pipe never reaches EOF, so only a wall-clock budget can end the wait. */
    @Test
    fun aProcessThatNeverExitsIsKilledAtTheTimeout() {
        assumeTrue(File("/bin/sh").exists())
        val started = System.nanoTime()
        val r = Subprocess.run(listOf("/bin/sh", "-c", "exec sleep 60"), timeoutMs = 500)
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0
        assertFalse(r.success, "a killed tool is a failed tool")
        assertTrue(r.log.any { "timed out" in it }, "the log says why: ${r.log}")
        assertTrue(seconds < 20, "the process must be killed at the budget, not waited out (${seconds}s)")
    }

    /** Killing the direct process is not enough on Windows: a tool that forked a worker would leave it running.
     *  The timeout path must take the whole tree down. */
    @Test
    fun aTimedOutToolTakesItsChildrenWithIt() {
        assumeTrue(File("/bin/sh").exists())
        val r = Subprocess.run(listOf("/bin/sh", "-c", "sleep 60 & echo child=\$!; wait"), timeoutMs = 1500)
        assertFalse(r.success, "a killed tool is a failed tool: ${r.log}")
        val childPid = r.log.firstNotNullOfOrNull { line ->
            line.substringAfter("child=", "").trim().toLongOrNull()
        }
        assertNotNull(childPid, "the child pid was printed: ${r.log}")
        // A killed child reparented to init can linger as a ZOMBIE, which `kill(pid, 0)` (what
        // ProcessHandle.isAlive uses) still reports as present. Read the state instead: gone or 'Z' = dead.
        fun stillRunning(): Boolean {
            val stat = File("/proc/$childPid/stat")
            if (!stat.exists()) return false
            val state = runCatching { stat.readText().substringAfterLast(") ").first() }.getOrNull()
            return state != null && state != 'Z'
        }
        var alive = stillRunning()
        repeat(100) {
            if (alive) {
                Thread.sleep(50)
                alive = stillRunning()
            }
        }
        assertFalse(alive, "the forked child must not survive the kill (pid $childPid)")
    }
}
