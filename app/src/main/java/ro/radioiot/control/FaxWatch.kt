package ro.radioiot.control

import kotlin.math.*

/** A received chart, one byte for each point; [rows] grows while it is received. */
class FaxImage(val width: Int, val lpm: Int, val ioc: Int) { var pixels = ByteArray(width * 400); private set; @Volatile var rows = 0; var whole = false
    fun line(l: ByteArray) { if ((rows + 1) * width > pixels.size) pixels = pixels.copyOf(pixels.size * 2); l.copyInto(pixels, rows * width); rows++ }
    /** Turns the picture around its vertical axis, like a cylinder; used when the edge is not at the edge. */
    fun roll(by: Int): FaxImage { val o = FaxImage(width, lpm, ioc); val l = ByteArray(width); for (r in 0 until rows) { for (x in 0 until width) l[x] = pixels[r * width + Math.floorMod(x + by, width)]; o.line(l) }; o.whole = whole; return o } }

/** Finds weather charts in a continuous sound: start tone, phasing lines, picture, stop tone. Black is 1500 Hz and white 2300 Hz. */
class FaxWatch(private val done: (FaxImage) -> Unit) {
    enum class State(val label: String) { WAIT("Aștept o hartă"), PHASE("Hartă găsită, caut marginea"), PICTURE("Primesc harta") }
    companion object { const val RATE = 8000; private const val CUT = 6; private const val TAPS = 64; private const val RING = 1 shl 15; private const val MASK = RING - 1; const val MAX_ROWS = 3200
        private val taps = DoubleArray(TAPS) { i -> val x = i - (TAPS - 1) / 2.0; 2 * 1300.0 / 48000 * (sin(2 * PI * 1300 / 48000 * x) / (2 * PI * 1300 / 48000 * x)) * (.54 - .46 * cos(2 * PI * i / (TAPS - 1))) } }
    @Volatile var state = State.WAIT; private set
    @Volatile var image: FaxImage? = null; private set
    private val hr = DoubleArray(TAPS); private val hi = DoubleArray(TAPS); private var n = 0L; private var phase = 0.0; private var lr = 0.0; private var li = 0.0
    /** Products of neighbours: their angle is the frequency, their size tells how much it can be trusted. */
    private val pr = DoubleArray(RING); private val pi = DoubleArray(RING); private val v = DoubleArray(RING); private var t = 0L
    private var starts = 0; private var stops = 0; private var ioc = 576; private var since = 0L
    private var smooth = 0.0; private var high = false; private var edge = 0L; private val pulses = arrayOf(ArrayList<Double>(), ArrayList<Double>()); private var side = 0
    private var origin = 0.0; private var period = 0.0; private var line = 0L; private var row = ByteArray(0)

