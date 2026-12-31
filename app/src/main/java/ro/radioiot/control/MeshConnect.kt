package ro.radioiot.control

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.net.InetSocketAddress
import java.net.Socket

enum class MeshKind(val title: String, val module: String) { CORE("MeshCore", "MeshCore Companion"), TASTIC("Meshtastic", "Meshtastic") }

/** Finds out which firmware answers on a cable. Both questions only read; nothing is transmitted or stored by the node. */
object MeshProbe {
    fun which(w: CompanionWire, limitMs: Long, now: () -> Long, stop: () -> Boolean = { false }): MeshKind? {
        var core = false; var tastic = false; val a = MeshCoreFramer(setOf(0x3e)); val b = MtFramer(); val end = now() + limitMs; var ask = 0L; var turn = 0
        while (now() < end && !stop()) {
            // The boards restart when the port opens, so the questions are repeated until one is understood.
            if (now() >= ask) { ask = now() + 1200; if (turn++ % 2 == 0) w.write(MeshCoreFramer.frame(MeshCoreProtocol.query())) else { w.write(ByteArray(32) { 0xc3.toByte() }); w.write(MtFramer.frame(PbOut().int(3, 69420).done())) } }
            val d = w.read(); a.feed(d) { if (it.isNotEmpty() && it[0].toInt() == 13 && it.size >= 20) core = true }
            b.feed(d) { m -> runCatching { PbIn(m) }.getOrNull()?.let { x -> if (x.msg(3)?.has(1) == true || x.has(4) || x.has(5)) tastic = true } }
            if (core) return MeshKind.CORE; if (tastic) return MeshKind.TASTIC }
        return null
    }
}

/** Opens a node of either network. Used by the common page, so the owner does not have to know the firmware. */
object MeshConnect {
    private val main = Handler(Looper.getMainLooper()); @Volatile private var probe = 0
    /** In the MeshCore 1.19 sources for Heltec V3 and T114 the Bluetooth build has no USB interface; the USB build is a separate one. */
    const val SILENT_USB = "Nodul nu răspunde pe cablu. Dacă are firmware MeshCore „Companion BLE”, este normal: acela ascultă numai prin Bluetooth. Conectează-l prin Bluetooth sau instalează varianta „Companion USB”."
    var status = ""; private set
    private const val FULL = "Sunt deja conectate două noduri de acest fel. Deconectează unul."
    private fun taken(place: String) = MeshHub.slots.any { it.busy && it.where == place } || MeshtasticHub.slots.any { it.busy && it.where == place }
    private fun core() = MeshHub.slots.firstOrNull { !it.busy }; private fun tastic() = MeshtasticHub.slots.firstOrNull { !it.busy }
    private fun tcp(host: String, port: Int): CompanionWire { val s = Socket(); try { NetDelay.connect(s, "Nod mesh TCP", host, port, 8000); s.soTimeout = 200; s.tcpNoDelay = true; return CompanionTcp(s) } catch (e: Exception) { s.close(); throw e } }
    /** Null when the connection was started, otherwise the reason. */
    fun ble(c: Context, d: BluetoothDevice, k: MeshKind): String? { val app = c.applicationContext
        if (taken(d.address)) return "Nodul este deja conectat"
        if (k == MeshKind.TASTIC) { (tastic() ?: return FULL).connect(d.address, MeshBook.BLE) { MtBleLink(app, d, it) }; return null }
        (core() ?: return FULL).connect(d.address, "Bluetooth", true) { MeshBleLink(app, d, it) }; return null }
    fun network(host: String, port: Int, k: MeshKind): String? { if (taken("$host:$port")) return "Nodul este deja conectat"; if (k == MeshKind.TASTIC) { (tastic() ?: return FULL).connect("$host:$port", MeshBook.TCP) { MtWireLink(false, { tcp(host, port) }, it) }; return null }
        (core() ?: return FULL).connect("$host:$port", "TCP", true) { MeshWireLink(setOf(0x3c, 0x3e), { tcp(host, port) }, it) }; return null }
    fun usb(m: UsbManager, d: UsbDevice, k: MeshKind): String? { fun wire(): CompanionWire { return CompanionUsb(UsbBinaryPort.open(m, d, 115200, user = "nodul mesh")) }
        if (k == MeshKind.TASTIC) { (tastic() ?: return FULL).connect(d.deviceName, MeshBook.USB) { MtWireLink(true, ::wire, it) }; return null }
        (core() ?: return FULL).connect(d.deviceName, "USB", false) { MeshWireLink(setOf(0x3e), ::wire, it) }; return null }
    /** Asks the board on the cable what it is, then connects to it. */
    fun usbAuto(m: UsbManager, d: UsbDevice, changed: () -> Unit) { if (taken(d.deviceName)) { status = "Nodul este deja conectat"; changed(); return }
        val g = ++probe; status = "Aflu ce fel de nod este…"; changed()
        Thread({ var why = ""; val k = try { val w = CompanionUsb(UsbBinaryPort.open(m, d, 115200, user = "nodul mesh")); try { MeshProbe.which(w, 14_000, SystemClock::elapsedRealtime) { g != probe } } finally { runCatching { w.close() } } } catch (e: Exception) { why = e.message ?: e.javaClass.simpleName; null }
            main.post { if (g == probe) { AppLog.note("MESH", "recunoaștere pe USB: ${k?.title ?: "nimic"} $why"); status = if (k != null) usb(m, d, k) ?: "" else if (why.isNotEmpty()) "Portul USB nu a putut fi deschis: $why" else "Placa nu a răspuns pe cablu nici ca MeshCore, nici ca Meshtastic. Un nod MeshCore cu firmware „Companion BLE” ascultă numai prin Bluetooth. Un repetor MeshCore nu se leagă la telefon ca un companion; se administrează prin radio."; changed() } } }, "RadioIoT-meshprobe").start() }
    fun cancel() { probe++; status = "" }
}

