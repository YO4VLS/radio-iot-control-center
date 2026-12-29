package ro.radioiot.control

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** The few parts of Protocol Buffers needed to talk to a Meshtastic node. Field numbers come from the public protocol description. */
class PbOut {
    private val o = ByteArrayOutputStream()
    private fun raw(v: Long) { var x = v; while (x and 0x7fL.inv() != 0L) { o.write((x and 0x7f or 0x80).toInt()); x = x ushr 7 }; o.write(x.toInt()) }
    fun int(f: Int, v: Long) = apply { raw((f shl 3).toLong()); raw(v) }
    fun int(f: Int, v: Int) = int(f, v.toLong())
    fun flag(f: Int, v: Boolean) = apply { if (v) int(f, 1L) }
    fun fixed(f: Int, v: Int) = apply { raw((f shl 3 or 5).toLong()); for (s in 0..24 step 8) o.write(v ushr s) }
    fun data(f: Int, v: ByteArray) = apply { raw((f shl 3 or 2).toLong()); raw(v.size.toLong()); o.write(v) }
    fun msg(f: Int, v: PbOut) = data(f, v.done())
    fun done(): ByteArray = o.toByteArray()
}
/** One decoded message; unknown fields stay available and do no harm. */
class PbIn(b: ByteArray) {
    private class F(val n: Int, val v: Long, val d: ByteArray?)
    private val l = ArrayList<F>()
    init {
        var i = 0
        fun raw(): Long { var r = 0L; var s = 0; while (true) { require(i < b.size && s < 64) { "Mesaj incomplet" }; val c = b[i++].toLong(); r = r or ((c and 0x7f) shl s); if (c >= 0) return r; s += 7 } }
        fun fixed(n: Int): Long { require(i + n <= b.size) { "Mesaj incomplet" }; var r = 0L; for (k in 0 until n) r = r or ((b[i++].toLong() and 255) shl (8 * k)); return r }
        while (i < b.size) { val k = raw(); val n = (k ushr 3).toInt(); require(n > 0) { "Câmp greșit" }
            when ((k and 7).toInt()) { 0 -> l += F(n, raw(), null); 1 -> l += F(n, fixed(8), null); 5 -> l += F(n, fixed(4), null)
                2 -> { val size = raw(); require(size in 0..(b.size - i).toLong()) { "Mesaj incomplet" }; l += F(n, 0, b.copyOfRange(i, i + size.toInt())); i += size.toInt() }
                else -> error("Tip de câmp necunoscut") } }
    }
    fun has(f: Int) = l.any { it.n == f }
    fun long(f: Int) = l.lastOrNull { it.n == f }?.v ?: 0L
    fun int(f: Int) = long(f).toInt()
    fun flag(f: Int) = long(f) != 0L
    fun float(f: Int): Float? = l.lastOrNull { it.n == f }?.let { Float.fromBits(it.v.toInt()) }?.takeIf { it.isFinite() }
    fun data(f: Int): ByteArray? = l.lastOrNull { it.n == f }?.d
    fun text(f: Int) = data(f)?.toString(Charsets.UTF_8).orEmpty()
    fun msg(f: Int): PbIn? = data(f)?.let { PbIn(it) }
    /** Repeated fields; numbers arrive either packed in one block or one by one. */
    fun bytes(f: Int): List<ByteArray> = l.filter { it.n == f }.mapNotNull { it.d }
    fun msgs(f: Int): List<PbIn> = bytes(f).map { PbIn(it) }
    fun fixeds(f: Int): List<Int> = l.filter { it.n == f }.flatMap { x -> x.d?.let { d -> (0 until d.size / 4).map { k -> (0..3).fold(0) { a, i -> a or ((d[4 * k + i].toInt() and 255) shl (8 * i)) } } } ?: listOf(x.v.toInt()) }
    fun ints(f: Int): List<Int> = l.filter { it.n == f }.flatMap { x -> val d = x.d ?: return@flatMap listOf(x.v.toInt()); val o = ArrayList<Int>(); var v = 0L; var s = 0; for (c in d) { v = v or ((c.toLong() and 0x7f) shl s); if (c >= 0) { o += v.toInt(); v = 0; s = 0 } else s = minOf(s + 7, 63) }; o }
}

/** Serial and network framing: 0x94 0xC3, length on two bytes, message. Anything else is debug text of the node and is skipped. */
class MtFramer {
    private var at = 0; private var len = 0; private var buf = ByteArray(0)
    fun feed(b: ByteArray, emit: (ByteArray) -> Unit) { for (x in b) { val u = x.toInt() and 255
        when (at) { 0 -> if (u == 0x94) at = 1; 1 -> at = if (u == 0xc3) 2 else if (u == 0x94) 1 else 0; 2 -> { len = u shl 8; at = 3 }
            3 -> { len = len or u; at = if (len in 1..512) { buf = ByteArray(len); 4 } else 0 }
            else -> { buf[at++ - 4] = x; if (at - 4 == len) { at = 0; emit(buf) } } } } }
    companion object { fun frame(b: ByteArray): ByteArray { require(b.size in 1..512); return byteArrayOf(0x94.toByte(), 0xc3.toByte(), (b.size shr 8).toByte(), b.size.toByte()) + b } }
}

class MtPeer(val num: Int) { var name = ""; var short = ""; var lat = 0.0; var lon = 0.0; var placed = false; var bits = 0; var snr: Float? = null; var heard = 0L; var battery = 0; var volts: Float? = null; var hops: Int? = null; var mqtt = false; var channel = 0; var key = false; var env = ""; var silent = false; var favorite = false; var ignored = false; var muted = false; var checked = false; var licensed = false; var stores = false; var hw = 0; var role = 0; var user: ByteArray? = null; val values = LinkedHashMap<String, String>()
    /** Counters of its radio, for the diagnostics. */
    val numbers = HashMap<String, Double>()
    val id get() = MtFacts.id(num); val title get() = name.ifBlank { id } }
