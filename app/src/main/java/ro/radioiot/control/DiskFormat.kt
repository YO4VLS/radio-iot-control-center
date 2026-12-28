package ro.radioiot.control

import kotlin.random.Random

/** Creates one volume on the whole disk. Every function here erases data; the panel asks for a typed confirmation first. */
object DiskFormat { enum class Kind { FAT32, EXFAT }
    private const val MIB = 1L shl 20
    fun advise(bytes: Long) = if (bytes <= 32L * 1_100_000_000) Kind.FAT32 else Kind.EXFAT
    fun problem(k: Kind, bytes: Long, block: Int): String? = when { block != 512 && block != 4096 -> "Mărimea blocului ($block) nu este potrivită"; bytes < 64 * MIB -> "Discul este prea mic (minimum 64 MiB)"
        k == Kind.FAT32 && bytes / block > 0xffffffffL -> "FAT32 nu poate trece de 2 TB. Alege exFAT."; k == Kind.FAT32 && bytes / maxOf(block, cluster32(bytes)) < 66_000 -> "Discul este prea mic pentru FAT32. Alege exFAT."; else -> null }
    fun cleanLabel(k: Kind, s: String) = s.trim().let { if (k == Kind.FAT32) java.text.Normalizer.normalize(it, java.text.Normalizer.Form.NFD).uppercase(java.util.Locale.ROOT).filter { c -> c in 'A'..'Z' || c in '0'..'9' || c in " _-" } else it.filter { c -> c.code >= 32 && c !in "\"*/:<>?\\|" } }.take(11).trim()
    private fun cluster32(n: Long) = when { n <= 260 * MIB -> 512; n <= 8192 * MIB -> 4096; n <= 16384 * MIB -> 8192; n <= 32768 * MIB -> 16384; else -> 32768 }

    fun run(b: Blocks, k: Kind, name: String, seed: Long, step: (String, Int) -> Unit = { _, _ -> }) { problem(k, b.size, b.block)?.let { error(it) }; val rnd = Random(seed); val label = cleanLabel(k, name); val s = b.block; val mib = MIB / s; val gpt = b.count > 0xffffffffL
        step("Șterg vechea tabelă", 10); val zero = ByteArray(65536); fun clear(from: Long, n: Long, a: Int, z: Int) { var at = from; val end = from + n; while (at < end) { val c = minOf(zero.size.toLong() / s, end - at).toInt(); b.write(at, if (c * s == zero.size) zero else ByteArray(c * s)); at += c; if (at % (16 * mib) < c) step("Pregătesc volumul", a + ((z - a) * (at - from) / n).toInt()) } }
        clear(0, mib, 10, 20); clear(b.count - mib, mib, 20, 40); b.flush()
        val start = mib; val count = (b.count - start - if (gpt) mib else 0L) / mib * mib; val w = b.part(start, count)
        if (k == Kind.FAT32) fat32(w, start, label, rnd) { a, n -> clear(start + a, n, 40, 900) } else exfat(w, start, label, rnd) { a, n -> clear(start + a, n, 40, 900) }
        // The table is written last, so an interrupted format never looks like a usable disk.
        step("Scriu tabela de partiții", 930); b.flush(); val m = LE(ByteArray(s)); m.w32(440, rnd.nextInt().toLong() and 0xffffffffL); m.w8(510, 0x55); m.w8(511, 0xaa)
        if (gpt) { gpt(b, start, count, rnd); DiskReader.entry(m, 0, 0xee, 1, b.count - 1) } else DiskReader.entry(m, 0, if (k == Kind.FAT32) 0x0c else 7, start, count)
        b.write(0, m.b); b.flush(); step("Verific rezultatul", 950); val d = DiskReader.map(b); val p = d.parts.singleOrNull() ?: error("Tabela nu a fost păstrată de disc"); val c = VolumeChecker.check(b.part(p.start, p.count), p.fs); check(p.fs == (if (k == Kind.FAT32) FsKind.FAT32 else FsKind.EXFAT) && c.level == Level.GOOD && d.findings.isEmpty()) { "Discul nu a păstrat ce am scris. Poate fi defect sau cu capacitate falsă." } }

