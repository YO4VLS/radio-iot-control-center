package ro.radioiot.control

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import java.io.*

/** Last repair, kept so that it can be undone. Pure format, tested without a phone. */
object DiskUndo { class Saved(val disk: String, val size: Long, val time: Long, val start: Long, val count: Long, val pieces: List<Triple<Long, ByteArray, ByteArray>>)
    private const val MAGIC = 0x52494f55
    fun write(o: OutputStream, s: Saved) = DataOutputStream(BufferedOutputStream(o)).run { writeInt(MAGIC); writeUTF(s.disk); writeLong(s.size); writeLong(s.time); writeLong(s.start); writeLong(s.count); writeInt(s.pieces.size); s.pieces.forEach { (l, a, b) -> writeLong(l); writeInt(a.size); write(a); write(b) }; flush() }
    fun read(i: InputStream): Saved = DataInputStream(BufferedInputStream(i)).run { require(readInt() == MAGIC); val d = readUTF(); val z = readLong(); val t = readLong(); val st = readLong(); val c = readLong(); val n = readInt(); require(n in 0..400_000); Saved(d, z, t, st, c, List(n) { val l = readLong(); val k = readInt(); require(k in 1..1_048_576); Triple(l, ByteArray(k).also { readFully(it) }, ByteArray(k).also { readFully(it) }) }) }
    /** Refuses when anything was written over the repaired places since then. */
    fun undo(b: Blocks, s: Saved) { require(b.size == s.size) { "Nu este același disc" }; val w = b.part(s.start, s.count); s.pieces.forEach { (l, _, new) -> check(w.read(l, new.size / w.block).contentEquals(new)) { "Discul s-a schimbat după reparație; nu mai pot reveni în siguranță." } }; Overlay.commit(w, s.pieces.map { (l, a, b2) -> Triple(l, b2, a) }) }
}

/** One storage task at a time. It keeps its result while the owner moves between pages. */
object DiskJob {
    @Volatile internal var operation: DiskOperation? = null
        private set
    val running get() = operation != null
    val writing get() = operation?.writes == true
    private var exiting = false

    @Synchronized fun beginExit(): Boolean {
        if (operation?.blocksExit == true) return false
        exiting = true
        return true
    }
    @Volatile var title = ""; private set
    @Volatile var step = ""; private set
    @Volatile var part = 0; private set
    @Volatile var error = ""; private set
    @Volatile var note = ""; private set
    @Volatile private var stop = false
    @Volatile var disk: UsbDisk? = null; private set
    @Volatile var device = ""; private set
    var slots: List<UsbDisk.Slot> = emptyList(); private set
    var slot: UsbDisk.Slot? = null; private set
    var map: DiskMap? = null; private set
    var volumes: Map<Int, VolumeCheck> = emptyMap(); private set
    var smart: Smart? = null; private set
    var smartAsked = false; private set
    var tests: List<Finding> = emptyList(); private set
    /** Called on the main thread after every change. */
    var changed: (() -> Unit)? = null
    /** Findings of the last long task that ended after its page was closed; the disk itself has been given back. */
    class Kept(val title: String, val findings: List<Finding>)
    @Volatile var kept: Kept? = null; private set
    @Volatile private var outcome: List<Finding> = emptyList()
    /** The task goes on with the page closed and the screen off. */
    val background get() = running && DiskService.instance != null
    /** The page is gone: give the disk back as soon as the work ends. */
    @Volatile var leaving = false
    private val main = Handler(Looper.getMainLooper())
    private fun tell() { main.post { changed?.invoke(); DiskService.instance?.update() } }
    private fun show(s: String, p: Int) { if (stop && operation?.cancellable == true) throw InterruptedException(); step = s; part = p; tell() }
    fun cancel() { if (operation?.cancellable != true) return; stop = true; step = "Se oprește…"; tell() }

