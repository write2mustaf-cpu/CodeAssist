package dev.ide.core

import dev.ide.core.backend.DraftBackend
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The draft store is what makes an unsaved buffer survive a crash: it must round-trip exactly (including paths
 * Windows would reject as file names, and non-ASCII paths), replace an older draft, and never hand a tab
 * another file's text.
 */
class DraftBackendTest {

    private val home = createTempDirectory("drafts")

    @Test
    fun aDraftRoundTripsForAwkwardPaths() {
        val store = DraftBackend(home)
        val paths = listOf(
            """C:\Users\مستخدم\My Projects\App\src\Main.kt""",
            "/home/user/مشروع/app/src/Main.kt",
            "relative/with spaces/and#hash?.kt",
        )
        paths.forEach { path ->
            val text = "fun x() = \"" + path + "\"\n"
            store.write(path, text)
            assertEquals(text, store.read(path), "round-trips $path")
        }
    }

    @Test
    fun writingAgainReplacesTheOlderDraft() {
        val store = DraftBackend(home)
        store.write("/p/A.kt", "one\n")
        store.write("/p/A.kt", "two\n")
        assertEquals("two\n", store.read("/p/A.kt"))
    }

    @Test
    fun discardForgetsOnlyThatPath() {
        val store = DraftBackend(home)
        store.write("/p/A.kt", "a\n")
        store.write("/p/B.kt", "b\n")
        store.discard("/p/A.kt")
        assertNull(store.read("/p/A.kt"))
        assertEquals("b\n", store.read("/p/B.kt"))
    }

    @Test
    fun aCorruptOrForeignFileIsNotReturned() {
        val store = DraftBackend(home)
        store.write("/p/A.kt", "a\n")
        // The stored first line is the guard: a hash collision (or a truncated write) must not be trusted.
        Files.writeString(store.fileFor("/p/A.kt"), "/p/Other.kt\na\n", UTF_8)
        assertNull(store.read("/p/A.kt"))
        Files.delete(store.fileFor("/p/A.kt"))
        assertNull(store.read("/p/A.kt"), "no file is no draft")
    }
}
