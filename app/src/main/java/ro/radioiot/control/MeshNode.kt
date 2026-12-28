package ro.radioiot.control

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

/** Frames of the MeshCore companion protocol, checked against examples/companion_radio/MyMesh.cpp (protocol 14). */
object MeshFrames {
    data class Device(val protocol: Int, val contacts: Int, val channels: Int, val build: String, val model: String, val version: String)
    data class Self(val txDbm: Int, val maxDbm: Int, val key: String, val lat: Double, val lon: Double, val sharesPosition: Int, val telemetry: Int, val manualAdd: Int, val freqKhz: Long, val bandwidthHz: Long, val sf: Int, val cr: Int, val name: String) {
        val placed get() = lat != 0.0 || lon != 0.0
    }
    data class Channel(val index: Int, val name: String, val secret: String)
    data class Received(val channel: Int?, val from: String, val hops: Int?, val snr: Double?, val type: Int, val sentAt: Long, val author: String, val text: String)

    private fun le(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 255
    fun key(hex: String): ByteArray { require(hex.matches(Regex("[0-9a-f]{64}"))); return bytes(hex) }
    fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    fun device(b: ByteArray): Device? {
        if (b.size < 2 || u(b, 0) != 13) return null
        fun s(from: Int, to: Int) = if (b.size > from) MeshCoreProtocol.str(b, from, minOf(to, b.size)) else ""
        return Device(u(b, 1), if (b.size > 2) u(b, 2) * 2 else 0, if (b.size > 3) u(b, 3) else 8, s(8, 20), s(20, 60), s(60, 80))
    }
    fun self(b: ByteArray): Self? {
        if (b.size < 58 || u(b, 0) != 5) return null
        return Self(b[2].toInt(), b[3].toInt(), MeshCoreProtocol.hex(b.copyOfRange(4, 36)), MeshCoreProtocol.i32(b, 36) / 1e6, MeshCoreProtocol.i32(b, 40) / 1e6, u(b, 45), u(b, 46), u(b, 47),
            MeshCoreProtocol.u32(b, 48), MeshCoreProtocol.u32(b, 52), u(b, 56), u(b, 57), MeshCoreProtocol.str(b, 58))
    }
    fun channel(b: ByteArray) = if (b.size < 50 || u(b, 0) != 18) null else Channel(u(b, 1), MeshCoreProtocol.str(b, 2, 34), MeshCoreProtocol.hex(b.copyOfRange(34, 50)))
    fun received(b: ByteArray): Received? {
        if (b.isEmpty()) return null
        val code = u(b, 0); if (code !in listOf(7, 8, 16, 17)) return null
        val v3 = code >= 16; val direct = code == 7 || code == 16; var o = if (v3) 4 else 1; val n = if (direct) 6 else 1
        if (b.size < o + n + 6) return null
        val from = if (direct) MeshCoreProtocol.hex(b.copyOfRange(o, o + n)) else ""; val index = if (direct) null else u(b, o); o += n
        val path = u(b, o); val type = u(b, o + 1); val at = MeshCoreProtocol.u32(b, o + 2); o += 6
        var author = ""; if (type == 2 && direct) { if (b.size < o + 4) return null; author = MeshCoreProtocol.hex(b.copyOfRange(o, o + 4)); o += 4 }
        return Received(index, from, if (path == 255) null else path and 63, if (v3) b[1] / 4.0 else null, type, at, author, MeshCoreProtocol.str(b, o))
    }
    fun setPosition(lat: Double, lon: Double): ByteArray { require(lat in -90.0..90.0 && lon in -180.0..180.0); return byteArrayOf(14) + le((lat * 1e6).roundToInt()) + le((lon * 1e6).roundToInt()) }
    /** Command 38 writes several preferences at once, so the ones read from the node are sent back unchanged. */
    fun sharePosition(s: Self, on: Boolean) = byteArrayOf(38, s.manualAdd.toByte(), s.telemetry.toByte(), if (on) 1 else 0)
    fun advert(flood: Boolean) = byteArrayOf(7, if (flood) 1 else 0)
    fun name(n: String): ByteArray { val b = n.trim().toByteArray(); require(b.size in 1..31 && n.none { it < ' ' }) { "Numele trebuie să aibă 1–31 de octeți" }; return byteArrayOf(8) + b }
    fun time(seconds: Long) = byteArrayOf(6) + le(seconds.toInt())
    fun power(dbm: Int, max: Int): ByteArray { require(dbm in -9..max) { "Puterea poate fi între -9 și $max dBm" }; return byteArrayOf(12, dbm.toByte()) }
    fun radio(khz: Long, hz: Long, sf: Int, cr: Int): ByteArray {
        require(khz in 150_000..2_500_000 && hz in 7_000..500_000 && sf in 5..12 && cr in 5..8) { "Parametri radio în afara limitelor nodului" }
        return byteArrayOf(11) + le(khz.toInt()) + le(hz.toInt()) + byteArrayOf(sf.toByte(), cr.toByte())
    }
    fun setChannel(index: Int, name: String, secret: ByteArray): ByteArray {
        val n = name.toByteArray(); require(index in 0..255 && n.size <= 31 && secret.size == 16) { "Nume de canal prea lung sau cheie greșită" }
        require(name.isBlank() || secret.any { it != 0.toByte() }) { "O cheie numai din zerouri nu este privată" }
        return byteArrayOf(32, index.toByte()) + n.copyOf(32) + secret
    }
    /** The key of a public topic channel is derived from its name, so anyone who knows the name can read it. */
    fun hashtag(name: String) = MessageDigest.getInstance("SHA-256").digest(name.toByteArray()).copyOf(16)
    fun topic(s: String): String { val n = "#" + s.trim().removePrefix("#").lowercase(Locale.ROOT); require(n.matches(Regex("#[a-z0-9-]{1,30}"))) { "Folosește litere fără diacritice, cifre sau liniuță" }; return n }
    /** A contact that was not heard yet: the way to it is unknown and the time is zero, so its next advert is accepted. */
    fun addContact(key: String, type: Int, name: String): ByteArray { val n = name.toByteArray(); require(type in 1..4 && n.size in 1..31); return byteArrayOf(9) + key(key) + byteArrayOf(type.toByte(), 0, -1) + ByteArray(64) + n.copyOf(32) + le(0) }
    fun resetPath(key: String) = byteArrayOf(13) + key(key)
    fun remove(key: String) = byteArrayOf(15) + key(key)
    fun askTelemetry(key: String) = byteArrayOf(39, 0, 0, 0) + key(key)

    /** Cayenne LPP values; an unknown type ends the reading because its length is unknown. */
    fun telemetry(b: ByteArray): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>(); var i = 0
        fun num(at: Int, n: Int, signed: Boolean = false): Long { var v = 0L; for (k in 0 until n) v = v shl 8 or u(b, at + k).toLong(); return if (signed && v >= 1L shl (n * 8 - 1)) v - (1L shl (n * 8)) else v }
        while (i + 2 < b.size) {
            val type = u(b, i + 1); if (u(b, i) == 0) break; val p = i + 2
            val size = when (type) { 0, 1, 102, 104, 120, 142 -> 1; 2, 3, 101, 103, 115, 116, 117, 121, 125, 128, 132 -> 2; 135 -> 3; 100, 118, 130, 131, 133 -> 4; 113, 134 -> 6; 136 -> 9; else -> return out }
            if (p + size > b.size) break
            fun f(v: Double, d: Int) = AprsFacts.number(v, d)
            when (type) {
                103 -> out += "Temperatură" to f(num(p, 2, true) / 10.0, 1) + " °C"; 104 -> out += "Umiditate" to f(num(p, 1) / 2.0, 1) + " %"; 115 -> out += "Presiune" to f(num(p, 2) / 10.0, 1) + " hPa"
                116 -> out += "Tensiune" to f(num(p, 2) / 100.0, 2) + " V"; 117 -> out += "Curent" to f(num(p, 2) / 1000.0, 3) + " A"; 120 -> out += "Procent" to "${num(p, 1)} %"; 121 -> out += "Altitudine" to "${num(p, 2, true)} m"
                101 -> out += "Lumină" to "${num(p, 2)} lx"; 128 -> out += "Putere" to "${num(p, 2)} W"; 125 -> out += "Concentrație" to "${num(p, 2)} ppm"
                136 -> out += "Poziție" to String.format(Locale.US, "%.4f, %.4f", num(p, 3, true) / 1e4, num(p + 3, 3, true) / 1e4)
            }
            i = p + size
        }
        return out
    }
    fun battery(mv: Int): Int {
        val t = listOf(3300 to 0, 3600 to 8, 3700 to 20, 3780 to 40, 3850 to 55, 3950 to 70, 4060 to 85, 4180 to 100)
        if (mv <= t[0].first) return 0; val k = t.indexOfFirst { mv <= it.first }; if (k < 0) return 100
        val (a, x) = t[k - 1]; val (b, y) = t[k]; return x + (y - x) * (mv - a) / (b - a)
    }
}

