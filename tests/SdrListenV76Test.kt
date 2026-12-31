package ro.radioiot.control

import kotlin.math.*

/** Filters chosen by the user, FM stereo and the station search. */
object SdrListenV76Test {
    private class Fm(val rate: Int, val noise: Double = 0.0, val pilot: Double = .09, val left: (Double) -> Double, val right: (Double) -> Double) {
        var phase = 0.0; var n = 0L; val r = java.util.Random(7)
        fun block(size: Int = 16384): ByteArray { val b = ByteArray(size)
            for (i in 0 until size / 2) { val t = n++ / rate.toDouble(); val w = 2 * PI * 19001.0 * t + .8; val l = left(t); val rr = right(t)
                val mpx = .9 * ((l + rr) / 2 + (l - rr) / 2 * sin(2 * w)) + pilot * sin(w); phase += 2 * PI * 75000 * mpx / rate; if (phase > 2 * PI) phase -= 2 * PI
                b[2 * i] = (127.5 + 90 * cos(phase) + noise * r.nextGaussian()).roundToInt().coerceIn(0, 255).toByte(); b[2 * i + 1] = (127.5 + 90 * sin(phase) + noise * r.nextGaussian()).roundToInt().coerceIn(0, 255).toByte() }
            return b }
    }
    private fun tone(x: DoubleArray, hz: Double): Double { var a = 0.0; var b = 0.0; for (i in x.indices) { val w = 2 * PI * hz * i / 48000; a += x[i] * cos(w); b += x[i] * sin(w) }; return 2 * hypot(a, b) / x.size }
    private fun hear(rate: Int, f: Fm, stereo: Boolean = true): Triple<DoubleArray, DoubleArray, SdrDemodulator> {
        val d = SdrDemodulator(rate, RxMode.WFM, stereo = stereo); val l = ArrayList<Double>(); val r = ArrayList<Double>()
        while (l.size < 48000 * 3 / 2) { val m = d.process(f.block(), 1f); val s = d.side; check((s != null) == stereo && (s == null || s.size == m.size)); m.indices.forEach { val x = s?.get(it)?.toInt() ?: 0; l += (m[it] + x) / 32768.0; r += (m[it] - x) / 32768.0 } }
        return Triple(l.takeLast(24000).toDoubleArray(), r.takeLast(24000).toDoubleArray(), d)
    }
    private fun db(a: Double, b: Double) = 20 * log10(a / max(b, 1e-9))

