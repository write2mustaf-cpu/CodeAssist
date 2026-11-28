package dev.ide.desktop

import java.nio.file.Path

/**
 * Where the desktop IDE keeps everything that is not a project: settings, caches, logs and the window state.
 *
 * The same `~/.codeassist` directory the project manager already uses, so an existing installation keeps its
 * projects and preferences. `CODESASSIST_HOME` overrides it, which is what a portable copy or a test run uses
 * to keep its data away from the user's.
 */
object DesktopPaths {

    const val HOME_ENV = "CODESASSIST_HOME"

    /** The app's data root: `$CODESASSIST_HOME`, else `~/.codeassist`. */
    fun home(
        env: (String) -> String? = System::getenv,
        userHome: String = System.getProperty("user.home"),
    ): Path {
        val override = env(HOME_ENV)?.trim()?.takeIf { it.isNotEmpty() }
        return (override?.let(Path::of) ?: Path.of(userHome, ".codeassist")).toAbsolutePath().normalize()
    }

    /** The default projects root, which the project manager creates one workspace directory under. */
    fun projectsRoot(home: Path): Path = home.resolve("projects")

    /** Rotating log files live here. */
    fun logsDir(home: Path): Path = home.resolve("logs")

    /** The window size/position remembered between launches. */
    fun windowStateFile(home: Path): Path = home.resolve("desktop-window.properties")
}
