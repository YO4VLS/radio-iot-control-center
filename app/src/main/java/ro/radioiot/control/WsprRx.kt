package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** One decoded WSPR transmission. [audioHz] is the audio centre frequency, [dt] the start error in seconds. */
data class WsprSpot(val message: String, val call: String, val grid: String, val dbm: Int, val snr: Int, val audioHz: Double, val drift: Double, val dt: Double, val quality: Double)

/** Streaming 48 kHz audio to 375 Hz complex samples around 1500 Hz. */
class WsprDownmix(private val emit: (Float, Float) -> Unit) {
    companion object { const val STEP = 128; const val TAPS = 1025; const val DELAY = TAPS / 2 / STEP }
    private val h = DoubleArray(TAPS).also { h -> val m = TAPS / 2; for (i in h.indices) { val x = i - m; val f = 165.0 / 48000; h[i] = (if (x == 0) 2 * f else sin(2 * PI * f * x) / (PI * x)) * (.42 - .5 * cos(2 * PI * i / (TAPS - 1)) + .08 * cos(4 * PI * i / (TAPS - 1))) }; val s = h.sum(); for (i in h.indices) h[i] /= s }
    // 1500 Hz repeats every 32 samples at 48 kHz.
    private val c = DoubleArray(32) { cos(2 * PI * it / 32) / 32768 }; private val s = DoubleArray(32) { -sin(2 * PI * it / 32) / 32768 }
    private val re = DoubleArray(TAPS); private val im = DoubleArray(TAPS); private var head = 0; private var n = 0L
    fun feed(pcm: ShortArray, from: Int = 0, to: Int = pcm.size) {
        for (i in from until to) {
            val k = (n and 31).toInt(); re[head] = pcm[i] * c[k]; im[head] = pcm[i] * s[k]; if (++head == TAPS) head = 0
            if (++n % STEP == 0L) { var a = 0.0; var b = 0.0; var p = head; for (t in 0 until TAPS) { a += re[p] * h[t]; b += im[p] * h[t]; if (++p == TAPS) p = 0 }; emit(a.toFloat(), b.toFloat()) }
        }
    }
}

/** Collects one two-minute interval at a time, aligned to the phone clock, without keeping 48 kHz audio. */
class WsprWindows(private val emit: (FloatArray, FloatArray, Long) -> Unit) {
    companion object { const val SLOT = 120_000L; const val LENGTH = 375 * 118 }
    private var re = FloatArray(LENGTH); private var im = FloatArray(LENGTH); private var at = -1; private var start = 0L
    private val mix = WsprDownmix { a, b -> if (at in 0 until LENGTH + WsprDownmix.DELAY) { val k = at - WsprDownmix.DELAY; if (k >= 0) { re[k] = a; im[k] = b }; at++
        if (at == LENGTH + WsprDownmix.DELAY) { emit(re, im, start); re = FloatArray(LENGTH); im = FloatArray(LENGTH); at = -1 } } }
    fun feed(pcm: ShortArray, endMs: Long) {
        if (pcm.isEmpty()) return
        val first = endMs - pcm.size * 1000L / 48000
        if (at >= 0) { mix.feed(pcm); return }
        val wait = Math.floorMod(-first, SLOT)
        val skip = wait * 48
        if (skip >= pcm.size) { mix.feed(pcm); return }
        mix.feed(pcm, 0, skip.toInt()); start = first + wait; at = 0; mix.feed(pcm, skip.toInt())
    }
}

/** WSPR-2 receiver: exhaustive synchronisation search, non-coherent soft symbols and a Fano sequential decoder.
 * WSPR carries no checksum, so a decode is accepted only when the re-encoded message also agrees with the received symbols.
 */
object WsprRx {
    const val RATE = 375.0
    private const val N = 256; private const val SPACING = 375.0 / 256
    /** Agreement between the received soft symbols and the re-encoded message. Noise stays below about 0.55. */
    const val MIN_QUALITY = .70
    private val sync = IntArray(162) { TxSignals.WSPR_SYNC[it] - '0' }
    private val order = IntArray(162).also { o -> var p = 0; for (i in 0..255) { val j = Integer.reverse(i) ushr 24; if (j < 162) o[p++] = j } }

