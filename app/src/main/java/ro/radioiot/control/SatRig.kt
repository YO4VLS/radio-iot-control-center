package ro.radioiot.control

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs

/** Stations whose frequency can follow a satellite. Protocols follow the published CAT references; none was tried on a real station yet. */
enum class RigModel(val title: String, val way: Way, val bauds: List<Int>, val stopBits: Int, val split: Boolean, val note: String) {
    FT991("Yaesu FT-991 / FT-991A", Way.USB, listOf(38400, 4800, 9600, 19200), 2, true, "Cablu USB direct. Recepția este pe VFO-A, emisia pe VFO-B."),
    FT817("Yaesu FT-817 / 818 / 857 / 897", Way.USB, listOf(4800, 9600, 38400), 2, false, "Cablu CAT cu adaptor USB."),
    FT847("Yaesu FT-847", Way.USB, listOf(9600, 4800, 57600), 2, true, "Folosește modul satelit al stației, cu recepție și emisie simultane. Tonul se pune din stație."),
    IC705("Icom IC-705", Way.USB, listOf(19200, 9600, 115200), 1, false, "Cablu USB direct, adresa CI-V A4."),
    IC7100("Icom IC-7100", Way.USB, listOf(19200, 9600, 4800), 1, false, "Cablu USB direct, adresa CI-V 88."),
    RT950("Radtel RT-950 Pro cu Ferrite", Way.BLUETOOTH, listOf(9600), 1, true, "Prin Bluetooth, numai cu firmware Ferrite. Recepția este pe A, emisia pe B, numai FM. La emisie vorbești în microfonul stației."),
    HAMLIB("Altă stație, prin rigctld", Way.NETWORK, listOf(0), 1, true, "IC-9700, IC-9100, IC-910, TS-2000 și celelalte modele Hamlib, legate la un calculator din rețeaua ta.");
    enum class Way { USB, BLUETOOTH, NETWORK }
    /** The uplink may be moved during transmission; elsewhere it is set just before each one. */
    val movesOnAir get() = this == FT847
    /** The voice of the phone can reach the station through a USB sound card, its own or that of the CAT interface. */
    val sound get() = way == Way.USB
}
enum class RigMode { FM, USB, LSB, CW }
data class RigSide(val hz: Long, val mode: RigMode, val tone: Double? = null)

/** Commands of one station. Every call may throw with a sentence for the owner. */
interface SatRig {
    /** Asks the station who it is, before anything is changed. */
    fun identify(): String
    /** Remembers the present state and prepares both directions. */
    fun setup(down: RigSide, up: RigSide?)
    fun receive(hz: Long)
    fun transmit(hz: Long)
    fun key(on: Boolean)
    /** Called about twice a second during transmission. */
    fun alive() {}
    /** Puts back what was found. */
    fun restore()
    companion object {
        fun of(m: RigModel, w: RadioWire, pin: String = ""): SatRig = when (m) { RigModel.FT991 -> Ft991Rig(w); RigModel.FT817 -> YaesuRig(w); RigModel.FT847 -> Ft847Rig(w); RigModel.IC705 -> IcomRig(w, 0xa4); RigModel.IC7100 -> IcomRig(w, 0x88); RigModel.RT950 -> FerriteRig(w, pin); RigModel.HAMLIB -> HamlibRig(w) }
        /** Bytes until [end], or null when the station stays silent. */
        internal fun until(w: RadioWire, end: Int, ms: Int, max: Int = 512, rest: ArrayDeque<Byte>): ByteArray? { val out = java.io.ByteArrayOutputStream(); val stop = System.nanoTime() + ms * 1_000_000L
            while (true) { while (rest.isNotEmpty()) { val b = rest.removeFirst(); if (b.toInt() and 255 == end) return out.toByteArray(); if (out.size() < max) out.write(b.toInt()) }
                if (System.nanoTime() > stop) return null; w.read(100).forEach { rest.addLast(it) } } }
    }
}

