package dev.ide.desktop

import dev.ide.platform.log.Log
import java.awt.EventQueue
import java.util.concurrent.atomic.AtomicLong

/**
 * Notices the AWT event thread being stuck and says what it was stuck in — the desktop counterpart of the
 * Android `MainThreadWatchdog`.
 *
 * Compose for Desktop renders every frame on the EDT, so any plugin hook, build callback or synchronous file
 * read that lands there freezes the whole window: no repaint, no input, no error. A background thread posts a
 * no-op every [tickMs]; when it has not run for [stallMs] the EDT is blocked, its stack is sampled right then,
 * and once it recovers the real duration plus that sample are reported. Detection only: a blocked EDT cannot
 * be resumed from inside the same process, but the log line and the plugin blame are what turn "the IDE froze"
 * into an actionable report (and the duration is the number the Phase 1 acceptance criterion is measured by).
 */
internal class MainThreadWatchdog(
    private val postToUi: (Runnable) -> Unit = { EventQueue.invokeLater(it) },
    private val sampleUiStack: () -> List<StackTraceElement> = ::uiThreadStack,
    private val uptimeMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val stallMs: Long = 2_000,
    private val tickMs: Long = 250,
    private val maxReports: Int = 10,
    private val onStall: (frames: List<StackTraceElement>, durationMs: Long) -> Unit,
) {
    private val lock = Object()
    private val lastAckAt = AtomicLong(0)
    @Volatile private var running = true
    @Volatile private var acked = true

    fun start() {
        Thread(::loop, "main-watchdog").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY + 1
        }.start()
    }

    fun stop() {
        running = false
        synchronized(lock) { lock.notifyAll() }
    }

    private fun loop() {
        var reports = 0
        var watchingSince = uptimeMs()
        while (running && reports < maxReports) {
            val aliveAt = maxOf(lastAckAt.get(), watchingSince)
            acked = false
            postToUi(Runnable {
                lastAckAt.set(uptimeMs())
                acked = true
            })
            if (!pause(tickMs) || acked) {
                if (!running) return
                watchingSince = uptimeMs()
                continue
            }
            // Not answered within a tick: wait out the threshold before calling it a stall.
            if (!pause(stallMs) || acked) {
                if (!running) return
                watchingSince = uptimeMs()
                continue
            }
            val frames = runCatching { sampleUiStack() }.getOrDefault(emptyList())
            while (running && !acked) pause(POLL_MS)
            if (!running) return
            reports++
            val duration = (lastAckAt.get() - aliveAt).coerceAtLeast(stallMs)
            runCatching { onStall(frames, duration) }
            watchingSince = uptimeMs()
            acked = true
        }
    }

    /** Wait [ms]; false when the watchdog was stopped (or interrupted) meanwhile. */
    private fun pause(ms: Long): Boolean {
        val deadline = System.nanoTime() + ms * 1_000_000
        synchronized(lock) {
            while (running) {
                val left = (deadline - System.nanoTime()) / 1_000_000
                if (left <= 0) return true
                try {
                    lock.wait(left)
                } catch (_: InterruptedException) {
                    return false
                }
            }
        }
        return false
    }

    private companion object {
        const val POLL_MS = 50L

        fun uiThreadStack(): List<StackTraceElement> =
            Thread.getAllStackTraces().entries
                .firstOrNull { it.key.name.startsWith("AWT-EventQueue") }
                ?.value
                ?.toList()
                .orEmpty()
    }
}

/** Start the desktop watchdog and log every stall with its sampled stack (plus the plugin blame, if any). */
internal fun startMainThreadWatchdog(
    reportToBackend: (frames: List<StackTraceElement>, durationMs: Long) -> Unit,
): MainThreadWatchdog {
    val log = Log.logger("main-thread")
    return MainThreadWatchdog { frames, durationMs ->
        runCatching {
            log.warn(
                "The UI thread was blocked for $durationMs ms (the window could not repaint or take input). " +
                    "Move this work off the AWT event thread:\n" +
                    frames.take(25).joinToString("\n") { "    at $it" },
            )
        }
        reportToBackend(frames, durationMs)
    }.also { it.start() }
}