    /** Whole capture at 48 kHz; the start of the transmission does not have to be known. */
    fun decodeAudio(pcm: ShortArray, progress: (Int, Int) -> Unit = { _, _ -> }): List<WsprSpot> {
        require(pcm.size >= 48000 * 105) { "WSPR are nevoie de cel puțin 111 secunde de audio" }
        val re = FloatArray(pcm.size / 128 + 8); val im = FloatArray(re.size); var n = -WsprDownmix.DELAY
        WsprDownmix { a, b -> if (n >= 0) { re[n] = a; im[n] = b }; n++ }.apply { feed(pcm); feed(ShortArray(WsprDownmix.TAPS)) }
        val out = ArrayList<WsprSpot>(); val last = (n - 375 * 100).coerceAtLeast(1); val parts = (last + 375 * 60 - 1) / (375 * 60)
        for (p in 0 until parts) { progress(p + 1, parts); val from = p * 375 * 60
            for (s in decode(re, im, from - 375, min(last, from + 375 * 60))) if (out.none { it.message == s.message && abs(it.dt - s.dt) < 3 }) out.add(s) }
        return out.sortedBy { it.audioHz }
    }

    /** [from]..[to] = accepted start of the transmission in 375 Hz samples. The nominal start is one second into the interval. */
    fun decode(reIn: FloatArray, imIn: FloatArray, from: Int = -375, to: Int = 375 * 5): List<WsprSpot> {
        val re = reIn.copyOf(); val im = imIn.copyOf(); val out = LinkedHashMap<String, WsprSpot>()
        repeat(2) { pass ->
            var fresh = 0
            for (c in candidates(re, im, from, to)) {
                if (Thread.currentThread().isInterrupted) return out.values.toList()
                val r = refine(re, im, c); val hit = attempt(re, im, r) ?: continue
                if (hit.second.message !in out || out[hit.second.message]!!.quality < hit.second.quality) { if (hit.second.message !in out) fresh++; out[hit.second.message] = hit.second }
                subtract(re, im, hit.first, hit.third)
            }
            if (pass == 0 && fresh == 0) return out.values.toList()
        }
        return out.values.sortedBy { it.audioHz }
    }

    private class Fix(val f: Double, val lag: Int, val drift: Double, val score: Double)

    private fun candidates(re: FloatArray, im: FloatArray, from: Int, to: Int): List<Fix> {
        val fft = ComplexFft(512); val hop = 128; val first = from; val end = min(re.size + N, to + 162 * N); val rows = (end - first) / hop + 1; if (rows < 1) return emptyList()
        val span = 170; val amp = Array(rows) { FloatArray(2 * span + 1) }; val a = DoubleArray(512); val b = DoubleArray(512); val w = DoubleArray(N) { sin(PI * (it + .5) / N) }
        for (r in 0 until rows) { a.fill(0.0); b.fill(0.0); val s = first + r * hop; for (i in 0 until N) { val k = s + i; if (k in re.indices) { a[i] = re[k] * w[i]; b[i] = im[k] * w[i] } }
            fft.run(a, b); for (k in -span..span) { val q = k and 511; amp[r][k + span] = sqrt(a[q] * a[q] + b[q] * b[q]).toFloat() } }
        val found = ArrayList<Fix>(); val limit = 158; val lags = max(1, (to - from) / hop + 1); val best = arrayOfNulls<Fix>(2 * limit + 1)
        // Bins are 0.73 Hz; tones are two bins apart, at -3, -1, +1 and +3 half spacings from the centre.
        for (c in -limit..limit) { var top: Fix? = null
            for (d in -4..4) { val slope = d / 2.0 / (SPACING / 2)
                for (l in 0 until lags) { var good = 0f; var all = 1e-9f
                    for (k in 0 until 162) { val r = l + 2 * k; if (r >= rows) break
                        val m = c + span + (slope * (k - 81) / 81).roundToInt(); if (m - 3 < 0 || m + 3 > 2 * span) continue
                        val x = amp[r]; val e = x[m - 3] + x[m + 1]; val o = x[m - 1] + x[m + 3]; good += if (sync[k] == 1) o - e else e - o; all += e + o }
                    val v = (good / all).toDouble(); if (top == null || v > top.score) top = Fix(c * SPACING / 2, from + l * hop, d.toDouble(), v) } }
            best[c + limit] = top }
        for (i in best.indices) { val v = best[i] ?: continue; if (v.score > .08 && (i == 0 || best[i - 1]!!.score <= v.score) && (i == best.lastIndex || best[i + 1]!!.score < v.score)) found.add(v) }
        return found.sortedByDescending { it.score }.take(120)
    }

