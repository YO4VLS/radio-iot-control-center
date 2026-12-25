package ro.radioiot.control

import kotlin.math.*

/** Morse characters used for reception; prosigns that have no printable sign are written between angle brackets. */
object MorseTable {
    val codes: Map<String, String> = TextRadioDecoders.morse + mapOf("-...-" to "=", ".-.-." to "+", "-....-" to "-", ".--.-." to "@", "-.--." to "(", "-.--.-" to ")", ".----." to "'", ".-..-." to "\"",
        "---..." to ":", "-.-.-." to ";", "...-.-" to "<SK>", ".-..." to "<AS>", "...-." to "<VE>", "-.-.-" to "<KA>", "........" to "<ERR>", "...---..." to "<SOS>")
}

/** Continuous Morse receiver for 48 kHz audio. It finds the tone and the speed by itself; both can also be fixed.
 * Durations wait in a short list until the speed is known, so the first letters are not lost. */
class CwDecoder(private val fixedTone: Double? = null, private val fixedWpm: Double? = null, private val emit: (String) -> Unit) {
    companion object { private const val RATE = 6000; private const val STEP = 12; private const val FFT = 512; private const val HOP = 256; const val LOW = 300.0; const val HIGH = 1300.0 }
    var tone = fixedTone ?: 0.0; private set
    /** Estimated speed; 0 until enough elements were heard. */
    var wpm = fixedWpm ?: 0.0; private set
    private var dot = fixedWpm?.let { 1200 / it } ?: 0.0

    private var acc = 0.0; private var accN = 0
    private val ring = DoubleArray(FFT); private var ringAt = 0; private var ringN = 0; private var hop = 0
    private val mean = DoubleArray(FFT / 2); private var frames = 0; private var rival = 0; private var rivalFrames = 0
    private val waiting = ArrayList<Double>()
    private var phase = 0.0; private var si = 0.0; private var sq = 0.0; private var sn = 0
    private val hi = DoubleArray(64); private val hq = DoubleArray(64); private var at = 0L
    private var peak = 0.0; private var floor = 0.0; private var on = false; private var warm = 0; private var since = 0L; private var dirty = false
    /** Positive for tone, negative for silence, milliseconds. */
    private val pending = ArrayList<Double>(); private val history = ArrayDeque<Double>()
    private val code = StringBuilder(); private var spaced = true; private var idle = true

    fun feed(pcm: ShortArray) { for (s in pcm) { acc += s; if (++accN == 8) { sample(acc / 262144); acc = 0.0; accN = 0 } } }
    fun finish() { if (tone == 0.0) { search(true); if (tone == 0.0) return }; close(); decode(true); letter(); space() }