    /** USB name of the disk ejected here; it stays invisible for Android until it is plugged in again. */
    @Volatile var ejected = ""; private set
    fun mounted(c: Context): Boolean = state(c, "mounted", "mounted_ro", "checking")
    private fun state(c: Context, vararg s: String) = c.getSystemService(StorageManager::class.java).storageVolumes.any { it.isRemovable && it.state in s }
    /** Asks Android to finish every pending write. False when that cannot be confirmed. */
    internal fun settle(seconds: Int = 120): Boolean = runCatching { val p = ProcessBuilder("/system/bin/sync").redirectErrorStream(true).start(); try { p.waitFor(seconds.toLong(), java.util.concurrent.TimeUnit.SECONDS) && p.exitValue() == 0 } finally { p.destroy() } }.getOrDefault(false)
    /** Takes the disk from Android. Its driver is detached by the claim, which fails if anything else holds the disk. */
    private fun take(c: Context, d: UsbDevice): UsbDisk { check(!state(c, "checking", "ejecting")) { "Android lucrează acum cu discul. Așteaptă câteva secunde și încearcă din nou." }
        if (mounted(c)) { step = "Aștept ca Android să termine de scris"; part = 50; tell(); check(settle()) { "Android nu a confirmat că a terminat de scris. Nu am atins discul. Așteaptă sfârșitul copierilor sau folosește Eject din setările de stocare." } }
        return UsbDisk.open(c.getSystemService(UsbManager::class.java), d).also { it.trace = { s -> AppLog.event(c, "STOCARE", s) } } }

    @Synchronized private fun start(c: Context, name: String, kind: DiskOperation, long: Boolean = false, work: (Context) -> Unit) { if (running || exiting) return; stop = false; operation = kind; title = name; step = "Pornesc"; part = 0; error = ""; note = ""; kept = null; outcome = emptyList(); val app = c.applicationContext; tell(); if (long) DiskService.begin(app)
        Thread({ var problem = ""; try { work(app) } catch (e: InterruptedException) { note = "Oprit de tine." } catch (e: OutOfMemoryError) { problem = "Telefonul nu are destulă memorie pentru acest disc." } catch (e: Throwable) { problem = (e.message ?: e.javaClass.simpleName).trimEnd('.') + "." }
            error = problem; AppLog.event(app, "STOCARE", "$name • " + if (problem.isNotEmpty()) "eroare: $problem" else if (note.isNotEmpty()) note else "gata"); if (outcome.isNotEmpty()) AppLog.event(app, "STOCARE", outcome.joinToString("; ") { it.title }); if (e2(problem)) release()
            val away = leaving; if (away) { if (outcome.isNotEmpty()) kept = Kept(name, outcome); release() }; operation = null; tell(); if (long) main.post { DiskService.ended(app, name, problem.ifEmpty { note }.ifEmpty { outcome.firstOrNull()?.title ?: "Gata" }, away) } }, "RadioIoT-disk").start() }
    /** After a lost connection the old handle is useless. */
    private fun e2(s: String) = listOf("nu mai răspunde", "Răspuns USB", "Legătura a fost").any { it in s }
    fun release() { val d = disk; forget(); if (d != null) Thread { runCatching { d.close() } }.start() }
    private fun forget() { disk = null; device = ""; slots = emptyList(); slot = null; map = null; volumes = emptyMap(); smart = null; smartAsked = false; tests = emptyList() }
    /** The cable was pulled out. */
    fun gone(name: String) { if (name.isNotEmpty() && name == ejected) { ejected = ""; if (!running) { note = ""; tell() } }; if (name.isNotEmpty() && name == device) { val was = running && writing; runCatching { disk?.close() }; if (!running) { release(); error = "Discul a fost scos." }; if (was) error = "Discul a fost scos în timpul scrierii."; tell() } }
    /** Writes everything, stops the disk and leaves it free to be unplugged. [d] null means the disk opened here. */
    fun eject(c: Context, d: UsbDevice?) { if (running) return; val held = disk?.takeIf { d == null || d.deviceName == device }; if (held == null) { if (d == null) return; release() }; val name = d?.deviceName ?: device; leaving = false
        // A disk may leave the bus by itself when it stops; that must not look like a cable pulled out.
        start(c, "Ejectez discul", DiskOperation.EJECT, true) { app -> val x = held ?: take(app, d!!); device = ""; try { step = "Golesc memoria discului"; part = 600; tell(); x.eject() } catch (e: Throwable) { if (held == null) x.close() else device = name; throw e }; x.leave(); forget(); ejected = name
            note = "Discul este ejectat. Îl poți scoate acum. Ca să-l folosești din nou, scoate-l și conectează-l." } }

