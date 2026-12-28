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

class MtPeer(val num: Int) { var name = ""; var short = ""; var lat = 0.0; var lon = 0.0; var placed = false; var bits = 0; var snr: Float? = null; var heard = 0L; var battery = 0; var volts: Float? = null; var hops: Int? = null; var mqtt = false; var channel = 0; var key = false; var env = ""; var silent = false
    val id get() = MtFacts.id(num); val title get() = name.ifBlank { id } }
class MtChannel(val index: Int, val name: String, val primary: Boolean, val keyBytes: Int, val precision: Int) { val open get() = keyBytes <= 1 }
class MtMsg(val id: Int, val who: Int, val text: String, val at: Long, val mine: Boolean, var state: Int = 0, val snr: Float? = null, val hops: Int? = null, var why: String = "") { companion object { const val WAITING = 0; const val SENT = 1; const val RELAYED = 2; const val DELIVERED = 3; const val FAILED = 4 } }

object MtFacts {
    const val ALL = -1
    fun id(n: Int) = "!%08x".format(n)
    fun region(n: Int) = mapOf(1 to "America de Nord, 915 MHz", 2 to "Europa, 433 MHz", 3 to "Europa, 868 MHz", 13 to "2,4 GHz", 27 to "Radioamatori, 2 m", 29 to "Europa, 866 MHz", 30 to "Europa, 874 MHz", 31 to "Europa, 917 MHz", 32 to "Europa, 868 MHz îngust", 34 to "Radioamatori, 70 cm")[n] ?: if (n == 0) "nealeasă" else "cod $n"
    private val presets = listOf("LongFast", "LongSlow", "VeryLongSlow", "MediumSlow", "MediumFast", "ShortSlow", "ShortFast", "LongModerate", "ShortTurbo", "LongTurbo", "LiteFast", "LiteSlow", "NarrowFast", "NarrowSlow", "TinyFast", "TinySlow", "MediumTurbo")
    fun preset(n: Int) = presets.getOrNull(n) ?: "cod $n"
    fun error(n: Int) = when (n) { 0 -> ""; 1 -> "nu există drum până la el"; 2 -> "refuzat pe drum"; 3 -> "a expirat timpul"; 4 -> "nodul nu are radioul pornit"; 5 -> "nu a confirmat nimeni"; 6 -> "canalul nu se potrivește"; 7 -> "mesajul este prea lung"; 8 -> "fără răspuns"; 9 -> "s-a atins limita legală de timp de emisie; încearcă mai târziu"; 33 -> "neautorizat"; 34, 39 -> "criptarea către el a eșuat"; 35 -> "nodul nu are cheia lui"; 38 -> "prea multe mesaje într-un timp scurt"; else -> "eroare $n" }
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
    private var usePreset = true; private var hopLimit = 3; var transmits = true; private set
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
            r.msg(4)?.let { info(it); loading++ }
            r.msg(5)?.msg(6)?.let { usePreset = it.flag(1); preset = it.int(2); region = it.int(7); hopLimit = it.int(8).takeIf { h -> h in 1..7 } ?: 3; transmits = it.flag(9) }
            r.msg(10)?.let { c -> val i = c.int(1); val s = c.msg(2); if (c.int(3) == 0) channels.remove(i) else channels[i] = MtChannel(i, s?.text(3).orEmpty(), c.int(3) == 1, s?.data(2)?.size ?: 0, s?.msg(7)?.int(1) ?: 0) }
            r.msg(13)?.let { firmware = it.text(1) }
            r.msg(11)?.let { q -> val id = q.int(4); if (id != 0) mine(id)?.let { m -> if (q.int(1) != 0) fail(m, "nodul nu l-a primit (cod ${q.int(1)})") else if (m.state == MtMsg.WAITING) m.state = MtMsg.SENT } }
            r.msg(2)?.let(::packet)
            if (r.has(7) && r.int(7) == nonce) { ready = true; trace("pregătit: firmware ${firmware.ifBlank { "?" }}, regiune ${MtFacts.region(region)}, ${MtFacts.preset(preset)}, ${peers.size} noduri, ${channels.size} canale") }
            if (r.flag(8)) { trace("nodul a repornit"); begin() }
        } catch (e: Exception) { trace("mesaj nefolosit: ${e.message}") }
        changed()
    }
    private fun user(p: MtPeer, u: PbIn) { p.name = u.text(2).trim(); p.short = u.text(3).trim(); p.key = (u.data(8)?.size ?: 0) == 32; p.silent = u.flag(9) }
    private fun place(p: MtPeer, x: PbIn) { if (!x.has(1) || !x.has(2)) return; val la = x.int(1) / 1e7; val lo = x.int(2) / 1e7; if (la == 0.0 && lo == 0.0 || la !in -90.0..90.0 || lo !in -180.0..180.0) return; p.lat = la; p.lon = lo; p.placed = true; p.bits = x.int(23) }
    private fun metrics(p: MtPeer, m: PbIn) { if (m.has(1)) p.battery = m.int(1); m.float(2)?.let { p.volts = it } }
    private fun time(s: Long) = (s * 1000).takeIf { it in 1_600_000_000_000L..now() + 600_000 }
    private fun info(n: PbIn) { val p = peer(n.int(1)); n.msg(2)?.let { user(p, it) }; n.msg(3)?.let { place(p, it) }; p.snr = n.float(4) ?: p.snr; time(n.long(5) and 0xffffffffL)?.let { p.heard = maxOf(p.heard, it) }; n.msg(6)?.let { metrics(p, it) }; p.channel = n.int(7); p.mqtt = n.flag(8); if (n.has(9)) p.hops = n.int(9) }
    private fun mine(id: Int) = chats.values.firstNotNullOfOrNull { l -> l.lastOrNull { it.mine && it.id == id } }
    private fun fail(m: MtMsg, why: String) { if (m.state == MtMsg.DELIVERED || m.state == MtMsg.FAILED) return; m.state = MtMsg.FAILED; m.why = why; trace("mesaj netrimis: $why") }

    private fun packet(k: PbIn) {
        val from = k.int(1); val to = k.int(2); val d = k.msg(4); val start = k.int(15); val hops = if (start > 0 && start >= k.int(9)) start - k.int(9) else null
        if (from != me && from != 0) peer(from).let { p -> p.heard = now(); if (k.has(8) && hops == 0) p.snr = k.float(8); if (hops != null) p.hops = hops; p.mqtt = k.flag(14); if (d != null && !k.flag(17)) p.channel = k.int(3) }
        if (d == null) { foreign++; return }
        val p = peer(if (from == 0) me else from); val body = d.data(2) ?: ByteArray(0)
        when (d.int(1)) {
            1 -> { if (from == me || from == 0 || !seen.add(from.toLong() shl 32 or (k.int(6).toLong() and 0xffffffffL))) return; if (seen.size > 500) seen.remove(seen.first())
                val id = if (to == MtFacts.ALL) "c:${k.int(3)}" else chat(from); val m = MtMsg(k.int(6), from, body.toString(Charsets.UTF_8).take(500), time(k.long(7) and 0xffffffffL) ?: now(), false, snr = k.float(8), hops = hops); add(id, m); if (open != id) unread[id] = (unread[id] ?: 0) + 1
                trace("mesaj primit, ${if (to == MtFacts.ALL) "canal" else "direct"}${hops?.let { ", $it salturi" }.orEmpty()}${m.snr?.let { ", SNR $it dB" }.orEmpty()}"); arrived(id, m) }
            3 -> place(p, PbIn(body)); 4 -> user(p, PbIn(body))
            5 -> { val x = PbIn(body); val m = mine(d.int(6)) ?: return; val e = x.int(3)
                if (e != 0) fail(m, MtFacts.error(e)) else if (!x.has(1) && !x.has(2)) { val direct = chats.entries.any { it.value.contains(m) && it.key == chat(from) }; if (direct) { m.state = MtMsg.DELIVERED; m.why = "" } else if (m.state < MtMsg.RELAYED) m.state = MtMsg.RELAYED; trace("mesaj ${if (direct) "confirmat de destinatar" else "preluat de rețea"} în ${(now() - m.at) / 1000} s") } }
            67 -> { val t = PbIn(body); t.msg(2)?.let { metrics(p, it) }; t.msg(3)?.let { e -> p.env = listOfNotNull(e.float(1)?.let { AprsFacts.number(it.toDouble(), 1) + " °C" }, e.float(2)?.takeIf { it > 0 }?.let { AprsFacts.number(it.toDouble(), 0) + " %" }, e.float(3)?.takeIf { it > 0 }?.let { AprsFacts.number(it.toDouble(), 0) + " hPa" }).joinToString(" · ") } }
        }
    }
    private fun add(chat: String, m: MtMsg) { val l = chats.getOrPut(chat) { ArrayList() }; l += m; while (l.size > 300) l.removeAt(0) }

    /** Why nothing can be transmitted, or null. */
    fun refusal(): String? = when { !ready -> "Conectează întâi nodul"; region == 0 -> "Nodul nu are regiunea aleasă, deci nu emite. Alege-o întâi în aplicația Meshtastic."; !transmits -> "Emisia este oprită din setările nodului"; else -> null }
    private fun packetOut(chat: String, port: Int, body: ByteArray, id: Int, ack: Boolean): PbOut { val n = chat.drop(2).toInt(); val one = chat.startsWith("n:"); val p = if (one) peer(n) else null
        return PbOut().msg(1, PbOut().fixed(2, if (one) n else MtFacts.ALL).int(3, if (one) p!!.channel else n).msg(4, PbOut().int(1, port).data(2, body)).fixed(6, id).int(9, hopLimit).flag(10, ack).flag(17, p?.key == true)) }
    private fun fresh(): Int { var i = 0; while (i == 0) i = rnd.nextInt(); return i }
    /** Null when the node took it over, otherwise the reason. */
    fun say(chat: String, text: String): String? { refusal()?.let { return it }; val b = text.trim().toByteArray(); if (b.isEmpty()) return "Scrie un mesaj"; if (b.size > 200) return "Mesaj prea lung: ${b.size} din 200 de octeți"
        if (chat.startsWith("c:") && chat.drop(2).toInt() !in channels) return "Canalul nu mai există în nod"; if (chat == chat(me)) return "Acesta este nodul tău"
        val id = fresh(); add(chat, MtMsg(id, me, text.trim(), now(), true)); out(packetOut(chat, 1, b, id, true)); changed(); return null }
    fun position(c: MtChannel, lat: Double, lon: Double, bits: Int): String? { refusal()?.let { return it }; out(packetOut(chat(c), 3, PbOut().fixed(1, MtFacts.coarse(lat, bits)).fixed(2, MtFacts.coarse(lon, bits)).int(5, 3).fixed(7, (now() / 1000).toInt()).int(23, bits).done(), fresh(), false)); return null }

    fun save(): String = JSONObject().put("v", 1).put("chats", JSONObject().also { o -> chats.forEach { (k, l) -> o.put(k, JSONArray().also { a -> l.forEach { a.put(JSONArray().put(it.id).put(it.who).put(it.text).put(it.at).put(it.mine).put(it.state).put(it.why)) } }) } }).toString()
    fun restore(s: String) { val o = JSONObject(s).getJSONObject("chats"); for (k in o.keys()) { if (!k.matches(Regex("[cn]:-?\\d+"))) continue; val a = o.getJSONArray(k); val old = (0 until a.length()).map { i -> val m = a.getJSONArray(i); MtMsg(m.getInt(0), m.getInt(1), m.getString(2), m.getLong(3), m.getBoolean(4), m.getInt(5).let { if (it == MtMsg.WAITING) MtMsg.SENT else it }, why = m.optString(6)) }
        val l = chats.getOrPut(k) { ArrayList() }; val have = l.map { it.id }.toSet(); l.addAll(0, old.filter { it.id !in have }) } }
}
