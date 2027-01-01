package ro.radioiot.control

import kotlin.math.*
import java.util.Random

object NavtexFaxV76Test {
    private fun same(a: Any?, b: Any?) = check(a == b) { "$a != $b" }
    /** SITOR-B sound: each character now and again five places later. */
    fun sitor(text: String, tone: Double = 1000.0, snr: Double = 30.0, flip: Boolean = false, fade: (Double) -> Double = { 1.0 }, seed: Long = 3, clock: Double = 1.0): ShortArray {
        val c = Ccir476.write(text); val idle = 40; val words = ArrayList<Int>(); val n = c.size + 2 * idle
        fun dx(i: Int) = if (i in idle until idle + c.size) c[i - idle] else Ccir476.RQ
        for (i in 0 until n) { words += dx(i); val j = i - 2; words += if (j in idle until idle + c.size) c[j - idle] else Ccir476.ALPHA }
        val bits = words.flatMap { w -> (0 until 7).map { w shr it and 1 } }; val len = 480.0 * clock; val r = Random(seed); val out = ShortArray((bits.size * len).toInt() + 48000); var p = 0.0
        // The noise is measured in the whole sound band, 300 to 2700 Hz; the white noise generated here fills 24 kHz.
        val sigma = 8000 / sqrt(2.0) / 10.0.pow(snr / 20) * sqrt(10.0)
        for (i in out.indices) { val b = (i / len).toInt(); val on = b < bits.size; if (on) p += 2 * PI * (tone + (if ((bits[b] == 1) != flip) 85 else -85)) / 48000; out[i] = ((if (on) sin(p) * 8000 * fade(i / 48000.0) else 0.0) + r.nextGaussian() * sigma).roundToInt().coerceIn(-32768, 32767).toShort() }
        return out }
    private fun read(s: ShortArray): List<NavMessage> { val l = ArrayList<NavMessage>(); val r = NavReader({ 5 }) { l += it }; val d = SitorB(lost = { r.end() }) { r.put(it) }; var i = 0; while (i < s.size) { d.feed(s.copyOfRange(i, min(s.size, i + 24000))); i += 24000 }; r.end(); return l }
    private const val BODY = "GALE WARNING NR 7\nWESTERN BLACK SEA: NW 8, GUSTS 10.\nPOS 43-12.5N 028-20E (2 BUOYS)"
    private const val WHOLE = "ZCZC JB07\r\n" + "GALE WARNING NR 7\r\nWESTERN BLACK SEA: NW 8, GUSTS 10.\r\nPOS 43-12.5N 028-20E (2 BUOYS)\r\nNNNN\r\n\n"

    private fun navtex() {
        same(Ccir476.codes.size, 29); check(Ccir476.codes.all { Integer.bitCount(it) == 4 } && Ccir476.codes.toSet().size == 29); same(Ccir476.read(0x47, false), 'A'); same(Ccir476.read(0x2d, true), '0'); same(Ccir476.read(0x74, true), '5'); same(Ccir476.read(0x4b, true), '\u0007')
        read(sitor(WHOLE)).let { l -> same(l.size, 1); same(l[0].copy(at = 0), NavMessage(0, 0, "J", "B", "07", BODY, true)) }
        same(read(sitor(WHOLE, 1093.0, 20.0, flip = true)).map { it.text }, listOf(BODY)); same(read(sitor(WHOLE, 880.0, 20.0, clock = 1.0002)).map { it.text }, listOf(BODY))
        // A fade of a quarter of a second every two seconds hits only one of the two copies.
        read(sitor(WHOLE, snr = 15.0, fade = { if (it % 2.0 < .25) .02 else 1.0 })).let { l -> same(l.map { it.code }, listOf("JB07")); check(l[0].damage <= 2) { l[0].text } }
        for (snr in listOf(6.0, 0.0, -3.0, -6.0)) { val l = read(sitor(WHOLE, snr = snr)); println("NAVTEX $snr dB: ${l.size} ${l.firstOrNull()?.code} ${l.firstOrNull()?.damage}%"); if (snr >= 0) check(l.size == 1 && l[0].damage <= 3) { l } }
        val noise = ShortArray(48000 * 60).also { a -> val r = Random(9); for (i in a.indices) a[i] = (r.nextGaussian() * 5000).roundToInt().coerceIn(-32768, 32767).toShort() }; same(read(noise), emptyList<NavMessage>())
        same(read(sitor(BODY + "\nNNNN\n" + WHOLE)).map { it.code to it.whole }, listOf("" to false, "JB07" to true))
        fun msg(s: String): List<NavMessage> { val l = ArrayList<NavMessage>(); val r = NavReader({ 1 }) { l += it }; s.forEach(r::put); r.end(); return l }
        msg("ZC_C EA5_\nTEXT OF ONE\nNN_N\n").let { same(listOf(it[0].station, it[0].kind, it[0].number, it[0].whole), listOf("E", "A", "", true)); same(it[0].text, "TEXT OF ONE") }; same(msg("ZCZC JA11\nFIRST TEXT\nZCZC JA12\nSECOND TEXT\nNNNN").map { it.code to it.whole }, listOf("JA11" to false, "JA12" to true))
        val m = NavMessage(100, 518_000, "J", "B", "07", "A\\n\nB", true); same(NavStore.unpack(NavStore.pack(m)), m); same(NavStore.unpack("x"), null)
        val f = java.io.File.createTempFile("nav", ".tsv"); f.delete(); NavStore.load(f); NavStore.add(m); NavStore.add(m.copy(at = 200, text = "A__B")); same(NavStore.all(), listOf(m)); NavStore.add(m.copy(at = NavStore.REPEAT + 500)); same(NavStore.all().size, 2); NavStore.add(m.copy(number = "00")); NavStore.add(m.copy(number = "00")); same(NavStore.all().size, 4); same(f.readLines().size, 4); NavStore.clear(); same(f.readText(), ""); f.delete()
        same(NavGuide.next('J', 0), 5_400_000L); same(NavGuide.next('J', 5_400_000), 5_400_000L); same(NavGuide.next('L', 21 * 3_600_000L + 51 * 60_000), 25 * 3_600_000L + 50 * 60_000L); check(NavGuide.running('J', 5_500_000) && !NavGuide.running('J', 6_100_000))
    }