    /** Amplitude of the four tones for every symbol. */
    private fun tones(re: FloatArray, im: FloatArray, x: Fix, out: Array<DoubleArray>): Double {
        var good = 0.0; var all = 1e-12
        for (k in 0 until 162) { val f = x.f + x.drift / 2 * (k - 81) / 81; val s = x.lag + k * N
            for (t in 0..3) { val w = -2 * PI * (f + (t - 1.5) * SPACING) / RATE; val cr = cos(w); val ci = sin(w); var pr = 1.0; var pi = 0.0; var a = 0.0; var b = 0.0
                for (i in max(0, -s) until min(N, re.size - s)) { val r = re[s + i]; val q = im[s + i]; a += r * pr - q * pi; b += r * pi + q * pr; val z = pr * cr - pi * ci; pi = pr * ci + pi * cr; pr = z }
                out[k][t] = sqrt(a * a + b * b) }
            val v = out[k][1] + out[k][3] - out[k][0] - out[k][2]; good += if (sync[k] == 1) v else -v; all += out[k].sum() }
        return good / all
    }
    private fun refine(re: FloatArray, im: FloatArray, start: Fix): Fix {
        val t = Array(162) { DoubleArray(4) }; var x = start; var v = tones(re, im, x, t)
        fun test(n: Fix) { val s = tones(re, im, n, t); if (s > v) { v = s; x = n } }
        fun lag(step: Int, count: Int) { val o = x; for (i in -count..count) if (i != 0) test(Fix(o.f, o.lag + i * step, o.drift, 0.0)) }
        fun freq(step: Double, count: Int) { val o = x; for (i in -count..count) if (i != 0) test(Fix(o.f + i * step, o.lag, o.drift, 0.0)) }
        fun drift(step: Double) { val o = x; for (i in listOf(-1, 1)) test(Fix(o.f, o.lag, o.drift + i * step, 0.0)) }
        lag(32, 2); freq(.2, 2); drift(.5); lag(8, 3); freq(.05, 3); drift(.25)
        return Fix(x.f, x.lag, x.drift, v)
    }

    private fun attempt(re: FloatArray, im: FloatArray, x: Fix): Triple<Fix, WsprSpot, IntArray>? {
        if (x.score < .10) return null
        val t = Array(162) { DoubleArray(4) }
        for (jitter in intArrayOf(0, 16, -16, 32, -32)) {
            val y = Fix(x.f, x.lag + jitter, x.drift, 0.0); tones(re, im, y, t)
            val soft = DoubleArray(162); var lift = 0.0; var power = 0.0
            for (k in 0 until 162) { soft[k] = if (sync[k] == 1) t[k][3] - t[k][1] else t[k][2] - t[k][0]; val v = t[k][1] + t[k][3] - t[k][0] - t[k][2]; lift += if (sync[k] == 1) v else -v; power += soft[k] * soft[k] }
            lift /= 162; power /= 162; if (lift <= 0 || power <= 0) continue
            val scale = 2 * lift / max(power - lift * lift, .1 * power)
            val bits = fano(DoubleArray(162) { soft[order[it]] * scale }) ?: continue
            val word = bits.take(50).fold(0L) { a, b -> (a shl 1) or b.toLong() }; val coded = encode(word); var agree = 0.0; var total = 1e-12
            for (i in 0 until 162) { val s = soft[order[i]]; agree += if (coded[i] == 1) s else -s; total += abs(s) }
            val quality = agree / total; if (quality < MIN_QUALITY) continue
            val m = message(word) ?: continue
            val symbols = IntArray(162); for (i in 0 until 162) symbols[order[i]] = sync[order[i]] + 2 * coded[i]
            var p = 0.0; var n = 1e-12; for (k in 0 until 162) for (j in 0..3) { val e = t[k][j] * t[k][j]; if (j == symbols[k]) p += e / 162 else n += e / 486 }
            val snr = 10 * log10(max(1e-3, (p - n) / n * RATE / N / 2500)); val (call, grid, dbm) = m
            return Triple(y, WsprSpot("$call${if (grid.isEmpty()) "" else " $grid"} $dbm", call, grid, dbm, snr.roundToInt(), 1500 + x.f, x.drift, y.lag / RATE - 1, quality), symbols)
        }
        return null
    }

