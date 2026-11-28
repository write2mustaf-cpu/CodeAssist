package dev.ide.desktop

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

/** The app's data root, which a portable copy or a test run can point somewhere else. */
class DesktopPathsTest {

    /** [home] answers with absolute, normalised paths, and on Windows `/x` is a drive-relative `\x`. */
    private fun abs(path: String): Path = Path.of(path).toAbsolutePath().normalize()

    @Test fun defaultsToTheCodeassistFolderInTheUserHome() {
        val home = DesktopPaths.home(env = { null }, userHome = "/home/tyron", portableRoot = null)
        assertEquals(abs("/home/tyron/.codeassist"), home)
    }

    @Test fun theEnvironmentOverrideWins() {
        val home = DesktopPaths.home(
            env = { if (it == DesktopPaths.HOME_ENV) "/data/codeassist" else null },
            userHome = "/home/tyron",
            portableRoot = Path.of("/portable"),
        )
        assertEquals(abs("/data/codeassist"), home)
    }

    @Test fun aBlankOverrideIsIgnored() {
        val home = DesktopPaths.home(env = { "   " }, userHome = "/home/tyron", portableRoot = null)
        assertEquals(abs("/home/tyron/.codeassist"), home)
    }

    @Test fun aPortableCopyKeepsItsDataBesideItself() {
        val home = DesktopPaths.home(env = { null }, userHome = "/home/tyron", portableRoot = Path.of("/usb/CodeAssist"))
        assertEquals(abs("/usb/CodeAssist/data"), home)
    }

    @Test fun onlyTheFolderWithTheMarkerIsPortable() {
        val marker = DesktopPaths.PORTABLE_MARKER
        val usb = Path.of("/usb/CodeAssist")
        val root = DesktopPaths.portableRoot(
            candidates = listOf(Path.of("/opt/CodeAssist"), usb),
            exists = { it.fileName?.toString() == marker && it.parent == usb },
        )
        assertEquals(abs("/usb/CodeAssist"), root)
        assertEquals(
            null,
            DesktopPaths.portableRoot(candidates = listOf(Path.of("/opt/CodeAssist")), exists = { false }),
        )
    }

    @Test fun theFilesLiveUnderTheHome() {
        val home = Path.of("/data/codeassist")
        assertEquals(Path.of("/data/codeassist/projects"), DesktopPaths.projectsRoot(home))
        assertEquals(Path.of("/data/codeassist/logs"), DesktopPaths.logsDir(home))
        assertEquals(Path.of("/data/codeassist/desktop-window.properties"), DesktopPaths.windowStateFile(home))
    }
}
