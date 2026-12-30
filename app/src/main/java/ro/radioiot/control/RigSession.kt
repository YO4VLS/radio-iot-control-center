package ro.radioiot.control

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** One station followed by the "Ascultă trecerea" page. All commands run on one thread; closing the page releases the key and puts back the station. */
class RigSession(private val c: Context, val model: RigModel, private val plan: () -> Triple<SatTrack, RigSide, RigSide?>?, private val changed: () -> Unit) {
    sealed class Place { class Usb(val d: UsbDevice) : Place(); class Ble(val d: BluetoothDevice, val pin: String) : Place(); class Net(val host: String, val port: Int) : Place() }
    private val main = Handler(Looper.getMainLooper()); private val wake = LinkedBlockingQueue<Int>(); private var follower: RigFollower? = null
    @Volatile private var open = true; @Volatile private var wanted = false; @Volatile private var again = false
    @Volatile var status = "Mă conectez…"; private set
    @Volatile var name = ""; private set
    @Volatile var keyed = false; private set
    @Volatile var failed = false; private set
    @Volatile var rx = 0L; private set
    @Volatile var tx = 0L; private set
    val working get() = name.isNotEmpty() && !failed && open

    private companion object { val gate = Any() }
    /** A new connection waits until the previous one has let go of the port. */
    fun start(p: Place) { Thread({ synchronized(gate) { run(p) } }, "RadioIoT-CAT").start() }
    /** Key down or up. The answer comes through [changed]. */
    fun key(on: Boolean) { wanted = on; wake.offer(1) }
    /** The satellite or its frequencies changed. */
    fun replan() { again = true; wake.offer(1) }
    fun close() { wanted = false; open = false; wake.offer(1) }

    private fun tell(s: String, problem: Boolean = false) { if (s != status) { status = s; if (problem) AppLog.problem("STAȚIE", "${model.title}: $s") else AppLog.note("STAȚIE", "${model.title}: $s") }; main.post(changed) }
    private fun run(p: Place) {
        var shut: () -> Unit = {}
        try {
            val rig = when (p) {
                is Place.Usb -> { var found: SatRig? = null; var last: Exception? = null
                    for (b in model.bauds) { if (!open) return; tell("Caut stația la $b baud…"); val port = UsbBinaryPort.open(c.getSystemService(UsbManager::class.java), p.d, b, model.stopBits, "controlul stației"); val r = SatRig.of(model, object : RadioWire { override fun write(data: ByteArray) = port.write(data); override fun read(timeout: Int) = port.read(timeout) })
                        try { name = r.identify(); found = r; shut = { port.close() }; AppLog.note("STAȚIE", "$name la $b baud"); break } catch (e: Exception) { last = e; port.close() } }
                    found ?: throw last!! }
                is Place.Ble -> { val inbox = LinkedBlockingQueue<ByteArray>(); val link = BleKissLink(c, { inbox.offer(it) }) { s -> if (open && name.isEmpty()) tell(s) }; shut = { main.post { link.close() } }; main.post { link.connect(p.d) }
                    val stop = System.nanoTime() + 60_000_000_000L; while (!link.canSend) { check(open) { "Oprit" }; check(!link.isClosed && System.nanoTime() < stop) { status }; Thread.sleep(100) }
                    SatRig.of(model, object : RadioWire { override fun write(data: ByteArray) { check(!link.isClosed) { "Legătura Bluetooth s-a întrerupt" }; main.post { link.send(data) } }; override fun read(timeout: Int): ByteArray { if (link.isClosed) error("Legătura Bluetooth s-a întrerupt"); return inbox.poll(timeout.toLong(), TimeUnit.MILLISECONDS) ?: byteArrayOf() } }, p.pin).also { name = it.identify() } }
                is Place.Net -> { val s = Socket(); shut = { runCatching { s.close() } }; NetDelay.connect(s, "Stație prin rețea", p.host, p.port, 5000); s.tcpNoDelay = true; val b = ByteArray(1024)
                    SatRig.of(model, object : RadioWire { override fun write(data: ByteArray) { s.getOutputStream().write(data); s.getOutputStream().flush() }; override fun read(timeout: Int): ByteArray { s.soTimeout = timeout; val n = try { s.getInputStream().read(b) } catch (e: java.net.SocketTimeoutException) { 0 }; check(n >= 0) { "rigctld a închis legătura" }; return b.copyOf(n) } }).also { name = it.identify() } }
            }
            tell("Conectat: $name"); loop(rig)
        } catch (e: Exception) { failed = true; keyed = false; tell(e.message ?: e.javaClass.simpleName, true) }
        finally { runCatching { follower?.end() }.onFailure { val first = !failed; failed = true; if (first) tell(it.message ?: "Stația nu a putut fi readusă la setările ei", true) }; follower = null; keyed = false; shut(); if (!failed) tell("Deconectat") else main.post(changed) }
    }
    private fun loop(rig: SatRig) {
        var errors = 0; var quiet = 0L; again = true
        while (open) {
            val now = System.currentTimeMillis()
            try {
                if (again) { again = false; follower?.release(); keyed = false; val (track, down, up) = plan() ?: error("Alege satelitul și completează locatorul"); val f = RigFollower(rig, model, track, down, up); follower = f; f.begin(now) }
                val f = follower
                if (f != null) {
                    if (wanted && !f.keyed) { try { f.press(now); AppLog.note("STAȚIE", "emisie pornită de proprietar") } catch (e: Exception) { wanted = false; throw e } } else if (!wanted && f.keyed) { f.release(); AppLog.note("STAȚIE", "emisie oprită") }
                    f.tick(now); rx = f.rx; tx = f.tx; keyed = f.keyed; if (now >= quiet) tell("Conectat: $name")
                }; errors = 0
            } catch (e: Exception) { val was = follower?.keyed == true; wanted = false; try { follower?.release() } finally { keyed = false }; if (e is KeyStuck || follower?.rx == 0L || ++errors >= 4) throw e; quiet = now + 6000; tell(e.message ?: "Eroare", was); Thread.sleep(400) }
            main.post(changed); wake.poll(500, TimeUnit.MILLISECONDS); wake.clear()
        }
    }
}