class MtChannel(val index: Int, val name: String, val primary: Boolean, val keyBytes: Int, val precision: Int, val raw: ByteArray = ByteArray(0), val muted: Boolean = false, val uplink: Boolean = false, val downlink: Boolean = false) { val open get() = keyBytes <= 1 }
class MtMsg(val id: Int, val who: Int, val text: String, val at: Long, val mine: Boolean, var state: Int = 0, val snr: Float? = null, val hops: Int? = null, var why: String = "", val reply: Int = 0) { val marks = ArrayList<String>(); companion object { const val WAITING = 0; const val SENT = 1; const val RELAYED = 2; const val DELIVERED = 3; const val FAILED = 4 } }

/** Way of one packet there and back; the signal is the one heard at the end of each hop. */
class MtRoute(val at: Long, val there: List<Pair<Int, Float?>>, val back: List<Pair<Int, Float?>>)
class MtPoint(val id: Int, val lat: Double, val lon: Double, val name: String, val about: String, val until: Long, val lockedTo: Int, val from: Int)

object MtFacts {
    const val ALL = -1
    fun id(n: Int) = "!%08x".format(n)
    fun region(n: Int) = mapOf(1 to "America de Nord, 915 MHz", 2 to "Europa, 433 MHz", 3 to "Europa, 868 MHz", 13 to "2,4 GHz", 27 to "Radioamatori, 2 m", 29 to "Europa, 866 MHz", 30 to "Europa, 874 MHz", 31 to "Europa, 917 MHz", 32 to "Europa, 868 MHz îngust", 34 to "Radioamatori, 70 cm")[n] ?: if (n == 0) "nealeasă" else "cod $n"
    private val presets = listOf("LongFast", "LongSlow", "VeryLongSlow", "MediumSlow", "MediumFast", "ShortSlow", "ShortFast", "LongModerate", "ShortTurbo", "LongTurbo", "LiteFast", "LiteSlow", "NarrowFast", "NarrowSlow", "TinyFast", "TinySlow", "MediumTurbo")
    fun preset(n: Int) = presets.getOrNull(n) ?: "cod $n"
    fun error(n: Int) = when (n) { 0 -> ""; 1 -> "nu există drum până la el"; 2 -> "refuzat pe drum"; 3 -> "a expirat timpul"; 4 -> "nodul nu are radioul pornit"; 5 -> "nu a confirmat nimeni"; 6 -> "canalul nu se potrivește"; 7 -> "mesajul este prea lung"; 8 -> "fără răspuns"; 9 -> "s-a atins limita legală de timp de emisie; încearcă mai târziu"; 32 -> "cerere neînțeleasă de nod"; 33 -> "neautorizat"; 36 -> "sesiunea de administrare a expirat; citește din nou setarea"; 37 -> "cheia nodului tău nu este printre cheile lui de administrare"; 34, 39 -> "criptarea către el a eșuat"; 35 -> "nodul nu are cheia lui"; 38 -> "prea multe mesaje într-un timp scurt"; else -> "eroare $n" }
    fun port(n: Int) = mapOf(1 to "mesaj", 3 to "poziție", 4 to "nume", 5 to "confirmare", 6 to "administrare", 7 to "mesaj comprimat", 8 to "punct pe hartă", 10 to "senzor de detecție", 11 to "alertă", 34 to "numărător", 65 to "retrimitere", 66 to "probă de distanță", 67 to "telemetrie", 70 to "traseu", 71 to "vecini", 72 to "TAK", 73 to "hartă MQTT")[n] ?: "tip $n"
    private val boards = mapOf(4 to "T-Beam", 7 to "T-Echo", 9 to "RAK4631", 10 to "Heltec V2.1", 12 to "T-Beam S3", 16 to "T3-S3", 25 to "Station G1", 31 to "Station G2", 33 to "T-Echo Plus", 37 to "Linux", 39 to "DIY V1", 43 to "Heltec V3", 44 to "Heltec Wireless Stick Lite V3", 48 to "Heltec Wireless Tracker", 49 to "Heltec Wireless Paper", 50 to "T-Deck", 51 to "T-Watch S3", 66 to "Heltec Vision Master T190", 67 to "Heltec Vision Master E213", 68 to "Heltec Vision Master E290", 69 to "Heltec T114", 70 to "SenseCAP Indicator", 71 to "SenseCAP T1000-E", 81 to "XIAO ESP32-S3", 84 to "WisMesh Tap", 88 to "XIAO nRF52", 89 to "ThinkNode M1", 90 to "ThinkNode M2", 94 to "Heltec MeshPocket", 95 to "Seeed Solar Node", 99 to "Wio Tracker L1", 101 to "Muzi R1 Neo", 102 to "T-Deck Pro", 103 to "T-Lora Pager", 105 to "WisMesh Tag", 108 to "Heltec MeshSolar", 109 to "T-Echo Lite", 110 to "Heltec V4", 134 to "Station G3")
    fun board(n: Int) = if (n == 0) "" else boards[n] ?: "model $n"
    /** Precision used on the air: the bits left out are replaced by the middle of the square. */
    fun coarse(deg: Double, bits: Int): Int { val v = Math.round(deg * 1e7).toInt(); if (bits !in 1..31) return v; return (v and (-1 shl (32 - bits))) + (1 shl (31 - bits)) }
    val precisions = listOf(13 to "cam 3 km", 16 to "cam 350 m", 32 to "exactă")
}