    fun feed(pcm: ShortArray) { val w = 2 * PI * 1900 / 48000
        for (s in pcm) { val k = (n % TAPS).toInt(); hr[k] = s * cos(phase); hi[k] = -s * sin(phase); phase += w; if (phase > 2 * PI) phase -= 2 * PI; n++
            if (n % CUT == 0L) { var r = 0.0; var i = 0.0; for (j in 0 until TAPS) { val q = ((n + j) % TAPS).toInt(); r += hr[q] * taps[j]; i += hi[q] * taps[j] }; sample(r, i) } } }
    private fun sample(r: Double, i: Double) { val k = (t and MASK.toLong()).toInt(); pr[k] = r * lr + i * li; pi[k] = i * lr - r * li; lr = r; li = i
        v[k] = (atan2(pi[k], pr[k]) * RATE / (2 * PI) / 800 + .5).coerceIn(-.25, 1.25); t++
        smooth += (v[k] - v[((t - 1 - 80) and MASK.toLong()).toInt()]) / 80; if (t % 2000 == 0L) tones(); if (state != State.PICTURE) pulse() else picture() }
    /** Share of the brightness change that is at one rhythm; 1 means nothing else. */
    private fun share(f: Double): Double { val m = 4000; var mean = 0.0; for (j in 1..m) mean += v[((t - j) and MASK.toLong()).toInt()]; mean /= m; var a = 0.0; var b = 0.0; var e = 0.0; val w = 2 * PI * f / RATE
        for (j in 1..m) { val x = v[((t - j) and MASK.toLong()).toInt()] - mean; a += x * cos(w * j); b += x * sin(w * j); e += x * x }; return if (e < m * .002) 0.0 else 2 * (a * a + b * b) / (m * e) }
    private fun tones() { if (t < 4000) return; val a = share(300.0); val b = share(675.0); val best = max(a, b)
        starts = if (best > .35) starts + 1 else 0; stops = if (share(450.0) > .35) stops + 1 else 0
        if (starts >= 3) { finish(true); ioc = if (a > b) 576 else 288; state = State.PHASE; since = t; clear() }
        else if (stops >= 4 && state == State.PICTURE) { image?.let { it.rows.let { r -> trim = min(r, (1.5 * it.lpm / 60).roundToInt()) } }; finish(true) }
        if (state == State.PHASE && t - since > 75L * RATE) state = State.WAIT }
    private var trim = 0
    private fun clear() { pulses[0].clear(); pulses[1].clear() }
    private fun pulse() { val now = if (high) smooth > .4 else smooth > .6
        if (now != high) { val width = t - edge; val k = if (high) 1 else 0; if (width in RATE / 120..RATE * 3 / 40) { pulses[k] += (t + edge) / 2.0 - 40; if (pulses[k].size > 200) pulses[k].removeAt(0) }; high = now; edge = t }
        if (t % 400 == 0L) for (k in 0..1) { val p = pulses[k]; if (p.size < 9) continue; val (beat, good) = beat(p.takeLast(12)) ?: continue
            // The lines without a picture are over when the short mark is missing three times.
            if (t - good.last() > beat * 2.7) { begin(p, beat, good.last()); return } else if (state == State.WAIT) { state = State.PHASE; since = t; ioc = 576 } } }
    /** Places of the marks that agree with one line length; a click or a mark cut by the picture is left out. */
    private fun fits(p: List<Double>, a: Double, b: Double) = p.filter { val k = (it - a) / b; abs(k - k.roundToInt()) * b < RATE * .004 }
    private fun beat(p: List<Double>): Pair<Double, List<Double>>? { for (l in intArrayOf(60, 90, 120, 240)) { val b = RATE * 60.0 / l; val good = p.map { fits(p, it, b) }.maxByOrNull { it.size }!!; if (good.size >= 9 && good.size >= p.size * 3 / 4 && good.last() - good.first() < b * good.size * 1.5) return b to good }; return null }
    private fun begin(all: List<Double>, beat: Double, last: Double) { val good = fits(all, last, beat); var from = good.size - 1; while (from > 0 && good[from] - good[from - 1] < beat * 3.4) from--
        val p = good.subList(from, good.size).filter { it <= last }; val k = p.map { ((it - last) / beat).roundToInt().toDouble() }; val mk = k.average(); val mp = p.average(); var top = 0.0; var low = 0.0; for (i in p.indices) { top += (k[i] - mk) * (p[i] - mp); low += (k[i] - mk).pow(2) }
        // The clocks of the station and of the receiver differ a little; enough marks measure it and the picture is not slanted.
        val exact = top / low; period = if (p.size >= 20 && abs(exact / beat - 1) < 3e-4) exact else beat; origin = mp - mk * period + period; start((RATE * 60 / beat).roundToInt()) }
    private fun start(lpm: Int) { image = FaxImage((PI * ioc).roundToInt(), lpm, ioc).also { row = ByteArray(it.width) }; line = 0; trim = 0; state = State.PICTURE; clear() }
    /** The beginning was missed: the picture starts here, with the usual speed, and its edge is found by hand. */
    fun now() { if (state == State.PICTURE) return; ioc = 576; period = RATE * .5; origin = t.toDouble(); start(120) }
    private fun picture() { val f = image ?: return; if (t < origin + period * (line + 1) + 2) return
        val from = origin + period * line; for (x in row.indices) { val a = (from + period * x / row.size).toLong(); val b = max(a + 1, (from + period * (x + 1) / row.size).toLong()); var r = 0.0; var i = 0.0; for (j in a until b) { val k = (j and MASK.toLong()).toInt(); r += pr[k]; i += pi[k] }
            row[x] = ((atan2(i, r) * RATE / (2 * PI) / 800 + .5) * 255).roundToInt().coerceIn(0, 255).toByte() }
        f.line(row); line++; if (f.rows >= MAX_ROWS) finish(true) }
    fun finish(whole: Boolean = false) { val f = image; image = null; state = State.WAIT; clear(); if (f == null) return; f.rows -= min(trim, f.rows); f.whole = whole; if (f.rows >= 40) done(f) }
}
