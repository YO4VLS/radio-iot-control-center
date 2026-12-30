package ro.radioiot.control

import java.util.Locale

/** What the station says about itself. Null means that it did not say it. */
data class RigState(val hz: Long, val mode: String, /** Decibels over S9, from the published table of the model. */ val db: Int? = null, /** Position of the needle in percent, where no table is known. */ val needle: Int? = null,
    val sending: Boolean? = null, val swr: Double? = null, val swrNeedle: Int? = null) {
    val signal: String? get() = db?.let(::units) ?: needle?.let { "$it%" }
    /** Length of the drawn meter, 0–100: S0 to S9+60. */
    val bar: Int? get() = db?.let { ((it + 54) * 100 / 114).coerceIn(0, 100) } ?: needle
    companion object {
        fun units(db: Int) = if (db >= 5) "S9+$db dB" else "S" + Math.round(9 + db / 6.0).coerceIn(0, 9)
        fun mhz(hz: Long) = String.format(Locale.ROOT, "%d.%03d.%03d", hz / 1_000_000, hz / 1000 % 1000, hz % 1000)
    }
}

/** The station answered that it does not accept the setting; the link itself is good. */
class RigRefusal(m: String) : IllegalStateException(m)

/**
 * Lets through only the questions of one protocol and, one at a time through [set], what [setting] recognises as a frequency or a mode.
 * The two [keys], on and off, pass only through [key]; a setting can never key the station.
 */
class AskOnly(private val wire: RadioWire, private val questions: List<ByteArray>, private val keys: Pair<ByteArray, ByteArray>? = null, private val setting: (ByteArray) -> Boolean = { false }) : RadioWire {
    private var once: ByteArray? = null
    fun key(on: Boolean) { val k = keys ?: error("Comandă oprită: urmărirea stării numai citește"); once = if (on) k.first else k.second; try { write(once!!) } finally { once = null } }
    fun set(data: ByteArray) { check(setting(data)) { "Comandă oprită: se pot schimba numai frecvența și modul" }; once = data; try { write(data) } finally { once = null } }
    override fun write(data: ByteArray) { check(once === data || questions.any { it.contentEquals(data) }) { "Comandă oprită: urmărirea stării numai citește" }; wire.write(data) }
    override fun read(timeout: Int) = wire.read(timeout)
}

/** Reads one station and sets its frequency, mode and key, nothing else; everything written passes through [AskOnly]. */
interface RigReader {
    /** The first question; fails when nothing answers. */
    fun identify(): String
    fun read(): RigState
    /** Modes that can be set, named as in [RigState.mode]. */
    val modes: List<String>
    /** The frequency can be set in steps of this many hertz. */
    val grid: Long get() = 1
    /** Neither is confirmed here: the caller reads the station again. */
    fun tune(hz: Long)
    fun mode(name: String)
    /** Only [RigWatch] decides when; the state has to be read afterwards. */
    fun key(on: Boolean)
}

