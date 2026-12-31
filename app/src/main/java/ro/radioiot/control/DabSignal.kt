package ro.radioiot.control

import kotlin.math.*

/** Constants of DAB transmission mode I, from ETSI EN 300 401. Everything is counted at 2.048 million samples a second. */
internal object DabMode {
    const val RATE = 2_048_000
    const val CARRIERS = 1536
    const val USEFUL = 2048
    const val GUARD = 504
    const val SYMBOL = USEFUL + GUARD
    const val NULL = 2656
    const val FRAME = 196_608
    // Clause 14.3.2: for each group of 32 carriers, the row of the h table and the added quarter turns.
    private const val ROWS = "012301230123012301230123" + "032103210321032103210321"
    private const val TURNS = "120132232123123322211312" + "311122102233021333303011"
    private val h = arrayOf("0200001120002211", "0323013021232330", "0002021322022013", "0121033223212132")
    private val phase: IntArray = IntArray(CARRIERS + 1).also { p ->
        for (k in -768..768) { if (k == 0) continue; val at = if (k < 0) k + 768 else k + 767; val g = at / 32; p[k + 768] = (h[ROWS[g] - '0'][at % 32 % 16] - '0' + (TURNS[g] - '0')) and 3 }
    }
    /** Quarter turns of the phase reference symbol on carrier [k], −768…768 without 0. */
    fun reference(k: Int) = phase[k + 768]
    /** Clause 14.6: the carrier on which each pair of bits travels. */
    val carrier: IntArray = IntArray(CARRIERS).also { out -> var v = 0; var n = 0; for (i in 0 until USEFUL) { if (v in 256..1792 && v != 1024) out[n++] = v - 1024; v = (13 * v + 511) and 2047 } }
    /** Clause 10: the sequence that spreads the energy, 768 bits for a third of the information. */
    val spread: ByteArray = ByteArray(768).also { out -> var r = 0x1ff; for (i in out.indices) { val b = (r shr 8 xor (r shr 4)) and 1; out[i] = b.toByte(); r = (r shl 1 or b) and 0x1ff } }
    /** Clause 11.2: which of the 3096 bits of the mother code are transmitted, 2304 of them. */
    val sent: BooleanArray = BooleanArray(3096) { i -> if (i >= 3072) i % 4 < 2 else if (i < 21 * 128) i % 4 < 3 else i % 32 < 30 && i % 4 < 3 }
    /** Generators 133, 171, 145 and 133 (octal) with the newest bit first. */
    val generators = intArrayOf(91, 121, 101, 91)
    fun crc(b: ByteArray, from: Int, count: Int): Int { var c = 0xffff
        for (i in from until from + count) { c = c xor ((b[i].toInt() and 255) shl 8); repeat(8) { c = if (c and 0x8000 != 0) (c shl 1 xor 0x1021) and 0xffff else (c shl 1) and 0xffff } }
        return c xor 0xffff }
}

/** Viterbi decoder for the information channel: 2304 soft values, positive for 0, to 768 bits. */
internal class DabViterbi {
    private val steps = 774
    private val signs = Array(4) { g -> BooleanArray(128) { Integer.bitCount(it and DabMode.generators[g]) and 1 == 1 } }
    private val from = Array(steps) { ByteArray(64) }
    fun run(soft: FloatArray, at: Int): ByteArray {
        var cost = FloatArray(64) { if (it == 0) 0f else -1e9f }; var next = FloatArray(64); var p = at; val v = FloatArray(4); val gain = FloatArray(128)
        for (t in 0 until steps) {
            for (j in 0..3) v[j] = if (DabMode.sent[t * 4 + j]) soft[p++] else 0f
            for (r in 0 until 128) { var m = 0f; for (j in 0..3) m += if (signs[j][r]) -v[j] else v[j]; gain[r] = m }
            val back = from[t]
            for (n in 0 until 64) { val r = n shl 1; val a = cost[r and 63] + gain[r]; val b = cost[(r or 1) and 63] + gain[r or 1]
                if (a >= b) { next[n] = a; back[n] = 0 } else { next[n] = b; back[n] = 1 } }
            val x = cost; cost = next; next = x
        }
        val out = ByteArray(768); var s = 0
        for (t in steps - 1 downTo 0) { if (t < 768) out[t] = (s shr 5).toByte(); s = ((s shl 1) and 63) or from[t][s].toInt() }
        return out
    }
}

data class DabState(
    /** Attempts to find the frame and frames received. */
    val tries: Int, val frames: Int, val locked: Boolean,
    /** Information blocks with a correct checksum among the last hundred or so, 0–100. */
    val quality: Int, val snr: Float, val offset: Int, val ensemble: DabEnsemble?)

/** Finds the DAB frame in 8-bit IQ samples centred on the block and reads its information channel. The programmes themselves are not decoded.
 * Only a tenth of the samples are used once the frame is found. */
