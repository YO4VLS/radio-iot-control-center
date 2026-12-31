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

    /** The log is meant to be shared, so addresses and places are shortened: the maker part of a MAC and the last number of an IP stay useful. */
    private val places = listOf(
        Regex("""\b((?:[0-9A-Fa-f]{2}[:-]){3})(?:[0-9A-Fa-f]{2}[:-]){2}[0-9A-Fa-f]{2}\b""") to "$1**:**:**",
        Regex("""\b[0-9A-Fa-f]{1,4}(?::[0-9A-Fa-f]{0,4}){3,7}\b""") to "[IPv6]",
        Regex("""\b[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}\.([0-9]{1,3})\b""") to "*.*.*.$1",
        Regex("""-?\b[0-9]{1,2}\.[0-9]{3,}\s*[,;/ ]\s*-?[0-9]{1,3}\.[0-9]{3,}\b""") to "[poziție]",
        Regex("""\b[0-9]{4}\.[0-9 ]{2}[NSns].[01][0-9]{4}\.[0-9 ]{2}[EWew]""") to "[poziție]",
        Regex("""\b([0-9A-Fa-f]{6})[0-9A-Fa-f]{26,}\b""") to "$1…",
        Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+\.[A-Za-z0-9.-]+\b""") to "[e-mail]",
    )
    /** Credentials only; used by the tests and wherever addresses must stay readable. */
    fun redact(text: String): String = credentials.fold(text) { acc, (rx, to) -> rx.replace(acc, to) }
    fun anonymous(text: String): String = places.fold(redact(text)) { acc, (rx, to) -> rx.replace(acc, to) }

    @Volatile internal var app: Context? = null
    @Volatile var screen = "Acasă"
    private const val PROBLEMS = "problems.log"
    private class Seen(var at: Long, var skipped: Int)
    private val recent = LinkedHashMap<String, Seen>()
    private val failure = listOf("eroare", "eșuat", "eșuează", "nereuși", "nu a reușit", "nu a putut", "nu pot ", "nu poate fi", "nu a răspuns", "nu răspunde", "refuzat", "a respins", "s-a întrerupt", "indisponibil", "invalid", "expirat", "nu a fost permis", "nu a fost acordat", "nu s-a putut", "nesalvat", "timeout", "timed out", "unable to", "failed", "exception",
        "niciun receptor conectat", "niciun rtl-sdr", "prin usb, cu adaptor", "conectează un singur", "deconectează celelalte", "nu a pornit", "nu este permis", "nepermis", "imposibil", "conexiune absent", "nu există conexiune", "fără internet", "lipsește")
    /** A ship that does not send its position is not a fault either. A value the phone does not offer is not a fault. */
    private val emptyValues = setOf("indisponibil", "indisponibilă", "indisponibile")
    /** Received packets carry the callsigns and places of other people; only the messages of the application stay. */
    private val packet = Regex("""\b[A-Z0-9]{1,6}(?:-[A-Z0-9]{1,2})?>[A-Z0-9]""")
    fun withoutPackets(s: String) = if ('>' in s) s.lines().filterNot { packet.containsMatchIn(it) }.joinToString("\n") else s
    // Remove only the successful counter, so an unrelated failure on the same line survives.
    private val errorCount = Regex("""\b[1-9][0-9]*\s+erori\b""")
    private val noFailure = Regex("""\b(?:0\s+(?:eșuate|failed|erori)|fără erori|nicio eroare|nu există erori|poziție indisponibilă|underrun indisponibil|(?:rest estimat|audiotrack limită) indisponibilă?)(?![a-zăâîșț])""")
    fun soundsLikeFailure(s: String): Boolean {
        val t = noFailure.replace(s.lowercase(Locale.ROOT), " ").trim()
        return t !in emptyValues && (failure.any { it in t } || errorCount.containsMatchIn(t))
    }
    fun time(at: Long): String = synchronized(this) { stamp.format(Date(at)).substring(0, 19) }

    /** Message seen by the user. MeshCore reports its own states, and its texts may be private conversations. */
    fun shown(s: CharSequence) { if (app == null || screen in setOf("Mesh", "MeshCore Companion", "Meshtastic", "Diagnostice") || s.length >= 600) return
        val own = withoutPackets(s.toString()); if (soundsLikeFailure(own)) problem("ECRAN", "$screen: ${own.replace('\n', ' ').take(220)}") }
    /** Event without a context at hand. */
    fun note(area: String, message: String) { app?.let { event(it, area, message) } }
    /** Something that did not work. Repeats within five minutes are counted, not written again. */
    @Synchronized fun problem(area: String, message: String) {
        val c = app ?: return; val now = System.currentTimeMillis(); val key = area + message.replace(Regex("[0-9]+"), "#").take(120)
        val old = recent[key]; if (old != null && now - old.at < 300_000L) { old.skipped++; return }
        if (recent.values.count { now - it.at < 60_000L } >= 20) return
        val text = message + if (old != null && old.skipped > 0) " (încă ${old.skipped} în minutele dinainte)" else ""
        recent.remove(key); recent[key] = Seen(now, 0); while (recent.size > 200) recent.remove(recent.keys.first())
        event(c, "! $area", text)
        try { val f = File(File(c.filesDir, "logs").apply { mkdirs() }, PROBLEMS); if (f.length() > 96 * 1024L) f.writeText(f.readText().takeLast(48 * 1024).substringAfter('\n'))
            f.appendText("${stamp.format(Date(now))} | $area | ${anonymous(text).replace('\n', ' ').take(600)}\n") } catch (_: Exception) {}
    }
    class Problem(val area: String, val text: String, val last: String, val times: Int)
    /** Problems of this version, grouped, the newest first. */
    @Synchronized fun problems(c: Context): List<Problem> = runCatching { group(File(File(c.filesDir, "logs"), PROBLEMS).takeIf { it.exists() }?.readLines().orEmpty()) }.getOrDefault(emptyList())
    internal fun group(lines: List<String>): List<Problem> = lines.mapNotNull { l -> l.split(" | ", limit = 3).takeIf { it.size == 3 } }.groupBy { it[1] + it[2].replace(Regex("[0-9]+"), "#").take(120) }.values
        .map { g -> Problem(g.last()[1], g.last()[2], g.last()[0], g.size) }.sortedByDescending { it.last }
    private fun same(area: String, text: String) = area + text.replace(Regex("[0-9]+"), "#").take(120)
    internal fun without(lines: List<String>, p: Problem, events: Boolean) = lines.filterNot { l -> l.split(" | ", limit = 3).takeIf { it.size == 3 }?.let { (if (events) it[1].startsWith("! ") else true) && same(it[1].removePrefix("! "), it[2]) == same(p.area, p.text) } == true }
    /** Deletes one problem or note, together with its lines in the event log. */
    @Synchronized fun forget(c: Context, p: Problem) {
        recent.remove(same(p.area, p.text)); val dir = File(c.filesDir, "logs")
        dir.listFiles()?.filter { it.name == PROBLEMS || it.name.startsWith("events") }?.forEach { f -> runCatching { val old = f.readLines(); val left = without(old, p, f.name != PROBLEMS); if (left.size != old.size) f.writeText(left.joinToString("") { it + "\n" }) } }
    }
    const val MINE = "SEMNALAT DE TINE"
    /** Problems are counted per version; the event log keeps the older ones. */
    @Synchronized internal fun newVersion() { recent.clear(); app?.let { runCatching { File(File(it.filesDir, "logs"), PROBLEMS).delete() } } }

    @Synchronized fun event(context: Context, area: String, message: String) {
        try {
            val dir = File(context.filesDir, "logs").apply { mkdirs() }
            val current = File(dir, "events.log")
            if (current.exists() && current.length() > MAX_BYTES) rotate(dir)
            val line = "${stamp.format(Date())} | ${area.take(24)} | ${anonymous(message).replace('\n', ' ').take(600)}\n"
            current.appendText(line)
        } catch (_: Exception) { /* logging must never break the app */ }
    }

    @Synchronized fun error(context: Context, area: String, error: Throwable) {
        val top = error.stackTrace.take(6).joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        val text = "$area: ${error.javaClass.simpleName}: ${error.message ?: "fără detalii"} [$top]"
        if (app == null) event(context, "ERROR", text) else problem("EROARE", text)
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

    /** Newest first: when a pasted report is cut, the old events are the ones that get lost. */
    fun newestFirst(events: String) = events.lines().filter { it.isNotBlank() }.asReversed().joinToString("\n")

    /** Android rejects very large clipboard contents, so the oldest events, at the end of the report, are dropped and this is stated. */
    fun forClipboard(text: String, limit: Int = 200_000): String {
        if (text.length <= limit) return text
        val part = text.take(limit).substringBeforeLast('\n')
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