    @Synchronized fun open(c: Context, d: UsbDevice) { if (running || exiting) return; release(); leaving = false; start(c, "Deschid discul", DiskOperation.READ) { app -> val used = mounted(app); val x = take(app, d); try { slots = x.slots() } catch (e: Throwable) { x.close(); throw e }; disk = x; device = d.deviceName; if (used) note = "Android folosea discul până acum. De aceea, la verificare poate apărea că nu a fost scos corect."
            slots.singleOrNull { it.count > 0 }?.let { x.choose(it); slot = it; look() } } }
    fun choose(c: Context, s: UsbDisk.Slot) { val x = disk ?: return; start(c, "Citesc discul", DiskOperation.READ) { x.choose(s); slot = s; volumes = emptyMap(); tests = emptyList(); smart = null; smartAsked = false; look() } }
    private fun look() { map = null; show("Citesc tabela de partiții", 200); map = DiskReader.map(disk!!) }
    fun check(c: Context, p: DiskPart) { val x = disk ?: return; start(c, "Verific partiția ${p.number}", DiskOperation.READ, true) { val r = VolumeChecker.check(x.part(p.start, p.count), p.fs) { s, k -> show(s, k) }; volumes = volumes + (p.number to r); outcome = r.findings } }
    /** [p] null means the partition table itself. Old content is saved on the phone before anything is written. */
    fun repair(c: Context, p: DiskPart?, fixes: List<Fix>) { val x = disk ?: return; val s = slot ?: return; if (fixes.isEmpty()) return
        start(c, "Repar ${if (p == null) "tabela de partiții" else "partiția ${p.number}"}", DiskOperation.REPAIR, true) { app -> same(x, s); val st = p?.start ?: 0L; val n = p?.count ?: x.count; val w = x.part(st, n); val o = Overlay(w); show("Pregătesc schimbările", 100); fixes.forEach { it.run(o) }; val d = o.diff()
            if (d.isEmpty()) { note = "Nu a fost nimic de schimbat." } else { show("Salvez conținutul vechi pe telefon", 300); val need = d.sumOf { it.second.size.toLong() * 2 }; check(app.filesDir.usableSpace > need + 50_000_000) { "Nu este loc pe telefon pentru copia de siguranță" }; val t = File(app.filesDir, "disk_undo.tmp"); FileOutputStream(t).use { f -> DiskUndo.write(f, DiskUndo.Saved(s.name, x.size, System.currentTimeMillis(), st, n, d)); f.fd.sync() }; val to = undoFile(app); to.delete(); check(t.renameTo(to)) { "Copia de siguranță nu a putut fi salvată" }
                Overlay.commit(w, d) { i -> show("Scriu ${i + 1} din ${d.size}", 400 + 400 * i / d.size) }; note = "Reparat și recitit. Conținutul vechi este păstrat pe telefon." }
            volumes = if (p == null) emptyMap() else volumes - p.number; look(); map?.parts?.firstOrNull { it.start == st && p != null }?.let { q -> val r = VolumeChecker.check(x.part(q.start, q.count), q.fs) { a, k -> show(a, 800 + k / 5) }; volumes = volumes + (q.number to r) } } }
    fun undoFile(c: Context) = File(c.filesDir, "disk_undo.bin")
    fun undoFor(c: Context): Long? = slot?.let { s -> runCatching { DataInputStream(undoFile(c).inputStream()).use { i -> i.readInt(); val n = i.readUTF(); val z = i.readLong(); val t = i.readLong(); t.takeIf { n == s.name && z == s.size } } }.getOrNull() }
    fun undo(c: Context) { val x = disk ?: return; val s = slot ?: return; start(c, "Anulez ultima reparație", DiskOperation.RESTORE, true) { app -> same(x, s); val u = undoFile(app).inputStream().use { DiskUndo.read(it) }; require(u.disk == s.name) { "Nu este același disc" }; DiskUndo.undo(x, u); undoFile(app).delete(); volumes = emptyMap(); look(); note = "Discul este ca înainte de reparație." } }
    /** A card changed in the reader keeps the same USB address, so its size and name are read again. */
    private fun same(x: UsbDisk, s: UsbDisk.Slot) { val now = x.slots().firstOrNull { it.lun == s.lun }; check(now != null && now.name == s.name && now.count == s.count && now.block == s.block) { "Discul sau cardul a fost schimbat. Deschide-l din nou." }; check(!now.locked) { "Discul este protejat la scriere" } }
    fun format(c: Context, k: DiskFormat.Kind, label: String) { val x = disk ?: return; val s = slot ?: return; start(c, "Formatez", DiskOperation.FORMAT, true) { app -> same(x, s); undoFile(app).delete(); map = null; volumes = emptyMap(); DiskFormat.run(x, k, label, System.nanoTime()) { a, p -> show(a, p) }; look(); note = "Gata: ${if (k == DiskFormat.Kind.FAT32) "FAT32" else "exFAT"}, verificat prin recitire. Acum îl poți ejecta sau îl poți da înapoi lui Android." } }
    fun surface(c: Context, points: Int) { val x = disk ?: return; start(c, if (points > 0) "Test rapid de citire" else "Citire completă", DiskOperation.READ, true) { val r = DiskTests.surface(x, points, { !stop }) { p, v -> step = "%.1f MB/s".format(java.util.Locale.ROOT, v).replace('.', ',') + " • ${p / 10}%"; part = p.toInt(); tell() }; tests = r.findings(); outcome = tests; if (stop) note = "Oprit înainte de final." } }
    fun capacity(c: Context, full: Boolean) { val x = disk ?: return; val s = slot ?: return; start(c, if (full) "Test complet de capacitate" else "Test rapid de capacitate", DiskOperation.CAPACITY, true) { app -> same(x, s); if (stop) throw InterruptedException(); undoFile(app).delete(); map = null; volumes = emptyMap(); note = "Discul nu mai are partiții. Formatează-l înainte de folosire."
            x.write(0, ByteArray(65536)); val r = if (full) DiskTests.fill(x, System.nanoTime(), { !stop }) { a, p -> step = a; part = p; tell() } else DiskTests.capacity(x, 1500, System.nanoTime(), { !stop }) { a, p -> step = a; part = p; tell() }; tests = listOf(r.finding()); outcome = tests; x.write(0, ByteArray(65536)); x.flush(); look() } }
    fun askSmart(c: Context) { val x = disk ?: return; start(c, "Citesc SMART", DiskOperation.READ) { smart = x.smart(); smartAsked = true } }

