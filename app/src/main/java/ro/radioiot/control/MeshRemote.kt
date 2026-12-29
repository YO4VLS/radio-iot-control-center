package ro.radioiot.control

import java.util.Locale

/** Commands and answers of the MeshCore companion protocol beyond messages: rooms, repeaters, routes, regions, node preferences.
 * Formats checked against examples/companion_radio, simple_repeater and simple_room_server of the public firmware. */
object MeshMore {
    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 255
    private fun u16(b: ByteArray, i: Int) = u(b, i) or (u(b, i + 1) shl 8)
    private fun s16(b: ByteArray, i: Int) = u16(b, i).toShort().toInt()
    private fun le(v: Int) = ByteArray(4) { (v ushr (8 * it)).toByte() }
    private fun hex(b: ByteArray) = MeshCoreProtocol.hex(b)

    /** Length of time in words. */
    fun span(seconds: Long) = when { seconds < 60 -> "$seconds s"; seconds < 3600 -> "${seconds / 60} min"; seconds < 172_800 -> "${seconds / 3600} h ${seconds % 3600 / 60} min"; else -> "${seconds / 86_400} zile ${seconds % 86_400 / 3600} h" }

    // ---- the way of a packet: the two upper bits of the length tell how many bytes stand for one node ----
    fun hashSize(len: Int) = (len shr 6) + 1
    fun hashes(len: Int) = len and 63
    fun path(len: Int, b: ByteArray): List<String> { if (len == 255) return emptyList(); val n = hashSize(len); return (0 until minOf(hashes(len), b.size / n)).map { hex(b.copyOfRange(it * n, it * n + n)) } }
    /** Path typed by the owner: two, four or six characters for each repeater, separated by commas or spaces; empty means heard directly. */
    fun typed(s: String): Pair<Int, ByteArray> { val l = s.lowercase(Locale.ROOT).split(Regex("[^0-9a-f]+")).filter { it.isNotEmpty() }; if (l.isEmpty()) return 0 to ByteArray(0); val n = l[0].length
        require(n in setOf(2, 4, 6) && l.all { it.length == n } && l.size <= 63 && l.size * n / 2 <= 64) { "Scrie câte 2, 4 sau 6 caractere (0–9, a–f) pentru fiecare repetor, toate la fel" }; return (l.size or ((n / 2 - 1) shl 6)) to MeshFrames.bytes(l.joinToString("")) }

    // ---- requests to other nodes ----
    fun login(key: String, password: String): ByteArray { val p = password.toByteArray(); require(p.size <= 15) { "Parola are cel mult 15 caractere" }; return byteArrayOf(26) + MeshFrames.key(key) + p }
    fun logout(key: String) = byteArrayOf(29) + MeshFrames.key(key)
    fun status(key: String) = byteArrayOf(27) + MeshFrames.key(key)
    fun request(key: String, data: ByteArray) = byteArrayOf(50) + MeshFrames.key(key) + data
    fun neighbours(from: Int, random: Int) = byteArrayOf(6, 0, 20, from.toByte(), (from shr 8).toByte(), 0, 6) + le(random)
    val people = byteArrayOf(5, 0, 0)
    val owner = byteArrayOf(7)
    fun command(key: String, text: String, sec: Long): ByteArray { val b = text.toByteArray(); require(b.size in 1..150 && text.none { it < ' ' }) { "Comanda are între 1 și 150 de caractere" }; return byteArrayOf(2, 1, 0) + le(sec.toInt()) + MeshFrames.bytes(key.take(12)) + b }
    fun discover(key: String) = byteArrayOf(52, 0) + MeshFrames.key(key)
    /** Out along the known path, to the node, and back the same way. */
    fun trace(tag: Int, len: Int, path: ByteArray, key: String): ByteArray { val one = hashSize(len); val n = if (one >= 2) 2 else 1; val out = (0 until hashes(len)).map { path.copyOfRange(it * one, it * one + n).toList() }; val way = out + listOf(MeshFrames.bytes(key.take(2 * n)).toList()) + out.reversed(); return byteArrayOf(36) + le(tag) + le(0) + byteArrayOf((n - 1).toByte()) + way.flatten().toByteArray() }
    /** Asks who is in direct range; the types are bits: 2 repeater, 3 room, 4 sensor. */
    fun around(tag: Int, types: Int) = byteArrayOf(55, 0x80.toByte(), types.toByte()) + le(tag)

