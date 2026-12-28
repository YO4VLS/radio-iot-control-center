package ro.radioiot.control

import android.hardware.usb.*
import android.os.Build
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.Locale

/** SCSI commands used for storage, after SBC-3, SPC-4 and SAT-3. Pure bytes, so they can be tested without a disk. */
object Scsi { fun inquiry(page: Int = -1, n: Int = 96) = byteArrayOf(0x12, if (page >= 0) 1 else 0, maxOf(page, 0).toByte(), (n shr 8).toByte(), n.toByte(), 0)
    fun rw(write: Boolean, lba: Long, blocks: Int): ByteArray = if (lba + blocks <= 0xffffffffL && blocks <= 65535) MassStorageBot.rw(if (write) 0x2a else 0x28, lba, blocks) else ByteBuffer.allocate(16).put(if (write) 0x8a.toByte() else 0x88.toByte()).put(0).putLong(lba).putInt(blocks).put(0).put(0).array()
    val capacity10 = ByteArray(10).also { it[0] = 0x25 }; val capacity16 = ByteArray(16).also { it[0] = 0x9e.toByte(); it[1] = 0x10; it[13] = 32 }; val ready = ByteArray(6); val sense = byteArrayOf(3, 0, 0, 0, 18, 0); val mode = byteArrayOf(0x1a, 0, 0x3f, 0, 4, 0); val sync = ByteArray(10).also { it[0] = 0x35 }; val unlock = ByteArray(6).also { it[0] = 0x1e }
    /** START STOP UNIT: a stick or card is ejected, a fixed disk only stops. Waits for the end, so the heads are parked. */
    fun stop(removable: Boolean) = ByteArray(6).also { it[0] = 0x1b; it[4] = if (removable) 2 else 0 }
    /** ATA command that only reads one 512-byte page, passed through the USB bridge. */
    fun ata(command: Int, feature: Int = 0, mid: Int = 0, high: Int = 0) = ByteArray(16).also { it[0] = 0x85.toByte(); it[1] = 8; it[2] = 0x0e; it[4] = feature.toByte(); it[6] = 1; it[10] = mid.toByte(); it[12] = high.toByte(); it[14] = command.toByte() }
    fun explain(key: Int, asc: Int, ascq: Int): String = when { key == 7 || asc == 0x27 -> "Discul este protejat la scriere. Verifică lamela de pe card."; asc == 0x3a -> "Nu este niciun card în cititor."; key == 3 -> "Zonă defectă: discul nu o poate ${if (asc == 0x0c || asc == 3) "scrie" else "citi"}."; key == 4 -> "Defect al discului sau al adaptorului."; key == 5 && asc == 0x20 -> "Discul nu cunoaște comanda."
        key == 6 -> "Discul a repornit sau cardul a fost schimbat."; key == 2 -> "Discul nu este gata."; else -> "Discul a refuzat comanda." } + " (%X/%02X/%02X)".format(Locale.ROOT, key, asc, ascq)
}

