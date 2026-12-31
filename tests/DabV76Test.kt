package ro.radioiot.control

import kotlin.math.*

/** A transmitter written only for this test: it builds the DAB frame from the names of the services up to 8-bit samples. */
object DabV76Test {
    /** Gives an effective value of 28 steps of the 8-bit converter. */
    private val LEVEL = sqrt(1536.0) / 28
    private class Bits { val b = ArrayList<Int>(); fun add(v: Long, n: Int): Bits { for (i in n - 1 downTo 0) b += (v shr i and 1).toInt(); return this }
        fun bytes() = ByteArray(b.size / 8) { i -> var v = 0; for (j in 0..7) v = v * 2 + b[i * 8 + j]; v.toByte() } }
    private fun fig(type: Int, body: ByteArray) = byteArrayOf((type shl 5 or body.size).toByte()) + body
    private fun label(ext: Int, id: Long, wide: Int, text: ByteArray, set: Int = 0) = fig(1, Bits().add(set.toLong(), 4).add(ext.toLong(), 4).add(id, wide).bytes() + text.copyOf(16).also { for (i in text.size until 16) it[i] = 32 } + byteArrayOf(-1, 0))
    private fun fib(vararg figs: ByteArray): ByteArray { val d = ByteArray(30); var at = 0; figs.forEach { it.copyInto(d, at); at += it.size }; check(at <= 30) { "block of $at bytes" }; if (at < 30) d[at] = -1
        // The checksum as a division bit by bit, not with the function of the application.
        var c = 0xffff; for (x in d) for (i in 7 downTo 0) { val top = (c shr 15 and 1) xor (x.toInt() shr i and 1); c = c shl 1 and 0xffff; if (top == 1) c = c xor 0x1021 }; c = c.inv() and 0xffff
        return d + byteArrayOf((c shr 8).toByte(), c.toByte()) }
    private fun latin(s: String) = ByteArray(s.length) { i -> when (s[i]) { 'â' -> 0x90.toByte(); 'ă' -> 0x14; 'ș' -> 0x17; else -> s[i].code.toByte() } }
    private fun program(sid: Long, channel: Int, plus: Boolean) = Bits().add(sid, 16).add(1, 8).add(0, 2).add(if (plus) 63 else 0, 6).add(channel.toLong(), 6).add(1, 1).add(0, 1).bytes()
    private val head = fig(0, byteArrayOf(0) + Bits().add(0xE0F1, 16).add(0, 16).bytes())
    private val sizes = fig(0, byteArrayOf(1) + Bits().add(3, 6).add(0, 10).add(1, 1).add(0, 3).add(2, 2).add(72, 10).bytes() + Bits().add(4, 6).add(72, 10).add(1, 1).add(1, 3).add(0, 2).add(54, 10).bytes() + Bits().add(5, 6).add(200, 10).add(0, 2).add(20, 6).bytes())
    private val list = fig(0, byteArrayOf(2) + program(0xE201, 3, true) + program(0xE202, 5, false))
    private val data = fig(0, byteArrayOf(0x22) + Bits().add(0xE1E00123, 32).add(1, 8).add(1, 2).add(5, 6).add(4, 6).add(1, 1).add(0, 1).bytes())
    private val elsewhere = fig(0, byteArrayOf(0x42) + program(0xE999, 9, true))
    val blocks = listOf(fib(head, sizes), fib(list, data), fib(label(0, 0xE0F1, 16, latin("Probă București"))), fib(label(1, 0xE201, 16, latin("Radio România"))), fib(label(1, 0xE202, 16, latin("Clasic FM"))),
        fib(label(5, 0xE1E00123, 32, "Știri".toByteArray(), 15)), fib(elsewhere, head), fib(list), fib(sizes), fib(data), fib(head), fib())