class DabDecoder(rate: Int, private val emit: (DabState) -> Unit) {
    private companion object { const val PHASES = 128; const val LEAD = 1000; const val TRACK = LEAD + 3 * DabMode.SYMBOL + DabMode.USEFUL + 600; const val SEARCH = DabMode.FRAME + 16_384 }
    private val step = rate.toDouble() / DabMode.RATE
    private val half = ceil(2.0 * rate / 464_000).toInt()
    private val taps = Array(PHASES + 1) { p -> val c = FloatArray(2 * half); var sum = 0.0; val cut = min(1_000_000.0 / rate, .5)
        for (i in c.indices) { val x = i - (half - 1) - p.toDouble() / PHASES; val w = if (abs(x) >= half) 0.0 else .54 + .46 * cos(PI * x / half); val y = w * if (abs(x) < 1e-9) 2 * cut else sin(2 * PI * cut * x) / (PI * x); c[i] = y.toFloat(); sum += y }
        for (i in c.indices) c[i] = (c[i] / sum).toFloat(); c }
    private var raw = ByteArray(0); private var pos = (half - 1).toDouble()
    private val re = FloatArray(SEARCH); private val im = FloatArray(SEARCH); private var fill = 0; private var want = SEARCH; private var tracking = false
    private val fft = ComplexFft(DabMode.USEFUL); private val viterbi = DabViterbi(); private val fic = DabFic()
    private var tries = 0; private var frames = 0; private var misses = 0; private var good = 0f; private var snr = 0f; private var offset = 0.0
    init { require(rate >= 2_000_000) { "Banda este prea îngustă pentru DAB" } }

    fun feed(iq: ByteArray) {
        val all = ByteArray(raw.size + iq.size); raw.copyInto(all); iq.copyInto(all, raw.size); val pairs = all.size / 2
        while (true) {
            val i = floor(pos).toInt(); if (i + half >= pairs) break
            val c = taps[((pos - i) * PHASES).roundToInt()]; var a = 0f; var b = 0f; var n = 2 * (i - half + 1)
            for (t in c) { a += t * ((all[n].toInt() and 255) - 127.5f); b += t * ((all[n + 1].toInt() and 255) - 127.5f); n += 2 }
            re[fill] = a; im[fill] = b; pos += step
            if (++fill == want) { val skip = window(); fill = 0; pos += skip * step }
        }
        val keep = min(max(floor(pos).toInt() - half + 1, 0), pairs); raw = all.copyOfRange(2 * keep, all.size); pos -= keep
    }

    /** Reads the collected samples and returns how many of the next ones are not needed. */
    private fun window(): Int {
        val size = want; val start = if (tracking) LEAD else silence()
        val at = if (start < 0) -1 else frame(start, tracking)
        if (at >= 0) { misses = 0; frames++; tracking = true }
        else if (tracking && ++misses > 5) { tracking = false; good = 0f } else if (!tracking) tries++
        emit(DabState(tries, frames, tracking, good.roundToInt(), snr, offset.roundToInt(), fic.ensemble()))
        if (!tracking) { want = SEARCH; return DabMode.FRAME }
        want = TRACK; var next = (if (at >= 0) at else LEAD) + DabMode.FRAME - LEAD; while (next < size) next += DabMode.FRAME
        return next - size
    }

    /** Where the first useful symbol should begin: after the quietest part of the frame. */
    private fun silence(): Int {
        val part = 64; val n = want / part; val sum = DoubleArray(n + 1)
        for (b in 0 until n) { var p = 0.0; for (i in b * part until (b + 1) * part) p += re[i] * re[i] + im[i] * im[i]; sum[b + 1] = sum[b] + p }
        val wide = DabMode.NULL / part; var best = 0; for (b in 0..DabMode.FRAME / part) if (sum[b + wide] - sum[b] < sum[best + wide] - sum[best]) best = b
        return if ((sum[best + wide] - sum[best]) / wide > .75 * sum[n] / n) -1 else (best + wide) * part + DabMode.GUARD
    }

    private val x = DoubleArray(DabMode.USEFUL); private val y = DoubleArray(DabMode.USEFUL)
    /** Spectrum of the 2048 samples from [at], after moving them down by [hz]. */
    private fun spectrum(at: Int, hz: Double) { val w = -2 * PI * hz / DabMode.RATE
        for (i in 0 until DabMode.USEFUL) { val c = cos(w * (at + i)); val s = sin(w * (at + i)); val a = re[at + i]; val b = im[at + i]; x[i] = a * c - b * s; y[i] = a * s + b * c }
        fft.run(x, y) }

