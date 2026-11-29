package dev.ide.desktop

import dev.ide.ui.ext.AppKeys
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.ide.core.IdeServicesBackend
import dev.ide.core.project.ProjectManager
import dev.ide.core.sdk.BundledAndroidToolchain
import dev.ide.desktop.run.DesktopApkInstaller
import dev.ide.desktop.store.registerDesktopStore
import dev.ide.platform.log.Log
import dev.ide.ui.CodeAssistApp
import dev.ide.ui.editor.preview.ImageSceneComposer
import dev.ide.ui.editor.preview.OffscreenPreviewRenderer
import dev.ide.ui.ext.PreviewSnapshots
import dev.ide.ui.platform.LocalWindowTitleBar
import java.awt.Dimension
import java.awt.EventQueue
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.roundToInt
import kotlin.system.exitProcess

/**
 * Launches the CodeAssist desktop IDE. Projects live under a real projects root (`~/.codeassist/projects`
 * by default, one workspace dir each); a [ProjectManager] creates/opens/lists them and the IDE supports
 * live in-session switching. The IDE starts on the project picker; a first-run user creates a project from
 * there (or via the onboarding tour's final step).
 *
 * Windows launches it from a shortcut, from Explorer ("Open with", a folder dropped on the executable) or from
 * a terminal. All three arrive as arguments, so the command line is parsed before anything heavy starts:
 * `--version` and `--diagnostics` exit without a window, and a project path opens straight into the editor. A
 * second launch hands its path to the instance already running (see [DesktopSingleInstance]) instead of paying
 * for another JVM.
 */
fun main(args: Array<String>) {
    val startedAt = System.nanoTime()
    try {
        startIde(args, startedAt)
    } catch (fatal: Throwable) {
        // Nothing is on screen yet, so this is the only trace the user could be pointed at.
        val home = DesktopPaths.home()
        DesktopCrashReporter.writeCrash(home, DesktopPaths.projectsRoot(home), Thread.currentThread(), fatal)
        exitProcess(1)
    }
}

