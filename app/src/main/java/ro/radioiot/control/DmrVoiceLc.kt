package ro.radioiot.control

/**
 * ETSI TS 102 361-1: what a DMR voice transmission repeats about itself while someone talks. A voice superframe has six bursts, 60 ms apart;
 * A carries the voice sync, B to E carry the embedded signalling (EMB) and a quarter each of a link control (LC). The CACH before every
 * burst of a repeater tells the time slot. The speech bits are never read.
 */
internal object DmrVoiceLc {
    /** Quadratic residue code (16,7,6): color code, one flag and the position of the LC fragment. */
    fun emb(value: Int): Int { require(value in 0..127); var r = value shl 8; for (i in 14 downTo 8) if (r and (1 shl i) != 0) r = r xor (0x139 shl (i - 8)); val c = value shl 8 or r; return c shl 1 or (Integer.bitCount(c) and 1) }
    private val embs = IntArray(128) { emb(it) }
    fun readEmb(word: Int): Int? = embs.indexOfFirst { Integer.bitCount(it xor (word and 0xffff)) <= 2 }.takeIf { it >= 0 }

    /** Hamming (7,4) of the CACH: access type, slot, two bits of position. Bits in the order of transmission, 24 of them. Slot 1 or 2. */
    fun slot(cach: BooleanArray): Int? {
        if (cach.size != 24) return null
        val b = intArrayOf(0, 4, 8, 12, 14, 18, 22).map { if (cach[it]) 1 else 0 }
        // A single error is not repaired here: one slot number is asked from several bursts and the majority wins.
        if (b[0] xor b[1] xor b[2] != b[4] || b[1] xor b[2] xor b[3] != b[5] || b[0] xor b[1] xor b[3] != b[6]) return null
        return b[1] + 1
    }

    private val checks = arrayOf(intArrayOf(0, 1, 2, 3, 5, 7, 8), intArrayOf(1, 2, 3, 4, 6, 8, 9), intArrayOf(2, 3, 4, 5, 7, 9, 10), intArrayOf(0, 1, 2, 4, 6, 7, 10), intArrayOf(0, 2, 5, 6, 8, 9, 10))
    private val columns = IntArray(16) { c -> if (c > 10) 1 shl (c - 11) else checks.foldIndexed(0) { i, a, k -> if (c in k) a or (1 shl i) else a } }

    /** 128 bits of four fragments -> 9 bytes of LC. Written by columns; seven rows Hamming (16,11,4), one row of parity, then a 5-bit sum. */
    fun lc(raw: BooleanArray): ByteArray? {
        if (raw.size != 128) return null
        val m = Array(8) { r -> BooleanArray(16) { c -> raw[c * 8 + r] } }
        for (r in 0..6) { var s = 0; for (c in 0..15) if (m[r][c]) s = s xor columns[c]
            if (s != 0) { val c = columns.indexOf(s); if (c < 0) return null; m[r][c] = !m[r][c] } }
        for (c in 0..15) if (m.count { it[c] } % 2 != 0) return null
        val out = ByteArray(9); var n = 0; var sum = 0
        for (r in 0..6) for (c in 0 until if (r < 2) 11 else 10) { if (m[r][c]) out[n / 8] = (out[n / 8].toInt() or (1 shl (7 - n % 8))).toByte(); n++ }
        for (r in 2..6) sum = sum shl 1 or if (m[r][10]) 1 else 0
        return out.takeIf { o -> o.sumOf { it.toInt() and 255 } % 31 == sum }
    }
}

/** Name sent by the station itself (talker alias), in one to four link controls between the ordinary ones. State is kept for each slot. */
internal class DmrAliases {
    private class Track { val part = arrayOfNulls<ByteArray>(4); var last = 0L; var source: Int? = null; fun drop() { part.fill(null) } }
    private val tracks = HashMap<String, Track>()
    fun clear() = tracks.clear()
    /** A header or a terminator starts anew, so that the name of one station is never put on the next. */
    fun edge(color: Int, slot: Int?) { tracks.remove("$color/$slot") }
    /** Alias known for this voice, or null. [at] is in milliseconds and grows. */
    fun feed(v: DmrSlotDecoder.Voice, at: Long): String? {
        val t = tracks.getOrPut("${v.color}/${v.slot}") { Track() }
        if (at - t.last > GAP) { t.drop(); t.source = null }; t.last = maxOf(at, t.last)
        v.call?.let { if (t.source != null && t.source != it.sourceId) t.drop(); t.source = it.sourceId }
        val b = v.lc; val n = b?.let { (it[0].toInt() and 63) - 4 } ?: -1
        if (b != null && n in 0..3 && b[0].toInt() and 0x80 == 0 && b[1].toInt() == 0) { val p = b.copyOfRange(2, 9)
            if (n == 0 && t.part[0]?.contentEquals(p) == false) t.drop(); t.part[n] = p }
        return text(t.part)
    }
    companion object {
        private const val GAP = 5000L
        fun text(part: Array<ByteArray?>): String? {
            val head = part[0] ?: return null; val format = head[0].toInt() shr 6 and 3; val size = head[0].toInt() shr 1 and 31
            val bits = when (format) { 0 -> 7 + size * 7; 3 -> 8 + size * 16; else -> 8 + size * 8 }
            val need = (bits + 55) / 56; if (size == 0 || need > 4 || (0 until need).any { part[it] == null }) return null
            val all = (0 until need).flatMap { part[it]!!.toList() }.toByteArray()
            val s = when (format) {
                0 -> String(CharArray(size) { i -> (0..6).fold(0) { a, k -> val p = 7 + i * 7 + k; a shl 1 or (all[p / 8].toInt() shr (7 - p % 8) and 1) }.toChar() })
                1 -> String(all, 1, size, Charsets.ISO_8859_1); 2 -> String(all, 1, size, Charsets.UTF_8); else -> String(all, 1, size * 2, Charsets.UTF_16BE) }
            return s.trim { it <= ' ' }.takeIf { it.isNotEmpty() && it.none { c -> c.isISOControl() || c == '\uFFFD' } }
        }
    }
}

internal object DmrText {
    fun call(c: DmrLinkControl.Call) = "ID ${c.sourceId} → ${if (c.group) "TG" else "ID"} ${c.destinationId}" + if (c.privacy) " • privacy semnalată" else ""
    fun slot(n: Int?) = n?.let { "Slot $it • " }.orEmpty()
    /** One line for each talker; a stretch of speech without a readable LC is told only when nothing better is known for that slot. */
    fun voices(l: List<DmrSlotDecoder.Voice>, base: Long, names: DmrAliases, bursts: List<DmrSlotDecoder.Burst> = emptyList()): List<String> {
        val edges = bursts.filter { it.type in 1..2 }.sortedBy { it.timeMs }.toMutableList(); val out = LinkedHashMap<String, LinkedHashMap<DmrLinkControl.Call?, String?>>()
        for (v in l.sortedBy { it.timeMs }) { while (edges.isNotEmpty() && edges[0].timeMs < v.timeMs) edges.removeAt(0).let { names.edge(it.color, it.slot) }
            val name = names.feed(v, base + v.timeMs); val m = out.getOrPut("Voce • ${slot(v.slot)}CC ${v.color}") { LinkedHashMap() }; val key = v.call ?: m.keys.lastOrNull { it != null }; m[key] = name ?: m[key] }
        edges.forEach { names.edge(it.color, it.slot) }
        return out.flatMap { (head, m) -> m.filter { it.key != null || m.size == 1 }.map { (c, name) -> listOfNotNull(head, c?.let(::call), name?.let { "nume „$it”" }).joinToString(" • ") } }
    }
}
