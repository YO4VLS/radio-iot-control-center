package ro.radioiot.control

import kotlin.math.*

/** In-place radix-2 transform for the narrow-band decoders and the frequency meter. */
class ComplexFft(val size: Int) {
    init { require(size >= 2 && size and (size - 1) == 0) { "Dimensiune FFT invalidă: $size" } }
    private val c = DoubleArray(size / 2) { cos(2 * PI * it / size) }
    private val s = DoubleArray(size / 2) { -sin(2 * PI * it / size) }
    fun run(re: DoubleArray, im: DoubleArray) {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1; while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }; j = j xor bit
            if (i < j) { val a = re[i]; re[i] = re[j]; re[j] = a; val b = im[i]; im[i] = im[j]; im[j] = b }
        }
        var len = 2
        while (len <= size) {
            val half = len / 2; val step = size / len
            for (start in 0 until size step len) for (k in 0 until half) {
                val a = start + k; val b = a + half; val wr = c[k * step]; val wi = s[k * step]
                val x = re[b] * wr - im[b] * wi; val y = re[b] * wi + im[b] * wr
                re[b] = re[a] - x; im[b] = im[a] - y; re[a] += x; im[a] += y
            }
            len *= 2
        }
    }
}
