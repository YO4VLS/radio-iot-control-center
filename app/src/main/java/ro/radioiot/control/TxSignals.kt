package ro.radioiot.control

import java.text.Normalizer
import java.util.Locale
import kotlin.math.*

enum class TxModulation(val label: String) { FM("FM"), USB("USB"), LSB("LSB"), AM("AM"), CARRIER("Purtătoare") }
/** What is sent. [fixed] = the only modulation that makes sense; null lets the operator choose. */
enum class TxKind(val label: String, val fixed: TxModulation? = null) {
    VOICE("Voce (microfon)"), CW("CW / Morse", TxModulation.CARRIER), APRS("APRS AFSK 1200", TxModulation.FM), SSTV("SSTV"),
    FT8("FT8", TxModulation.USB), FT4("FT4", TxModulation.USB), WSPR("WSPR (baliză)", TxModulation.USB), RTTY("RTTY 45", TxModulation.USB), PSK31("PSK31", TxModulation.USB),
    WAV("Fișier audio WAV"), DTMF("DTMF", TxModulation.FM), TONE("Ton de test 1 kHz"), CARRIER("Purtătoare de acord", TxModulation.CARRIER)
}

/** Audio generators, 48 kHz mono, peak below 1. Every digital mode has a matching receiver in the app. */
object TxSignals {
    const val RATE = 48000
    val sstvModes = SstvRx.modes.filter { it.vis in setOf(8, 12, 60, 56, 44, 40, 93, 99, 95) }
    val ctcss = listOf(67.0, 69.3, 71.9, 74.4, 77.0, 79.7, 82.5, 85.4, 88.5, 91.5, 94.8, 97.4, 100.0, 103.5, 107.2, 110.9, 114.8, 118.8, 123.0, 127.3,
        131.8, 136.5, 141.3, 146.2, 151.4, 156.7, 162.2, 167.9, 173.8, 179.9, 186.2, 192.8, 203.5, 210.7, 218.1, 225.7, 233.6, 241.8, 250.3)

