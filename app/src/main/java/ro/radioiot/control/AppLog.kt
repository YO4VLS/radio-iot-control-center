package ro.radioiot.control

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Installed version, read from the package so that logs and screens cannot show a stale literal. */
internal fun appVersion(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "necunoscută"

/**
 * Local event log for hardware and network actions (USB, SDR, MQTT, APRS-IS, navigation).
 * Rotates at 256 KB and keeps three files. Credentials are redacted before writing.
 * Nothing is uploaded; the user copies or shares the text from the Diagnostics screen.
 */
object AppLog {
    private const val MAX_BYTES = 256 * 1024L
    private const val KEEP = 3
    private val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT)
    /** Order matters: whole credentials (header, URL user info, quoted values) go before single words. */
    private val credentials = listOf(
        Regex("""(?i)\b(authorization["']?\s*[:=]\s*["']?)(?:(?:basic|bearer|digest)\s+)?[^\s"',;]+""") to "$1***",
        Regex("""(?i)\b((?:basic|bearer)\s+)[A-Za-z0-9._~+/=-]{6,}""") to "$1***",
        Regex("""(?i)\b([a-z][a-z0-9+.-]*://)[^/\s@]+@""") to "$1***@",
        Regex("""(?i)([a-z0-9_-]*(?:password|passwd|passcode|passphrase|parol[aă]|token|secret|api[_-]?key)["']?\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^\s"',;&]+)""") to "$1***",
        Regex("""(?i)\b(pass(?:word|code|phrase)?["']?(?:\s*[:=]\s*|\s+))(?!\*\*\*)(?:"[^"]*"|'[^']*'|[^\s"',;&]+)""") to "$1***",
    )

    fun redact(text: String): String = credentials.fold(text) { acc, (rx, to) -> rx.replace(acc, to) }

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
        event(context, "APP", "start v${appVersion(context)} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
    }

    /** Last [lines] lines across all rotated files, oldest first. */
    @Synchronized fun tail(context: Context, lines: Int = 400): String = runCatching {
        tailOf(File(context.filesDir, "logs"), lines)
    }.getOrDefault("")

    internal fun tailOf(dir: File, lines: Int): String {
        val all = (KEEP downTo 1).map { File(dir, "events.$it.log") }.filter { it.exists() } + listOfNotNull(File(dir, "events.log").takeIf { it.exists() })
        return all.joinToString("") { it.readText() }.lines().filter { it.isNotBlank() }.takeLast(lines).joinToString("\n")
    }

    /** Every stored event; the rotated files hold about 1 MB at most. */
    fun all(context: Context) = tail(context, Int.MAX_VALUE)

    /** Android rejects very large clipboard contents, so the oldest lines are dropped and this is stated. */
    fun forClipboard(text: String, limit: Int = 200_000): String {
        if (text.length <= limit) return text
        val part = text.takeLast(limit).substringAfter('\n')
        return "[Jurnalul complet are ${text.length} caractere; aici sunt cele mai noi ${part.length}. Folosește „Salvează ca fișier” pentru tot.]\n$part"
    }

    @Synchronized fun clear(context: Context) {
        runCatching { File(context.filesDir, "logs").deleteRecursively() }
    }

    private fun rotate(dir: File) {
        File(dir, "events.${KEEP}.log").delete()
        for (i in KEEP - 1 downTo 1) File(dir, "events.$i.log").takeIf { it.exists() }?.renameTo(File(dir, "events.${i + 1}.log"))
        File(dir, "events.log").renameTo(File(dir, "events.1.log"))
    }
}
