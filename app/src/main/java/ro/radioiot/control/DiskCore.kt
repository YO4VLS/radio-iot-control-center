package ro.radioiot.control

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TreeMap
import java.util.zip.CRC32

/** A disk or a partition seen as numbered blocks. */
abstract class Blocks { abstract val block: Int; abstract val count: Long
    abstract fun read(lba: Long, n: Int): ByteArray
    abstract fun write(lba: Long, data: ByteArray)
    open fun flush() {}
    val size get() = count * block
    fun bytes(off: Long, len: Int): ByteArray { require(off >= 0 && len >= 0 && off + len <= size) { "Citire în afara discului" }; if (len == 0) return ByteArray(0)
        val a = off / block; val z = (off + len - 1) / block; val b = read(a, (z - a + 1).toInt()); val s = (off - a * block).toInt(); return if (s == 0 && b.size == len) b else b.copyOfRange(s, s + len) }
    fun put(off: Long, d: ByteArray) { require(off >= 0 && off + d.size <= size) { "Scriere în afara discului" }; if (d.isEmpty()) return; val a = off / block; val z = (off + d.size - 1) / block; val whole = off % block == 0L && d.size % block == 0
        if (whole) write(a, d) else { val b = read(a, (z - a + 1).toInt()); d.copyInto(b, (off - a * block).toInt()); write(a, b) } }
    fun part(start: Long, n: Long): Blocks = Window(this, start, n)
    private class Window(val base: Blocks, val start: Long, override val count: Long) : Blocks() { override val block get() = base.block
        init { require(start >= 0 && count > 0 && start + count <= base.count) { "Partiție în afara discului" } }
        override fun read(lba: Long, n: Int): ByteArray { require(lba >= 0 && lba + n <= count); return base.read(start + lba, n) }
        override fun write(lba: Long, data: ByteArray) { require(lba >= 0 && lba + data.size / block <= count); base.write(start + lba, data) } }
}

/** Collects changed blocks in memory. The disk is written only by [commit], after the owner agrees. */
class Overlay(val base: Blocks) : Blocks() { override val block get() = base.block; override val count get() = base.count
    val changed = TreeMap<Long, ByteArray>(); var freed = 0L
    override fun read(lba: Long, n: Int): ByteArray { val b = base.read(lba, n); changed.subMap(lba, lba + n).forEach { (l, d) -> d.copyInto(b, ((l - lba) * block).toInt()) }; return b }
    override fun write(lba: Long, data: ByteArray) { require(data.size % block == 0 && lba >= 0 && lba + data.size / block <= count)
        for (i in 0 until data.size / block) changed[lba + i] = data.copyOfRange(i * block, (i + 1) * block); check(changed.size.toLong() * block <= 96L * 1024 * 1024) { "Reparația este prea mare pentru telefon" } }
    /** Blocks that really differ from the disk, grouped: position, old content, new content. */
    fun diff(): List<Triple<Long, ByteArray, ByteArray>> { val out = ArrayList<Triple<Long, ByteArray, ByteArray>>(); var run = ArrayList<Long>()
        fun close() { if (run.isEmpty()) return; val old = base.read(run[0], run.size); val new = ByteArray(old.size); run.forEachIndexed { i, l -> changed[l]!!.copyInto(new, i * block) }; if (!old.contentEquals(new)) out += Triple(run[0], old, new); run = ArrayList() }
        changed.keys.forEach { if (run.isNotEmpty() && (it != run.last() + 1 || run.size >= 64)) close(); run.add(it) }; close(); return out }
    companion object { /** Writes and reads back every piece. */
        fun commit(to: Blocks, d: List<Triple<Long, ByteArray, ByteArray>>, step: (Int) -> Unit = {}) { d.forEachIndexed { i, (l, _, n) -> to.write(l, n); step(i) }; to.flush(); d.forEach { (l, _, n) -> check(to.read(l, n.size / to.block).contentEquals(n)) { "Discul nu a păstrat ce am scris. Nu îl mai folosi pentru date importante." } } } }
}

class Fix(val title: String, val detail: String, val safe: Boolean, val run: (Overlay) -> Unit)
class DiskPart(val number: Int, val start: Long, val count: Long, val type: String, val fs: FsKind, val label: String)
class DiskMap(val table: String, val parts: List<DiskPart>, val findings: List<Finding>, val fixes: List<Fix>)
enum class FsKind(val text: String, val checks: Boolean = false) { FAT12("FAT12", true), FAT16("FAT16", true), FAT32("FAT32", true), EXFAT("exFAT", true), NTFS("NTFS"), BITLOCKER("BitLocker, criptat"), EXT("ext2/3/4 (Linux)"), F2FS("F2FS (Linux, Android)"), BTRFS("Btrfs (Linux)"), XFS("XFS (Linux)"), APFS("APFS (Apple)"), HFS("HFS+ (Apple)"), LUKS("LUKS, criptat (Linux)"), ISO("Imagine CD/DVD (ISO 9660)"), UNKNOWN("necunoscut sau stricat") }

class LE(val b: ByteArray) { fun u8(i: Int) = b[i].toInt() and 255; fun u16(i: Int) = u8(i) or (u8(i + 1) shl 8); fun u32(i: Int) = u16(i).toLong() or (u16(i + 2).toLong() shl 16); fun u64(i: Int) = u32(i) or (u32(i + 4) shl 32)
    fun w8(i: Int, v: Int) { b[i] = v.toByte() }; fun w16(i: Int, v: Int) { w8(i, v); w8(i + 1, v shr 8) }; fun w32(i: Int, v: Long) { w16(i, (v and 0xffff).toInt()); w16(i + 2, (v shr 16 and 0xffff).toInt()) }; fun w64(i: Int, v: Long) { w32(i, v and 0xffffffffL); w32(i + 4, v ushr 32) }
    fun text(i: Int, n: Int) = String(b, i, n, Charsets.ISO_8859_1); val signed get() = u8(510) == 0x55 && u8(511) == 0xaa }

object DiskReader {
    fun crc(b: ByteArray) = CRC32().run { update(b); value }
    private fun first(b: Blocks) = LE(b.bytes(0, maxOf(512, b.block)))