    // ---- answers ----
    class Status(val batteryMv: Int, val queue: Int, val noise: Int, val rssi: Int, val snr: Double, val received: Long, val sent: Long, val airSeconds: Long, val upSeconds: Long, val rest: Map<String, String>)
    fun status(b: ByteArray, room: Boolean): Status? { if (b.size < 48) return null; fun l(i: Int): Long { return MeshCoreProtocol.u32(b, i) }; val m = linkedMapOf("Emise în toată rețeaua" to "${l(24)}", "Emise pe drum cunoscut" to "${l(28)}", "Primite din toată rețeaua" to "${l(32)}", "Primite pe drum cunoscut" to "${l(36)}", "Erori" to "${u16(b, 40)}", "Pachete duble" to "${u16(b, 44) + u16(b, 46)}")
        if (room && b.size >= 52) { m["Mesaje în cameră"] = "${u16(b, 48)}"; m["Mesaje împinse"] = "${u16(b, 50)}" } else if (!room) { if (b.size >= 52) m["Timp de recepție"] = span(l(48)); if (b.size >= 56) m["Pachete stricate"] = "${l(52)}" }
        return Status(u16(b, 0), u16(b, 2), s16(b, 4), s16(b, 6), s16(b, 42) / 4.0, l(8), l(12), l(16), l(20), m) }
    class Near(val key: String, val ago: Long, val snr: Double)
    /** Total number known by the repeater and the part that fits in one answer. */
    fun neighbours(b: ByteArray): Pair<Int, List<Near>>? { if (b.size < 4) return null; val n = u16(b, 2); return u16(b, 0) to (0 until minOf(n, (b.size - 4) / 11)).map { val o = 4 + it * 11; Near(hex(b.copyOfRange(o, o + 6)), MeshCoreProtocol.u32(b, o + 6), b[o + 10] / 4.0) } }
    fun people(b: ByteArray) = (0 until b.size / 7).map { hex(b.copyOfRange(it * 7, it * 7 + 6)) to u(b, it * 7 + 6) }
    class Trace(val tag: Int, val hops: List<Pair<String, Double>>, val last: Double)
    fun trace(b: ByteArray): Trace? { if (b.size < 13 || u(b, 0) != 0x89) return null; val len = u(b, 2); val n = 1 shl (u(b, 3) and 3); val c = len / n; if (b.size < 12 + len + c + 1) return null
        return Trace(MeshCoreProtocol.i32(b, 4), (0 until c).map { hex(b.copyOfRange(12 + it * n, 12 + it * n + n)) to b[12 + len + it] / 4.0 }, b[12 + len + c] / 4.0) }
    class Ways(val key: String, val out: List<String>, val back: List<String>)
    fun ways(b: ByteArray): Ways? { if (b.size < 10 || u(b, 0) != 0x8d) return null; val a = u(b, 8); val an = hashes(a) * hashSize(a); if (b.size < 10 + an) return null; val c = u(b, 9 + an); val cn = hashes(c) * hashSize(c); if (b.size < 10 + an + cn) return null
        return Ways(hex(b.copyOfRange(2, 8)), path(a, b.copyOfRange(9, 9 + an)), path(c, b.copyOfRange(10 + an, 10 + an + cn))) }
    class Found(val key: String, val type: Int, val here: Double, val there: Double, val rssi: Int)
    fun found(b: ByteArray, tag: Int): Found? = if (b.size < 18 || u(b, 0) != 0x8e || u(b, 4) shr 4 != 9 || MeshCoreProtocol.i32(b, 6) != tag) null else Found(hex(b.copyOfRange(10, minOf(b.size, 42))), u(b, 4) and 15, b[1] / 4.0, b[5] / 4.0, b[2].toInt())

