package dev.ide.desktop

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The watchdog exists to name a frozen UI thread, so the tests drive a real thread: one that stops draining its
 * queue (the stall) and resumes afterwards (the recovery), and assert the report carries the real duration and
 * the stack sampled while it was stuck.
 */
class MainThreadWatchdogTest {

    private class FakeUi {
        val queue = LinkedBlockingQueue<Runnable>()
        val thread = AtomicReference<Thread>()

        fun start() = Thread({
            thread.set(Thread.currentThread())
            while (true) {
                val task = try {
                    queue.take()
                } catch (_: InterruptedException) {
                    return@Thread
                }
                task.run()
            }
        }, "AWT-EventQueue-fake").apply { isDaemon = true }.start()

        fun post(task: Runnable) {
            queue.put(task)
        }
    }

    @Test
    fun aBlockedUiThreadIsReportedWithItsStackAndRealDuration() {
        val ui = FakeUi()
        ui.start()
        val reports = CopyOnWriteArrayList<Pair<List<StackTraceElement>, Long>>()
        val watchdog = MainThreadWatchdog(
            postToUi = ui::post,
            sampleUiStack = { ui.thread.get()?.stackTrace?.toList().orEmpty() },
            stallMs = 400,
            tickMs = 100,
            onStall = { frames, ms -> reports += frames to ms },
        )
        watchdog.start()
        ui.post(Runnable { Thread.sleep(900) }) // the stall
        val deadline = System.nanoTime() + 5_000_000_000
        while (reports.isEmpty() && System.nanoTime() < deadline) Thread.sleep(20)
        watchdog.stop()

        assertEquals(1, reports.size, "one stall, one report")
        val (frames, duration) = reports.first()
        assertTrue(duration >= 400, "the measured stall is at least the threshold (was $duration)")
        assertTrue(
            frames.any { it.className == MainThreadWatchdogTest::class.java.name },
            "the sample is the blocked frame, not the watchdog's: $frames",
        )
    }

    @Test
    fun aResponsiveUiIsNeverReported() {
        val reports = CopyOnWriteArrayList<Long>()
        val watchdog = MainThreadWatchdog(
            postToUi = { it.run() },
            sampleUiStack = { emptyList() },
            stallMs = 300,
            tickMs = 50,
            onStall = { _, ms -> reports += ms },
        )
        watchdog.start()
        Thread.sleep(800)
        watchdog.stop()
        assertTrue(reports.isEmpty(), "a UI that answers every tick is not a stall: $reports")
    }
}
