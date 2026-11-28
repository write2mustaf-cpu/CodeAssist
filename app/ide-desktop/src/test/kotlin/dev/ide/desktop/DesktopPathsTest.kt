package dev.ide.desktop

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

/** The app's data root, which a portable copy or a test run can point somewhere else. */
class DesktopPathsTest {

    @Test fun defaultsToTheCodeassistFolderInTheUserHome() {
        val home = DesktopPaths.home(env = { null }, userHome = "/home/tyron")
        assertEquals(Path.of("/home/tyron/.codeassist"), home)
    }

    @Test fun theEnvironmentOverrideWins() {
        val home = DesktopPaths.home(env = { if (it == DesktopPaths.HOME_ENV) "/data/codeassist" else null }, userHome = "/home/tyron")
        assertEquals(Path.of("/data/codeassist"), home)
    }

    @Test fun aBlankOverrideIsIgnored() {
        val home = DesktopPaths.home(env = { "   " }, userHome = "/home/tyron")
        assertEquals(Path.of("/home/tyron/.codeassist"), home)
    }

    @Test fun theFilesLiveUnderTheHome() {
        val home = Path.of("/data/codeassist")
        assertEquals(Path.of("/data/codeassist/projects"), DesktopPaths.projectsRoot(home))
        assertEquals(Path.of("/data/codeassist/logs"), DesktopPaths.logsDir(home))
        assertEquals(Path.of("/data/codeassist/desktop-window.properties"), DesktopPaths.windowStateFile(home))
    }
}
