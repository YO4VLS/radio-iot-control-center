package ro.radioiot.control

import kotlin.math.*

/** Finds a known sync in 4800 symbols a second with four levels, from the 48 kHz discriminator. Level, offset and polarity come from the sync itself. */
internal object FourLevel {
    val LEVEL = doubleArrayOf(1.0, 3.0, -1.0, -3.0); private const val STEP = 10
    fun levels(v: Long, n: Int) = DoubleArray(n) { LEVEL[(v shr (2 * (n - 1 - it)) and 3).toInt()] }
    class Hit(val at: Int, val size: Int, val r: Double, val gain: Double, val zero: Double) {
        val ms get() = at * 1000L / 48000
        fun has(symbols: Int) = at + (symbols - 1) * STEP + 8 <= size
    }
    /** [need] symbols must follow from the start of the sync. [accept] reads them as -3..3; a place it accepts hides the others within [near] ms. */
    fun find(pcm: ShortArray, sync: DoubleArray, need: Int, near: Int, accept: (Hit, (Int) -> Double) -> Boolean) {
        if (pcm.size < (need + 1) * STEP) return
        val len = sync.size; val middle = sync.average(); val spread = sync.sumOf { (it - middle) * (it - middle) }
        val sums = LongArray(pcm.size + 1); for (i in pcm.indices) sums[i + 1] = sums[i] + pcm[i]
        fun symbol(p: Int) = (sums[p + 8] - sums[p + 2]) / 6.0
        val hits = ArrayList<Hit>()
        for (phase in 0 until STEP) { val n = (pcm.size - phase - 8) / STEP + 1; val x = DoubleArray(n) { symbol(phase + it * STEP) }
            for (s in 0..n - need) { var m = 0.0; for (k in 0 until len) m += x[s + k]; m /= len; var c = 0.0; var e = 0.0
                for (k in 0 until len) { val d = x[s + k] - m; c += d * (sync[k] - middle); e += d * d }
                val g = c / spread; if (abs(g) < 60) continue; val r = abs(c) / sqrt(e * spread); if (r > .85) hits += Hit(phase + s * STEP, pcm.size, r, g, m - g * middle) } }
        // The best place first.
        val done = ArrayList<Long>()
        for (h in hits.sortedByDescending { it.r }) if (done.none { abs(it - h.ms) < near } && accept(h) { (symbol(h.at + it * STEP) - h.zero) / h.gain }) done += h.ms
    }
}
