package ro.radioiot.control

import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.TimeZone

/** One row of the official "last 10 talk" table: a node, not necessarily the operator's own callsign. */
data class RoLinkTalk(val node: String, val live: Boolean, val time: String, val talked: Boolean = true)

/** Listens to the same event stream as the official RoLink page: one connection, only while the home screen is visible. */
class RoLinkLive(private val update: (List<RoLinkTalk>?) -> Unit) {
    @Volatile private var closed = false; private var connection: HttpURLConnection? = null
    private val worker = Thread({ run() }, "rolink-live").apply { isDaemon = true }
    fun start() = worker.start()
    fun close() { closed = true; worker.interrupt(); val c = connection; Thread { runCatching { c?.disconnect() } }.start() }
    private fun run() {
        var wait = 60_000L
        while (!closed) {
            var retry = 0L
            try {
                val c = (URL(STREAM + "?_=" + System.currentTimeMillis() + "&s=a").openConnection() as HttpURLConnection).also { connection = it }
                c.connectTimeout = 12000; c.readTimeout = 120000; c.setRequestProperty("Accept", "text/event-stream"); c.setRequestProperty("User-Agent", "RadioIoTControlCenter"); c.setRequestProperty("Cache-Control", "no-cache")
                require(c.responseCode == 200)
                c.inputStream.bufferedReader(Charsets.UTF_8).use { r -> while (!closed) { val l = line(r) ?: break
                    if (l.startsWith("retry:")) retry = l.substringAfter(':').trim().toLongOrNull()?.coerceIn(5_000, 3_600_000) ?: 0
                    if (l.startsWith("data:")) parse(l).takeIf { it.isNotEmpty() }?.let { wait = 60_000L; if (!closed) update(it) } } }
            } catch (_: Exception) { } finally { runCatching { connection?.disconnect() } }
            if (closed) return
            // Without the stream nobody can be claimed to be on air.
            update(null)
            // The server states how long clients should wait before connecting again.
            try { Thread.sleep(maxOf(retry, wait)) } catch (_: InterruptedException) { return }
            wait = (wait * 2).coerceAtMost(600_000)
        }
    }
    private fun line(r: java.io.Reader): String? { val b = StringBuilder(); while (true) { val c = r.read(); if (c < 0) return null; if (c == 10) return b.toString().trimEnd('\r'); if (b.length < 65536) b.append(c.toChar()) } }
    companion object {
        const val STREAM = "https://admin.rolink-net.ro/status10/status.es"
        private val row = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)); private val cell = Regex("<td[^>]*>(.*?)</td>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private fun plain(s: String) = s.replace(Regex("<[^>]*>"), "").replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").filter { !it.isISOControl() }.trim().take(60)
        /** The page marks a transmission with "TALK" on a red row. ONLINE and OFFLINE tell when a node joined or left, not that it transmitted. */
        fun parse(html: String): List<RoLinkTalk> = row.findAll(html).mapNotNull { m -> val c = cell.findAll(m.groupValues[1]).map { plain(it.groupValues[1]) }.toList()
            val live = "red" in m.value.substringBefore('>') || c.getOrNull(2)?.contains("TALK", true) == true; if (c.size < 4 || c[1].isBlank() || c[2].isBlank() || !c[3].contains(Regex("\\d{1,2}:\\d{2}"))) null else RoLinkTalk(c[1], live, c[3].take(20), live || c[2].equals("STOP", true)) }.take(20).toList()
        fun current(l: List<RoLinkTalk>) = l.filter { it.live }
        fun line(l: List<RoLinkTalk>, now: Long, connected: Boolean = true): String { val on = current(l); if (connected && on.isNotEmpty()) return "● În emisie: " + on.take(3).joinToString { it.node }
            val t = l.firstOrNull { it.talked } ?: return if (connected) "Nimeni în emisie" else "Reconectare…"
            return (if (connected) "Nimeni în emisie\nUltimul: " else "Reconectare…\nUltimul știut: ") + "${t.node}\n" + t.time.take(5) + ago(t.time, now) }
        /** The table shows Romanian clock time without a date. */
        private fun ago(time: String, now: Long): String { val f = Regex("^(\\d{1,2}):(\\d{2}):(\\d{2})").find(time)?.groupValues ?: return ""
            val c = java.util.Calendar.getInstance(TimeZone.getTimeZone("Europe/Bucharest"), Locale.ROOT).apply { timeInMillis = now }
            val s = c.get(java.util.Calendar.HOUR_OF_DAY) * 3600 + c.get(java.util.Calendar.MINUTE) * 60 + c.get(java.util.Calendar.SECOND) - (f[1].toInt() * 3600 + f[2].toInt() * 60 + f[3].toInt())
            val m = (if (s < -300) s + 86400 else maxOf(0, s)) / 60; return when { m < 1 -> " • acum"; m < 60 -> " • acum $m min"; else -> " • acum ${m / 60} h ${m % 60} min" } }
    }
}