    /** Removes a decoded signal so that weaker ones under it can be found in the second pass. */
    private fun subtract(re: FloatArray, im: FloatArray, x: Fix, symbols: IntArray) {
        val n = 162 * N; val cr = FloatArray(n); val ci = FloatArray(n); val ar = DoubleArray(n + 1); val ai = DoubleArray(n + 1); var ph = 0.0
        for (i in 0 until n) { val k = i / N; ph += 2 * PI * (x.f + x.drift / 2 * (i.toDouble() / N - 81) / 81 + (symbols[k] - 1.5) * SPACING) / RATE; if (ph > PI) ph -= 2 * PI; cr[i] = cos(ph).toFloat(); ci[i] = sin(ph).toFloat()
            val s = x.lag + i; val a = if (s in re.indices) re[s] else 0f; val b = if (s in re.indices) im[s] else 0f; ar[i + 1] = ar[i] + a * cr[i] + b * ci[i]; ai[i + 1] = ai[i] + b * cr[i] - a * ci[i] }
        val half = 180
        for (i in 0 until n) { val s = x.lag + i; if (s !in re.indices) continue; val lo = max(0, i - half); val hi = min(n, i + half); val a = (ar[hi] - ar[lo]) / (hi - lo); val b = (ai[hi] - ai[lo]) / (hi - lo)
            re[s] -= (a * cr[i] - b * ci[i]).toFloat(); im[s] -= (a * ci[i] + b * cr[i]).toFloat() }
    }

    private const val P1 = 0xF2D05351.toInt(); private const val P2 = 0xE4613C47.toInt()
    /** 162 channel bits before interleaving. */
    internal fun encode(word: Long): IntArray { val out = IntArray(162); var reg = 0; for (i in 0 until 81) { reg = (reg shl 1) or (if (i < 50) (word shr (49 - i) and 1).toInt() else 0); out[2 * i] = Integer.bitCount(reg and P1) and 1; out[2 * i + 1] = Integer.bitCount(reg and P2) and 1 }; return out }

    /** Sequential decoder for the rate 1/2, constraint length 32 code. [llr] > 0 favours a one. */
    internal fun fano(llr: DoubleArray, maxCycles: Int = 81 * 10000): IntArray? {
        fun cost(l: Double) = ((1 - ln(1 + exp(-l.coerceIn(-30.0, 30.0))) / ln(2.0) - .45) * 64).roundToInt()
        val one = IntArray(162) { cost(llr[it]) }; val zero = IntArray(162) { cost(-llr[it]) }
        val state = IntArray(82); val gamma = IntArray(82); val best = IntArray(82); val m0 = IntArray(82); val m1 = IntArray(82); val tried = IntArray(82)
        fun open(k: Int) {
            val reg = state[k] shl 1; val a = Integer.bitCount(reg and P1) and 1; val b = Integer.bitCount(reg and P2) and 1
            val x = if (a == 1) one[2 * k] else zero[2 * k]; val y = if (b == 1) one[2 * k + 1] else zero[2 * k + 1]
            // Both polynomials end in one, so a data bit of one inverts both channel bits.
            val xi = if (a == 1) zero[2 * k] else one[2 * k]; val yi = if (b == 1) zero[2 * k + 1] else one[2 * k + 1]
            val s0 = x + y; val s1 = xi + yi; tried[k] = 0
            if (k >= 50 || s0 >= s1) { best[k] = 0; m0[k] = s0; m1[k] = s1 } else { best[k] = 1; m0[k] = s1; m1[k] = s0 }
        }
        val delta = 4 * 64; var t = 0; var k = 0; open(0)
        repeat(maxCycles) {
            val next = gamma[k] + if (tried[k] == 0) m0[k] else m1[k]
            if (next >= t) {
                if (gamma[k] < t + delta) while (next >= t + delta) t += delta
                state[k + 1] = (state[k] shl 1) or (best[k] xor tried[k]); gamma[k + 1] = next; k++
                if (k == 81) return IntArray(81) { best[it] xor tried[it] }
                open(k); return@repeat
            }
            while (true) {
                if (k == 0 || gamma[k - 1] < t) { t -= delta; tried[k] = 0; break }
                k--; if (k < 50 && tried[k] == 0) { tried[k] = 1; break }
            }
        }
        return null
    }