    /** Recognises a file system by its documented signatures only. */
    fun detect(b: Blocks): FsKind { val s = first(b)
        when (s.text(3, 8)) { "EXFAT   " -> return FsKind.EXFAT; "NTFS    " -> return FsKind.NTFS; "-FVE-FS-" -> return FsKind.BITLOCKER }
        FatVolume.geometry(s)?.let { return when (it.bits) { 12 -> FsKind.FAT12; 16 -> FsKind.FAT16; else -> FsKind.FAT32 } }
        if (s.text(0, 4) == "XFSB") return FsKind.XFS; if (s.text(0, 4) == "LUKS") return FsKind.LUKS; if (s.text(32, 4) == "NXSB") return FsKind.APFS
        if (b.size >= 0x12000) { val e = LE(b.bytes(0x400, 0x400)); if (e.u16(0x38) == 0xef53) return FsKind.EXT; if (e.u32(0) == 0xf2f52010L) return FsKind.F2FS; if (e.text(0, 2) == "H+" || e.text(0, 2) == "HX") return FsKind.HFS
            if (LE(b.bytes(0x10040, 8)).text(0, 8) == "_BHRfS_M") return FsKind.BTRFS; if (LE(b.bytes(0x8001, 5)).text(0, 5) == "CD001") return FsKind.ISO }
        return FsKind.UNKNOWN }
    fun label(b: Blocks, k: FsKind): String = runCatching { when (k) { FsKind.EXT -> LE(b.bytes(0x478, 16)).text(0, 16).takeWhile { it.code != 0 }; FsKind.FAT12, FsKind.FAT16, FsKind.FAT32 -> FatVolume(b).label(); FsKind.EXFAT -> ExfatVolume(b).label(); else -> "" } }.getOrDefault("").trim()

    private fun mbrType(t: Int) = when (t) { 1 -> "FAT12"; 4, 6, 0x0e -> "FAT16"; 0x0b, 0x0c -> "FAT32"; 7 -> "exFAT sau NTFS"; 0x82 -> "Linux swap"; 0x83 -> "Linux"; 0xee -> "protecție GPT"; 0xef -> "EFI"; 0xaf -> "Apple"; else -> "tip %02X".format(t) }
    private fun gptType(g: ByteArray) = when (guid(g)) { "EBD0A0A2-B9E5-4433-87C0-68B6B72699C7" -> "Date"; "C12A7328-F81F-11D2-BA4B-00A0C93EC93B" -> "EFI"; "0FC63DAF-8483-4772-8E79-3D69D8477DE4" -> "Linux"; "E3C9E316-0B5C-4DB8-817D-F92DF00215AE" -> "Rezervată Microsoft"; "7C3457EF-0000-11AA-AA11-00306543ECAC" -> "Apple APFS"; "48465300-0000-11AA-AA11-00306543ECAC" -> "Apple HFS+"; else -> "Alt tip" }
    private fun guid(g: ByteArray): String { val p = LE(g); return "%08X-%04X-%04X-%s-%s".format(p.u32(0), p.u16(4), p.u16(6), g.slice(8..9).joinToString("") { "%02X".format(it) }, g.slice(10..15).joinToString("") { "%02X".format(it) }) }

    private class Gpt(val at: Long, val head: LE, val entries: ByteArray)
    private fun gpt(b: Blocks, at: Long): Gpt? = runCatching { if (at < 1 || at >= b.count) return null; val h = LE(b.read(at, 1)); if (h.text(0, 8) != "EFI PART") return null; val n = h.u32(12).toInt(); if (n !in 92..b.block) return null
        val c = LE(h.b.copyOf(n)); c.w32(16, 0); if (crc(c.b) != h.u32(16) || h.u64(24) != at) return null
        val k = h.u32(80); val z = h.u32(84); if (k !in 1..1024 || z !in 128..4096 || z % 8 != 0L) return null; val e = b.bytes(h.u64(72) * b.block, (k * z).toInt()); if (crc(e) != h.u32(88)) null else Gpt(at, h, e) }.getOrNull()
    private fun moved(g: Gpt, my: Long, other: Long, table: Long, block: Int): ByteArray { val h = LE(g.head.b.copyOf(block)); val n = h.u32(12).toInt(); h.w64(24, my); h.w64(32, other); h.w64(72, table); h.w32(16, 0); h.w32(16, crc(h.b.copyOf(n))); return h.b }
    private fun padded(e: ByteArray, block: Int) = e.copyOf((e.size + block - 1) / block * block)
    internal fun entry(m: LE, i: Int, type: Int, start: Long, n: Long) { val p = 446 + 16 * i; m.w8(p, 0); m.w8(p + 1, 0xfe); m.w8(p + 2, 0xff); m.w8(p + 3, 0xff); m.w8(p + 4, type); m.w8(p + 5, 0xfe); m.w8(p + 6, 0xff); m.w8(p + 7, 0xff); m.w32(p + 8, start); m.w32(p + 12, minOf(n, 0xffffffffL)) }

