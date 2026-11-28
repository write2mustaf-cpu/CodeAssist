package dev.ide.desktop

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * The arguments a Windows shortcut, Explorer's "Open with" or a second launch hands the process. The parser is
 * the only thing standing between a stray path and the IDE, so each documented form is checked here.
 */
class DesktopCommandLineTest {

    private val cwd: Path = Path.of("/work")

    private fun parse(vararg args: String) = DesktopCommandLine.parse(args.toList(), cwd)

    @Test fun noArgumentsStartsNormally() {
        val options = parse()
        assertEquals(DesktopIntent.Launch, options.intent)
        assertNull(options.error)
    }

    @Test fun aBareFolderIsOpened() {
        val intent = assertIs<DesktopIntent.OpenProject>(parse("my-app").intent)
        assertEquals(Path.of("/work/my-app"), intent.path)
        assertEquals(false, intent.import)
    }

    @Test fun anAbsoluteFolderIsOpened() {
        val intent = assertIs<DesktopIntent.OpenProject>(parse("/projects/demo").intent)
        assertEquals(Path.of("/projects/demo"), intent.path)
    }

    @Test fun openAndImportAreExplicit() {
        assertEquals(false, assertIs<DesktopIntent.OpenProject>(parse("--open", "a").intent).import)
        assertEquals(true, assertIs<DesktopIntent.OpenProject>(parse("--import", "a").intent).import)
    }

    @Test fun relativePathsResolveAgainstTheWorkingDirectory() {
        val intent = assertIs<DesktopIntent.OpenProject>(parse("--open", "../other").intent)
        assertEquals(Path.of("/other"), intent.path)
    }

    @Test fun projectsRootIsRemembered() {
        val options = parse("--projects-root", "elsewhere")
        assertEquals(Path.of("/work/elsewhere"), options.projectsRoot)
    }

    @Test fun diagnosticsTakeAnOutputFile() {
        val intent = assertIs<DesktopIntent.WriteDiagnostics>(parse("--diagnostics", "--out", "report.txt").intent)
        assertEquals(Path.of("/work/report.txt"), intent.output)
    }

    @Test fun outWithoutDiagnosticsIsAnError() {
        assertEquals("--out is only valid with --diagnostics", parse("--out", "report.txt").error)
    }

    @Test fun helpAndVersionWinOverEverythingElse() {
        assertEquals(DesktopIntent.ShowHelp, parse("--help", "some-folder").intent)
        assertEquals(DesktopIntent.ShowVersion, parse("-v", "some-folder").intent)
    }

    @Test fun anUnknownOptionIsReported() {
        assertEquals("unknown option: --wat", parse("--wat").error)
    }

    @Test fun aFlagWithoutItsValueIsReported() {
        assertEquals("--open needs a folder or file", parse("--open").error)
        assertEquals("--open needs a folder or file", parse("--open", "--import", "a").error)
    }

    @Test fun twoFoldersAreRejected() {
        assertEquals("only one project folder can be opened at a time", parse("a", "b").error)
    }

    @Test fun doubleDashTreatsTheRestAsAPath() {
        val intent = assertIs<DesktopIntent.OpenProject>(parse("--", "--weird-folder").intent)
        assertEquals(Path.of("/work/--weird-folder"), intent.path)
    }

    @Test fun aLanguageTagIsParsed() {
        assertNull(parse().language)
        assertEquals("ar", parse("--lang", "ar").language)
        assertEquals("ar-SA", parse("--lang", "ar_SA").language)
    }

    @Test fun aBadLanguageTagIsReported() {
        assertEquals("--lang expects a language tag such as ar or ar-SA", parse("--lang", "not a tag").error)
        assertEquals("--lang needs a language tag, e.g. ar", parse("--lang").error)
    }

    @Test fun singleInstanceCanBeTurnedOff() {
        assertEquals(true, parse().singleInstance)
        assertEquals(false, parse("--no-single-instance").singleInstance)
    }
}
