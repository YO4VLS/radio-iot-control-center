package ro.radioiot.control

import kotlin.math.*

/** M10, M20 and DFM radiosondes from synthetic signals, the landing estimate, GPX export and the repeater map markers. */
object SondesMapV43Test {
    private fun be(b: IntArray, p: Int, v: Long, n: Int) { for (i in 0 until n) b[p + i] = (v shr (8 * (n - 1 - i))).toInt() and 255 }
    private fun close(b: IntArray): IntArray { val c = MeteomodemDecoder.check(b, b.size - 2); be(b, b.size - 2, c.toLong(), 2); return b }
    private fun m10(k: Int, lat: Double, lon: Double, alt: Double, week: Int): IntArray { val b = IntArray(101); b[0] = 100; b[1] = 0x9f; b[2] = 0x20
        be(b, 4, 1200, 2); be(b, 6, -800, 2); be(b, 8, 1060, 2); be(b, 0x0a, 302_400_000L + 1000 * k, 4); be(b, 0x0e, (lat * 4294967296.0 / 360).roundToLong(), 4); be(b, 0x12, (lon * 4294967296.0 / 360).roundToLong(), 4); be(b, 0x16, (alt * 1000).roundToLong(), 4)
        b[0x1e] = 9; b[0x1f] = 18; be(b, 0x20, week.toLong(), 2); b[0x3e] = 1; val adc = 0xa000 + 1800; b[0x3f] = adc and 255; b[0x40] = adc shr 8
        // 910-2-13456: year and month, plant, then number.
        b[0x5d] = 2; b[0x5f] = 0x9a; val tail = (1 shl 13) or 3456; b[0x60] = tail and 255; b[0x61] = tail shr 8; b[0x62] = k and 255; return close(b) }
    private fun m20(k: Int, lat: Double, lon: Double, alt: Double): IntArray { val b = IntArray(70); b[0] = 69; b[1] = 0x20; val adc = 4096 + 1800; b[4] = adc and 255; b[5] = adc shr 8
        be(b, 8, (alt * 100).roundToLong(), 3); be(b, 0x0b, -600, 2); be(b, 0x0d, 400, 2); be(b, 0x0f, 302_400L + k, 3); val sn = (4 * 12 + 2) or (2 shl 7) or (1234 shl 10) or (1 shl 23); b[0x12] = sn and 255; b[0x13] = sn shr 8 and 255; b[0x14] = sn shr 16
        b[0x15] = k and 255; be(b, 0x18, -910, 2); be(b, 0x1a, 2398, 2); be(b, 0x1c, (lat * 1e6).roundToLong(), 4); be(b, 0x20, (lon * 1e6).roundToLong(), 4); return close(b) }
    private fun chips(b: IntArray): String { val s = StringBuilder(MeteomodemDecoder.HEADER); var old = 1; for (i in 0 until b.size * 8) { val one = b[i / 8] shr (7 - i % 8) and 1; if (one == 0) old = 1 - old; s.append(if (old == 1) "01" else "10") }; return s.toString() }
    private fun audio(chips: String, baud: Double, flip: Boolean, noise: Double, seed: Long): ShortArray { val r = java.util.Random(seed); var y = 0.0; val spc = 48000 / baud
        return ShortArray((chips.length * spc).toInt()) { val v = if ((chips[min(chips.length - 1, (it / spc).toInt())] == '1') != flip) 1 else -1; y += (v - y) * .6; (y * 7000 + 900 + noise * r.nextGaussian()).roundToInt().coerceIn(-32768, 32767).toShort() } }
    private fun quiet(n: Int, seed: Long): ShortArray { val r = java.util.Random(seed); return ShortArray(n) { (r.nextGaussian() * 3000).toInt().toShort() } }

