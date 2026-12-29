package ro.radioiot.control

import kotlin.math.*

/** Invented callsigns. The encoder is written apart from the decoder; the whitening is the published table, not the generator. */
object YsfDecoderV72Test {
    private val white = intArrayOf(0x93, 0xD7, 0x51, 0x21, 0x9C, 0x2F, 0x6C, 0xD0, 0xEF, 0x0F, 0xF8, 0x3D, 0xF1, 0x73, 0x20, 0x94, 0xED, 0x1E, 0x7C, 0xD8)
    private val random = java.util.Random(72)
    private fun crc(b: ByteArray): ByteArray { var r = 0; for (v in b) { r = r xor ((v.toInt() and 255) shl 8); repeat(8) { r = if (r and 0x8000 != 0) (r shl 1 xor 0x1021) and 0xffff else r shl 1 and 0xffff } }; r = r xor 0xffff; return b + byteArrayOf((r shr 8).toByte(), r.toByte()) }
    private fun bits(b: ByteArray) = BooleanArray(b.size * 8) { b[it / 8].toInt() shr (7 - it % 8) and 1 == 1 }
    /** Adds four zeros, gives dibits already interleaved in rows of twenty. */
    private fun channel(b: BooleanArray): IntArray { val d = b + BooleanArray(4); val rows = d.size / 20; val out = IntArray(d.size)
        fun v(i: Int) = if (i >= 0 && d[i]) 1 else 0
        for (i in d.indices) out[i % rows * 20 + i / rows] = (v(i) xor v(i - 3) xor v(i - 4)) * 2 + (v(i) xor v(i - 1) xor v(i - 2) xor v(i - 4)); return out }
    private fun fich(kind: Int, type: Int, number: Int = 0, total: Int = 7, group: Int = 0, call: Int = 0, voip: Boolean = false): IntArray {
        val b = bits(crc(byteArrayOf((kind shl 6 or (call shl 2)).toByte(), (number shl 3 or total).toByte(), (type or if (voip) 4 else 0).toByte(), group.toByte()))); val out = ArrayList<Boolean>()
        for (w in 0..3) { var d = 0; for (i in 0..11) d = d shl 1 or if (b[w * 12 + i]) 1 else 0; var r = d shl 11; for (i in 22 downTo 11) if (r shr i and 1 == 1) r = r xor (0xC75 shl (i - 11)); val c = d shl 11 or r; val full = c * 2 + Integer.bitCount(c) % 2; for (i in 23 downTo 0) out += full shr i and 1 == 1 }
        return channel(out.toBooleanArray()) }
    private fun data(s: String) = channel(bits(crc(ByteArray(s.length) { (s[it].code xor white[it]).toByte() })))
    private val sync = "D471C9634D".flatMap { val v = it.digitToInt(16); listOf(v shr 2, v and 3) }.toIntArray()
    private fun speech(n: Int) = IntArray(n) { random.nextInt(4) }
    private fun pad(vararg s: String) = s.joinToString("") { it.padEnd(10) }
    /** [a] and [b] fill the blocks in turn; a missing one is speech. */
    private fun frame(f: IntArray, a: IntArray, width: Int, b: IntArray? = null): IntArray { val other = b ?: speech(5 * (72 - width)); return sync + f + (0..4).flatMap { k -> a.slice(k * width until (k + 1) * width) + other.slice(k * (72 - width) until (k + 1) * (72 - width)) }.toIntArray() }
    private fun edge(kind: Int, to: String, from: String, group: Int = 0) = frame(fich(kind, 2, group = group), data(pad(to, from)), 36, data(pad("YO0REP", "YO0REP")))
    private fun talk(to: String, from: String, n: Int, group: Int = 0) = frame(fich(1, 2, n, group = group), data(pad(listOf(to, from, "YO0REP", "YO0REP", "", "", "", "")[n])), 20)
    private val level = intArrayOf(1, 3, -1, -3)
    private fun wave(d: IntArray, sigma: Double = 0.0, lead: Int = 437, scale: Int = 4000) = ShortArray(d.size * 10 + 2 * lead) { i -> val k = (i - lead).floorDiv(10); ((if (k in d.indices) level[d[k]] * scale else 0) + random.nextGaussian() * sigma).roundToInt().coerceIn(-32768, 32767).toShort() }
    private fun join(l: List<IntArray>) = l.fold(IntArray(0)) { a, b -> a + b }
    private fun lines(p: ShortArray) = YsfCalls().feed(YsfDecoder.read(p), 0)

