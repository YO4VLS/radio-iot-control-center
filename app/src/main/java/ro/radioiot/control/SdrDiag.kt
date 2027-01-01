package ro.radioiot.control

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Native questions for RTL2832U sticks. Nothing here writes to the EEPROM or powers the antenna. */
class RtlDiag(manager: UsbManager, d: UsbDevice, val rate: Int) : AutoCloseable {
    private external fun nativeOpen(fd: Int, rate: Int): Long
    private external fun nativeTuner(h: Long): Int
    private external fun nativeEeprom(h: Long): ByteArray?
    private external fun nativeTune(h: Long, hz: Long): Int
    private external fun nativeGains(h: Long): IntArray?
    private external fun nativeGain(h: Long, tenths: Int): Int
    private external fun nativeReset(h: Long): Int
    private external fun nativeRead(h: Long, data: ByteArray, off: Int, len: Int): Int
    private external fun nativeStream(h: Long, secs: Int, queued: Boolean): LongArray?
    private external fun nativeClose(h: Long)
    private val held = DeviceUse.take(d, "diagnosticul SDR")
    private val usb = try { manager.openDevice(d) ?: error("Stickul nu poate fi deschis. Poate fi folosit de altă aplicație.") } catch (e: Exception) { held.close(); throw e }
    private var h = 0L
    init { try { h = nativeOpen(usb.fileDescriptor, rate); check(h != 0L) { "Driverul nu a pornit" } } catch (e: Throwable) { usb.close(); held.close(); throw e } }
    val tuner get() = nativeTuner(h)
    fun eeprom() = nativeEeprom(h)
    fun tune(mhz: Double) = nativeTune(h, Math.round(mhz * 1e6))
    val gains: IntArray get() = nativeGains(h) ?: IntArray(0)
    fun gain(tenths: Int) = nativeGain(h, tenths)
    fun stream(secs: Int, queued: Boolean) = nativeStream(h, secs, queued)?.let { SdrMeasure.Stream(it[0], it[1], it[2], rate) }
    fun probe(): SdrRateProbe {
        val v = nativeStream(h, 5, true)
        if (v == null || v.size < 4) return SdrRateProbe(rate, 0, 0, null, "Rezultat nativ indisponibil")
        return SdrRateProbe(rate, v[0], v[2], v[1], if (v[3] < 0) "Transfer RTL întrerupt (cod ${v[3]})" else "")
    }
    fun level(): IqLevel { nativeReset(h); val b = ByteArray(262144); fun fill(n: Int) { var at = 0; while (at < n) { val r = nativeRead(h, b, at, minOf(n - at, 131072)); check(r > 0) { "Stickul nu mai trimite date" }; at += r } }
        fill(131072); fill(b.size); return IqLevel.of(b, rate) }
    override fun close() { val x = h; h = 0; try { if (x != 0L) nativeClose(x) } finally { usb.close(); held.close() } }
}

/** Runs one diagnosis at a time and keeps the result while the owner moves between pages. */
object SdrDiag {
    @Volatile var running = false; private set
    @Volatile var step = ""; private set
    @Volatile var part = 0; private set
    @Volatile var result: SdrMeasure? = null
    @Volatile var time = 0L; private set
    @Volatile var previous = ""; private set
    @Volatile private var stop = false
    /** Called on the main thread after every change. */
    var changed: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    private fun tell(s: String, p: Int) { if (stop) throw InterruptedException(); step = s; part = p; main.post { changed?.invoke() } }
    fun cancel() { stop = true }

    fun plain(d: UsbDevice, m: SdrModel) = SdrMeasure(m, SdrCatalog.id(d.vendorId, d.productId), d.manufacturerName.orEmpty().trim(), d.productName.orEmpty().trim(), runCatching { d.serialNumber }.getOrNull().orEmpty())
    fun start(c: Context, d: UsbDevice, m: SdrModel, rates: Boolean = false) { if (running) return
        running = true; stop = false; step = "Pornesc testul"; part = 0; result = null; previous = ""; val app = c.applicationContext; val usb = app.getSystemService(UsbManager::class.java); AppLog.event(app, "DIAGNOSTIC SDR", "${m.name} • ${SdrCatalog.id(d.vendorId, d.productId)}")
        Thread({ var x = SdrMeasure(m, SdrCatalog.id(d.vendorId, d.productId))
            try {
                x = plain(d, m)
                if (rates) probeRates(usb, d, m) { rows -> x = x.copy(probes = rows) }
                else when (m.test) { SdrTest.RTL -> rtl(usb, d, x) { x = it }; SdrTest.HACKRF, SdrTest.VERSION -> hack(usb, d, x) { x = it }; SdrTest.NONE -> {} } }
            catch (e: InterruptedException) { x = x.copy(error = "Oprit de tine înainte de final.") }
            catch (e: Throwable) { x = x.copy(error = (e.message ?: e.javaClass.simpleName).trimEnd('.') + ".") }
            val f = SdrAdvice.findings(x, latest(app)); time = System.currentTimeMillis(); if (!stop) remember(app, x, f); AppLog.event(app, "DIAGNOSTIC SDR", "${SdrAdvice.name(x)} • ${SdrAdvice.word(SdrAdvice.verdict(f))}" + f.filter { it.level == Level.CHECK || it.level == Level.BAD }.joinToString("") { " • " + it.title + if (it.title == "Semnal prea puternic") ": " + it.detail else "" } + if (x.error.isEmpty()) "" else " • ${x.error}")
            result = x; running = false; main.post { changed?.invoke() } }, "RadioIoT-sdr-diag").start() }