    private fun nibbles(v: Long, n: Int) = IntArray(n) { (v shr (4 * (n - 1 - it))).toInt() and 15 }
    private fun dfmFrame(config: IntArray, one: IntArray, two: IntArray): String { val s = StringBuilder(DfmDecoder.HEADER); for (d in listOf(config, one, two)) for (j in 0..7) for (v in d) s.append(if (DfmDecoder.protect(v) shr (7 - j) and 1 == 1) "01" else "10"); return s.toString() }
    /** Seconds of a DFM-09: nine packets each, configuration channels 0..10 in turn, serial number in the last one. */
    private fun dfm(seconds: Int, lat: Double, lon: Double, alt: Double, jump: Int = -1): String {
        fun meas(v: Double): Long { var e = 0; var m = v; while (m < 262144 && e < 15) { m *= 2; e++ }; return (e.toLong() shl 20) or m.toLong() }
        val packets = ArrayList<IntArray>(); val serial = 19_051_234L
        for (k in 0 until seconds) { fun p(id: Int, value: Long, extra: Int = 0) { packets += nibbles(value and 0xffffffffL, 8) + nibbles(extra.toLong() and 0xffff, 4) + intArrayOf(id) }; val far = if (k == jump) 1.0 else 0.0
            packets += nibbles(0, 4) + nibbles(2, 2) + nibbles((40 + k).toLong(), 2) + nibbles(0, 4) + intArrayOf(0); p(1, 0x00ff00ffL, 1000 * (10 + k)); p(2, ((lat + far + k * .0001) * 1e7).roundToLong(), 1500); p(3, (lon * 1e7).roundToLong(), 9000); p(4, ((alt + 5 * k) * 100).roundToLong(), 500)
            p(5, 0); p(6, 0); p(7, 0); p(8, (2026L shl 20) or (12L shl 16) or (24L shl 11) or (11L shl 6) or 30L, 0x0900) }
        val out = StringBuilder(); var c = 0
        for (i in 0 until packets.size - 1 step 2) { val id = c % 11; val value: Long = when (id) { 0 -> meas(62_000.0); 1, 2 -> meas(40_000.0); 3 -> meas(20_000.0); 4 -> meas(210_000.0); 5 -> 0xC00000L or (5012L shl 4); 10 -> 0xC00000L or ((if (c / 11 % 2 == 0) serial shr 16 else serial and 0xffff) shl 4) or (c / 11 % 2).toLong(); else -> 0xC12340L }
            out.append(dfmFrame(intArrayOf(id) + nibbles(value, 6), packets[i], packets[i + 1])); c++ }
        return out.toString() }

