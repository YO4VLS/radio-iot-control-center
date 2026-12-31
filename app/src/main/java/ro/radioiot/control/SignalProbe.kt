package ro.radioiot.control

import kotlin.math.*

enum class SignalKind(val label: String) {
    NONE("Niciun semnal peste zgomot"), CARRIER("Purtătoare fără modulație"), KEYED("Purtătoare pornită și oprită (OOK, telegrafie sau impulsuri)"),
    AM("Modulație de amplitudine (AM)"), FM("Modulație de frecvență analogică (FM)"), AFSK("FM cu două tonuri audio, 1200 și 2200 Hz"),
    FSK2("Date prin deplasare de frecvență, 2 niveluri (FSK, GFSK, GMSK)"), FSK4("Date prin deplasare de frecvență, 4 niveluri (4FSK, C4FM)"),
    CHIRP("Frecvență care urcă sau coboară continuu (chirp)"), PSK2("Date prin fază, 2 stări (BPSK)"), PSK4("Date prin fază, 4 stări (QPSK sau π/4-DQPSK)"), PSK8("Date prin fază, 8 stări (8PSK)"),
    WIDE("Emisie digitală largă, probabil cu multe purtătoare (OFDM)"), OTHER("Modulație nerecunoscută")
}

/** What was measured. Times are in milliseconds, frequencies in Hz; zero means not found. */
data class SignalReport(
    val center: Long, val width: Int, val snr: Float, val kind: SignalKind, val symbols: Int = 0, val deviation: Int = 0,
    /** Part of the time with signal, 0–1, and the usual length and repetition of the bursts. */
    val duty: Float = 1f, val burst: Float = 0f, val period: Float = 0f,
    /** The 19 kHz stereo pilot or the sub-audible tone of the sound. */
    val pilot: Boolean = false, val tone: Float = 0f)

/** Moves [offset] to zero and keeps one sample of [decimation], with a three stage averaging filter. */
internal class NarrowTap(rate: Int, offset: Double, private val decimation: Int) {
    private val step = (offset / rate * 4294967296.0).roundToLong().toInt(); private var phase = 0
    private val cs = IntArray(4096) { (cos(2 * PI * it / 4096) * 256).roundToInt() }; private val sn = IntArray(4096) { (-sin(2 * PI * it / 4096) * 256).roundToInt() }
    private val a = LongArray(12); private var count = 0; private var settle = 4; private val norm = 1.0 / (decimation.toDouble() * decimation * decimation * 32768)
    inline fun feed(b: ByteArray, out: (Double, Double) -> Unit) {
        for (k in 0 until b.size - 1 step 2) if (push((b[k].toInt() and 255) * 2 - 255, (b[k + 1].toInt() and 255) * 2 - 255)) out(re, im)
    }
    var re = 0.0; var im = 0.0
    fun push(x: Int, y: Int): Boolean {
        val t = phase ushr 20; phase += step
        a[0] += (x * cs[t] - y * sn[t]).toLong(); a[3] += (x * sn[t] + y * cs[t]).toLong(); a[1] += a[0]; a[2] += a[1]; a[4] += a[3]; a[5] += a[4]
        if (++count < decimation) return false
        count = 0
        val u1 = a[2] - a[6]; a[6] = a[2]; val u2 = u1 - a[7]; a[7] = u1; val u3 = u2 - a[8]; a[8] = u2; val v1 = a[5] - a[9]; a[9] = a[5]; val v2 = v1 - a[10]; a[10] = v1; val v3 = v2 - a[11]; a[11] = v2
        if (settle > 0) { settle--; return false }
        re = u3 * norm; im = v3 * norm; return true
    }
}