    private fun probeRates(usb: UsbManager, d: UsbDevice, model: SdrModel, save: (List<SdrRateProbe>) -> Unit) {
        val hack = HackRfRx.matches(d)
        require(hack || model.test == SdrTest.RTL)
        val buffer = ByteArray(262144)
        fun problem(): String? {
            val now = usb.deviceList[d.deviceName]
            return when {
                now == null || now.deviceId != d.deviceId || now.vendorId != d.vendorId || now.productId != d.productId ->
                    "Dispozitiv deconectat sau schimbat. Repornește manual testul."
                !usb.hasPermission(d) -> "Permisiunea USB lipsește."
                else -> null
            }
        }
        SdrRateProbe.run(hack, { rate, progress ->
            tell("Flux USB: ${SdrRateProbe.format(rate)} MS/s", progress)
            fun failed(reason: String) = SdrRateProbe(rate, 0, 0, null, reason)
            try {
                if (progress > 0) Thread.sleep(250)
                if (stop) throw InterruptedException()
                val reason = problem()
                when {
                    reason != null -> failed(reason)
                    hack -> hackProbe(usb, d, rate, buffer)
                    !RtlNativeRx.available -> failed("Driverul RTL nativ lipsește.")
                    else -> RtlDiag(usb, d, rate).use { it.probe() }
                }
            } catch (e: InterruptedException) { throw e }
            catch (e: DeviceBusy) { failed(e.message!!) }
            catch (e: SecurityException) { failed("Acces USB refuzat.") }
            catch (e: Exception) {
                failed(problem() ?: "Deschidere sau transfer USB nereușit. Verifică dacă receptorul este ocupat, cablul și alimentarea.")
            }
        }, save)
        tell("Test de debit încheiat", 1000)
    }

    private fun hackProbe(usb: UsbManager, d: UsbDevice, rate: Int, b: ByteArray): SdrRateProbe =
        HackRfRx.open(usb, d, 98_000_000L, rate, 32, 30, queued = true, user = "diagnosticul SDR").use { r ->
            val input = DataInputStream(r)
            repeat(4) { input.readFully(b) }
            val before = r.shortfalls()
            var bytes = 0L
            val start = System.nanoTime()
            while (System.nanoTime() - start < 5_000_000_000L) {
                if (stop) throw InterruptedException()
                input.readFully(b)
                bytes += b.size
            }
            val ms = (System.nanoTime() - start) / 1_000_000
            val after = r.shortfalls()
            val gaps = if (before != null && after != null && after >= before) after - before else null
            SdrRateProbe(rate, bytes, ms, gaps, if (r.transferRetries > 0) "Transferuri USB reîncercate: ${r.transferRetries}" else "")
        }

