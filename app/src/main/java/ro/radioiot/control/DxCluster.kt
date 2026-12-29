package ro.radioiot.control

import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/** One announcement of a DX Cluster. [auto]: made by a receiver, not by a person. */
data class DxSpot(val by: String, val hz: Long, val call: String, val note: String, val time: String, val auto: Boolean) {
    val band get() = PropReports.band(hz)
    val mode: String get() { val s = " ${note.uppercase(Locale.ROOT)} "; return listOf("FT8", "FT4", "WSPR", "CW", "SSB", "RTTY", "PSK31", "PSK", "SSTV", "MSK144", "Q65", "JT65", "FM", "AM").firstOrNull { Regex("[^A-Z0-9]$it[^A-Z0-9]").containsMatchIn(s) } ?: if (HamBands.spots.any { it.name == "FT8" && hz - it.hz in 0..3000 }) "FT8" else "" }
    val key get() = "$call:${hz / 1000}"
}
object DxCluster {
    data class Node(val host: String, val port: Int) { override fun toString() = "$host:$port" }
    /** Addresses published on public pages; the application does not test them. */
    val nodes = listOf(Node("hg1bva.hg1bva.hu", 7300), Node("dxcluster.pl", 7300), Node("dxspider.iw9fra.com", 7300), Node("dxspots.kc9aop.net", 7300))
    private val name = Regex("(?=.{3,120}$)[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?")
    fun node(s: String): Node? { val p = s.trim().removePrefix("telnet://").split(':'); if (p.size > 2 || !name.matches(p[0])) return null; val n = if (p.size == 2) p[1].toIntOrNull() else 7300; return n?.takeIf { it in 1..65535 }?.let { Node(p[0].lowercase(Locale.ROOT), it) } }
    fun validCall(s: String) = s.matches(Regex("(?=.*[0-9])(?=.*[A-Z])[A-Z0-9]{3,10}"))
    // Layout from the source of DXSpider: "DX de <spotter>: <kHz> <call> <remark> <hhmm>Z <extra>". Long fields may use up the spaces.
    private val line = Regex("^DX de\\s+([A-Z0-9/]{3,14}(?:-[A-Z0-9#]{1,3})?)\\s*:\\s*(\\d{3,9}(?:\\.\\d{1,3})?)\\s+([A-Z0-9/]{3,14})\\s(.*?)\\s*(\\d{4})Z(?:\\s.*)?$", RegexOption.IGNORE_CASE)
    fun parse(s: String): DxSpot? { val m = line.find(s.filter { it >= ' ' && it != '\u007f' }.trim()) ?: return null; val (by, khz, call, note, t) = m.destructured; val hz = khz.toDoubleOrNull()?.let { Math.round(it * 1000) }?.takeIf { it in 100_000..300_000_000_000L } ?: return null
        if (t.take(2).toInt() > 23 || t.drop(2).toInt() > 59) return null; return DxSpot(by.uppercase(Locale.ROOT), hz, call.uppercase(Locale.ROOT), note.trim().replace(Regex("\\s+"), " ").take(80), "${t.take(2)}:${t.drop(2)}", by.endsWith("#")) }
    enum class Ask { NOTHING, CALL, PASSWORD }
    /** What an unfinished line asks for. */
    fun asks(tail: String): Ask { val s = tail.trim().lowercase(Locale.ROOT); if (s.length !in 4..160 || s.last() !in ":>?" || s.startsWith("dx de")) return Ask.NOTHING; return if ("password" in s) Ask.PASSWORD else if ("login" in s || "call" in s) Ask.CALL else Ask.NOTHING }
    /** Newest first, one entry for a station on a frequency. */
    fun add(l: List<DxSpot>, s: DxSpot, most: Int = 200) = (listOf(s) + l.filter { it.key != s.key }).take(most)

    /** Removes the telnet negotiation (RFC 854) and gives the text back as characters. Nothing is ever negotiated. */
    class Telnet(private val i: InputStream) {
        /** True when the node has stopped writing: only then can the unfinished line be a question. */
        fun quiet() = i.available() == 0
        /** Next character, or -1 at the end. */
        fun read(): Int { while (true) { val b = i.read(); if (b != 255) return b
            when (val c = i.read()) { -1 -> return -1; 255 -> return 255; in 251..254 -> if (i.read() < 0) return -1; 250 -> { var last = 0; while (true) { val x = i.read(); if (x < 0) return -1; if (last == 255 && x == 240) break; last = if (last == 255 && x == 255) 0 else x } }; else -> Unit } } }
    }
}

/** Connection to one node. It logs in with the callsign and reads; it has no function that sends an announcement. */
class DxLink(private val spot: (DxSpot) -> Unit, private val state: (String, Boolean) -> Unit) {
    @Volatile private var socket: Socket? = null; @Volatile private var closed = false
    /** [robots]: true asks for the automatic announcements, false stops them, null leaves the setting of the node as it is. */
    fun open(node: DxCluster.Node, call: String, robots: Boolean?) { require(DxCluster.validCall(call)) { "Indicativ greșit" }
        Thread({ var why = "Nodul a închis legătura."
            try { Socket().use { s -> socket = s; if (closed) return@use; NetDelay.connect(s, "DX Cluster", node.host, node.port, 8000); s.soTimeout = 25_000; val t = DxCluster.Telnet(s.getInputStream().buffered()); val o = s.getOutputStream(); fun say(x: String) { o.write("$x\r\n".toByteArray(Charsets.US_ASCII)); o.flush() }
                state("Conectat. Aștept cererea de indicativ…", true); val b = StringBuilder(); var inside = false; val limit = System.currentTimeMillis() + 40_000
                while (!closed) { val c = t.read(); if (c < 0) break
                    if (c == 10 || c == 13) { val x = b.toString(); b.setLength(0); DxCluster.parse(x)?.let(spot); if (x.startsWith("Sorry", true)) { why = "Nodul a refuzat: ${x.filter { it >= ' ' }.take(120)}"; break } }
                    else { if (b.length < 1024) b.append(c.toChar()); if (b.length < 200 && t.quiet()) when (DxCluster.asks(b.toString())) {
                        DxCluster.Ask.PASSWORD -> { why = "Nodul cere parolă. Aplicația nu trimite parole; alege alt nod."; break }
                        DxCluster.Ask.CALL -> if (!inside) { inside = true; b.setLength(0); say(call); if (robots != null) say(if (robots) "set/skimmer" else "unset/skimmer"); say("show/fdx 30"); s.soTimeout = 600_000; state("Conectat la ${node.host}", true) }
                        else -> Unit } }
                    if (!inside && System.currentTimeMillis() > limit) { why = "Nodul nu a cerut indicativul."; break } } } }
            catch (e: java.net.UnknownHostException) { why = "Adresa ${node.host} nu există sau nu este internet." } catch (e: java.net.SocketTimeoutException) { why = "Nodul nu răspunde." } catch (e: Exception) { why = "Legătura s-a întrerupt: ${e.message ?: e.javaClass.simpleName}" }
            if (!closed) state(why, false) }, "dx-cluster").apply { isDaemon = true }.start() }
    fun close() { closed = true; val s = socket; Thread { runCatching { s?.close() } }.start() }
}
