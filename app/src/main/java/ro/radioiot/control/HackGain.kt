package ro.radioiot.control

import kotlin.math.log10

/**
 * Automatic receive gain for HackRF, which has none of its own. Too little gain leaves weak stations under the
 * last bit of the 8-bit converter; too much overloads it. The level is kept between the two, with a wide pause
 * in the middle so that the gain does not follow speech or short bursts. The RF amplifier is not touched.
 */
class HackGain(var total: Int = START) {
    val lna get() = split(total).first
    val vga get() = split(total).second
    private var wait = 0L
    private var asked = 0

    /** Looks at a block; true when the gain changed and has to be sent to the receiver. */
    fun feed(b: ByteArray, rate: Int): Boolean {
        if (wait > 0) { wait -= b.size / 2; return false }
        val (level, clipped) = measure(b)
        val n = next(total, level, clipped)
        // A single loud or quiet block is not a reason to change.
        if (n == total) { asked = 0; wait = rate / 20L; return false }
        if (++asked < 2) { wait = rate / 20L; return false }
        asked = 0; total = n; wait = rate / 4L
        return true
    }

    companion object {
        const val START = 62
        const val MIN = 8
        const val MAX = 86
        fun split(total: Int): Pair<Int, Int> { val t = total.coerceIn(MIN, MAX) / 2 * 2; val l = (t * 6 / 10 / 8 * 8).coerceIn(0, 40); return l to t - l }
        /** Power without the constant part, dBFS, and the share of samples at the end of the range. */
        fun measure(b: ByteArray, samples: Int = 8192): Pair<Double, Double> {
            val n = minOf(b.size / 2, samples); if (n == 0) return -24.0 to 0.0
            var si = 0.0; var sq = 0.0; var p = 0.0; var clip = 0
            for (k in 0 until n) { val i = (b[2 * k].toInt() and 255) - 128; val q = (b[2 * k + 1].toInt() and 255) - 128; si += i; sq += q; p += (i * i + q * q).toDouble(); if (i == -128 || i == 127 || q == -128 || q == 127) clip++ }
            return 10 * log10(((p - (si * si + sq * sq) / n) / n / 16384).coerceAtLeast(1e-9)) to clip.toDouble() / n
        }
        fun next(total: Int, level: Double, clipped: Double): Int = when {
            clipped > .002 || level > -10 -> total - maxOf(6, ((level + 22) / 2).toInt() * 2)
            level < -34 -> total + (((-26 - level) / 2).toInt() * 2).coerceIn(2, 16)
            else -> total
        }.coerceIn(MIN, MAX)
    }
}