/** Five byte questions of the FT-817, FT-818, FT-857 and FT-897. */
class YaesuReader(wire: RadioWire) : RigReader {
    private val w = AskOnly(wire, listOf(STATE, RX, TX), q(0x08) to q(0x88)) { it.size == 5 && (it[4].toInt() == 1 || it[4].toInt() == 7) }; private val s = SerialFrames(w)
    override val modes = SET.keys.toList(); override val grid = 10L
    /** The station answers each setting with one byte. */
    private fun order(b: ByteArray) { s.drain(); w.set(b); s.exact(1, 1000) }
    override fun tune(hz: Long) = order(YaesuCat.tune(hz))
    override fun mode(name: String) = order(byteArrayOf((SET[name] ?: throw RigRefusal("Mod necunoscut stației: $name")).toByte(), 0, 0, 0, 7))
    private fun ask(q: ByteArray, n: Int): ByteArray { s.drain(); s.write(q); return s.exact(n, 1000) }
    override fun identify(): String { state(); return "Yaesu FT-817 / 818 / 857 / 897" }
    /** Not every answer comes when the key is already as asked, so the byte is not required. */
    override fun key(on: Boolean) { s.drain(); w.key(on); runCatching { s.exact(1, 300) } }
    private fun state(): Pair<Long, String> { val b = ask(STATE, 5); var n = 0L
        for (i in 0..3) { val v = b[i].toInt() and 255; check(v shr 4 <= 9 && v and 15 <= 9) { "Răspuns de neînțeles. Verifică viteza CAT din meniul stației." }; n = n * 100 + (v shr 4) * 10 + (v and 15) }
        check(n > 0) { "Răspuns de neînțeles. Verifică viteza CAT din meniul stației." }
        // The highest bit marks the narrow filter.
        val m = b[4].toInt() and 255; return n * 10 to (MODES[m and 0x7f]?.let { if (m and 0x80 != 0) "$it-N" else it } ?: "?") }
    override fun read(): RigState { val (hz, mode) = state(); val on = ask(TX, 1)[0].toInt() and 0x80 == 0
        val v = if (on) null else ask(RX, 1)[0].toInt() and 15
        return RigState(hz, mode, db = v?.let { if (it <= 9) it * 6 - 54 else (it - 9) * 10 }, sending = on) }
    companion object {
        private fun q(op: Int) = byteArrayOf(0, 0, 0, 0, op.toByte())
        val STATE = q(0x03); val RX = q(0xe7); val TX = q(0xf7)
        private val SET = linkedMapOf("LSB" to 0, "USB" to 1, "CW" to 2, "CW-R" to 3, "AM" to 4, "FM" to 8, "FM-N" to 0x88, "DIG" to 0x0a, "PKT" to 0x0c)
        private val MODES = mapOf(0 to "LSB", 1 to "USB", 2 to "CW", 3 to "CW-R", 4 to "AM", 6 to "WFM", 8 to "FM", 0x0a to "DIG", 0x0c to "PKT")
    }
}