/** Listens for about three seconds around one frequency: first the whole band, then only the signal. Nothing is transmitted or stored. */
class SignalProbe(private val rate: Int, private val center: Long, private val target: Long) : AutoCloseable {
    @Volatile var report: SignalReport? = null; private set
    @Volatile var error: String? = null; private set
    @Volatile var progress = 0; private set
    val done get() = report != null || error != null
    private val worker = DecoderWorker<ByteArray>("RadioIoT-probe", 64, { error = sdrErrorText(it) }) { b, free -> (free?.takeIf { it.size == b.size } ?: ByteArray(b.size)).also { b.copyInto(it) } }
    private val size = run { var n = 1024; while (n < rate / 600 && n < 32768) n *= 2; n }
    private val fft = ComplexFft(size); private val win = DoubleArray(size) { .5 - .5 * cos(2 * PI * it / size) }; private val x = DoubleArray(size); private val y = DoubleArray(size); private val sum = DoubleArray(size)
    private var at = 0; private var seen = 0L; private var pictures = 0; private var tap: NarrowTap? = null
    private var area: Area? = null; private var fs = 0.0; private var re = DoubleArray(0); private var im = DoubleArray(0); private var n = 0
    /** Where the signal is, relative to the centre of the band; [noise] is the power of one bin. */
    internal data class Area(val low: Double, val high: Double, val noise: Double, val snr: Double)

    init { worker.use { listOf(::take) } }
    /** Called on the receiver thread. */
    fun feed(b: ByteArray) { if (!done) worker.offer(b) }
    /** Samples are missing or belong to another frequency: the measurement starts again. */
    fun reset() { if (!done) worker.use { at = 0; seen = 0; pictures = 0; sum.fill(0.0); tap = null; n = 0; listOf(::take) } }
    override fun close() = worker.close()

    private fun take(b: ByteArray) {
        if (done) return; val t = tap
        if (t != null) { t.feed(b) { p, q -> if (n < re.size) { re[n] = p; im[n] = q; n++ } }; progress = 30 + 70 * n / re.size; if (n == re.size) { report = SignalMath.study(re, im, fs, center, area!!, fs < rate * .9); worker.use(null) }; return }
        // At most about two hundred pictures, spread over 0,8 seconds.
        val gap = max(1, rate / 250 / size)
        for (k in 0 until b.size - 1 step 2) { val slot = (seen / size).toInt(); val i = (seen % size).toInt(); seen++
            if (slot % gap != 0) continue; x[i] = ((b[k].toInt() and 255) - 127.5) * win[i]; y[i] = ((b[k + 1].toInt() and 255) - 127.5) * win[i]
            if (i == size - 1) { fft.run(x, y); for (j in 0 until size) sum[j] += x[j] * x[j] + y[j] * y[j]; pictures++ } }
        progress = (30 * seen / (rate * .8)).toInt().coerceAtMost(30); if (seen < rate * .8 || pictures == 0) return
        val p = DoubleArray(size) { sum[(it + size / 2) and (size - 1)] / pictures }; val low = target < 30_000_000
        val a = SignalMath.area(p, rate.toDouble(), (target - center).toDouble(), low); if (a == null) { report = SignalReport(target, 0, 0f, SignalKind.NONE); return }
        area = a; val want = max(4 * (a.high - a.low), if (low) 8_000.0 else 25_000.0); val d = max(1, floor(rate / want).toInt()); fs = rate.toDouble() / d
        val count = min((2 * fs).toInt(), 1 shl 18); re = DoubleArray(count); im = DoubleArray(count); n = 0; tap = NarrowTap(rate, (a.low + a.high) / 2, d)
    }
}

