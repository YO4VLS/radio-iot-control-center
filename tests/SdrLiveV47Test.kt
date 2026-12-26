package ro.radioiot.control

import java.net.ServerSocket
import java.net.Socket

/** Band table, automatic scale and changes that must not restart the receiver. */
object SdrLiveV47Test {
    private fun yes(ok: Boolean, what: String) { if (!ok) throw AssertionError(what) }
    private fun mhz(v: Double) = Math.round(v * 1e6)
    @JvmStatic fun main(args: Array<String>) {
        SdrBands.all.zipWithNext { a, b -> yes(a.high <= b.low, "${a.name} overlaps ${b.name}") }
        SdrBands.all.forEach { yes(it.low < it.high && it.start >= it.low && it.start < it.high && it.step in SdrTuning.steps, it.name) }
        yes(SdrBands.all.map { it.name }.toSet().size == SdrBands.all.size && SdrBands.quick.size > 8, "names")
        for ((f, m) in listOf(100.0 to RxMode.WFM, 121.5 to RxMode.AM, 145.5 to RxMode.NFM, 144.3 to RxMode.USB, 439.075 to RxMode.NFM, 7.1 to RxMode.LSB, 14.2 to RxMode.USB, 1090.0 to RxMode.SPECTRUM))
            yes(SdrBands.at(mhz(f))?.mode == m, "mode at $f")
        yes(SdrBands.at(mhz(300.0)) == null && SdrBands.at(mhz(108.0))?.name == "Aviație", "edges")

        // A touch lands on the channel, single sideband on 100 Hz.
        yes(SdrBands.snap(105_683_000, RxMode.WFM) == 105_700_000L && SdrBands.snap(145_521_300, RxMode.NFM) == 145_525_000L && SdrBands.snap(446_018_000, RxMode.NFM) == 446_018_750L, "channels")
        yes(SdrBands.snap(7_100_049, RxMode.LSB) == 7_100_000L && SdrBands.snap(121_501_900, RxMode.AM) == 121_500_000L && SdrBands.snap(402_700_123, RxMode.NFM_DATA) == 402_700_123L, "no channels")
        // The shaded part is the same as the filter of the demodulator: a tone inside is heard, outside it is not.
        fun power(mode: RxMode, off: Double): Float { val r = 256_000; val d = SdrDemodulator(r, mode, 0.0); val b = ByteArray(r / 2) { i -> val p = 2 * Math.PI * off * (i / 2) / r; (127.5 + 90 * if (i % 2 == 0) Math.cos(p) else Math.sin(p)).toInt().toByte() }; d.process(b); return d.powerDbfs }
        for (m in listOf(RxMode.NFM, RxMode.AM, RxMode.USB, RxMode.LSB)) { val c = SdrBands.channel(m); val mid = (c.first + c.last) / 2.0; val half = (c.last - c.first) / 2.0
            yes(power(m, mid + half * .6) > -8 && power(m, mid - half * .6) > -8 && power(m, mid + half * 1.8) < -25 && power(m, mid - half * 1.8) < -25, "filter $m") }

        yes(SdrBands.tick(2_400_000.0, 5) == 500_000.0 && SdrBands.tick(20_000_000.0, 5) == 5_000_000.0 && SdrBands.tick(75_000.0, 4) == 20_000.0, "ticks")

        // Weak and strong noise both fill the colour range; a strong signal is never cut off.
        for (floor in listOf(-95f, -60f, -40f)) { val s = SdrScale(); val v = FloatArray(2048) { floor + it % 5 }; for (i in 700..712) v[i] = floor + 48; s.feed(v)
            yes(s.low in floor - 8..floor && s.high >= floor + 48, "scale $floor: ${s.low}..${s.high}"); val high = s.high; s.feed(FloatArray(2048) { floor + it % 5 }); yes(s.high > high - 5, "scale flickers") }
        SdrScale().let { it.set(-50f, -70f); yes(it.high > it.low, "manual scale") }

        // Only the spike in the middle disappears; a real signal beside it stays.
        val v = FloatArray(2048) { -80f }; v[1024] = -20f; v[1023] = -30f; v[1040] = -40f; hideSpike(v); yes(v[1024] <= -79f && v[1023] <= -79f && v[1040] == -40f, "spike")

        val c = SdrConfig("hack", "/dev/x", "", 1, 145_500_000, 145_200_000, 2_400_000, RxMode.NFM, null, 0, null, 16, 20, false, false, false, false, false, .4f, -100f)
        yes(c.sameStream(c.copy(hz = 1, center = 2, mode = RxMode.AM, lna = 24, gain = 10, aprs = true, live = LiveMode.FT8, volume = 1f)), "live change")
        yes(!c.sameStream(c.copy(rate = 8_000_000)) && !c.sameStream(c.copy(source = "tcp")) && !c.sameStream(c.copy(ppm = 3)) && !c.sameStream(c.copy(direct = 2)), "restart")
        yes(c.decoders == c.copy(hz = 1, gain = 3).decoders && c.decoders != c.copy(rds = true).decoders, "decoders")

        // rtl_tcp: one byte command and a big-endian value.
        ServerSocket(0).use { server -> Socket("127.0.0.1", server.localPort).use { out -> server.accept().use { got ->
            RtlTcp.tune(out, 1_090_000_000); RtlTcp.gain(out, 296); RtlTcp.gain(out, null)
            val i = java.io.DataInputStream(got.getInputStream()); val l = (1..4).map { i.readByte().toInt() to i.readInt() }
            yes(l == listOf(1 to 1_090_000_000, 3 to 1, 4 to 296, 3 to 0), "commands $l") } } }
        // MeshCore: a lost first command is asked again, and only then the connection is given up.
        var now = 0L; val sent = ArrayList<Int>(); val node = MeshNode({ now }, { sent += it[0].toInt() }) {}
        node.begin(); repeat(2) { now += 3100; node.tick() }; yes(sent == listOf(22, 22, 22), "retry $sent"); now += 3100; node.tick(); yes(sent.last() != 22 && sent.size == 4, "end of retries $sent")
        // HackRF gain: the forgotten 16 + 20 dB hid the stations. Simulated noise, a converter of 8 bits and its limits.
        yes(HackGain.split(62) == (32 to 30) && (HackGain.MIN..HackGain.MAX).all { val (l, v) = HackGain.split(it); l in 0..40 && l % 8 == 0 && v in 0..62 && v % 2 == 0 && l + v == it / 2 * 2 }, "gain steps")
        val rnd = java.util.Random(7)
        fun settle(input: Double, start: Int = HackGain.START): Triple<Int, Double, Int> { val g = HackGain(start); var last = 0.0; var moves = 0; var late = 0
            repeat(120) { n -> val a = Math.pow(10.0, (input + g.total) / 20) * 128 / Math.sqrt(2.0); val b = ByteArray(65536) { Math.round(128 + rnd.nextGaussian() * a).toInt().coerceIn(0, 255).toByte() }; last = HackGain.measure(b).first; if (g.feed(b, 2_400_000)) { moves++; if (n > 90) late++ } }
            return Triple(g.total, last, late) }
        for (input in listOf(-90.0, -70.0, -50.0, -35.0)) for (start in listOf(8, 62, 86)) { val (t, l, late) = settle(input, start); yes(l in -34.5..-9.5 && late == 0, "gain for $input from $start: $t dB, $l, $late") }
        yes(settle(-130.0).first == HackGain.MAX && settle(0.0).first <= 10, "gain limits")
        yes(c.sameStream(c.copy(hackAuto = true, hackAmp = true)), "automatic gain on the way")
        println("PASS: receiver bands, channels, filters, colour scale and changes without a restart")
    }
}