/** Text questions of the newer Yaesu stations. */
class YaesuTextReader(wire: RadioWire) : RigReader {
    private val w = AskOnly(wire, listOf("ID;", "FA;", "MD0;", "TX;", "SM0;", "RM6;").map { it.toByteArray() }, "TX1;".toByteArray() to "TX0;".toByteArray()) { String(it, Charsets.US_ASCII).matches(SETTING) }; private val rest = ArrayDeque<Byte>(); private var id = ""; private val mute = HashSet<String>()
    /** Null when the station does not know the question. */
    private fun ask(q: String): String? { rest.clear(); w.read(20); w.write(q.toByteArray()); val key = q.dropLast(1)
        repeat(8) { val r = SatRig.until(w, ';'.code, 700, 64, rest)?.toString(Charsets.US_ASCII) ?: error("Stația nu răspunde. Verifică viteza CAT din meniul stației."); if (r.startsWith(key)) return r.drop(key.length); if (r == "?") return null }
        error("Răspuns de neînțeles. Verifică viteza CAT din meniul stației.") }
    override val modes = MODES.values.toList()
    /** An accepted setting is silent, a refused one answers at once. */
    private fun order(q: String) { rest.clear(); w.read(20); w.set(q.toByteArray()); if (SatRig.until(w, ';'.code, 150, 64, rest)?.toString(Charsets.US_ASCII) == "?") throw RigRefusal("Stația a refuzat $q") }
    override fun tune(hz: Long) { require(hz in 30_000..470_000_000L) { "Frecvență în afara stației" }; order(String.format(Locale.ROOT, "FA%09d;", hz)) }
    override fun mode(name: String) = order("MD0${MODES.entries.firstOrNull { it.value == name }?.key ?: throw RigRefusal("Mod necunoscut stației: $name")};")
    override fun key(on: Boolean) { rest.clear(); w.read(20); w.key(on); if (SatRig.until(w, ';'.code, 60, 64, rest)?.toString(Charsets.US_ASCII) == "?") throw RigRefusal("Stația a refuzat comanda") }
    private fun meter(q: String): Int? { if (q in mute) return null; val r = ask(q); if (r == null) mute += q; return r?.take(3)?.toIntOrNull() }
    override fun identify(): String { id = ask("ID;") ?: error("Stația a refuzat ID;"); return NAMES[id] ?: "Yaesu $id" }
    override fun read(): RigState {
        val hz = ask("FA;")?.toLongOrNull() ?: error("Stația nu spune frecvența"); val mode = MODES[ask("MD0;")?.firstOrNull()] ?: "?"
        val on = ask("TX;")?.let { it != "0" }; val s = if (on == true) null else meter("SM0;"); val swr = if (on == true) meter("RM6;") else null
        val table = id == "0570" || id == "0670"
        return RigState(hz, mode, db = if (table) s?.let { scale(it, FT991) } else null, needle = if (table) null else s?.let(::percent), sending = on, swrNeedle = swr?.let(::percent)) }
    companion object {
        private val SETTING = Regex("FA[0-9]{9};|MD0[1-9A-F];")
        private val NAMES = mapOf("0570" to "Yaesu FT-991", "0670" to "Yaesu FT-991A", "0681" to "Yaesu FTDX101D", "0682" to "Yaesu FTDX101MP", "0761" to "Yaesu FTDX10", "0800" to "Yaesu FT-710")
        private val MODES = mapOf('1' to "LSB", '2' to "USB", '3' to "CW", '4' to "FM", '5' to "AM", '6' to "RTTY-L", '7' to "CW-R", '8' to "DATA-L", '9' to "RTTY-U", 'A' to "DATA-FM", 'B' to "FM-N", 'C' to "DATA-U", 'D' to "AM-N", 'E' to "C4FM", 'F' to "DATA-FM-N")
        private val FT991 = listOf(0 to -54, 26 to -42, 51 to -30, 81 to -18, 105 to -9, 130 to 0, 157 to 12, 186 to 25, 203 to 35, 237 to 50, 255 to 60)
        internal fun percent(raw: Int) = (raw * 100 / 255).coerceIn(0, 100)
        /** Straight lines between the points of a table. */
        internal fun scale(raw: Int, t: List<Pair<Int, Int>>): Int { if (raw <= t[0].first) return t[0].second; val i = t.indexOfFirst { raw <= it.first }; if (i < 0) return t.last().second; val (a, x) = t[i - 1]; val (b, y) = t[i]; return Math.round(x + (y - x) * (raw - a) / (b - a).toDouble()).toInt() }
    }
}