    fun map(b: Blocks): DiskMap { val f = ArrayList<Finding>(); val fixes = ArrayList<Fix>(); val s = first(b)
        fun make(i: Int, st: Long, n: Long, t: String, name: String = ""): DiskPart? { if (st < 1 || n < 1 || st >= b.count) return null
            if (st + n > b.count) { f += Finding(Level.BAD, "Partiția $i depășește discul", "Tabela promite mai mult spațiu decât are discul. Se întâmplă după o copiere de pe un disc mai mare sau la un disc cu capacitate falsă."); return DiskPart(i, st, b.count - st, t, runCatching { detect(b.part(st, b.count - st)) }.getOrDefault(FsKind.UNKNOWN), name) }
            val w = b.part(st, n); val k = runCatching { detect(w) }.getOrDefault(FsKind.UNKNOWN); return DiskPart(i, st, n, t, k, label(w, k).ifEmpty { name }) }
        val a = gpt(b, 1); val z = gpt(b, a?.head?.u64(32) ?: (b.count - 1)) ?: gpt(b, b.count - 1)
        if (a != null || z != null) { val g = a ?: z!!; val k = g.head.u32(80).toInt(); val sz = g.head.u32(84).toInt(); val e = LE(g.entries); val parts = ArrayList<DiskPart>()
            for (i in 0 until k) { val p = i * sz; if ((0 until 16).all { e.u8(p + it) == 0 }) continue; val name = String(e.b, p + 56, 72, Charsets.UTF_16LE).takeWhile { it.code != 0 }; make(i + 1, e.u64(p + 32), e.u64(p + 40) - e.u64(p + 32) + 1, gptType(e.b.copyOfRange(p, p + 16)), name)?.let { parts += it } }
            val tableBlocks = padded(g.entries, b.block).size / b.block
            if (a == null) { f += Finding(Level.BAD, "Tabela GPT principală este stricată", "Copia de la sfârșitul discului este bună și o poate reface."); if (g.head.u64(40) >= 2 + tableBlocks) fixes += Fix("Refă tabela GPT din copie", "Scrie tabela de la începutul discului. Partițiile și fișierele nu se ating.", true) { o -> o.write(2, padded(g.entries, b.block)); o.write(1, moved(g, 1, g.at, 2, b.block)) } }
            else if (z == null) { val table = b.count - 1 - tableBlocks; f += Finding(Level.CHECK, "Copia tabelei GPT lipsește sau este stricată", "Discul merge, dar fără plasă de siguranță."); if (table > parts.maxOfOrNull { it.start + it.count - 1 } ?: 0L) fixes += Fix("Refă copia tabelei GPT", "Scrie copia la sfârșitul discului, în spațiu nefolosit.", true) { o -> val h = LE(moved(g, 1, b.count - 1, 2, b.block)); h.w64(48, table - 1); h.w64(72, g.head.u64(72)); h.w32(16, 0); h.w32(16, crc(h.b.copyOf(h.u32(12).toInt()))); o.write(1, h.b); o.write(table, padded(g.entries, b.block)); o.write(b.count - 1, moved(Gpt(1, h, g.entries), b.count - 1, 1, table, b.block)) } }
            if (!s.signed || (0..3).none { s.u8(446 + 16 * it + 4) == 0xee }) { f += Finding(Level.CHECK, "Lipsește semnul de protecție GPT", "Unele aparate pot crede că discul este gol."); if (!s.signed || (0..3).all { s.u8(446 + 16 * it + 4) == 0 }) fixes += Fix("Pune semnul de protecție", "Scrie primul sector al discului.", true) { o -> val m = LE(o.read(0, 1)); entry(m, 0, 0xee, 1, b.count - 1); m.w8(510, 0x55); m.w8(511, 0xaa); o.write(0, m.b) } }
            return DiskMap("GPT", parts, f, fixes) }
        val whole = detect(b); if (whole != FsKind.UNKNOWN) return DiskMap("fără tabelă, tot discul este un singur volum", listOf(DiskPart(1, 0, b.count, "întreg discul", whole, label(b, whole))), f, fixes)
        val parts = ArrayList<DiskPart>()
        if (s.signed) for (i in 0..3) { val p = 446 + 16 * i; val t = s.u8(p + 4); if (t == 0 || s.u8(p) and 0x7f != 0) continue; val st = s.u32(p + 8); val n = s.u32(p + 12)
            if (t == 5 || t == 0x0f || t == 0x85) { var at = st; var no = 5; for (step in 0 until 32) { if (at < 1 || at >= b.count) break; val e = LE(b.read(at, 1)); if (!e.signed) break; if (e.u8(450) != 0) make(no++, at + e.u32(454), e.u32(458), mbrType(e.u8(450)))?.let { parts += it }; if (e.u8(466) == 0 || e.u32(470) == 0L) break; at = st + e.u32(470) } }
            else make(i + 1, st, n, mbrType(t))?.let { parts += it } }
        if (parts.isEmpty()) { val hit = listOf(63L, 2048L, 8192L, 16384L, 32768L, 65536L).map { it * 512 / b.block }.distinct().firstNotNullOfOrNull { st -> if (st < 1 || st >= b.count) null else { val w = b.part(st, b.count - st); val k = runCatching { detect(w) }.getOrDefault(FsKind.UNKNOWN); val n = runCatching { when (k) { FsKind.EXFAT -> ExfatVolume(w).volumeBytes / b.block; FsKind.FAT16, FsKind.FAT32 -> FatVolume(w).volumeBytes / b.block; FsKind.NTFS -> LE(w.bytes(0, 512)).u64(40) + 1; else -> 0L } }.getOrDefault(0L); if (n in 1..minOf(w.count, 0xffffffffL)) Triple(st, n, k) else null } }
            if (hit != null) { val (st, n, k) = hit; f += Finding(Level.BAD, "Tabela de partiții lipsește, dar datele se văd", "Am găsit un volum ${k.text} care începe unde ar trebui. Tabela se poate reface."); fixes += Fix("Refă tabela de partiții", "Scrie numai primul sector al discului: o partiție ${k.text}.", true) { o -> val m = LE(ByteArray(b.block)); entry(m, 0, when (k) { FsKind.FAT32 -> 0x0c; FsKind.FAT16 -> 0x0e; else -> 7 }, st, n); m.w8(510, 0x55); m.w8(511, 0xaa); o.write(0, m.b) }
                return DiskMap("lipsă", listOf(DiskPart(1, st, n, "găsită prin căutare", k, label(b.part(st, n), k))), f, fixes) }
            f += Finding(Level.CHECK, "Nicio partiție recunoscută", "Discul este gol, criptat cu totul sau are începutul stricat. Dacă ai date pe el, nu îl formata: încearcă întâi un program de recuperare pe calculator.") }
        return DiskMap(if (s.signed) "MBR" else "lipsă", parts, f, fixes) }
}

/** Outcome of looking through one volume without writing to it. */
class VolumeCheck(val fs: String, val label: String, val total: Long, val free: Long, val files: Int, val folders: Int, val top: List<String>, val findings: List<Finding>, val fixes: List<Fix>) { val level get() = when { findings.any { it.level == Level.BAD } -> Level.BAD; findings.any { it.level == Level.CHECK } -> Level.CHECK; else -> Level.GOOD } }