    /** The bits of the three information symbols. */
    private fun coded(): IntArray { val out = ArrayList<Int>()
        for (p in 0..3) { val bits = ArrayList<Int>(); for (f in 0..2) blocks[p * 3 + f].forEach { x -> for (i in 7 downTo 0) bits += x.toInt() shr i and 1 }
            val reg = IntArray(9) { 1 }; for (i in bits.indices) { val v = reg[8] xor reg[4]; for (j in 8 downTo 1) reg[j] = reg[j - 1]; reg[0] = v; bits[i] = bits[i] xor v }
            repeat(6) { bits += 0 }; fun a(i: Int) = if (i < 0) 0 else bits[i]
            for (i in bits.indices) { val w = intArrayOf(a(i) xor a(i - 2) xor a(i - 3) xor a(i - 5) xor a(i - 6), a(i) xor a(i - 1) xor a(i - 2) xor a(i - 3) xor a(i - 6), a(i) xor a(i - 1) xor a(i - 4) xor a(i - 6), a(i) xor a(i - 2) xor a(i - 3) xor a(i - 5) xor a(i - 6))
                val keep = if (i >= 768) 2 else if (i >= 672 && i % 8 == 7) 2 else 3; for (j in 0 until keep) out += w[j] } }
        check(out.size == 9216) { "coded ${out.size}" }; return out.toIntArray() }

    /** One frame at 2.048 MS/s, with the null symbol first. The other symbols carry chance data. */
    fun frame(): Pair<DoubleArray, DoubleArray> { val re = DoubleArray(DabMode.FRAME); val im = DoubleArray(DabMode.FRAME); val fft = ComplexFft(2048); val rnd = java.util.Random(7); val info = coded()
        val turn = IntArray(1537); for (k in -768..768) if (k != 0) turn[k + 768] = DabMode.reference(k) * 2; var at = DabMode.NULL
        for (l in 0..75) { if (l > 0) for (n in 0 until 1536) { val o = (l - 1) * 3072 + n; val p = if (l <= 3) info[o] else rnd.nextInt(2); val q = if (l <= 3) info[o + 1536] else rnd.nextInt(2)
                // Eighths of a turn: 00 is 45°, 10 is 135°, 11 is 225° and 01 is 315°.
                val k = DabMode.carrier[n] + 768; turn[k] = turn[k] + (if (p == 0) (if (q == 0) 1 else 7) else if (q == 0) 3 else 5) and 7 }
            val x = DoubleArray(2048); val y = DoubleArray(2048); for (k in -768..768) if (k != 0) { x[k and 2047] = cos(turn[k + 768] * PI / 4); y[k and 2047] = -sin(turn[k + 768] * PI / 4) }
            fft.run(x, y); for (i in 0 until DabMode.SYMBOL) { val s = (i - DabMode.GUARD) and 2047; re[at + i] = x[s] / LEVEL; im[at + i] = -y[s] / LEVEL }; at += DabMode.SYMBOL }
        check(at == DabMode.FRAME); return re to im }

    /** The received bytes: another rate, a frequency error, an echo and noise. */
    fun receive(f: Pair<DoubleArray, DoubleArray>, rate: Int, seconds: Double, hz: Double, snr: Double, echo: Int = 0, seed: Long = 1): ByteArray { val rnd = java.util.Random(seed); val n = (rate * seconds).toInt(); val out = ByteArray(2 * n); val size = DabMode.FRAME
        var p = 0.0; for (i in 0 until size) p += f.first[i] * f.first[i] + f.second[i] * f.second[i]; val sigma = sqrt(p / (size - DabMode.NULL) * (if (echo > 0) 1.5 else 1.0) / 2 / 10.0.pow(snr / 10))
        fun at(v: DoubleArray, t: Double): Double { val i = floor(t).toInt(); var s = 0.0; for (j in i - 11..i + 12) { val d = t - j; val w = if (abs(d) < 1e-9) 1.0 else sin(PI * d) / (PI * d) * (.5 + .5 * cos(PI * d / 12.5)); s += w * v[Math.floorMod(j, size)] }; return s }
        for (i in 0 until n) { val t = i * DabMode.RATE.toDouble() / rate + 70_000; var a = at(f.first, t); var b = at(f.second, t); if (echo > 0) { a += .7 * at(f.second, t - echo); b -= .7 * at(f.first, t - echo) }
            val w = 2 * PI * hz * i / rate; val x = a * cos(w) - b * sin(w) + sigma * rnd.nextGaussian(); val y = a * sin(w) + b * cos(w) + sigma * rnd.nextGaussian()
            out[2 * i] = (x + 127.5).roundToInt().coerceIn(0, 255).toByte(); out[2 * i + 1] = (y + 127.5).roundToInt().coerceIn(0, 255).toByte() }
        return out }
    private fun decode(iq: ByteArray, rate: Int): DabState { var s: DabState? = null; val d = DabDecoder(rate) { s = it }; var i = 0; while (i < iq.size) { val n = min(32_768, iq.size - i); d.feed(iq.copyOfRange(i, i + n)); i += n }; return s!! }