/** Position as text inside a message, so that it also reaches people whose application shows no map. */
object MeshPlace {
    val precisions = listOf("Exactă", "Aproximativ 100 m", "Aproximativ 1 km")
    fun round(v: Double, precision: Int): Double { val k = when (precision) { 0 -> 1e5; 1 -> 1e3; else -> 1e2 }; return Math.round(v * k) / k }
    fun text(lat: Double, lon: Double, precision: Int) = "Locația mea: " + round(lat, precision) + "," + round(lon, precision)
    fun find(s: String): Pair<Double, Double>? {
        val m = Regex("(-?[0-9]{1,2}\\.[0-9]{2,7}) ?, ?(-?[0-9]{1,3}\\.[0-9]{2,7})").find(s) ?: return null
        val a = m.groupValues[1].toDouble(); val b = m.groupValues[2].toDouble(); return if (a in -90.0..90.0 && b in -180.0..180.0) a to b else null
    }
}

data class MeshMsg(val mine: Boolean, val who: String, val text: String, val at: Long, val hops: Int? = null, val snr: Double? = null, var state: Int = SENT, var ack: String? = null, var due: Long = 0) {
    companion object { const val WAITING = 0; const val SENT = 1; const val DELIVERED = 2; const val FAILED = 3; const val SILENT = 4 }
}