/** Text commands ended by a semicolon. A refused command answers "?;", an accepted one is silent. */
class Ft991Rig(private val w: RadioWire) : SatRig {
    private val rest = ArrayDeque<Byte>(); private var before: List<String>? = null
    private fun say(s: String) = w.write(s.toByteArray(Charsets.US_ASCII))
    private fun ask(s: String): String { rest.clear(); w.read(20); say(s); repeat(6) { val r = SatRig.until(w, ';'.code, 700, 64, rest)?.toString(Charsets.US_ASCII) ?: error("Stația nu răspunde la $s"); if (r.startsWith(s.trimEnd(';').take(2))) return r; if (r == "?") error("Stația a refuzat $s") }; error("Răspuns neașteptat la $s") }
    override fun identify(): String { val r = runCatching { ask("ID;") }.getOrElse { ask("ID;") }; return when (r) { "ID0670" -> "Yaesu FT-991A"; "ID0570" -> "Yaesu FT-991"; else -> error("Stația nu este FT-991 sau FT-991A ($r)") } }
    private fun f(vfo: Char, hz: Long): String { require(hz in 30_000..470_000_000L) { "Frecvență în afara stației" }; return String.format(Locale.ROOT, "F%c%09d;", vfo, hz) }
    private fun md(m: RigMode) = "MD0" + when (m) { RigMode.LSB -> 1; RigMode.USB -> 2; RigMode.CW -> 3; RigMode.FM -> 4 } + ";"
    override fun setup(down: RigSide, up: RigSide?) {
        val old = listOf(ask("FA;"), ask("MD0;"), ask("FB;")); if (before == null) before = old; say("AI0;")
        // The mode of VFO-B can be set only by copying it from VFO-A.
        if (up != null) { say("FT2;"); say(f('A', up.hz)); say(md(up.mode)); if (up.mode == RigMode.FM) { val i = up.tone?.let { t -> TONES.indexOfFirst { abs(it - t) < .05 } } ?: -1; say(if (i >= 0) String.format(Locale.ROOT, "CN00%03d;CT02;", i) else "CT00;") }; say("AB;") }
        say(f('A', down.hz)); say(md(down.mode)); if (down.mode == RigMode.FM) say("CT00;"); if (up != null) say("FT3;")
        check(ask("FA;") == f('A', down.hz).dropLast(1)) { "Stația nu a primit frecvența de recepție" }
        if (up != null) { check(ask("FB;") == f('B', up.hz).dropLast(1)) { "Stația nu a primit frecvența de emisie" }; check(ask("FT;").endsWith("1")) { "Stația nu a trecut emisia pe VFO-B" } }
    }
    override fun receive(hz: Long) = say(f('A', hz))
    override fun transmit(hz: Long) = say(f('B', hz))
    override fun key(on: Boolean) { say(if (on) "TX1;" else "TX0;"); val r = ask("TX;"); if (on) check(!r.endsWith("0")) { "Stația nu a trecut pe emisie" } else check(r.endsWith("0")) { "Stația nu confirmă oprirea emisiei" } }
    override fun restore() { val b = before ?: return; before = null; say("FT2;"); b.forEach { say("$it;") } }
    companion object { val TONES = doubleArrayOf(67.0, 69.3, 71.9, 74.4, 77.0, 79.7, 82.5, 85.4, 88.5, 91.5, 94.8, 97.4, 100.0, 103.5, 107.2, 110.9, 114.8, 118.8, 123.0, 127.3, 131.8, 136.5, 141.3, 146.2, 151.4, 156.7, 159.8, 162.2, 165.5, 167.9, 171.3, 173.8, 177.3, 179.9, 183.5, 186.2, 189.9, 192.8, 196.6, 199.5, 203.5, 206.5, 210.7, 218.1, 225.7, 229.1, 233.6, 241.8, 250.3, 254.1) }
}

