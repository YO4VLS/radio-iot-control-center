package ro.radioiot.control

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import java.io.Closeable
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** How the state of a station is read. The speed is chosen by the owner: at a wrong one, an old Yaesu could take the question for another command, so none is guessed. */
enum class RigLink(val title: String, val slot: Int?, val usb: Boolean, val bauds: List<Int>, val stopBits: Int, /** CAT is on the last of its serial ports. */ val lastPort: Boolean) {
    NET("Prin rețea, cu rigctld", null, false, listOf(0), 1, false),
    FT857("Cablu USB • Yaesu FT-817 / 818 / 857 / 897", 0, true, listOf(4800, 9600, 38400), 2, false),
    YAESU("Cablu USB • Yaesu FT-991 / 991A, FT-710, FTDX10, FTDX101", 0, true, listOf(38400, 4800, 9600, 19200, 115200), 2, false),
    X6100("Cablu USB • Xiegu X6100", 1, true, listOf(19200), 1, true),
    X6200("Cablu USB • Xiegu X6200", 1, true, listOf(19200), 1, true),
    G90("Cablu USB • Xiegu G90", 1, true, listOf(19200), 1, false);
    fun reader(w: RadioWire): RigReader = when (this) { NET -> HamlibReader(w); FT857 -> YaesuReader(w); YAESU -> YaesuTextReader(w); X6100 -> XieguReader(w, "Xiegu X6100", listOf(0xa4), XieguReader.X6100); X6200 -> XieguReader(w, "Xiegu X6200", listOf(0xa4), null); G90 -> XieguReader(w, "Xiegu G90", listOf(0x88, 0x70), null) }
    companion object { fun of(slot: Int) = values().filter { it.slot == null || it.slot == slot } }
}

/** The state of one station, followed also while its page is closed. It asks, and sets a frequency or a mode only after [allow]; the two slots work at the same time. Used on the main thread. */
class RigWatch(private val slot: Int, private val title: String) {
    interface Wire : RadioWire, Closeable
    private class Run(@Volatile var over: Boolean = false, @Volatile var wire: Wire? = null) { val wake = LinkedBlockingQueue<Order>(); fun end() { over = true; wake.offer(Order(null, null)); runCatching { wire?.close() } } }
    private class Order(val hz: Long?, val mode: String?)
    private var run: Run? = null
    /** Given by the owner for this link only. */
    var allowed = false; private set
    /** What became of the last setting. */
    var answer = ""; private set
    var modes = emptyList<String>(); private set
    var state = "Neconectat"; private set
    var now: RigState? = null; private set
    var changed: (() -> Unit)? = null
    val live get() = run != null
    private fun say(s: String) { state = s; changed?.invoke() }

    fun allow(on: Boolean) { allowed = on && live; answer = ""; changed?.invoke() }
    /** Sent once: a setting that fails is never repeated later. Null leaves the value as it is. */
    fun set(hz: Long?, mode: String?) { val r = run
        if (!allowed) { answer = "Permite întâi schimbarea frecvenței și a modului"; changed?.invoke(); return }
        if (r == null || now == null) { answer = "Stația nu răspunde acum; nu am trimis nimic"; changed?.invoke(); return }
        answer = "Trimit…"; changed?.invoke(); r.wake.offer(Order(hz, mode)) }
    /** Returns the state read after the setting and what to tell the owner. */
    private fun apply(rig: RigReader, o: Order): Pair<RigState, String> {
        val before = rig.read(); if (before.sending == true) return before to "Stația emite; nu am schimbat nimic"
        val hz = o.hz?.let { (it + rig.grid / 2) / rig.grid * rig.grid }; val refused = try { if (hz != null) rig.tune(hz); if (o.mode != null) rig.mode(o.mode); null } catch (e: RigRefusal) { e.message } catch (e: IllegalArgumentException) { e.message }
        val s = rig.read(); val ok = (hz == null || s.hz == hz) && (o.mode == null || s.mode == o.mode)
        return s to (refused ?: if (ok) "Confirmat de stație: ${RigState.mhz(s.hz)} ${s.mode}" else "Stația nu a preluat setarea; arată ${RigState.mhz(s.hz)} ${s.mode}") }