object VolumeChecker { const val MAX = 16_800_000L
    fun check(b: Blocks, k: FsKind, step: (String, Int) -> Unit = { _, _ -> }): VolumeCheck = when (k) {
        FsKind.FAT12, FsKind.FAT16, FsKind.FAT32 -> FatCheck(b, step).run(); FsKind.EXFAT -> ExfatCheck(b, step).run()
        FsKind.UNKNOWN -> rescue(b)
        else -> VolumeCheck(k.text, DiskReader.label(b, k), b.size, -1, 0, 0, emptyList(), listOf(Finding(Level.INFO, "Verificarea ${k.text} nu se face din telefon", when (k) { FsKind.NTFS -> "Pe Windows: chkdsk cu litera discului și opțiunea /f."; FsKind.EXT -> "Pe Linux: e2fsck, cu discul demontat."; FsKind.APFS, FsKind.HFS -> "Pe Mac: Disk Utility, First Aid."; else -> "Folosește sistemul pe care a fost creat." })), emptyList()) }
    /** The first sector is not recognised. FAT32, exFAT and NTFS keep a copy of it at a known place. */
    private fun rescue(b: Blocks): VolumeCheck { val f = ArrayList<Finding>(); val x = ArrayList<Fix>(); fun found(name: String, run: (Overlay) -> Unit) { f += Finding(Level.BAD, "Începutul volumului $name este stricat", "Copia lui de rezervă este bună și îl poate reface."); x += Fix("Refă începutul volumului din copie", "Scrie doar sectoarele de pornire ale volumului $name. Fișierele nu se ating. După aceea verifică din nou.", true, run) }
        if (b.count > 24) { val c = LE(b.read(6, 1)); val g = if (c.b.size >= 512) FatVolume.geometry(c) else null; val e = runCatching { ExfatVolume.region(b, 12) }.getOrNull(); val last = LE(b.read(b.count - 1, 1))
            when { g != null && g.bits == 32 && g.total <= b.size -> found("FAT32") { o -> o.write(0, o.read(6, 1)) }; e != null -> found("exFAT") { o -> o.write(0, o.read(12, 12)) }
                last.text(3, 8) == "NTFS    " && last.signed && (last.u64(40) + 1) * last.u16(11) == b.size -> found("NTFS") { o -> o.write(0, o.read(b.count - 1, 1)) } } }
        if (f.isEmpty()) f += Finding(Level.CHECK, "Sistem de fișiere nerecunoscut", "Poate fi criptat, gol sau stricat. Dacă ai date pe el, nu îl formata.")
        return VolumeCheck(FsKind.UNKNOWN.text, "", b.size, -1, 0, 0, emptyList(), f, x) }
}

/** FAT12, FAT16 and FAT32 after Microsoft's FAT specification 1.03. */
class FatVolume(val b: Blocks) { class Geo(val bits: Int, val sector: Int, val cluster: Int, val fat: Long, val fatBytes: Long, val fats: Int, val rootDir: Long, val rootBytes: Int, val data: Long, val clusters: Long, val total: Long, val rootCluster: Long, val info: Int, val backup: Int, val active: Int)
    val g = geometry(LE(b.bytes(0, 512))) ?: error("Volum FAT stricat"); val volumeBytes get() = g.total
    fun offset(c: Long) = g.data + (c - 2) * g.cluster
    fun label(): String { val d = if (g.bits == 32) b.bytes(offset(g.rootCluster), g.cluster) else b.bytes(g.rootDir, g.rootBytes); val e = LE(d); var i = 0; while (i + 32 <= d.size && e.u8(i) != 0) { if (e.u8(i) != 0xe5 && e.u8(i + 11) and 0x3f == 8) return e.text(i, 11).trim(); i += 32 }; return "" }
    companion object { fun geometry(s: LE): Geo? { if (!s.signed || s.b.size < 512) return null; val bps = s.u16(11); val spc = s.u8(13); val rsv = s.u16(14); val nf = s.u8(16); if (bps !in listOf(512, 1024, 2048, 4096) || spc == 0 || spc and (spc - 1) != 0 || rsv == 0 || nf !in 1..2 || s.u8(21).let { it != 0xf0 && it < 0xf8 }) return null
        val root = s.u16(17); val tot = if (s.u16(19) != 0) s.u16(19).toLong() else s.u32(32); val f16 = s.u16(22); val fz = if (f16 != 0) f16.toLong() else s.u32(36); if (fz == 0L || tot == 0L || (f16 == 0) != (root == 0)) return null
        val rs = (root * 32 + bps - 1) / bps; val data = rsv + nf * fz + rs; val n = (tot - data) / spc; if (tot <= data || n < 1) return null; val bits = if (f16 == 0) 32 else if (n < 4085) 12 else 16; if (n + 2 > fz * bps * 8 / bits) return null
        val flags = if (bits == 32) s.u16(40) else 0; val rc = if (bits == 32) s.u32(44) else 0L; if (bits == 32 && rc !in 2..n + 1) return null
        return Geo(bits, bps, spc * bps, rsv.toLong() * bps, fz * bps, nf, (rsv + nf * fz) * bps, root * 32, data * bps, n, tot * bps, rc, if (bits == 32) s.u16(48) else 0, if (bits == 32) s.u16(50) else 0, if (flags and 0x80 != 0) (flags and 15).coerceAtMost(nf - 1) else -1) } }
}

