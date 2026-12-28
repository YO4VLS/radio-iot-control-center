package ro.radioiot.control

import android.bluetooth.*
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue

/** Serial cable or network, framed, on its own thread. */
class MtWireLink(serial: Boolean, private val open: () -> CompanionWire, private val ev: MeshEvents) : MeshLink {
    private val main = Handler(Looper.getMainLooper()); private val q = LinkedBlockingQueue<ByteArray>(50); @Volatile private var closed = false; @Volatile private var wire: CompanionWire? = null
    private fun post(f: () -> Unit) = main.post { if (!closed) f() }
    private val thread = Thread({
        var why = "Legătura s-a întrerupt"
        try { val w = open(); wire = w; if (!closed) { if (serial) { w.write(ByteArray(32) { 0xc3.toByte() }); Thread.sleep(100) }; post(ev.up); val f = MtFramer()
            while (!closed) { q.poll()?.let { w.write(MtFramer.frame(it)) }; f.feed(w.read()) { b -> post { ev.frame(b) } } }
            while (true) w.write(MtFramer.frame(q.poll() ?: break)) } }
        catch (e: Exception) { if (!closed) { why = e.message ?: why; AppLog.problem("MESHTASTIC", "cablu sau rețea: ${e.javaClass.simpleName}") } } finally { runCatching { wire?.close() }; post { ev.down(why) } }
    }, "RadioIoT-meshtastic").also { it.start() }
    override fun send(b: ByteArray) { if (!q.offer(b)) post { ev.status("Coada este plină") } }
    override fun close() { closed = true }
}

/** Meshtastic service over BLE: write to "toradio", read "fromradio" until it is empty, "fromnum" tells that there is more. */
@Suppress("DEPRECATION", "MissingPermission", "OVERRIDE_DEPRECATION")
class MtBleLink(c: Context, private val device: BluetoothDevice, private val ev: MeshEvents) : MeshLink {
    companion object { val SERVICE: UUID = UUID.fromString("6ba1b218-15a8-461f-9fa8-5dcae273eafd"); private val TO = UUID.fromString("f75c76d2-129e-4dad-a1dd-7866124401e7"); private val FROM = UUID.fromString("2c55e69e-4993-11ed-b878-0242ac120002"); private val NUM = UUID.fromString("ed9da18c-a800-4f66-a670-aa7547e34453"); private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"); private val AUTH = setOf(5, 8, 15, 137) }
    private val main = Handler(Looper.getMainLooper()); private var closed = false; private var busy = true; private var more = false; private var up = false; private var asked = 0; private val q = ArrayDeque<ByteArray>()
    private var to: BluetoothGattCharacteristic? = null; private var from: BluetoothGattCharacteristic? = null; private var num: BluetoothGattCharacteristic? = null; private var gatt: BluetoothGatt? = null
    private fun post(f: () -> Unit) { main.post { if (!closed) f() } }
    private fun fail(s: String) { if (closed) return; shut(); ev.down(s) }
    private val poll = object : Runnable { override fun run() { if (closed) return; more = true; pump(); main.postDelayed(this, 20_000) } }
    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, s: Int, state: Int) = post { if (s != 0 || state == BluetoothProfile.STATE_DISCONNECTED) fail("Legătura Bluetooth s-a întrerupt (cod $s)") else if (state == BluetoothProfile.STATE_CONNECTED) { ev.status("Pregătesc legătura…"); if (!g.requestMtu(512)) g.discoverServices() } }
        override fun onMtuChanged(g: BluetoothGatt, size: Int, s: Int) = post { AppLog.note("MESHTASTIC", "Bluetooth: MTU $size, cod $s"); if (to == null) g.discoverServices() }
        override fun onServicesDiscovered(g: BluetoothGatt, s: Int) = post { val v = g.getService(SERVICE); to = v?.getCharacteristic(TO); from = v?.getCharacteristic(FROM); num = v?.getCharacteristic(NUM); if (s != 0 || to == null || from == null || num == null) fail("Dispozitivul nu are serviciul Meshtastic") else listen() }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, s: Int) = post { if (s in AUTH) pair { listen() } else if (s != 0) fail("Nu pot porni notificările (cod $s)") else if (!up) { up = true; busy = false; ev.up(); main.postDelayed(poll, 20_000) } }
        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, s: Int) = post { busy = false; if (s != 0) fail("Scriere Bluetooth eșuată ($s)") else { more = true; pump() } }
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, s: Int) { val b = ch.value?.copyOf() ?: ByteArray(0); post { busy = false; if (s in AUTH) pair { more = true; pump() } else if (s != 0) fail("Citire Bluetooth eșuată ($s)") else { if (b.isEmpty()) more = false else ev.frame(b); pump() } } }
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) { if (ch.uuid == NUM) post { more = true; pump() } }
    }
    init { gatt = device.connectGatt(c, false, cb, BluetoothDevice.TRANSPORT_LE) }
    private fun listen() { val g = gatt ?: return; val d = num?.getDescriptor(CCCD); if (d == null || !g.setCharacteristicNotification(num, true)) { fail("Nu pot porni notificările"); return }; d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; if (!g.writeDescriptor(d)) fail("Nu pot porni notificările") }
    /** The node wants a PIN: Android shows its window, and the refused step is repeated after the pairing. */
    private fun pair(again: () -> Unit) { if (asked++ == 0) { ev.status("Scrie PIN-ul arătat de nod (fără ecran, de obicei 123456)…"); if (device.bondState == BluetoothDevice.BOND_NONE) device.createBond() }
        val stop = android.os.SystemClock.elapsedRealtime() + 60_000; busy = true
        fun wait() { main.postDelayed({ if (!closed) { if (device.bondState == BluetoothDevice.BOND_BONDED && asked < 6) { busy = false; again() } else if (android.os.SystemClock.elapsedRealtime() > stop || asked >= 6) fail("Asociere nereușită. Verifică PIN-ul nodului sau șterge-l din Bluetooth și încearcă din nou.") else wait() } }, 1500) }; wait() }
    private fun pump() { val g = gatt ?: return; if (busy || !up || closed) return
        if (q.isNotEmpty()) { val c = to ?: return; busy = true; c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; c.value = q.removeFirst(); if (!g.writeCharacteristic(c)) fail("Scriere Bluetooth refuzată") }
        else if (more) { busy = true; if (!g.readCharacteristic(from)) fail("Citire Bluetooth refuzată") } }
    override fun send(b: ByteArray) { if (q.size < 30) { q.addLast(b); pump() } }
    private fun shut() { closed = true; q.clear(); main.removeCallbacks(poll); gatt?.let { runCatching { it.disconnect(); it.close() } }; gatt = null }
    /** The last words of the application get a moment to leave. */
    override fun close() { if (closed) return; if (!up || q.isEmpty() && !busy) { shut(); return }; main.postDelayed({ shut() }, 300) }
}