/** Five byte commands. One VFO serves both directions: it moves to the uplink before each transmission started here. */
class YaesuRig(wire: RadioWire) : SatRig {
    private val s = SerialFrames(wire); private var before: CatStatus? = null; private lateinit var down: RigSide; private var up: RigSide? = null
    private fun send(b: ByteArray) { s.drain(); s.write(b); s.exact(1, 1000) }
    private fun mode(m: RigMode) = YaesuCat.mode(m.name)
    private fun tens(hz: Long) = (hz + 5) / 10 * 10
    private fun tone(t: Double?) { if (t != null) { val d = Math.round(t * 10).toString().padStart(4, '0'); val hi = d.substring(0, 2).toInt(16).toByte(); val lo = d.substring(2).toInt(16).toByte(); send(byteArrayOf(hi, lo, hi, lo, 0x0b)); send(byteArrayOf(0x4a, 0, 0, 0, 0x0a)) } else send(byteArrayOf(0x8a.toByte(), 0, 0, 0, 0x0a)) }
    override fun identify(): String { YaesuCat.status(s); return "Yaesu, comenzi FT-817 / FT-857" }
    override fun setup(down: RigSide, up: RigSide?) { if (before == null) before = YaesuCat.status(s); this.down = down; this.up = up; send(YaesuCat.tune(tens(down.hz))); send(mode(down.mode)); if (down.mode == RigMode.FM) tone(null)
        check(YaesuCat.status(s).hz == tens(down.hz)) { "Stația nu a primit frecvența" } }
    override fun receive(hz: Long) { down = down.copy(hz = hz); send(YaesuCat.tune(tens(hz))) }
    override fun transmit(hz: Long) { up = up?.copy(hz = hz) }
    override fun key(on: Boolean) {
        if (on) { val u = up ?: error("Satelitul nu are frecvență de emisie"); send(YaesuCat.tune(tens(u.hz))); send(mode(u.mode)); if (u.mode == RigMode.FM) tone(u.tone); check(YaesuCat.status(s).hz == tens(u.hz)) { "Stația nu a trecut pe frecvența de emisie" }; send(byteArrayOf(0, 0, 0, 0, 0x08)) }
        else { send(byteArrayOf(0, 0, 0, 0, 0x88.toByte())); send(YaesuCat.tune(tens(down.hz))); send(mode(down.mode)); if (down.mode == RigMode.FM) tone(null) }
    }
    override fun restore() { val b = before ?: return; before = null; send(YaesuCat.tune(b.hz)); send(YaesuCat.mode(b.mode)) }
}

/** Satellite mode of the FT-847: separate receive and transmit VFOs that work at the same time. Commands are not acknowledged. */
class Ft847Rig(wire: RadioWire) : SatRig {
    private val s = SerialFrames(wire); private var on = false
    private fun send(vararg b: Int) { s.write(ByteArray(5) { b[it].toByte() }); Thread.sleep(60) }
    private fun tune(hz: Long, op: Int) { val t = YaesuCat.tune((hz + 5) / 10 * 10); t[4] = op.toByte(); s.write(t); Thread.sleep(60) }
    private fun read(op: Int): CatStatus { s.drain(); s.write(byteArrayOf(0, 0, 0, 0, op.toByte())); return YaesuCat.parse(s.exact(5, 1500)) }
    private fun code(m: RigMode) = when (m) { RigMode.LSB -> 0; RigMode.USB -> 1; RigMode.CW -> 2; RigMode.FM -> 8 }
    override fun identify(): String { send(0, 0, 0, 0, 0); read(0x03); return "Yaesu FT-847" }
    override fun setup(down: RigSide, up: RigSide?) { send(0, 0, 0, 0, 0x4e); on = true; tune(down.hz, 0x11); send(code(down.mode), 0, 0, 0, 0x17); if (up != null) { tune(up.hz, 0x21); send(code(up.mode), 0, 0, 0, 0x27) }; check(abs(read(0x13).hz - down.hz) <= 10) { "Stația nu a primit frecvența de recepție" }; if (up != null) check(abs(read(0x23).hz - up.hz) <= 10) { "Stația nu a primit frecvența de emisie" } }
    override fun receive(hz: Long) = tune(hz, 0x11)
    override fun transmit(hz: Long) = tune(hz, 0x21)
    override fun key(on: Boolean) = if (on) send(0, 0, 0, 0, 0x08) else send(0, 0, 0, 1, 0x88)
    override fun restore() { if (on) { on = false; send(0, 0, 0, 0, 0x8e) }; send(0, 0, 0, 0, 0x80) }
}