    @JvmStatic fun main(args: Array<String>) {
        for (rate in listOf(1_024_000, 2_048_000, 2_400_000)) {
            val (l, r, d) = hear(rate, Fm(rate, left = { .7 * sin(2 * PI * 1000 * it) }, right = { .7 * sin(2 * PI * 400 * it) }))
            check(d.hasStereo) { "$rate: pilot not found" }
            val a = db(tone(l, 1000.0), tone(r, 1000.0)); val b = db(tone(r, 400.0), tone(l, 400.0)); println("$rate separation %.1f / %.1f dB".format(a, b))
            check(a > 22 && b > 22 && tone(l, 1000.0) > .4) { "$rate separation $a $b" }
            check(tone(l, 19000.0) < .002) { "Pilot left in the sound: ${tone(l, 19000.0)}" }
        }
        // Mono broadcast and a station lost in noise: no difference channel.
        hear(2_048_000, Fm(2_048_000, pilot = 0.0, left = { .7 * sin(2 * PI * 1000 * it) }, right = { .7 * sin(2 * PI * 1000 * it) })).let { (l, r, d) -> check(!d.hasStereo && l.indices.all { abs(l[it] - r[it]) < .002 }) { "False stereo" } }
// Noise of the difference channel for weaker and weaker stations; the blend must act before it is annoying.
        for (noise in listOf(0.0, 10.0, 25.0, 45.0, 70.0, 100.0)) hear(2_048_000, Fm(2_048_000, noise = noise, left = { .5 * sin(2 * PI * 1000 * it) }, right = { .5 * sin(2 * PI * 1000 * it) })).let { (l, r, d) -> val e = sqrt(l.indices.sumOf { (l[it] - r[it]).pow(2) } / l.size); println("noisy $noise difference %.4f pilot %.1f dB blend %.2f".format(e, d.pilotState!!.first, d.pilotState!!.second)); check(e < .03) { "Noise of the difference is heard: $noise $e" } }
        check(!hear(2_048_000, Fm(2_048_000, left = { 0.0 }, right = { 0.0 }), stereo = false).third.hasStereo)

        // Filters.
        check(SdrFilter.fit(RxMode.NFM, -4_020, 4_020) == -4_000..4_000 && SdrFilter.fit(RxMode.NFM, -1, 1) == -3_000..3_000 && SdrFilter.fit(RxMode.SPECTRUM, 0, 1) == null)
        check(SdrFilter.drag(RxMode.USB, 250..3_050, true, 1_000) == 250..1_000 && SdrFilter.drag(RxMode.USB, 250..3_050, true, -900) == 250..450 && SdrFilter.drag(RxMode.USB, 250..3_050, false, -500) == 0..3_050)
        check(SdrFilter.drag(RxMode.LSB, -3_050..-250, false, -2_000) == -2_000..-250 && SdrFilter.drag(RxMode.LSB, -3_050..-250, true, 400) == -3_050..0)
        check(SdrFilter.drag(RxMode.AM, -5_000..5_000, false, -8_000) == -8_000..8_000)
        for (m in RxMode.values()) for ((_, p) in SdrFilter.presets(m)) check(SdrFilter.fit(m, p.first, p.last) == p) { "$m $p" }
        for (m in RxMode.values()) SdrFilter.presets(m).firstOrNull()?.let { check(it.second == SdrBands.channel(m)) { "$m usual" } }
        val some = mapOf(RxMode.USB to 550..850, RxMode.AM to -9_000..9_000); check(SdrFilter.parse(SdrFilter.format(some)) == some && SdrFilter.parse("") == emptyMap<RxMode, IntRange>() && SdrFilter.parse("AM:x:1;;NFM:-8000:8000;ZZ:1:2").isEmpty())
        check(SdrFilter.label(RxMode.NFM, -5_500..5_500) == "11 kHz" && SdrFilter.label(RxMode.USB, 550..850) == "300 Hz (550–850 Hz)" && SdrFilter.label(RxMode.AM, -2_250..2_250) == "4,5 kHz")
        // A telegraphy filter keeps its tone and removes one 600 Hz away; the filter can change on the way.
        fun two(width: IntRange?, later: IntRange? = null): Pair<Double, Double> { val rate = 1_024_000; val d = SdrDemodulator(rate, RxMode.USB, width = width); var n = 0L; val x = ArrayList<Double>()
            if (later != null) d.width(later)
            repeat(80) { val b = ByteArray(16384); for (i in 0 until 8192) { val t = n++ / rate.toDouble(); val a = 2 * PI * 700 * t; val c = 2 * PI * 1300 * t; b[2 * i] = (127.5 + 50 * cos(a) + 50 * cos(c)).roundToInt().toByte(); b[2 * i + 1] = (127.5 + 50 * sin(a) + 50 * sin(c)).roundToInt().toByte() }; d.process(b, 1f).forEach { x += it / 32768.0 } }
            return x.takeLast(9600).toDoubleArray().let { tone(it, 700.0) to tone(it, 1300.0) } }
        two(null).let { check(abs(db(it.first, it.second)) < 3) { "Usual filter $it" } }
        two(550..850).let { println("CW filter %.1f dB".format(db(it.first, it.second))); check(db(it.first, it.second) > 35) { "Narrow filter $it" } }
        two(250..3_050, 550..850).let { check(db(it.first, it.second) > 35) { "Changed filter $it" } }

        // Two channels in the queue: L = M + S, R = M − S, limited, and losses counted in frames.
        PcmPipe(2).let { p -> p.push(ShortArray(960) { 1000 }, ShortArray(960) { 200 }, .5f); val b = checkNotNull(p.take(0)); check(b.size == 1920 && b.samples[0].toInt() == 600 && b.samples[1].toInt() == 400)
            p.recycle(b); p.push(ShortArray(960) { 32000 }, ShortArray(960) { 5000 }, 1f); checkNotNull(p.take(0)).let { check(it.samples[0].toInt() == 32767 && it.samples[1].toInt() == 27000); p.recycle(it) }
            repeat(14) { p.push(ShortArray(960), null, 1f) }; check(p.dropped == 1920L) { "${p.dropped}" } }

        // Search: pictures of a band with stations of known places.
        for (rate in listOf(1_024_000, 2_048_000, 2_400_000, 20_000_000)) {
            val c = FmScan.centers(rate); val half = rate * .36; check(c.first() - half <= FmScan.LOW && c.last() + half >= FmScan.HIGH && c.zipWithNext().all { (a, b) -> b - a <= rate * .72 }) { "Gap at $rate" }
            val real = mapOf(87_900_000L to 20.0, 91_300_000L to 45.0, 91_700_000L to 14.0, 98_500_000L to 30.0, 104_200_000L to 25.0, 107_900_000L to 18.0); val r = java.util.Random(3); val scan = FmScan()
            for (at in c) scan.add(List(5) { FloatArray(2048) { i -> val hz = at - rate / 2.0 + (i + .5) * rate / 2048; var p = 10.0.pow(-9.0) * -ln(r.nextDouble().coerceAtLeast(1e-9)) / 1.0
                for ((s, db) in real) { val x = abs(hz - s) / 1000; p += 10.0.pow(-9.0 + db / 10) * exp(-(x / 55).pow(2)) * (.6 + .8 * r.nextDouble()) }
                // The line of the receiver in the middle and a bare carrier.
                if (abs(i - 1024) < 2) p += 1e-4; if (abs(hz - 95_000_000) < rate / 2048.0) p += 1e-5; (10 * log10(p)).toFloat() } }, at, rate)
            val got = scan.stations(); check(got.map { it.hz } == real.keys.toList()) { "$rate: ${got.map { it.hz to it.db }}" }
        }
        check(FmScan().stations().isEmpty())
        val list = listOf(FmStation(91_300_000, 40f, "RADIO|X\nY"), FmStation(98_500_000, 20f)); check(FmScan.parse(FmScan.format(list)).map { it.name } == listOf("RADIO X Y", "") && FmScan.parse("5|1|x\nabc").isEmpty())
        check(FmScan.name("RDS PI 1234 • KISS FM\ntext • altul") == "KISS FM" && FmScan.name("RDS PI 1234\nx • y") == "" && FmScan.name("") == "")
        println("PASS SDR filters, stereo and FM search")
    }
}