/** The connection with a Meshtastic node. It belongs to the process, so it outlives the page; with the owner's consent also with the screen off. */
object MeshtasticHub {
    private val main = Handler(Looper.getMainLooper()); private var app: Context? = null; private var link: MeshLink? = null; private var turn = 0
    var loaded = false; private set
    var searching = false; private set
    private var make: ((MeshEvents) -> MeshLink)? = null; private var retries = false; private var attempt = 0; private var restartUntil = 0L
    var screen: (() -> Unit)? = null; var visible = false; var consent = false; var where = ""; private set
    /** Conversation to be opened when the page appears. */
    var goto: String? = null; var gotoPeer: Int? = null
    var notice: ((String) -> Unit)? = null
    var status = "Neconectat"; private set(v) { if (v != field) { field = v; LogTrail.step("MESHTASTIC", v) } }
    var node = fresh(); private set
    val busy get() = link != null || searching; val wired get() = link is MtWireLink
    private val prefs get() = app?.getSharedPreferences("meshtastic", Context.MODE_PRIVATE)
    private var bridge: MtBridge? = null; var bridgeNote = ""; private set
    /** The owner lets the node use the internet of the phone. */
    var bridging: Boolean get() = prefs?.getBoolean("bridge", false) == true
        set(v) { prefs?.edit()?.putBoolean("bridge", v)?.apply(); bridge?.close(); bridge = null; bridgeNote = ""; if (v && node.ready) openBridge() }
    private fun openBridge() { bridge?.close(); bridge = MtBridge(node) { bridgeNote = it; AppLog.note("MESHTASTIC", "internet: $it"); screen?.invoke() }.also { it.start() } }
    fun open(c: Context) { if (app == null) app = c.applicationContext; MeshHub.open(c) }
    private fun file(): File? = app?.takeIf { node.me != 0 }?.let { File(it.filesDir, "meshtastic-${MtFacts.id(node.me).drop(1)}.json") }
    private val saver = Runnable { store() }
    fun store() { main.removeCallbacks(saver); if (!loaded) return; val f = file() ?: return; runCatching { if (node.chats.isEmpty()) f.delete() else { val t = File(f.path + ".new"); t.writeText(node.save()); check(t.renameTo(f)) } }.onFailure { AppLog.problem("MESHTASTIC", "istoricul nu s-a salvat: ${it.message}") } }
    fun forget(chat: String) { node.chats.remove(chat); node.unread.remove(chat); store(); screen?.invoke() }
    fun forget(chat: String, m: MtMsg) { node.chats[chat]?.remove(m); store(); screen?.invoke() }
    private val ticker = object : Runnable { override fun run() { if (link == null) return; node.tick(); if (!node.ready && node.stalled) { down("Nodul nu a răspuns"); return }; main.postDelayed(this, 5000) } }
    private fun fresh(): MtNode { val g = ++turn; fun mine(): Boolean { return g == turn }
        val n = MtNode(System::currentTimeMillis, { if (mine()) link?.send(it) }) { if (mine()) changed() }
        n.trace = { AppLog.note("MESHTASTIC", it) }; n.notice = { if (mine()) notice?.invoke(it) }; n.restarts = { restartUntil = System.currentTimeMillis() + 120_000 }; n.bridge = { t, b, k -> if (mine()) bridge?.send(t, b, k) }
        n.arrived = { chat, m -> app?.let { c -> if (mine() && !visible) AlertCenter.post(c, AlertKind.MESH, "meshtastic", chat.hashCode() and 0xffff, "Meshtastic • ${node.title(chat)}", (if (chat.startsWith("c:")) node.peer(m.who).title + ": " else "") + m.text, android.content.Intent(c, MainActivity::class.java).putExtra("open_module", "Meshtastic").addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)) } }
        return n }
    private fun changed() { if (node.ready) { if (!loaded) { loaded = true; searching = false; attempt = 0; file()?.takeIf { f -> f.exists() }?.let { f -> runCatching { node.restore(f.readText()) } }; if (bridging) openBridge(); MeshHub.refreshService() }; status = "Conectat"; main.removeCallbacks(saver); main.postDelayed(saver, 3000) } else if (node.loading > 0) status = "Citesc rețeaua: ${node.loading} noduri…"; screen?.invoke(); MeshHub.service?.update() }
    /** [again] is true for links that can be opened later without the owner: Bluetooth and network, not USB. */
    fun connect(place: String, again: Boolean, how: (MeshEvents) -> MeshLink) { drop(); where = place; make = how; retries = again; start() }
    private fun start() { node = fresh(); val g = turn; fun mine(): Boolean { return g == turn }; status = if (searching) "Caut din nou nodul…" else "Mă conectez…"; MeshHub.awake()
        try { link = make!!(MeshEvents({ if (mine()) { status = "Citesc nodul…"; node.begin(); main.removeCallbacks(ticker); main.postDelayed(ticker, 5000); screen?.invoke() } }, { if (mine()) { MeshHub.awake(); node.frame(it) } }, { if (mine()) { status = it; screen?.invoke() } }, { if (mine()) down(it) })) } catch (e: Exception) { down(e.message ?: "Legătura nu poate fi deschisă"); return }
        main.postDelayed({ if (mine() && link != null && !node.ready && node.loading == 0) down("Nodul nu a răspuns. Verifică dacă este Meshtastic și nu este legat la alt telefon.") }, 90_000); screen?.invoke() }
    private fun release() { store(); if (link != null && node.ready) runCatching { node.goodbye() }; bridge?.close(); bridge = null; bridgeNote = ""; link?.close(); link = null; loaded = false; main.removeCallbacks(ticker); node = fresh() }
    /** The link was lost. After a restart asked by the owner, or when it must stay connected, the node is looked for again. */
    private fun down(why: String) { val worked = loaded || searching; val expected = System.currentTimeMillis() < restartUntil; release(); val wait = if (worked && retries && (expected || MeshHub.background)) MeshRetry.after(attempt) else null
        if (wait == null) { drop(why); return }; searching = true; attempt++; status = (if (expected) "Nodul repornește." else why) + " Caut din nou peste ${wait / 1000} s."; val g = turn; main.postDelayed({ if (g == turn && searching) start() }, wait); MeshHub.refreshService(); screen?.invoke() }
    fun drop(why: String = "Neconectat") { release(); make = null; searching = false; attempt = 0; restartUntil = 0; consent = false; where = ""; status = why; MeshHub.refreshService(); screen?.invoke() }
}
