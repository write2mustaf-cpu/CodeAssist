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
    fun aLogWithANonUtf8ByteStillReportsTheLinesAroundIt() {
        // A Windows tool writing in its console codepage, or a multi-byte character cut by a kill: one bad byte
        // must cost that character, not the whole report.
        val log = dir.resolve("codeassist.log")
        val text = "first line\nتسجيل بالعربية\n" + "cut: \u00FF\u00FE\n" + "last line\n"
        Files.write(log, text.toByteArray(Charsets.ISO_8859_1))
        val report = DesktopDiagnostics.report(home = dir, projectsRoot = null, logFile = log, recentRecords = 10)
        assertTrue("last line" in report, "the tail was dropped because of one bad byte")
        assertTrue("first line" in report)
        assertFalse("no log file" in report)
    }

    @Test
    fun aMissingLogSaysSoInsteadOfPretendingTheRunWasClean() {
        val report = DesktopDiagnostics.report(home = dir, projectsRoot = null, logFile = dir.resolve("none.log"))
        assertTrue("no log file" in report)
    }
}