/** What is known about one node and its mesh. No Android and no transport in it; everything runs on one thread. */
class MtNode(private val now: () -> Long, private val send: (ByteArray) -> Unit, private val changed: () -> Unit) {
    var me = 0; private set
    var firmware = ""; private set
    var region = -1; private set
    var preset = 0; private set
    private var usePreset = true; val hopsMax get() = hopLimit; private var hopLimit = 3; var transmits = true; private set
    var ready = false; private set
    var loading = 0; private set
    /** Packets of channels this node has no key for. */
    var foreign = 0; private set
    val peers = LinkedHashMap<Int, MtPeer>(); val channels = java.util.TreeMap<Int, MtChannel>(); val chats = LinkedHashMap<String, ArrayList<MtMsg>>(); val unread = HashMap<String, Int>()
    var open: String? = null; set(v) { field = v; if (v != null) unread.remove(v) }
    var trace: (String) -> Unit = {}; var arrived: (String, MtMsg) -> Unit = { _, _ -> }
    private var nonce = 0; private val rnd = java.security.SecureRandom(); private var last = 0L; private var sent = 0L
    private val seen = LinkedHashSet<Long>()
    private fun out(m: PbOut) { sent = now(); send(m.done()) }
    fun begin() { ready = false; loading = 0; do nonce = rnd.nextInt(Int.MAX_VALUE) while (nonce == 0 || nonce == 69420 || nonce == 69421); last = now(); out(PbOut().int(3, nonce)) }
    fun goodbye() = out(PbOut().flag(4, true))
    /** Keeps a cable or network connection open. */
    fun tick() { if (ready && now() - sent > 240_000) out(PbOut().msg(7, PbOut())) }
    val stalled get() = !ready && now() - last > 30_000
    fun peer(n: Int) = peers.getOrPut(n) { MtPeer(n) }
    fun chat(n: Int) = "n:$n"; fun chat(c: MtChannel) = "c:${c.index}"
    fun title(chat: String): String { val n = chat.drop(2).toIntOrNull() ?: 0; return if (chat.startsWith("c:")) channels[n]?.let(::title) ?: "Canalul $n" else peers[n]?.title ?: MtFacts.id(n) }
    fun title(c: MtChannel) = c.name.ifBlank { if (c.primary && usePreset) MtFacts.preset(preset) else "Canalul ${c.index}" }

    fun frame(b: ByteArray) {
        last = now(); val r = try { PbIn(b) } catch (e: Exception) { trace("mesaj necitit: ${e.message}"); return }
        try {
            r.msg(3)?.let { me = it.int(1); peer(me) }
            r.msg(4)?.let { if (!ready) loading++; info(it) }
            r.msg(5)?.let { config(me, it, 0) }; r.msg(9)?.let { config(me, it, 100) }
            r.msg(5)?.msg(6)?.let(::radio)
            r.msg(16)?.let { val t = it.text(4).ifBlank { it.text(3) }; if (t.isNotBlank()) { trace("nodul a trimis o atenționare"); notice("Nodul spune: ${t.take(300)}") } }
            r.msg(14)?.let { bridge(it.text(1), it.data(2) ?: it.data(3) ?: ByteArray(0), it.flag(4)) }
            r.msg(10)?.let { channel(me, it) }
            r.msg(13)?.let { firmware = it.text(1); canShutdown = it.flag(3); board = it.int(9) }
            r.msg(11)?.let { q -> val id = q.int(4); if (id != 0) mine(id)?.let { m -> if (q.int(1) != 0) fail(m, "nodul nu l-a primit (cod ${q.int(1)})") else if (m.state == MtMsg.WAITING) m.state = MtMsg.SENT } }
            r.msg(2)?.let(::packet)
            if (r.has(7) && r.int(7) == nonce) { ready = true; trace("pregătit: firmware ${firmware.ifBlank { "?" }}, regiune ${MtFacts.region(region)}, ${MtFacts.preset(preset)}, ${peers.size} noduri, ${channels.size} canale") }
            if (r.flag(8)) { trace("nodul a repornit"); begin() }
        } catch (e: Exception) { trace("mesaj nefolosit: ${e.message}") }
        changed()
    }
    var board = 0; private set
    var canShutdown = false; private set
    /** A sentence for the owner about something that was asked for. */
    var notice: (String) -> Unit = {}
    /** The node wants to publish through the internet of the phone: topic, content, kept by the server. */
    var bridge: (String, ByteArray, Boolean) -> Unit = { _, _, _ -> }
    /** Settings already read, for each administered node: section -> content. */
    val configs = HashMap<Int, HashMap<Int, ByteArray>>()
    /** Channels of the nodes administered from a distance. */
    val farChannels = HashMap<Int, java.util.TreeMap<Int, MtChannel>>()
    val routes = HashMap<Int, MtRoute>(); val neighbours = HashMap<Int, List<Pair<Int, Float?>>>(); val points = LinkedHashMap<Int, MtPoint>()
    /** Last packets heard: time, sender, kind, signal, hops. Never the content. */
    val heard = ArrayDeque<String>()
    private val keys = HashMap<Int, ByteArray>(); private val asked = LinkedHashMap<Int, String>()
    var ringtone: String? = null; private set
    var canned: String? = null; private set
    private fun radio(it: PbIn) {usePreset = it.flag(1); preset = it.int(2); region = it.int(7); hopLimit = it.int(8).takeIf { h -> h in 1..7 } ?: 3; transmits = it.flag(9) }
    private fun config(who: Int, c: PbIn, base: Int) { for (k in 1..20) { if (base == 0 && k > 8) break; c.data(k)?.let { configs.getOrPut(who) { HashMap() }[base + k] = it; if (who == me && base == 0 && k == 6) radio(PbIn(it)) } } }
    private fun channel(who: Int, c: PbIn) { val m = if (who == me) channels else farChannels.getOrPut(who) { java.util.TreeMap() }; val i = c.int(1); val raw = c.data(2) ?: ByteArray(0); val s = PbIn(raw)
        if (c.int(3) == 0) m.remove(i) else m[i] = MtChannel(i, s.text(3), c.int(3) == 1, s.data(2)?.size ?: 0, s.msg(7)?.int(1) ?: 0, raw, s.msg(7)?.flag(2) == true, s.flag(5), s.flag(6)) }
    private fun user(p: MtPeer, u: PbIn) { p.hw = u.int(5); p.licensed = u.flag(6); p.role = u.int(7); p.name = u.text(2).trim(); p.short = u.text(3).trim(); p.key = (u.data(8)?.size ?: 0) == 32; p.silent = u.flag(9) }
    private fun place(p: MtPeer, x: PbIn) { if (!x.has(1) || !x.has(2)) return; val la = x.int(1) / 1e7; val lo = x.int(2) / 1e7; if (la == 0.0 && lo == 0.0 || la !in -90.0..90.0 || lo !in -180.0..180.0) return; p.lat = la; p.lon = lo; p.placed = true; p.bits = x.int(23) }
    private fun metrics(p: MtPeer, m: PbIn) { if (m.has(1)) p.battery = m.int(1); m.float(2)?.let { p.volts = it } }
    private fun time(s: Long) = (s * 1000).takeIf { it in 1_600_000_000_000L..now() + 600_000 }
    private fun info(n: PbIn) { val p = peer(n.int(1)); n.data(2)?.let { user(p, PbIn(it)); p.user = it }; n.msg(3)?.let { place(p, it) }; p.snr = n.float(4) ?: p.snr; time(n.long(5) and 0xffffffffL)?.let { p.heard = maxOf(p.heard, it) }; n.msg(6)?.let { metrics(p, it) }; p.channel = n.int(7); p.mqtt = n.flag(8); if (n.has(9)) p.hops = n.int(9); p.favorite = n.flag(10); p.ignored = n.flag(11); p.checked = n.flag(12); p.muted = n.flag(13) }
    private fun mine(id: Int) = chats.values.firstNotNullOfOrNull { l -> l.lastOrNull { it.mine && it.id == id } }
    private fun fail(m: MtMsg, why: String) { if (m.state == MtMsg.DELIVERED || m.state == MtMsg.FAILED) return; m.state = MtMsg.FAILED; m.why = why; trace("mesaj netrimis: $why") }

