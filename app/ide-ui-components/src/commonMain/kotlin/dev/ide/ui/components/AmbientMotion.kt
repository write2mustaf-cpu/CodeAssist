package dev.ide.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalWindowInfo
import kotlinx.coroutines.delay

/**
 * The user's last pointer or key event, so decoration can stop when nobody is looking.
 *
 * Ambient art — a rocking mascot, a drifting snowfield — is decoration, and a `rememberInfiniteTransition`
 * makes it cost a frame every frame: the whole window is repainted 60 times a second for it. Measured on the
 * desktop build with Skiko's software renderer, an idle project list held the AWT event thread at ~99% of a
 * core. Driven from a tick, gated on window focus, and paused once pointer and keyboard are quiet for
 * [AMBIENT_IDLE_PAUSE_MS], it goes to 0%.
 */
class AmbientActivity(private val idlePauseMs: Long = AMBIENT_IDLE_PAUSE_MS) {
    var lastActiveMs by mutableLongStateOf(System.currentTimeMillis())
        private set

    /**
     * Coalesced: a pointer move fires over a hundred times a second and each write recomposes the art. Never
     * longer than the pause itself, so an event that ended a silence always lands.
     */
    fun markActive(now: Long = System.currentTimeMillis()) {
        if (now - lastActiveMs >= minOf(ACTIVITY_COALESCE_MS, idlePauseMs)) lastActiveMs = now
    }

    /** True once nothing has happened for [idlePauseMs]. Reads state, so a composable calling it re-evaluates when it changes. */
    fun isIdle(): Boolean = System.currentTimeMillis() - lastActiveMs >= idlePauseMs
}

/** The host's [AmbientActivity]. The default never idles, so a preview or a test draws its art still. */
val LocalAmbientActivity = compositionLocalOf { AmbientActivity(Long.MAX_VALUE) }

/** A slow ramp from 0 to 1 per [cycleMs]: an oscillator at the tick's cadence rather than a frame clock's. */
@Composable
internal fun rememberAmbientRamp(cycleMs: Long, tickMs: Long = AMBIENT_TICK_MS): Float {
    var ramp by remember { mutableFloatStateOf(0f) }
    val activity = LocalAmbientActivity.current
    val running = ambientMotionRunning()
    // While the user is away the tick keeps running but writes nothing, so no frame is requested; a write
    // here would invalidate the art and paint the window again, which is what the pause exists to stop. It
    // cannot simply return: the effect is keyed on `running`, which an idle tick does not change, so nothing
    // would ever restart it when the user came back.
    LaunchedEffect(running, cycleMs, tickMs) {
        if (!running) return@LaunchedEffect
        while (true) {
            delay(tickMs)
            if (activity.isIdle()) continue
            ramp = (ramp + tickMs.toFloat() / cycleMs) % 1f
        }
    }
    return ramp
}

/** Animations are on, the window is in front and the user is still around, so decoration may move. */
@Composable
internal fun ambientMotionRunning(): Boolean {
    val scale = rememberCoroutineScope().coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
    return scale > 0f && LocalWindowInfo.current.isWindowFocused && !LocalAmbientActivity.current.isIdle()
}

/** About 12 updates a second: the cadence the snow already uses, fast enough for a slow drift to read as motion. */
internal const val AMBIENT_TICK_MS: Long = 80L

/** The most often [AmbientActivity.markActive] writes, in ms. */
private const val ACTIVITY_COALESCE_MS: Long = 500L

/** How long pointer and keyboard silence freezes decoration. */
const val AMBIENT_IDLE_PAUSE_MS: Long = 20_000L
