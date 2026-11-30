// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback.core.crash

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Non-identifying device and app metadata included at the top of each crash entry. */
data class CrashMeta(val appVersion: String, val androidRelease: String, val sdkInt: Int, val device: String)

/** Summary of one stored crash log file. */
data class CrashEntry(val id: String, val timestampMillis: Long, val headline: String, val sizeBytes: Long)

/**
 * Redacts user-specific URLs, credentials, LAN addresses and storage paths from crash text
 * while keeping class names, method names and line numbers intact for debugging.
 */
object CrashLogSanitizer {
    private val urlPattern = Regex("""\b(?:https?|sftp|smb|davs?|ftp)://[^\s)\]"'<>]+""", RegexOption.IGNORE_CASE)
    private val contentUriPattern = Regex("""\bcontent://[^\s)\]"'<>]+""", RegexOption.IGNORE_CASE)
    private val storagePathPattern = Regex("""(?:/storage/emulated/\d+|/sdcard|/mnt/[^\s/]+)/[^\s)\]"',<>]+""")
    private val bearerPattern = Regex("""\bBearer\s+[A-Za-z0-9._~+/=-]+""", RegexOption.IGNORE_CASE)
    private val secretParamPattern = Regex(
        """\b(password|passwd|pwd|token|secret|api[_-]?key|authorization|cookie)\s*([:=])\s*[^\s&;,\])"']+""",
        RegexOption.IGNORE_CASE,
    )
    private val privateIpPattern = Regex(
        """\b(?:10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})\b""",
    )

    fun sanitize(text: String): String {
        var out = urlPattern.replace(text, "[redacted-url]")
        out = contentUriPattern.replace(out, "[redacted-uri]")
        out = storagePathPattern.replace(out, "[redacted-path]")
        out = bearerPattern.replace(out, "Bearer [redacted]")
        out = secretParamPattern.replace(out) { m -> "${m.groupValues[1]}${m.groupValues[2]}[redacted]" }
        return privateIpPattern.replace(out, "[redacted-ip]")
    }
}

/**
 * On-device crash log store. Keeps the latest [maxEntries] sanitized crash reports as plain text
 * files in [dir]. Never touches the network.
 */
class CrashLogStore(
    private val dir: File,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxEntryChars: Int = DEFAULT_MAX_ENTRY_CHARS,
) {
    private val _changes = MutableStateFlow(0L)
    val changes: StateFlow<Long> = _changes.asStateFlow()

    fun record(
        meta: CrashMeta,
        threadName: String,
        throwable: Throwable,
        nowMillis: Long = System.currentTimeMillis(),
    ): File? = runCatching {
        if (!dir.exists()) dir.mkdirs()
        val file = uniqueFile(nowMillis)
        file.writeText(format(meta, threadName, throwable, nowMillis), Charsets.UTF_8)
        prune()
        _changes.update { it + 1L }
        file
    }.getOrNull()

    fun listEntries(): List<CrashEntry> = crashFiles().map { file ->
        CrashEntry(
            id = file.name,
            timestampMillis = parseTimestamp(file.name) ?: file.lastModified(),
            headline = extractHeadline(file),
            sizeBytes = file.length(),
        )
    }

    fun count(): Int = crashFiles().size

    fun readEntry(id: String): String? {
        if (!isSafeEntryName(id)) return null
        val file = File(dir, id)
        return if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    fun readAllCombined(): String = crashFiles()
        .mapNotNull { runCatching { it.readText(Charsets.UTF_8).trimEnd() }.getOrNull() }
        .joinToString("\n\n----------------------------------------\n\n")

    fun exportToFile(target: File): File? {
        val combined = readAllCombined()
        if (combined.isBlank()) return null
        return runCatching {
            target.parentFile?.mkdirs()
            target.writeText(combined + "\n", Charsets.UTF_8)
            target
        }.getOrNull()
    }

    fun clear() {
        crashFiles().forEach { runCatching { it.delete() } }
        _changes.update { it + 1L }
    }

    internal fun format(meta: CrashMeta, threadName: String, throwable: Throwable, nowMillis: Long): String {
        val stack = StringWriter().also { sw -> PrintWriter(sw).use { throwable.printStackTrace(it) } }.toString()
        val header = buildString {
            appendLine("Timestamp: ${formatUtc(nowMillis)}")
            appendLine("App: Scrollback ${meta.appVersion.ifBlank { "unknown" }}")
            appendLine("Android: ${meta.androidRelease} (API ${meta.sdkInt})")
            appendLine("Device: ${meta.device}")
            appendLine("Thread: ${CrashLogSanitizer.sanitize(threadName)}")
            appendLine()
        }
        val full = header + CrashLogSanitizer.sanitize(stack).trimEnd()
        if (full.length <= maxEntryChars) return full
        val marker = "\n... [truncated]"
        return full.substring(0, (maxEntryChars - marker.length).coerceAtLeast(0)) + marker
    }

    private fun crashFiles(): List<File> =
        if (!dir.isDirectory) emptyList()
        else dir.listFiles { f -> f.isFile && isSafeEntryName(f.name) }?.sortedByDescending { it.name } ?: emptyList()

    private fun prune() {
        crashFiles().drop(maxEntries).forEach { runCatching { it.delete() } }
    }

    private fun uniqueFile(nowMillis: Long): File {
        val base = String.format(Locale.US, "%s%013d", FILE_PREFIX, nowMillis)
        val primary = File(dir, "$base$FILE_SUFFIX")
        if (!primary.exists()) return primary
        for (seq in 1 until 100) {
            val candidate = File(dir, "${base}_$seq$FILE_SUFFIX")
            if (!candidate.exists()) return candidate
        }
        return primary
    }

    private fun extractHeadline(file: File): String = runCatching {
        file.useLines { lines ->
            lines.dropWhile { it.isNotBlank() }.dropWhile { it.isBlank() }.firstOrNull()?.trim()?.take(140) ?: file.name
        }
    }.getOrDefault(file.name)

    private fun isSafeEntryName(name: String): Boolean =
        name.startsWith(FILE_PREFIX) && name.endsWith(FILE_SUFFIX) &&
            !name.contains('/') && !name.contains('\\') && !name.contains("..")

    private fun parseTimestamp(name: String): Long? =
        name.removePrefix(FILE_PREFIX).removeSuffix(FILE_SUFFIX).substringBefore('_').toLongOrNull()

    companion object {
        const val DEFAULT_MAX_ENTRIES = 10
        const val DEFAULT_MAX_ENTRY_CHARS = 24_000
        private const val FILE_PREFIX = "crash-"
        private const val FILE_SUFFIX = ".txt"
        private val UTC_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).withZone(ZoneOffset.UTC)

        fun formatUtc(epochMillis: Long): String = UTC_FORMATTER.format(Instant.ofEpochMilli(epochMillis))
    }
}
