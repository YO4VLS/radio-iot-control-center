package ro.radioiot.control

/** One programme or data service of a multiplex. [kind] is "DAB+", "DAB" or "date"; [kbps] is 0 when not known. */
data class DabService(val id: Long, val name: String, val kind: String, val kbps: Int)
data class DabEnsemble(val id: Int, val name: String, val services: List<DabService>) {
    /** Every announced service has its name. */
    val complete get() = name.isNotEmpty() && services.isNotEmpty() && services.all { it.name.isNotEmpty() }
    val code get() = "%04X".format(java.util.Locale.ROOT, id)
}

/** Reads the information blocks of EN 300 401, clauses 5, 6 and 8: identity, names, services and their capacity. */
internal class DabFic {
    private class Service { var name = ""; var kind = ""; var channel = -1; var seen = 0 }
    private var id = -1; private var other = -1; private var name = ""
    private val services = java.util.TreeMap<Long, Service>(); private val names = HashMap<Long, String>(); private val rates = HashMap<Int, Int>()

    fun ensemble(): DabEnsemble? = if (id < 0) null else DabEnsemble(id, name, services.filter { it.value.seen > 1 }.map { (k, s) -> DabService(k, names[k].orEmpty(), s.kind, rates[s.channel] ?: 0) })

    /** The 30 bytes of a block whose checksum was correct. */
    fun block(b: ByteArray) { var at = 0
        while (at < 30) { val h = b[at].toInt() and 255; if (h == 255) return; val size = h and 31; if (size == 0 || at + 1 + size > 30) return
            when (h shr 5) { 0 -> info(b, at + 1, at + 1 + size); 1 -> label(b, at + 1, at + 1 + size) }; at += 1 + size } }
    private fun n(b: ByteArray, at: Int, count: Int): Long { var v = 0L; for (i in at until at + count) v = v shl 8 or (b[i].toLong() and 255); return v }

    private fun info(b: ByteArray, from: Int, end: Int) {
        val h = b[from].toInt() and 255; var at = from + 1
        // The next arrangement of the multiplex and other multiplexes are not what is received now.
        if (h and 0xc0 != 0) return; val long = h and 0x20 != 0
        when (h and 31) {
            0 -> { if (end - at < 4) return; val e = n(b, at, 2).toInt(); if (e == id) { other = -1; return }
                // Another identity counts only when it is repeated.
                if (id < 0 || other == e) { id = e; other = -1; name = ""; services.clear(); names.clear(); rates.clear() } else other = e }
            1 -> while (at + 3 <= end) { val v = n(b, at, 3).toInt(); val channel = v shr 18
                if (v and 0x80 == 0) { rates.remove(channel); at += 3 } else { if (at + 4 > end) return; val w = n(b, at, 4).toInt(); val size = w and 1023; val level = w shr 10 and 3
                    val kbps = when (w shr 12 and 7) { 0 -> size * 8 / intArrayOf(12, 8, 6, 4)[level]; 1 -> size * 32 / intArrayOf(27, 21, 18, 15)[level]; else -> 0 }
                    rates[channel] = kbps; at += 4 } }
            2 -> { if (id < 0) return; val wide = if (long) 4 else 2
                while (at + wide + 1 <= end) { val sid = n(b, at, wide); at += wide; val count = b[at++].toInt() and 15; if (at + 2 * count > end) return
                    val s = services.getOrPut(sid) { Service() }; if (s.seen < 9) s.seen++
                    for (i in 0 until count) { val c = n(b, at, 2).toInt(); at += 2; if (c and 2 == 0) continue
                        when (c shr 14) { 0 -> { s.kind = when (c shr 8 and 63) { 63 -> "DAB+"; 0 -> "DAB"; else -> "audio" }; s.channel = c shr 2 and 63 }; 1 -> { s.kind = "date"; s.channel = c shr 2 and 63 }; else -> s.kind = "date" } } } }
        }
    }
    private fun label(b: ByteArray, from: Int, end: Int) {
        val h = b[from].toInt() and 255; if (h and 8 != 0) return; val wide = when (h and 7) { 0, 1 -> 2; 5 -> 4; else -> return }
        if (end - from < 1 + wide + 16) return; val key = n(b, from + 1, wide); val text = text(b, from + 1 + wide, h shr 4)
        if (h and 7 == 0) { if (key.toInt() == id) name = text } else if (id >= 0) names[key] = text
    }
    companion object {
        // The character set of TS 101 756, annex C; values 0–31 and 128–255.
        private const val LOW = " ĘĮŲĂĖĎȘȚĊ  ĠĹŻŃąęįųăėďșțċŇĚġĺż "
        private const val HIGH = "áàéèíìóòúùÑÇŞß¡Ÿâäêëîïôöûüñçşğıÿ" + "ĶŅ©ĢĞěňőŐ€£\$ĀĒĪŪķņĻģļİńűŰ¿ľ°āēīū" + "ÁÀÉÈÍÌÓÒÚÙŘČŠŽÐĿÂÄÊËÎÏÔÖÛÜřčšžđŀ" + "ÃÅÆŒŷÝÕØÞŊŔĆŚŹŤðãåæœŵýõøþŋŕćśźťħ"
        private const val ODD = "\$ł\\Ů^Ł`Ą{«|ů}»~Ľ\u007fĦ"
        fun text(b: ByteArray, at: Int, set: Int): String = (if (set == 15) String(b, at, 16, Charsets.UTF_8) else String(CharArray(16) { i -> val v = b[at + i].toInt() and 255
            when { v < 32 -> LOW[v]; v > 127 -> HIGH[v - 128]; else -> { val c = v.toChar(); val o = ODD.indexOf(c); if (o >= 0 && o % 2 == 0) ODD[o + 1] else c } } })).replace('\u0000', ' ').trim()
    }
}

