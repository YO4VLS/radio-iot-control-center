package ro.radioiot.control

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Connections that belong to the application, not to a page: the page shows them and may be closed, turned or made again meanwhile.
 * Their state changes on the main thread only. They end with the application window; nothing keeps them awake in the background.
 */
object Sessions {
    /** Runs on the main thread; replaced in tests. */
    internal var post: (() -> Unit) -> Unit = { f -> main.post(f) }
    internal var note: (String, String) -> Unit = { area, s -> AppLog.note(area, s) }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    internal val pool = Executors.newCachedThreadPool { Thread(it, "RadioIoT-session").apply { isDaemon = true } }
    fun closeAll() { TcpSession.close(); MqttSession.close(); DxSession.close(); SerialSession.close(); RigWatch.closeAll(); if (SoundSession.active) SoundSession.stop() }
}

/** Text kept for the page, without its oldest part once it is long. */
class SessionLog(private val most: Int) {
    private val b = StringBuilder()
    fun add(s: String) { b.append(s); if (b.length > most) b.delete(0, b.length - most) }
    fun clear() = b.setLength(0)
    override fun toString() = b.toString()
}

/** Plain text over TCP. */
object TcpSession {
    val log = SessionLog(24000); var status = "Neconectat"; private set
    /** Called after every change while the page is open. */
    var changed: (() -> Unit)? = null
    private var socket: Socket? = null
    val live get() = socket != null; val connected get() = socket?.let { it.isConnected && !it.isClosed } == true
    private fun say(s: String) { log.add(s); changed?.invoke() }
    fun clear() { log.clear(); changed?.invoke() }
    fun connect(host: String, port: Int) {
        require(host.isNotBlank() && port in 1..65535) { "Adresă sau port invalid" }; close(); val s = Socket(); socket = s; status = "Conectare…"; changed?.invoke()
        LinkBook.put(this, Link("tcp", "Consolă TCP • $host:$port", "Consolă TCP", { status }, { live }, { disconnect() }, { connect(host, port) }))
        fun later(f: () -> Unit) = Sessions.post { if (socket === s) f() }
        Sessions.pool.execute {
            try { s.connect(InetSocketAddress(host, port), 5000); later { status = "Conectat la $host:$port"; say("[Conectat]\n") }
                val reader = s.getInputStream().reader(Charsets.UTF_8); val buf = CharArray(1024)
                while (true) { val n = reader.read(buf); if (n < 0) break; val got = String(buf, 0, n); later { say(got) } }
            } catch (e: Exception) { later { say("\n[Eroare: ${e.message}]\n") } }
            finally { runCatching { s.close() }; later { socket = null; status = "Neconectat"; changed?.invoke() } } } }
    fun send(text: String, end: String) { val s = socket; if (s == null || !connected) { say("\n[Nu există conexiune]\n"); return }; say("> $text\n")
        Sessions.pool.execute { try { synchronized(s) { s.getOutputStream().write((text + end).toByteArray(Charsets.UTF_8)); s.getOutputStream().flush() } } catch (e: Exception) { Sessions.post { say("[Eroare trimitere: ${e.message}]\n") } } } }
    fun disconnect() { if (!live) return; close(); say("\n[Deconectat]\n") }
    internal fun close() { val old = socket; socket = null; status = "Neconectat"; runCatching { old?.close() } }
}

/** One broker. What it brings reaches the weather and mesh pages also while its own page is closed. */
object MqttSession {
    class Broker(val host: String, val port: Int, val tls: Boolean, val user: String, val pass: String, val again: Boolean)
    val log = SessionLog(30000); var state = "Neconectat"; private set; var changed: (() -> Unit)? = null
    internal var received: (String, String) -> Unit = { t, m -> WeatherData.mqtt(t, m) }
    /** Last message of a MeshCore gateway. */
    var meshcoreAt = 0L; private set
    /** The password stays in memory only, for a reconnection asked from the list. */
    var broker: Broker? = null; private set
    private var client: MqttClient? = null
    val live get() = client?.ended == false
    private fun say(s: String) { state = s; changed?.invoke() }
    fun clear() { log.clear(); changed?.invoke() }
    fun connect(b: Broker) { require(b.host.isNotBlank() && b.port in 1..65535) { "Host/port invalid" }; close(); broker = b
        lateinit var m: MqttClient; fun later(f: () -> Unit) = Sessions.post { if (client === m) f() }
        m = MqttClient({ s -> Sessions.note("MQTT", s); later { say(s) } }, { topic, msg -> later { received(topic, msg); if (topic.startsWith("meshcore/", true)) meshcoreAt = System.currentTimeMillis(); log.add("\n$topic\n$msg\n"); changed?.invoke() } })
        client = m; say("Conectare…"); LinkBook.put(this, Link("mqtt", "MQTT • ${b.host}:${b.port}", "MQTT", { state }, { live }, { disconnect() }, { connect(b) }))
        Sessions.pool.execute { m.run(b.host, b.port, b.tls, b.user, b.pass, b.again) } }
    private fun ask(f: (MqttClient) -> Unit) { val m = client; Sessions.pool.execute { runCatching { f(m ?: error("Neconectat")) }.onFailure { e -> Sessions.post { if (client === m) say(e.message ?: "Eroare") } } } }
    fun subscribe(topic: String, qos: Int) = ask { it.subscribe(topic, qos) }
    fun publish(topic: String, text: String, qos: Int) = ask { it.publish(topic, text, qos) }
    fun disconnect() { close(); say("Deconectat") }
    internal fun close() { val m = client; client = null; m?.close() }
}