private fun startIde(args: Array<String>, startedAt: Long) {
    val options = DesktopCommandLine.parse(args.toList())
    options.error?.let { message ->
        System.err.println("CodeAssist: $message")
        System.err.println(DesktopCommandLine.USAGE)
        exitProcess(2)
    }
    // `--lang ar` runs the interface in Arabic on a Windows whose display language is not: the resources and the
    // layout direction both follow the default locale, so it is set before anything reads it.
    options.language?.let { Locale.setDefault(Locale.forLanguageTag(it)) }

    when (val intent = options.intent) {
        DesktopIntent.ShowHelp -> {
            println(DesktopCommandLine.USAGE)
            return
        }
        DesktopIntent.ShowVersion -> {
            println("CodeAssist ${BuildInfo.VERSION} (${BuildInfo.BUILD_DATE})")
            return
        }
        is DesktopIntent.WriteDiagnostics -> {
            val home = DesktopPaths.home()
            val file = intent.output ?: DesktopDiagnostics.defaultFile(home)
            val projectsRoot = options.projectsRoot ?: DesktopPaths.projectsRoot(home)
            val report = DesktopDiagnostics.report(
                home,
                projectsRoot,
                logFile = DesktopPaths.logsDir(home).resolve("codeassist.log"),
            )
            val written = DesktopDiagnostics.write(file, report)
            if (written == null) {
                System.err.println("CodeAssist: could not write the diagnostics report to $file")
                exitProcess(1)
            }
            // A packaged Windows build has no console, so the path printed below is not enough: keep a copy under
            // a stable name and show the folder.
            DesktopDiagnostics.write(DesktopDiagnostics.latestFile(home), report)
            println(written)
            DesktopDiagnostics.reveal(written)
            return
        }
        DesktopIntent.Launch, is DesktopIntent.OpenProject -> Unit
    }

    System.setProperty("apple.awt.application.appearance", "system")
    System.setProperty("apple.awt.application.name", "CodeAssist")
    // Survive an unexpected exception on the AWT event thread (e.g. the live-preview interpreter crashing deep
    // in Compose's measure/semantics pass on a half-typed buffer) instead of taking the whole IDE down.
    AwtThreadGuard.install()
    // A program the user runs shares this process, so the OS Quit (Cmd+Q) on its window would quit the IDE.
    QuitGuard.install()
    // The Android toolchain the app ships (android.jar, the desugar stubs, aapt2), staged into the app resources by
    // the build: Android projects build with no SDK installed. Absent when run from a classpath without them.
    System.getProperty("compose.application.resources.dir")
        ?.let { Path.of(it, "android-toolchain") }
        ?.takeIf { Files.isDirectory(it) }
        ?.let { System.setProperty(BundledAndroidToolchain.DIR_PROPERTY, it.toString()) }

    val home = DesktopPaths.home()
    // Everything the IDE logs also goes to a rotating file: a launch from Explorer has no console, so without
    // this a crash or a failed build leaves nothing behind to look at.
    val logFile = RotatingFileLogSink(DesktopPaths.logsDir(home))
    Log.addSink(logFile)
    val log = Log.logger("desktop")

    val projectsRoot = (
        options.projectsRoot
            ?: System.getProperty("codeassist.projects.root")?.let(Path::of)
            ?: DesktopPaths.projectsRoot(home)
        ).toAbsolutePath().normalize()

    DesktopCrashReporter.install(home) { projectsRoot }
    log.info(
        "CodeAssist ${BuildInfo.VERSION} starting: home=$home projects=$projectsRoot " +
            "language=${Locale.getDefault().toLanguageTag()}",
    )

    // One IDE per user: a second launch hands its request here and exits. The queue is drained on a daemon
    // thread and turned into a Compose state change, which is what the window recomposes on.
    val requests = LinkedBlockingQueue<List<String>>()
    val initialTarget = (options.intent as? DesktopIntent.OpenProject)?.path
    val initialIsPackage = initialTarget != null && isProjectPackage(initialTarget)
    var pendingOpenPath by mutableStateOf(if (initialIsPackage) null else initialTarget?.toString())
    var pendingImport by mutableStateOf((options.intent as? DesktopIntent.OpenProject)?.import == true)
    var pendingPackage by mutableStateOf(if (initialIsPackage) initialTarget?.toString() else null)
    val instance = if (options.singleInstance) {
        DesktopSingleInstance(DesktopSingleInstance.DEFAULT_PORT, DesktopSingleInstance.token(home)) { requests.offer(it) }
    } else {
        null
    }
    val primary = instance?.start() == true
    if (instance != null && !primary) {
        val forwarded = when (val intent = options.intent) {
            is DesktopIntent.OpenProject ->
                if (options.projectsRoot == null) {
                    val flag = if (intent.import) "--import" else "--open"
                    instance.forward(listOf(flag, intent.path.toString()))
                } else {
                    false
                }
            else -> instance.forward(emptyList())
        }
        if (forwarded) {
            log.info("Handed the launch to the running instance")
            println("CodeAssist is already running; the request was handed to it.")
            return
        }
        log.warn("Port ${DesktopSingleInstance.DEFAULT_PORT} is not usable for the single-instance guard; starting anyway")
    }
    if (primary) {
        Thread({
            while (true) {
                val request = runCatching { requests.take() }.getOrNull() ?: break
                if (request.isNotEmpty()) {
                    val parsed = DesktopCommandLine.parse(request)
                    (parsed.intent as? DesktopIntent.OpenProject)?.let { open ->
                        if (isProjectPackage(open.path)) {
                            pendingPackage = open.path.toString()
                        } else {
                            pendingOpenPath = open.path.toString()
                            pendingImport = open.import
                        }
                    }
                }
                EventQueue.invokeLater { java.awt.Window.getWindows().firstOrNull { w -> w.isVisible }?.toFront() }
            }
        }, "codeassist-open-requests").apply { isDaemon = true }.start()
    }

    // Android Run installs and opens the app on a connected device over adb (found, not bundled).
    val manager = ProjectManager.desktop(projectsRoot, apkInstaller = DesktopApkInstaller())
    // The online store (catalog, sign-in, publishing). Registered before the backend, which resolves it once.
    val storeSignIn = registerDesktopStore(manager, projectsRoot.resolveSibling("store-session"))

    // Start with no project open: the picker is shown (projectEpoch stays 0), and opening a project from it
    // creates that project's IdeServices on demand. The download cache is still shared across projects via
    // the ProjectManager (sharedCachesRoot = projects-root parent), so deps resolve once.
    val backend = IdeServicesBackend(initial = null, manager = manager)
    // The owned layout renderer draws through Compose; the layout services hand its output to plugins as pixels.
    val layoutFonts = androidx.compose.ui.text.font.createFontFamilyResolver()
    backend.ownedLayoutRasterizer = dev.ide.core.backend.OwnedLayoutRasterizer { r, w, h ->
        dev.ide.ui.editor.preview.rasterizeOwnedLayout(r, w, h, layoutFonts)
    }
    storeSignIn?.onRedirect = { redirect ->
        backend.store.completeSignIn(redirect)
        // The browser has the focus now; bring the IDE back, where the sign-in shows up.
        java.awt.EventQueue.invokeLater {
            runCatching { java.awt.Desktop.getDesktop().requestForeground(true) }
            java.awt.Window.getWindows().firstOrNull { it.isVisible }?.toFront()
        }
    }
    // Live @Preview rendering on desktop: the interpreter drives Compose for Desktop (see
    // DesktopComposePreviewHost). The backend instance is stable across project switches.
    val previewHost = DesktopComposePreviewHost(backend)
    // The same previews rendered off screen, for the AI agent to look at a file the user has not opened.
    PreviewSnapshots.registerHeadless(OffscreenPreviewRenderer(backend, previewHost, ImageSceneComposer()))

    val windowStore = DesktopWindowStateStore(DesktopPaths.windowStateFile(home))
    val savedWindow = fitToScreens(windowStore.load(), DesktopDiagnostics.screenBounds())

    application {
        val state = rememberWindowState(
            size = DpSize(savedWindow.width.dp, savedWindow.height.dp),
            position = if (savedWindow.x != null && savedWindow.y != null) {
                WindowPosition.Absolute(savedWindow.x.dp, savedWindow.y.dp)
            } else {
                WindowPosition.PlatformDefault
            },
            placement = if (savedWindow.maximized) WindowPlacement.Maximized else WindowPlacement.Floating,
        )
        fun persistWindow() {
            val maximized = state.placement == WindowPlacement.Maximized
            val position = state.position
            windowStore.save(
                SavedWindowState(
                    // A maximized window's size is the screen's: keep the restored size instead.
                    width = if (maximized) savedWindow.width else state.size.width.value.roundToInt(),
                    height = if (maximized) savedWindow.height else state.size.height.value.roundToInt(),
                    x = (position as? WindowPosition.Absolute)?.x?.value?.roundToInt() ?: savedWindow.x,
                    y = (position as? WindowPosition.Absolute)?.y?.value?.roundToInt() ?: savedWindow.y,
                    maximized = maximized,
                ),
            )
        }
        Window(
            onCloseRequest = {
                persistWindow()
                exitApplication()
            },
            state = state,
            title = "CodeAssist",
            // An app shortcut pressed while nothing in the window has focus (the root listener inside the app
            // only hears keys that reach a focused node). Runs only for a key the content did not consume.
            onKeyEvent = { AppKeys.onKey(it) },
        ) {
            window.minimumSize = Dimension(SavedWindowState.MIN_WIDTH, SavedWindowState.MIN_HEIGHT)
            // The number a slow start is diagnosed from; the picker's first frame is what the user waits for.
            LaunchedEffect(Unit) {
                log.info("window shown in ${(System.nanoTime() - startedAt) / 1_000_000} ms")
            }
            // A frozen window in a packaged app leaves no trace by itself: name the stall and its stack, and let
            // the backend blame an installed plugin (the report the Android watchdog sends as well).
            val mainThreadWatchdog = remember {
                startMainThreadWatchdog { frames, durationMs ->
                    runCatching {
                        backend.reportMainStall(frames, durationMs, System.nanoTime() / 1_000_000, foreground = true)
                    }
                }
            }
            DisposableEffect(mainThreadWatchdog) {
                onDispose { mainThreadWatchdog.stop() }
            }
            // Remembered: the app state is keyed on it, so a new instance on recomposition (the title bar's height
            // changes whenever the editor is left) would start the app over and land back in the editor.
            val fileActions = remember { DesktopFileActions(backend) }
            DisposableEffect(window) {
                QuitGuard.ideWindow = window
                onDispose { if (QuitGuard.ideWindow === window) QuitGuard.ideWindow = null }
            }
            // IntelliJ-style: the app draws the title bar (the editor's top bar, or a plain strip elsewhere)
            // with the native window controls on top of it.
            CompositionLocalProvider(LocalWindowTitleBar provides rememberJbrWindowTitleBar(window, state)) {
                CodeAssistApp(
                    backend,
                    fileActions = fileActions,
                    composePreviewHost = previewHost,
                    // A path handed in by the command line or by a second launch: opened once, then cleared so
                    // the same request arriving again is a fresh change.
                    importPackagePath = pendingPackage,
                    onImportPackagePathHandled = { pendingPackage = null },
                    openProjectRequest = pendingOpenPath,
                    importOpenProjectRequest = pendingImport,
                    onOpenProjectRequestHandled = { pendingOpenPath = null },
                )
            }
        }
    }
    instance?.close()
    backend.close()
    logFile.close()
}

/** A `.caproj` package, as opposed to a project folder: double-clicked from Explorer, it is an import. */
private fun isProjectPackage(path: Path): Boolean =
    !Files.isDirectory(path) && path.fileName?.toString()?.endsWith(".caproj", ignoreCase = true) == true