/** The last state of the decoder and the multiplexes identified so far. */
object DabBook {
    data class Entry(val block: String, val ensemble: DabEnsemble, val first: Long, val last: Long)
    @Volatile private var live: Pair<Long, DabState>? = null
    fun put(hz: Long, s: DabState) { live = hz to s }
    fun clear() { live = null }
    fun at(hz: Long): DabState? = live?.takeIf { it.first == hz }?.second

    /** Adds [e] to the saved text and returns the new text. Names already known are kept when the new reading misses them. */
    fun add(saved: String, block: String, e: DabEnsemble, now: Long): String { val all = parse(saved).associateBy { it.block }.toMutableMap(); val old = all[block]?.takeIf { it.ensemble.id == e.id }
        val known = old?.ensemble?.services?.associateBy { it.id }.orEmpty()
        val joined = e.copy(name = e.name.ifEmpty { old?.ensemble?.name.orEmpty() }, services = if (e.services.isEmpty()) old?.ensemble?.services.orEmpty() else e.services.map { s -> if (s.name.isEmpty()) s.copy(name = known[s.id]?.name.orEmpty()) else s })
        all[block] = Entry(block, joined, old?.first ?: now, now); return format(PanoScan.dab.mapNotNull { all[it.name] }) }
    fun parse(s: String): List<Entry> = s.lines().mapNotNull { l -> val p = l.split('|'); if (p.size != 6 || PanoScan.dab.none { it.name == p[0] }) null else runCatching {
        Entry(p[0], DabEnsemble(p[1].toInt(16), un(p[2]), p[5].split(';').filter { it.isNotEmpty() }.map { x -> val q = x.split(','); DabService(q[0].toLong(16), un(q[1]), un(q[2]), q[3].toInt()) }), p[3].toLong(), p[4].toLong()) }.getOrNull() }
    fun format(l: List<Entry>) = l.joinToString("\n") { x -> "${x.block}|${x.ensemble.code}|${esc(x.ensemble.name)}|${x.first}|${x.last}|" + x.ensemble.services.joinToString(";") { "${it.id.toString(16)},${esc(it.name)},${esc(it.kind)},${it.kbps}" } }
    private fun esc(s: String) = java.net.URLEncoder.encode(s, "UTF-8"); private fun un(s: String) = java.net.URLDecoder.decode(s, "UTF-8")
    /** "1 post", "3 posturi", "20 de posturi". */
    fun count(n: Int) = if (n == 1) "1 post" else if (n == 0 || n % 100 in 1..19) "$n posturi" else "$n de posturi"
}
