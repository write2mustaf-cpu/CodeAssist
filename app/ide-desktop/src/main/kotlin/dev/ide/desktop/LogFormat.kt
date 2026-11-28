package dev.ide.desktop

import dev.ide.platform.log.LogRecord
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val logTimestamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

/** One record as a single line, with the stack trace on the following lines when there is a throwable. */
internal fun formatLogRecord(record: LogRecord, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
    append(logTimestamp.format(Instant.ofEpochMilli(record.timestampMs).atZone(zone)))
    append(' ')
    append(record.level.name.padEnd(5))
    append(' ')
    append('[').append(record.threadName).append("] ")
    record.source?.let { append(it).append('/') }
    append(record.tag).append(": ").append(record.message)
    append('\n')
    record.throwable?.let { append(stackTraceOf(it)) }
}

internal fun stackTraceOf(t: Throwable): String =
    StringWriter().also { sw -> PrintWriter(sw).use { t.printStackTrace(it) } }.toString()