    private fun packet(k: PbIn) {
        val from = k.int(1); val to = k.int(2); val d = k.msg(4); val start = k.int(15); val hops = if (start > 0 && start >= k.int(9)) start - k.int(9) else null
        if (from != me && from != 0) peer(from).let { p -> p.heard = now(); if (k.has(8) && hops == 0) p.snr = k.float(8); if (hops != null) p.hops = hops; p.mqtt = k.flag(14); if (d != null && !k.flag(17)) p.channel = k.int(3) }
        if (from != me && from != 0) { heard.addLast("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(now()))}  ${MtFacts.id(from)}  ${if (d == null) "criptat" else MtFacts.port(d.int(1))}${k.float(8)?.let { "  SNR ${AprsFacts.number(it.toDouble())}" }.orEmpty()}${hops?.let { "  $it salturi" }.orEmpty()}"); while (heard.size > 200) heard.removeFirst() }
        if (d == null) { foreign++; return }
        val p = peer(if (from == 0) me else from); val body = d.data(2) ?: ByteArray(0)
        when (d.int(1)) {
            1, 10, 11, 66 -> text(k, d, from, to, if (d.int(1) == 1) "" else MtFacts.port(d.int(1)).replaceFirstChar { it.uppercase() } + ": ", body, hops)
            6 -> if (p.num == me || d.int(6) in asked) admin(p.num, PbIn(body)) else trace("răspuns de administrare necerut, ignorat"); 8 -> point(from, PbIn(body))
            65 -> { val x = PbIn(body); when (x.int(1)) { 2 -> p.stores = true; 6 -> notice("Nodul ${p.title} retrimite ${x.msg(3)?.int(1) ?: 0} mesaje"); 5 -> notice("Nodul care păstrează mesajele este ocupat")
                8, 9 -> text(k, d, from, if (x.int(1) == 9) MtFacts.ALL else to, "", x.data(5) ?: ByteArray(0), hops) } }
            70 -> if (d.int(6) != 0) route(from, PbIn(body))
            71 -> { val x = PbIn(body); neighbours[x.int(1)] = x.msgs(4).map { it.int(1) to it.float(2) }; asked.remove(d.int(6)) }
            3 -> { place(p, PbIn(body)); done(d) }; 4 -> { user(p, PbIn(body)); p.user = body; done(d) }
            5 -> { val x = PbIn(body); val e = x.int(3); asked[d.int(6)]?.let { what -> if (e != 0) { asked.remove(d.int(6)); trace("$what: eroare $e"); notice("$what: ${MtFacts.error(e)}") } else if (what.startsWith("Setare") && from != me) { asked.remove(d.int(6)); notice("Nodul la distanță a primit setarea") } }; val m = mine(d.int(6)) ?: return
                if (e != 0) fail(m, MtFacts.error(e)) else if (!x.has(1) && !x.has(2)) { val direct = chats.entries.any { it.value.contains(m) && it.key == chat(from) }; if (direct) { m.state = MtMsg.DELIVERED; m.why = "" } else if (m.state < MtMsg.RELAYED) m.state = MtMsg.RELAYED; trace("mesaj ${if (direct) "confirmat de destinatar" else "preluat de rețea"} în ${(now() - m.at) / 1000} s") } }
            67 -> { val t = PbIn(body); telemetry(p, t); done(d); t.msg(2)?.let { metrics(p, it) }; t.msg(3)?.let { e -> p.env = listOfNotNull(e.float(1)?.let { AprsFacts.number(it.toDouble(), 1) + " °C" }, e.float(2)?.takeIf { it > 0 }?.let { AprsFacts.number(it.toDouble(), 0) + " %" }, e.float(3)?.takeIf { it > 0 }?.let { AprsFacts.number(it.toDouble(), 0) + " hPa" }).joinToString(" · ") } }
        }
    }
    private fun done(d: PbIn) { val w = asked.remove(d.int(6)) ?: return; notice("$w: răspuns primit") }
    private fun text(k: PbIn, d: PbIn, from: Int, to: Int, label: String, body: ByteArray, hops: Int?) {
        if (from == me || from == 0 || !seen.add(from.toLong() shl 32 or (k.int(6).toLong() and 0xffffffffL))) return; if (seen.size > 500) seen.remove(seen.first())
        val channel = to == MtFacts.ALL; val id = if (channel) "c:${k.int(3)}" else chat(from); val t = body.toString(Charsets.UTF_8).take(500)
        if (d.int(8) != 0 && d.int(7) != 0) { chats[id]?.lastOrNull { it.id == d.int(7) }?.let { it.marks += t.take(8); trace("reacție primită"); return } }
        val m = MtMsg(k.int(6), from, label + t, time(k.long(7) and 0xffffffffL) ?: now(), false, snr = k.float(8), hops = hops, reply = d.int(7)); add(id, m); if (open != id) unread[id] = (unread[id] ?: 0) + 1
        trace("mesaj primit, ${if (channel) "canal" else "direct"}${hops?.let { ", $it salturi" }.orEmpty()}${m.snr?.let { ", SNR $it dB" }.orEmpty()}")
        if (!peer(from).ignored && !peer(from).muted && !(channel && channels[k.int(3)]?.muted == true)) arrived(id, m)
    }
    private fun point(from: Int, x: PbIn) { val id = x.int(1); val until = x.long(4) and 0xffffffffL; if (until in 1 until now() / 1000) { points.remove(id); return }; if (!x.has(2) || !x.has(3)) return; val la = x.int(2) / 1e7; val lo = x.int(3) / 1e7
        if (la in -90.0..90.0 && lo in -180.0..180.0) { if (points.size > 200) points.remove(points.keys.first()); points[id] = MtPoint(id, la, lo, x.text(6).take(30), x.text(7).take(100), until * 1000, x.int(5), from) } }
    private fun route(from: Int, x: PbIn) { fun way(first: Int, mid: List<Int>, snr: List<Int>, last: Int) = (listOf(first) + mid + last).mapIndexed { i, n -> n to if (i == 0) null else snr.getOrNull(i - 1)?.takeIf { it != -128 }?.let { it / 4f } }
        val back = x.ints(4); routes[from] = MtRoute(now(), way(me, x.fixeds(1), x.ints(2), from), if (back.isEmpty() && x.fixeds(3).isEmpty()) emptyList() else way(from, x.fixeds(3), back, me)); asked.entries.removeAll { it.value.startsWith("Traseu") }; trace("traseu primit, ${x.fixeds(1).size} noduri între noi"); notice("Traseul a sosit") }
    private fun telemetry(p: MtPeer, t: PbIn) { val v = p.values; fun real(m: PbIn, f: Int, n: String, unit: String, d: Int = 1) { m.float(f)?.let { v[n] = AprsFacts.number(it.toDouble(), d) + " " + unit } }; fun whole(m: PbIn, f: Int, n: String, unit: String) { if (m.has(f)) v[n] = "${m.long(f) and 0xffffffffL} $unit".trim() }
        fun count(m: PbIn, vararg f: Pair<Int, String>) { for ((k, n) in f) p.numbers[n] = (m.long(k) and 0xffffffffL).toDouble() }
        fun share(m: PbIn, busy: Int, air: Int) { m.float(busy)?.let { p.numbers["busy"] = it.toDouble() }; m.float(air)?.let { p.numbers["air"] = it.toDouble() } }
        t.msg(2)?.let { share(it, 3, 4) }; t.msg(6)?.let { share(it, 2, 3); count(it, 4 to "tx", 5 to "rx", 6 to "bad", 9 to "double", 10 to "relay", 14 to "dropped"); p.numbers["noise"] = it.int(15).toDouble() }
        t.msg(2)?.let { real(it, 2, "Tensiune", "V", 2); real(it, 3, "Canal ocupat", "%"); real(it, 4, "Timp de emisie", "%"); if (it.has(5)) v["Pornit de"] = MeshMore.span(it.long(5)) }
        t.msg(3)?.let { real(it, 1, "Temperatură", "°C"); real(it, 2, "Umiditate", "%", 0); real(it, 3, "Presiune", "hPa"); real(it, 5, "Tensiune măsurată", "V", 2); real(it, 6, "Curent măsurat", "mA"); whole(it, 7, "Calitatea aerului (IAQ)", ""); real(it, 8, "Distanță măsurată", "mm", 0); real(it, 9, "Lumină", "lx", 0); real(it, 12, "Ultraviolete", "lx"); whole(it, 13, "Direcția vântului", "°"); real(it, 14, "Vânt", "m/s"); real(it, 16, "Rafale", "m/s"); real(it, 15, "Greutate", "kg", 2); real(it, 18, "Radiații", "µR/h"); real(it, 19, "Ploaie într-o oră", "mm"); real(it, 20, "Ploaie în 24 de ore", "mm"); whole(it, 21, "Umiditatea solului", "%"); real(it, 22, "Temperatura solului", "°C"); whole(it, 40, "Fulgere într-o oră", ""); real(it, 41, "Distanța fulgerelor", "km", 0) }
        t.msg(4)?.let { whole(it, 4, "PM1", "µg/m³"); whole(it, 5, "PM2,5", "µg/m³"); whole(it, 6, "PM10", "µg/m³"); whole(it, 13, "CO₂", "ppm") }
        t.msg(5)?.let { for (c in 1..8) { real(it, 2 * c - 1, "Tensiune $c", "V", 2); real(it, 2 * c, "Curent $c", "mA") } }
        t.msg(6)?.let { whole(it, 4, "Pachete emise", ""); whole(it, 5, "Pachete primite", ""); whole(it, 6, "Pachete stricate", ""); whole(it, 9, "Pachete duble", ""); whole(it, 10, "Pachete repetate", ""); whole(it, 7, "Noduri active", ""); if (it.has(15)) v["Zgomot radio"] = "${it.int(15)} dBm" } }

