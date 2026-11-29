package dev.ide.desktop

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The report is what a user attaches to a bug: it has to carry the previous run's log, not just this one's. */
class DesktopDiagnosticsTest {

    private val dir: Path = Files.createTempDirectory("codeassist-diagnostics")

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun theReportCarriesTheLastLinesOfTheLogFile() {
        val log = dir.resolve("codeassist.log")
        Files.writeString(log, (1..500).joinToString("\n") { "line $it" })
        val report = DesktopDiagnostics.report(home = dir, projectsRoot = null, logFile = log, recentRecords = 3)
        assertTrue("line 500" in report, "the newest line is missing")
        assertTrue("line 498" in report, "the third-newest line is missing")
        assertFalse("line 497" in report, "more than the requested tail was read")
        assertFalse("(empty)" in report)
    }

    @Test
    fun aMissingLogSaysSoInsteadOfPretendingTheRunWasClean() {
        val report = DesktopDiagnostics.report(home = dir, projectsRoot = null, logFile = dir.resolve("none.log"))
        assertTrue("no log file" in report)
    }
}