/** The announcements of one DX Cluster node; watched callsigns are announced also from other pages. */
object DxSession {
    private const val PREFS = "prop-live"
    var spots = emptyList<DxSpot>(); private set; var online = false; private set; var state = ""; private set; private var link: DxLink? = null
    val live get() = link != null
    /** True asks for the whole page, false only for the list. */
    var changed: ((Boolean) -> Unit)? = null
    fun connect(c: Context, n: DxCluster.Node, call: String, robots: Boolean) { val app = c.applicationContext; val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE); close()
        // The node remembers the choice for the callsign, so it is taken back only where it was made.
        val was = prefs.getString("robotsAt", "") == n.toString(); prefs.edit().putString("node", n.toString()).putBoolean("robots", robots).putString("robotsAt", if (robots) n.toString() else if (was) "" else prefs.getString("robotsAt", "")).apply()
        spots = emptyList(); state = "Mă conectez la $n…"; lateinit var me: DxLink; fun later(f: () -> Unit) = Sessions.post { if (link === me) f() }
        me = DxLink({ s -> later { spots = DxCluster.add(spots, s); PropWatch.spot(app, s); changed?.invoke(false) } }) { s, ok -> later { state = s; online = ok; if (!ok) link = null; changed?.invoke(true) } }
        LinkBook.put(this, Link("dx", "DX Cluster • $n", "Propagare live", { state }, { live }, { disconnect() }, { connect(app, n, call, robots) }))
        link = me; changed?.invoke(true); me.open(n, call, if (robots) true else if (was) false else null) }
    fun disconnect() { close(); state = "Deconectat."; changed?.invoke(true) }
    internal fun close() { val l = link; link = null; online = false; l?.close() }
}

/** Text console of a board on the cable. Opening the port may move DTR and RTS, so it is opened only from its page. */
object SerialSession {
    val log = SessionLog(30000); var state = "Neconectat"; private set; var baud = 115200; private set; var changed: (() -> Unit)? = null
    private class Port(@Volatile var wire: UsbBinaryPort? = null, @Volatile var over: Boolean = false)
    private var port: Port? = null; val live get() = port != null
    private fun say(s: String) { state = s; changed?.invoke() }
    fun connect(m: UsbManager, d: UsbDevice, rate: Int) { close(); val p = Port(); port = p; baud = rate; say("Conectare…"); fun later(f: () -> Unit) = Sessions.post { if (port === p) f() }
        LinkBook.put(this, Link("serial", "Terminal serial USB", "USB Serial", { state }, { live }, { disconnect() }, null))
        Sessions.pool.execute { var why = "Dispozitivul a fost deconectat"
            try { UsbBinaryPort.open(m, d, rate, user = "terminalul serial").use { w -> p.wire = w; later { say("Conectat $rate baud") }
                while (!p.over) { val b = w.read(250); if (b.isNotEmpty()) { val t = String(b, Charsets.UTF_8); later { log.add(t); changed?.invoke() } } else if (!m.deviceList.containsKey(d.deviceName)) break } } }
            catch (e: Exception) { why = "USB: ${e.message}" }
            finally { p.wire = null; later { port = null; say(why) } } } }
    fun send(text: String) { val w = port?.wire; if (w == null) { say("Neconectat"); return }; val b = (text + "\n").toByteArray()
        Sessions.pool.execute { val r = runCatching { w.write(b) }; Sessions.post { say(if (r.isSuccess) "Trimis ${b.size} octeți" else "Eroare USB: ${r.exceptionOrNull()?.message}") } } }
    fun disconnect() { close(); say("Deconectat") }
    internal fun close() { val p = port ?: return; port = null; p.over = true; runCatching { p.wire?.close() } }
}
