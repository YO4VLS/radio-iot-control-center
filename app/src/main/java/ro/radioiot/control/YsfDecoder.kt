package ro.radioiot.control

import kotlin.math.*

/**
 * C4FM of Yaesu System Fusion, from the 48 kHz discriminator: who talks, to whom and through which repeater. A frame lasts 100 ms: 20 symbols
 * of sync, 100 of FICH (what the frame is) and five blocks of 72 symbols with data and speech. The speech is never read.
 */
internal object YsfDecoder {
    /** [fields] are the four bytes of the FICH; [parts] are the checked texts of ten characters, by their place in the frame. */
    class Frame(val timeMs: Long, val inverted: Boolean, val fields: IntArray, val parts: List<Part>) {
        val kind get() = fields[0] shr 6; val call get() = fields[0] shr 2 and 3; val number get() = fields[1] shr 3 and 7; val total get() = fields[1] and 7
        val route get() = fields[2] shr 3 and 7; val voip get() = fields[2] and 4 != 0; val type get() = fields[2] and 3; val group get() = fields[3] and 127
    }
    enum class Role { TO, FROM, VIA }
    class Part(val role: Role, val text: String)

    private const val SYMBOLS = 480; private const val STEP = 10
    private val sync = levels(0xD471C9634DL)
    private fun levels(v: Long) = DoubleArray(20) { doubleArrayOf(1.0, 3.0, -1.0, -3.0)[(v shr (38 - 2 * it) and 3).toInt()] }
    private val middle = sync.average(); private val spread = sync.sumOf { (it - middle) * (it - middle) }

    fun read(pcm: ShortArray): List<Frame> {
        class Hit(val at: Int, val phase: Int, val start: Int, val r: Double, val gain: Double, val zero: Double)
        if (pcm.size < 121 * STEP) return emptyList()
        val sums = LongArray(pcm.size + 1); for (i in pcm.indices) sums[i + 1] = sums[i] + pcm[i]
        fun symbol(phase: Int, i: Int): Double { val p = phase + i * STEP; return (sums[p + 8] - sums[p + 2]) / 6.0 }
        val hits = ArrayList<Hit>()
        for (phase in 0 until STEP) { val n = (pcm.size - phase - 8) / STEP + 1
            val x = DoubleArray(n) { symbol(phase, it) }
            for (s in 0..n - 120) { var m = 0.0; for (k in 0..19) m += x[s + k]; m /= 20; var c = 0.0; var e = 0.0
                for (k in 0..19) { val d = x[s + k] - m; c += d * (sync[k] - middle); e += d * d }
                val g = c / spread; if (abs(g) < 60) continue; val r = abs(c) / sqrt(e * spread); if (r > .85) hits += Hit(phase + s * STEP, phase, s, r, g, m - g * middle) } }
        val out = ArrayList<Frame>()
        // The best place first; a frame that passes its checks hides the neighbours.
        for (h in hits.sortedByDescending { it.r }) { val ms = h.at * 1000L / 48000; if (out.any { abs(it.timeMs - ms) < 50 }) continue
            fun at(i: Int) = (symbol(h.phase, h.start + i) - h.zero) / h.gain
            val f = fich { at(20 + it) } ?: continue; val whole = h.at + (SYMBOLS - 1) * STEP + 8 <= pcm.size
            out += Frame(ms, h.gain < 0, f, if (whole) parts(f) { at(120 + it) } else emptyList()) }
        return out.sortedBy { it.timeMs }
    }

    private fun fich(x: (Int) -> Double): IntArray? {
        val b = viterbi(100) { x(it % 5 * 20 + it / 5) }; val v = BooleanArray(48)
        for (w in 0..3) { val d = golay(b, w * 24) ?: return null; for (i in 0..11) v[w * 12 + i] = d shr (11 - i) and 1 == 1 }
        return if (crc(v, 48)) IntArray(4) { byte(v, it * 8) } else null
    }
    /** Code (24,12): up to three wrong bits are repaired. */
    private val golays = IntArray(4096) { d -> var r = d shl 11; for (i in 22 downTo 11) if (r and (1 shl i) != 0) r = r xor (0xC75 shl (i - 11)); val c = d shl 11 or r; c shl 1 or (Integer.bitCount(c) and 1) }
    private fun golay(b: BooleanArray, at: Int): Int? { var w = 0; for (i in 0..23) w = w shl 1 or if (b[at + i]) 1 else 0; return golays.indexOfFirst { Integer.bitCount(it xor w) <= 3 }.takeIf { it >= 0 } }