/** One node: strict command/reply order, contacts, channels and conversations. Transport and screen stay outside. */
class MeshNode(private val now: () -> Long, private val write: (ByteArray) -> Unit, private val changed: () -> Unit) {
    private class Command(val bytes: ByteArray, val reply: (ByteArray?) -> Unit) { var at = 0L }
    var device: MeshFrames.Device? = null; private set
    var self: MeshFrames.Self? = null; private set
    var batteryMv = 0; private set
    var clockDrift: Long? = null; private set
    val ready get() = self != null
    val contacts = linkedMapOf<String, MeshCoreProtocol.Contact>()
    /** Heard, but not stored in the node because it adds contacts manually. */
    val discovered = hashSetOf<String>()
    val channels = sortedMapOf<Int, MeshFrames.Channel>()
    val chats = linkedMapOf<String, MutableList<MeshMsg>>()
    val unread = hashMapOf<String, Int>()
    val telemetry = hashMapOf<String, List<Pair<String, String>>>()
    val log = ArrayDeque<String>()
    var open: String? = null; set(v) { field = v; if (v != null) unread.remove(v) }
    var loading = false; private set
    private val queue = ArrayDeque<Command>(); private var current: Command? = null

    fun chatId(contactKey: String) = "c:" + contactKey.take(12)
    fun chatId(c: MeshFrames.Channel) = "h:" + c.name
    fun contact(chat: String) = if (chat.startsWith("c:")) contacts.entries.firstOrNull { it.key.startsWith(chat.drop(2)) }?.value else null
    fun channel(chat: String) = if (chat.startsWith("h:")) channels.values.firstOrNull { it.name == chat.drop(2) } else null
    fun title(chat: String) = if (chat.startsWith("h:")) chat.drop(2) else contact(chat)?.name?.ifBlank { null } ?: ("Necunoscut " + chat.drop(2).take(6))
    /** Receives technical notes for the application log; names and messages of other people never reach it. */
    var trace: (String) -> Unit = {}
    /** A message that nobody is reading at this moment: conversation and message. */
    var arrived: (String, MeshMsg) -> Unit = { _, _ -> }
    fun note(s: String, private: Boolean = false) { log.addLast(s); while (log.size > 300) log.removeFirst(); if (!private) trace(s) }

