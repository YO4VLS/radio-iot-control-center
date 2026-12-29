package ro.radioiot.control

/** P25 phase 1: the network access code (NAC) and the kind of each frame, from the 48 kHz discriminator. No identities, no speech, no keys. */
internal object P25Decoder {
    class Frame(val timeMs: Long, val nac: Int, val kind: Int, val errors: Int)
    private val kinds = mapOf(0x0 to "antet", 0x3 to "final", 0x5 to "voce", 0x7 to "semnalizare", 0xA to "voce", 0xC to "date", 0xF to "final")
    private val sync = FourLevel.levels(0x5575F5FF77FFL, 24)
    /** Generator of the BCH code (63,16), lowest power first. */
    private const val GENERATOR = "110011011001001100001011110111010011101100101011"
    private val taps = GENERATOR.foldIndexed(0L) { i, a, c -> if (c == '1') a or (1L shl i) else a }
    /** 63 bits, the first sent one highest: 12 of NAC, 4 of kind, 47 of control. */
    fun word(data: Int): Long { var r = 0L
        for (i in 0..15) { val back = (data shr i and 1).toLong() xor (r shr 46); r = r shl 1 and (1L shl 47) - 1; if (back and 1L == 1L) r = r xor (taps and (1L shl 47) - 1) }
        var w = data.toLong() and 0xffff; for (i in 0..46) w = w shl 1 or (r shr i and 1); return w }
    private val words by lazy { LongArray(4096 * kinds.size).also { w -> var n = 0; for (k in kinds.keys) for (nac in 0..4095) w[n++] = word(nac shl 4 or k) } }

    fun read(pcm: ShortArray): List<Frame> { val out = ArrayList<Frame>()
        FourLevel.find(pcm, sync, 57, 10) { h, x -> var got = 0L
            // A status symbol, number 35, sits inside the identifier.
            for (i in 24..56) if (i != 35) { val v = x(i); got = got shl 2 or (if (v >= 2) 1L else if (v >= 0) 0L else if (v > -2) 2L else 3L) }
            got = got ushr 1; var best = 0L; var errors = 64; for (w in words) { val d = java.lang.Long.bitCount(w xor got); if (d < errors) { errors = d; best = w } }
            // The code repairs eleven; eight keep chance out.
            val ok = errors <= 8; if (ok) { val d = (best shr 47).toInt(); out += Frame(h.ms, d shr 4, d and 15, errors) }; ok }
        return out.sortedBy { it.timeMs } }
    fun lines(l: List<Frame>) = l.map { "P25 • NAC %03X • ${kinds[it.kind]}".format(it.nac) }.distinct()
}