    /** For the emulator test only: a long reading without a disk, which ends when [go] says so. */
    internal fun rehearse(c: Context, go: () -> Boolean) = start(c, "Citire completă", DiskOperation.READ, true) { while (go()) { show("Probă", 500); Thread.sleep(50) }; outcome = listOf(Finding(Level.GOOD, "Tot discul se citește", "")) }
    /** For rehearsals and tests only: shows a finished state without a disk. */
    internal fun preview(s: UsbDisk.Slot, m: DiskMap, v: Map<Int, VolumeCheck>, t: List<Finding>) { device = "preview"; slots = listOf(s); slot = s; map = m; volumes = v; tests = t; tell() }
}

/** Size of the volumes Android uses. Apps may not look inside a USB volume, so the system's storage statistics are asked by the volume's identifier. */
object VolumeSpace { class Row(val name: String, val state: String, val total: Long, val free: Long)
    /** The identifier StorageManager gives to a FAT or exFAT volume such as 1A2B-3C4D; null for other kinds. */
    fun id(s: String?): java.util.UUID? = when { s == null -> null; Regex("[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}").matches(s) -> java.util.UUID.fromString("fafafafa-fafa-5afa-8afa-fafa" + s.replace("-", "")); s.length == 36 -> runCatching { java.util.UUID.fromString(s) }.getOrNull(); else -> null }
    /** Total is the size of the whole disk, rounded by Android to the size written on the package. */
    fun rows(c: Context): List<Row> { val m = c.getSystemService(android.app.usage.StorageStatsManager::class.java)
        return c.getSystemService(StorageManager::class.java).storageVolumes.filter { it.isRemovable }.map { v -> val on = v.state == "mounted" || v.state == "mounted_ro"; val u = if (on) id(v.uuid) else null; val dir = if (on && android.os.Build.VERSION.SDK_INT >= 30) v.directory else null
            fun ask(f: (java.util.UUID) -> Long) = u?.let { runCatching { f(it) }.getOrNull() }?.takeIf { it > 0 }
            Row(v.getDescription(c).orEmpty(), v.state, ask { m.getTotalBytes(it) } ?: dir?.totalSpace ?: 0L, ask { m.getFreeBytes(it) } ?: dir?.usableSpace ?: 0L) } }
    fun text(r: Row): String = if (r.total <= 0) "" else GB.text(r.total) + if (r.free > 0) ", liberi ${GB.text(r.free)}" else ""
}

