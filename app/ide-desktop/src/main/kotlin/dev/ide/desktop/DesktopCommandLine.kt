package dev.ide.desktop

import java.nio.file.Path

/** What the process was asked to do. A launch with nothing to open is [Launch]. */
internal sealed interface DesktopIntent {
    /** Open (or, with [import], adopt) the project at [path]. */
    data class OpenProject(val path: Path, val import: Boolean) : DesktopIntent

    /** Write a diagnostics report and exit; [output] is null for the default location. */
    data class WriteDiagnostics(val output: Path?) : DesktopIntent

    data object ShowHelp : DesktopIntent

    data object ShowVersion : DesktopIntent

    /** Start the IDE on the project picker (or the remembered project). */
    data object Launch : DesktopIntent
}

/**
 * The parsed command line. [error] is non-null when the user asked for something impossible (an unknown flag, a
 * flag without its value); the host prints [DesktopCommandLine.USAGE] and the error, then exits non-zero rather
 * than starting the IDE in a state the user did not ask for.
 */
internal data class DesktopOptions(
    val intent: DesktopIntent,
    val projectsRoot: Path? = null,
    val singleInstance: Boolean = true,
    /** A BCP-47 tag (`ar`, `ar-SA`, `pt-BR`) to run the interface in, or null to follow the system language. */
    val language: String? = null,
    val error: String? = null,
)

/**
 * Parses the arguments a Windows shortcut, Explorer's "Open with" or a second launch hands the process.
 *
 * Deliberately small and dependency-free: a bare path is the common case (a folder dropped on the executable),
 * and the flags exist so a script or an installer can be explicit about what it wants.
 */
internal object DesktopCommandLine {

    const val USAGE: String = """CodeAssist — Android and Kotlin IDE

Usage: CodeAssist [options] [project-folder]

  project-folder           Open the CodeAssist project in that folder, or adopt it
                           when it is a Gradle/Android project.
  --open <folder>          The same, stated explicitly.
  --import <folder>        Import the folder as a new project even if it is not
                           a CodeAssist project yet.
  --projects-root <folder> Use a different folder for the project list.
  --lang <tag>             Run the interface in this language (ar, fr, pt-BR…)
                           instead of the Windows display language. Arabic
                           switches the whole layout to right-to-left.
  --diagnostics [--out <file>]
                           Write a diagnostics report and exit.
  --no-single-instance     Start a second IDE instead of handing the request to
                           the one already running.
  --version, -v            Print the version and exit.
  --help, -h, /?           Print this text and exit.
"""

    /** A language tag jpackage, a shortcut or a script may hand us; anything else is reported, not guessed at. */
    private val LANGUAGE_TAG = Regex("^[A-Za-z]{2,3}([-_][A-Za-z0-9]{2,8})*$")

    fun parse(args: List<String>, cwd: Path = Path.of("").toAbsolutePath()): DesktopOptions {
        var projectsRoot: Path? = null
        var singleInstance = true
        var language: String? = null
        var import = false
        var diagnostics = false
        var diagnosticsOut: Path? = null
        var path: Path? = null
        var version = false
        var help = false
        var error: String? = null

        fun resolve(value: String): Path = cwd.resolve(value).normalize()

        var i = 0
        while (i < args.size) {
            val arg = args[i]
            when {
                arg == "--" -> {
                    // Everything after `--` is a path, even when it starts with a dash.
                    val rest = args.drop(i + 1)
                    if (rest.size > 1) error = "only one project folder can be opened at a time"
                    rest.firstOrNull()?.let { path = resolve(it) }
                    break
                }
                arg == "--help" || arg == "-h" || arg == "/?" -> help = true
                arg == "--version" || arg == "-v" -> version = true
                arg == "--import" || arg == "--open" || arg == "--projects-root" || arg == "--out" ||
                    arg == "--lang" -> {
                    val value = args.getOrNull(i + 1)
                    if (value == null || value.startsWith("--")) {
                        error = if (arg == "--lang") "$arg needs a language tag, e.g. ar" else "$arg needs a folder or file"
                    } else {
                        i++
                        when (arg) {
                            "--import" -> {
                                import = true
                                path = resolve(value)
                            }
                            "--open" -> path = resolve(value)
                            "--projects-root" -> projectsRoot = resolve(value)
                            "--out" -> diagnosticsOut = resolve(value)
                            "--lang" -> if (LANGUAGE_TAG.matches(value)) {
                                language = value.replace('_', '-')
                            } else {
                                error = "$arg expects a language tag such as ar or ar-SA"
                            }
                        }
                    }
                }
                arg == "--diagnostics" -> diagnostics = true
                arg == "--no-single-instance" -> singleInstance = false
                arg.startsWith("-") && arg.length > 1 -> error = "unknown option: $arg"
                else -> {
                    if (path != null) error = "only one project folder can be opened at a time"
                    else path = resolve(arg)
                }
            }
            i++
        }

        // `--out` only means something with `--diagnostics`; say so rather than silently ignoring it.
        if (diagnosticsOut != null && !diagnostics && error == null) {
            error = "--out is only valid with --diagnostics"
        }

        val intent = when {
            help -> DesktopIntent.ShowHelp
            version -> DesktopIntent.ShowVersion
            diagnostics -> DesktopIntent.WriteDiagnostics(diagnosticsOut)
            path != null -> DesktopIntent.OpenProject(path!!, import)
            else -> DesktopIntent.Launch
        }
        return DesktopOptions(intent, projectsRoot, singleInstance, language, error)
    }
}