/** The measurements themselves, on plain arrays. */
internal object SignalMath {
    /** Finds the signal nearest to [target] in the power picture [p] of a band [rate] wide, lowest frequency first. */
    fun area(p: DoubleArray, rate: Double, target: Double, narrow: Boolean): SignalProbe.Area? {
        val n = p.size; val bin = rate / n; val q = p.copyOf(); val mid = n / 2
        // The receiver has a line of its own in the centre.
        val side = (q[mid - 3] + q[mid + 3]) / 2; for (i in mid - 2..mid + 2) q[i] = min(q[i], side)
        val s = DoubleArray(n) { i -> var v = 0.0; var c = 0; for (j in max(0, i - 1)..min(n - 1, i + 1)) { v += q[j]; c++ }; v / c }
        val noise = s.copyOfRange(n / 20, n - n / 20).sorted().let { it[it.size / 8] } * 1.06; val limit = noise * 2.8
        val reach = max(3, ((if (narrow) 2_500 else 13_000) / bin).toInt()); val at = (mid + target / bin).roundToInt(); val from = (at - reach).coerceIn(1, n - 2); val to = (at + reach).coerceIn(1, n - 2)
        val top = (from..to).maxByOrNull { s[it] } ?: return null; if (s[top] < limit * 1.15) return null
        // The skirts of a very strong signal are not part of it.
        val edge = max(limit, s[top] / 2500); val hole = max(3, ((if (narrow) 300 else 3_000) / bin).toInt()); var l = top; var r = top
        var i = top; while (i > 0 && l - i <= hole) { i--; if (s[i] > edge) l = i }; i = top; while (i < n - 1 && i - r <= hole) { i++; if (s[i] > edge) r = i }
        // The part that holds 99 % of the power above the noise. A carrier counts only as much as its surroundings, or the sidebands of AM would not matter.
        val w = DoubleArray(r - l + 1) { max(0.0, q[l + it] - noise) }; val power = w.sum(); val usual = w.sorted()[w.size / 2]; if (w.size > 12) for (j in w.indices) w[j] = min(w[j], 30 * usual); val all = w.sum(); var c = 0.0; var a = 0; while (a < w.size - 1 && c + w[a] < all * .005) c += w[a++]; c = 0.0; var b = w.size - 1; while (b > a && c + w[b] < all * .005) c += w[b--]
        return SignalProbe.Area((l + a - mid - .5) * bin, (l + b - mid + .5) * bin, noise, 10 * log10(max(power / (noise * (b - a + 1)), .01)))
    }