    /** The first command after a Bluetooth connection is sometimes lost: it is asked again before giving up. */
    fun begin(again: Int = 2) { send(MeshCoreProtocol.query()) { r -> if (r == null && again > 0) { begin(again - 1); return@send }; device = r?.let(MeshFrames::device); refreshSelf { load() } } }
    fun refreshSelf(then: () -> Unit = {}) = send(MeshCoreProtocol.start()) { r -> val s = r?.let(MeshFrames::self); if (s != null && device != null) { self = s; changed(); then() } else note("Dispozitivul nu răspunde ca un nod MeshCore") }
    fun load() {
        loading = true; send(byteArrayOf(5)) { r -> if (r != null && r[0].toInt() == 9 && r.size >= 5) clockDrift = MeshCoreProtocol.u32(r, 1) - now() / 1000 }
        battery(); loadChannels(); loadContacts(); sync(); send(byteArrayOf(20)) { loading = false }
    }
    fun battery() = send(byteArrayOf(20)) { r -> if (r != null && r[0].toInt() == 12 && r.size >= 3) batteryMv = (r[1].toInt() and 255) or ((r[2].toInt() and 255) shl 8) }
    fun loadChannels() { channels.clear(); for (i in 0 until (device?.channels ?: 8).coerceIn(1, 64)) send(byteArrayOf(31, i.toByte())) { r -> r?.let(MeshFrames::channel)?.takeIf { it.name.isNotBlank() }?.let { channels[it.index] = it } } }
    fun loadContacts() = send(byteArrayOf(4)) { r -> note(if (r == null || r[0].toInt() != 4) "Lista de contacte nu a sosit complet" else "Contacte: ${contacts.size}, canale: ${channels.size}, baterie: $batteryMv mV, ceas: ${clockDrift?.let { "$it s diferență" } ?: "necunoscut"}") }
    fun sync() = send(byteArrayOf(10)) { r -> if (r != null) (r[0].toInt() and 255).let { if (it == 7 || it == 8 || it == 16 || it == 17) { incoming(r); again() } else if (it == 27) again() } }
    private fun again() { if (queue.none { it.bytes.size == 1 && it.bytes[0].toInt() == 10 }) sync() }