/** CI-V questions of the Xiegu stations. [addresses] are tried in order; [table] turns the needle into decibels. */
class XieguReader(wire: RadioWire, private val title: String, private val addresses: List<Int>, private val table: List<Pair<Int, Int>>?) : RigReader {
    private val w = AskOnly(wire, addresses.flatMap { a -> ASKS.map { frame(a, it) } }, null, ::setting); private val keys = addresses.associateWith { a -> AskOnly(wire, emptyList(), frame(a, KEY + 1) to frame(a, KEY + 0)) }; private val rest = ArrayDeque<Byte>(); private var address = addresses[0]; private val mute = HashSet<List<Int>>()
    /** The data after the question, or null when the station refuses it. */
    private fun ask(q: List<Int>): ByteArray? { rest.clear(); w.read(20); w.write(frame(address, q))
        repeat(12) { val raw = SatRig.until(w, 0xfd, 700, 64, rest) ?: error("Stația nu răspunde. Verifică viteza, portul și adresa CI-V."); val f = raw.dropWhile { it == 0xfe.toByte() }.map { it.toInt() and 255 }
            // The cable may repeat the question, and dial movements are sent to address 0.
            if (f.size >= 3 && f[0] == 0xe0 && f[1] == address) { val d = f.drop(2); if (d[0] == 0xfa) return null; if (d.size > q.size && d.take(q.size) == q) return ByteArray(d.size - q.size) { d[q.size + it].toByte() } } }
        error("Răspuns CI-V neașteptat") }
    private fun order(q: List<Int>) { rest.clear(); w.read(20); w.set(frame(address, q)); accepted() }
    override fun key(on: Boolean) { rest.clear(); w.read(20); keys.getValue(address).key(on); accepted() }
    private fun accepted() {
        repeat(12) { val raw = SatRig.until(w, 0xfd, 700, 64, rest) ?: error("Stația nu a confirmat comanda"); val f = raw.dropWhile { it == 0xfe.toByte() }.map { it.toInt() and 255 }
            if (f.size == 3 && f[0] == 0xe0 && f[1] == address) { if (f[2] == 0xfb) return; if (f[2] == 0xfa) throw RigRefusal("Stația a refuzat comanda") } }
        error("Răspuns CI-V neașteptat") }
    override val modes = listOf("LSB", "USB", "AM", "CW", "CW-R", "FM", "LSB-D", "USB-D")
    /** The pair 25/26 is used by a station that answers it, the older 05/06 by the others. */
    override fun tune(hz: Long) { require(hz in 30_000..470_000_000L) { "Frecvență în afara stației" }; val d = hz.toString().padStart(10, '0'); val b = List(5) { i -> d.substring(8 - 2 * i, 10 - 2 * i).toInt(16) }; order((if (maybe(FREQ2) != null) FREQ2 else listOf(0x05)) + b) }
    override fun mode(name: String) { val m = when (name.removeSuffix("-D")) { "LSB" -> 0; "USB" -> 1; "AM" -> 2; "CW" -> 3; "FM" -> 5; "CW-R" -> 7; else -> throw RigRefusal("Mod necunoscut stației: $name") }; val data = name.endsWith("-D")
        // The filter stays as chosen on the station.
        val now = maybe(MODE2); if (now != null && now.size >= 3) order(MODE2 + listOf(m, if (data) 1 else 0, now[2].toInt() and 255)) else { if (data) throw RigRefusal("Stația nu are comandă pentru modurile de date"); order(listOf(0x06, m)) } }
    /** Asked again only while the station has not refused it. */
    private fun maybe(q: List<Int>): ByteArray? { if (q in mute) return null; val r = ask(q); if (r == null) mute += q; return r }
    private fun meter(q: List<Int>) = maybe(q)?.let { b -> if (b.size < 2) null else bcd(b[0]) * 100 + bcd(b[1]) }
    private fun bcd(b: Byte): Int { val v = b.toInt() and 255; check(v shr 4 <= 9 && v and 15 <= 9) { "Răspuns CI-V neașteptat" }; return (v shr 4) * 10 + (v and 15) }
    private fun hz(): Long { val b = maybe(FREQ) ?: maybe(FREQ2) ?: error("Stația nu spune frecvența"); check(b.size >= 5) { "Răspuns CI-V neașteptat" }; var n = 0L; for (i in 4 downTo 0) n = n * 100 + bcd(b[i]); return n }
    override fun identify(): String { var last: Exception? = null; for (a in addresses) { address = a; try { hz(); return title } catch (e: IllegalStateException) { last = e } }; throw last!! }
    override fun read(): RigState {
        val hz = hz(); val m = maybe(MODE2)?.takeIf { it.size >= 2 }?.let { name(it[0]) + if (it[1].toInt() == 1) "-D" else "" } ?: maybe(MODE)?.firstOrNull()?.let(::name) ?: "?"
        val on = maybe(KEY)?.firstOrNull()?.let { it.toInt() != 0 }; val s = if (on == true) null else meter(SIGNAL); val swr = if (on == true) meter(SWR) else null
        return RigState(hz, m, db = table?.let { t -> s?.let { YaesuTextReader.scale(it, t) } }, needle = if (table == null) s?.let(YaesuTextReader::percent) else null, sending = on, swrNeedle = swr?.let(YaesuTextReader::percent)) }
    private fun name(b: Byte) = when (b.toInt()) { 0 -> "LSB"; 1 -> "USB"; 2 -> "AM"; 3 -> "CW"; 4 -> "RTTY"; 5 -> "FM"; 6 -> "WFM"; 7 -> "CW-R"; 8 -> "RTTY-R"; else -> "?" }
    companion object {
        private val FREQ = listOf(0x03); private val FREQ2 = listOf(0x25, 0); private val MODE = listOf(0x04); private val MODE2 = listOf(0x26, 0); private val SIGNAL = listOf(0x15, 0x02); private val SWR = listOf(0x15, 0x12); private val KEY = listOf(0x1c, 0)
        private val ASKS = listOf(FREQ, FREQ2, MODE, MODE2, SIGNAL, SWR, KEY)
        /** FE FE, address, sender, command…, FD. */
        internal fun setting(b: ByteArray): Boolean { val d = b.map { it.toInt() and 255 }; if (d.size < 6 || d[0] != 0xfe || d[1] != 0xfe || d[3] != 0xe0 || d.last() != 0xfd || d.indexOf(0xfd) != d.size - 1) return false; val q = d.subList(4, d.size - 1)
            return q[0] == 0x05 && q.size == 6 || q[0] == 0x06 && q.size == 2 || q.take(2) == FREQ2 && q.size == 7 || q.take(2) == MODE2 && q.size == 5 }
        internal fun frame(a: Int, q: List<Int>) = (listOf(0xfe, 0xfe, a, 0xe0) + q + 0xfd).map { it.toByte() }.toByteArray()
        val X6100 = listOf(0 to -54, 120 to 0, 241 to 60)
    }
}