/** Carries the packets of a Meshtastic node to its server and back, only when the node asks for it and the owner has allowed it. */
class MtBridge(private val node: MtNode, private val said: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper()); @Volatile private var closed = false; private val q = java.util.concurrent.LinkedBlockingQueue<Triple<String, ByteArray, Boolean>>(100); private var client: MqttClient? = null
    var up = 0; private set
    var down = 0; private set
    fun start() { val c = node.configs[node.me]?.get(101)?.let { PbIn(it) } ?: return; if (!c.flag(1) || !c.flag(9)) return
        val address = c.text(2); val own = address.isNotBlank(); val host = (if (own) address else "mqtt.meshtastic.org").substringBefore(':'); val port = address.substringAfter(':', "").toIntOrNull() ?: if (c.flag(7)) 8883 else 1883
        val user = c.text(3).ifBlank { if (own) "" else "meshdev" }; val pass = c.text(4).ifBlank { if (own) "" else "large4cats" }; val root = c.text(8).ifBlank { "msh" }; val topics = node.channels.values.filter { it.downlink }.map { "$root/2/e/${node.title(it)}/+" } + "$root/2/e/PKI/+"
        lateinit var m: MqttClient; m = MqttClient({ s -> if (!closed) { if (s.startsWith("Conectat")) runCatching { topics.forEach { m.subscribe(it) } }; if (!s.startsWith("Publicat") && !s.startsWith("Abonare")) main.post { if (!closed) said(s) } } }, { _, _ -> }, { t, b, r -> main.post { if (!closed) { down++; node.fromInternet(t, b, r) } } }); client = m
        Thread({ m.run(host, port, c.flag(7), user, pass, true) }, "RadioIoT-meshmqtt").start()
        Thread({ while (!closed) { val (t, b, r) = q.poll(1, java.util.concurrent.TimeUnit.SECONDS) ?: continue; if (runCatching { m.publishBytes(t, b, r) }.isSuccess) up++ } }, "RadioIoT-meshmqtt-out").start() }
    fun send(topic: String, b: ByteArray, kept: Boolean) { q.offer(Triple(topic, b, kept)) }
    fun close() { closed = true; client?.close(); client = null }
}