    private val spots = listOf("Aviație" to 124.0, "Radioamatori 2 m" to 145.0, "Nave AIS" to 162.0, "Radiosonde" to 403.0, "Senzori 433" to 434.0, "Senzori 868" to 868.3, "Avioane ADS-B" to 1090.0)
    private fun rtl(usb: UsbManager, d: UsbDevice, start: SdrMeasure, save: (SdrMeasure) -> Unit) { check(RtlNativeRx.available) { "Driverul nativ lipsește din această versiune" }; var x = start
        fun keep(m: SdrMeasure) { x = m; save(m) }
        tell("Deschid stickul și caut tunerul", 20)
        RtlDiag(usb, d, 2_400_000).use { r -> keep(x.copy(tuner = r.tuner)); val t = Tuners.of(x.tuner)
            tell("Citesc EEPROM-ul de două ori", 60); val a = r.eeprom(); val b = r.eeprom(); keep(x.copy(eeprom = a?.let { Eeprom(it) }, eepromRead = a != null, eepromSame = a != null && b != null && a.contentEquals(b)))
            if (!Tuners.usable(x.tuner)) return
            val gains = r.gains.sortedArray(); if (gains.size > 1) r.gain(gains[gains.size * 6 / 10])
            if (t.reportsLock) { val top = if (x.tuner == 1) 2200 else 1750; val got = ArrayList<Pair<Double, Int>>(); for (f in (if (x.tuner == 1) 50 else 25)..top step 25) { tell("PLL: $f MHz", 80 + 270 * f / top); got += f.toDouble() to if (r.tune(f.toDouble()) == 1) 1 else 0 }; keep(x.copy(sweep = got)) }
            r.tune(300.0); tell("Flux USB: 5 secunde", 380); keep(x.copy(stream = r.stream(5, true))); tell("Flux USB: citire simplă", 520); if (x.stream?.bytes ?: 0 > 0) keep(x.copy(single = r.stream(3, false)))
            check(x.stream?.bytes ?: 0 > 0) { "Stickul nu trimite date" }
            if (gains.size > 1) { tell("Reglajul câștigului", 600); r.tune(300.0); r.gain(gains.first()); val low = r.level().dbfs; r.gain(gains.last()); val high = r.level().dbfs; r.gain(gains[gains.size * 6 / 10]); keep(x.copy(gainRise = high - low)) }
            val list = (89..107 step 2).map { "Radio FM $it" to it.toDouble() } + spots; val pts = ArrayList<RadioPoint>()
            list.filter { (_, f) -> t.spans.any { f in it.from..it.to } }.let { l -> l.forEachIndexed { i, (n, f) -> tell("Recepție: $n", 650 + 250 * i / l.size); val lock = r.tune(f); pts += RadioPoint(n, f, lock, if (lock > 0) r.level() else null); keep(x.copy(points = pts.toList())) } }
            if (t.reportsLock) { val again = x.sweep.map { it.first }.filter { it >= 1200 }; keep(x.copy(warm = again.mapIndexed { i, f -> tell("PLL după încălzire: ${f.toInt()} MHz", 910 + 80 * i / again.size); f to if (r.tune(f) == 1) 1 else 0 })) }
        } }

    private val boards = mapOf(0 to "HackRF Jellybean", 1 to "HackRF Jawbreaker", 2 to "HackRF One", 3 to "rad1o", 4 to "HackRF One (r9)", 5 to "HackRF Pro")
    fun hackRf(id: Int) = boards[id].orEmpty()
    private fun hack(usb: UsbManager, d: UsbDevice, start: SdrMeasure, save: (SdrMeasure) -> Unit) { var x = start; val family = d.vendorId == 0x1d50 && d.productId != 0x60a1
        fun keep(m: SdrMeasure) { x = m; save(m) }
        tell("Citesc placa și firmware-ul", 60)
        val held = DeviceUse.take(d, "diagnosticul SDR"); val c = try { usb.openDevice(d) ?: error("Aparatul nu poate fi deschis") } catch (e: Exception) { held.close(); throw e }
        try { fun ask(q: Int, n: Int): ByteArray? { val b = ByteArray(n); val k = c.controlTransfer(0xc0, q, 0, 0, b, n, 1000); return if (k > 0) b.copyOf(k) else null }
            fun text(b: ByteArray?) = b?.takeWhile { it.toInt() != 0 }?.map { (it.toInt() and 255).toChar() }?.filter { it.code in 32..126 }?.joinToString("").orEmpty().trim()
            if (!family) { keep(x.copy(firmware = text(ask(if (d.vendorId == 0x03eb) 9 else 10, 63)))); return }
            val api = c.rawDescriptors?.takeIf { it.size > 13 }?.let { (it[12].toInt() and 255) or ((it[13].toInt() and 255) shl 8) } ?: 0
            keep(x.copy(usbApi = api, board = ask(14, 1)?.let { boards[it[0].toInt() and 255] }.orEmpty(), firmware = text(ask(15, 127)))); FirmwareKnown.keep("hackrf", FirmwareSeen(x.board.ifEmpty { "HackRF" }, x.board, x.firmware, "citit prin USB"))
            // The board tests itself when it starts; this only reads the stored answer.
            if (api >= 0x0109) ask(56, 4096)?.takeIf { it.size > 1 }?.let { b -> keep(x.copy(selfTest = (b[0].toInt() != 0) to b.drop(1).takeWhile { it.toInt() != 0 }.map { (it.toInt() and 255).toChar() }.filter { it.code in 32..126 || it == '\n' }.joinToString(""))) }
        } finally { c.close(); held.close() }
        if (x.model.test != SdrTest.HACKRF) return
        val rate = 8_000_000; tell("Flux USB: 4 secunde la 8 MS/s", 200)
        // The interface was closed a moment ago; some phones need a short time before it opens again.
        fun again(): HackRfRx { for (n in 1..5) { try { return HackRfRx.open(usb, d, 98_000_000L, rate, 32, 30, user = "diagnosticul SDR") } catch (e: Exception) { if (n == 5) throw e; Thread.sleep(350) } }; error("HackRF ocupat") }
        Thread.sleep(200); again().use { r -> val g = HackGain(); val b = ByteArray(262144); val input = DataInputStream(r); repeat(4) { input.readFully(b) }
            val before = r.shortfalls(); val t0 = System.nanoTime(); var n = 0L; while (System.nanoTime() - t0 < 4_000_000_000L) { if (stop) throw InterruptedException(); input.readFully(b); n += b.size }
            val ms = (System.nanoTime() - t0) / 1_000_000; val after = r.shortfalls(); keep(x.copy(stream = SdrMeasure.Stream(n, 0, ms, rate), shortfalls = if (before != null && after != null && after >= before && r.transferRetries == 0L) after - before else null))
            val list = listOf("Unde scurte 41 m" to 7.2, "Radio FM jos" to 91.0, "Radio FM mijloc" to 98.0, "Radio FM sus" to 105.0) + spots + listOf("Wi-Fi 2,4 GHz" to 2440.0); val pts = ArrayList<RadioPoint>()
            list.forEachIndexed { i, (name, f) -> tell("Recepție: $name", 450 + 520 * i / list.size); r.retune(Math.round(f * 1e6)); Thread.sleep(60); repeat(4) { input.readFully(b) }
                // The same gain is too much beside a transmitter and too little on a quiet band.
                for (k in 0 until 5) { val (l, clip) = HackGain.measure(b, b.size / 2); val t = HackGain.next(g.total, l, clip); if (t == g.total) break; g.total = t; r.gains(g.lna, g.vga); Thread.sleep(30); repeat(3) { input.readFully(b) } }
                pts += RadioPoint(name, f, 2, IqLevel.of(b, rate)); keep(x.copy(points = pts.toList())) }
        } }

