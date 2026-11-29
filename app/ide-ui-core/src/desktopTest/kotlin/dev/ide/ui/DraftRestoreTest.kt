package dev.ide.ui

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.text.TextRange
import dev.ide.ui.backend.DraftService
import dev.ide.ui.backend.ProjectInfo
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A crash or a kill used to cost every unsaved buffer. The editor now snapshots a dirty tab after a short pause
 * and restores that snapshot as a dirty tab when the path is opened again; these tests drive the real
 * [IdeUiState] over an in-memory backend.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DraftRestoreTest {

    private class Backend : StubBackend(), DraftService {
        val disk = HashMap<String, String>()
        val draftsByPath = HashMap<String, String>()
        override val project: ProjectInfo get() = ProjectInfo("p", "/stub", 0)

        override fun readFile(path: String): String = disk.getValue(path)
        override fun saveFile(path: String, text: String) {
            disk[path] = text
        }

        override val drafts: DraftService get() = this
        override fun write(path: String, text: String) {
            draftsByPath[path] = text
        }
        override fun read(path: String): String? = draftsByPath[path]
        override fun discard(path: String) {
            draftsByPath.remove(path)
        }
    }

    private fun state(backend: Backend, scheduler: TestCoroutineScheduler): IdeUiState {
        val dispatcher = StandardTestDispatcher(scheduler)
        return IdeUiState(backend, mainDispatcher = dispatcher, ioDispatcher = dispatcher)
    }

    @Test
    fun aDraftIsRestoredAsADirtyTab() = runTest {
        val backend = Backend()
        backend.disk["/p/A.kt"] = "val x = 1\n"
        backend.draftsByPath["/p/A.kt"] = "val x = 2\n"
        val state = state(backend, testScheduler)

        state.openSuspend("/p/A.kt", "A.kt")
        val tab = state.active!!
        assertEquals("val x = 2\n", tab.text, "the unsaved draft wins over the disk text")
        assertTrue(tab.modified, "and the tab is dirty, so the user knows it is not on disk")
    }

    @Test
    fun aDraftEqualToTheDiskTextIsDiscardedAndTheTabIsClean() = runTest {
        val backend = Backend()
        backend.disk["/p/A.kt"] = "same\n"
        backend.draftsByPath["/p/A.kt"] = "same\n"
        val state = state(backend, testScheduler)

        state.openSuspend("/p/A.kt", "A.kt")
        val tab = state.active!!
        assertFalse(tab.modified)
        assertFalse(backend.draftsByPath.containsKey("/p/A.kt"), "a stale draft is dropped, not kept forever")
    }

    @Test
    fun aDirtyBufferIsSnapshottedAfterTheDebounceAndDroppedOnSave() = runTest {
        val backend = Backend()
        backend.disk["/p/A.kt"] = "val x = 1\n"
        val state = state(backend, testScheduler)
        state.openSuspend("/p/A.kt", "A.kt")
        val tab = state.active!!

        val effects = launch { state.runSessionEffects() }
        advanceUntilIdle()

        tab.session.replaceRange(0, 0, "// edited\n", TextRange(10))
        Snapshot.sendApplyNotifications() // no Compose frame loop here to deliver the state change
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals("// edited\nval x = 1\n", backend.draftsByPath["/p/A.kt"], "the dirty buffer is on disk")

        state.save(tab)
        advanceUntilIdle()
        assertFalse(backend.draftsByPath.containsKey("/p/A.kt"), "a saved file no longer needs a draft")
        effects.cancel()
    }
}