    fun study(re0: DoubleArray, im0: DoubleArray, fs: Double, center: Long, a: SignalProbe.Area, narrowed: Boolean = true): SignalReport {
        // A finer picture of the narrow band; also shows how much of the power is one steady line.
        val fine = picture(re0, im0, 2048)
        // The filter before this weakens the edges of the band; without the correction the noise looks lower than it is.
        if (narrowed) for (i in fine.indices) { val u = (if (i < 1024) i else i - 2048) / 2048.0; if (u != 0.0) fine[i] /= (sin(PI * u) / (PI * u)).pow(6) }
        val bin = fs / 2048; val floor = fine.sorted().let { it[it.size / 6] }; val rough = a.high - a.low
        val fit = if (rough < fs * .6) area(shifted(fine), fs, 0.0, rough < 4_000)?.let { if (it.high - it.low < rough * 1.3) it else null } else null
        val middle = (a.low + a.high) / 2; val low = middle + (fit?.low ?: -rough / 2); val high = middle + (fit?.high ?: rough / 2); val width = max(high - low, bin)
        val snr = max(a.snr, fit?.snr ?: 0.0).toFloat(); val hz = center + ((low + high) / 2).roundToLong()
        fun say(k: SignalKind, symbols: Double = 0.0, deviation: Double = 0.0, b: Bursts? = null, pilot: Boolean = false, tone: Double = 0.0) =
            SignalReport(hz, width.roundToInt(), snr, k, symbols.roundToInt(), deviation.roundToInt(), b?.duty?.toFloat() ?: 1f, b?.length?.toFloat() ?: 0f, b?.period?.toFloat() ?: 0f, pilot, tone.toFloat())
        val (re, im) = channel(re0, im0, fs, (low + high) / 2 - middle, width); val pn = floor / 2048 / .375 * min(1.0, width * 1.4 / fs)
        val b = bursts(re, im, fs, width, pn)
        if (b.count >= 4 && b.duty < .97 && b.length / 1000 * width < 12) return say(SignalKind.KEYED, b = b)
        val on = b.on; val used = on.indices.filter { on[it] }.toIntArray(); if (used.size < 200) return say(if (b.count >= 2) SignalKind.KEYED else SignalKind.OTHER, b = b)
        // Envelope, with the share of the noise taken out.
        var m = 0.0; var m2 = 0.0; for (i in used) { val v = re[i] * re[i] + im[i] * im[i]; m += sqrt(v); m2 += v }; m /= used.size; m2 /= used.size; val ripple = sqrt(max(0.0, m2 - m * m - pn / 2)) / m
        val (line, share) = line(re, im, fs, width); val still = width < max(60.0, 6 * bin)
        if (share > .85 && (still || ripple < .2)) return if (b.count >= 4 && b.duty < .95) say(SignalKind.KEYED, b = b) else say(SignalKind.CARRIER, b = b)
        if (share > .25) { val (i, q) = sides(re, im, fs, line); if (i > 2.5 * q && ripple > .08) return say(SignalKind.AM, b = b) }
        if (wide(re, im, used, fs, width)) return say(SignalKind.CHIRP, b = b)
        if (ripple < .24) {
            // The edges of the bursts are not data.
            val away = (fs / width * 2.5).toInt(); val core = on.copyOf(); if (b.count > 0) for (i in 1 until on.size) if (on[i] != on[i - 1]) for (j in max(0, i - away) until min(on.size, i + away)) core[j] = false
            val f = turns(re, im, core, fs); val v = used.filter { core[it] }.map { f[it] }.sorted(); if (v.size < 100) return say(SignalKind.OTHER, b = b)
            val mid = v[v.size / 2]; val dev = (v[(v.size * .99).toInt()] - v[(v.size * .01).toInt()]) / 2; val s = sound(DoubleArray(f.size) { if (core[it]) f[it] - mid else 0.0 }, fs)
            // Two audio tones look like data to the search below, so they are examined first.
            if (width < 60_000) { val total = band(s, fs, 250.0, min(fs / 2, 6_000.0)); val one = band(s, fs, 1_050.0, 1_350.0); val two = band(s, fs, 2_050.0, 2_350.0)
                if (total > 0 && (one + two) / total > .6 && min(one, two) / total > .08) return say(SignalKind.AFSK, 1200.0, dev, b) }
            val eye = clocks(DoubleArray(f.size) { i -> if (i < 2 || i >= f.size - 1 || !core[i - 2] || !core[i + 1]) 0.0 else abs(f[i + 1] - f[i - 1]) }, core, fs, width * .03, width * 1.3).mapNotNull { eye(f, core, fs, it) }.minByOrNull { it.error }
            if (eye != null) return say(if (eye.levels == 2) SignalKind.FSK2 else SignalKind.FSK4, eye.rate, eye.reach, b)
            if (width > 60_000) return say(SignalKind.FM, deviation = dev, b = b, pilot = peak(s, fs, 18_900.0, 19_100.0).second > 25)
            val low = peak(s, fs, 66.0, 255.0); return say(SignalKind.FM, deviation = dev, b = b, tone = if (low.second > 60) low.first else 0.0)
        }
        val e = DoubleArray(re.size) { if (on[it]) re[it] * re[it] + im[it] * im[it] - m2 else 0.0 }
        val psk = clocks(e, on, fs, width * .4, width * 1.3).mapNotNull { phases(re, im, on, fs, it) }.maxByOrNull { it.third }
        if (psk != null) return say(when (psk.first) { 2 -> SignalKind.PSK2; 4 -> SignalKind.PSK4; else -> SignalKind.PSK8 }, psk.second, b = b)
        return say(if (width > 150_000 && ripple > .4) SignalKind.WIDE else SignalKind.OTHER, b = b)
    }

    private fun shifted(p: DoubleArray) = DoubleArray(p.size) { p[(it + p.size / 2) and (p.size - 1)] }
    private fun picture(re: DoubleArray, im: DoubleArray, n: Int): DoubleArray { val fft = ComplexFft(n); val s = DoubleArray(n); var c = 0; var o = 0
        while (o + n <= re.size) { val x = DoubleArray(n) { re[o + it] * (.5 - .5 * cos(2 * PI * it / n)) }; val y = DoubleArray(n) { im[o + it] * (.5 - .5 * cos(2 * PI * it / n)) }; fft.run(x, y); for (i in 0 until n) s[i] += x[i] * x[i] + y[i] * y[i]; c++; o += n }
        for (i in s.indices) s[i] /= max(c, 1).toDouble(); return s }