/** CI-V frames. One VFO serves both directions, as at [YaesuRig]. */
class IcomRig(private val w: RadioWire, private val address: Int) : SatRig {
    private val rest = ArrayDeque<Byte>(); private var before: Pair<ByteArray, ByteArray>? = null; private lateinit var down: RigSide; private var up: RigSide? = null
    private fun ask(vararg cmd: Int): ByteArray {
        rest.clear(); w.read(20); w.write(byteArrayOf(0xfe.toByte(), 0xfe.toByte(), address.toByte(), 0xe0.toByte()) + ByteArray(cmd.size) { cmd[it].toByte() } + 0xfd.toByte())
        repeat(12) { val raw = SatRig.until(w, 0xfd, 800, 64, rest) ?: error("Stația nu răspunde. Verifică adresa CI-V și viteza."); val f = raw.dropWhile { it == 0xfe.toByte() }
            // The bus repeats the question; dial movements are sent to address 0.
            if (f.size >= 3 && f[0] == 0xe0.toByte() && f[1] == address.toByte()) { val d = f.drop(2).toByteArray(); if (d[0] == 0xfa.toByte()) error("Stația a refuzat comanda ${cmd[0].toString(16)}"); if (d[0] == 0xfb.toByte() || d[0].toInt() and 255 == cmd[0]) return d } }
        error("Răspuns CI-V neașteptat")
    }
    private fun bcd(hz: Long): IntArray { val d = hz.toString().padStart(10, '0'); return IntArray(5) { i -> d.substring(8 - 2 * i, 10 - 2 * i).toInt(16) } }
    private fun side(x: RigSide, tone: Double?) { ask(0x05, *bcd(x.hz)); ask(0x06, when (x.mode) { RigMode.LSB -> 0; RigMode.USB -> 1; RigMode.CW -> 3; RigMode.FM -> 5 }, 1)
        if (x.mode == RigMode.FM) { if (tone != null) { val d = Math.round(tone * 10).toString().padStart(6, '0'); ask(0x1b, 0, d.substring(0, 2).toInt(16), d.substring(2, 4).toInt(16), d.substring(4).toInt(16)) }; ask(0x16, 0x42, if (tone != null) 1 else 0) } }
    override fun identify(): String { ask(0x03); return if (address == 0xa4) "Icom IC-705" else "Icom IC-7100" }
    override fun setup(down: RigSide, up: RigSide?) { if (before == null) before = ask(0x03) to ask(0x04); this.down = down; this.up = up; side(down, null) }
    override fun receive(hz: Long) { down = down.copy(hz = hz); ask(0x05, *bcd(hz)) }
    override fun transmit(hz: Long) { up = up?.copy(hz = hz) }
    override fun key(on: Boolean) { if (on) { val u = up ?: error("Satelitul nu are frecvență de emisie"); side(u, u.tone); ask(0x1c, 0, 1) } else { ask(0x1c, 0, 0); side(down, null) } }
    override fun restore() { val (f, m) = before ?: return; before = null; if (f.size == 6) ask(0x05, *data(f)); if (m.size == 3) ask(0x06, *data(m)) }
    private fun data(b: ByteArray) = b.drop(1).map { it.toInt() and 255 }.toIntArray()
}