private class FatCheck(val b: Blocks, val step: (String, Int) -> Unit) { val v = FatVolume(b); val g = v.g; val f = ArrayList<Finding>(); val fixes = ArrayList<Fix>()
    val max = (g.clusters + 1).toInt(); lateinit var fat: IntArray; val seen = java.util.BitSet(); var files = 0; var folders = 0; var cross = 0; var damaged = 0; var short = 0; var badStart = 0; var ended = 0; val top = ArrayList<String>()
    val eoc get() = if (g.bits == 32) 0x0ffffff8 else if (g.bits == 16) 0xfff8 else 0xff8; val bad get() = eoc - 1
    private fun load(copy: Int): IntArray { val a = IntArray(max + 1); val base = g.fat + copy * g.fatBytes; val need = if (g.bits == 12) (max + 1) * 3L / 2 + 1 else (max + 1L) * g.bits / 8; val raw = 98304; var off = 0L
        if (g.bits == 12) { val d = LE(b.bytes(base, minOf(need, g.fatBytes).toInt())); for (i in 0..max) { val p = i * 3 / 2; if (p + 1 >= d.b.size) break; val x = d.u16(p); a[i] = if (i and 1 == 0) x and 0xfff else x shr 4 }; return a }
        var i = 0; while (off < need) { val n = minOf(raw.toLong(), need - off).toInt(); val d = LE(b.bytes(base + off, n)); var p = 0; while (p + g.bits / 8 <= n && i <= max) { a[i++] = if (g.bits == 32) (d.u32(p) and 0x0fffffff).toInt() else d.u16(p); p += g.bits / 8 }; off += n; step("Citesc tabela de alocare", (200 * off / need).toInt() + 200 * copy) }; return a }
    private fun wrong(x: Int) = x == 1 || x in (max + 1) until bad
    private fun set(o: Overlay, c: Int, x: Int) { if (c >= 2) { if (fat[c] == 0 && x != 0) o.freed-- else if (fat[c] != 0 && x == 0) o.freed++ }; for (k in 0 until g.fats) { val at = g.fat + k * g.fatBytes; when (g.bits) { 32 -> { val d = LE(o.bytes(at + c * 4L, 4)); d.w32(0, (d.u32(0) and 0xf0000000L) or x.toLong()); o.put(at + c * 4L, d.b) }; 16 -> o.put(at + c * 2L, LE(ByteArray(2)).also { it.w16(0, x) }.b); else -> { val p = at + c * 3L / 2; val d = LE(o.bytes(p, 2)); d.w16(0, if (c and 1 == 0) (d.u16(0) and 0xf000) or x else (d.u16(0) and 15) or (x shl 4)); o.put(p, d.b) } } } }
    /** Follows a chain; marks its clusters. Returns the clusters that can be trusted. */
    private fun chain(start: Int): Int { var c = start; var n = 0; while (true) { seen.set(c); n++; val x = fat[c]; if (x >= eoc) return n
            if (x < 2 || x > max || x == bad) { val at = c; ended++; fixes += Fix("Încheie un fișier rupt", "Lanțul lui de blocuri duce într-un loc greșit. Rămâne partea bună.", true) { o -> set(o, at, eoc or 7) }; return n }
            if (seen.get(x)) { var y = start; var own = false; for (i in 0 until n) { if (y == x) { own = true; break }; y = fat[y] }
                if (own) { val at = c; ended++; fixes += Fix("Încheie un fișier care se repetă", "Lanțul lui se întoarce la început. Rămâne partea bună.", true) { o -> set(o, at, eoc or 7) } } else cross++; return n }; c = x } }
    private fun long(parts: List<String>) = parts.reversed().joinToString("").takeWhile { it.code != 0 && it.code != 0xffff }
    private fun folder(list: List<Pair<Long, Int>>, root: Boolean, queue: ArrayDeque<Int>): Boolean { val lfn = ArrayList<String>(); var first = true; var strange = 0; val todo = ArrayList<() -> Unit>()
        out@ for ((off, len) in list) { val d = b.bytes(off, len); val e = LE(d); var i = 0
            while (i + 32 <= len) { val p = i; i += 32; val c0 = e.u8(p); if (c0 == 0) break@out; val attr = e.u8(p + 11); if (c0 == 0xe5) { lfn.clear(); continue }
                if (first && !root && c0 != 0x2e) return false; first = false
                if (attr == 15) { lfn += String(d, p + 1, 10, Charsets.UTF_16LE) + String(d, p + 14, 12, Charsets.UTF_16LE) + String(d, p + 28, 4, Charsets.UTF_16LE); continue }
                if (attr and 0xc0 != 0 || c0 < 0x20 && c0 != 5) { strange++; lfn.clear(); if (strange > 8) return false; continue }
                if (attr and 8 != 0 || c0 == 0x2e) { lfn.clear(); continue }
                val dir = attr and 16 != 0; val name = if (lfn.isNotEmpty()) long(lfn) else e.text(p, 8).trim() + e.text(p + 8, 3).trim().let { if (it.isEmpty()) "" else ".$it" }; lfn.clear(); val size = e.u32(p + 28); val st = (e.u16(p + 26).toLong() or if (g.bits == 32) (e.u16(p + 20).toLong() and 0x0fff) shl 16 else 0).toInt(); val at = off + p
                todo += { if (root && top.size < 12) top += name + if (dir) "/" else ""; if (dir) folders++ else files++; entry(dir, st, size, at, queue) } } }
        if (strange > 0) damaged++; todo.forEach { it() }; return true }
    private fun entry(dir: Boolean, st: Int, size: Long, at: Long, queue: ArrayDeque<Int>) {
        if (st == 0 && size == 0L && !dir) return
        if (st < 2 || st > max || fat[st] == 0) { badStart++; if (!dir) fixes += Fix("Golește un fișier fără conținut", "Intrarea lui arată spre un loc nefolosit; datele nu mai există acolo.", false) { o -> o.put(at + 28, ByteArray(4)); o.put(at + 26, ByteArray(2)); o.put(at + 20, ByteArray(2)) }; return }
        if (seen.get(st)) { cross++; return }
        val n = chain(st); if (dir) { queue.add(st); return }; val have = n.toLong() * g.cluster
        if (size > have || size == 0L) { short++; fixes += Fix(if (size == 0L) "Recuperează un fișier cu mărimea zero" else "Corectează mărimea unui fișier", if (size == 0L) "Are ${GB.text(have)} de date, dar mărimea nu a fost scrisă. Sfârșitul poate conține resturi." else "Declară mai mult decât există pe disc. Partea lipsă este deja pierdută.", true) { o -> o.put(at + 28, LE(ByteArray(4)).also { it.w32(0, minOf(have, 0xffffffffL)) }.b) } } }
    fun run(): VolumeCheck { check(g.clusters <= VolumeChecker.MAX) { "Volumul are prea multe blocuri pentru memoria telefonului" }
        if (g.total > b.size) f += Finding(Level.BAD, "Volumul este mai mare decât partiția", "Declară ${GB.text(g.total)}, dar are loc doar de ${GB.text(b.size)}. Copiază ce se poate și formatează."); val inside = g.total <= b.size; check(g.data <= b.size) { "Volum trunchiat" }
        val main = if (g.active >= 0) g.active else 0; fat = load(main)
        if (g.fats == 2 && g.active < 0) { val other = load(1); if (!fat.contentEquals(other)) { val x = fat.count(::wrong); val y = other.count(::wrong); val from = if (y < x) 1 else 0; if (from == 1) fat = other; f += Finding(Level.BAD, "Cele două tabele de alocare diferă", "Se întâmplă când discul este scos în timpul scrierii. O folosesc pe cea cu mai puține erori.")
            fixes += Fix("Potrivește cele două tabele", "Copiază tabela bună peste cealaltă.", true) { o -> var p = 0L; while (p < g.fatBytes) { val n = minOf(65536L, g.fatBytes - p).toInt(); val good = o.bytes(g.fat + from * g.fatBytes + p, n); if (!good.contentEquals(o.bytes(g.fat + (1 - from) * g.fatBytes + p, n))) o.put(g.fat + (1 - from) * g.fatBytes + p, good); p += n } } } }
        val flag = if (g.bits == 32) 0x08000000 else if (g.bits == 16) 0x8000 else 0; val dirty = flag != 0 && fat[1] and flag == 0; val hard = flag != 0 && fat[1] and (flag shr 1) == 0
        val q = ArrayDeque<Int>(); fun spans(st: Int): List<Pair<Long, Int>> { val l = ArrayList<Pair<Long, Int>>(); var c = st; var n = 0; while (c in 2..max && n++ < 65536) { l += v.offset(c.toLong()) to g.cluster; c = fat[c]; if (l.size > 1 && c == st) break }; return l }
        if (g.bits == 32) { chain(g.rootCluster.toInt()); if (!folder(spans(g.rootCluster.toInt()), true, q)) damaged++ } else if (!folder(listOf(g.rootDir to g.rootBytes), true, q)) damaged++
        var done = 0; while (q.isNotEmpty()) { val c = q.removeFirst(); if (++done % 20 == 0) step("Verific folderele: $folders foldere, $files fișiere", 400 + minOf(500, done / 10)); if (!runCatching { folder(spans(c), false, q) }.getOrElse { if (it is InterruptedException) throw it; false }) damaged++ }
        var used = 0L; val lost = ArrayList<Int>(); for (c in 2..max) { val x = fat[c]; if (x != 0) { used++; if (x != bad && !seen.get(c)) lost.add(c) } }; val badBlocks = (2..max).count { fat[it] == bad }
        if (damaged > 0) f += Finding(Level.BAD, "Foldere stricate: $damaged", "Conținutul lor nu mai arată ca un folder. Nu le modific: copiază ce se vede și folosește un program de recuperare pe calculator.")
        if (cross > 0) f += Finding(Level.BAD, "Fișiere care folosesc același loc: $cross", "Cel puțin unul dintre ele are conținut greșit. Copiază fișierele în altă parte, apoi formatează discul.")
        if (ended > 0) f += Finding(Level.BAD, "Fișiere cu lanțul rupt: $ended", "Se poate păstra partea bună."); if (short > 0) f += Finding(Level.BAD, "Fișiere cu mărimea greșită: $short", "Mărimea scrisă nu se potrivește cu datele de pe disc."); if (badStart > 0) f += Finding(Level.BAD, "Intrări care nu duc nicăieri: $badStart", "Fișierul sau folderul apare, dar datele lui lipsesc.")
        if (badBlocks > 0) f += Finding(Level.CHECK, "Blocuri marcate defecte: $badBlocks", "Au fost scoase din folosință mai demult. Dacă numărul crește, înlocuiește discul.")
        val sure = damaged == 0 && cross == 0
        if (lost.isNotEmpty()) { f += Finding(Level.CHECK, "Spațiu pierdut: ${GB.text(lost.size.toLong() * g.cluster)}", "Blocuri ocupate fără niciun fișier, rămase de obicei după o scriere întreruptă." + if (sure) "" else " Nu le eliberez cât timp există foldere stricate sau suprapuneri."); if (sure) fixes += Fix("Eliberează spațiul pierdut", "Acolo pot fi resturi ale unui fișier pierdut. Bifează doar dacă nu ai ce recupera.", false) { o -> lost.forEach { set(o, it, 0) } } }
        if (g.bits == 32) { val s = LE(b.bytes(0, 512)); if (g.backup in 1..31 && (g.backup + 1L) * g.sector <= g.fat) { val c = LE(b.bytes(g.backup.toLong() * g.sector, 512)); if ((11 until 90).any { it != 65 && s.b[it] != c.b[it] }) { f += Finding(Level.CHECK, "Copia de rezervă a începutului diferă", "Nu afectează folosirea, dar nu ar mai putea repara volumul."); fixes += Fix("Reînnoiește copia de rezervă", "Copiază primul sector al volumului peste copia lui.", true) { o -> o.put(g.backup.toLong() * g.sector, o.bytes(0, g.sector)) } } }
            if (g.info in 1..31) { val at = g.info.toLong() * g.sector; val i = LE(b.bytes(at, 512)); val free = g.clusters - used; if (i.u32(0) != 0x41615252L || i.u32(484) != 0x61417272L) f += Finding(Level.INFO, "Lipsește sumarul spațiului liber", "Sistemul îl calculează singur.") else { val wrong = i.u32(488) != free; if (wrong && i.u32(488) != 0xffffffffL) f += Finding(Level.CHECK, "Spațiul liber afișat este greșit", "Diferă cu ${GB.text(kotlin.math.abs(minOf(i.u32(488), g.clusters) - free) * g.cluster)} de ce am numărat: ${GB.text(free * g.cluster)} liberi.")
                if (wrong || ended > 0 || lost.isNotEmpty() && sure) fixes += Fix("Corectează spațiul liber", "Scrie numărul corect în sumarul volumului.", true) { o -> o.put(at + 488, LE(ByteArray(4)).also { it.w32(0, free + o.freed) }.b) } } } }
        if (dirty || hard) { f += Finding(Level.CHECK, if (hard) "Volumul a avut erori de citire sau scriere" else "Volumul nu a fost scos corect", "Semnul rămâne până la o verificare completă."); if (sure && badStart == 0) fixes += Fix("Șterge semnul de scoatere incorectă", "Se scrie la final, după celelalte reparații.", true) { o -> set(o, 1, fat[1] or flag or (flag shr 1)) } }
        if (f.none { it.level == Level.BAD || it.level == Level.CHECK }) f.add(0, Finding(Level.GOOD, "Sistemul de fișiere este în regulă", "Am verificat tabela, folderele și lungimea fișierelor. Conținutul fișierelor nu se poate verifica."))
        // The summaries always go last, because the other repairs change what they describe.
        val list = if (!inside) emptyList() else fixes; return VolumeCheck("FAT${g.bits}", v.label(), g.clusters * g.cluster, (g.clusters - used) * g.cluster, files, folders, top, f, list) }
}