    /** Asks the node for one thing; [reply] gets null when it does not answer. */
    fun send(bytes: ByteArray, reply: (ByteArray?) -> Unit = {}) { if (queue.size < 200) { queue.addLast(Command(bytes, reply)); pump() } else reply(null) }
    /** For changes: the result is a sentence for the owner. */
    fun change(bytes: ByteArray, done: (String?) -> Unit) = send(bytes) { r -> done(when { r == null -> "Nodul nu a răspuns"; r[0].toInt() == 1 -> refusal(r); else -> null }) }
    private fun refusal(r: ByteArray) = "Nodul a refuzat: " + when (r.getOrNull(1)?.toInt()) { 1 -> "comanda nu este suportată de firmware"; 2 -> "nu a găsit destinatarul"; 3 -> "coada sau lista este plină"; 4 -> "nu este pregătit"; 5 -> "eroare de memorie"; 6 -> "valoare nepermisă"; else -> "motiv necunoscut" }
    private fun pump() { if (current != null) return; val c = queue.removeFirstOrNull() ?: return; current = c; c.at = now(); write(c.bytes) }
    private fun finish(r: ByteArray?) { val c = current ?: return; current = null; c.reply(r); pump(); changed() }
    /** Call about once a second. */
    fun tick() {
        current?.let { val first = it.bytes[0].toInt() == 22 && !ready; if (now() - it.at > (if (first) 3000 else 8000)) { note(if (first) "Nodul încă nu a răspuns; întreb din nou" else "Fără răspuns la comanda ${it.bytes[0]}"); finish(null) } }
        var c = false; for (l in chats.values) for (m in l) if (m.state == MeshMsg.SENT && m.due in 1 until now()) { m.state = MeshMsg.SILENT; c = true; note("Mesaj fără confirmare") }; if (c) changed()
    }
    fun closed() { queue.clear(); current = null; loading = false }