    private const val AN = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ "
    private fun legal(dbm: Int) = dbm in 0..60 && dbm % 10 in listOf(0, 3, 7)
    /** Callsign, locator and power, or null for a bit pattern that no transmitter produces. */
    internal fun message(word: Long): Triple<String, String, Int>? {
        var n = word shr 22; val m = (word and 0x3fffff).toInt(); if (n >= 262_177_560L) return null
        val c = CharArray(6); for (i in 5 downTo 3) { c[i] = ('A' + (n % 27).toInt()).let { if (it > 'Z') ' ' else it }; n /= 27 }
        c[2] = '0' + (n % 10).toInt(); n /= 10; c[1] = AN[(n % 36).toInt()]; n /= 36; c[0] = AN.getOrNull(n.toInt()) ?: return null
        val raw = String(c); val call = raw.trim(); val type = (m and 127) - 64
        if (type < 0) { val dbm = -(type + 1); val grid = raw.substring(5) + raw.substring(0, 5); return if (legal(dbm) && Regex("[A-R]{2}[0-9]{2}[A-X]{2}").matches(grid)) Triple("<...>", grid, dbm) else null }
        if (type > 62 || ' ' in call || !call.any { it.isLetter() } || !Regex("[A-Z0-9]{1,2}[0-9][A-Z]{0,3}").matches(call)) return null
        if (type % 10 in listOf(0, 3, 7)) { val g = m shr 7; if (g >= 32400 || type > 60) return null; val lat = g % 180; val lon = 179 - g / 180
            return Triple(call, "${'A' + lon / 10}${'A' + lat / 10}${lon % 10}${lat % 10}", type) }
        val add = (type % 10).let { if (it > 7) it - 7 else if (it > 3) it - 3 else it }; val dbm = type - add; if (!legal(dbm)) return null
        val e = (m shr 7) + 32768 * (add - 1)
        if (e < 60000) { var v = e; val p = CharArray(3); for (i in 2 downTo 0) { p[i] = AN[v % 37]; v /= 37 }; val s = String(p).trimStart(); return if (v > 0 || s.isEmpty() || ' ' in s) null else Triple("$s/$call", "", dbm) }
        val s = e - 60000; return when (s) { in 0..35 -> Triple("$call/${AN[s]}", "", dbm); in 36..125 -> Triple("$call/${s - 26}", "", dbm); else -> null }
    }

    /** One line for the decoder log. [dial] and [own] add the radio frequency and the distance when known. */
    fun line(s: WsprSpot, dial: Long = 0, own: String = ""): String {
        val f = if (dial > 0) String.format(Locale.US, "%.6f MHz", (dial + s.audioHz) / 1e6) else String.format(Locale.US, "%.1f Hz", s.audioHz)
        val km = if (HamMath.validLocator(own) && HamMath.validLocator(s.grid)) runCatching { val a = HamMath.center(own); val b = HamMath.center(s.grid); " • ${AprsProtocol.distance(a.first, a.second, b.first, b.second).roundToInt()} km" }.getOrDefault("") else ""
        return String.format(Locale.US, "%s • %d dB • %s • DT %.1f s • drift %.1f Hz%s", s.message, s.snr, f, s.dt, s.drift, km)
    }
}
