package dev.ide.desktop

import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * One IDE per user: a second launch hands its request to the running instance instead of starting another JVM.
 * These run on an ephemeral port, so they do not need the fixed one the app uses.
 */
class DesktopSingleInstanceTest {

    private fun await(timeoutMs: Long = 3000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(20)
        }
        return condition()
    }

    @Test fun aSecondLaunchIsForwardedToThePrimary() {
        val received = CopyOnWriteArrayList<List<String>>()
        val primary = DesktopSingleInstance(0, "secret-token") { received += it }
        assertTrue(primary.start(), "the first instance should become the primary")
        try {
            assertTrue(DesktopSingleInstance.forwardTo(primary.boundPort, "secret-token", listOf("--open", "/tmp/demo")))
            assertTrue(await { received.isNotEmpty() })
            assertEquals(listOf("--open", "/tmp/demo"), received.first())
        } finally {
            primary.close()
        }
    }

    @Test fun argumentsSurviveEncoding() {
        val received = CopyOnWriteArrayList<List<String>>()
        val primary = DesktopSingleInstance(0, "t") { received += it }
        assertTrue(primary.start())
        try {
            val path = "/home/user/مشروعي/my app"
            assertTrue(DesktopSingleInstance.forwardTo(primary.boundPort, "t", listOf("--open", path)))
            assertTrue(await { received.isNotEmpty() })
            assertEquals(path, received.first().last())
        } finally {
            primary.close()
        }
    }

    @Test fun anEmptyRequestOnlyRaisesTheWindow() {
        val received = CopyOnWriteArrayList<List<String>>()
        val primary = DesktopSingleInstance(0, "t") { received += it }
        assertTrue(primary.start())
        try {
            assertTrue(DesktopSingleInstance.forwardTo(primary.boundPort, "t", emptyList()))
            assertTrue(await { received.isNotEmpty() })
            assertEquals(emptyList(), received.first())
        } finally {
            primary.close()
        }
    }

    @Test fun aWrongTokenIsRejected() {
        val received = CopyOnWriteArrayList<List<String>>()
        val primary = DesktopSingleInstance(0, "right") { received += it }
        assertTrue(primary.start())
        try {
            assertFalse(DesktopSingleInstance.forwardTo(primary.boundPort, "wrong", listOf("--open", "/tmp/x")))
            assertTrue(received.isEmpty())
        } finally {
            primary.close()
        }
    }

    @Test fun onlyOneInstanceCanBindThePort() {
        val first = DesktopSingleInstance(0, "t") {}
        assertTrue(first.start())
        try {
            val second = DesktopSingleInstance(first.boundPort, "t") {}
            assertFalse(second.start(), "the port is already taken by the primary")
            second.close()
        } finally {
            first.close()
        }
    }

    @Test fun forwardingToNothingFails() {
        assertFalse(DesktopSingleInstance.forwardTo(1, "t", listOf("--open", "/tmp/x"), timeoutMs = 200))
    }

    @Test fun theTokenIsGeneratedOnceAndReused() {
        val home = Files.createTempDirectory("instance-token")
        val first = DesktopSingleInstance.token(home)
        val second = DesktopSingleInstance.token(home)
        assertEquals(first, second)
        assertTrue(first.length >= 32, "a token must not be guessable")
        assertTrue(Files.isRegularFile(home.resolve("desktop-instance.token")))
    }
}