    // ---- administration of this node, or of another one that knows our key ----
    private fun admin(from: Int, x: PbIn) { x.data(101)?.let { keys[from] = it }; x.msg(6)?.let { config(from, it, 0) }; x.msg(8)?.let { config(from, it, 100) }; x.msg(2)?.let { channel(from, it) }
        x.data(4)?.let { user(peer(from), PbIn(it)); peer(from).user = it }; x.msg(13)?.let { if (from == me) firmware = it.text(1) else peer(from).values["Firmware"] = it.text(1) }; if (x.has(15)) ringtone = x.text(15); if (x.has(11)) canned = x.text(11)
        if (from != me) { asked.entries.removeAll { it.value.startsWith("Citire") }; trace("răspuns de administrare la distanță") } }
    /** One administration request. The own node takes it from the cable; another node receives it by radio, encrypted with its key. */
    fun admin(to: Int, what: String, m: PbOut, wants: Boolean): String? { if (!ready) return "Conectează întâi nodul"; val far = to != me
        if (far) { refusal()?.let { return it }; if (peers[to]?.key != true) return "Nodul tău nu are cheia lui, deci nu îl poate administra"; if (!wants) m.data(101, keys[to] ?: return "Citește întâi o setare a nodului, ca să se deschidă sesiunea") }
        val id = fresh(); asked[id] = what; while (asked.size > 60) asked.remove(asked.keys.first())
        out(PbOut().msg(1, PbOut().fixed(2, to).int(3, if (far) peers[to]!!.channel else 0).msg(4, PbOut().int(1, 6).data(2, m.done()).flag(3, wants)).fixed(6, id).int(9, hopLimit).flag(10, far).flag(17, far))); return null }
    fun readSection(to: Int, s: MtSection) = admin(to, "Citire ${s.title}", PbOut().int(if (s.module) 7 else 5, s.ask), true)
    fun readOwner(to: Int) = admin(to, "Citire nume", PbOut().int(3, 1), true)
    fun readChannel(to: Int, i: Int) = admin(to, "Citire canal", PbOut().int(1, i + 1), true)
    /** Called when the own node is about to restart, so the lost connection is looked for again. */
    var restarts: () -> Unit = {}
    /** Several changes are kept together, so the node saves and restarts once. */
    private fun change(to: Int, l: List<PbOut>): String? { if (to == me) restarts(); if (to != me) { l.forEach { admin(to, "Setare", it, false)?.let { w -> return w } }; return null }
        admin(to, "Setare", PbOut().int(64, 1), false)?.let { return it }; l.forEach { admin(to, "Setare", it, false) }; return admin(to, "Setare", PbOut().int(65, 1), false) }
    fun writeSection(to: Int, s: MtSection, raw: ByteArray): String? { val why = change(to, listOf(PbOut().msg(if (s.module) 35 else 34, PbOut().data(s.key % 100, raw)))); if (why == null) { configs.getOrPut(to) { HashMap() }[s.key] = raw; if (to == me && s.key == 6) radio(PbIn(raw)); trace("setare scrisă: ${s.title}"); changed() }; return why }
    fun writeOwner(to: Int, long: String, short: String, silent: Boolean): String? { val a = long.trim().toByteArray(); val b = short.trim().toByteArray(); if (a.size !in 1..39) return "Numele lung are între 1 și 39 de octeți"; if (b.size !in 1..4) return "Numele scurt are între 1 și 4 octeți"
        var u = peer(to).user ?: return "Citește întâi numele nodului"; u = PbEdit.put(u, 2, PbOut().data(2, a)); u = PbEdit.put(u, 3, PbOut().data(3, b)); u = PbEdit.put(u, 9, PbOut().int(9, if (silent) 1 else 0))
        val why = change(to, listOf(PbOut().data(32, u))); if (why == null) { peer(to).user = u; user(peer(to), PbIn(u)); changed() }; return why }
    private fun channelOut(i: Int, raw: ByteArray?) = PbOut().int(1, i).also { if (raw != null) it.data(2, raw) }.int(3, if (raw == null) 0 else if (i == 0) 1 else 2)
    fun writeChannels(to: Int, l: Map<Int, ByteArray?>): String? { val m = if (to == me) channels else farChannels.getOrPut(to) { java.util.TreeMap() }; if (l[0] == null && 0 in l) return "Canalul principal nu poate fi șters"
        val why = change(to, l.map { (i, raw) -> PbOut().msg(33, channelOut(i, raw)) }); if (why == null) { l.forEach { (i, raw) -> channel(to, PbIn(channelOut(i, raw).done())) }; trace("canale scrise: ${l.size}"); changed() }; return why }
    fun channelRaw(old: ByteArray, name: String, key: ByteArray, precision: Int, muted: Boolean, up: Boolean, down: Boolean): ByteArray { require(name.toByteArray().size <= 11) { "Numele canalului are cel mult 11 octeți" }; require(key.size in setOf(0, 1, 16, 32)) { "Cheia are 0, 1, 16 sau 32 de octeți" }
        var r = PbEdit.put(old, 2, if (key.isEmpty()) null else PbOut().data(2, key)); r = PbEdit.put(r, 3, if (name.isEmpty()) null else PbOut().data(3, name.toByteArray())); r = PbEdit.put(r, 5, if (up) PbOut().int(5, 1) else null); r = PbEdit.put(r, 6, if (down) PbOut().int(6, 1) else null)
        val m = PbOut().also { if (precision > 0) it.int(1, precision) }.flag(2, muted); return PbEdit.put(r, 7, PbOut().msg(7, m)) }
    /** Channels received as a link: added after the present ones, or in place of all of them together with the radio settings. */
    fun useChannels(c: MtLink.Channels, replace: Boolean): String? { if (!ready) return "Conectează întâi nodul"
        if (replace) { val l = LinkedHashMap<Int, ByteArray?>(); c.settings.forEachIndexed { i, s -> l[i] = s }; for (i in c.settings.size..7) if (i in channels) l[i] = null
            val items = l.map { (i, raw) -> PbOut().msg(33, channelOut(i, raw)) } + listOfNotNull(c.lora?.let { PbOut().msg(34, PbOut().data(6, it)) }); val why = change(me, items); if (why == null) { l.forEach { (i, raw) -> channel(me, PbIn(channelOut(i, raw).done())) }; c.lora?.let { configs.getOrPut(me) { HashMap() }[6] = it; radio(PbIn(it)) }; changed() }; return why }
        fun same(a: ByteArray, b: ByteArray) = PbIn(a).let { x -> PbIn(b).let { y -> x.text(3) == y.text(3) && (x.data(2) ?: ByteArray(0)).contentEquals(y.data(2) ?: ByteArray(0)) } }
        val new = c.settings.filter { s -> channels.values.none { same(it.raw, s) } }; if (new.isEmpty()) return "Canalele sunt deja în nod"; val free = (1..7).filter { it !in channels }; if (free.size < new.size) return "Nodul mai are loc numai pentru ${free.size} canale"
        return writeChannels(me, new.mapIndexed { i, s -> free[i] to s }.toMap()) }
    fun addContact(c: MtLink.Contact): String? { val why = admin(me, "Contact", PbOut().msg(66, PbOut().int(1, c.num.toLong() and 0xffffffffL).data(2, c.user)), false); if (why == null) { user(peer(c.num), PbIn(c.user)); peer(c.num).user = c.user; changed() }; return why }
    fun mark(p: MtPeer, favorite: Boolean? = null, ignored: Boolean? = null, muted: Boolean? = null): String? { val n = p.num.toLong() and 0xffffffffL
        val why = when { favorite != null -> admin(me, "Favorit", PbOut().int(if (favorite) 39 else 40, n), false); ignored != null -> admin(me, "Ignorat", PbOut().int(if (ignored) 47 else 48, n), false); muted != null && muted != p.muted -> admin(me, "Fără sunet", PbOut().int(49, n), false); else -> null }
        if (why == null) { favorite?.let { p.favorite = it }; ignored?.let { p.ignored = it }; muted?.let { p.muted = it }; changed() }; return why }
    fun removePeer(p: MtPeer): String? { val why = admin(me, "Ștergere nod", PbOut().int(38, p.num.toLong() and 0xffffffffL), false); if (why == null) { peers.remove(p.num); changed() }; return why }
    fun restart(to: Int): String? { if (to == me) restarts(); return admin(to, "Setare: repornire", PbOut().int(97, 5), false) }
    fun powerOff(to: Int) = admin(to, "Setare: oprire", PbOut().int(98, 5), false)
    fun forgetNodes(to: Int) = admin(to, "Setare: golirea listei", PbOut().int(100, 1), false)
    fun setTime() = admin(me, "Setare: ora", PbOut().fixed(43, (now() / 1000).toInt()), false)
    fun fixPosition(to: Int, lat: Double, lon: Double, alt: Int) = admin(to, "Setare: poziție", PbOut().msg(41, PbOut().fixed(1, Math.round(lat * 1e7).toInt()).fixed(2, Math.round(lon * 1e7).toInt()).int(3, alt)), false)
    fun freePosition(to: Int) = admin(to, "Setare: poziție", PbOut().int(42, 1), false)
    fun readExtras() { admin(me, "Citire mesaje pregătite", PbOut().int(10, 1), true); admin(me, "Citire sonerie", PbOut().int(14, 1), true) }
    fun writeCanned(s: String) = if (s.toByteArray().size > 200) "Cel mult 200 de octeți" else admin(me, "Setare", PbOut().data(36, s.toByteArray()), false).also { if (it == null) canned = s }
    fun writeRingtone(s: String) = if (s.toByteArray().size > 230) "Cel mult 230 de octeți" else admin(me, "Setare", PbOut().data(37, s.toByteArray()), false).also { if (it == null) ringtone = s }
    /** Operation as a licensed amateur: call sign as name and no encryption, as the rules ask. */
    fun ham(call: String, short: String, dbm: Int, mhz: Float): String? { if (!call.matches(Regex("(?i)[A-Z0-9]{1,3}[0-9][A-Z0-9/]{1,5}"))) return "Scrie indicativul tău"; if (short.toByteArray().size !in 1..4) return "Numele scurt are între 1 și 4 octeți"; return admin(me, "Setare: radioamator", PbOut().msg(18, PbOut().data(1, call.uppercase().toByteArray()).int(2, dbm).fixed(3, mhz.toRawBits()).data(4, short.toByteArray())), false) }