    fun ascii(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace(Regex("[^\\x20-\\x7e\\n]"), "?")

    /** Continuous-phase tone writer; durations accumulate in exact time, so long pictures do not drift. */
    private class Pen(ms: Double) {
        val out = FloatArray(ceil(ms * RATE / 1000).toInt() + 1); private var at = 0; private var time = 0.0; private var phase = 0.0
        fun tone(ms: Double, hz: Double) { time += ms * RATE / 1000; while (at < time && at < out.size) { phase += 2 * PI * hz / RATE; if (phase > PI) phase -= 2 * PI; out[at++] = (sin(phase) * .9).toFloat() } }
        fun done() = out.copyOf(at)
    }
    private fun fade(p: FloatArray, n: Int = 240) = p.also { for (i in 0 until min(n, p.size / 2)) { val g = i.toFloat() / n; p[i] *= g; p[p.size - 1 - i] *= g } }

    fun tone(hz: Double, seconds: Double) = fade(Pen(seconds * 1000).apply { tone(seconds * 1000, hz) }.done())

    private val morse by lazy { TextRadioDecoders.morse.entries.filter { it.value.length == 1 }.associate { it.value to it.key } }
    /** Keying envelope with 5 ms raised-cosine edges, not audio: it multiplies the carrier. */
    fun cw(text: String, wpm: Int): FloatArray {
        require(wpm in 5..40) { "Viteza CW: 5–40 cuvinte pe minut" }
        val clean = ascii(text).uppercase(Locale.ROOT).trim().replace(Regex("\\s+"), " "); require(clean.isNotEmpty()) { "Mesaj gol" }
        val dot = RATE * 1.2 / wpm; val keys = ArrayList<Pair<Boolean, Int>>()
        clean.split(' ').forEachIndexed { w, word ->
            if (w > 0) keys.add(false to 7)
            word.forEachIndexed { c, ch -> if (c > 0) keys.add(false to 3)
                val code = morse[ch.toString()]?.toString() ?: error("Caracterul «$ch» nu există în codul Morse folosit")
                code.forEachIndexed { e, x -> if (e > 0) keys.add(false to 1); keys.add(true to if (x == '-') 3 else 1) } }
        }
        val lead = RATE / 20; val out = FloatArray(lead * 2 + ceil(keys.sumOf { it.second } * dot).toInt()); var t = lead.toDouble(); val edge = 240
        require(out.size <= RATE * 600) { "Mesaj prea lung" }
        for ((on, units) in keys) { val end = t + units * dot
            if (on) for (i in t.toInt() until min(end.toInt(), out.size)) { val d = min(i - t.toInt(), end.toInt() - 1 - i); out[i] = if (d < edge) ((1 - cos(PI * d / edge)) / 2).toFloat() else 1f }
            t = end }
        return out
    }

    /** Mark is the higher radio frequency, the amateur convention, when sent in USB. */
    const val RTTY_MARK = 2295.0; const val RTTY_SPACE = 2125.0
    fun rtty(text: String): FloatArray {
        val codes = ArrayList<Int>(); var figures = false
        for (ch in "\r\n" + ascii(text).uppercase(Locale.ROOT).replace("\n", "\r\n") + "\r\n") {
            val s = ch.toString(); val l = TextRadioDecoders.letters.indexOf(s); val f = TextRadioDecoders.figures.indexOf(s)
            require(l > 0 || f > 0) { "Caracterul «$ch» nu există în codul Baudot" }
            if (l > 0 && f > 0) { codes.add(l); if (ch == ' ') { codes.add(if (figures) 27 else 31) }; continue }
            if (l > 0 && figures) { codes.add(31); figures = false } else if (l <= 0 && !figures) { codes.add(27); figures = true }
            codes.add(if (l > 0) l else f)
        }
        val bit = 22.0; val pen = Pen(600 + codes.size * 7.5 * bit); pen.tone(400.0, RTTY_MARK)
        for (c in codes) { pen.tone(bit, RTTY_SPACE); for (k in 0..4) pen.tone(bit, if (c shr k and 1 == 1) RTTY_MARK else RTTY_SPACE); pen.tone(bit * 1.5, RTTY_MARK) }
        pen.tone(200.0, RTTY_MARK); return fade(pen.done())
    }

    fun psk31(text: String, hz: Double): FloatArray {
        require(hz in 350.0..2800.0) { "Tonul audio trebuie să fie între 350 și 2800 Hz" }
        val bits = "0".repeat(48) + Psk31.encodeAsciiForTest(ascii(text) + "\n") + "1".repeat(32); val n = 1536
        val out = FloatArray(bits.length * n); var sign = 1.0; var phase = 0.0
        bits.forEachIndexed { i, b -> val next = if (b == '0') -sign else sign
            for (j in 0 until n) { val a = (1 - cos(PI * j / n)) / 2; phase += 2 * PI * hz / RATE; if (phase > PI) phase -= 2 * PI; out[i * n + j] = ((sign * (1 - a) + next * a) * sin(phase) * .9).toFloat() }
            sign = next }
        return fade(out)
    }

    /** AX.25 UI frame without FCS, as produced by [AprsProtocol.encode]. */
    fun afsk1200(frame: ByteArray): FloatArray {
        var crc = 0xffff; for (b in frame) { crc = crc xor (b.toInt() and 255); repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0x8408 else crc ushr 1 } }; crc = crc xor 0xffff
        val bits = ArrayList<Int>()
        fun flag() { for (k in 0..7) bits.add(0x7e shr k and 1) }
        repeat(45) { flag() }
        var ones = 0
        for (b in frame.map { it.toInt() and 255 } + (crc and 255) + (crc shr 8)) for (k in 0..7) { val v = b shr k and 1; bits.add(v); if (v == 1) { if (++ones == 5) { bits.add(0); ones = 0 } } else ones = 0 }
        repeat(6) { flag() }
        val ms = 1000.0 / 1200; val pen = Pen(bits.size * ms); var mark = true
        for (b in bits) { if (b == 0) mark = !mark; pen.tone(ms, if (mark) 1200.0 else 2200.0) }
        return fade(pen.done(), 48)
    }

    fun dtmf(text: String): FloatArray {
        val rows = doubleArrayOf(697.0, 770.0, 852.0, 941.0); val cols = doubleArrayOf(1209.0, 1336.0, 1477.0, 1633.0); val keys = "123A456B789C*0#D"
        val clean = text.uppercase(Locale.ROOT).filter { !it.isWhitespace() }; require(clean.isNotEmpty() && clean.length <= 64 && clean.all { it in keys }) { "DTMF: cifre, A–D, * și # (maximum 64)" }
        val on = 4800; val off = 3840; val lead = 12000
        return FloatArray(lead + clean.length * (on + off)).also { out -> clean.forEachIndexed { i, ch -> val k = keys.indexOf(ch)
            for (j in 0 until on) { val g = min(1.0, min(j, on - j) / 96.0); out[lead + i * (on + off) + j] = ((sin(2 * PI * rows[k / 4] * j / RATE) + sin(2 * PI * cols[k % 4] * j / RATE)) * .44 * g).toFloat() } } }
    }