    /** Moves [offset] to zero and removes what is outside the signal. */
    private fun channel(re: DoubleArray, im: DoubleArray, fs: Double, offset: Double, width: Double): Pair<DoubleArray, DoubleArray> {
        val x = DoubleArray(re.size); val y = DoubleArray(re.size); val w = -2 * PI * offset / fs; for (i in re.indices) { val c = cos(w * i); val s = sin(w * i); x[i] = re[i] * c - im[i] * s; y[i] = re[i] * s + im[i] * c }
        val cut = width * .7 / fs; if (cut > .45) return x to y; val half = min(200, ceil(1.6 / cut).toInt()); val h = DoubleArray(2 * half + 1) { val t = it - half; (if (t == 0) 2 * cut else sin(2 * PI * cut * t) / (PI * t)) * (.54 + .46 * cos(PI * t / (half + 1))) }
        val g = h.sum(); val a = DoubleArray(re.size); val b = DoubleArray(re.size); for (i in half until re.size - half) { var p = 0.0; var q = 0.0; for (t in h.indices) { p += h[t] * x[i + t - half]; q += h[t] * y[i + t - half] }; a[i] = p / g; b[i] = q / g }
        return a to b }

    internal class Bursts(val on: BooleanArray, val count: Int, val duty: Double, val length: Double, val period: Double)
    private fun bursts(re: DoubleArray, im: DoubleArray, fs: Double, width: Double, pn: Double): Bursts {
        val n = re.size; val k = max(1, (fs / width * 1.2).toInt()); val p = DoubleArray(n); var s = 0.0
        for (i in 0 until n) { s += re[i] * re[i] + im[i] * im[i]; if (i >= k) s -= re[i - k] * re[i - k] + im[i - k] * im[i - k]; p[max(0, i - k / 2)] = s / k }
        val strong = p.sorted()[(n * .98).toInt()]; val limit = max(pn * 5, strong * .06); val on = BooleanArray(n); var state = false; for (i in 0 until n) { state = if (state) p[i] > limit * .5 else p[i] > limit; on[i] = state }
        // Between bursts only the noise is left; the dips of a signal with many carriers do not go that low.
        val off = on.indices.filter { !on[it] }.map { p[it] }.sorted(); if (off.isEmpty() || off[off.size / 2] > max(pn * 1.4, strong * .006)) return Bursts(BooleanArray(n) { true }, 0, 1.0, 0.0, 0.0)
        val rise = ArrayList<Int>(); val fall = ArrayList<Int>(); for (i in 1 until n) { if (on[i] && !on[i - 1]) rise += i; if (!on[i] && on[i - 1]) fall += i }
        val runs = ArrayList<Double>(); for (r in rise) fall.firstOrNull { it > r }?.let { runs += (it - r) / fs * 1000 }; val gaps = rise.zipWithNext { a, b -> (b - a) / fs * 1000 }
        return Bursts(on, runs.size, on.count { it }.toDouble() / n, if (runs.isEmpty()) 0.0 else runs.sorted()[runs.size / 2], if (gaps.isEmpty()) 0.0 else gaps.sorted()[gaps.size / 2])
    }

    /** The strongest line and its part of the power. */
    private fun line(re: DoubleArray, im: DoubleArray, fs: Double, width: Double): Pair<Double, Double> { var n = 1024; while (n * 2 <= re.size && fs / n > 12) n *= 2
        val p = picture(re, im, n); val i = p.indices.maxByOrNull { p[it] }!!; var s = 0.0; for (j in -2..2) s += p[(i + j) and (n - 1)]
        // In a narrow signal the modulation itself is inside the line, so a short piece says nothing about it.
        return (if (i < n / 2) i else i - n) * fs / n to if (width < 5 * fs / n) 1.0 else s / p.sum() }
    /** Power in step with the carrier and across it. */
    private fun sides(re: DoubleArray, im: DoubleArray, fs: Double, line: Double): Pair<Double, Double> { val k = (fs * .04).toInt(); var a = 0.0; var b = 0.0; val w = -2 * PI * line / fs; var o = 0
        while (o + k <= re.size) { val x = DoubleArray(k); val y = DoubleArray(k); var c = 0.0; var d = 0.0; for (i in 0 until k) { val u = cos(w * (o + i)); val v = sin(w * (o + i)); x[i] = re[o + i] * u - im[o + i] * v; y[i] = re[o + i] * v + im[o + i] * u; c += x[i]; d += y[i] }
            val h = hypot(c, d); if (h > 0) { c /= h; d /= h; val mean = h / k; for (i in 0 until k) { val p = x[i] * c + y[i] * d - mean; val q = y[i] * c - x[i] * d; a += p * p; b += q * q } }; o += k }
        return a to b }

