package ro.radioiot.control

import kotlin.math.*

object SignalProbeV76Test {
    private const val RATE = 2_400_000
    private const val AT = 250_000.0
    /** [f] gives the baseband at 240 kHz (amplitude about 1); it is moved to [AT] and covered with noise at [snr] dB in [width]. */
    private fun air(seconds: Double, snr: Double, width: Double, fs: Int = 240_000, seed: Long = 1, f: (Int) -> Pair<Double, Double>): ByteArray { val n = (RATE * seconds).toInt(); val out = ByteArray(2 * n); val r = java.util.Random(seed); val up = RATE / fs
        val amp = 30.0; val sigma = sqrt(amp * amp / 10.0.pow(snr / 10) / width * RATE / 2); var a = f(0); var b = f(1)
        for (i in 0 until n) { val k = i / up; val m = i % up; if (m == 0 && i > 0) { a = b; b = f(k + 1) }; val t = m.toDouble() / up; val p = a.first + (b.first - a.first) * t; val q = a.second + (b.second - a.second) * t; val w = 2 * PI * AT * i / RATE; val c = cos(w); val s = sin(w)
            out[2 * i] = (127.5 + amp * (p * c - q * s) + sigma * r.nextGaussian()).roundToInt().coerceIn(0, 255).toByte(); out[2 * i + 1] = (127.5 + amp * (p * s + q * c) + sigma * r.nextGaussian()).roundToInt().coerceIn(0, 255).toByte() }
        return out }
    /** Turns a frequency in Hz into a wave of constant strength. */
    private fun fm(fs: Int = 240_000, f: (Int) -> Double): (Int) -> Pair<Double, Double> { var ph = 0.0; return { i -> ph += 2 * PI * f(i) / fs; cos(ph) to sin(ph) } }
    /** Random symbols smoothed by a Gaussian of [soft] symbols. */
    private fun data(rate: Double, levels: DoubleArray, soft: Double, seed: Long = 5, fs: Int = 240_000): (Int) -> Double { val r = java.util.Random(seed); val s = DoubleArray(20_000) { levels[r.nextInt(levels.size)] }
        return { i -> val t = i * rate / fs; val k = floor(t).toInt(); var v = 0.0; var w = 0.0; for (j in k - 1..k + 1) { val g = erf((j + 1 - t) / soft) - erf((j - t) / soft); v += g * s[Math.floorMod(j, s.size)]; w += g }; v / w } }
    private fun erf(x: Double): Double { val t = 1 / (1 + .3275911 * abs(x)); val y = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - .284496736) * t + .254829592) * t * exp(-x * x); return if (x < 0) -y else y }
    private val voiceNoise = java.util.Random(9).let { r -> DoubleArray(50_000) { r.nextGaussian() } }
    /** Something like speech: a wandering pitch with harmonics, syllables and hiss. */
    private fun voice(i: Int): Double { val t = i / 240_000.0; val pitch = 2 * PI * (130 * t + 6 * sin(2 * PI * 1.3 * t)); val loud = .55 + .45 * sin(2 * PI * 3.1 * t); var s = 0.0; for (h in 2..22) s += cos(h * pitch + h * h) / (1 + abs(h - 5) * .4); val k = i / 40; return (loud * s * .42 + .08 * (voiceNoise[k % 50_000] + voiceNoise[(k + 1) % 50_000])).coerceIn(-1.0, 1.0) }
    /** Phase keying with a raised cosine shape. */
    private fun psk(rate: Double, step: Double, count: Int, shift: Double, width: Int = 240_000): (Int) -> Pair<Double, Double> { val r = java.util.Random(4); var ph = 0.0; val s = Array(30_000) { ph += r.nextInt(count) * step + shift; cos(ph) to sin(ph) }; val al = .35
        fun h(x: Double): Double { if (abs(x) < 1e-6) return 1.0; val d = 1 - 4 * al * al * x * x; return sin(PI * x) / (PI * x) * if (abs(d) < 1e-6) PI / 4 else cos(PI * al * x) / d }
        return { i -> val t = i * rate / width; val k = t.toInt(); var a = 0.0; var b = 0.0; for (j in k - 5..k + 6) { val g = h(t - j); val v = s[Math.floorMod(j, s.size)]; a += g * v.first; b += g * v.second }; a to b } }

    private fun probe(iq: ByteArray, target: Double = AT, center: Long = 433_000_000): SignalReport { val p = SignalProbe(RATE, center, center + target.roundToLong()); var i = 0; val end = System.nanoTime() + 60_000_000_000
        while (i < iq.size && !p.done) { val n = min(65_536, iq.size - i); p.feed(iq.copyOfRange(i, i + n)); i += n; Thread.sleep(if (p.progress < 30) 4 else 2) }
        while (!p.done && System.nanoTime() < end) Thread.sleep(5); p.close(); check(p.error == null) { p.error!! }; return p.report ?: error("no report, ${p.progress}%") }
    private val failed = ArrayList<String>()
    private fun test(name: String, r: SignalReport, kind: SignalKind, width: ClosedFloatingPointRange<Double>? = null, symbols: Double = 0.0, more: (SignalReport) -> Boolean = { true }) {
        val ok = r.kind == kind && (width == null || r.width / 1000.0 in width) && (if (symbols == 0.0) r.symbols == 0 || kind == SignalKind.AFSK else abs(r.symbols - symbols) <= max(1.0, symbols * .002)) && more(r); if (!ok) failed += "$name: $r" }

    private fun catalog() { fun r(mhz: Double, width: Int, k: SignalKind, symbols: Int = 0, dev: Int = 0, duty: Float = 1f, burst: Float = 0f, period: Float = 0f, pilot: Boolean = false) = SignalReport((mhz * 1e6).roundToLong(), width, 20f, k, symbols, dev, duty, burst, period, pilot)
        fun first(x: SignalReport) = SignalCatalog.guesses(x).firstOrNull()
        check(first(r(439.5, 9_000, SignalKind.FSK4, 4800, 1900, .46f, 27.6f, 60f)).let { it?.name == "DMR" && it.sure == 3 && it.live == LiveMode.DMR })
        SignalCatalog.guesses(r(439.5, 9_000, SignalKind.FSK4, 4798, 1900)).let { l -> check(l.map { it.live }.containsAll(listOf(LiveMode.DMR, LiveMode.C4FM, LiveMode.P25)) && l.none { it.sure == 3 }) { l } }
        check(first(r(161.975, 12_000, SignalKind.FSK2, 9600, 2400))?.extra == "ais"); check(first(r(402.7, 7_600, SignalKind.FSK2, 4800, 2400))?.live == LiveMode.RS41); check(first(r(153.35, 11_000, SignalKind.FSK2, 1200, 4500))?.name == "POCSAG (pager)")
        check(first(r(392.0, 22_000, SignalKind.PSK4, 18_000))?.let { it.name == "TETRA" && it.mode == null && it.live == null } == true) { "TETRA is only named" }
        check(first(r(869.525, 240_000, SignalKind.CHIRP))?.let { it.name.startsWith("LoRa") && "250 kHz" in it.why } == true); check(first(r(101.2, 160_000, SignalKind.FM, pilot = true))?.mode == RxMode.WFM); check(first(r(144.8, 12_000, SignalKind.AFSK, 1200))?.let { it.name == "APRS" && it.sure == 3 } == true)
        check(first(r(121.5, 6_000, SignalKind.AM))?.mode == RxMode.AM); check(first(r(7.12, 2_600, SignalKind.OTHER))?.mode == RxMode.LSB); check(first(r(14.2, 2_600, SignalKind.OTHER))?.mode == RxMode.USB); check(first(r(518e-3, 300, SignalKind.FSK2, 100, 85))?.name == "NAVTEX sau SITOR-B")
        check(first(r(433.92, 8_000, SignalKind.KEYED))?.extra == "ook"); check(first(r(1090.0, 2_000_000, SignalKind.KEYED))?.extra == "adsb"); check(first(r(202.928, 1_540_000, SignalKind.WIDE))?.extra == "dab"); check(SignalCatalog.guesses(r(433.0, 0, SignalKind.NONE)).isEmpty()); check(SignalCatalog.guesses(r(460.0, 9_000, SignalKind.FSK2, 7_777)).isEmpty())
        r(145.6, 9_000, SignalKind.FM).copy(snr = 14f).let { check(first(it)?.sure == 1 && SignalCatalog.lines(it).last().startsWith("Semnal slab")) }; check(first(r(439.5, 9_000, SignalKind.FSK4, 4800, 1900, .46f, 27.6f, 60f).copy(snr = 14f))?.sure == 2)
        check(SignalCatalog.lines(r(439.5, 9_040, SignalKind.FSK4, 4800, 1944, .46f, 27.6f, 60f)) == listOf("Date prin deplasare de frecvență, 4 niveluri (4FSK, C4FM)", "Centru 439,5000 MHz • lățime 9 kHz • 20 dB peste zgomot", "Ritm 4800 simboluri/s", "Deviație ±1,9 kHz", "Emite 46% din timp • salve de 28 ms la 60 ms")) { SignalCatalog.lines(r(439.5, 9_040, SignalKind.FSK4, 4800, 1944, .46f, 27.6f, 60f)) } }

    @JvmStatic fun main(args: Array<String>) {
        val s = 2.95; val jobs = ArrayList<() -> Unit>(); fun go(f: () -> Unit) { jobs += f }
        go { test("noise", probe(air(1.0, 0.0, 1e4) { 0.0 to 0.0 }), SignalKind.NONE) }
        go { test("carrier", probe(air(s, 25.0, 5e3) { 1.0 to 0.0 }), SignalKind.CARRIER) }
        go { test("AM voice", probe(air(s, 25.0, 8e3) { i -> .6 * (1 + .7 * voice(i)) to 0.0 }), SignalKind.AM, 2.0..9.0) }
        go { test("NFM voice", probe(air(s, 22.0, 12e3, f = fm { i -> 2_500 * voice(i) })), SignalKind.FM, 5.0..15.0) }
        go { test("NFM voice with tone", probe(air(s, 25.0, 12e3, f = fm { i -> 2_200 * voice(i) + 500 * sin(2 * PI * 88.5 * i / 240_000) })), SignalKind.FM) { abs(it.tone - 88.5) < 1.5 } }
        go { test("AFSK", probe(air(s, 22.0, 12e3, f = fm(f = run { val d = data(1200.0, doubleArrayOf(1200.0, 2200.0), .05); var p = 0.0; { i: Int -> p += 2 * PI * d(i) / 240_000; 3_000 * sin(p) } }))), SignalKind.AFSK) }
        go { test("WFM stereo", probe(air(s, 25.0, 180e3, f = fm { i -> val t = i / 240_000.0; 45_000 * voice(i) + 7_500 * sin(2 * PI * 19_000 * t) + 15_000 * voice(i + 9_000) * sin(2 * PI * 38_000 * t) })), SignalKind.FM, 80.0..220.0) { it.pilot } }
        go { test("POCSAG", probe(air(s, 20.0, 12e3, f = fm(f = data(1200.0, doubleArrayOf(-4500.0, 4500.0), .12)))), SignalKind.FSK2, 8.0..15.0, 1200.0) { abs(it.deviation - 4500) < 400 } }
        go { test("GMSK 9600", probe(air(s, 18.0, 12e3, f = fm(f = data(9600.0, doubleArrayOf(-2400.0, 2400.0), .55)))), SignalKind.FSK2, 6.0..15.0, 9600.0) }
        go { test("radiosonde", probe(air(s, 15.0, 7e3, f = fm(f = data(4800.0, doubleArrayOf(-2400.0, 2400.0), .5)))), SignalKind.FSK2, 5.0..12.0, 4800.0) }
        go { test("4FSK", probe(air(s, 20.0, 10e3, f = fm(f = data(4800.0, doubleArrayOf(-1944.0, -648.0, 648.0, 1944.0), .4)))), SignalKind.FSK4, 4.0..12.0, 4800.0) { abs(it.deviation - 1944) < 300 } }
        go { val f = fm(f = data(4800.0, doubleArrayOf(-1944.0, -648.0, 648.0, 1944.0), .4)); test("4FSK in bursts", probe(air(s, 20.0, 10e3) { i -> val v = f(i); if (i % 14_400 < 6_600) v else 0.0 to 0.0 }), SignalKind.FSK4, 4.0..12.0, 4800.0) { abs(it.burst - 27.5) < 2 && abs(it.period - 60) < 2 && it.duty in .4f.. .52f } }
        go { test("TETRA", probe(air(s, 20.0, 25e3, f = psk(18_000.0, PI / 2, 4, PI / 4))), SignalKind.PSK4, 15.0..28.0, 18_000.0) }
        go { test("BPSK", probe(air(s, 20.0, 12e3, f = psk(9_600.0, PI, 2, 0.0))), SignalKind.PSK2, 7.0..14.0, 9_600.0) }
        go { test("8PSK", probe(air(s, 25.0, 14e3, f = psk(10_500.0, PI / 4, 8, 0.0))), SignalKind.PSK8, 8.0..15.0, 10_500.0) }
        go { val r = java.util.Random(6); val b = BooleanArray(9_000) { r.nextBoolean() }; test("OOK sensor", probe(air(s, 25.0, 5e3) { i -> val k = i / 120; (if (k % 200 < 120 && b[k % 9_000]) 1.0 else 0.0) to 0.0 }), SignalKind.KEYED) { it.burst in .3f..1.8f } }
        go { test("chirp", probe(air(s, 10.0, 125e3) { i -> val t = i % 1966 / 1966.0; val p = 2 * PI * 125_000 * (t * t / 2 - t / 2) * 1966 / 240_000; cos(p) to sin(p) }), SignalKind.CHIRP, 100.0..150.0) }
        go { val r = java.util.Random(8); val re = DoubleArray(60_000) { r.nextGaussian() * .5 }; val im = DoubleArray(60_000) { r.nextGaussian() * .5 }; test("many carriers", probe(air(1.6, 20.0, 1.5e6, 1_200_000) { i -> re[i % 60_000] to im[i % 60_000] }), SignalKind.WIDE) { it.width > 700_000 } }
        // The slowest part is making the samples; the measurements do not depend on each other.
        val pool = java.util.concurrent.Executors.newFixedThreadPool(min(4, Runtime.getRuntime().availableProcessors())); jobs.map { pool.submit(it) }.forEach { it.get() }; pool.shutdown()
        catalog()
        check(failed.isEmpty()) { failed.sorted().joinToString("\n") }
        println("PASS: signal kinds, widths, symbol rates, deviation, tones and bursts")
    }
}