    // ---- questions sent by radio ----
    private fun question(p: MtPeer, what: String, port: Int, body: ByteArray): String? { refusal()?.let { return it }; if (p.num == me) return "Acesta este nodul tău"; val id = fresh(); asked[id] = what; val hidden = p.key && port !in setOf(4, 70)
        out(PbOut().msg(1, PbOut().fixed(2, p.num).int(3, p.channel).msg(4, PbOut().int(1, port).data(2, body).flag(3, true)).fixed(6, id).int(9, hopLimit).flag(10, true).flag(17, hidden))); return null }
    fun askRoute(p: MtPeer) = question(p, "Traseu", 70, ByteArray(0))
    fun askPosition(p: MtPeer) = question(p, "Poziția", 3, ByteArray(0))
    fun askName(p: MtPeer) = question(p, "Numele", 4, peers[me]?.user ?: ByteArray(0))
    fun askTelemetry(p: MtPeer, kind: Int) = question(p, "Telemetria", 67, PbOut().msg(kind, PbOut()).done())
    fun askNeighbours(p: MtPeer) = question(p, "Vecinii", 71, ByteArray(0))
    fun askHistory(p: MtPeer, minutes: Int) = question(p, "Mesajele păstrate", 65, PbOut().int(1, 65).msg(3, PbOut().int(1, 25).int(2, minutes)).done())
    fun react(chat: String, m: MtMsg, emoji: String): String? { refusal()?.let { return it }; out(packetOut(chat, 1, emoji.toByteArray(), fresh(), true, m.id, 1)); m.marks += emoji; changed(); return null }
    fun place(c: MtChannel, name: String, about: String, lat: Double, lon: Double, hours: Int): String? { refusal()?.let { return it }; if (name.trim().toByteArray().size !in 1..29) return "Numele punctului are între 1 și 29 de octeți"; if (about.toByteArray().size > 99) return "Descriere prea lungă"; if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return "Coordonate greșite"; val until = if (hours == 0) 0x7fffffffL else now() / 1000 + hours * 3600L
        val b = PbOut().int(1, fresh().toLong() and 0xffffffffL).fixed(2, Math.round(lat * 1e7).toInt()).fixed(3, Math.round(lon * 1e7).toInt()).int(4, until).data(6, name.trim().toByteArray()).data(7, about.trim().toByteArray()).done(); out(packetOut(chat(c), 8, b, fresh(), false)); point(me, PbIn(b)); changed(); return null }
    fun removePoint(c: MtChannel, p: MtPoint): String? { refusal()?.let { return it }; if (p.lockedTo != 0 && p.lockedTo != me) return "Punctul poate fi șters numai de cel care l-a pus"; out(packetOut(chat(c), 8, PbOut().int(1, p.id.toLong() and 0xffffffffL).int(4, 1).done(), fresh(), false)); points.remove(p.id); changed(); return null }
    fun fromInternet(topic: String, body: ByteArray, kept: Boolean) { if (ready && body.size < 450) out(PbOut().msg(6, PbOut().data(1, topic.toByteArray()).data(2, body).flag(4, kept))) }