    /** A chart with the left quarter black, the rest white, and a grey band below row 60. */
    fun fax(rows: Int, snr: Double = 25.0, lpm: Int = 120, start: Double = 300.0, off: Double = 0.0, clock: Double = 1.0, white: Boolean = true, head: Boolean = true): ShortArray {
        val line = 60.0 / lpm * clock; val a = if (head) 5.0 else 0.0; val b = a + 60 * line; val c = b + rows * line; val d = c + 5; val r = Random(4); val out = ShortArray(((d + 3) * 48000).toInt()); var p = 0.0; val sigma = 8000 / sqrt(2.0) / 10.0.pow(snr / 20) * sqrt(10.0)
        for (i in out.indices) { val t = i / 48000.0; val x: Double = when { t < a -> if (sin(2 * PI * start * t) > 0) 1.0 else 0.0
            // The mark is centred on the beginning of the line.
            t < b -> { val q = ((t - a) / line) % 1.0; val mark = q < .025 || q > .975; if (mark == white) 1.0 else 0.0 }
            t < c -> { val y = ((t - b) / line).toInt(); val q = ((t - b) / line) % 1.0; if (q < .25) 0.0 else if (y > 60 && q > .75) .5 else 1.0 }
            t < d -> if (sin(2 * PI * 450 * (t - c)) > 0) 1.0 else 0.0; else -> -1.0 }
            if (x >= 0) p += 2 * PI * (1500 + 800 * x + off) / 48000; out[i] = ((if (x >= 0) sin(p) * 8000 else 0.0) + r.nextGaussian() * sigma).roundToInt().coerceIn(-32768, 32767).toShort() }
        return out }
    private fun watch(s: ShortArray, go: (FaxWatch, Int) -> Unit = { _, _ -> }): List<FaxImage> { val l = ArrayList<FaxImage>(); val w = FaxWatch { l += it }; var i = 0; while (i < s.size) { go(w, i / 48000); w.feed(s.copyOfRange(i, min(s.size, i + 24000))); i += 24000 }; w.finish(); return l }
    private fun FaxImage.mean(r: IntRange, a: Double, b: Double): Int { var s = 0L; var n = 0; for (y in r) for (x in (width * a).toInt() until (width * b).toInt()) { s += pixels[y * width + x].toInt() and 255; n++ }; return (s / n).toInt() }
    /** Column of the change from black to white in a row. */
    private fun FaxImage.edge(y: Int): Int = (20 until width - 20).first { x -> (x - 8..x + 8).sumOf { pixels[y * width + it].toInt() and 255 } > 17 * 128 }
    private fun chart(name: String, l: List<FaxImage>, rows: Int, width: Int = 1810) { check(l.size == 1) { "$name: ${l.size}" }; val f = l[0]; println("WEFAX $name: ${f.rows} rows, edge ${f.edge(10)}..${f.edge(f.rows - 12)}, ${f.mean(10..50, .02, .2)} ${f.mean(10..50, .3, .7)} ${f.mean(70..90, .8, .97)}")
        check(f.width == width && f.whole && abs(f.rows - rows) <= 4) { "$name ${f.width} ${f.rows}" }; check(abs(f.edge(10) - width / 4) < width / 60 && abs(f.edge(f.rows - 12) - f.edge(10)) < width / 120) { "$name: slanted or moved" }; check(f.mean(10..50, .02, .2) < 40 && f.mean(10..50, .3, .7) > 215 && f.mean(70..90, .8, .97) in 105..150) { "$name: grey" } }
    private fun fax() {
        chart("usual", watch(fax(140)), 140); chart("black mark, 20 Hz off", watch(fax(140, off = 20.0, white = false)), 140); chart("clock 100 ppm", watch(fax(300, clock = 1.0001)), 300); chart("12 dB", watch(fax(140, 12.0)), 140); chart("no start tone", watch(fax(140, head = false)), 140); chart("IOC 288, 60 lines", watch(fax(100, lpm = 60, start = 675.0)), 100, 905)
        // The beginning was missed: started by hand, the picture is whole but its edge is moved.
        val s = fax(140); val l = watch(s.copyOfRange(48000 * 37, s.size)) { w, sec -> if (sec == 2) w.now() }; check(l.size == 1 && l[0].rows > 100); val f = l[0]; check((f.roll(200).edge(20) - f.edge(20)).let { it == -200 || f.edge(20) < 220 })
        check(watch(ShortArray(48000 * 60).also { a -> val r = Random(5); for (i in a.indices) a[i] = (r.nextGaussian() * 6000).roundToInt().coerceIn(-32768, 32767).toShort() }).isEmpty()) { "noise made a picture" }
    }
    /** From the samples of the receiver to a stored message: the tuned frequency is the middle of the two tones. */
    private fun receiver() { NavStore.clear(); val rate = 250_000; val d = SdrDemodulator(rate, RxMode.USB, 30_000.0 - LiveMode.NAVTEX.tone, null, null, false, null)
        val c = Ccir476.write("ZCZC JE31\nFORECAST: EAST 4.\nNNNN\n"); val idle = 40; val bits = (0 until c.size + 2 * idle).flatMap { i -> listOf(c.getOrNull(i - idle) ?: Ccir476.RQ, c.getOrNull(i - 2 - idle) ?: Ccir476.ALPHA) }.flatMap { w -> (0 until 7).map { w shr it and 1 } }
        val live = LiveRadioDecoder(LiveMode.NAVTEX); live.dial = 518_000; var p = 0.0; val r = Random(2); var k = 0; val block = ByteArray(rate); val end = bits.size * (rate / 100)
        while (k < end) { for (n in 0 until block.size / 2) { val b = bits.getOrNull(k / (rate / 100)); if (b != null) p += 2 * PI * (30_000 + (if (b == 1) 85 else -85)) / rate; k++; block[2 * n] = (127.5 + 20 * cos(p) + r.nextGaussian() * 12).roundToInt().coerceIn(0, 255).toByte(); block[2 * n + 1] = (127.5 + 20 * sin(p) + r.nextGaussian() * 12).roundToInt().coerceIn(0, 255).toByte() }
            live.feed(d.process(block, 1f, -200f), 1000L + k * 1000L / rate); Thread.sleep(30) }
        for (i in 0 until 100) { if (NavStore.all().isNotEmpty()) break; Thread.sleep(50) }; val l = ArrayList<String>(); live.drain { l += it }; live.close()
        same(NavStore.all().map { listOf(it.code, it.text, it.hz, it.whole) }, listOf(listOf("JE31", "FORECAST: EAST 4.", 518_000L, true))); check(l.any { "Varna" in it && "Prognoză meteo" in it }) { l }; NavStore.clear() }
    @JvmStatic fun main(args: Array<String>) { val e = java.util.Collections.synchronizedList(ArrayList<Throwable>()); listOf(Thread { try { navtex() } catch (x: Throwable) { e += x } }, Thread { try { fax() } catch (x: Throwable) { e += x } }).onEach { it.start() }.forEach { it.join() }; e.forEach { println("FAILED: $it ${it.stackTrace.firstOrNull { s -> "V76" in s.className }}") }; check(e.isEmpty()) { e }; receiver() }
}