/** What SMART tells, without a verdict from the maker: the raw counters that matter. */
class Smart(val model: String, val serial: String, val rotation: Int, val values: Map<Int, Long>) {
    fun findings(): List<Finding> { val f = ArrayList<Finding>(); fun low(id: Int, bits: Int = 32): Long? { return values[id]?.and((1L shl bits) - 1) }; val bad = (low(5) ?: 0) + (low(198) ?: 0); val wait = low(197) ?: 0
        if (values.isEmpty()) return listOf(Finding(Level.INFO, "Fără contoare SMART", "Adaptorul nu le trimite. Nu înseamnă că discul este stricat."))
        f += if (bad + wait > 0) Finding(Level.BAD, "Discul are zone defecte", "Înlocuite: ${low(5) ?: 0}, în așteptare: $wait, imposibil de citit: ${low(198) ?: 0}. Fă o copie a datelor și urmărește dacă numerele cresc.") else Finding(Level.GOOD, "Nicio zonă defectă raportată", "Contoarele 5, 197 și 198 sunt zero sau lipsesc.")
        low(199)?.takeIf { it > 0 }?.let { f += Finding(Level.CHECK, "Erori pe legătură: $it", "Contorul nu scade niciodată. Contează doar dacă mai crește: atunci cauza este adaptorul sau cablul.") }
        low(9)?.let { f += Finding(Level.INFO, "Ore de funcționare: $it", if (it > 40_000) "Este un disc foarte folosit." else "") }; low(194, 8)?.takeIf { it in 1..120 }?.let { f += Finding(if (it >= 65) Level.CHECK else Level.INFO, "Temperatură: $it °C", if (it >= 65) "Prea cald. Lasă-l să se răcească." else "") }
        return f }
    companion object { private fun text(b: LE, from: Int, to: Int) = (from..to).joinToString("") { val w = b.u16(it * 2); "${(w shr 8).toChar()}${(w and 255).toChar()}" }.filter { it.code in 32..126 }.trim()
        fun parse(id: ByteArray, data: ByteArray?): Smart? { if (id.size < 512) return null; val e = LE(id); val model = text(e, 27, 46); if (model.isEmpty()) return null; val m = LinkedHashMap<Int, Long>()
            if (data != null && data.size == 512 && data.sumOf { it.toInt() and 255 } and 255 == 0) { val d = LE(data); for (i in 0 until 30) { val p = 2 + 12 * i; val a = d.u8(p); if (a != 0) m[a] = d.u32(p + 5) or (d.u16(p + 9).toLong() shl 32) } }
            return Smart(model, text(e, 10, 19), e.u16(434), m) } }
}

/** The two data channels and the control channel of one storage interface. */
interface DiskPipe : Closeable { val packet: Int; val top: Int; fun send(b: ByteArray, at: Int, n: Int, wait: Int): Int; fun take(b: ByteArray, at: Int, n: Int, wait: Int): Int; fun clear(input: Boolean); fun reset(); /** Highest slot number, or -1 when the device does not answer. */ fun top(): Int; /** Closes without giving the disk back to Android. */ fun leave() = close() }