    private fun fat32(w: Blocks, start: Long, label: String, rnd: Random, clear: (Long, Long) -> Unit) { val s = w.block; val spc = maxOf(1, cluster32(w.size) / s); val align = MIB / s; var fz = 1L; var rsv = 32L
        repeat(8) { rsv = 32 + (align - (32 + 2 * fz) % align) % align; fz = maxOf(fz, (((w.count - rsv - 2 * fz) / spc + 2) * 4 + s - 1) / s) }; rsv = 32 + (align - (32 + 2 * fz) % align) % align
        val data = rsv + 2 * fz; val n = (w.count - data) / spc; check(rsv <= 65535 && n in 65525..0x0ffffff5L && (n + 2) * 4 <= fz * s) { "Discul nu se potrivește cu FAT32. Alege exFAT." }
        clear(0, data + spc); val h = LE(ByteArray(s)); h.w8(0, 0xeb); h.w8(1, 0x58); h.w8(2, 0x90); "MSWIN4.1".toByteArray().copyInto(h.b, 3); h.w16(11, s); h.w8(13, spc); h.w16(14, rsv.toInt()); h.w8(16, 2); h.w8(21, 0xf8); h.w16(24, 63); h.w16(26, 255); h.w32(28, start); h.w32(32, w.count); h.w32(36, fz); h.w32(44, 2); h.w16(48, 1); h.w16(50, 6)
        h.w8(64, 0x80); h.w8(66, 0x29); h.w32(67, rnd.nextInt().toLong() and 0xffffffffL); (label.ifEmpty { "NO NAME" }).padEnd(11).toByteArray(Charsets.US_ASCII).copyInto(h.b, 71); "FAT32   ".toByteArray().copyInto(h.b, 82); h.w8(510, 0x55); h.w8(511, 0xaa)
        val i = LE(ByteArray(s)); i.w32(0, 0x41615252); i.w32(484, 0x61417272); i.w32(488, n - 1); i.w32(492, 3); i.w8(510, 0x55); i.w8(511, 0xaa); val e = LE(ByteArray(s)); e.w8(510, 0x55); e.w8(511, 0xaa)
        val t = LE(ByteArray(s)); t.w32(0, 0x0ffffff8); t.w32(4, 0x0fffffff); t.w32(8, 0x0fffffff); w.write(rsv, t.b); w.write(rsv + fz, t.b)
        if (label.isNotEmpty()) { val r = LE(ByteArray(s)); label.padEnd(11).toByteArray(Charsets.US_ASCII).copyInto(r.b, 0); r.w8(11, 8); r.w16(24, 0x21); w.write(data, r.b) }
        w.write(6, h.b); w.write(7, i.b); w.write(8, e.b); w.write(1, i.b); w.write(2, e.b); w.write(0, h.b) }

    /** Upper case for single 16-bit characters, compressed as the specification allows: FFFF followed by a count of unchanged characters. */
    val upcase: ByteArray by lazy { val up = IntArray(65536) { c -> if (c in 0xd800..0xdfff) c else Character.toUpperCase(c).let { if (it > 0xffff) c else it } }; val o = java.io.ByteArrayOutputStream(); fun w(x: Int) { o.write(x and 255); o.write(x shr 8) }
        var i = 0; while (i < 65536) { var n = 0; while (i + n < 65536 && up[i + n] == i + n) n++; if (n > 2 && i >= 128) { val k = minOf(n, 0xffff); w(0xffff); w(k); i += k } else { w(up[i]); i++ } }; o.toByteArray() }
    private fun rotate(b: ByteArray): Long { var c = 0L; b.forEach { c = ((c shl 31 or (c ushr 1)) and 0xffffffffL) + (it.toLong() and 255) and 0xffffffffL }; return c }

