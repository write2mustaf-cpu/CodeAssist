package dev.ide.agent.impl

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A half-open connection (a network switch, a suspended laptop) never delivers EOF, so a streaming request that
 * simply waits for the next delta hangs forever and the turn never ends. The transport bounds the silence.
 */
class StreamStallTest {

    private fun transport(
        idleMs: Long,
        factory: (Request, EventSourceListener) -> EventSource,
    ) = OkHttpLlmTransport(
        idleTimeoutMs = idleMs,
        eventSources = { EventSource.Factory { request, listener -> factory(request, listener) } },
    )

    private fun request() = SseRequest("https://example.invalid/v1/chat", emptyMap(), "{}")

    @Test
    fun aStreamThatGoesSilentFailsInsteadOfWaitingForever() = runBlocking {
        val transport = transport(300) { request, _ ->
            object : EventSource {
                override fun request() = request
                override fun cancel() {}
            }
        }
        val started = System.nanoTime()
        val failure = assertFailsWith<LlmHttpException> {
            withTimeout(30_000) { transport.sse(request()).collect { } }
        }
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0
        assertTrue(failure.retryable, "a dead stream is transient: ${failure.message}")
        assertTrue(failure.message.orEmpty().contains("stopped responding"), failure.message.orEmpty())
        assertTrue(seconds < 25, "the turn must end, not hang (${seconds}s)")
    }

    @Test
    fun anActiveStreamIsNotKilled() = runBlocking {
        val transport = transport(600) { request, listener ->
            val source = object : EventSource {
                override fun request() = request
                override fun cancel() {}
            }
            Thread {
                listener.onEvent(source, null, null, "one")
                listener.onEvent(source, null, null, "two")
                listener.onClosed(source)
            }.apply { isDaemon = true }.start()
            source
        }
        val deltas = withTimeout(10_000) { transport.sse(request()).toList() }
        assertEquals(listOf("one", "two"), deltas)
    }
}
