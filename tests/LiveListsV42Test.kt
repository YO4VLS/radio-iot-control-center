package ro.radioiot.control

import kotlin.math.*

/** Morse, RS41 radiosondes and the FT8/WSPR station list, all from synthetic signals. */
object LiveListsV42Test {
    private fun key(text: String, wpm: Double, hz: Double, amplitude: Double, noise: Double, seed: Long): ShortArray {
        val r = java.util.Random(seed); val codes = MorseTable.codes.entries.associate { it.value to it.key }; val dot = 1.2 / wpm; val parts = ArrayList<Pair<Boolean, Double>>(); parts += false to .7
        for (c in text) { if (c == ' ') { parts += false to 4 * dot; continue }; codes[c.toString()]!!.forEachIndexed { i, e -> if (i > 0) parts += false to dot; parts += true to (if (e == '.') dot else 3 * dot) }; parts += false to 3 * dot }; parts += false to 1.5
        val out = ArrayList<Short>(); var envelope = 0.0; var t = 0
        for ((on, s) in parts) repeat((s * 48000).toInt()) { envelope += ((if (on) 1.0 else 0.0) - envelope) * .006; out += (amplitude * envelope * sin(2 * PI * hz * t++ / 48000) + noise * r.nextGaussian()).roundToInt().coerceIn(-32768, 32767).toShort() }
        return out.toShortArray()
    }
    private fun put(b: IntArray, p: Int, v: Long, n: Int) { for (i in 0 until n) b[p + i] = (v shr (8 * i)).toInt() and 255 }
    private fun block(b: IntArray, p: Int, type: Int, data: IntArray): Int { b[p] = type; b[p + 1] = data.size; data.copyInto(b, p + 2); val c = Rs41Decoder.crc(b, p + 2, data.size); put(b, p + 2 + data.size, c.toLong(), 2); return p + 4 + data.size }
    /** A standard 320-byte frame before whitening. */
    private fun frame(number: Int, row: Int, calibration: IntArray, x: Double, y: Double, z: Double): IntArray {
        val b = IntArray(320); intArrayOf(0x86, 0x35, 0xf4, 0x40, 0x93, 0xdf, 0x1a, 0x60).copyInto(b); b[56] = 0x0f
        val s = IntArray(40); put(s, 0, number.toLong(), 2); "T1234567".forEachIndexed { i, c -> s[2 + i] = c.code }; s[10] = 27; s[22] = 50; s[23] = row; for (i in 0 until 16) s[24 + i] = calibration[row * 16 + i]
        var p = block(b, 57, 0x79, s); val m = IntArray(42); put(m, 0, 150_000, 3); put(m, 3, 130_000, 3); put(m, 6, 190_000, 3); p = block(b, p, 0x7a, m)
        val g = IntArray(30); put(g, 0, 2398, 2); put(g, 2, 302_400_000L + number * 1000, 4); p = block(b, p, 0x7c, g); p = block(b, p, 0x7d, IntArray(89))
        val e = IntArray(21); put(e, 0, (x * 100).roundToLong(), 4); put(e, 4, (y * 100).roundToLong(), 4); put(e, 8, (z * 100).roundToLong(), 4); put(e, 12, 300, 2); put(e, 14, 200, 2); put(e, 16, 400, 2); e[18] = 9; p = block(b, p, 0x7b, e)
        block(b, p, 0x76, IntArray(320 - p - 4)); return Rs41Decoder.protect(b)
    }
    private fun audio(frames: List<IntArray>, flip: Boolean, noise: Double, drift: Double): ShortArray {
        val bits = ArrayList<Int>(); repeat(400) { bits += it and 1 }; for (f in frames) { for (v in Rs41Decoder.whiten(f)) for (k in 0 until 8) bits += v shr k and 1; repeat(320) { bits += it and 1 } }; repeat(9000) { bits += it and 1 }
        val r = java.util.Random(5); var y = 0.0; val spb = 10 * (1 + drift); return ShortArray((bits.size * spb).toInt() - 12) { val v = (if (bits[(it / spb).toInt()] == 1) 1 else -1) * (if (flip) -1 else 1); y += (v - y) * .45; (y * 9000 + 1500 + noise * r.nextGaussian()).roundToInt().coerceIn(-32768, 32767).toShort() }
    }

