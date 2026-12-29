package ro.radioiot.control

import kotlin.math.*

/** Invented identities. The encoder below is written apart from the decoder, with the equations of the standard. */
object DmrVoiceLcV72Test {
    private fun bits(v: Long, n: Int) = BooleanArray(n) { v shr (n - 1 - it) and 1L == 1L }
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun lc(flco: Int, dst: Int, src: Int, options: Int = 0) = bytes(flco, 0, options, dst shr 16, dst shr 8, dst, src shr 16, src shr 8, src)
    /** 128 bits in the order of transmission. */
    private fun fragments(l: ByteArray): BooleanArray {
        val d = BooleanArray(128); val sum = l.sumOf { it.toInt() and 255 } % 31; var n = 0
        for (r in 0..6) for (c in 0 until if (r < 2) 11 else 10) { d[r * 16 + c] = l[n / 8].toInt() shr (7 - n % 8) and 1 == 1; n++ }
        for (i in 0..4) d[42 + 16 * i] = sum shr (4 - i) and 1 == 1
        for (r in 0..6) { val b = r * 16; fun x(vararg k: Int) = k.fold(false) { a, i -> a xor d[b + i] }
            d[b + 11] = x(0, 1, 2, 3, 5, 7, 8); d[b + 12] = x(1, 2, 3, 4, 6, 8, 9); d[b + 13] = x(2, 3, 4, 5, 7, 9, 10); d[b + 14] = x(0, 1, 2, 4, 6, 7, 10); d[b + 15] = x(0, 2, 5, 6, 8, 9, 10) }
        for (c in 0..15) d[112 + c] = (0..6).fold(false) { a, r -> a xor d[r * 16 + c] }
        return BooleanArray(128) { d[it % 8 * 16 + it / 8] }
    }
    private val random = java.util.Random(72)
    private fun noise(n: Int) = BooleanArray(n) { random.nextBoolean() }
    private const val BS = 0x755FD7DF75F7L; private const val MS = 0x7F7D5DD57DFDL
    /** Six bursts of 264 bits, with random speech bits. */
    private fun superframe(sync: Long, cc: Int, l: ByteArray): List<BooleanArray> { val f = fragments(l)
        return (0..5).map { k -> val mid = if (k == 0) bits(sync, 48) else { val e = bits(DmrVoiceLc.emb(cc shl 3 or intArrayOf(0, 1, 3, 3, 2, 0)[k]).toLong(), 16)
            e.copyOfRange(0, 8) + (if (k < 5) f.copyOfRange((k - 1) * 32, k * 32) else BooleanArray(32)) + e.copyOfRange(8, 16) }; noise(108) + mid + noise(108) } }
    private fun cach(slot: Int, at: Boolean = true, pos: Int = 3): BooleanArray { val b = noise(24); val tc = slot == 2; val l1 = pos and 2 != 0; val l0 = pos and 1 != 0
        val t = booleanArrayOf(at, tc, l1, l0, at xor tc xor l1, tc xor l1 xor l0, at xor tc xor l0); intArrayOf(0, 4, 8, 12, 14, 18, 22).forEachIndexed { i, p -> b[p] = t[i] }; return b }
    private fun symbols(b: BooleanArray) = IntArray(b.size / 2) { intArrayOf(1, 3, -1, -3)[(if (b[2 * it]) 2 else 0) + (if (b[2 * it + 1]) 1 else 0)] }
    private fun wave(s: IntArray, sigma: Double = 0.0) = ShortArray(s.size * 10 + 800) { i -> val k = (i - 400).floorDiv(10); ((if (k in s.indices) s[k] * 5000 else 0) + random.nextGaussian() * sigma).roundToInt().toShort() }
    private fun join(l: List<BooleanArray>) = l.fold(BooleanArray(0)) { a, b -> a + b }
    /** Repeater downlink, both slots busy. */
    private fun repeater(one: List<ByteArray>, two: List<ByteArray>): BooleanArray { val a = one.flatMap { superframe(BS, 7, it) }; val b = two.flatMap { superframe(BS, 7, it) }
        return join(a.indices.flatMap { listOf(cach(1), a[it], cach(2), b[it]) }) }
    private fun alias(text: String): List<ByteArray> { val b = BooleanArray(224); var p = 0; fun put(v: Int, n: Int) { for (i in n - 1 downTo 0) b[p++] = v shr i and 1 == 1 }
        put(0, 2); put(text.length, 5); text.forEach { put(it.code, 7) }
        return (0 until (p + 55) / 56).map { n -> bytes(4 + n, 0) + ByteArray(7) { k -> (0..7).fold(0) { a, i -> a shl 1 or if (b[n * 56 + k * 8 + i]) 1 else 0 }.toByte() } } }