    /** [open] makes a new connection each time. A first attempt that fails ends here; a link that worked is made again until the owner stops it. */
    fun start(link: RigLink, open: () -> Wire) {
        close(); val r = Run(); run = r; say("Conectare…"); fun later(f: () -> Unit) = Sessions.post { if (run === r) f() }
        LinkBook.put(this, Link("rigwatch$slot", "Stare • $title", "Stații la distanță", { state }, { live }, { stop() }, { start(link, open) }))
        Sessions.pool.execute {
            var worked = false; var wait = PAUSES[0]; var why = ""
            while (!r.over) {
                try { open().use { w -> r.wire = w; if (r.over) return@use; val rig = link.reader(w); val name = rig.identify(); var misses = 0
                    if (!worked) Sessions.note("STAȚIE", "$title: urmăresc starea, numai citire") else Sessions.note("STAȚIE", "$title: legătura a revenit"); worked = true; r.wake.clear(); val known = rig.modes; later { modes = known; say("Conectat: $name") }
                    while (!r.over) {
                        try { val s = rig.read(); if (misses > 0) later { say("Conectat: $name") }; misses = 0; wait = PAUSES[0]; later { if (s != now) { now = s; changed?.invoke() } } }
                        // Lines that come late would be taken for the next answer, so a network link is made again at once.
                        catch (e: Exception) { if (r.over || link == RigLink.NET || ++misses >= 3) throw e; later { now = null; say(e.message ?: "Eroare") } }
                        val o = r.wake.poll(EVERY, TimeUnit.MILLISECONDS); if (o == null || r.over) continue
                        try { val (s, text) = apply(rig, o); Sessions.note("STAȚIE", "$title: setare cerută de proprietar"); later { now = s; answer = text; changed?.invoke() } }
                        catch (e: Exception) { later { now = null; answer = "Nu știu dacă setarea a ajuns la stație: ${e.message}"; changed?.invoke() }; throw e } } } }
                catch (e: Exception) { why = e.message ?: e.javaClass.simpleName }
                r.wire = null; if (r.over) break
                if (!worked) { later { run = null; now = null; say(why) }; return@execute }
                val s = wait; later { now = null; if (answer == "Trimit…") answer = "Legătura s-a întrerupt; nu știu dacă setarea a ajuns la stație"; say("Legătura s-a întrerupt: $why. Încerc din nou în $s s") }; if (s == PAUSES[0]) Sessions.note("STAȚIE", "$title: legătura s-a întrerupt")
                r.wake.clear(); if (!r.over) r.wake.poll(s * second, TimeUnit.MILLISECONDS); wait = PAUSES.firstOrNull { it > s } ?: s
            } } }
    fun stop() { if (!live) return; close(); say("Deconectat") }
    internal fun close() { val r = run; run = null; now = null; state = "Neconectat"; allowed = false; answer = ""; modes = emptyList(); r?.end() }

    companion object {
        val slots = listOf(RigWatch(0, "Yaesu"), RigWatch(1, "Xiegu"))
        private const val EVERY = 400L; private val PAUSES = listOf(3L, 6, 15, 30)
        /** A shorter second for tests. */
        internal var second = 1000L

        fun net(host: String, port: Int): () -> Wire = { val s = Socket()
            try { NetDelay.connect(s, "Stație prin rețea", host, port, 5000); s.tcpNoDelay = true } catch (e: Exception) { s.close(); throw e }
            object : Wire { private val b = ByteArray(1024)
                override fun write(data: ByteArray) { s.getOutputStream().write(data); s.getOutputStream().flush() }
                override fun read(timeout: Int): ByteArray { s.soTimeout = timeout; val n = try { s.getInputStream().read(b) } catch (e: java.net.SocketTimeoutException) { 0 }; check(n >= 0) { "rigctld a închis legătura" }; return b.copyOf(n) }
                override fun close() = s.close() } }
        /** [port] is 0 for the usual one of the model, or 1, 2… */
        fun usb(c: Context, d: UsbDevice, link: RigLink, baud: Int, port: Int): () -> Wire { val m = c.applicationContext.getSystemService(UsbManager::class.java); val first = d.deviceName; val vendor = d.vendorId; val product = d.productId
            return { // After the cable is plugged in again the device has another name; two of the same kind cannot be told apart then.
                val same = m.deviceList.values.filter { it.vendorId == vendor && it.productId == product }; val now = same.firstOrNull { it.deviceName == first } ?: same.singleOrNull() ?: error("Stația nu este pe USB")
                check(m.hasPermission(now)) { "Android cere din nou acordul pentru USB: apasă „Urmărește starea”" }
                val count = UsbBinaryPort.ports(now); val p = UsbBinaryPort.open(m, now, baud, link.stopBits, "starea stației", if (port > 0) minOf(port, count) - 1 else if (link.lastPort) count - 1 else 0)
                object : Wire { override fun write(data: ByteArray) = p.write(data); override fun read(timeout: Int) = p.read(timeout); override fun close() = p.close() } } }
        fun closeAll() = slots.forEach { it.close() }
    }
}