    private fun exfat(w: Blocks, start: Long, label: String, rnd: Random, clear: (Long, Long) -> Unit) { val s = w.block; val size = w.size; val cl = maxOf(s, if (size <= 256 * MIB) 4096 else if (size <= 32768 * MIB) 32768 else 131072).let { var c = it; while (size / c > 16_000_000L && c < 32 * MIB) c *= 2; c }; val spc = cl / s; val align = MIB / s
        val fz = ((size / cl + 2) * 4 + s - 1) / s; val heap = (align + fz + align - 1) / align * align; val n = (w.count - heap) / spc; val up = upcase; val bitmap = (n + 7) / 8; val kb = (bitmap + cl - 1) / cl; val ku = (up.size + cl - 1L) / cl; val used = kb + ku + 1; val root = 2 + kb + ku
        clear(0, heap + used * spc); val f = LE(ByteArray((((used + 2) * 4 + s - 1) / s * s).toInt())); f.w32(0, 0xfffffff8L); f.w32(4, 0xffffffffL); var c = 2L; for (k in listOf(kb, ku, 1L)) for (i in 1..k) { f.w32((c * 4).toInt(), if (i == k) 0xffffffffL else c + 1); c++ }; w.put(align * s, f.b)
        val m = ByteArray((used / 8 + 1).toInt()); for (i in 0 until used.toInt()) m[i shr 3] = (m[i shr 3].toInt() or (1 shl (i and 7))).toByte(); fun at(x: Long): Long { return (heap + (x - 2) * spc) * s }; w.put(at(2), m); w.put(at(2 + kb), up)
        val r = LE(ByteArray(96)); r.w8(0, if (label.isEmpty()) 0x03 else 0x83); r.w8(1, label.length); label.toByteArray(Charsets.UTF_16LE).copyInto(r.b, 2); r.w8(32, 0x81); r.w32(52, 2); r.w64(56, bitmap); r.w8(64, 0x82); r.w32(68, rotate(up)); r.w32(84, 2 + kb); r.w64(88, up.size.toLong()); w.put(at(root), r.b)
        val h = LE(ByteArray(12 * s)); h.w8(0, 0xeb); h.w8(1, 0x76); h.w8(2, 0x90); "EXFAT   ".toByteArray().copyInto(h.b, 3); h.w64(64, start); h.w64(72, w.count); h.w32(80, align); h.w32(84, fz); h.w32(88, heap); h.w32(92, n); h.w32(96, root); h.w32(100, rnd.nextInt().toLong() and 0xffffffffL); h.w16(104, 0x100); h.w8(108, Integer.numberOfTrailingZeros(s)); h.w8(109, Integer.numberOfTrailingZeros(spc)); h.w8(110, 1); h.w8(111, 0x80); h.w8(112, (used * 100 / n).toInt())
        for (i in 120 until 510) h.w8(i, 0xf4); h.w8(510, 0x55); h.w8(511, 0xaa); for (i in 1..8) { h.w8((i + 1) * s - 2, 0x55); h.w8((i + 1) * s - 1, 0xaa) }; val sum = ExfatVolume.sum(h.b, 11 * s); for (i in 0 until s / 4) h.w32(11 * s + i * 4, sum); w.write(12, h.b); w.write(0, h.b) }

    private fun gpt(b: Blocks, start: Long, count: Long, rnd: Random) { val s = b.block; val e = LE(ByteArray(16384)); fun id() = rnd.nextBytes(16).also { it[7] = (it[7].toInt() and 15 or 0x40).toByte(); it[8] = (it[8].toInt() and 0x3f or 0x80).toByte() }
        intArrayOf(0xa2, 0xa0, 0xd0, 0xeb, 0xe5, 0xb9, 0x33, 0x44, 0x87, 0xc0, 0x68, 0xb6, 0xb7, 0x26, 0x99, 0xc7).forEachIndexed { i, x -> e.w8(i, x) }; id().copyInto(e.b, 16); e.w64(32, start); e.w64(40, start + count - 1); val tb = 16384 / s; val disk = id()
        fun head(my: Long, other: Long, table: Long) = LE(ByteArray(s)).also { h -> "EFI PART".toByteArray().copyInto(h.b, 0); h.w32(8, 0x10000); h.w32(12, 92); h.w64(24, my); h.w64(32, other); h.w64(40, 2L + tb); h.w64(48, b.count - 2 - tb); disk.copyInto(h.b, 56); h.w64(72, table); h.w32(80, 128); h.w32(84, 128); h.w32(88, DiskReader.crc(e.b)); h.w32(16, DiskReader.crc(h.b.copyOf(92))) }.b
        b.write(b.count - 1 - tb, e.b); b.write(b.count - 1, head(b.count - 1, 1, b.count - 1 - tb)); b.write(2, e.b); b.write(1, head(1, b.count - 1, 2)) }
}

