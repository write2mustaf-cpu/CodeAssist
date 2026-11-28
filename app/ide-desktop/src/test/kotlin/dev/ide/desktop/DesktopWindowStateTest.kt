package dev.ide.desktop

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The window geometry is remembered between launches, and a remembered position that no longer lands on a
 * monitor is dropped instead of opening the IDE off-screen.
 */
class DesktopWindowStateTest {

    private fun tempFile() = Files.createTempDirectory("window-state").resolve("desktop-window.properties")

    @Test fun missingFileGivesTheDefault() {
        val loaded = DesktopWindowStateStore(tempFile()).load()
        assertEquals(SavedWindowState.Default, loaded)
    }

    @Test fun aSavedStateIsReadBack() {
        val store = DesktopWindowStateStore(tempFile())
        val state = SavedWindowState(1200, 800, 40, 60, maximized = true)
        store.save(state)
        assertEquals(state, store.load())
    }

    @Test fun aCorruptFileFallsBackToTheDefault() {
        val file = tempFile()
        Files.createDirectories(file.parent)
        Files.writeString(file, "not a properties file\n\u0000\u0000")
        assertEquals(SavedWindowState.Default, DesktopWindowStateStore(file).load())
    }

    @Test fun aTooSmallSizeFallsBackToTheDefault() {
        val file = tempFile()
        Files.createDirectories(file.parent)
        Files.writeString(file, "width=10\nheight=10\n")
        val loaded = DesktopWindowStateStore(file).load()
        assertEquals(SavedWindowState.DEFAULT_WIDTH, loaded.width)
        assertEquals(SavedWindowState.DEFAULT_HEIGHT, loaded.height)
    }

    @Test fun aPositionWithoutBothCoordinatesIsDropped() {
        val file = tempFile()
        Files.createDirectories(file.parent)
        Files.writeString(file, "width=1200\nheight=800\nx=100\n")
        val loaded = DesktopWindowStateStore(file).load()
        assertNull(loaded.x)
        assertNull(loaded.y)
    }

    private val primary = ScreenBounds(0, 0, 1920, 1080)
    private val secondary = ScreenBounds(1920, 0, 1280, 1024)

    @Test fun aPositionOnASecondMonitorIsKept() {
        val fitted = fitToScreens(SavedWindowState(1200, 800, 2100, 100), listOf(primary, secondary))
        assertEquals(2100, fitted.x)
        assertEquals(100, fitted.y)
    }

    @Test fun aPositionOnNoMonitorIsDropped() {
        val fitted = fitToScreens(SavedWindowState(1200, 800, 9000, 9000), listOf(primary, secondary))
        assertNull(fitted.x)
        assertNull(fitted.y)
    }

    @Test fun aWindowLargerThanItsMonitorIsClamped() {
        val fitted = fitToScreens(SavedWindowState(4000, 3000, 0, 0), listOf(primary))
        assertEquals(1920, fitted.width)
        assertEquals(1080, fitted.height)
    }

    @Test fun aWindowPartlyOffTheRightEdgeIsPulledBack() {
        val fitted = fitToScreens(SavedWindowState(1200, 800, 1850, 100), listOf(primary))
        val x = fitted.x
        assertTrue(x != null && x + fitted.width > primary.right - 120, "the window keeps a draggable strip on screen")
        assertTrue(x != null && x <= primary.right - 120)
    }

    @Test fun noScreensLeavesTheStateAlone() {
        val state = SavedWindowState(1200, 800, 10, 10)
        assertEquals(state, fitToScreens(state, emptyList()))
    }
}
