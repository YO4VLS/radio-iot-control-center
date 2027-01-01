package ro.radioiot.control

import kotlin.math.*

/** The ten-line code of CCIR 476: every character has exactly four ones in seven bits, so a wrong bit is noticed. */
object Ccir476 {
    const val ALPHA = 0x0f; const val RQ = 0x66; const val LETTERS = 0x5a; const val FIGURES = 0x36; const val BETA = 0x33; const val BLANK = 0x6a
    private const val KEYS = "47 72 1d 53 56 1b 35 69 4d 17 1e 65 39 59 71 2d 2e 55 4b 74 4e 3c 27 3a 2b 63 5c 78 6c"
    private const val LTRS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ \r\n"; private const val FIGS = "-?:$3!&#8'().,9014\u00075" + "7;2/6\" \r\n"
    val codes = KEYS.split(' ').map { it.toInt(16) }; private val letters = codes.zip(LTRS.toList()).toMap(); private val figures = codes.zip(FIGS.toList()).toMap()
    /** Every word of the code, also the service ones. */
    val all = (0..127).filter { Integer.bitCount(it) == 4 }
    fun read(code: Int, figs: Boolean): Char? = (if (figs) figures else letters)[code]
    /** Codes that send a text, with the shifts; used by the tests. */
    fun write(s: String): List<Int> { val out = ArrayList<Int>(); var figs = false; out += LETTERS
        for (c in s) { val common = c in " \r\n"; val k = LTRS.indexOf(c); val j = FIGS.indexOf(c); if (!common && k >= 0 && figs) { figs = false; out += LETTERS } else if (!common && k < 0 && j >= 0 && !figs) { figs = true; out += FIGURES }; if (k >= 0 || j >= 0) out += codes[if (k >= 0) k else j] }
        return out }
}

/** SITOR-B receiver: 100 baud, 170 Hz between the tones, every character sent twice, the second time five places later.
 * Both copies are added before the decision, so a fade that hits only one of them is repaired. */
class SitorB(private val tone: Double = 1000.0, private val lost: () -> Unit = {}, private val emit: (Char) -> Unit) {
    companion object { private const val RATE = 2000; private const val CUT = 24; private const val BIT = 20; private const val N = 512; private const val MASK = 1023; private const val PAIRS = 16; const val ERROR = '_' }
    var locked = false; private set
    /** Measured middle of the two tones. */
    var middle = tone; private set
    private var phase = 0.0; private var ar = 0.0; private var ai = 0.0; private var an = 0
    private val zr = DoubleArray(N); private val zi = DoubleArray(N); private var t = 0L; private val power = DoubleArray(161)
    private val soft = DoubleArray(MASK + 1); private var bits = 0L; private val energy = DoubleArray(BIT); private val past = DoubleArray(64); private var level = 0.0
    private var next = 0L; private var at = 0L; private var sign = 1; private var figs = false; private var exact = 0; private var spoiled = 0; private val held = StringBuilder()

    fun feed(pcm: ShortArray) { val step = 2 * PI * tone / 48000
        for (s in pcm) { ar += s * cos(phase); ai -= s * sin(phase); phase += step; if (phase > 2 * PI) phase -= 2 * PI; if (++an == CUT) { sample(ar / CUT, ai / CUT); ar = 0.0; ai = 0.0; an = 0 } } }

    private fun sample(r: Double, i: Double) {
        val k = (t % N).toInt(); zr[k] = r; zi[k] = i; t++; if (t % 256 == 0L && t >= N) centre()
        if (t < BIT) return
        // The strength of each tone over the last bit.
        fun strength(f: Double): Double { val w = 2 * PI * f / RATE; var a = 0.0; var b = 0.0; for (n in 0 until BIT) { val j = ((t - BIT + n) % N).toInt(); val c = cos(w * n); val s = sin(w * n); a += zr[j] * c + zi[j] * s; b += zi[j] * c - zr[j] * s }; return hypot(a, b) }
        val off = middle - tone; val d = strength(off + 85) - strength(off - 85); level += (abs(d) - level) * .002; val v = if (level > 0) (d / level).coerceIn(-2.0, 2.0) else 0.0
        val p = (t % BIT).toInt(); energy[p] += (abs(v) - energy[p]) * .02; past[(t and 63).toInt()] = v
        if (next == 0L) next = t + BIT
        // One sample later than needed, so that the neighbour on the right is already known.
        if (t == next + 1) { val b = (next % BIT).toInt(); val l = energy[(b + BIT - 1) % BIT]; val m = energy[b]; val r2 = energy[(b + 1) % BIT]
            if (!locked) { val best = energy.indices.maxByOrNull { energy[it] }!!; if (energy[best] > m * 1.08) { val move = Math.floorMod(best - b, BIT); next += if (move > BIT / 2) move - BIT else move; if (next < t) next += BIT; if (next > t) { return } } }
            bit(past[(next and 63).toInt()]); next += BIT + if (l > m * 1.01 && l > r2) -1 else if (r2 > m * 1.01 && r2 > l) 1 else 0 }
    }
    /** Looks for two equal tones 170 Hz apart; the receiver is rarely exactly on frequency. */
    private fun centre() { if (locked) return
        for (b in power.indices) { val w = 2 * PI * (b - 80) * 4 / RATE; var a = 0.0; var c = 0.0; for (n in 0 until N step 1) { val j = ((t + n) % N).toInt(); val h = .5 - .5 * cos(2 * PI * n / N); val cs = cos(w * n); val sn = sin(w * n); a += h * (zr[j] * cs + zi[j] * sn); c += h * (zi[j] * cs - zr[j] * sn) }; power[b] += (a * a + c * c - power[b]) * .12 }
        fun band(f: Int): Double { val b = 80 + f / 4; var s = 0.0; for (i in b - 8..b + 8) s += power[i]; return s }
        fun score(f: Int) = min(band(f - 85), band(f + 85))
        val now = (middle - tone).roundToInt(); val best = (-160..160 step 4).maxByOrNull { score(it) }!!
        if (abs(best - now) > 8 && score(best) > score(now) * 1.15) middle = tone + best }