    @JvmStatic fun main(args: Array<String>) {
        // Published code words of the EMB; every one or two wrong bits are repaired.
        check(DmrVoiceLc.emb(0) == 0 && DmrVoiceLc.emb(1) == 0x0273 && DmrVoiceLc.emb(4) == 0x09C9 && DmrVoiceLc.emb(64) == 0x804F && DmrVoiceLc.emb(127) == 0xFE5B)
        for (v in 0..127) for (i in 0..15) for (j in 0..15) check(DmrVoiceLc.readEmb(DmrVoiceLc.emb(v) xor (1 shl i or (1 shl j))) == v)
        for (s in 1..2) for (p in 0..3) for (a in listOf(true, false)) { val c = cach(s, a, p); check(DmrVoiceLc.slot(c) == s); c[4] = !c[4]; check(DmrVoiceLc.slot(c) == null) }

        val a = lc(0, 226, 1234567); val f = fragments(a); check(DmrVoiceLc.lc(f)!!.contentEquals(a))
        for (c in 0..15) for (row in 0..6) { val e = f.copyOf(); e[c * 8 + row] = !e[c * 8 + row]; check(DmrVoiceLc.lc(e)!!.contentEquals(a)) }
        // A burst of seven neighbouring errors falls on different rows; random bits are practically never accepted.
        val e = f.copyOf(); for (i in 40..46) e[i] = !e[i]; check(DmrVoiceLc.lc(e)!!.contentEquals(a)); check((1..20000).count { DmrVoiceLc.lc(noise(128)) != null } == 0)

        // Reception begins in the middle of the talk: no header, two slots with different calls.
        val b = lc(3, 2260001, 7654321, 0x40); val both = repeater(List(2) { a }, List(2) { b }); val r = DmrSlotDecoder.read(wave(symbols(both)))
        check(r.bursts.isEmpty() && r.voices.size == 4) { "${r.voices.size} ${r.bursts}" }
        check(r.voices.filter { it.slot == 1 }.let { l -> l.size == 2 && l.all { it.color == 7 && it.source == "BS" && it.call == DmrLinkControl.Call(1234567, 226, true, false) } })
        check(r.voices.filter { it.slot == 2 }.let { l -> l.size == 2 && l.all { it.call == DmrLinkControl.Call(7654321, 2260001, false, true) } })
        check(DmrText.voices(r.voices, 0, DmrAliases()) == listOf("Voce • Slot 1 • CC 7 • ID 1234567 → TG 226", "Voce • Slot 2 • CC 7 • ID 7654321 → ID 2260001 • privacy semnalată"))
        // Moderate noise, reversed polarity and a station heard directly, which gives no slot.
        check(DmrSlotDecoder.read(wave(symbols(both), 1500.0)).voices.count { it.call != null } >= 3)
        check(DmrSlotDecoder.read(wave(symbols(both)).let { w -> ShortArray(w.size) { (-w[it]).toShort() } }, true).voices.size == 4); check(DmrSlotDecoder.read(wave(symbols(both)).let { w -> ShortArray(w.size) { (-w[it]).toShort() } }).voices.isEmpty())
        val ms = join(superframe(MS, 3, a).flatMap { listOf(noise(24), it, noise(288)) }); DmrSlotDecoder.read(wave(symbols(ms))).voices.single().let { check(it.source == "MS" && it.slot == null && it.color == 3 && it.call?.destinationId == 226) }
        // One unreadable fragment: the color code stays, the identity is not guessed.
        val cut = both.copyOf(); val at = 288 * 2 + 24 + 108; for (i in at..at + 7) cut[i] = !cut[i]
        DmrSlotDecoder.read(wave(symbols(cut))).voices.first { it.slot == 1 }.let { check(it.lc == null && it.call == null && it.color == 7) }

        // Through the FM demodulator, 4FSK with the deviation of the standard.
        val s = symbols(both); val rate = 250000; val lead = rate / 40; val iq = ByteArray((s.size.toLong() * rate / 4800 + 2 * lead).toInt() * 2); var phase = 0.0
        for (i in 0 until iq.size / 2) { val k = ((i - lead).toLong() * 4800).floorDiv(rate.toLong()).toInt(); phase += 2 * PI * (if (k in s.indices) s[k] * 648 else 0) / rate; iq[2 * i] = (128 + 100 * cos(phase)).roundToInt().toByte(); iq[2 * i + 1] = (128 + 100 * sin(phase)).roundToInt().toByte() }
        val heard = DmrSlotDecoder.read(SdrDemodulator(rate, RxMode.NFM_DATA).process(iq, 1f)).voices; check(heard.map { it.call?.sourceId }.toSet().containsAll(listOf(1234567, 7654321))) { "${heard.map { it.call }}" }

        // Alias over several superframes and windows, kept apart from the other slot; a new talker or a terminator forgets it.
        val ta = alias("YO0TEST Ana Demo"); check(ta.size == 3); val names = DmrAliases(); val order = listOf(a, ta[0], a, ta[1], ta[2])
        val v = DmrSlotDecoder.read(wave(symbols(repeater(order, List(5) { b })))).voices; check(v.size == 10 && v.all { it.lc != null })
        val early = DmrText.voices(v.filter { it.timeMs < 1200 }, 5000, names); check(early.none { "nume" in it }) { "$early" }
        val late = DmrText.voices(v.filter { it.timeMs >= 1000 }, 5000, names); check(late.any { "Slot 1" in it && "nume „YO0TEST Ana Demo”" in it } && late.none { "Slot 2" in it && "nume" in it }) { "$late" }
        fun voice(l: ByteArray, slot: Int = 1) = DmrSlotDecoder.Voice(0, "BS", 7, slot, l)
        check(names.feed(voice(a), 7000) == "YO0TEST Ana Demo" && names.feed(voice(lc(0, 226, 1111111)), 7300) == null)
        fun full(d: DmrAliases, t: Long) = (listOf(a) + ta).map { d.feed(voice(it), t) }.last()
        DmrAliases().let { check(full(it, 1000) != null); it.edge(7, 1); check(it.feed(voice(a), 1300) == null); full(it, 1400); check(it.feed(voice(a), 9000) == null) }
        check(DmrAliases().let { d -> d.feed(voice(ta[1]), 1); d.feed(voice(ta[0]), 2) } == null)
        fun one(format: Int, size: Int, t: ByteArray) = DmrAliases.text(arrayOf(byteArrayOf((format shl 6 or (size shl 1)).toByte()) + t.copyOf(6), null, null, null))
        check(one(1, 4, "José".toByteArray(Charsets.ISO_8859_1)) == "José" && one(2, 4, "Iaș".toByteArray()) == "Iaș" && one(3, 3, "Iaș".toByteArray(Charsets.UTF_16BE)) == "Iaș" && one(1, 0, ByteArray(6)) == null)

        // The live decoder: windows of a second, one line for each talker, with the name once it is complete.
        val pcm = wave(symbols(repeater(order + order, List(10) { b }))) + ShortArray(48000); val lines = ArrayList<String>()
        LiveRadioDecoder(LiveMode.DMR).use { d -> var n = 0L; for (k in pcm.indices step 4800) { val p = pcm.copyOfRange(k, min(k + 4800, pcm.size)); n += p.size; d.feed(p, 1_800_000_000_000 + n / 48); Thread.sleep(25); d.drain { lines += it.lines().drop(1) } }; Thread.sleep(500); d.drain { lines += it.lines().drop(1) } }
        check(lines.count { it == "Voce • Slot 2 • CC 7 • ID 7654321 → ID 2260001 • privacy semnalată" } == 1 && lines.any { "Slot 1" in it && "YO0TEST Ana Demo" in it }) { "$lines" }
        check(DmrSlotDecoder.read(ShortArray(48000) { (random.nextGaussian() * 8000).roundToInt().toShort() }).let { it.voices.isEmpty() && it.bursts.isEmpty() })
        println("PASS: DMR voice link control, slot and talker alias")
    }
}