    private fun sample(x: Double) {
        if (fixedTone == null) {
            ring[ringAt] = x; ringAt = (ringAt + 1) % FFT; ringN = min(FFT, ringN + 1)
            if (++hop >= HOP && ringN == FFT) { hop = 0; spectrum(); search(false) }
            if (tone == 0.0) { waiting += x; if (waiting.size > RATE * 8) waiting.subList(0, RATE).clear(); return }
        }
        mix(x)
    }
    private fun spectrum() {
        val re = DoubleArray(FFT) { ring[(ringAt + it) % FFT] * (.5 - .5 * cos(2 * PI * it / FFT)) }; val im = DoubleArray(FFT)
        var j = 0; for (i in 1 until FFT) { var b = FFT shr 1; while (j and b != 0) { j = j xor b; b = b shr 1 }; j = j xor b; if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t } }
        var len = 2
        while (len <= FFT) { val a = -2 * PI / len; for (i in 0 until FFT step len) for (k in 0 until len / 2) { val c = cos(a * k); val s = sin(a * k); val u = i + k; val v = u + len / 2
            val xr = re[v] * c - im[v] * s; val xi = re[v] * s + im[v] * c; re[v] = re[u] - xr; im[v] = im[u] - xi; re[u] += xr; im[u] += xi }; len = len shl 1 }
        frames++; val k = max(1.0 / frames, .02); for (i in mean.indices) mean[i] += k * (re[i] * re[i] + im[i] * im[i] - mean[i])
    }
    private fun search(last: Boolean) {
        if (frames < (if (last) 4 else 24)) return
        val lo = (LOW * FFT / RATE).toInt(); val up = (HIGH * FFT / RATE).toInt(); val best = (lo..up).maxByOrNull { mean[it] } ?: return
        val quiet = (lo..up).map { mean[it] }.sorted()[(up - lo) / 3]; if (mean[best] < 1e-9 || mean[best] < quiet * 6) return
        val a = sqrt(mean[best - 1]); val b = sqrt(mean[best]); val c = sqrt(mean[best + 1]); val hz = (best + .5 * (a - c) / (a - 2 * b + c).let { if (abs(it) < 1e-12) -1.0 else it }.let { it }) * RATE / FFT
        if (tone == 0.0) { tone = hz; val w = waiting.toList(); waiting.clear(); w.forEach(::mix); return }
        if (abs(hz - tone) <= 18) { tone += .1 * (hz - tone); rivalFrames = 0; return }
        // Another station is followed only after it stays clearly stronger for about three seconds.
        val own = mean[(tone * FFT / RATE).roundToInt().coerceIn(1, mean.size - 1)]
        if (mean[best] > own * 4 && abs(best - rival) <= 1) { if (++rivalFrames > 70) { close(); decode(true); letter(); space(); tone = hz; peak = 0.0; floor = 0.0; warm = 0; history.clear(); if (fixedWpm == null) { dot = 0.0; wpm = 0.0 }; rivalFrames = 0 } } else rivalFrames = 0
        rival = best
    }
    private fun mix(x: Double) {
        phase += 2 * PI * tone / RATE; if (phase > PI) phase -= 2 * PI
        si += x * cos(phase); sq -= x * sin(phase)
        if (++sn == STEP) { hi[(at % 64).toInt()] = si / STEP; hq[(at % 64).toInt()] = sq / STEP; at++; si = 0.0; sq = 0.0; sn = 0; envelope() }
    }
    /** One value every 2 ms, averaged over a good part of a dot, which is the matched filter for keyed carriers. */
    private fun envelope() {
        val n = (if (dot > 0) dot * .7 / 2 else 11.0).roundToInt().coerceIn(6, 60); var a = 0.0; var b = 0.0
        for (k in 1..n) { val i = Math.floorMod(at - k, 64L).toInt(); a += hi[i]; b += hq[i] }; val e = hypot(a, b) / n
        // The first moments only measure the noise, otherwise its first ripple would look like a key press.
        if (warm < 64) { warm++; floor += (e - floor) / warm; peak = max(peak, floor); since = at; return }
        if (on) peak += (e - peak) * .02 else if (e > peak) peak += (e - peak) * .12 else peak += (floor - peak) * .0003
        if (e < floor) floor += (e - floor) * .03 else if (!on) floor += (e - floor) * .012 else floor += (e - floor) * .0002
        val mid = floor + (peak - floor) * (if (on) .44 else .54); val good = peak > floor * 3.2 && peak > 2e-5
        val now = good && e > mid
        if (now != on) { edge(); on = now } else if (!on && !idle) { val ms = (at - since) * 2.0; if (ms > max(1000.0, dot * 9)) { edge(); decode(true); letter(); space(); idle = true } }
    }
    private fun edge() { val ms = (at - since) * 2.0; since = at; if (!on && idle) { idle = false; pending.clear(); return }; idle = false; push(if (on) ms else -ms) }
    private fun close() { if (!idle) edge() }
    private fun push(v: Double) {
        // A gap or a click much shorter than a dot belongs to its neighbours.
        val tiny = if (dot > 0) dot * .38 else 12.0
        if (abs(v) < tiny && pending.isNotEmpty()) { pending[pending.size - 1] += if (pending.last() > 0) abs(v) else -abs(v); dirty = true; return }
        if (dirty && pending.isNotEmpty() && (pending.last() > 0) == (v > 0)) pending[pending.size - 1] += v else pending += v
        dirty = false; decode(false)
    }
    private fun decode(all: Boolean) {
        val ready = if (all) pending.size else pending.size - 1
        if (dot == 0.0 && !all && pending.count { it > 0 } < 9) return
        if (ready <= 0) return
        for (i in 0 until ready) { history += pending[i]; while (history.size > 70) history.removeFirst() }
        if (fixedWpm == null) speed(); if (dot == 0.0) { if (all) repeat(ready) { pending.removeAt(0) }; return }
        for (i in 0 until ready) { val v = pending[i] / dot
            if (v > 0) { if (v >= .4) { code.append(if (v < 1.9) '.' else '-'); if (code.length > 9) code.clear() } }
            else if (v < -2.0) { letter(); if (v < -4.9) space() } }
        repeat(ready) { pending.removeAt(0) }
    }
    /** The dot length that explains the recent marks (1 or 3 units) and gaps (1, 3 or 7 units) best. */
    private fun speed() {
        val marks = history.filter { it > 0 }; if (marks.size < 3) return; val gaps = history.filter { it < 0 }.map { -it }; val old = dot; var best = Double.MAX_VALUE; var found = 0.0
        fun off(v: Double, d: Double, vararg n: Int) = min(.35, n.minOf { val l = ln(v / (d * it)); l * l })
        var d = 24.0
        while (d < 260) { var c = 0.0; for (m in marks) c += off(m, d, 1, 3); for (g in gaps) c += if (g > d * 8) .02 else .8 * off(g, d, 1, 3, 7)
            // Without any short element the dot length is only known from the gaps.
            c /= history.size; if (marks.none { it < d * 1.9 }) c += .012; if (old > 0) c += .01 * ln(d / old).pow(2)
            if (c < best) { best = c; found = d }; d *= 1.02 }
        if (best > .16) return
        dot = if (old > 0 && abs(ln(found / old)) < .3) old + .5 * (found - old) else found; wpm = 1200 / dot
    }
    private fun letter() { if (code.isEmpty()) return; emit(MorseTable.codes[code.toString()] ?: "?"); code.clear(); spaced = false }
    private fun space() { if (!spaced) { emit(" "); spaced = true } }

    fun status() = if (tone == 0.0) "Caut un ton Morse între ${LOW.toInt()} și ${HIGH.toInt()} Hz" else "Ton ${tone.roundToInt()} Hz" + if (wpm > 0) " • ${wpm.roundToInt()} cuvinte pe minut" else " • măsor viteza"
    object All {
        /** Decodes a finished recording; noise alone gives an empty text. */
        fun text(pcm: ShortArray, tone: Double? = null, wpm: Double? = null): Pair<String, CwDecoder> { 
            fun run(t: Double?, w: Double?): Pair<String, CwDecoder> { val b = StringBuilder(); val d = CwDecoder(t, w) { b.append(it) }; d.feed(pcm); d.finish(); return clean(b.toString()) to d }
            val first = run(tone, wpm); val d = first.second; if (wpm != null || d.wpm == 0.0) return first
            // Once tone and speed are known, the beginning of the recording is read again with them.
            val again = run(d.tone, d.wpm); return if (again.first.isEmpty()) first else again }
        /** Single E, T and unknown signs scattered through noise carry no information. */
        fun clean(s: String): String { val t = s.trim(); val l = t.filter { it.isLetterOrDigit() || it == '?' }; return if (l.length < 3 && l.all { it in "ETI?" } || l.length >= 3 && l.count { it in "ETI?" } > l.length * .85) "" else t }
    }
}