/** Any station behind a rigctld, which answers in lines. */
class HamlibReader(wire: RadioWire) : RigReader {
    private val w = AskOnly(wire, listOf("f", "m", "t", "l STRENGTH", "l SWR").map { "$it\n".toByteArray() }, "T 1\n".toByteArray() to "T 0\n".toByteArray()) { String(it, Charsets.US_ASCII).matches(SETTING) }; private val rest = ArrayDeque<Byte>(); private val mute = HashSet<String>()
    private fun line() = SatRig.until(w, 10, 4000, 512, rest)?.toString(Charsets.US_ASCII)?.trim() ?: error("rigctld nu răspunde")
    private fun must(q: String): String { rest.clear(); w.write("$q\n".toByteArray()); return line().also { check(!it.startsWith("RPRT")) { "rigctld a refuzat „$q”: $it" } } }
    /** Not every station has every value: −4 and −11 mean that it never will, other errors may pass. */
    private fun maybe(q: String): String? { if (q in mute) return null; rest.clear(); w.write("$q\n".toByteArray()); val r = line(); if (!r.startsWith("RPRT")) return r; if (r == "RPRT -4" || r == "RPRT -11") mute += q; return null }
    override val modes = listOf("LSB", "USB", "CW", "CWR", "AM", "FM", "WFM", "RTTY", "RTTYR", "PKTLSB", "PKTUSB", "PKTFM")
    private fun order(q: String) { rest.clear(); w.set("$q\n".toByteArray()); val r = line(); if (r != "RPRT 0") throw RigRefusal("rigctld a refuzat „$q”: $r") }
    override fun tune(hz: Long) { require(hz in 1..99_999_999_999L) { "Frecvență în afara stației" }; order("F $hz") }
    /** 0 asks for the usual width of the mode. */
    override fun mode(name: String) { if (name !in modes) throw RigRefusal("Mod necunoscut stației: $name"); order("M $name 0") }
    override fun key(on: Boolean) { rest.clear(); w.key(on); val r = line(); if (r != "RPRT 0") throw RigRefusal("rigctld a refuzat PTT: $r") }
    private companion object { val SETTING = Regex("F [0-9]{1,11}\n|M [A-Z]+ 0\n") }
    private fun hz(s: String) = s.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }?.let { Math.round(it) } ?: error("Adresa nu răspunde ca rigctld")
    override fun identify(): String { hz(must("f")); return "Stație prin rigctld" }
    override fun read(): RigState { val hz = hz(must("f")); val mode = must("m"); line()
        val on = maybe("t")?.toIntOrNull()?.let { it != 0 }; val db = if (on == true) null else maybe("l STRENGTH")?.toDoubleOrNull()?.takeIf { it.isFinite() }; val swr = if (on == true) maybe("l SWR")?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 1 } else null
        return RigState(hz, mode, db = db?.let { Math.round(it).toInt() }, sending = on, swr = swr) }
}