    // --- WSPR: Joe Taylor K1JT's published type 1 message encoding.
    internal const val WSPR_SYNC = "110000001000111000100101111000000010010100000010110011010001101000011010101010010" +
        "010110001101010001000001001001110110011010001110000010100110000000110101100011000"
    fun wsprSymbols(call: String, grid: String, dbm: Int): IntArray {
        val c = call.trim().uppercase(Locale.ROOT); val g = grid.trim().uppercase(Locale.ROOT).take(4)
        val six = (if (c.length > 2 && c[2].isDigit()) c else " $c").padEnd(6); val an = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ "; val az = "ABCDEFGHIJKLMNOPQRSTUVWXYZ "
        require(six.length == 6 && six[2].isDigit() && six[1] in an.dropLast(1) && six.drop(3).all { it in az } && six[0] in an) { "WSPR acceptă numai indicative simple (exemplu YO4XYZ)" }
        require(Regex("[A-R]{2}[0-9]{2}").matches(g)) { "Locator de 4 caractere necesar (exemplu KN44)" }
        require(dbm in 0..60 && dbm % 10 in listOf(0, 3, 7)) { "Putere WSPR: 0, 3, 7, 10, 13 … 60 dBm" }
        var n = an.indexOf(six[0]).toLong(); n = n * 36 + an.indexOf(six[1]); n = n * 10 + (six[2] - '0'); for (i in 3..5) n = n * 27 + az.indexOf(six[i])
        val m = (179 - 10 * (g[0] - 'A') - (g[2] - '0')) * 180L + 10 * (g[1] - 'A') + (g[3] - '0')
        val word = (n shl 22) or ((m * 128 + dbm + 64))
        val coded = IntArray(162); var reg = 0; var at = 0
        for (i in 0 until 81) { val bit = if (i < 50) (word shr (49 - i) and 1).toInt() else 0; reg = (reg shl 1) or bit
            coded[at++] = Integer.bitCount(reg and 0xF2D05351.toInt()) and 1; coded[at++] = Integer.bitCount(reg and 0xE4613C47.toInt()) and 1 }
        val mixed = IntArray(162); var p = 0
        for (i in 0..255) { val j = Integer.reverse(i) ushr 24; if (j < 162) mixed[j] = coded[p++] }
        return IntArray(162) { (WSPR_SYNC[it] - '0') + 2 * mixed[it] }
    }
    fun wspr(call: String, grid: String, dbm: Int, hz: Double): FloatArray {
        require(hz in 1400.0..1600.0) { "WSPR: tonul audio trebuie să fie între 1400 și 1600 Hz" }
        val pen = Pen(162 * 8192.0 / 12); wsprSymbols(call, grid, dbm).forEach { pen.tone(8192.0 / 12, hz + (it - 1.5) * 12000 / 8192) }; return fade(pen.done(), 960)
    }