/** exFAT after Microsoft's published specification. */
class ExfatVolume(val b: Blocks) { val s = LE(b.bytes(0, 512)); init { check(s.text(3, 8) == "EXFAT   " && s.signed && s.u8(108) in 9..12 && s.u8(108) + s.u8(109) <= 25) { "Volum exFAT stricat" } }
    val sector = 1 shl s.u8(108); val cluster = sector shl s.u8(109); val volumeBytes = s.u64(72) * sector; val fat = s.u32(80) * sector; val heap = s.u32(88) * sector; val clusters = s.u32(92); val root = s.u32(96)
    fun offset(c: Long) = heap + (c - 2) * cluster
    fun next(c: Long) = LE(b.bytes(fat + c * 4, 4)).u32(0)
    fun label(): String { val e = LE(b.bytes(offset(root), minOf(cluster, 65536))); var i = 0; while (i + 32 <= e.b.size && e.u8(i) != 0) { if (e.u8(i) == 0x83) return String(e.b, i + 2, minOf(e.u8(i + 1), 11) * 2, Charsets.UTF_16LE); i += 32 }; return "" }
    companion object { fun sum(d: ByteArray, n: Int): Long { var c = 0L; for (i in 0 until n) { if (i == 106 || i == 107 || i == 112) continue; c = ((c shl 31 or (c ushr 1)) and 0xffffffffL) + (d[i].toLong() and 255) and 0xffffffffL }; return c }
        /** The twelve boot sectors at [at], only when their checksum is right. */
        fun region(b: Blocks, at: Long): ByteArray? { val d = b.read(at, 12); val e = LE(d); if (e.text(3, 8) != "EXFAT   " || 1 shl e.u8(108) != b.block) return null; val c = sum(d, 11 * b.block); return if ((0 until b.block / 4).all { e.u32(11 * b.block + it * 4) == c }) d else null } }
}

