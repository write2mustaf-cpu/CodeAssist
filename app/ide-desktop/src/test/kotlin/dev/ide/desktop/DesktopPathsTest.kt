package dev.ide.desktop

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

/** The app's data root, which a portable copy or a test run can point somewhere else. */
class DesktopPathsTest {

    @Test fun defaultsToTheCodeassistFolderInTheUserHome() {
        val home = DesktopPaths.home(env = { null }, userHome = "/home/tyron", portableRoot = null)
        assertEquals(Path.of("/home/tyron/.codeassist"), home)
    }

    @Test fun theEnvironmentOverrideWins() {
        val home = DesktopPaths.home(
            env = { if (it == DesktopPaths.HOME_ENV) "/data/codeassist" else null },
            userHome = "/home/tyron",
            portableRoot = Path.of("/portable"),
        )
        assertEquals(Path.of("/data/codeassist"), home)
    }

    @Test fun aBlankOverrideIsIgnored() {
        val home = DesktopPaths.home(env = { "   " }, userHome = "/home/tyron", portableRoot = null)
        assertEquals(Path.of("/home/tyron/.codeassist"), home)
    }

    @Test fun aPortableCopyKeepsItsDataBesideItself() {
        val home = DesktopPaths.home(env = { null }, userHome = "/home/tyron", portableRoot = Path.of("/usb/CodeAssist"))
        assertEquals(Path.of("/usb/CodeAssist/data"), home)
    }

    @Test fun onlyTheFolderWithTheMarkerIsPortable() {
        val marker = DesktopPaths.PORTABLE_MARKER
        val root = DesktopPaths.portableRoot(
            candidates = listOf(Path.of("/opt/CodeAssist"), Path.of("/usb/CodeAssist")),
            exists = { it.fileName?.toString() == marker && it.parent.toString() == "/usb/CodeAssist" },
        )
        assertEquals(Path.of("/usb/CodeAssist"), root)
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