    /** [argb] holds mode.width × mode.height pixels. Line timing mirrors [SstvRx]. */
    fun sstv(m: SstvRx.Mode, argb: IntArray): FloatArray {
        require(argb.size == m.width * m.height) { "Imaginea nu are dimensiunea modului" }
        val lines = if (m.pair) m.height / 2 else m.height; val pen = Pen(1500 + m.sync + lines * m.lineMs)
        pen.tone(300.0, 1900.0); pen.tone(10.0, 1200.0); pen.tone(300.0, 1900.0); pen.tone(30.0, 1200.0)
        var parity = 0; for (i in 0..6) { val b = m.vis shr i and 1; parity = parity xor b; pen.tone(30.0, if (b == 1) 1100.0 else 1300.0) }
        pen.tone(30.0, if (parity == 1) 1100.0 else 1300.0); pen.tone(30.0, 1200.0)
        fun px(x: Int, y: Int, shift: Int) = (argb[y * m.width + x] shr shift and 255).toDouble()
        fun luma(x: Int, y: Int) = 16 + (65.738 * px(x, y, 16) + 129.057 * px(x, y, 8) + 25.064 * px(x, y, 0)) / 256
        fun cr(x: Int, y: Int) = 128 + (112.439 * px(x, y, 16) - 94.154 * px(x, y, 8) - 18.285 * px(x, y, 0)) / 256
        fun cb(x: Int, y: Int) = 128 + (-37.945 * px(x, y, 16) - 74.494 * px(x, y, 8) + 112.439 * px(x, y, 0)) / 256
        fun scan(ms: Double, v: (Int) -> Double) { for (x in 0 until m.width) pen.tone(ms / m.width, 1500 + v(x).coerceIn(0.0, 255.0) * 800 / 255) }
        if (m.type == 4) pen.tone(m.sync, 1200.0)
        var y = 0
        while (y < m.height) {
            val z = min(y + 1, m.height - 1)
            if (m.type == 4) {
                pen.tone(m.sep, 1500.0); scan(m.scan) { px(it, y, 8) }; pen.tone(m.sep, 1500.0); scan(m.scan) { px(it, y, 0) }
                pen.tone(m.sync, 1200.0); pen.tone(m.sep, 1500.0); scan(m.scan) { px(it, y, 16) }; y++; continue
            }
            pen.tone(m.sync, 1200.0); pen.tone(m.porch, 1500.0)
            when (m.type) {
                0 -> { for (s in intArrayOf(8, 0, 16)) { scan(m.scan) { px(it, y, s) }; pen.tone(m.sep, 1500.0) }; y++ }
                1 -> { scan(m.scan) { luma(it, y) }; scan(m.scan) { (cr(it, y) + cr(it, z)) / 2 }; scan(m.scan) { (cb(it, y) + cb(it, z)) / 2 }; scan(m.scan) { luma(it, z) }; y += 2 }
                2 -> { val odd = y % 2; val a = y - odd; val b = min(a + 1, m.height - 1)
                    scan(m.scan) { luma(it, y) }; pen.tone(4.5, if (odd == 0) 1500.0 else 2300.0); pen.tone(1.5, 1900.0)
                    scan(44.0) { if (odd == 0) (cr(it, a) + cr(it, b)) / 2 else (cb(it, a) + cb(it, b)) / 2 }; y++ }
                else -> { scan(m.scan) { luma(it, y) }; pen.tone(4.5, 1500.0); pen.tone(1.5, 1900.0); scan(69.0) { cr(it, y) }; pen.tone(4.5, 2300.0); pen.tone(1.5, 1900.0); scan(69.0) { cb(it, y) }; y++ }
            }
        }
        return fade(pen.done())
    }

    fun fromPcm(p: ShortArray): FloatArray { val peak = p.maxOfOrNull { abs(it.toInt()) } ?: 0; require(peak > 100) { "Fișierul audio este gol sau prea slab" }; val g = .9f / peak; return FloatArray(p.size) { p[it] * g } }
}

/** Slow automatic level plus a hard limit for microphone audio. */
class VoiceLevel {
    private var gain = 4.0; private var high = 0.0
    var peak = 0.0; private set
    fun process(p: ShortArray, n: Int) = FloatArray(n) { i ->
        val v = p[i] / 32768.0; high += .026 * (v - high); val x = v - high // about 200 Hz high-pass
        peak = max(abs(x), peak * .9997); val target = min(12.0, .6 / max(peak, .01)); gain += (target - gain) * if (target < gain) .02 else .00005
        (x * gain).coerceIn(-.9, .9).toFloat()
    }
}

