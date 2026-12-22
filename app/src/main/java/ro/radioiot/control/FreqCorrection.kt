package ro.radioiot.control

import kotlin.math.*

/** Reference oscillator error. Positive PPM = the oscillator runs fast, the same convention as RTL-SDR software. */
object FreqCorrection {
    const val LIMIT = 100.0
    /** Frequency to request so that the hardware lands on [hz]. */
    fun command(hz: Long, ppm: Double): Long { require(ppm.isFinite() && abs(ppm) <= LIMIT) { "Corecția PPM trebuie să fie între -100 și 100" }; return Math.round(hz / (1 + ppm / 1e6)) }
    fun parse(s: String): Double? = s.trim().replace(',', '.').ifEmpty { "0" }.toDoubleOrNull()?.takeIf { it.isFinite() && abs(it) <= LIMIT }
    /** Total error when a signal of exactly [reference] Hz appears at [measured] with [center] tuned and [current] already applied.
     * Tuning and sampling use the same oscillator, so both effects are included. */
    fun solve(reference: Double, center: Double, measured: Double, current: Double): Double =
        (reference / ((measured - center) + center / (1 + current / 1e6)) - 1) * 1e6
}

/** Measures the frequency of the strongest steady carrier near a known reference, from raw unsigned I/Q. */
class FrequencyMeter(private val rate: Int, private val center: Long, val reference: Long) {
    companion object {
        const val ROUNDS = 4
        fun span(hz: Long) = (hz * 60e-6).coerceIn(600.0, 60000.0)
        fun refusal(rate: Int, center: Long, hz: Long): String? { val off = abs(hz - center); return when {
            off > rate * .42 -> "Referința nu este în banda captată. Pornește recepția pe frecvența ei."
            off < span(hz) * 1.2 -> "Referința este prea aproape de centrul benzii, unde receptorul are un semnal propriu. Pornește recepția în modul AM sau USB, nu Spectru."
            else -> null } }
    }
    init { refusal(rate, center, reference)?.let { error(it) } }
    private val span = span(reference)
    private val decimation = max(1, floor(rate / (4 * span)).toInt()); private val fs = rate.toDouble() / decimation
    private val size = run { var n = 4096; while (n < fs * 1.5) n *= 2; n }
    private val step = ((reference - center).toDouble() / rate * 4294967296.0).roundToLong().toInt(); private var phase = 0
    private val cs = IntArray(4096) { (cos(2 * PI * it / 4096) * 256).roundToInt() }; private val sn = IntArray(4096) { (-sin(2 * PI * it / 4096) * 256).roundToInt() }
    private var i1 = 0L; private var i2 = 0L; private var i3 = 0L; private var q1 = 0L; private var q2 = 0L; private var q3 = 0L
    private var a1 = 0L; private var a2 = 0L; private var a3 = 0L; private var b1 = 0L; private var b2 = 0L; private var b3 = 0L; private var count = 0; private var settle = 4
    private val re = DoubleArray(size); private val im = DoubleArray(size); private var at = 0
    private val fft = ComplexFft(size); private val norm = 1.0 / (decimation.toDouble() * decimation * decimation * 32768)
    @Volatile var results = emptyList<Double>(); private set
    /** Peak over median noise of the last round, dB. */
    @Volatile var snr = 0.0; private set
    @Volatile var weak = 0; private set
    val done get() = results.size >= ROUNDS
    fun reset() { at = 0; settle = 4; count = 0; i1 = 0; i2 = 0; i3 = 0; q1 = 0; q2 = 0; q3 = 0; a1 = 0; a2 = 0; a3 = 0; b1 = 0; b2 = 0; b3 = 0 }
    fun feed(bytes: ByteArray) {
        if (done) return
        for (k in 0 until bytes.size - 1 step 2) {
            val x = (bytes[k].toInt() and 255) * 2 - 255; val y = (bytes[k + 1].toInt() and 255) * 2 - 255; val t = phase ushr 20; phase += step
            i1 += (x * cs[t] - y * sn[t]).toLong(); q1 += (x * sn[t] + y * cs[t]).toLong(); i2 += i1; i3 += i2; q2 += q1; q3 += q2
            if (++count < decimation) continue
            count = 0
            val u1 = i3 - a1; a1 = i3; val u2 = u1 - a2; a2 = u1; val u3 = u2 - a3; a3 = u2; val v1 = q3 - b1; b1 = q3; val v2 = v1 - b2; b2 = v1; val v3 = v2 - b3; b3 = v2
            if (settle > 0) { settle--; continue }
            re[at] = u3 * norm; im[at] = v3 * norm; if (++at == size) { at = 0; measure(); if (done) return }
        }
    }
    private fun measure() {
        for (i in 0 until size) { val w = .5 - .5 * cos(2 * PI * i / size); re[i] *= w; im[i] *= w }
        fft.run(re, im); val reach = min(size / 2 - 2, (span / fs * size).toInt()); val p = DoubleArray(2 * reach + 3) { val q = (it - reach - 1) and (size - 1); re[q] * re[q] + im[q] * im[q] + 1e-30 }
        var best = 1; for (i in 1 until p.size - 1) if (p[i] > p[best]) best = i
        snr = 10 * log10(p[best] / p.sorted()[p.size / 2]); if (snr < 20) { weak++; return }
        val l = ln(p[best - 1]); val c = ln(p[best]); val r = ln(p[best + 1]); val d = l - 2 * c + r; val shift = if (d == 0.0) 0.0 else ((l - r) / 2 / d).coerceIn(-.5, .5)
        results = results + (reference + (best - reach - 1 + shift) * fs / size)
    }
    fun spread() = results.let { if (it.isEmpty()) 0.0 else it.max() - it.min() }
    /** Median, which ignores one disturbed round. */
    fun measured() = results.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
    fun steady() = spread() <= max(3.0, reference * .3e-6)
}