/** What was plugged in and when, only on this phone. Serial numbers are not kept. */
object UsbHistory { class Row(val time: Long, val on: Boolean, val id: String, val name: String)
    private fun prefs(c: Context) = c.getSharedPreferences("usb_history", 0)
    fun note(c: Context, on: Boolean, d: UsbDevice) { runCatching { val n = UsbIdentify.of(d.vendorId, d.productId, d.manufacturerName.orEmpty(), d.productName.orEmpty(), classes(d)).name; save(c, (rows(c) + Row(System.currentTimeMillis(), on, SdrCatalog.id(d.vendorId, d.productId).uppercase(), n)).takeLast(120)) } }
    fun classes(d: UsbDevice) = (0 until d.interfaceCount).map { d.getInterface(it).run { Triple(interfaceClass, interfaceSubclass, interfaceProtocol) } }
    private fun save(c: Context, l: List<Row>) = prefs(c).edit().putString("rows", encode(l)).apply()
    fun encode(l: List<Row>) = l.joinToString("\n") { "${it.time}\t${if (it.on) 1 else 0}\t${it.id}\t${it.name.replace(Regex("[\t\n\r]"), " ")}" }
    fun decode(s: String) = s.lines().mapNotNull { x -> x.split('\t').takeIf { it.size == 4 }?.let { p -> p[0].toLongOrNull()?.let { Row(it, p[1] == "1", p[2], p[3]) } } }
    fun rows(c: Context) = decode(prefs(c).getString("rows", "").orEmpty())
    /** Unplugged and back within ten seconds: nobody does that by hand on purpose very often. */
    fun drops(l: List<Row>, id: String): Int { val x = l.filter { it.id == id }.sortedBy { it.time }; return x.zipWithNext().count { (a, b) -> !a.on && b.on && b.time - a.time in 0..10_000 } }
    /** The page had another name until v0.65; saved orders and favourites keep working. */
    fun rename(c: Context) = listOf("radio_iot", AppTheme.PREFS).distinct().forEach { f -> val p = c.getSharedPreferences(f, 0); p.all.forEach { (k, v) -> if (v is String && "\"USB diagnostic\"" in v) p.edit().putString(k, v.replace("\"USB diagnostic\"", "\"USB Analyzer\"")).apply() } }
    fun clear(c: Context) = prefs(c).edit().clear().apply()
    fun link(c: Context, id: String, name: String, s: LinkStats) = prefs(c).edit().putString("links", (links(c) + "${System.currentTimeMillis()}\t$id\t${name.replace(Regex("[\t\n\r]"), " ").take(40)}\t${s.title()}\t${s.text()}").takeLast(30).joinToString("\n")).apply()
    fun links(c: Context): List<String> = prefs(c).getString("links", "").orEmpty().lines().filter { it.isNotBlank() }
}

/** Reads the device descriptor again and again over the control channel. It changes nothing on the device. */
object LinkTest { @Volatile var running = false; private set
    @Volatile var stats = LinkStats(); private set
    @Volatile var id = ""; private set
    @Volatile var seconds = 0; private set
    @Volatile private var stop = false
    @Volatile private var next: UsbDevice? = null
    var changed: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    fun cancel() { stop = true }
    /** Told by the page when a device comes back and may be used again. */
    fun back(d: UsbDevice) { if (running && SdrCatalog.id(d.vendorId, d.productId).uppercase() == id) next = d }
    fun lost(d: UsbDevice) { if (running && SdrCatalog.id(d.vendorId, d.productId).uppercase() == id) stats.drops++ }
    fun start(c: Context, d: UsbDevice, secs: Int) { if (running) return; running = true; stop = false; next = d; id = SdrCatalog.id(d.vendorId, d.productId).uppercase(); stats = LinkStats(); seconds = secs; val m = c.applicationContext.getSystemService(UsbManager::class.java); val app = c.applicationContext
        Thread({ val end = System.nanoTime() + secs * 1_000_000_000L; var conn: android.hardware.usb.UsbDeviceConnection? = null; var held: DeviceUse.Hold? = null; var row = 0; var shown = 0L; val b = ByteArray(18)
            while (!stop && System.nanoTime() < end) { next?.let { n -> next = null; runCatching { conn?.close() }; held?.close(); held = runCatching { DeviceUse.take(n, "testul de legătură USB") }.onFailure { AppLog.note("USB", "test legătură: ${it.message}"); stop = true }.getOrNull(); conn = if (held == null) null else runCatching { m.openDevice(n) }.getOrNull(); row = 0 }; val x = conn
                if (x == null) Thread.sleep(100) else { val t = System.nanoTime(); val k = x.controlTransfer(0x80, 6, 0x100, 0, b, 18, 500); val ok = k == 18 && b[1].toInt() == 1; stats.add(if (ok) ((System.nanoTime() - t) / 1000).toInt() else null); if (ok) { row = 0; Thread.sleep(2) } else { row++; Thread.sleep(20); if (row >= 20) { runCatching { x.close() }; conn = null } } }
                val now = System.nanoTime(); if (now - shown > 300_000_000) { shown = now; main.post { changed?.invoke() } } }
            runCatching { conn?.close() }; held?.close(); AppLog.event(app, "USB", "test legătură $id • ${stats.title()} • ${stats.text()}"); running = false; main.post { changed?.invoke() } }, "RadioIoT-usb-link").start() }
}