private class ExfatCheck(val b: Blocks, val step: (String, Int) -> Unit) { val f = ArrayList<Finding>(); val fixes = ArrayList<Fix>(); val seen = java.util.BitSet(); var files = 0; var folders = 0; var cross = 0; var damaged = 0; var broken = 0; val top = ArrayList<String>()
    fun run(): VolumeCheck { val main = ExfatVolume.region(b, 0); val copy = ExfatVolume.region(b, 12)
        if (main == null && copy != null) return VolumeCheck("exFAT", "", b.size, -1, 0, 0, emptyList(), listOf(Finding(Level.BAD, "Începutul volumului este stricat", "Suma de control nu se potrivește, dar copia de rezervă este bună.")), listOf(Fix("Refă începutul volumului din copie", "Scrie 12 sectoare. Fișierele nu se ating. După aceea verifică din nou.", true) { o -> o.write(0, o.read(12, 12)) }))
        val v = ExfatVolume(b); if (main == null) f += Finding(Level.BAD, "Suma de control a începutului este greșită", "Nici copia de rezervă nu este bună. Copiază fișierele și formatează."); if (main != null && copy == null) { f += Finding(Level.CHECK, "Copia de rezervă a începutului este stricată", "Volumul merge, dar fără plasă de siguranță."); fixes += Fix("Reînnoiește copia de rezervă", "Copiază cele 12 sectoare de început.", true) { o -> o.write(12, o.read(0, 12)) } }
        check(v.clusters in 1..VolumeChecker.MAX) { "Volumul are prea multe blocuri pentru memoria telefonului" }; val inside = v.volumeBytes <= b.size && v.heap + v.clusters * v.cluster <= v.volumeBytes
        if (!inside) f += Finding(Level.BAD, "Volumul este mai mare decât partiția", "Declară ${GB.text(v.volumeBytes)}, dar are loc doar de ${GB.text(b.size)}. Copiază ce se poate și formatează.")
        val max = v.clusters + 1; val fat = LongArrayCache(b, v)
        fun chain(st: Long, need: Long, straight: Boolean): List<Long>? { val l = ArrayList<Long>(); var c = st; val limit = if (need > 0) need else 65536L
            while (true) { if (c < 2 || c > max) { broken++; return if (l.isEmpty()) null else l }; if (seen.get(c.toInt())) { cross++; return if (l.isEmpty()) null else l }; seen.set(c.toInt()); l += c; if (straight) { if (l.size >= limit) return l; c++ } else { val x = fat[c]; if (x == 0xffffffffL) { if (need > 0 && l.size < need) broken++; return l }; if (l.size >= limit) return l; c = x } } }
        fun mark(st: Long, need: Long, straight: Boolean) { if (!straight) { chain(st, need, false); return }; if (st < 2 || st + need - 1 > max) { broken++; return }; val a = st.toInt(); val z = (st + need).toInt(); val hit = seen.nextSetBit(a); if (hit in a until z) cross++; seen.set(a, z) }
        fun need(len: Long) = (len + v.cluster - 1) / v.cluster
        var bitmap: List<Long>? = null; var bitmapLen = 0L; var upcase = false; val q = ArrayDeque<List<Long>>(); var label = ""; val rootChain = chain(v.root, 0, false) ?: error("Folderul principal lipsește")
        fun folder(l: List<Long>, root: Boolean): Boolean { val d = ByteArray(Math.toIntExact(minOf(l.size.toLong() * v.cluster, 64L shl 20))); val per = v.cluster; var got = 0; for (c in l) { if (got >= d.size) break; val x = b.bytes(v.offset(c), per); x.copyInto(d, got); got += per; if ((0 until per step 32).any { x[it].toInt() == 0 }) break }
            val e = LE(d); var i = 0; while (i + 32 <= got) { val t = e.u8(i); if (t == 0) break
                when (t) { 0x81 -> if (root && e.u8(i + 1) and 1 == 0) { bitmapLen = e.u64(i + 24); bitmap = chain(e.u32(i + 20), need(bitmapLen), false) }; 0x82 -> if (root) { upcase = true; chain(e.u32(i + 20), need(e.u64(i + 24)), false) }; 0x83 -> if (root) label = String(d, i + 2, minOf(e.u8(i + 1), 11) * 2, Charsets.UTF_16LE)
                    0x85 -> { val k = e.u8(i + 1); if (k !in 2..18 || i + 32 * (k + 1) > got || e.u8(i + 32) != 0xc0) { damaged++; i += 32; continue }
                        var c = 0; for (p in i until i + 32 * (k + 1)) if (p != i + 2 && p != i + 3) c = ((c shl 15 and 0xffff) or (c ushr 1)) + e.u8(p) and 0xffff; if (c != e.u16(i + 2)) { damaged++; i += 32 * (k + 1); continue }
                        val dir = e.u16(i + 4) and 16 != 0; val s = i + 32; val st = e.u32(s + 20); val len = e.u64(s + 24); val straight = e.u8(s + 1) and 2 != 0; if (dir) folders++ else files++
                        if (root && top.size < 12) top += (2..k).joinToString("") { String(d, i + 32 * it + 2, 30, Charsets.UTF_16LE) }.take(e.u8(s + 3)) + if (dir) "/" else ""
                        if (st != 0L || len != 0L) { if (dir) { val x = chain(st, need(len), straight); if (x == null) damaged++ else q.add(x) } else mark(st, need(len), straight) }; i += 32 * k } }
                i += 32 }; return true }
        folder(rootChain, true); var done = 0; while (q.isNotEmpty()) { if (++done % 20 == 0) step("Verific folderele: $folders foldere, $files fișiere", 100 + minOf(700, done / 10)); folder(q.removeFirst(), false) }
        var used = -1L; val map = bitmap; if (map == null || bitmapLen < (v.clusters + 7) / 8) f += Finding(Level.BAD, "Harta spațiului ocupat lipsește", "Copiază fișierele pe alt disc, apoi formatează.") else { step("Compar harta spațiului ocupat", 850); val bits = ByteArray(((v.clusters + 7) / 8).toInt()); var p = 0; for (c in map) { if (p >= bits.size) break; val n = minOf(v.cluster, bits.size - p); b.bytes(v.offset(c), n).copyInto(bits, p); p += n }
            fun on(i: Int): Boolean { return bits[i shr 3].toInt() shr (i and 7) and 1 != 0 }; val missing = ArrayList<Int>(); val lost = ArrayList<Int>(); used = 0; for (i in 0 until v.clusters.toInt()) { val m = on(i); val r = seen.get(i + 2); if (m) used++; if (r && !m) missing.add(i) else if (m && !r) lost.add(i) }
            fun edit(o: Overlay, l: List<Int>, set: Boolean) { l.groupBy { it shr 3 }.forEach { (at, x) -> val off = v.offset(map[at / v.cluster]) + at % v.cluster; var y = o.bytes(off, 1)[0].toInt(); x.forEach { y = if (set) y or (1 shl (it and 7)) else y and (1 shl (it and 7)).inv() }; o.put(off, byteArrayOf(y.toByte())) } }
            if (missing.isNotEmpty()) { f += Finding(Level.BAD, "Fișiere trecute ca spațiu liber: ${GB.text(missing.size.toLong() * v.cluster)}", "La următoarea scriere ar putea fi suprascrise. Repară înainte să mai pui ceva pe disc."); fixes += Fix("Protejează fișierele în harta spațiului", "Marchează ca ocupate blocurile folosite de fișiere.", true) { o -> edit(o, missing, true) } }
            val sure = damaged == 0 && broken == 0 && cross == 0; if (lost.isNotEmpty()) { f += Finding(Level.CHECK, "Spațiu pierdut: ${GB.text(lost.size.toLong() * v.cluster)}", "Blocuri ocupate fără niciun fișier." + if (sure) "" else " Nu le eliberez cât timp există alte erori."); if (sure) fixes += Fix("Eliberează spațiul pierdut", "Acolo pot fi resturi ale unui fișier pierdut. Bifează doar dacă nu ai ce recupera.", false) { o -> edit(o, lost, false) } } }
        if (!upcase) f += Finding(Level.BAD, "Lipsește tabela de litere", "Unele aparate nu vor deschide volumul. Copiază fișierele și formatează.")
        if (damaged > 0) f += Finding(Level.BAD, "Intrări stricate: $damaged", "Nu le modific: copiază ce se vede și folosește un program de recuperare pe calculator."); if (broken > 0) f += Finding(Level.BAD, "Fișiere cu lanțul rupt: $broken", "Partea de la final poate lipsi. Copiază fișierele, apoi formatează."); if (cross > 0) f += Finding(Level.BAD, "Fișiere care folosesc același loc: $cross", "Copiază fișierele în altă parte, apoi formatează discul.")
        val flags = v.s.u16(106); if (flags and 6 != 0) { f += Finding(Level.CHECK, if (flags and 4 != 0) "Volumul a avut erori de citire sau scriere" else "Volumul nu a fost scos corect", "Semnul rămâne până la o verificare completă."); if (damaged == 0 && broken == 0 && cross == 0) fixes += Fix("Șterge semnul de scoatere incorectă", "Se scrie la final, după celelalte reparații.", true) { o -> val d = LE(o.bytes(106, 2)); d.w16(0, d.u16(0) and 6.inv()); o.put(106, d.b) } }
        if (f.none { it.level == Level.BAD || it.level == Level.CHECK }) f.add(0, Finding(Level.GOOD, "Sistemul de fișiere este în regulă", "Am verificat folderele, lanțurile și harta spațiului. Conținutul fișierelor nu se poate verifica."))
        return VolumeCheck("exFAT", label, v.clusters * v.cluster, if (used < 0) -1 else (v.clusters - used) * v.cluster, files, folders, top, f, if (inside) fixes else emptyList()) }
    /** Reads the table in pieces, because most files are contiguous and never need it. */
    private class LongArrayCache(val b: Blocks, val v: ExfatVolume) { private var at = -1L; private var page = LE(ByteArray(0)); operator fun get(c: Long): Long { val p = c * 4 / 65536; if (p != at) { page = LE(b.bytes(v.fat + p * 65536, minOf(65536L, v.heap - v.fat - p * 65536).toInt())); at = p }; return page.u32((c * 4 % 65536).toInt()) } }
}

object GB { fun text(n: Long): String { val (v, u) = when { n < 1000 -> return "$n octeți"; n < 1_000_000 -> n / 1e3 to "KB"; n < 1_000_000_000 -> n / 1e6 to "MB"; n < 1_000_000_000_000 -> n / 1e9 to "GB"; else -> n / 1e12 to "TB" }; return (if (v < 10) "%.1f" else "%.0f").format(java.util.Locale.ROOT, v).replace('.', ',') + " $u" } }