    /** Rate 1/2, five stages, four zeros at the end. The distance to the levels +1, +3, -1, -3 decides, so a doubtful symbol weighs less. */
    private fun viterbi(n: Int, x: (Int) -> Double): BooleanArray {
        var cost = DoubleArray(16) { if (it == 0) 0.0 else 1e9 }; val from = Array(n) { BooleanArray(16) }
        for (t in 0 until n) { val v = x(t).coerceIn(-5.0, 5.0); val next = DoubleArray(16) { 1e18 }
            // State: the last four bits, the newest one lowest.
            for (s in 0..15) for (d in 0..1) { val a = d xor (s shr 2) xor (s shr 3) and 1; val b = d xor s xor (s shr 1) xor (s shr 3) and 1
                val e = v - LEVEL[a * 2 + b]; val c = cost[s] + e * e; val to = s shl 1 and 15 or d; if (c < next[to]) { next[to] = c; from[t][to] = s and 8 != 0 } }
            cost = next }
        val out = BooleanArray(n); var s = 0; for (t in n - 1 downTo 0) { out[t] = s and 1 == 1; s = s shr 1 or if (from[t][s]) 8 else 0 }
        return out
    }
    private val LEVEL = doubleArrayOf(1.0, 3.0, -1.0, -3.0)
    private fun crc(b: BooleanArray, n: Int): Boolean { var r = 0; for (i in 0 until n - 16) { val top = (r shr 15 and 1 == 1) != b[i]; r = r shl 1 and 0xffff; if (top) r = r xor 0x1021 }
        var got = 0; for (i in n - 16 until n) got = got shl 1 or if (b[i]) 1 else 0; return r xor 0xffff == got }
    private fun byte(b: BooleanArray, at: Int): Int { var v = 0; for (i in 0..7) v = v shl 1 or if (b[at + i]) 1 else 0; return v }
    /** Whitening: x^9 + x^4 + 1. */
    private val white = BooleanArray(160).also { w -> var r = 0x1C9; for (i in w.indices) { w[i] = r and 1 == 1; r = r shr 1 or ((r shr 4 xor r and 1) shl 8) } }

    private fun parts(f: IntArray, x: (Int) -> Double): List<Part> {
        val kind = f[0] shr 6; val radio = f[0] shr 2 and 3 == 1; val number = f[1] shr 3 and 7; val type = f[2] and 3; val out = ArrayList<Part>()
        /** One data channel: [width] symbols from each block of 72, starting at [at]. */
        fun text(at: Int, width: Int): List<String>? { val rows = width / 4; val steps = width * 5
            val b = viterbi(steps) { val i = it % rows * 20 + it / rows; x(i / width * 72 + at + i % width) }; if (!crc(b, steps - 4)) return null
            for (i in 0 until steps - 20) b[i] = b[i] != white[i]
            return (0 until (steps - 20) / 80).map { n -> String(CharArray(10) { byte(b, n * 80 + it * 8).toChar() }) } }
        fun add(role: Role, s: String?) { val t = s?.trim { it <= ' ' }.orEmpty(); if (t.isNotEmpty() && t.all { it in ' '..'~' }) out += Part(role, t) }
        // With radio identifiers the first field holds two numbers in place of the destination.
        fun first(l: List<String>) { if (!radio) add(Role.TO, l[0]); add(Role.FROM, l[1]) }
        when { kind == 0 || kind == 2 -> { text(0, 36)?.let(::first); text(36, 36)?.forEach { add(Role.VIA, it) } }
            kind == 1 && type == 0 && number < 2 -> text(0, 36)?.let { l -> if (number == 0) first(l) else l.forEach { add(Role.VIA, it) } }
            kind == 1 && type == 2 && number < 4 -> text(0, 20)?.get(0)?.let { when (number) { 0 -> if (!radio) add(Role.TO, it); 1 -> add(Role.FROM, it); else -> add(Role.VIA, it) } } }
        return out
    }
}

/** Puts together what the frames of one transmission say. A header starts anew, a terminator or two silent seconds end it. */
internal class YsfCalls {
    private var last = -GAP; private var over = false; private var to: String? = null; private var from: String? = null; private val via = LinkedHashSet<String>(); private var seen: YsfDecoder.Frame? = null
    fun clear() { last = -GAP; reset() }
    private fun reset() { to = null; from = null; via.clear(); seen = null; over = false }
    /** One line for each transmission heard in these frames. [base] is the time of the first sample, in milliseconds. */
    fun feed(frames: List<YsfDecoder.Frame>, base: Long): List<String> { val out = ArrayList<String>(); var pending = false
        for (f in frames) { val at = base + f.timeMs; if (at < last + 50) continue
            if (at - last > GAP || over || f.kind == 0 && seen?.kind != 0) { if (pending) line()?.let(out::add); reset() }
            last = at; seen = f; over = f.kind == 2; pending = true
            for (p in f.parts) when (p.role) { YsfDecoder.Role.TO -> to = p.text; YsfDecoder.Role.FROM -> from = p.text; YsfDecoder.Role.VIA -> via += p.text } }
        if (pending) line()?.let(out::add); return out.distinct() }
    private fun line(): String? { val f = seen ?: return null; if (f.kind == 3) return "C4FM • cadru de test"
        val whom = when { to == null -> null; to!!.all { it == '*' } || to == "ALL" -> "toți"; else -> to }
        return listOfNotNull("C4FM", TYPES[f.type].takeIf { f.kind == 1 }, if (f.group > 0) "DG-ID ${f.group}" else null, "apel individual".takeIf { f.call == 3 },
            from?.let { it + (whom?.let { w -> " → $w" } ?: "") } ?: ("indicativ necitit" + (whom?.let { " → $it" } ?: "")), via.takeIf { it.isNotEmpty() }?.joinToString(" / ", "prin "), "VoIP".takeIf { f.voip }).joinToString(" • ") }
    private companion object { const val GAP = 2000L; val TYPES = listOf("voce și date, mod 1", "date", "voce și date, mod 2", "voce la rată întreagă") }
}