    private fun wav(name: String, x: ShortArray) { val dir = System.getenv("SONDE_WAV_DIR") ?: return; val b = java.nio.ByteBuffer.allocate(44 + 2 * x.size).order(java.nio.ByteOrder.LITTLE_ENDIAN); b.put("RIFF".toByteArray()).putInt(36 + 2 * x.size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(48000).putInt(96000).putShort(2).putShort(16).put("data".toByteArray()).putInt(2 * x.size); x.forEach { b.putShort(it) }; java.io.File(dir, name).writeBytes(b.array()) }
    private fun hear(x: ShortArray): List<SondeFrame> { val got = ArrayList<SondeFrame>(); val d = SondeDecoder { got += it }; for (i in x.indices step 24000) d.feed(x.copyOfRange(i, min(x.size, i + 24000))); d.finish(); return got }

    @JvmStatic fun main(args: Array<String>) {
        // The check is linear in the message, and one wrong bit always changes it.
        val r = java.util.Random(2); val a = IntArray(40) { r.nextInt(256) }; val b = IntArray(40) { r.nextInt(256) }; check(MeteomodemDecoder.check(a, 40) xor MeteomodemDecoder.check(b, 40) == MeteomodemDecoder.check(IntArray(40) { a[it] xor b[it] }, 40))
        for (i in 0 until 320) check(MeteomodemDecoder.check(IntArray(40) { if (it == i / 8) 1 shl (i % 8) else 0 }, 40) != 0)
        check(MeteomodemDecoder.week(350) == 2398 && MeteomodemDecoder.week(2398) == 2398)
        for (v in 0..15) { val c = DfmDecoder.protect(v); check(DfmDecoder.repair(c) == v); for (i in 0..7) check(DfmDecoder.repair(c xor (1 shl i)) == v or 16); check(DfmDecoder.repair(c xor 3) == -1) }

        // M10 and M20: both polarities, clocks a little off, noise between the frames.
        for ((flip, baud) in listOf(false to 9616.0, true to 9600.0, false to 9625.0)) { var x = quiet(3000, 1); for (k in 0..3) x = x + audio(chips(m10(k, 44.5 + k * .001, 26.1, 8000.0 + 5 * k, if (flip) 2398 else 350)), baud, flip, 900.0, k.toLong()) + quiet(9000, 7L + k)
            wav("m10_$baud.wav", x); val g = hear(x); check(g.map { it.number } == listOf(0, 1, 2, 3)) { "$flip $baud ${g.map { it.number }}" }; val f = g[3]
            check(f.type == "M10" && f.serial == "910-2-13456" && abs(f.lat!! - 44.503) < 1e-6 && abs(f.lon!! - 26.1) < 1e-6 && abs(f.alt!! - 8015) < .01 && f.satellites == 9 && f.climb == 5.3 && abs(f.speed!! - hypot(6.0, 4.0)) < 1e-9 && abs(f.course!! - 123.69) < .01) { f }
            check(java.time.Instant.ofEpochMilli(f.timeMs!!).toString() == "2025-12-24T11:59:45Z") { java.time.Instant.ofEpochMilli(f.timeMs!!) }; check(f.temperature!! in -40.0..20.0) }
        var y = quiet(3000, 1); for (k in 0..3) y = y + audio(chips(m20(k, -33.5, 151.25 + k * .001, 21_000.0 - 9 * k)), 9602.0, false, 900.0, k.toLong()) + quiet(9000, 7L + k); wav("m20.wav", y); val m = hear(y)
        check(m.size == 4 && m[3].run { type == "M20" && serial == "403-3-11234" && lat == -33.5 && abs(lon!! - 151.253) < 1e-6 && abs(alt!! - 20_973) < .01 && climb == -9.1 && timeMs == m[0].timeMs!! + 3000 }) { m }
        // A damaged frame is refused, and noise never makes a sonde.
        val hurt = m10(1, 44.5, 26.1, 8000.0, 2398); hurt[0x10] = hurt[0x10] xor 4; check(hear(quiet(3000, 1) + audio(chips(hurt), 9616.0, false, 0.0, 1) + quiet(3000, 1)).isEmpty()); check(hear(quiet(48000 * 25, 99)).isEmpty())

        // DFM: serial number, temperature and battery appear once their channels were heard; a jump is not believed.
        for (flip in listOf(false, true)) { val x = quiet(2000, 3) + audio(dfm(24, 47.1, 24.5, 5000.0, 18), if (flip) 2500.0 else 2502.0, flip, 1500.0, 5) + quiet(2000, 4); if (flip) wav("dfm.wav", x); val g = hear(x)
            check(g.isNotEmpty() && g.none { it.number == 58 } && g.all { it.serial == "19051234" && it.type == "DFM-09" }) { g }; val f = g.last(); val k = f.number - 40
            check(k >= 21 && abs(f.lat!! - (47.1 + k * .0001)) < 1e-6 && abs(f.lon!! - 24.5) < 1e-6 && abs(f.alt!! - (5000 + 5 * k)) < .01 && f.speed == 15.0 && f.course == 90.0 && f.climb == 5.0 && abs(f.battery!! - 5.012) < 1e-9 && f.temperature!! in -60.0..40.0) { f } }

        // The whole receiver: an M10 frame as 2.4 MS/s IQ with 4.8 kHz deviation, 300 kHz beside the centre and 1 kHz off.
        val pcm = quiet(960, 1).map { 0.toShort() }.toShortArray() + audio(chips(m10(9, 44.5, 26.1, 8000.0, 2398)), 9616.0, false, 0.0, 1) + ShortArray(1920); val rate = 2_400_000; val demod = SdrDemodulator(rate, RxMode.NFM_DATA, 300_000.0); val got = ArrayList<SondeFrame>(); val chain = SondeDecoder { got += it }; var phase = 0.0; val iq = ByteArray(96000)
        for (s in 0 until pcm.size - 960 step 960) { for (i in 0 until 48000) { phase += 2 * PI * (301_000 + (pcm[s + i / 50] - 900) / 7000.0 * 4800) / rate; iq[2 * i] = (127.5 + 40 * cos(phase) + r.nextGaussian() * 8).roundToInt().coerceIn(0, 255).toByte(); iq[2 * i + 1] = (127.5 + 40 * sin(phase) + r.nextGaussian() * 8).roundToInt().coerceIn(0, 255).toByte() }; chain.feed(demod.process(iq, 1f)) }
        chain.finish(); check(got.map { it.number } == listOf(9)) { got }

        // Landing: up with a layered wind, down through the same wind. The estimate at 9 km is compared with where it really comes down.
        fun fly(until: Double): Triple<SondeTrack, Double, Double> { val id = "LAND${until.toInt()}"; var lat = 45.0; var lon = 26.0; var h = 200.0; var t = 1_000_000L; var up = true
            fun move(dt: Double) { val east = 4 + h / 1000; val north = 2 - h / 4000; lat += north * dt / 111_195; lon += east * dt / (111_195 * cos(Math.toRadians(lat))) }
            while (true) { SondeStore.record(SondeFrame(id, 1, lat = lat, lon = lon, alt = h), t, 402_000_000); val v = if (up) 5.0 else -6 * exp(h / 14_800); if (!up && h < until) break; repeat(5) { move(1.0); h += v }; t += 5000; if (h > 24_000) up = false }
            val track = SondeStore.list().first { it.serial == id }; while (h > 200) { move(1.0); h -= 6 * exp(h / 14_800) }; return Triple(track, lat, lon) }
        val (track, lat, lon) = fly(9000.0); val land = SondeLanding.estimate(track)!!; val miss = AprsProtocol.distance(land.lat, land.lon, lat, lon); check(land.ownWind && land.drift > 5 && miss < land.drift * .12) { "$miss of ${land.drift}" }
        val rising = SondeTrack("UP"); for (i in 0..20) rising.trail += i * 5000L to Triple(45.0, 26.0 + i * .001, 1000.0 + 25 * i); check(SondeLanding.estimate(rising) == null && SondeLanding.estimate(SondeTrack("NONE")) == null)
        val gpx = SondeExport.gpx(track, "test"); check(gpx.split("<trkpt").size == track.trail.size + 1 && "<ele>" in gpx && "aterizare estimata" in gpx && gpx.endsWith("</gpx>\n")); javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(gpx.byteInputStream())

        // Repeater markers: one per place, all stations kept.
        val list = Repeater.parse(listOf("app/src/main/assets", "src/main/assets", "../app/src/main/assets").map { java.io.File(it, Repeater.ASSET) }.first { it.isFile }.readLines().asSequence())
        val sites = Repeater.sites(list); check(sites.sumOf { it.all.size } == list.size && sites.size in 80 until list.size && sites.map { it.key }.toSet().size == sites.size); check(sites.all { s -> s.all.all { AprsProtocol.distance(s.lat, s.lon, it.lat, it.lon) < 1.5 } }); check(sites.first { it.all.size == 3 }.label.endsWith(" +2"))
        println("SondesMapV43Test PASSED")
    }
}