    @JvmStatic fun main(args: Array<String>) {
        val text = "CQ CQ DE YO4VLS YO4VLS PSE K UR 599 5NN HW? 73"
        for ((wpm, hz) in listOf(8.0 to 500.0, 14.0 to 1100.0, 22.0 to 700.0, 40.0 to 640.0)) { val (got, d) = CwDecoder.All.text(key(text, wpm, hz, 6000.0, 200.0, 3)); check(got == text) { "$wpm: $got" }; check(abs(d.wpm - wpm) < wpm * .08 && abs(d.tone - hz) < 6) { "${d.wpm} ${d.tone}" } }
        // About 0 dB in 2500 Hz; and a fixed tone and speed give the same text.
        check(CwDecoder.All.text(key(text, 18.0, 620.0, 3000.0, 6500.0, 1)).first == text); check(CwDecoder.All.text(key(text, 18.0, 620.0, 3000.0, 6500.0, 1), 620.0, 18.0).first == text)
        // Letters made only of dashes keep their meaning.
        check(CwDecoder.All.text(key("TEST MM OM TOM 1010", 20.0, 600.0, 5000.0, 50.0, 1)).first == "TEST MM OM TOM 1010")
        for (s in 1L..4L) { val r = java.util.Random(s); val got = CwDecoder.All.text(ShortArray(48000 * 15) { (6000 * r.nextGaussian()).toInt().coerceIn(-32768, 32767).toShort() }).first; check(got.isEmpty()) { "noise read as $got" } }
        check(CwDecoder.All.text(ShortArray(48000 * 3)).first.isEmpty()); check(MorseTable.codes["-...-"] == "=" && MorseTable.codes.values.toSet().size == MorseTable.codes.size)
        // Spoken words between transmissions: lone E and T in a row are dropped from the live text.
        DigiStore.clearCw(); for (c in listOf("C", "Q", " ", "E", " ", "T", " ", "E", " ", "D", "E", " ")) DigiStore.cw(c); check(DigiStore.cwText() == "CQ E DE") { DigiStore.cwText() }; DigiStore.clearCw(); check(DigiStore.cwText() == "")

        // Reed-Solomon: 12 damaged bytes are repaired, 13 are refused.
        val r = java.util.Random(9); val word = IntArray(255) { if (it < 24) 0 else r.nextInt(256) }; Rs255.encode(word); check(Rs255.decode(word.copyOf()) == 0)
        for (n in listOf(1, 5, 12)) { val bad = word.copyOf(); (0 until 255).shuffled(java.util.Random(n.toLong())).take(n).forEach { bad[it] = bad[it] xor (1 + r.nextInt(255)) }; check(Rs255.decode(bad) == n && bad.contentEquals(word)) }
        repeat(20) { k -> val bad = word.copyOf(); (0 until 255).shuffled(java.util.Random(100L + k)).take(16).forEach { bad[it] = bad[it] xor (1 + r.nextInt(255)) }; check(Rs255.decode(bad) == -1) }

        // RS41: calibration rows 0..6 and the type row, position over 45 N 28 E at 12 km.
        val cal = IntArray(51 * 16); cal[2] = 0x80; cal[3] = 67; fun float(p: Int, v: Float) = put(cal, p, v.toRawBits().toLong() and 0xffffffffL, 4)
        float(0x3d, 750f); float(0x41, 1100f); float(0x4d, -243.9108f); float(0x51, .187654f); float(0x55, 8.2e-6f); float(0x59, 1.28f); float(0x5d, -.05f); float(0x61, .003f); "RS41-SGP  ".forEachIndexed { i, c -> cal[0x218 + i] = c.code }
        val lat = Math.toRadians(45.0); val lon = Math.toRadians(28.0); val nn = 6378137.0 / sqrt(1 - 6.69437999014e-3 * sin(lat).pow(2)); val x = (nn + 12000) * cos(lat) * cos(lon); val y = (nn + 12000) * cos(lat) * sin(lon); val z = (nn * (1 - 6.69437999014e-3) + 12000) * sin(lat)
        val rows = listOf(0, 3, 4, 5, 6, 0x21, 0x22, 7); val sent = rows.mapIndexed { i, row -> frame(100 + i, row, cal, x, y, z) }
        for ((flip, drift) in listOf(false to 0.0, true to .0008, false to -.001)) { val got = ArrayList<SondeFrame>(); val d = Rs41Decoder { got += it }; val pcm = audio(sent, flip, 1200.0, drift); for (i in pcm.indices step 4801) d.feed(pcm.copyOfRange(i, min(pcm.size, i + 4801))); d.finish()
            check(got.map { it.number } == (100..107).toList()) { "$flip $drift ${got.map { it.number }} ${d.failed}" }; val f = got.last(); check(f.serial == "T1234567" && abs(f.lat!! - 45) < 1e-6 && abs(f.lon!! - 28) < 1e-6 && abs(f.alt!! - 12000) < .1 && f.satellites == 9 && f.battery == 2.7 && f.type == "RS41-SGP") { f }
            // 3, 2 and 4 m/s along the Earth axes, turned to the local horizon by hand.
            val up = 3 * cos(lat) * cos(lon) + 2 * cos(lat) * sin(lon) + 4 * sin(lat); check(abs(f.climb!! - up) < 1e-6 && abs(hypot(f.speed!!, up) - sqrt(29.0)) < 1e-6); check(abs(f.mhz!! - 402.70) < .01) { f.mhz!! }
            val ohm = (750 + 20000.0 * 350 / 60000) * 1.28; val t = (-243.9108 + .187654 * ohm + 8.2e-6 * ohm * ohm - .05) * 1.003; check(abs(f.temperature!! - t) < .01) { "${f.temperature} $t" }; check(got.first().temperature == null)
            check(java.time.Instant.ofEpochMilli(f.timeMs!!).toString() == "2025-12-24T12:01:29Z") { java.time.Instant.ofEpochMilli(f.timeMs!!) } }
        // A few damaged bits are repaired; a destroyed frame is not reported.
        fun hurt(n: Int): Int { val b = sent[1].copyOf(); (60 until 318).shuffled(java.util.Random(3)).take(n).forEach { b[it] = b[it] xor 0x18 }; var c = 0; Rs41Decoder { c++; check(it.corrected == n) }.apply { feed(audio(listOf(b), false, 100.0, 0.0)); finish() }; return c }
        check(hurt(10) == 1 && hurt(120) == 0); val q = java.util.Random(4); Rs41Decoder { error("frame from noise") }.apply { feed(ShortArray(48000 * 8) { (q.nextGaussian() * 6000).toInt().coerceIn(-32768, 32767).toShort() }); finish() }

        // The whole receiver: a frame and a Morse text as 2.4 MS/s IQ, 300 kHz beside the centre.
        fun air(pcm: ShortArray, mode: RxMode, offset: Double, sink: (ShortArray) -> Unit) { val rate = 2_400_000; val demod = SdrDemodulator(rate, mode, 300_000.0); var phase = 0.0; val iq = ByteArray(960 * 100)
            for (start in 0 until pcm.size - 960 step 960) { for (i in 0 until 48000) { val s = pcm[start + i / 50] / 32768.0; val fm = mode == RxMode.NFM_DATA; phase += 2 * PI * (300_000 + offset + if (fm) s * 8700 else 0.0) / rate; val a = if (fm) 40.0 else 40 * s
                iq[2 * i] = (127.5 + a * cos(phase) + q.nextGaussian() * 8).roundToInt().coerceIn(0, 255).toByte(); iq[2 * i + 1] = (127.5 + a * sin(phase) + q.nextGaussian() * 8).roundToInt().coerceIn(0, 255).toByte() }; sink(demod.process(iq, 1f)) } }
        val chain = ArrayList<SondeFrame>(); val rs = Rs41Decoder { chain += it }; air(audio(sent.take(2), false, 0.0, 0.0).copyOf(75_000), RxMode.NFM_DATA, 1500.0) { rs.feed(it) }; rs.finish(); check(chain.map { it.number } == listOf(100, 101)) { chain }
        // The keyed envelope is sent as a carrier; tuned 700 Hz lower in USB it becomes the tone.
        val envelope = key("CQ DE YO4VLS", 30.0, 0.0, 0.0, 0.0, 1).let { n -> val c = key("CQ DE YO4VLS", 30.0, 12000.0, 28000.0, 0.0, 1); ShortArray(n.size) { i -> (0..3).maxOf { abs(c.getOrElse(i + it) { 0 }.toInt()) }.toShort() } }
        val words = StringBuilder(); val cw = CwDecoder { words.append(it) }; air(envelope, RxMode.USB, LiveMode.CW_TONE) { cw.feed(it) }; cw.finish(); check(CwDecoder.All.clean(words.toString()) == "CQ DE YO4VLS" && abs(cw.tone - 700) < 8) { "$words ${cw.tone} ${cw.wpm}" }

        // Stored tracks: climb over half a minute, merge of missing values, and reading back after a restart.
        for (i in 0..8) SondeStore.record(SondeFrame("T1234567", i, lat = 45.0 + i * .001, lon = 28.0, alt = 5000.0 + 25 * i, temperature = if (i == 0) -20.0 else null), 1_000_000L + i * 5000, 402_700_000L)
        val track = SondeStore.list().single(); check(abs(track.climb()!! - 5) < 1e-6 && track.phase() == "urcă" && track.last.temperature == -20.0 && track.count == 9 && track.highest == 5200.0)
        SondeStore.read(SondeStore.json().replace("T1234567", "T7654321")); val copy = SondeStore.list().first { it.serial == "T7654321" }; check(copy.last.lat == track.last.lat && copy.trail.size == 9 && copy.tuned == 402_700_000L)

        // Two narrow signals are found, the spike in the middle and wide noise are not.
        val spectrum = FloatArray(1024) { i -> (-70 + q.nextGaussian() * .6 + (if (i in 700..702) 20 else 0) + (if (i in 299..301) 11 else 0) + (if (i in 511..513) 35 else 0)).toFloat() }; val peaks = SondeFinder.peaks(spectrum, 402_500_000L, 2_400_000)
        check(peaks.size == 2 && abs(peaks[0].first - (402_500_000L + (189.5 * 2343.75).toLong())) < 8000 && abs(peaks[1].first - (402_500_000L - (211.5 * 2343.75).toLong())) < 8000) { peaks }
        check(SondeFinder.peaks(FloatArray(1024) { (-70 + q.nextGaussian() * .6).toFloat() }, 402_500_000L, 2_400_000).isEmpty()); check(SondeFinder.windows.first() - 864_000 <= 400_150_000L && SondeFinder.windows.last() + 864_000 >= 406_000_000L && SondeFinder.windows.zipWithNext().all { (a, b) -> b - a <= 1_728_000 })

        // Decoder lines: caller, grid and the RR73 trap.
        fun p(s: String) = DigiStore.parse("1234 Hz | -12 dB | dt +0.20 s | $s", "FT8", 60_000, 14_074_000)!!
        check(p("CQ DL1ABC JO62").run { cq && from == "DL1ABC" && grid == "JO62" && snr == -12 && hz == 14_075_234L }); check(p("CQ DX JA1ABC PM95").run { cq && from == "JA1ABC" && grid == "PM95" }); check(p("YO4VLS DL1ABC RR73").run { !cq && from == "DL1ABC" && to == "YO4VLS" && grid == "" })
        check(p("YO4VLS <PJ4/K1ABC> -11").from == "PJ4/K1ABC"); check(p("CQ RU N9OY EN43").from == "N9OY"); check(p("<...> DL8RCH JN68").from == "DL8RCH"); check(p("TNX BOB 73 GL").from == ""); check(DigiStore.parse("Slot +0.0 s", "FT8", 0, 0) == null)
        DigiStore.clear(); DigiStore.add(p("CQ DL1ABC JO62")); val second = DigiStore.add(p("YO4VLS DL1ABC -07").copy(at = 90_000)); check(second.grid == "JO62"); DigiStore.add(p("CQ JA1ABC PM95").copy(snr = 3))
        val far = DigiStore.stations(DigiStore.all(), "KN34", 1, false); check(far.map { it.first.from } == listOf("JA1ABC", "DL1ABC") && far[1].second == 2); check(DigiStore.stations(DigiStore.all(), "KN34", 2, true).map { it.first.from } == listOf("JA1ABC", "DL1ABC"))
        val (km, deg) = DigiStore.path("KN34", "JO62")!!; check(km in 1200.0..1400.0 && deg in 300..325 && DigiStore.side(deg) == "nord-vest") { "$km $deg" }; check(DigiStore.where("", "JO62") == "" && DigiStore.side(0) == "nord" && DigiStore.side(359) == "nord" && DigiStore.side(90) == "est"); DigiStore.clear()
        check(LiveMode.RS41.ordinal == 9 && LiveMode.values().takeLast(2) == listOf(LiveMode.NAVTEX, LiveMode.WEFAX) && LiveMode.RS41.stream && LiveMode.WEFAX.stream && LiveMode.FT8.tone == 0.0 && LiveMode.CW.required == RxMode.USB && !LiveMode.FT8.stream)
        println("LiveListsV42Test PASSED")
    }
}