    // ---- contacts: the frame received from the node is sent back with one thing changed ----
    fun update(raw: ByteArray, favorite: Boolean? = null, path: Pair<Int, ByteArray>? = null, name: String? = null): ByteArray { require(raw.size >= 144); val o = raw.copyOf(144); o[0] = 9; favorite?.let { o[34] = (u(o, 34) and 1.inv() or if (it) 1 else 0).toByte() }
        path?.let { (n, p) -> o[35] = n.toByte(); p.copyOf(64).copyInto(o, 36) }; name?.let { val b = it.trim().toByteArray(); require(b.size in 1..31) { "Numele are între 1 și 31 de octeți" }; b.copyOf(32).copyInto(o, 100) }; return o }
    fun share(key: String) = byteArrayOf(16) + MeshFrames.key(key)
    fun export(key: String?) = byteArrayOf(17) + (key?.let(MeshFrames::key) ?: ByteArray(0))
    /** Signed announcement written as text, the older way of giving a contact. */
    fun import(text: String): ByteArray { val h = text.trim().lowercase(Locale.ROOT).removePrefix("meshcore://"); require(h.length in 200..500 && h.length % 2 == 0 && h.all { it in "0123456789abcdef" }) { "Textul nu este un contact MeshCore" }; return byteArrayOf(18) + MeshFrames.bytes(h) }

    // ---- preferences of the own node ----
    val autoAdd = listOf(2 to "Persoane", 4 to "Repetoare", 8 to "Camere", 16 to "Senzori", 1 to "Când lista e plină, înlocuiește cel mai vechi contact care nu este favorit")
    fun autoAdd(bits: Int, hops: Int) = byteArrayOf(58, bits.toByte(), hops.coerceIn(0, 64).toByte())
    /** Command 38 writes everything at once: whoever adds contacts by hand, who may read the sensors, position, repeated confirmations. */
    fun others(manual: Boolean, base: Int, place: Int, sensors: Int, position: Int, confirmations: Int): ByteArray { require(listOf(base, place, sensors).all { it in 0..2 }); return byteArrayOf(38, if (manual) 1 else 0, (base or (place shl 2) or (sensors shl 4)).toByte(), position.toByte(), confirmations.toByte()) }
    fun pin(pin: Int): ByteArray { require(pin == 0 || pin in 100000..999999) { "PIN-ul are 6 cifre și nu începe cu 0; 0 înseamnă ales de nod" }; return byteArrayOf(37) + le(pin) }
    fun hashMode(bytes: Int): ByteArray { require(bytes in 1..3); return byteArrayOf(61, 0, (bytes - 1).toByte()) }
    fun variable(name: String, value: String) = byteArrayOf(41) + "$name:${value.trim()}".toByteArray()
    fun variables(b: ByteArray) = if (b.isEmpty() || u(b, 0) != 21) emptyMap() else MeshCoreProtocol.str(b, 1).split(',').filter { ':' in it }.associate { it.substringBefore(':') to it.substringAfter(':') }
    /** A public region is named like a topic and its key comes from the name. */
    fun region(name: String): String { val n = name.trim().removePrefix("#").lowercase(Locale.ROOT); require(n.matches(Regex("[a-z0-9-]{1,28}"))) { "Numele regiunii are litere fără diacritice, cifre sau liniuță" }; return "#$n" }
    fun defaultRegion(name: String?): ByteArray { if (name == null) return byteArrayOf(63); val n = region(name); return byteArrayOf(63) + n.toByteArray().copyOf(31) + MeshFrames.hashtag(n) }
    fun nextRegion(name: String?): ByteArray = byteArrayOf(54, 0) + (name?.let { MeshFrames.hashtag(region(it)) } ?: ByteArray(0))
    val restart = byteArrayOf(19) + "reboot".toByteArray()
    fun console(text: String): ByteArray { val b = text.toByteArray(); require(b.size in 2..150) { "Scrie o comandă" }; return byteArrayOf(66) + b }
    /** The same reply as numbers: seconds, packets and dBm. */
    fun counters(b: ByteArray): Map<String, Long> { if (b.size < 2 || u(b, 0) != 24) return emptyMap(); fun l(i: Int): Long { return MeshCoreProtocol.u32(b, i) }; return when (u(b, 1)) {
        0 -> if (b.size < 11) emptyMap() else mapOf("up" to l(4)); 1 -> if (b.size < 14) emptyMap() else mapOf("noise" to s16(b, 2).toLong(), "air" to l(6))
        2 -> if (b.size < 26) emptyMap() else mapOf("rx" to l(2), "tx" to l(6)) + if (b.size >= 30) mapOf("bad" to l(26)) else emptyMap(); else -> emptyMap() } }
    fun stats(b: ByteArray): Map<String, String> { if (b.size < 2 || u(b, 0) != 24) return emptyMap(); fun l(i: Int): Long { return MeshCoreProtocol.u32(b, i) }; return when (u(b, 1)) {
        0 -> if (b.size < 11) emptyMap() else linkedMapOf("Pornit de" to span(l(4)), "Pachete la rând" to "${u(b, 10)}", "Erori" to "${u16(b, 8)}")
        1 -> if (b.size < 14) emptyMap() else linkedMapOf("Zgomot radio" to "${s16(b, 2)} dBm", "Ultimul semnal" to "${b[4]} dBm, SNR ${AprsFacts.number(b[5] / 4.0)} dB", "Timp de emisie" to span(l(6)), "Timp de recepție" to span(l(10)))
        2 -> if (b.size < 26) emptyMap() else linkedMapOf("Pachete primite" to "${l(2)}", "Pachete emise" to "${l(6)}").also { if (b.size >= 30) it["Pachete stricate"] = "${l(26)}" }; else -> emptyMap() } }