    @JvmStatic fun main(args: Array<String>) {
        val all = "**********"; val call = listOf(edge(0, all, "YO0TEST", 12)) + (0..7).map { talk(all, "YO0TEST", it, 12) } + listOf(edge(2, all, "YO0TEST", 12)); val clean = wave(join(call))
        val f = YsfDecoder.read(clean); check(f.map { it.kind } == listOf(0) + List(8) { 1 } + 2 && f.zipWithNext().all { (a, b) -> b.timeMs - a.timeMs in 99..101 }) { "${f.map { it.timeMs to it.kind }}" }
        check(f[3].number == 2 && f[3].type == 2 && f[3].group == 12 && !f[3].voip); check(lines(clean) == listOf("C4FM • DG-ID 12 • YO0TEST → toți • prin YO0REP")) { "${lines(clean)}" }
        // Reception begins in the middle: the callsign comes from the frames of the talk itself.
        val middle = lines(wave(join(call.drop(1).dropLast(1)))); check(middle == listOf("C4FM • voce și date, mod 2 • DG-ID 12 • YO0TEST → toți • prin YO0REP")) { "$middle" }
        check(lines(wave(join(listOf(talk(all, "YO0TEST", 5))))) == listOf("C4FM • voce și date, mod 2 • indicativ necitit"))
        // Reversed polarity needs no setting; an offset of the carrier, noise and weak level do not change the text.
        val turned = ShortArray(clean.size) { (-clean[it]).toShort() }; check(YsfDecoder.read(turned).all { it.inverted } && lines(turned) == lines(clean)); check(lines(ShortArray(clean.size) { (clean[it] / 4 + 900).toShort() }) == lines(clean))
        check(lines(wave(join(call), 3500.0)) == lines(clean)); check(YsfDecoder.read(wave(join(call), 6000.0)).size >= 8) { "${YsfDecoder.read(wave(join(call), 6000.0)).size}" }
        // Too much noise gives fewer texts, never wrong ones.
        for (s in listOf(8000.0, 10000.0, 14000.0)) for (x in YsfDecoder.read(wave(join(call), s))) check(x.parts.all { it.text in setOf(all, "YO0TEST", "YO0REP") }) { "$s ${x.parts.map { it.text }}" }
        // Damaged data: the frame is known, the name is not guessed.
        val hurt = edge(0, all, "YO0TEST").also { for (i in 120 until 480 step 2) it[i] = random.nextInt(4) }; YsfDecoder.read(wave(hurt)).single().let { check(it.kind == 0 && it.parts.isEmpty()) }

        // Mode 1, radio identifiers, individual call, VoIP and data whose content is not shown.
        val one = frame(fich(1, 0, 0, call = 3), data(pad("YO0AAA", "YO0BBB")), 36); check(lines(wave(one)) == listOf("C4FM • voce și date, mod 1 • apel individual • YO0BBB → YO0AAA"))
        val ids = frame(fich(0, 2, call = 1, voip = true), data("1234567890" + "YO0BBB".padEnd(10)), 36, data(pad("", ""))); check(lines(wave(ids)) == listOf("C4FM • YO0BBB • VoIP")) { "${lines(wave(ids))}" }
        val text = frame(fich(1, 1, 0), data(pad("mesaj", "privat")), 36, data(pad("alt", "text"))); check(YsfDecoder.read(wave(text)).single().parts.isEmpty() && lines(wave(text)) == listOf("C4FM • date • indicativ necitit"))
        // Two talkers in turn are two lines; neither takes the name of the other.
        val two = lines(wave(join(listOf(edge(0, all, "YO0AAA"), talk(all, "YO0AAA", 5), edge(2, all, "YO0AAA"), talk(all, "", 5), edge(0, "YO0AAA", "YO0BBB"), talk("", "", 5)))))
        check(two.size == 3 && "YO0AAA → toți" in two[0] && "necitit" in two[1] && "YO0BBB → YO0AAA" in two[2]) { "$two" }

        // Through the FM demodulator, with assumed deviations of 900 and 2700 Hz; the decoder measures the levels itself.
        val d = join(call); val rate = 250000; val lead = rate / 40; val iq = ByteArray((d.size.toLong() * rate / 4800 + 2 * lead).toInt() * 2); var phase = 0.0
        for (i in 0 until iq.size / 2) { val k = ((i - lead).toLong() * 4800).floorDiv(rate.toLong()).toInt(); phase += 2 * PI * (if (k in d.indices) level[d[k]] * 900 else 0) / rate; iq[2 * i] = (128 + 100 * cos(phase)).roundToInt().toByte(); iq[2 * i + 1] = (128 + 100 * sin(phase)).roundToInt().toByte() }
        lines(SdrDemodulator(rate, RxMode.NFM_DATA).process(iq, 1f)).let { check(it == lines(clean)) { "$it" } }

        // Live, over windows that cut frames in two: every frame is used once.
        val long = listOf(edge(0, all, "YO0TEST")) + (0..23).map { talk(all, "YO0TEST", it % 8) } + listOf(edge(2, all, "YO0TEST")); val pcm = wave(join(long)) + ShortArray(48000); val got = ArrayList<String>()
        val whole = YsfDecoder.read(pcm); check(whole.size == 26); LiveRadioDecoder(LiveMode.C4FM).use { l -> var n = 0L; for (k in pcm.indices step 4800) { val p = pcm.copyOfRange(k, min(k + 4800, pcm.size)); n += p.size; l.feed(p, 1_800_000_000_000 + n / 48); Thread.sleep(25); l.drain { got += it.lines().drop(1) } }; Thread.sleep(500); l.drain { got += it.lines().drop(1) } }
        check(got.isNotEmpty() && got.all { "YO0TEST → toți • prin YO0REP" in it || "YO0TEST" in it } && got.size == got.toSet().size) { "$got" }
        // Noise, silence and DMR give nothing; ten seconds are read quickly enough for the phone.
        check(YsfDecoder.read(ShortArray(100)).isEmpty() && YsfDecoder.read(ShortArray(48000)).isEmpty()); val noise = ShortArray(480000) { (random.nextGaussian() * 8000).roundToInt().coerceIn(-32768, 32767).toShort() }
        val t = System.nanoTime(); check(YsfDecoder.read(noise).isEmpty()); println("10 s of noise: ${(System.nanoTime() - t) / 1_000_000} ms"); check(YsfDecoder.read(wave(speech(9600))).isEmpty())
        println("PASS: C4FM callsigns")
    }
}