    private fun prefs(c: Context) = c.getSharedPreferences("sdr_diag", 0)
    fun latest(c: Context) = prefs(c).getString("hackrf", null)?.takeIf { (SdrAdvice.compare(SdrAdvice.HACKRF_KNOWN, it) ?: 1) < 0 } ?: SdrAdvice.HACKRF_KNOWN
    /** The last tests of each device stay on the phone, so that a slow decline can be seen. */
    private fun remember(c: Context, x: SdrMeasure, f: List<Finding>) { runCatching { val key = x.id + ":" + Integer.toHexString((x.serial + x.product).hashCode()); val old = JSONArray(prefs(c).getString("history", "[]"))
        val list = (0 until old.length()).map { old.getJSONObject(it) }; list.lastOrNull { it.optString("k") == key }?.let { o -> previous = Style.date(o.optLong("t")) + " • " + o.optString("v") + o.optString("s").let { s -> if (s.isEmpty()) "" else " • $s" } }
        val facts = listOfNotNull(x.probes.takeIf { it.isNotEmpty() }?.let { SdrRateProbe.summary(it) }, x.points.mapNotNull { it.level?.peak }.maxOrNull()?.let { "cel mai puternic semnal %.0f dB peste zgomot".format(Locale.US, it) }, x.stream?.let { if (x.model.test == SdrTest.HACKRF && x.shortfalls == null) "pierderi USB necunoscute" else "pierderi USB: ${it.gaps + (x.shortfalls ?: 0)}" }).joinToString(" • ")
        prefs(c).edit().putString("history", JSONArray((list + JSONObject().put("k", key).put("t", time).put("v", SdrAdvice.word(SdrAdvice.verdict(f))).put("s", facts)).takeLast(40)).toString()).apply() } }
    /** Asked by the owner: the tag of the newest official HackRF release. */
    fun checkHackRf(c: Context, done: (String) -> Unit) { val app = c.applicationContext
        Thread { val r = runCatching { val u = URL("https://api.github.com/repos/greatscottgadgets/hackrf/releases/latest").openConnection() as HttpURLConnection
            try { u.connectTimeout = 6000; u.readTimeout = 10000; u.setRequestProperty("Accept", "application/vnd.github+json"); u.setRequestProperty("User-Agent", "RadioIoTAndroid"); check(u.responseCode == 200) { "GitHub a răspuns ${u.responseCode}" }
                JSONObject(u.inputStream.bufferedReader().readText()).getString("tag_name").removePrefix("v").also { check(SdrAdvice.firmware(it) != null) { "versiune necunoscută" } } } finally { u.disconnect() } }
            r.onSuccess { prefs(app).edit().putString("hackrf", it).apply() }; main.post { done(r.fold({ "Ultima versiune oficială: $it" }, { "Nu am putut verifica: ${it.message}" })) } }.start() }
    object Style { fun date(t: Long): String = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(java.util.Date(t)) }
}
