package ro.radioiot.control

import kotlin.math.*

/**
 * Difference channel of an FM broadcast. The 19 kHz pilot is followed by a second-order loop and the 38 kHz
 * subcarrier is made from its phase, as in ITU-R BS.450: multiplex = (L+R)/2 + (L−R)/2·sin 2θ + pilot·sin θ.
 * With a weak or noisy pilot the difference fades out, because its noise is much stronger than that of the sum.
 */
internal class StereoPilot(private val rate: Double) {
    private val natural = 2 * PI * 20
    private val kp = 2 * natural / rate
    private val ki = natural * natural / rate / rate
    private val fast = 1 - exp(-2 * PI * 500 / rate)
    private val slow = 1 - exp(-2 * PI * 5 / rate)
    private val base = 2 * PI * 19000 / rate
    /** 19 kHz ± 20 Hz: the pilot is held to 2 Hz, the rest is the error of the receiver clock. */
    private val span = 2 * PI * 20 / rate
    private var theta = 0.0; private var drift = 0.0
    private var i1 = 0.0; private var q1 = 0.0; private var i2 = 0.0; private var noise = 0.0
    /** The programme ends 4 kHz below the pilot; three poles keep it out of the measured noise. */
    private val narrow = 1 - exp(-2 * PI * 300 / rate); private var n1 = 0.0; private var n2 = 0.0; private var n3 = 0.0
    /** Share of the difference channel that is used now, 0 to 1. */
    var blend = 0.0; private set
    /** Pilot against the noise around it, dB. */
    val quality get() = 10 * log10((i2 * i2 / max(noise, 1e-15)).coerceIn(1e-6, 1e9))
    val locked get() = i2 > .015 && blend > .05

    /** One multiplex sample, 1.0 = 75 kHz deviation; gives (L−R)/2 before de-emphasis and the audio filter. */
    fun feed(mpx: Double): Double {
        val s = sin(theta); val c = cos(theta)
        i1 += fast * (mpx * s - i1); q1 += fast * (mpx * c - q1)
        i2 += slow * (i1 - i2); n1 += narrow * (mpx * c - n1); n2 += narrow * (n1 - n2); n3 += narrow * (n2 - n3); noise += slow * (n3 * n3 - noise)
        val error = (q1 / max(hypot(i1, q1), .005)).coerceIn(-1.0, 1.0)
        drift = (drift + ki * error).coerceIn(-span, span)
        theta += base + drift + kp * error
        if (theta > PI) theta -= 2 * PI
        val want = if (i2 < .015) 0.0 else ((quality - 28) / 14).coerceIn(0.0, 1.0)
        blend += slow * (want - blend)
        return 4 * mpx * s * c * blend
    }
}

/** Audio filter and conversion to 48 kHz for the sum and the difference together; it also removes the pilot. */
internal class StereoOutput(private val rate: Double) {
    private val h: DoubleArray
    private val sum: DoubleArray; private val diff: DoubleArray
    private var head = 0; private var clock = 0.0
    var left = 0.0; private set
    var right = 0.0; private set
    init {
        // Passes 15 kHz and stops 19 kHz: the width of the transition of a Hamming window is 3,3·rate/taps.
        val taps = (ceil(3.3 * rate / 4000).toInt() or 1).coerceAtMost(701); val mid = (taps - 1) / 2.0; val f = 16800 / rate
        val raw = DoubleArray(taps) { val x = it - mid; (if (x == 0.0) 2 * f else sin(2 * PI * f * x) / (PI * x)) * (.54 - .46 * cos(2 * PI * it / (taps - 1))) }
        val total = raw.sum(); h = DoubleArray(taps) { raw[it] / total }; sum = DoubleArray(taps * 2); diff = DoubleArray(taps * 2)
    }
    /** True when a new output pair is ready in [left] = sum and [right] = difference. */
    fun feed(m: Double, s: Double): Boolean {
        val n = h.size; sum[head] = m; sum[head + n] = m; diff[head] = s; diff[head + n] = s
        val newest = head + n; if (++head == n) head = 0
        val old = clock; clock += SdrDemodulator.AUDIO_RATE
        if (clock < rate) return false
        clock -= rate; val f = ((rate - old) / SdrDemodulator.AUDIO_RATE).coerceIn(0.0, 1.0)
        // The output falls between two input samples; the oldest one of the window is left out of the interpolation.
        var a = 0.0; var b = 0.0; var p = newest
        for (k in 0 until n - 1) { val c = h[k]; val x = sum[p - 1]; val y = diff[p - 1]; a += c * (x + (sum[p] - x) * f); b += c * (y + (diff[p] - y) * f); p-- }
        left = a; right = b; return true
    }
}