    /** A steady change of frequency gives the same second difference of the phase everywhere. */
    private fun wide(re: DoubleArray, im: DoubleArray, used: IntArray, fs: Double, width: Double): Boolean { if (width < 6_000) return false; val d = (16 * fs / width).toInt(); var a = 0.0; var b = 0.0; var c = 0
        for (i in used) { if (i < d || i + d >= re.size) continue; val p = re[i + d] * re[i] + im[i + d] * im[i]; val q = im[i + d] * re[i] - re[i + d] * im[i]; val r = re[i] * re[i - d] + im[i] * im[i - d]; val s = im[i] * re[i - d] - re[i] * im[i - d]
            val u = p * r + q * s; val v = q * r - p * s; val h = hypot(u, v); if (h > 0) { a += u / h; b += v / h; c++ } }
        return c > 500 && hypot(a, b) / c > .5 }

    private fun turns(re: DoubleArray, im: DoubleArray, on: BooleanArray, fs: Double) = DoubleArray(re.size) { i -> if (i == 0 || !on[i] || !on[i - 1]) 0.0 else atan2(im[i] * re[i - 1] - re[i] * im[i - 1], re[i] * re[i - 1] + im[i] * im[i - 1]) * fs / (2 * PI) }

    private fun spectrum(v: DoubleArray, on: BooleanArray?): DoubleArray { var n = 1; while (n < v.size) n *= 2; val x = DoubleArray(n); val y = DoubleArray(n); var m = 0.0; var c = 0; for (i in v.indices) if (on == null || on[i]) { m += v[i]; c++ }; m /= max(c, 1)
        for (i in v.indices) if (on == null || on[i]) x[i] = (v[i] - m) * (.5 - .5 * cos(2 * PI * i / v.size)); ComplexFft(n).run(x, y); return DoubleArray(n / 2) { x[it] * x[it] + y[it] * y[it] } }
    /** Steady rhythms of [v] between [low] and [high], strongest first. */
    private fun clocks(v: DoubleArray, on: BooleanArray, fs: Double, low: Double, high: Double): List<Double> { val p = spectrum(v, on); val bin = fs / 2 / p.size; val from = max(3, (low / bin).toInt()); val to = min(p.size - 3, (high / bin).toInt()); if (to - from < 50) return emptyList()
        val reach = max(200, (to - from) / 12); val out = ArrayList<Pair<Double, Double>>(); val part = max(1, reach / 60)
        for (i in from..to) { if (p[i] < p[i - 1] || p[i] < p[i + 1]) continue; val near = ArrayList<Double>(); var j = max(1, i - reach); while (j < min(p.size, i + reach)) { near += p[j]; j += part }; if (p[i] < 6 * near.average()) continue
            near.sort(); val r = p[i] / max(near[near.size / 2], 1e-30); if (r > 40) { val a = ln(p[i - 1] + 1e-30); val b = ln(p[i] + 1e-30); val c = ln(p[i + 1] + 1e-30); val d = a - 2 * b + c; out += (i + if (d == 0.0) 0.0 else ((a - c) / 2 / d).coerceIn(-.5, .5)) * bin to r } }
        return out.sortedByDescending { it.second }.take(8).map { it.first } }