    fun frame(b: ByteArray) {
        if (b.isEmpty()) return; val code = b[0].toInt() and 255; val asked = current?.bytes
        when {
            code == 3 -> { MeshCoreProtocol.contact(b)?.let { store(it) }; if (asked?.get(0)?.toInt() == 30) finish(b) else current?.at = now() }
            code == 2 -> current?.at = now()
            code == 0x8b && b.size >= 8 -> { val from = MeshCoreProtocol.hex(b.copyOfRange(2, 8)); telemetry[from] = MeshFrames.telemetry(b.copyOfRange(8, b.size)); note("Telemetrie primită"); if (asked?.get(0)?.toInt() == 39 && asked.size == 4) finish(b) else changed() }
            code < 0x80 -> if (current == null) note("Răspuns neașteptat $code") else finish(b)
            else -> push(code, b)
        }
    }
    private fun push(code: Int, b: ByteArray) {
        when (code) {
            0x80 -> if (b.size >= 33) send(byteArrayOf(30) + b.copyOfRange(1, 33))
            0x8a -> MeshCoreProtocol.contact(b)?.let { if (it.key !in contacts) { if ((self?.manualAdd ?: 0) and 1 != 0) discovered += it.key; note("Nod nou auzit: ${it.name}", true) }; contacts[it.key] = it }
            0x81 -> if (b.size >= 33) send(byteArrayOf(30) + b.copyOfRange(1, 33))
            0x82 -> if (b.size >= 5) { val id = MeshCoreProtocol.hex(b.copyOfRange(1, 5)); chats.values.asSequence().flatten().lastOrNull { it.mine && it.ack == id }?.let { it.state = MeshMsg.DELIVERED; note("mesaj confirmat în ${(now() - it.at) / 1000} s") } }
            0x83 -> again()
            0x8f -> if (b.size >= 33) contacts.remove(MeshCoreProtocol.hex(b.copyOfRange(1, 33)))
            0x90 -> note("Lista de contacte a nodului este plină")
        }
        changed()
    }
    private fun store(c: MeshCoreProtocol.Contact) { if (contacts.size < 2000 || c.key in contacts) { contacts[c.key] = c; discovered -= c.key } }
    private fun incoming(b: ByteArray) {
        val r = MeshFrames.received(b) ?: return; val t = now()
        val at = (r.sentAt * 1000).takeIf { it in t - 7 * 86_400_000L..t + 600_000L } ?: t
        if (r.channel != null) {
            val c = channels[r.channel]; val who = r.text.substringBefore(": ", ""); val text = if (who.isBlank()) r.text else r.text.substringAfter(": ")
            add(if (c != null) chatId(c) else "h:Canal ${r.channel}", MeshMsg(false, who, text, at, r.hops, r.snr))
        } else { val who = if (r.author.isBlank()) "" else contacts.entries.firstOrNull { it.key.startsWith(r.author) }?.value?.name ?: r.author
            add("c:" + r.from, MeshMsg(false, who, r.text, at, r.hops, r.snr)) }
    }
    /** Only what describes the link: never who, where or what was written. */
    private fun traffic(chat: String, m: MeshMsg) = note((if (chat.startsWith("h:")) "mesaj primit pe canal" else "mesaj primit direct") + (m.hops?.let { ", $it salturi" } ?: "") + (m.snr?.let { ", SNR $it dB" } ?: "") + ", ${m.text.toByteArray().size} octeți, întârziere ${((now() - m.at) / 1000).coerceAtLeast(0)} s")
    private fun add(chat: String, m: MeshMsg) {
        if (!m.mine) traffic(chat, m)
        val l = chats.remove(chat) ?: mutableListOf(); l += m; while (l.size > 300) l.removeAt(0); chats[chat] = l
        if (!m.mine && open != chat) { unread[chat] = (unread[chat] ?: 0) + 1; arrived(chat, m) }
    }
    /** Transmits by radio; the screen asks for the owner's consent first. Returns a problem or null. */
    fun say(chat: String, text: String): String? {
        val s = text.trim(); if (s.isEmpty()) return "Scrie un mesaj"; val sec = now() / 1000
        val frame = runCatching { val c = channel(chat); val p = contact(chat); when { c != null -> MeshCoreProtocol.channel(c.index, s, sec); p != null -> MeshCoreProtocol.direct(p.key, s, sec); else -> return "Destinatarul nu mai este în nod" } }
            .getOrElse { return "Mesaj prea lung: cel mult ${if (chat.startsWith("h:")) 110 else 160} de octeți" }
        val m = MeshMsg(true, "", s, now(), state = MeshMsg.WAITING); add(chat, m)
        send(frame) { r -> when (r?.get(0)?.toInt()) {
            0 -> { m.state = MeshMsg.SENT; note("mesaj pe canal predat nodului") }
            6 -> { m.state = MeshMsg.SENT; if (r.size >= 10) { m.ack = MeshCoreProtocol.hex(r.copyOfRange(2, 6)); m.due = now() + MeshCoreProtocol.u32(r, 6).coerceIn(1000, 120_000) + 5000 } }
            else -> { m.state = MeshMsg.FAILED; note(if (r == null) "Nodul nu a răspuns la mesaj" else refusal(r)) }
        } }
        changed(); return null
    }
    fun save(): String = JSONObject().put("v", 1).put("chats", JSONArray().also { l -> chats.forEach { (id, m) -> l.put(JSONObject().put("id", id).put("n", unread[id] ?: 0).put("m", JSONArray().also { k -> m.forEach { x ->
        k.put(JSONArray().put(if (x.mine) 1 else 0).put(x.who).put(x.text).put(x.at).put(x.hops ?: -1).put(x.snr ?: -99.0).put(x.state)) } })) } }).toString()
    fun restore(s: String) { val l = JSONObject(s).getJSONArray("chats")
        for (i in 0 until l.length()) { val o = l.getJSONObject(i); val id = o.getString("id"); val m = o.getJSONArray("m"); val old = (0 until m.length()).map { k -> val x = m.getJSONArray(k)
            MeshMsg(x.getInt(0) == 1, x.getString(1), x.getString(2), x.getLong(3), x.getInt(4).takeIf { it >= 0 }, x.getDouble(5).takeIf { it > -99 }, x.getInt(6).let { st -> if (st == MeshMsg.WAITING) MeshMsg.FAILED else st }) }
            val fresh = chats[id].orEmpty(); chats[id] = (old + fresh).takeLast(300).toMutableList(); o.optInt("n").takeIf { it > 0 }?.let { unread[id] = (unread[id] ?: 0) + it } } }
}