    /** Reads one frame whose first useful symbol begins near [near]. Returns where it really begins, or −1. */
    private fun frame(near: Int, known: Boolean): Int {
        // The guard interval repeats the end of its symbol, so the turn between them gives the fine frequency error.
        var a = 0.0; var b = 0.0
        for (l in 0..3) for (n in near + l * DabMode.SYMBOL - 440 until near + l * DabMode.SYMBOL - 60) { val m = n + DabMode.USEFUL; a += re[n] * re[m] + im[n] * im[m]; b += re[n] * im[m] - im[n] * re[m] }
        val fine = atan2(b, a) / (2 * PI) * 1000; val w = near - 252; spectrum(w, fine)
        // Neighbouring carriers of the reference symbol give the whole carriers of error, whatever the delay is.
        var turn = 0; var top = 0.0; val mid = if (known) ((offset - fine) / 1000).roundToInt() else 0; val reach = if (known) 2 else 60
        for (m in mid - reach..mid + reach) { var c = 0.0; var d = 0.0; var e = 0.0
            for (k in -767..767) { if (k == 0 || k == -1) continue; val i = (k + m) and 2047; val j = (i + 1) and 2047; var p = x[i] * x[j] + y[i] * y[j]; var q = x[i] * y[j] - y[i] * x[j]
                // Only the turn counts, so that one strong carrier cannot decide alone.
                val size = hypot(p, q); if (size <= 0) continue; p /= size; q /= size; e++
                when ((DabMode.reference(k + 1) - DabMode.reference(k)) and 3) { 0 -> { c += p; d += q }; 1 -> { c += q; d -= p }; 2 -> { c -= p; d -= q }; else -> { c -= q; d += p } } }
            val v = if (e > 700) hypot(c, d) / e else 0.0; if (v > top) { top = v; turn = m } }
        if (top < .12) return -1
        val hz = fine + turn * 1000.0
        // Without the known phases, the transform back shows the paths of the signal.
        val u = DoubleArray(DabMode.USEFUL); val v = DoubleArray(DabMode.USEFUL)
        for (k in -768..768) { if (k == 0) continue; val i = (k + turn) and 2047; val p = x[i]; val q = -y[i]; val o = k and 2047
            when (DabMode.reference(k)) { 0 -> { u[o] = p; v[o] = q }; 1 -> { u[o] = -q; v[o] = p }; 2 -> { u[o] = -p; v[o] = -q }; else -> { u[o] = q; v[o] = -p } } }
        fft.run(u, v); val h = DoubleArray(u.size) { hypot(u[it], v[it]) }; val peak = h.indices.maxByOrNull { h[it] }!!
        var first = peak; for (d in 1..DabMode.GUARD) if (h[(peak - d) and 2047] > .4 * h[peak]) first = peak - d
        if (first > 1024) first -= 2048; val at = w + first
        if (at < 760 || at + 3 * DabMode.SYMBOL + DabMode.USEFUL > want) return -1
        var noise = 0.0; for (i in at - 740 until at - 540) noise += re[i] * re[i] + im[i] * im[i]
        var power = 0.0; for (i in at until at + DabMode.USEFUL) power += re[i] * re[i] + im[i] * im[i]
        noise /= 200; power /= DabMode.USEFUL; val now = (10 * log10(max(power - noise, power * .01) / max(noise, 1e-6))).toFloat(); snr = if (frames == 0) now else snr + .1f * (now - snr); offset = hz
        val soft = FloatArray(3 * 2 * DabMode.CARRIERS); spectrum(at - 48, hz); var px = x.copyOf(); var py = y.copyOf()
        for (l in 0..2) { spectrum(at - 48 + (l + 1) * DabMode.SYMBOL, hz); var level = 0.0; val o = l * 2 * DabMode.CARRIERS
            for (n in 0 until DabMode.CARRIERS) { val i = DabMode.carrier[n] and 2047; val p = x[i] * px[i] + y[i] * py[i]; val q = y[i] * px[i] - x[i] * py[i]; soft[o + n] = p.toFloat(); soft[o + n + DabMode.CARRIERS] = q.toFloat(); level += abs(p) + abs(q) }
            val scale = (DabMode.CARRIERS / max(level, 1e-9)).toFloat(); for (i in o until o + 2 * DabMode.CARRIERS) soft[i] *= scale
            px = x.copyOf(); py = y.copyOf() }
        val blocks = ArrayList<ByteArray>()
        for (part in 0..3) { val bits = viterbi.run(soft, part * 2304); val bytes = ByteArray(96); for (i in bits.indices) if (bits[i].toInt() xor DabMode.spread[i].toInt() == 1) bytes[i / 8] = (bytes[i / 8].toInt() or (128 shr i % 8)).toByte()
            for (f in 0..2) if (DabMode.crc(bytes, f * 32, 30) == (bytes[f * 32 + 30].toInt() and 255 shl 8 or (bytes[f * 32 + 31].toInt() and 255))) blocks += bytes.copyOfRange(f * 32, f * 32 + 30) }
        good += (blocks.size * 100f / 12 - good) * if (frames < 8) .4f else .12f
        // One correct checksum can be chance; two in the same frame practically cannot.
        if (blocks.size >= 2) blocks.forEach(fic::block)
        return at
    }
}