/** Text protocol of rigctld. The split function of Hamlib keeps the uplink on the other VFO. */
class HamlibRig(private val w: RadioWire) : SatRig {
    private val rest = ArrayDeque<Byte>(); private var before: List<String>? = null
    private fun line() = SatRig.until(w, 10, 4000, 512, rest)?.toString(Charsets.US_ASCII)?.trim() ?: error("rigctld nu răspunde")
    private fun set(s: String) { rest.clear(); w.write("$s\n".toByteArray()); val r = line(); check(r == "RPRT 0") { "rigctld a refuzat „$s”: $r" } }
    private fun get(s: String, n: Int): List<String> { rest.clear(); w.write("$s\n".toByteArray()); return List(n) { line().also { check(!it.startsWith("RPRT")) { "rigctld a refuzat „$s”: $it" } } } }
    override fun identify(): String { val f = get("f", 1)[0]; check(f.toDoubleOrNull() != null) { "Adresa nu răspunde ca rigctld" }; return "Stație prin rigctld" }
    override fun setup(down: RigSide, up: RigSide?) { if (before == null) before = get("f", 1) + get("m", 2); set("F ${down.hz}"); set("M ${down.mode} 0"); if (up != null) { set("S 1 VFOB"); set("I ${up.hz}"); set("X ${up.mode} 0"); if (up.tone != null) set("C ${Math.round(up.tone * 10)}") } }
    override fun receive(hz: Long) = set("F $hz")
    override fun transmit(hz: Long) = set("I $hz")
    override fun key(on: Boolean) = set(if (on) "T 1" else "T 0")
    override fun restore() { val b = before ?: return; before = null; runCatching { set("S 0 VFOA") }; set("F ${b[0]}"); set("M ${b[1]} ${b[2]}") }
}