    private fun add(chat: String, m: MtMsg) { val l = chats.getOrPut(chat) { ArrayList() }; l += m; while (l.size > 300) l.removeAt(0) }

    /** Why nothing can be transmitted, or null. */
    fun refusal(): String? = when { !ready -> "Conectează întâi nodul"; region == 0 -> "Nodul nu are regiunea aleasă, deci nu emite. Alege-o în Setări → Radio LoRa."; !transmits -> "Emisia este oprită din setările nodului"; else -> null }
    private fun packetOut(chat: String, port: Int, body: ByteArray, id: Int, ack: Boolean, reply: Int = 0, emoji: Int = 0): PbOut { val n = chat.drop(2).toInt(); val one = chat.startsWith("n:"); val p = if (one) peer(n) else null
        return PbOut().msg(1, PbOut().fixed(2, if (one) n else MtFacts.ALL).int(3, if (one) p!!.channel else n).msg(4, PbOut().int(1, port).data(2, body).also { if (reply != 0) it.fixed(7, reply); if (emoji != 0) it.fixed(8, emoji) }).fixed(6, id).int(9, hopLimit).flag(10, ack).flag(17, p?.key == true)) }
    private fun fresh(): Int { var i = 0; while (i == 0) i = rnd.nextInt(); return i }
    /** Null when the node took it over, otherwise the reason. */
    fun say(chat: String, text: String, reply: Int = 0): String? { refusal()?.let { return it }; val b = text.trim().toByteArray(); if (b.isEmpty()) return "Scrie un mesaj"; if (b.size > 200) return "Mesaj prea lung: ${b.size} din 200 de octeți"
        if (chat.startsWith("c:") && chat.drop(2).toInt() !in channels) return "Canalul nu mai există în nod"; if (chat == chat(me)) return "Acesta este nodul tău"
        val id = fresh(); add(chat, MtMsg(id, me, text.trim(), now(), true, reply = reply)); out(packetOut(chat, 1, b, id, true, reply)); changed(); return null }
    fun position(c: MtChannel, lat: Double, lon: Double, bits: Int): String? { refusal()?.let { return it }; out(packetOut(chat(c), 3, PbOut().fixed(1, MtFacts.coarse(lat, bits)).fixed(2, MtFacts.coarse(lon, bits)).int(5, 3).fixed(7, (now() / 1000).toInt()).int(23, bits).done(), fresh(), false)); return null }

    fun save(): String = JSONObject().put("v", 1).put("chats", JSONObject().also { o -> chats.forEach { (k, l) -> o.put(k, JSONArray().also { a -> l.forEach { a.put(JSONArray().put(it.id).put(it.who).put(it.text).put(it.at).put(it.mine).put(it.state).put(it.why).put(it.reply).put(it.marks.joinToString(" "))) } }) } }).toString()
    fun restore(s: String) { val o = JSONObject(s).getJSONObject("chats"); for (k in o.keys()) { if (!k.matches(Regex("[cn]:-?\\d+"))) continue; val a = o.getJSONArray(k); val old = (0 until a.length()).map { i -> val m = a.getJSONArray(i); MtMsg(m.getInt(0), m.getInt(1), m.getString(2), m.getLong(3), m.getBoolean(4), m.getInt(5).let { if (it == MtMsg.WAITING) MtMsg.SENT else it }, why = m.optString(6), reply = m.optInt(7)).also { x -> x.marks += m.optString(8).split(" ").filter { e -> e.isNotEmpty() } } }
        val l = chats.getOrPut(k) { ArrayList() }; val have = l.map { it.id }.toSet(); l.addAll(0, old.filter { it.id !in have }) } }
}