    private fun code(from: Long, s: Int): Int { var c = 0; for (k in 0 until 7) if (soft[((from + k) and MASK.toLong()).toInt()] * s > 0) c = c or (1 shl k); return c }
    private fun same(from: Long, s: Int): Boolean { val a = code(from - 35, s); val b = code(from, s); return a == b && Integer.bitCount(a) == 4 && a != Ccir476.ALPHA && a != Ccir476.RQ || a == Ccir476.RQ && b == Ccir476.ALPHA }
    private fun bit(v: Double) { soft[(bits and MASK.toLong()).toInt()] = v; bits++
        if (!locked) { if (bits < 42 + 14 * PAIRS) return
            for (s in intArrayOf(1, -1)) { val hits = (0 until PAIRS).filter { same(bits - 7 - 14 * it, s) }; if (hits.size >= 5) { locked = true; sign = s; at = bits - 7 - 14 * hits.last(); figs = false; exact = 12; spoiled = 0; held.setLength(0); break } } }
        while (locked && at + 7 <= bits) { pair(at); at += 14 } }
    private fun pair(from: Long) {
        var best = -99.0; var second = -99.0; var code = -1
        for (c in Ccir476.all) { if (c == Ccir476.RQ) continue; var v = 0.0; for (k in 0 until 7) { val x = (soft[((from - 35 + k) and MASK.toLong()).toInt()] + soft[((from + k) and MASK.toLong()).toInt()]) * sign; v += if (c shr k and 1 == 1) x else -x }; if (v > best) { second = best; best = v; code = c } else if (v > second) second = v }
        // Between messages the two places carry different words.
        var idle = 0.0; for (k in 0 until 7) { val a = soft[((from - 35 + k) and MASK.toLong()).toInt()] * sign; val b = soft[((from + k) and MASK.toLong()).toInt()] * sign; idle += (if (Ccir476.RQ shr k and 1 == 1) a else -a) + (if (Ccir476.ALPHA shr k and 1 == 1) b else -b) }
        if (idle > best) { second = best; best = idle; code = Ccir476.ALPHA }
        val good = same(from, sign); exact = (exact + if (good) 2 else 0).coerceAtMost(24); if (!good) spoiled++ else spoiled = 0
        if (best - second < 1.0) held.append(ERROR) else when (code) { Ccir476.LETTERS -> figs = false; Ccir476.FIGURES -> figs = true; Ccir476.ALPHA, Ccir476.BETA, Ccir476.BLANK -> {}; else -> held.append(Ccir476.read(code, figs) ?: ERROR) }
        // Characters wait for a pair received without any mistake; what follows the end of the signal is never shown.
        if (good) { held.forEach(emit); held.setLength(0) }
        if (spoiled >= 24) { locked = false; held.setLength(0); lost() } }
}

/** One message; [station], [kind] and [number] come from its header and are blank when the beginning was missed. */
data class NavMessage(val at: Long, val hz: Long, val station: String, val kind: String, val number: String, val text: String, val whole: Boolean) {
    val code get() = station + kind + number
    val bad get() = text.count { it == SitorB.ERROR }
    val damage get() = if (text.isEmpty()) 0 else (bad * 100 + text.length - 1) / text.length
}