/** Link protocol of the Ferrite firmware, version 1: COBS frames with CRC. Own implementation of the published format. */
object FerriteLink {
    fun crc(b: ByteArray): Int { var c = 0xffff; for (v in b) { c = c xor ((v.toInt() and 255) shl 8); repeat(8) { c = if (c and 0x8000 != 0) (c shl 1) xor 0x1021 else c shl 1; c = c and 0xffff } }; return c }
    fun pack(b: ByteArray): ByteArray { val out = java.io.ByteArrayOutputStream(); var block = ArrayList<Byte>(); fun end() { out.write(block.size + 1); block.forEach { out.write(it.toInt()) }; block = ArrayList() }
        for (v in b) if (v.toInt() == 0) end() else { block.add(v); if (block.size == 254) end() }; end(); return out.toByteArray() }
    fun unpack(b: ByteArray): ByteArray? { val out = java.io.ByteArrayOutputStream(); var i = 0; while (i < b.size) { val n = b[i].toInt() and 255; if (n == 0 || i + n > b.size) return null; out.write(b, i + 1, n - 1); i += n; if (n < 255 && i < b.size) out.write(0) }; return out.toByteArray() }
    fun frame(type: Int, seq: Int, payload: ByteArray): ByteArray { val b = byteArrayOf(type.toByte(), seq.toByte()) + payload; val c = crc(b); return pack(b + byteArrayOf(c.toByte(), (c shr 8).toByte())) + 0 }
    /** Type, sequence number and payload, or null for a damaged frame. */
    fun open(raw: ByteArray): Triple<Int, Int, ByteArray>? { val b = unpack(raw) ?: return null; if (b.size < 4) return null; val c = (b[b.size - 2].toInt() and 255) or ((b[b.size - 1].toInt() and 255) shl 8); if (crc(b.copyOf(b.size - 2)) != c) return null; return Triple(b[0].toInt() and 255, b[1].toInt() and 255, b.copyOfRange(2, b.size - 2)) }
}
/** RT-950 Pro: slot A receives and slot B transmits. The station lets go of the key by itself when the link is silent for two seconds. */
class FerriteRig(private val w: RadioWire, private val pin: String) : SatRig {
    private class Slot(val active: Boolean, val channel: Int, val hz: Int, val mode: Int, val rxTone: Int, val txTone: Int, val offset: Int, val split: Int)
    private val rest = ArrayDeque<Byte>(); private var seq = 0; private var before: List<Slot>? = null
    private fun ask(type: Int, p: ByteArray, tries: Int = 3): ByteArray {
        repeat(tries) { val n = ++seq and 255; w.write(FerriteLink.frame(type, n, p)); val stop = System.nanoTime() + 2_500_000_000L
            while (System.nanoTime() < stop) { val f = SatRig.until(w, 0, 500, 512, rest)?.let(FerriteLink::open) ?: continue; if (f.first != type or 0x80 || f.second != n || f.third.isEmpty()) continue
                val r = f.third.copyOfRange(1, f.third.size); when (f.third[0].toInt()) { 0 -> return r; 7 -> { Thread.sleep(200); break }; 4 -> error("Stația refuză comanda"); 5 -> error("Stația cere PIN-ul ei de Bluetooth"); 9 -> error("Stația spune: " + r.toString(Charsets.US_ASCII).filter { it in ' '..'~' }.take(80)); else -> error("Stația nu cunoaște comanda (cod ${f.third[0]})") } } }
        error("Stația nu răspunde la protocolul Ferrite")
    }
    override fun identify(): String {
        w.write(byteArrayOf(0)); val r = try { ask(1, byteArrayOf(1) + ByteArray(8) + "RadioIoT".toByteArray()) } catch (e: IllegalStateException) { error(e.message + ". Verifică firmware-ul Ferrite și ca Bluetooth-ul stației să nu fie pe KISS.") }
        check(r.size >= 5 && r[0].toInt() == 1) { "Altă versiune a protocolului Ferrite" }
        if (r[2].toInt() == 0) { require(pin.matches(Regex("[0-9]{4,6}"))) { "Stația cere PIN-ul ei: scrie-l în câmpul PIN" }; try { ask(4, pin.toByteArray(), 1) } catch (e: IllegalStateException) { error("PIN neacceptat de stație") } }
        val n = r[3].toInt() and 255; check(r.size > 4 + n) { "Răspuns Ferrite incomplet" }; val version = r.copyOfRange(4, 4 + n).toString(Charsets.US_ASCII).filter { it in ' '..'~' }
        return "RT-950 Pro, Ferrite $version" + when (r[4 + n].toInt() and 0x3f) { 0 -> ", numai recepție"; 1 -> ""; else -> ", cu emisia blocată (Dry TX)" }
    }
    private fun read(s: Int) = slot(ask(0x16, byteArrayOf(s.toByte())))
    private fun slot(b: ByteArray): Slot { check(b.size >= 19) { "Răspuns Ferrite incomplet" }; val x = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); return Slot(b[1].toInt() != 0, x.getShort(2).toInt() and 0xffff, x.getInt(4), b[8].toInt(), x.getShort(10).toInt() and 0xffff, x.getShort(12).toInt() and 0xffff, x.getInt(14), b[18].toInt() and 1) }
    private fun freq(s: Int, hz: Long) { val want = ((hz + 5) / 10).toInt(); val r = slot(ask(0x16, ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN).put(s.toByte()).put(1).putInt(want).array())); check(r.hz == want) { "Stația nu a primit frecvența" } }
    /** Everything except the power, which stays as set on the station. */
    private fun put(s: Int, hz: Int, mode: Int, rx: Int, tx: Int, offset: Int, split: Int, active: Boolean) { ask(0x16, ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).put(s.toByte()).put((1 or 2 or 8 or 16 or 32 or 128 or if (active) 64 else 0).toByte()).putInt(hz).put(mode.toByte()).putShort(rx.toShort()).putShort(tx.toShort()).putInt(offset).put(split.toByte()).array()) }
    override fun setup(down: RigSide, up: RigSide?) {
        require(down.mode == RigMode.FM && (up == null || up.mode == RigMode.FM)) { "RT-950 Pro merge numai la sateliții FM" }
        if (before == null) before = listOf(read(0), read(1)); put(0, ((down.hz + 5) / 10).toInt(), 0, 0, 0, 0, 0, true); if (up != null) put(1, ((up.hz + 5) / 10).toInt(), 0, 0, up.tone?.let { Math.round(it * 10).toInt() } ?: 0, 0, 0, false)
    }
    override fun receive(hz: Long) = freq(0, hz)
    override fun transmit(hz: Long) = freq(1, hz)
    override fun key(on: Boolean) { ask(0x30, if (on) byteArrayOf(0x80.toByte(), 1, 1) else byteArrayOf(0x80.toByte(), 0), if (on) 1 else 4) }
    override fun alive() { ask(0x30, byteArrayOf(0x80.toByte(), 2), 1) }
    override fun restore() { val b = before ?: return; before = null; val active = b.indexOfFirst { it.active }
        // A slot that was on a memory channel returns to its VFO frequency; the channel itself was never touched.
        b.forEachIndexed { i, s -> if (s.channel == 0xffff) put(i, s.hz, s.mode, s.rxTone, s.txTone, s.offset, s.split, i == active) } }
}