/** Tests that need no file system. Reading never changes the disk; [capacity] erases it. */
object DiskTests {
    class Surface(val read: Long, val ms: Long, val bad: List<Long>, val slow: Int, val complete: Boolean) { val speed get() = if (ms <= 0) 0.0 else read / 1000.0 / ms
        fun findings(): List<Finding> = listOf(if (bad.isNotEmpty()) Finding(Level.BAD, "Zone care nu se pot citi: ${bad.size}", "Prima este la ${GB.text(bad.first())}. Salvează datele cât mai repede și înlocuiește discul. Zonele defecte nu se pot repara.") else Finding(Level.GOOD, if (complete) "Tot discul se citește" else "Zonele încercate se citesc", if (complete) "Nicio zonă nu a dat eroare." else "Am încercat puncte din tot discul, nu fiecare zonă."),
            Finding(Level.INFO, "Viteză de citire: %.1f MB/s".format(java.util.Locale.ROOT, speed).replace('.', ','), "Măsurată prin aplicație. Un calculator poate citi mai repede."), if (slow > 0) Finding(Level.CHECK, "Zone care răspund greu: $slow", "Peste o secundă fiecare. Poate fi începutul unui defect sau un cablu slab.") else Finding(Level.INFO, "Fără zone lente", "Niciuna nu a trecut de o secundă.")) }
    /** [points] zero reads everything. */
    fun surface(b: Blocks, points: Int, go: () -> Boolean, step: (Long, Double) -> Unit): Surface { val n = (131072 / b.block).toLong(); val total = b.count / n + if (b.count % n > 0) 1 else 0; val k = if (points <= 0) total else minOf(points.toLong(), total); var read = 0L; var ms = 0L; val bad = ArrayList<Long>(); var slow = 0; var i = 0L
        while (i < k) { if (!go()) return Surface(read, ms, bad, slow, false); val p = if (k == total) i else i * (total - 1) / maxOf(1, k - 1); val at = p * n; val c = minOf(n, b.count - at).toInt(); val t = System.nanoTime(); try { b.read(at, c); read += c.toLong() * b.block } catch (e: DiskError) { if (!e.medium) throw e; bad += at * b.block; if (bad.size >= 200) return Surface(read, ms, bad, slow, false) }
            val d = (System.nanoTime() - t) / 1_000_000; ms += d; if (d > 1000) slow++; i++; if (i % 8 == 0L || i == k) step(i * 1000 / k, if (ms > 0) read / 1000.0 / ms else 0.0) }
        return Surface(read, ms, bad, slow, k == total) }