    /** Settings of a repeater or room, read and written as text commands. */
    class Setting(val name: String, val label: String, val help: String = "", val choices: List<String> = emptyList(), val risky: Boolean = false)
    val settings = listOf(Setting("name", "Numele"), Setting("owner.info", "Despre proprietar", "Îl vede oricine întreabă"), Setting("repeat", "Repetă pachetele", choices = listOf("on", "off")), Setting("radio", "Radio: frecvență,lățime,SF,CR", "De exemplu 869.618,62.5,8,8. Se aplică după repornire. O valoare greșită te lasă fără legătură cu el.", risky = true), Setting("tx", "Putere (dBm)"), Setting("lat", "Latitudine"), Setting("lon", "Longitudine"),
        Setting("advert.interval", "Anunț local la (minute)", "0 înseamnă oprit"), Setting("flood.advert.interval", "Anunț în toată rețeaua la (ore)", "0 înseamnă oprit"), Setting("flood.max", "Salturi cel mult"), Setting("dutycycle", "Timp de emisie cel mult (%)", "10 pentru subbanda 869,4–869,65 MHz"), Setting("txdelay", "Întârziere la repetare"), Setting("direct.txdelay", "Întârziere pe drum cunoscut"), Setting("path.hash.mode", "Octeți pe repetor în drum (0–2)", "0 = un octet, 1 = doi, 2 = trei"), Setting("loop.detect", "Oprește buclele", choices = listOf("off", "minimal", "moderate", "strict")), Setting("allow.read.only", "Vizitatorii pot citi", "Numai la camere", listOf("on", "off")), Setting("guest.password", "Parola vizitatorilor", risky = true))
}

/** What was learnt about one room, repeater or sensor since the connection. The password is never kept. */
class MeshFar { var open = false; var admin = false; var rights = 0; var note = ""; var status: MeshMore.Status? = null; var statusAt = 0L; var near: List<MeshMore.Near> = emptyList(); var nearTotal = 0; var people: List<Pair<String, Int>> = emptyList(); var owner = ""; var trace: MeshMore.Trace? = null; var ways: MeshMore.Ways? = null; val console = ArrayDeque<String>(); val values = HashMap<String, String>()
    fun line(s: String) { console.addLast(s); while (console.size > 200) console.removeFirst() } }
