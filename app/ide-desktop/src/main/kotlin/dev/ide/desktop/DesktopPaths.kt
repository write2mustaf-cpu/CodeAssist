package dev.ide.desktop

import java.nio.file.Files
import java.nio.file.Path

/**
 * Where the desktop IDE keeps everything that is not a project: settings, caches, logs and the window state.
 *
 * The same `~/.codeassist` directory the project manager already uses, so an existing installation keeps its
 * projects and preferences. Two things override it: `CODESASSIST_HOME`, which a test run or a script uses, and a
 * [PORTABLE_MARKER] file beside the executable, which keeps a copy's data inside the copy so the portable build
 * carries nothing of the user's between machines.
 */
object DesktopPaths {

    const val HOME_ENV = "CODESASSIST_HOME"

    /** An empty file with this name beside `CodeAssist.exe` makes that copy store its data next to itself. */
    const val PORTABLE_MARKER = "codeassist.portable"

    /** The folder a portable copy keeps its data in. */
    const val PORTABLE_DATA_DIR = "data"

    /**
     * The app's data root: `$CODESASSIST_HOME`, else `<folder of a portable copy>/data`, else `~/.codeassist`.
     */
    fun home(
        env: (String) -> String? = System::getenv,
        userHome: String = System.getProperty("user.home"),
        portableRoot: Path? = portableRoot(),
    ): Path {
        val override = env(HOME_ENV)?.trim()?.takeIf { it.isNotEmpty() }
        val base = override?.let(Path::of)
            ?: portableRoot?.resolve(PORTABLE_DATA_DIR)
            ?: Path.of(userHome, ".codeassist")
        return base.toAbsolutePath().normalize()
    }

    /** The folder holding [PORTABLE_MARKER], or null when this copy is not portable. */
    fun portableRoot(
        candidates: List<Path> = launcherDirs(),
        exists: (Path) -> Boolean = { Files.isRegularFile(it) },
    ): Path? = candidates.firstOrNull { exists(it.resolve(PORTABLE_MARKER)) }?.toAbsolutePath()?.normalize()

    /**
     * Every folder a packaged launcher can be in: jpackage's own app path, the app folder Compose points its
     * resources at, and the working directory (a copy unpacked and started from a shell).
     */
    fun launcherDirs(): List<Path> = buildList {
        System.getProperty("jpackage.app-path")?.let { path ->
            runCatching { Path.of(path).parent?.let(::add) }
        }
        System.getProperty("compose.application.resources.dir")?.let { dir ->
            // `<app>/lib/app/resources`, so the app folder itself is three levels up.
            runCatching { Path.of(dir).parent?.parent?.parent?.let(::add) }
        }
        runCatching { add(Path.of("").toAbsolutePath()) }
    }

    /** The default projects root, which the project manager creates one workspace directory under. */
    fun projectsRoot(home: Path): Path = home.resolve("projects")

    /** Rotating log files live here. */
    fun logsDir(home: Path): Path = home.resolve("logs")

    /** The window size/position remembered between launches. */
    fun windowStateFile(home: Path): Path = home.resolve("desktop-window.properties")
}
