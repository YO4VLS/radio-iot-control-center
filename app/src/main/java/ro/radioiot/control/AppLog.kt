package ro.radioiot.control

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local event log for hardware and network actions (USB, SDR, MQTT, APRS-IS, navigation).
 * Rotates at 256 KB and keeps three files. Credentials are redacted before writing.
 * Nothing is uploaded; the user copies or shares the text from the Diagnostics screen.
 */
object AppLog {
    private const val MAX_BYTES = 256 * 1024L
    private const val KEEP = 3
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
    private val credentials = listOf(
        Regex("""(?i)\b(pass(?:word|code|phrase)?|token|secret|authorization|bearer|api[_-]?key)(\s*[:=]\s*|\s+)(\S+)"""),
    )

    fun redact(text: String): String =
        credentials.fold(text) { acc, rx -> rx.replace(acc) { m -> "${m.groupValues[1]}${if (m.groupValues[2].contains(':') || m.groupValues[2].contains('=')) "=" else " "}***" } }

    @Synchronized fun event(context: Context, area: String, message: String) {
        try {
            val dir = File(context.filesDir, "logs").apply { mkdirs() }
            val current = File(dir, "events.log")
            if (current.exists() && current.length() > MAX_BYTES) rotate(dir)
            val line = "${stamp.format(Date())} | ${area.take(24)} | ${redact(message).replace('\n', ' ').take(600)}\n"
            current.appendText(line)
        } catch (_: Exception) { /* logging must never break the app */ }
    }

    @Synchronized fun error(context: Context, area: String, error: Throwable) {
        val top = error.stackTrace.take(6).joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        event(context, "ERROR", "$area: ${error.javaClass.simpleName}: ${error.message ?: "sem detalii"} [$top]")
    }

    fun deviceHeader(context: Context) {
        event(context, "APP", "start v0.22.0 · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
    }

    /** Last [lines] lines across all rotated files, oldest first. */
    @Synchronized fun tail(context: Context, lines: Int = 400): String = runCatching {
        val dir = File(context.filesDir, "logs")
        val all = (KEEP downTo 1).map { File(dir, "events.$it.log") }.filter { it.exists() } + listOfNotNull(File(dir, "events.log").takeIf { it.exists() })
        all.joinToString("").lines().filter { it.isNotBlank() }.takeLast(lines).joinToString("\n")
    }.getOrDefault("")

    @Synchronized fun clear(context: Context) {
        runCatching { File(context.filesDir, "logs").deleteRecursively() }
    }

    private fun rotate(dir: File) {
        File(dir, "events.${KEEP}.log").delete()
        for (i in KEEP - 1 downTo 1) File(dir, "events.$i.log").takeIf { it.exists() }?.renameTo(File(dir, "events.${i + 1}.log"))
        File(dir, "events.log").renameTo(File(dir, "events.1.log"))
    }
}
