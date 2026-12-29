package ro.radioiot.control

import kotlin.math.*

object P25DecoderV72Test {
    private val random = java.util.Random(25)
    private fun frame(nac: Int, kind: Int, body: Int, damage: Int = 0): List<Int> { var w = P25Decoder.word(nac shl 4 or kind) shl 1 or (if (kind == 5 || kind == 10) 1 else 0)
        (0..62).shuffled(random).take(damage).forEach { w = w xor (1L shl (it + 1)) }
        val id = (0..31).map { (w shr (62 - 2 * it) and 3).toInt() }; val sync = (0..23).map { (0x5575F5FF77FFL shr (46 - 2 * it) and 3).toInt() }
        return sync + id.take(11) + random.nextInt(4) + id.drop(11) + List(body) { random.nextInt(4) } }
    private fun wave(d: List<Int>, sigma: Double = 0.0, sign: Int = 1) = ShortArray(d.size * 10 + 900) { i -> val k = (i - 453).floorDiv(10); (sign * (if (k in d.indices) intArrayOf(4000, 12000, -4000, -12000)[d[k]] else 0) + random.nextGaussian() * sigma).roundToInt().coerceIn(-32768, 32767).toShort() }

    @JvmStatic fun main(args: Array<String>) {
        // The roots of the code, computed here from x^6 + x + 1: 22 powers in a row must vanish, which gives the distance of 23.
        val exp = IntArray(63); var a = 1; for (i in exp.indices) { exp[i] = a; a = a shl 1; if (a > 63) a = a xor 0x43 }
        fun zeros(w: Long, back: Boolean) = (1..22).all { p -> (0..62).fold(0) { s, j -> if (w shr (if (back) j else 62 - j) and 1L == 1L) s xor exp[p * j % 63] else s } == 0 }
        val some = List(200) { P25Decoder.word(random.nextInt(65536)) }; check(some.all { zeros(it, true) } || some.all { zeros(it, false) }) { "not the BCH code" }
        for (d in listOf(0x2935, 0x0001, 0xF7E7)) check((P25Decoder.word(d) shr 47).toInt() == d)
        val talk = frame(0x293, 0, 300) + frame(0x293, 5, 807) + frame(0x293, 10, 807) + frame(0x293, 3, 15); val f = P25Decoder.read(wave(talk))
        check(f.map { it.kind } == listOf(0, 5, 10, 3) && f.all { it.nac == 0x293 && it.errors == 0 }) { "${f.map { it.kind to it.errors }}" }
        check(P25Decoder.lines(f) == listOf("P25 • NAC 293 • antet", "P25 • NAC 293 • voce", "P25 • NAC 293 • final"))
        check(P25Decoder.read(wave(talk, 0.0, -1)).size == 4 && P25Decoder.read(wave(talk, 4000.0)).map { it.nac } == List(4) { 0x293 })
        check(P25Decoder.read(wave(frame(0xABC, 7, 60, 8))).single().let { it.nac == 0xABC && it.kind == 7 && it.errors == 8 }); check(P25Decoder.read(wave(frame(0xABC, 7, 60, 16))).isEmpty())
        val rate = 250000; val iq = ByteArray((talk.size.toLong() * rate / 4800 + rate / 20).toInt() * 2); var phase = 0.0
        for (i in 0 until iq.size / 2) { val k = ((i - rate / 40).toLong() * 4800).floorDiv(rate.toLong()).toInt(); phase += 2 * PI * (if (k in talk.indices) intArrayOf(600, 1800, -600, -1800)[talk[k]] else 0) / rate; iq[2 * i] = (128 + 100 * cos(phase)).roundToInt().toByte(); iq[2 * i + 1] = (128 + 100 * sin(phase)).roundToInt().toByte() }
        check(P25Decoder.read(SdrDemodulator(rate, RxMode.NFM_DATA).process(iq, 1f)).map { it.kind } == listOf(0, 5, 10, 3))
        val got = ArrayList<String>(); val pcm = wave(talk + frame(0x293, 5, 807) + frame(0x293, 10, 807)) + ShortArray(48000)
        LiveRadioDecoder(LiveMode.P25).use { l -> var n = 0L; for (k in pcm.indices step 4800) { val p = pcm.copyOfRange(k, min(k + 4800, pcm.size)); n += p.size; l.feed(p, 1_800_000_000_000 + n / 48); Thread.sleep(20) }; Thread.sleep(500); l.drain { got += it.lines().drop(1) } }
        check(got.count { it == "P25 • NAC 293 • voce" } == 1) { "$got" }
        check(P25Decoder.read(ShortArray(96000) { (random.nextGaussian() * 8000).roundToInt().coerceIn(-32768, 32767).toShort() }).isEmpty() && P25Decoder.read(ShortArray(50)).isEmpty())
        println("PASS: P25 network code")
    }
}
