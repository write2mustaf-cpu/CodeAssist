package dev.ide.desktop

import dev.ide.platform.log.LogLevel
import dev.ide.platform.log.LogRecord
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The desktop log file. Its job is to exist after a crash, so the cases that matter are: it writes, it stays
 * bounded, and a broken directory never takes the IDE down with it.
 */
class RotatingFileLogSinkTest {

    private fun record(message: String, tag: String = "test") =
        LogRecord(LogLevel.INFO, tag, message, null, 1_700_000_000_000L, "main")

    @Test fun recordsAreAppendedToTheFile() {
        val dir = Files.createTempDirectory("log-sink")
        RotatingFileLogSink(dir).use { sink ->
            sink.log(record("hello"))
            sink.log(record("world"))
        }
        val text = Files.readString(dir.resolve("codeassist.log"))
        assertTrue(text.contains("test: hello"), text)
        assertTrue(text.contains("test: world"), text)
        assertTrue(text.contains("INFO"), text)
        assertTrue(text.contains("[main]"), text)
    }

    @Test fun aThrowableIsWrittenWithItsStackTrace() {
        val dir = Files.createTempDirectory("log-sink")
        RotatingFileLogSink(dir).use { sink ->
            sink.log(LogRecord(LogLevel.ERROR, "build", "failed", IllegalStateException("boom"), 1L, "worker"))
        }
        val text = Files.readString(dir.resolve("codeassist.log"))
        assertTrue(text.contains("ERROR"), text)
        assertTrue(text.contains("IllegalStateException: boom"), text)
        assertTrue(text.contains("at dev.ide.desktop"), text)
    }

    @Test fun theFileIsRotatedAndStaysBounded() {
        val dir = Files.createTempDirectory("log-sink")
        RotatingFileLogSink(dir, maxBytes = 80, maxFiles = 3).use { sink ->
            repeat(40) { sink.log(record("line $it")) }
        }
        assertTrue(Files.exists(dir.resolve("codeassist.log")))
        assertTrue(Files.exists(dir.resolve("codeassist.1.log")))
        assertFalse(Files.exists(dir.resolve("codeassist.3.log")), "at most maxFiles-1 archives are kept")
        val files = Files.list(dir).use { it.toList() }
        assertTrue(files.size <= 3, "unexpected files: $files")
    }

    @Test fun anUnwritableDirectoryDoesNotThrow() {
        val notADirectory = Files.createTempFile("log-sink", ".file")
        RotatingFileLogSink(notADirectory).use { sink ->
            sink.log(record("ignored"))
        }
        assertTrue(Files.isRegularFile(notADirectory))
    }

    @Test fun itAppendsToAnExistingFile() {
        val dir = Files.createTempDirectory("log-sink")
        Files.writeString(dir.resolve("codeassist.log"), "earlier\n")
        RotatingFileLogSink(dir).use { sink -> sink.log(record("later")) }
        val text = Files.readString(dir.resolve("codeassist.log"))
        assertTrue(text.startsWith("earlier"), text)
        assertTrue(text.contains("later"), text)
    }

    @Test fun theFormattedLineCarriesTheSource() {
        val record = LogRecord(LogLevel.WARN, "plugin", "careful", null, 1L, "main", source = "com.example")
        val line = formatLogRecord(record)
        assertTrue(line.contains("WARN"), line)
        assertTrue(line.contains("com.example/plugin: careful"), line)
    }
}