    @JvmStatic fun main(args: Array<String>) {
        check(DabMode.sent.count { it } == 2304); check(DabMode.carrier.toSet().size == 1536 && 0 !in DabMode.carrier && DabMode.carrier.all { it in -768..768 })
        // Examples of clause 14.6: the first pairs go to these carriers.
        check(DabMode.carrier.take(3) == listOf(-513, -14, 329)) { "carriers ${DabMode.carrier.take(6)}" }
        val f = frame()
        fun whole(s: DabState, what: String) { val e = s.ensemble; check(s.locked && e != null) { "$what: $s" }; check(e!!.id == 0xE0F1 && e.name == "Probă București" && e.complete) { "$what: $e" }
            check(e.services.map { it.name to it.kind } == listOf("Radio România" to "DAB+", "Clasic FM" to "DAB", "Știri" to "date")) { "$what: ${e.services}" }; check(e.services.map { it.kbps } == listOf(96, 0, 64)) { "$what: ${e.services}" } }
        decode(receive(f, 2_400_000, .75, 0.0, 25.0), 2_400_000).let { whole(it, "clean"); check(it.quality > 90 && abs(it.offset) < 20) { it }; check(it.snr in 20f..30f) { it } }
        decode(receive(f, 2_400_000, .8, -14_300.0, 9.0), 2_400_000).let { whole(it, "far off tune"); check(abs(it.offset + 14_300) < 40) { it } }
        decode(receive(f, 2_048_000, .8, 420.0, 12.0, echo = 300), 2_048_000).let { whole(it, "with an echo") }
        decode(receive(f, 2_000_000, .8, 700.0, 12.0), 2_000_000).let { whole(it, "narrow") }
        decode(receive(f, 8_000_000, .7, 1_800.0, 12.0), 8_000_000).let { whole(it, "wide receiver") }
        // Noise, a carrier and other digital signals must not become a multiplex.
        val rnd = java.util.Random(3); val noise = ByteArray(2 * 4_800_000) { (127.5 + 30 * rnd.nextGaussian()).roundToInt().coerceIn(0, 255).toByte() }
        decode(noise, 2_400_000).let { check(!it.locked && it.frames == 0 && it.ensemble == null && it.tries >= 5) { it } }
        val tone = ByteArray(2 * 2_400_000) { i -> val w = 2 * PI * 200_000 * (i / 2) / 2_400_000; ((if (i % 2 == 0) cos(w) else sin(w)) * 90 * (if (i / 2 / 9600 % 10 == 0) .1 else 1.0) + 127.5).roundToInt().toByte() }
        decode(tone, 2_400_000).let { check(it.frames == 0 && it.ensemble == null) { it } }
        // The signal goes away: the state says so and keeps what was read.
        val d = ArrayList<DabState>(); DabDecoder(2_400_000) { d += it }.let { x -> x.feed(receive(f, 2_400_000, .6, 0.0, 20.0)); x.feed(noise.copyOf(2 * 3_600_000)) }; check(d.any { it.locked } && !d.last().locked && d.last().ensemble?.name == "Probă București") { d.last() }
        // The saved list.
        val e = DabEnsemble(0xE0F1, "Ansamblu|1;a,b", listOf(DabService(0xE201, "Radio, unu;", "DAB+", 96), DabService(0xE202, "", "DAB", 0)))
        var t = DabBook.add("", "12B", e, 1000); check(DabBook.parse(t) == listOf(DabBook.Entry("12B", e, 1000, 1000))) { t }
        t = DabBook.add(t, "12B", e.copy(name = "", services = listOf(DabService(0xE201, "", "DAB+", 96))), 2000); DabBook.parse(t).single().let { check(it.ensemble.name == "Ansamblu|1;a,b" && it.ensemble.services.single().name == "Radio, unu;" && it.first == 1000L && it.last == 2000L) { it } }
        t = DabBook.add(t, "12B", DabEnsemble(0x8001, "Alt", emptyList()), 3000); check(DabBook.parse(t).single().let { it.first == 3000L && it.ensemble.name == "Alt" }); check(DabBook.parse("x|y\n99Z|1|a|1|1|").isEmpty())
        check(listOf(1, 2, 19, 20, 101).map(DabBook::count) == listOf("1 post", "2 posturi", "19 posturi", "20 de posturi", "101 posturi"))
        println("PASS: DAB frame, information channel, names, services and saved list")
    }
}
