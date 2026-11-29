package dev.ide.ui.components

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The clock that pauses decoration: it must go idle on silence, wake on the next event, and never thrash. */
class AmbientActivityTest {

    @Test
    fun goesIdleOnceTheSilencePassesThePause() {
        val activity = AmbientActivity(idlePauseMs = 60)
        assertFalse(activity.isIdle(), "just touched")
        Thread.sleep(120)
        assertTrue(activity.isIdle())
    }

    @Test
    fun anEventWakesIt() {
        val activity = AmbientActivity(idlePauseMs = 60)
        Thread.sleep(120)
        assertTrue(activity.isIdle())
        activity.markActive()
        assertFalse(activity.isIdle())
    }

    @Test
    fun writesAreCoalescedSoPointerMovesDoNotRecomposeEveryEvent() {
        val activity = AmbientActivity(idlePauseMs = 60_000)
        val first = activity.lastActiveMs
        // A pointer move fires far faster than this; only the first write inside half a second lands.
        activity.markActive(first + 10)
        activity.markActive(first + 100)
        assertTrue(activity.lastActiveMs == first, "a write inside the coalesce window changed the stamp")
        activity.markActive(first + 600)
        assertTrue(activity.lastActiveMs == first + 600, "a write after it did not")
    }

    @Test
    fun aPreviewClockNeverIdles() {
        val activity = AmbientActivity(Long.MAX_VALUE)
        Thread.sleep(60)
        assertFalse(activity.isIdle())
    }
}