/** Cuts the received text into messages: "ZCZC", four characters, the text, "NNNN". One wrong character in a marker is accepted. */
class NavReader(private val clock: () -> Long, private val done: (NavMessage) -> Unit) {
    private val body = StringBuilder(); private var head: StringBuilder? = null; private var code = ""; private var started = false; private var since = 0L; var hz = 0L
    val now get() = body.toString(); val header get() = code
    private fun tail(s: String): Boolean { if (body.length < 4) return false; var miss = 0; for (k in 0 until 4) if (body[body.length - 4 + k] != s[k]) miss++; return miss == 0 || miss == 1 && body.takeLast(4).contains(SitorB.ERROR) }
    fun put(c: Char) { if (c == '\r') return
        head?.let { h -> if (c == '\n' || h.length >= 4) { code = h.toString(); head = null; if (c != '\n' && c != ' ') body.append(c) } else if (c != ' ') h.append(c); return }
        if (body.isEmpty()) since = clock(); if (c == '\n' && (body.isEmpty() || body.endsWith("\n\n"))) return
        body.append(c); if (tail("ZCZC")) { body.setLength(body.length - 4); end(false); started = true; since = clock(); head = StringBuilder() } else if (tail("NNNN")) { body.setLength(body.length - 4); end(started) } else if (body.length > 12_000) end(false) }
    fun end(whole: Boolean = false) { val t = body.toString().trim(); body.setLength(0); head = null; val h = code.padEnd(4, SitorB.ERROR); val known = started && code.isNotEmpty(); code = ""; val s = started; started = false
        fun part(i: Int, ok: (Char) -> Boolean) = h[i].takeIf { known && ok(it) }?.toString().orEmpty()
        if (t.count { it.isLetterOrDigit() } < (if (s) 4 else 20)) return
        val n = part(2) { it in '0'..'9' } + part(3) { it in '0'..'9' }; done(NavMessage(since, hz, part(0) { it in 'A'..'Z' }, part(1) { it in 'A'..'Z' }, if (n.length == 2) n else "", t, whole && known)) }
}

object NavGuide {
    class Station(val name: String, val letter: Char, val hz: Long, val note: String = "")
    /** From public lists that do not always agree; the page says so. */
    val near = listOf(Station("Varna, Bulgaria", 'J', 518_000), Station("Constanța, România", 'L', 490_000, "un raport din 2024 o arăta oprită, cu avizele trimise prin Varna"), Station("Istanbul, Turcia", 'D', 518_000), Station("Samsun, Turcia", 'E', 518_000), Station("Odesa, Ucraina", 'C', 518_000, "listele nu se potrivesc asupra orei și nu am putut verifica dacă emite"))
    val dials = listOf(518_000L to "internațional, în engleză", 490_000L to "local, în limba țării", 4_209_500L to "unde scurte")
    fun kind(k: String) = when (k) { "A" -> "Aviz de navigație"; "B" -> "Aviz meteo"; "C" -> "Gheață"; "D" -> "Căutare și salvare, piraterie"; "E" -> "Prognoză meteo"; "F" -> "Serviciul de pilotaj"; "G" -> "AIS"; "H" -> "LORAN"; "J" -> "Navigație prin satelit"; "K" -> "Alte sisteme de navigație"; "L" -> "Aviz de navigație, continuare"; "Z" -> "Niciun mesaj"; "" -> "Tip necunoscut"; else -> "Serviciu special $k" }
    /** Ten minutes for each letter, six times a day, counted from midnight UTC. */
    fun next(letter: Char, now: Long): Long { val first = (letter - 'A') * 600_000L; val round = 14_400_000L; return now + Math.floorMod(first - now % round, round) }
    fun running(letter: Char, now: Long) = Math.floorMod(now - (letter - 'A') * 600_000L, 14_400_000L) < 600_000L
    fun station(s: String, hz: Long) = near.firstOrNull { it.letter.toString() == s && it.hz == hz }?.name
}

/** Received messages, kept on the phone. */
object NavStore {
    const val LIMIT = 300; const val REPEAT = 72 * 3_600_000L
    private val list = ArrayList<NavMessage>(); @Volatile var changes = 0; private set; private var file: java.io.File? = null
    @Volatile var text = ""; @Volatile var heard = false
    @Synchronized fun all() = list.toList()
    /** The same message is repeated for days: the better copy stays. Number 00 is always new. */
    @Synchronized fun add(m: NavMessage) { val i = if (m.station.isEmpty() || m.kind.isEmpty() || m.number.isEmpty() || m.number == "00") -1 else list.indexOfFirst { it.code == m.code && it.hz == m.hz && m.at - it.at in 0..REPEAT }
        if (i >= 0) { val o = list.removeAt(i); list.add(0, if (o.whole && !m.whole || o.whole == m.whole && o.damage < m.damage) o else m) } else list.add(0, m)
        while (list.size > LIMIT) list.removeAt(list.lastIndex); changes++; save() }
    @Synchronized fun clear() { list.clear(); text = ""; changes++; save() }
    fun pack(m: NavMessage) = listOf(m.at, m.hz, m.station, m.kind, m.number, if (m.whole) 1 else 0, m.text.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", " ")).joinToString("\t")
    fun unpack(s: String): NavMessage? { val p = s.split('\t'); if (p.size != 7) return null; val t = Regex("\\\\(.)").replace(p[6]) { if (it.groupValues[1] == "n") "\n" else "\\" }; return NavMessage(p[0].toLongOrNull() ?: return null, p[1].toLongOrNull() ?: return null, p[2], p[3], p[4], t, p[5] == "1") }
    @Synchronized fun load(f: java.io.File) { if (file != null) return; file = f; if (f.exists()) runCatching { list += f.readLines().mapNotNull(::unpack) }; changes++ }
    private fun save() { val f = file ?: return; runCatching { val t = java.io.File(f.path + ".tmp"); t.writeText(list.joinToString("\n") { pack(it) }); if (!t.renameTo(f)) { f.delete(); t.renameTo(f) } } }
}
