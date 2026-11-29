# Changelog

## 3.51.0

A hardening release. No feature was removed and no behaviour changed for a healthy machine; each fix below
targets the case where something outside the IDE stalls — a tool that wedges, a model stream that dies, a
window that stops painting, or the process being killed with unsaved work.

### Fixed

- **A preview of a Kotlin Multiplatform `expect`/`actual` pair rendered the wrong declaration** (`lang-kotlin`).
  The cross-file preview expander asked for "the file declaring this type" and got the bodiless `expect` class
  first, so the preview ran a declaration with no bodies. The expander now collects every file declaring the
  FQN (`KotlinSymbolService.sourceFilesDeclaringType`), skips a merged declaration that has no bodies, and keeps
  the one with the most lowerable members.
- **A wedged native tool blocked its build thread forever** (`android-support`). `Subprocess` read the merged
  stream to EOF and then waited for the exit code, so a tool that never closed its pipe (a half-downloaded
  `aapt2`, a file lock held on Windows, a driver hang) left the build stuck with no error. Every tool now runs
  under a 15-minute budget (`Subprocess.DEFAULT_TIMEOUT_MS`); on expiry the process **and its descendants** are
  killed (`ProcessHandle.descendants()`, guarded so it is a no-op on Android's `java.lang.Process`) and the
  build fails with `"<tool> timed out after 900s and was killed"` instead of hanging. The `fatalLine` reaper
  now kills the tree as well, so a forked VM that spawns workers leaves nothing behind.
- **A dead model stream hung a chat turn forever** (`agent-impl`). The transport deliberately has no read
  timeout (a reasoning model may go minutes between deltas), so a half-open connection after a network switch
  meant no EOF and no error, ever. `OkHttpLlmTransport` now tracks the last received event and fails the
  stream as a retryable `NETWORK` error when nothing arrives for `DEFAULT_STREAM_IDLE_MS`, which lets the
  existing retry/fallback path take over. `idleTimeoutMs = 0` disables the guard.
- **A frozen desktop window left no trace** (`ide-desktop`). The Android app reported a blocked main thread;
  the desktop build did not. `startMainThreadWatchdog` now runs in `Main.kt` and feeds the same
  `backend.reportMainStall(...)` path, so a stall is named with its stack, its real duration, and the plugin
  blamed for it — and the window is disposed with the composable.
- **Unsaved buffers were lost when the process died** (`ide-core`, `ide-ui-core`). Editing a tab now snapshots
  it as a draft 1.5 s after typing stops (debounced, off the UI thread), restores it as a *modified* tab on the
  next open of the same file, and discards it on save or when it turns out to equal the file on disk.
- **`LearnCatalogCodecTest` failed on every run** (`ide-core`): the test asserted the seasonal window `11-28`
  while the shipped constant is `11-23`, so the suite was red before any of the above landed. Corrected to the
  shipped value; the 9 tests in that class pass.

### Fixed (idle CPU, diagnostics, test helper)

- **One non-UTF-8 byte in the log dropped the whole log from the report** (`ide-desktop`). `tailOf` read the
  file with a strict UTF-8 reader, so a tool printing in a Windows console codepage — or a multi-byte character
  cut in half by a kill — made the read throw and the report fall back to `no log file`, losing the history that
  explains the crash. The tail is now decoded with replacement: the bad character becomes `?`, the rest of the
  log survives. Verified by a test that writes invalid bytes around Arabic lines (it fails without the fix).

- **An idle window burned a core on the seasonal decoration** (`ide-ui-components`, `ide-ui`). The winter and
  Halloween art — the drifting snow behind Home, the rocking snowman, the bobbing ghost — ran on
  `rememberInfiniteTransition`, which asks the renderer for a frame every frame. Measured on the desktop build
  with Skiko's software renderer, an idle project list held the AWT event thread at **98.7% of a core**; with
  the season forced off it was 0%. Decoration now advances on an 80 ms tick (`rememberAmbientRamp`), stops
  writing when the window loses focus, and pauses once pointer and keyboard have been quiet for 20 s
  (`AmbientActivity`), which takes the same idle window to **0%**. The art resumes on the next event.
- **The diagnostics report carried no history** (`ide-desktop`). `--diagnostics` read only the current
  process's in-memory log ring, so a report written after a crash — or by the flag itself — said
  `Recent log (0 of 0 records) (empty)` while `logs/codeassist.log` held thousands of lines. The report now
  carries the tail of the log file (400 lines, read line by line so a multi-megabyte log is not loaded whole).
- **A test helper swallowed its own timeout** (`ide-core`, tests). `awaitIndexed` in
  `AndroidCustomViewCompletionTest` and `XmlLayoutInspectionE2ETest` stopped waiting at its deadline and
  carried on, so a stalled index surfaced as a confusing assertion failure. It now fails with the index status.

### Added

- `DraftService` (read/write/discard, with a `None` implementation) on the backend aggregator, implemented by
  `DraftBackend` under the user's CodeAssist home, so drafts never land inside a project.
- `run.bat`: run the desktop IDE, build the portable app image, or run the desktop tests from a Windows
  checkout, with a readable error when no JDK is found.
- `MainThreadWatchdogTest`, `DraftBackendTest`, `DraftRestoreTest`, `SubprocessWatchdogTest`, `StreamStallTest`:
  the regressions above, reproduced as tests.

### Version

`versionCode` 141 → 142, `versionName` 3.50.1 → 3.51.0. The Android app, the desktop installers and the iOS
`APP_VERSION` all read this one value.
