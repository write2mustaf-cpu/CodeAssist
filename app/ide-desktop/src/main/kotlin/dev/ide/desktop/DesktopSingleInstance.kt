package dev.ide.desktop

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Base64

/**
 * Keeps one IDE process per user and hands a second launch's arguments to the first.
 *
 * A desktop IDE is heavy (a bundled JVM, indexes, a language stack), so double-clicking a second project in
 * Explorer must not start a second one: it should open in the window already running. The primary instance
 * listens on a loopback port; a later launch connects, sends its arguments and exits.
 *
 * The port is fixed, so a second launch knows where to look without a discovery step. A handshake token, read
 * from a file only the user can read, keeps another local account (or a stray process that finds the port) from
 * driving the running IDE. When the port is taken by something else entirely, the launch falls back to starting
 * normally rather than refusing to start.
 */
internal class DesktopSingleInstance(
    private val port: Int,
    private val token: String,
    private val onRequest: (List<String>) -> Unit,
) : AutoCloseable {

    private var server: ServerSocket? = null
    private var acceptThread: Thread? = null

    /** The port actually bound (the fixed one, or the ephemeral one when [port] was 0). */
    val boundPort: Int get() = server?.localPort ?: port

    /**
     * Binds the loopback port. Returns true when this process is the primary instance; false when another
     * instance holds the port (call [forward] to hand it the arguments) or when the port is unusable.
     */
    fun start(): Boolean {
        val socket = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 8)
            }
        } catch (e: BindException) {
            return false
        } catch (e: Exception) {
            return false
        }
        server = socket
        val thread = Thread({ acceptLoop(socket) }, "codeassist-single-instance").apply {
            isDaemon = true
            setUncaughtExceptionHandler { _, _ -> }
        }
        acceptThread = thread
        thread.start()
        return true
    }

    /** Sends [args] to the primary instance. True when it accepted them. */
    fun forward(args: List<String>, timeoutMs: Int = 2000): Boolean = forwardTo(boundPort, token, args, timeoutMs)

    override fun close() {
        runCatching { server?.close() }
        server = null
        acceptThread?.let { runCatching { it.join(500) } }
        acceptThread = null
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: return
            runCatching { client.use(::serve) }
        }
    }

    private fun serve(client: Socket) {
        client.soTimeout = 2000
        val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))
        val greeting = reader.readLine() ?: return
        if (greeting != token) {
            client.getOutputStream().write("NO\n".toByteArray(StandardCharsets.UTF_8))
            return
        }
        val args = buildList {
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break // the client's end-of-request marker
                add(String(Base64.getDecoder().decode(line), StandardCharsets.UTF_8))
            }
        }
        onRequest(args)
        client.getOutputStream().write("OK\n".toByteArray(StandardCharsets.UTF_8))
        client.getOutputStream().flush()
    }

    companion object {
        /** A fixed, unprivileged loopback port, the same for every launch. */
        const val DEFAULT_PORT = 41417

        private const val TOKEN_FILE = "desktop-instance.token"

        /**
         * The handshake token: a random value generated once and kept in [home]. Readable by the user only
         * (best-effort on Windows, where the POSIX modes do not apply).
         */
        fun token(home: Path): String {
            val file = home.resolve(TOKEN_FILE)
            runCatching { Files.createDirectories(home) }
            runCatching { Files.readString(file).trim() }
                .getOrNull()
                ?.takeIf { it.length >= 32 }
                ?.let { return it }
            val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
            val token = bytes.joinToString("") { "%02x".format(it) }
            runCatching {
                Files.writeString(file, token)
                runCatching {
                    Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"))
                }
            }
            return token
        }

        /** Connects to [port] and hands it [args]. False when nothing is listening or it rejected the token. */
        fun forwardTo(port: Int, token: String, args: List<String>, timeoutMs: Int = 2000): Boolean {
            val socket = runCatching {
                Socket().apply {
                    connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), timeoutMs)
                    soTimeout = timeoutMs
                }
            }.getOrNull() ?: return false
            return socket.use {
                runCatching {
                    val out = it.getOutputStream()
                    out.write((token + "\n").toByteArray(StandardCharsets.UTF_8))
                    for (arg in args) {
                        val encoded = Base64.getEncoder().encodeToString(arg.toByteArray(StandardCharsets.UTF_8))
                        out.write((encoded + "\n").toByteArray(StandardCharsets.UTF_8))
                    }
                    out.write("\n".toByteArray(StandardCharsets.UTF_8))
                    out.flush()
                    val reply = BufferedReader(InputStreamReader(it.getInputStream(), StandardCharsets.UTF_8)).readLine()
                    reply == "OK"
                }.getOrDefault(false)
            }
        }
    }
}