/** 48 kHz audio to signed 8-bit I/Q at 2.4 MS/s. State is kept between calls, so blocks join without clicks. */
class TxModulator(private val mode: TxModulation, private val deviation: Double = 2500.0, private val tone: Double? = null, private val voice: Boolean = false, private val drift: ((Double) -> Double)? = null) {
    companion object {
        const val UP = 50; const val RATE = TxSignals.RATE * UP
        private const val PEAK = 110.0
        private val table = DoubleArray(4096) { sin(2 * PI * it / 4096) }
        /** Occupied range relative to the dial frequency, Hz, used by the band guard. */
        fun occupied(m: TxModulation, deviation: Double = 2500.0): LongRange { val fm = (deviation + 3000).toLong() + 500; return when (m) { TxModulation.FM -> -fm..fm; TxModulation.AM -> -5000L..5000L; TxModulation.USB -> 0L..3200L; TxModulation.LSB -> -3200L..0L; TxModulation.CARRIER -> -250L..250L } }
    }
    private val taps = 257
    private val low = if (voice) 300.0 else 150.0; private val high = 2900.0
    private val hr = DoubleArray(taps); private val hi = DoubleArray(taps); private val line = DoubleArray(taps); private var pos = 0
    private var phase = 0.0; private var tonePhase = 0.0; private var lastF = 0.0; private var lastI = 0.0; private var lastQ = 0.0; private var before = 0.0
    init {
        // Complex band-pass: a low-pass of half the width moved to the centre of the positive audio band.
        val half = (high - low) / 2 / TxSignals.RATE; val centre = (high + low) / 2 / TxSignals.RATE; var sum = 0.0; val lp = DoubleArray(taps)
        for (i in 0 until taps) { val t = i - taps / 2; val w = .42 - .5 * cos(2 * PI * i / (taps - 1)) + .08 * cos(4 * PI * i / (taps - 1)); lp[i] = (if (t == 0) 2 * half else sin(2 * PI * half * t) / (PI * t)) * w; sum += lp[i] }
        for (i in 0 until taps) { val t = i - taps / 2; hr[i] = lp[i] / sum * cos(2 * PI * centre * t); hi[i] = lp[i] / sum * sin(2 * PI * centre * t) }
    }
    private var samples = 0L; private var turn = 0.0; private var mix = 0.0
    /** Shifted output for the modes that are not frequency modulated. */
    private fun rotate(out: ByteArray, at: Int) {
        mix += turn; if (mix >= 4096) mix -= 4096.0 else if (mix < 0) mix += 4096.0; val p = mix.toInt() and 4095; val c = table[(p + 1024) and 4095]; val s = table[p]
        out[at] = ((lastI * c - lastQ * s) * PEAK).roundToInt().toByte(); out[at + 1] = ((lastI * s + lastQ * c) * PEAK).roundToInt().toByte()
    }
    fun process(audio: FloatArray): ByteArray {
        val out = ByteArray(audio.size * UP * 2); var at = 0
        for (sample in audio) {
            if (drift != null && samples++ % 480 == 0L) turn = drift.invoke((samples - 1).toDouble() / TxSignals.RATE) / RATE * 4096
            var x = sample.toDouble()
            if (mode == TxModulation.FM) {
                if (voice) { val y = x; x = ((x - .85 * before) * 2.2).coerceIn(-1.0, 1.0); before = y }
                if (tone != null) { tonePhase += 2 * PI * tone / TxSignals.RATE; if (tonePhase > PI) tonePhase -= 2 * PI; x = x * .85 + .15 * sin(tonePhase) }
                val f = x * deviation / RATE * 4096; val step = (f - lastF) / UP
                for (k in 0 until UP) { lastF += step; phase += lastF + turn; if (phase >= 4096) phase -= 4096.0 else if (phase < 0) phase += 4096.0
                    val p = phase.toInt() and 4095; out[at++] = (table[(p + 1024) and 4095] * PEAK).roundToInt().toByte(); out[at++] = (table[p] * PEAK).roundToInt().toByte() }
                lastF = f; continue
            }
            var i: Double; var q = 0.0
            when (mode) {
                TxModulation.AM -> i = .5 * (1 + .9 * x.coerceIn(-1.0, 1.0))
                TxModulation.CARRIER -> i = x.coerceIn(0.0, 1.0)
                else -> { line[pos] = x; i = 0.0; var j = pos; for (t in 0 until taps) { i += line[j] * hr[t]; q += line[j] * hi[t]; if (--j < 0) j = taps - 1 }
                    pos = (pos + 1) % taps; if (mode == TxModulation.LSB) q = -q; val a = hypot(i, q); if (a > 1) { i /= a; q /= a } }
            }
            val di = (i - lastI) / UP; val dq = (q - lastQ) / UP
            if (drift != null) { for (k in 0 until UP) { lastI += di; lastQ += dq; rotate(out, at); at += 2 }; lastI = i; lastQ = q; continue }
            for (k in 0 until UP) { lastI += di; lastQ += dq; out[at++] = (lastI * PEAK).roundToInt().toByte(); out[at++] = (lastQ * PEAK).roundToInt().toByte() }
            lastI = i; lastQ = q
        }
        return out
    }
}
