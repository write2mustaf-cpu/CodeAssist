package dev.ide.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** A rectangle in screen pixels, so the fitting logic is testable without a display. */
internal data class ScreenBounds(val x: Int, val y: Int, val width: Int, val height: Int) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
}

/** The window geometry remembered between launches. [x]/[y] are null when the OS should place the window. */
internal data class SavedWindowState(
    val width: Int,
    val height: Int,
    val x: Int? = null,
    val y: Int? = null,
    val maximized: Boolean = false,
) {
    companion object {
        const val DEFAULT_WIDTH = 1360
        const val DEFAULT_HEIGHT = 880
        const val MIN_WIDTH = 900
        const val MIN_HEIGHT = 600

        val Default = SavedWindowState(DEFAULT_WIDTH, DEFAULT_HEIGHT)
    }
}

/**
 * Remembers the IDE window's size, position and maximized state in a small properties file under the app home.
 *
 * A desktop IDE that reopens at a hardcoded size on every launch is the first thing a Windows user notices, and
 * a window restored onto a monitor that has since been unplugged is worse: it opens off-screen and looks like a
 * failure to start. [fitToScreens] therefore drops a position that no longer lands on any screen, and clamps the
 * size to the screen it lands on. Everything here is best-effort — a corrupt or unreadable file falls back to
 * defaults rather than blocking startup.
 */
internal class DesktopWindowStateStore(private val file: Path) {

    fun load(): SavedWindowState {
        val properties = runCatching {
            if (!Files.isRegularFile(file)) return SavedWindowState.Default
            Properties().apply { Files.newInputStream(file).use { load(it) } }
        }.getOrElse { return SavedWindowState.Default }

        fun int(key: String): Int? = properties.getProperty(key)?.trim()?.toIntOrNull()
        val width = int("width")?.takeIf { it >= SavedWindowState.MIN_WIDTH } ?: SavedWindowState.DEFAULT_WIDTH
        val height = int("height")?.takeIf { it >= SavedWindowState.MIN_HEIGHT } ?: SavedWindowState.DEFAULT_HEIGHT
        val x = int("x")
        val y = int("y")
        return SavedWindowState(
            width = width,
            height = height,
            x = if (x != null && y != null) x else null,
            y = if (x != null && y != null) y else null,
            maximized = properties.getProperty("maximized")?.trim()?.toBooleanStrictOrNull() ?: false,
        )
    }

    fun save(state: SavedWindowState) {
        runCatching {
            Files.createDirectories(file.parent)
            val properties = Properties().apply {
                setProperty("width", state.width.toString())
                setProperty("height", state.height.toString())
                state.x?.let { setProperty("x", it.toString()) }
                state.y?.let { setProperty("y", it.toString()) }
                setProperty("maximized", state.maximized.toString())
            }
            Files.newOutputStream(file).use { properties.store(it, "CodeAssist desktop window state") }
        }
    }
}

/**
 * The saved state, made to fit [screens] (the current monitors). A position that overlaps none of them is
 * dropped so the OS centres the window, and a size larger than the screen it lands on is clamped.
 */
internal fun fitToScreens(state: SavedWindowState, screens: List<ScreenBounds>): SavedWindowState {
    if (screens.isEmpty()) return state
    val primary = screens.first()
    val width = state.width.coerceIn(SavedWindowState.MIN_WIDTH, maxOf(SavedWindowState.MIN_WIDTH, primary.width))
    val height = state.height.coerceIn(SavedWindowState.MIN_HEIGHT, maxOf(SavedWindowState.MIN_HEIGHT, primary.height))
    val x = state.x
    val y = state.y
    if (x == null || y == null) return state.copy(width = width, height = height)

    // The monitor the window's top-left is on, else the one it overlaps most, else none.
    val host = screens.firstOrNull { x in it.x until it.right && y in it.y until it.bottom }
        ?: screens.maxByOrNull { overlap(x, y, width, height, it) }?.takeIf { overlap(x, y, width, height, it) > 0 }
        ?: return state.copy(width = width, height = height, x = null, y = null)

    val fittedWidth = width.coerceAtMost(maxOf(SavedWindowState.MIN_WIDTH, host.width))
    val fittedHeight = height.coerceAtMost(maxOf(SavedWindowState.MIN_HEIGHT, host.height))
    // Keep at least a title-bar-sized strip of the window on the monitor, so it can always be dragged back.
    val fittedX = x.coerceIn(host.x - fittedWidth + 120, host.right - 120)
    val fittedY = y.coerceIn(host.y, host.bottom - 60)
    return SavedWindowState(fittedWidth, fittedHeight, fittedX, fittedY, state.maximized)
}

private fun overlap(x: Int, y: Int, width: Int, height: Int, screen: ScreenBounds): Long {
    val w = minOf(x + width, screen.right) - maxOf(x, screen.x)
    val h = minOf(y + height, screen.bottom) - maxOf(y, screen.y)
    return if (w > 0 && h > 0) w.toLong() * h.toLong() else 0L
}