    class Capacity(val declared: Long, val good: Long, val wraps: Boolean, val broken: Int) { val real get() = broken == 0
        fun finding() = if (real) Finding(Level.GOOD, "Capacitatea pare reală", "Toate punctele încercate până la ${GB.text(declared)} au păstrat datele.") else Finding(Level.BAD, if (wraps) "Capacitate falsă" else "Discul nu păstrează datele", if (wraps) "Declară ${GB.text(declared)}, dar scrierile se suprapun. Sigur este doar până pe la ${GB.text(good)}. Nu pune date importante pe el." else "$broken puncte nu au păstrat ce am scris. Primul este după ${GB.text(good)}.") }
    private const val TAG = 0x5249544f54455354L
    private fun mark(o: ByteArray, at: Int, block: Int, lba: Long, salt: Long) { val h = LE(o); val x = (salt xor lba * 0x5851f42d4c957f2dL); for (i in 24 until block) o[at + i] = (x ushr (i and 7) * 8).toByte(); h.w64(at, TAG); h.w64(at + 8, salt); h.w64(at + 16, lba) }
    /** The block whose mark is found here: its own number, another one, or -1 when it is not our mark. */
    private fun whose(d: ByteArray, at: Int, block: Int, salt: Long): Long { val h = LE(d); if (h.u64(at) != TAG || h.u64(at + 8) != salt) return -1; val l = h.u64(at + 16); val w = ByteArray(block); mark(w, 0, block, l, salt); for (i in 0 until block) if (w[i] != d[at + i]) return -1; return l }
    /** Writes different marks over the disk and then reads them all back; a disk with false capacity returns the mark of another place.
     *  Small memories repeat at a power of two, so for each power two places are marked that would fall on each other. */
    fun capacity(b: Blocks, points: Int, salt: Long, go: () -> Boolean, step: (String, Int) -> Unit): Capacity { val last = b.count - 1; val low = minOf(b.count / 4, 64L * 1024 * 1024 / b.block); val l = java.util.TreeSet<Long>(); val k = minOf(points.toLong(), b.count); for (i in 0 until k) l += i * last / maxOf(1, k - 1)
        var p = 1L; while (p <= last) { l += p; l += p - 1; if (p > low) { val y = last - p; l += y; l += y / 2; l += p + y / 2; l += y / 2 + p / 2 }; p *= 2 }; val all = l.filter { it in 1..last }
        fun halt() { if (!go()) throw InterruptedException() }; val one = ByteArray(b.block)
        all.forEachIndexed { i, x -> halt(); mark(one, 0, b.block, x, salt); b.write(x, one); if (i % 8 == 0) step("Scriu semne: ${i + 1} din ${all.size}", 500 * i / all.size) }; b.flush()
        // Marks still kept in the controller's memory would hide a false capacity.
        val push = ByteArray(65536) { 0x5a }; val per = 65536L / b.block; if (low > per * 4) for (i in 0 until minOf(512L, low / per - 1)) { halt(); b.write(1 + i * per, push) }; b.flush()
        return readBack(b, all.filter { it > low + per }, salt, ::halt, step) }
    private fun readBack(b: Blocks, check: List<Long>, salt: Long, halt: () -> Unit, step: (String, Int) -> Unit): Capacity { var broken = 0; var period = 0L; var first = -1L; var before = 0L
        check.forEachIndexed { i, x -> halt(); val w = try { whose(b.read(x, 1), 0, b.block, salt) } catch (e: DiskError) { if (!e.medium) throw e; -1L }
            if (w != x) { broken++; if (first < 0) first = x; if (w >= 0) { val d = kotlin.math.abs(w - x); if (period == 0L || d < period) period = d } } else if (first < 0) before = x; if (i % 8 == 0) step("Citesc înapoi: ${i + 1} din ${check.size}", 500 + 500 * i / maxOf(1, check.size)) }
        return Capacity(b.size, if (broken == 0) b.size else (if (period > 0) period else before) * b.block, period > 0, broken) }
    /** Fills the whole disk and reads all of it. Slow, but it leaves no untested place. */
    fun fill(b: Blocks, salt: Long, go: () -> Boolean, step: (String, Int) -> Unit): Capacity { val n = 131072L / b.block; val d = ByteArray(131072); var at = 0L; fun halt() { if (!go()) throw InterruptedException() }
        while (at < b.count) { halt(); val c = minOf(n, b.count - at).toInt(); for (i in 0 until c) mark(d, i * b.block, b.block, at + i, salt); b.write(at, if (c == n.toInt()) d else d.copyOf(c * b.block)); at += c; step("Scriu tot discul: ${GB.text(at * b.block)} din ${GB.text(b.size)}", (at * 500 / b.count).toInt()) }; b.flush()
        var broken = 0; var first = -1L; var period = 0L; at = 0; while (at < b.count) { halt(); val c = minOf(n, b.count - at).toInt(); val r = try { b.read(at, c) } catch (e: DiskError) { if (!e.medium) throw e; null }
            if (r == null) { broken += c; if (first < 0) first = at } else for (i in 0 until c) { val w = whose(r, i * b.block, b.block, salt); if (w != at + i) { if (broken < Int.MAX_VALUE) broken++; if (first < 0) first = at + i; if (w >= 0) { val x = kotlin.math.abs(w - at - i); if (period == 0L || x < period) period = x } } }
            at += c; step("Citesc tot discul: ${GB.text(at * b.block)} din ${GB.text(b.size)}", 500 + (at * 500 / b.count).toInt()) }
        return Capacity(b.size, if (broken == 0) b.size else (if (period > 0) period else first) * b.block, period > 0, broken) }
}
open class DiskError(message: String, val medium: Boolean, val key: Int = 0) : java.io.IOException(message)