/** One memory behind a USB bridge or card reader, Bulk-Only Transport. Opening detaches Android's own driver from this disk only, so two systems never write to it. */
class UsbDisk(private val p: DiskPipe) : Blocks(), Closeable {
    data class Slot(val lun: Int, val name: String, val removable: Boolean, val block: Int, val count: Long, val locked: Boolean, val rotation: Int, val problem: String) { val size get() = block * count }
    private var seq = 1; @Volatile private var closed = false; private var slot: Slot? = null
    override val block get() = slot?.block ?: error("Niciun disc ales"); override val count get() = slot?.count ?: 0
    fun choose(s: Slot) { slot = s }
    private fun move(input: Boolean, b: ByteArray, wait: Int): Int { var at = 0; while (at < b.size) { if (closed) throw DiskError("Legătura a fost închisă", false); val k = minOf(p.top, b.size - at); val n = if (input) p.take(b, at, k, wait) else p.send(b, at, k, wait); if (n < 0) return -1; at += n; if (n == 0 || n % p.packet != 0) break }; return at }
    private fun reset() { p.reset(); p.clear(true); p.clear(false) }
    private fun once(lun: Int, cdb: ByteArray, n: Int, out: ByteArray?, wait: Int): Pair<Int, ByteArray> { if (closed) throw DiskError("Legătura a fost închisă", false); val tag = seq++; val w = MassStorageBot.cbw(tag, cdb, n, out == null && n > 0); w[13] = lun.toByte()
        if (p.send(w, 0, 31, 5000) != 31) { reset(); throw DiskError("Discul nu mai răspunde. Scoate-l și conectează-l din nou.", false) }
        var data = out ?: ByteArray(n); if (n > 0) { val got = move(out == null, data, wait); if (got < 0) p.clear(out == null) else if (out == null && got < n) data = data.copyOf(got) }
        val s = ByteArray(13); var k = p.take(s, 0, 13, wait); if (k < 0) { p.clear(true); k = p.take(s, 0, 13, wait) }; val c = LE(s)
        if (k != 13 || c.u32(0) != 0x53425355L || c.u32(4).toInt() != tag || c.u8(12) > 1) { reset(); throw DiskError("Răspuns USB greșit de la disc. Verifică adaptorul și alimentarea.", false) }; return c.u8(12) to data }
    private fun ask(lun: Int, cdb: ByteArray, n: Int = 0, out: ByteArray? = null, wait: Int = 15000): ByteArray { var last = DiskError("Discul nu este gata", false)
        repeat(3) { val (st, d) = once(lun, cdb, n, out, wait); if (st == 0) return d; val e = LE(once(lun, Scsi.sense, 18, null, 5000).second.copyOf(18)); val key = e.u8(2) and 15; val asc = e.u8(12); last = DiskError(Scsi.explain(key, asc, e.u8(13)), key == 3, key)
            // Only "just reset" and "becoming ready" are worth asking again.
            if (!(key == 6 || key == 2 && asc == 4)) throw last; Thread.sleep(250) }; throw last }
    private fun maybe(lun: Int, cdb: ByteArray, n: Int) = try { ask(lun, cdb, n, null, 5000) } catch (e: DiskError) { if (e.key == 0) throw e; null }
    fun slots(): List<Slot> { val top = p.top().let { if (it < 0) { p.clear(true); p.clear(false); 0 } else it and 15 }
        return (0..top).map { l -> try { val q = ask(l, Scsi.inquiry(n = 36), 36); if (q.size < 36) throw DiskError("Răspuns incomplet de la disc", false); val name = String(q, 8, 28, Charsets.US_ASCII).filter { it.code in 32..126 }.trim().replace(Regex(" +"), " "); val gone = q[1].toInt() and 0x80 != 0
            if (q[0].toInt() and 31 != 0) Slot(l, name, gone, 512, 0, true, 0, "Nu este un disc obișnuit") else try { ask(l, Scsi.ready); val c = ByteBuffer.wrap(ask(l, Scsi.capacity10, 8)); var last = c.int.toLong() and 0xffffffffL; var bl = c.int; if (last == 0xffffffffL) { val x = ByteBuffer.wrap(ask(l, Scsi.capacity16, 32)); last = x.long; bl = x.int }
                if (bl !in listOf(512, 1024, 2048, 4096) || last < 1) throw DiskError("Mărime de bloc nepotrivită: $bl", false); val p = maybe(l, Scsi.mode, 4); val r = if (gone) 0 else maybe(l, Scsi.inquiry(0xb1, 64), 64)?.takeIf { it.size >= 6 && it[1] == 0xb1.toByte() }?.let { (it[4].toInt() and 255 shl 8) or (it[5].toInt() and 255) } ?: 0
                Slot(l, name, gone, bl, last + 1, p != null && p.size >= 3 && p[2].toInt() and 0x80 != 0, r, "") } catch (e: DiskError) { if (e.key == 0) throw e; Slot(l, name, gone, 512, 0, true, 0, e.message.orEmpty()) } } catch (e: DiskError) { if (l == 0) throw e; Slot(l, "Slot ${l + 1}", true, 512, 0, true, 0, e.message.orEmpty()) } } }
    /** Reads only; bridges without ATA pass-through refuse it. NVMe bridges use private commands and are not asked. */
    fun smart(): Smart? { val l = slot?.lun ?: return null; val id = maybe(l, Scsi.ata(0xec), 512) ?: return null; return Smart.parse(id, maybe(l, Scsi.ata(0xb0, 0xd0, 0x4f, 0xc2), 512)) }
    override fun read(lba: Long, n: Int): ByteArray { val s = slot ?: error("Niciun disc ales"); require(lba >= 0 && n > 0 && lba + n <= s.count) { "Citire în afara discului" }; val per = 65536 / s.block; if (n <= per) return part(s, lba, n); val out = ByteArray(n * s.block); var at = 0; while (at < n) { val k = minOf(per, n - at); part(s, lba + at, k).copyInto(out, at * s.block); at += k }; return out }
    private fun part(s: Slot, lba: Long, n: Int) = ask(s.lun, Scsi.rw(false, lba, n), n * s.block).also { if (it.size != n * s.block) throw DiskError("Citire incompletă de pe disc", true) }
    override fun write(lba: Long, data: ByteArray) { val s = slot ?: error("Niciun disc ales"); check(!s.locked) { "Discul este protejat la scriere" }; val n = data.size / s.block; require(data.size % s.block == 0 && lba >= 0 && lba + n <= s.count) { "Scriere în afara discului" }; val per = 65536 / s.block; var at = 0; while (at < n) { val k = minOf(per, n - at); ask(s.lun, Scsi.rw(true, lba + at, k), k * s.block, if (k == n) data else data.copyOfRange(at * s.block, (at + k) * s.block), 30000); at += k } }
    /** A bridge without a cache may refuse this; a real write error is still reported. */
    override fun flush() = flush(slot!!.lun)
    private fun flush(lun: Int) { try { ask(lun, Scsi.sync, 0, null, 60000) } catch (e: DiskError) { if (e.key != 5) throw e } }
    /** Everything is written first; a failure there is reported and nothing is stopped. After that the disk may refuse to stop or leave the bus by itself, which is harmless. */
    fun eject() { val l = slots().filter { it.count > 0 }; l.forEach { if (!it.locked) flush(it.lun) }; l.forEach { s -> for (c in listOf(Scsi.unlock, Scsi.stop(s.removable))) try { ask(s.lun, c, 0, null, 30000) } catch (e: DiskError) { if (e.key == 0) return } } }
    /** Android's driver stays detached until the disk is plugged in again, so it is not mounted at once after an eject. */
    fun leave() { if (closed) return; closed = true; p.leave() }
    /** Android gets its own driver back when the interface is released. */
    override fun close() { if (closed) return; closed = true; p.close() }
    companion object { fun candidate(d: UsbDevice) = (0 until d.interfaceCount).map { d.getInterface(it) }.firstOrNull { it.interfaceClass == 8 && it.interfaceSubclass == 6 && it.interfaceProtocol == 0x50 }
        fun fast(d: UsbDevice) = (0 until d.interfaceCount).any { d.getInterface(it).let { x -> x.interfaceClass == 8 && x.interfaceProtocol == 0x62 } }
        fun storage(d: UsbDevice) = (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == 8 }
        fun open(m: UsbManager, d: UsbDevice): UsbDisk { val f = candidate(d) ?: error("Discul nu oferă modul Bulk-Only, singurul pe care îl știe aplicația"); val e = (0 until f.endpointCount).map { f.getEndpoint(it) }.filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }
            val i = e.firstOrNull { it.direction == UsbConstants.USB_DIR_IN } ?: error("Discul nu are canal de citire"); val o = e.firstOrNull { it.direction == UsbConstants.USB_DIR_OUT } ?: error("Discul nu are canal de scriere"); val c = m.openDevice(d) ?: error("Lipsește permisiunea USB")
            try { check(c.claimInterface(f, true)) { "Discul este folosit de altă aplicație" }; if (fast(d)) check(c.setInterface(f)) { "Discul nu a trecut în modul Bulk-Only" }; return UsbDisk(object : DiskPipe { override val packet = i.maxPacketSize; override val top = if (Build.VERSION.SDK_INT >= 28) 131072 else 16384; override fun send(b: ByteArray, at: Int, n: Int, wait: Int) = c.bulkTransfer(o, b, at, n, wait); override fun take(b: ByteArray, at: Int, n: Int, wait: Int) = c.bulkTransfer(i, b, at, n, wait)
                override fun clear(input: Boolean) { c.controlTransfer(2, 1, 0, (if (input) i else o).address, null, 0, 1000) }; override fun reset() { c.controlTransfer(0x21, 0xff, 0, f.id, null, 0, 2000) }; override fun top(): Int { val m = ByteArray(1); return if (c.controlTransfer(0xa1, 0xfe, 0, f.id, m, 1, 1000) == 1) m[0].toInt() and 255 else -1 }; override fun leave() = c.close(); override fun close() { runCatching { c.releaseInterface(f) }; c.close() } }) } catch (x: Throwable) { runCatching { c.releaseInterface(f) }; c.close(); throw x } } }
}