    internal class Eye(val rate: Double, val levels: Int, val reach: Double, val error: Double)
    /** Reads the frequency once per symbol; data gives two or four separate values, speech does not. */
    private fun eye(f: DoubleArray, on: BooleanArray, fs: Double, rate: Double): Eye? { val t = fs / rate; if (t < 2.2) return null; val near = (t * .12).toInt(); var best: Eye? = null
        for (ph in 0 until 12) { val v = ArrayList<Double>(); var k = 0; while (v.size < 4000) { val i = ((k + ph / 12.0) * t).roundToInt(); k++; if (i + near + 2 >= f.size) break; if (i - near < 1 || !on[i - near] || !on[min(on.size - 1, i + near + 1)] || !on[max(0, i - (t * .8).toInt())]) continue; var s = 0.0; for (j in i - near..i + near) s += f[j]; v += s / (2 * near + 1) }
            if (v.size < 60) return null; v.sort()
            for (l in intArrayOf(2, 4)) { val e = groups(v, l) ?: continue; if (best == null || e.second * (if (l == 4) 1.15 else 1.0) < best!!.error) best = Eye(rate, l, e.first, e.second * if (l == 4) 1.15 else 1.0) } }
        return best?.takeIf { it.error < if (it.levels == 2) .4 else .48 } }
    private fun groups(v: List<Double>, l: Int): Pair<Double, Double>? { val a = v[(v.size * .04).toInt()]; val b = v[(v.size * .96).toInt()]; if (b - a < 1e-9) return null; val c = DoubleArray(l) { a + (b - a) * it / (l - 1) }; var err = 0.0; val n = IntArray(l)
        repeat(8) { val s = DoubleArray(l); n.fill(0); err = 0.0; for (x in v) { var g = 0; for (j in 1 until l) if (abs(x - c[j]) < abs(x - c[g])) g = j; s[g] += x; n[g]++; err += (x - c[g]) * (x - c[g]) }; for (j in 0 until l) if (n[j] > 0) c[j] = s[j] / n[j] }
        if (n.any { it < v.size * (if (l == 2) .15 else .07) }) return null; val d = (1 until l).map { c[it] - c[it - 1] }; if (d.max() > 1.7 * d.min()) return null
        return (c[l - 1] - c[0]) / 2 to sqrt(err / v.size) / (d.average() / 2) }

    /** Number of phases, symbol rate and how clearly the phase steps repeat. */
    private fun phases(re: DoubleArray, im: DoubleArray, on: BooleanArray, fs: Double, rate: Double): Triple<Int, Double, Double>? { val t = fs / rate; if (t < 1.5) return null; var best: Triple<Int, Double, Double>? = null
        fun at(v: DoubleArray, x: Double): Double { val i = x.toInt(); return v[i] + (v[i + 1] - v[i]) * (x - i) }
        for (ph in 0 until 12) { val c = DoubleArray(9); val s = DoubleArray(9); var n = 0; var k = 1
            while (n < 6000) { val x = (k + ph / 12.0) * t; k++; if (x + 2 >= re.size) break; if (!on[x.toInt()] || !on[(x - t).toInt()]) continue; val a = at(re, x); val b = at(im, x); val p = at(re, x - t); val q = at(im, x - t); val d = atan2(b * p - a * q, a * p + b * q); for (m in intArrayOf(2, 4, 8)) { c[m] += cos(m * d); s[m] += sin(m * d) }; n++ }
            if (n < 100) return null; val r = { m: Int -> hypot(c[m], s[m]) / n }; val sure = 5 / sqrt(n.toDouble())
            val found = when { r(2) > max(.35, sure) -> 2 to r(2); r(4) > max(.2, sure) -> 4 to r(4); r(8) > max(.16, sure) -> 8 to r(8); else -> continue }
            if (best == null || found.first <= best!!.first && found.second > best!!.third) best = Triple(found.first, rate, found.second) }
        return best }

    private fun sound(f: DoubleArray, fs: Double): DoubleArray { val n = f.size; val p = spectrum(f, null); return p.also { require(n > 0 && fs > 0) } }
    private fun band(p: DoubleArray, fs: Double, low: Double, high: Double): Double { val bin = fs / 2 / p.size; var s = 0.0; for (i in (low / bin).toInt()..min(p.size - 1, (high / bin).toInt())) s += p[i]; return s }
    /** The highest line between two frequencies and how much it stands above the rest. */
    private fun peak(p: DoubleArray, fs: Double, low: Double, high: Double): Pair<Double, Double> { val bin = fs / 2 / p.size; val a = max(1, (low / bin).toInt()); val b = min(p.size - 1, (high / bin).toInt()); if (b - a < 8) return 0.0 to 0.0; val i = (a..b).maxByOrNull { p[it] }!!; return i * bin to p[i] / max(p.copyOfRange(a, b + 1).average(), 1e-30) * 1.0 }
}