/** The station did not confirm that it stopped transmitting. */
class KeyStuck(m: String) : IllegalStateException(m)

/** Decides what the station must be told, once or twice a second. No clock and no thread of its own. */
class RigFollower(private val rig: SatRig, private val model: RigModel, val track: SatTrack, val down: RigSide, val up: RigSide?) {
    var rx = 0L; private set
    var tx = 0L; private set
    var keyed = false; private set
    private var since = 0L
    private fun step(m: RigMode) = if (m == RigMode.FM) 200L else 20L
    private fun wantRx(ms: Long) = down.hz + if (track.elevation(ms) > 0) Math.round(track.doppler(ms, down.hz)) else 0L
    private fun wantTx(ms: Long) = up?.let { it.hz + if (track.elevation(ms) > 0) Math.round(track.transmit(ms, it.hz)) else 0L }
    fun begin(ms: Long) { rx = wantRx(ms); tx = wantTx(ms) ?: 0; rig.setup(down.copy(hz = rx), up?.copy(hz = tx)) }
    fun tick(ms: Long) {
        if (keyed) { rig.alive(); if (track.elevation(ms) <= 0) { release(); error("Satelitul a apus; emisia s-a oprit") }; if (ms - since > MAX_MS) { release(); error("Emisia s-a oprit după ${MAX_MS / 60_000} minute") } }
        // Receiving and transmitting share one VFO on some stations, so nothing moves while the key is down.
        if (!keyed || model == RigModel.FT847) { val r = wantRx(ms); if (abs(r - rx) >= step(down.mode)) { rig.receive(r); rx = r } }
        if (up != null && (!keyed || model.movesOnAir)) { val t = wantTx(ms)!!; if (abs(t - tx) >= step(up.mode)) { rig.transmit(t); tx = t } }
    }
    /** Why the key may not be pressed now; null when it may. */
    fun refusal(ms: Long) = if (up == null) "Satelitul nu are frecvență de emisie" else if (track.elevation(ms) <= 0) "Satelitul este sub orizont" else null
    fun press(ms: Long) { if (keyed) return; refusal(ms)?.let { error(it) }; val t = wantTx(ms)!!; if (t != tx) { rig.transmit(t); tx = t }; keyed = true; since = ms
        try { rig.key(true) } catch (e: Exception) { release(); throw e } }
    /** Tried several times: a station left on the air is worse than any error. */
    fun release() { if (!keyed) return; var last: Exception? = null; repeat(4) { try { rig.key(false); keyed = false; return } catch (e: Exception) { last = e } }; keyed = false; throw KeyStuck("NU pot confirma oprirea emisiei! Oprește stația din butonul ei. (${last?.message})") }
    fun end() { try { release() } finally { rig.restore() } }
    companion object { const val MAX_MS = 180_000L }
}
