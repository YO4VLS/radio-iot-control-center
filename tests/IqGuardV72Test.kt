package ro.radioiot.control

import kotlin.math.*

object IqGuardV72Test {
    private fun yes(ok: Boolean, what: String) = check(ok) { what }
    private val rnd = java.util.Random(7)
    /** Noise and a carrier with the given amplitude, through an 8-bit converter. */
    private fun block(amp: Double, noise: Double, n: Int = 8192) = ByteArray(n * 2).also { b -> for (k in 0 until n) { val a = 2 * PI * .11 * k; b[2 * k] = (128 + amp * cos(a) + noise * rnd.nextGaussian()).roundToInt().coerceIn(0, 255).toByte(); b[2 * k + 1] = (128 + amp * sin(a) + noise * rnd.nextGaussian()).roundToInt().coerceIn(0, 255).toByte() } }
    private const val RATE = 2_048_000

    @JvmStatic fun main(args: Array<String>) {
        // A receiver whose level follows the gain: from any antenna signal the gain settles, without clipping and without hunting.
        for (dbm in listOf(-75, -55, -40, -20, -5)) for (start in listOf(0, 300, 496)) { val g = RtlGain(start); val said = ArrayList<Int>(); var last = 0
            for (i in 0 until 4000) { val a = 128 * 10.0.pow((dbm + g.total / 10.0) / 20); if (g.feed(block(a, .6, 4096), RATE)) { said += g.total; last = i } }
            val level = HackGain.measure(block(128 * 10.0.pow((dbm + g.total / 10.0) / 20), .6), 4096)
            yes(last < 3000 && said.size < 12, "settles from $start at $dbm: $said"); yes(level.second <= .002 || g.total == 0, "clipping at $dbm: ${g.total}"); yes(level.first > -35 || g.total == RtlGain.MAX, "too low at $dbm: ${g.total} $level") }
        // Short transmissions reach the gain only downwards and never pump it back at once.
        RtlGain(300).let { g -> var n = 0; for (i in 0 until 600) if (g.feed(block(if (i % 100 < 40) 140.0 else 12.0, .6, 4096), RATE)) n++; yes(n <= 6 && g.total < 300, "pumping $n ${g.total}") }

        val o = IqGuard(); repeat(1000) { o.feed(block(40.0, 2.0), RATE) }; yes(o.state == IqGuard.State.OK && o.overSeconds == 0L && abs(o.level + 10) < 1, "normal ${o.level}")
        repeat(1000) { o.feed(block(200.0, 2.0), RATE) }; yes(o.state == IqGuard.State.OVERLOAD && o.overSeconds in 2..4, "overload ${o.overSeconds}")
        repeat(1000) { o.feed(block(40.0, 2.0), RATE) }; yes(o.state == IqGuard.State.OK, "over again")
        // One short burst is not an overload.
        repeat(50) { o.feed(block(200.0, 2.0), RATE) }; yes(o.state == IqGuard.State.OK, "burst")
        val w = IqGuard(); repeat(1000) { w.feed(block(0.0, .3), RATE) }; yes(w.state == IqGuard.State.WEAK, "weak ${w.level}")
        // A strong signal that still fits is not an overload; at a low rate the blocks are long and the time is still right.
        IqGuard().let { g -> repeat(1000) { g.feed(block(115.0, 1.0), RATE) }; yes(g.state == IqGuard.State.OK, "strong but clean") }
        IqGuard().let { g -> repeat(40) { g.feed(block(200.0, 2.0, 65536), 262_144) }; yes(g.overSeconds in 7..10, "long blocks ${g.overSeconds}") }
        yes("amplificator" in IqGuard.advice(IqGuard.State.OVERLOAD, "hack", true, true)!! && "atenuator" in IqGuard.advice(IqGuard.State.OVERLOAD, "rtl-native", true, false)!! && "Micșorează" in IqGuard.advice(IqGuard.State.OVERLOAD, "tcp", false, false)!! && IqGuard.advice(IqGuard.State.OK, "hack", true, true) == null, "advice")

        val l = DecoderLog("rtl-native"); yes(l.summary(0).isEmpty() && l.totals().isEmpty(), "empty")
        yes(l.line("APRS", "CRC valid", "text", 144_800_000, "NFM", 0) == "1970-01-01T00:00:00Z • RTL-SDR USB • 144800000 Hz NFM • APRS • CRC valid • text" && "•  •" !in l.line("OOK", "", "x", 1, "NFM", 0), "line")
        yes(l.slot("FT8", "FT8 • t\nA\nB", 14_074_000, 5000).lines() == listOf("FT8 • t • RTL-SDR USB • 14074000 Hz", "A", "B") && l.slot("WSPR", "WSPR • t\nNicio stație decodată", 1, 0).lines().size == 2, "slot"); l.slot("FT8", "FT8: error", 1, 0)
        yes(l.totals() == "APRS 1 • OOK 1 • FT8 2" && "FT8 2, ultimul acum 5 s" in l.summary(10_000), l.summary(10_000))
        println("PASS: gain from samples, overload and decoder log")
    }
}
