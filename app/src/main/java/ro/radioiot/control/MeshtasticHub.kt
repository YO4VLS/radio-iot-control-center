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
    private val held = DeviceUse.take(device, "Meshtastic")
    init { try { gatt = device.connectGatt(c, false, cb, BluetoothDevice.TRANSPORT_LE) } catch (e: Exception) { held.close(); throw e } }
    private fun listen() { val g = gatt ?: return; val d = num?.getDescriptor(CCCD); if (d == null || !g.setCharacteristicNotification(num, true)) { fail("Nu pot porni notificările"); return }; d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; if (!g.writeDescriptor(d)) fail("Nu pot porni notificările") }
    /** The node wants a PIN: Android shows its window, and the refused step is repeated after the pairing. */
    private fun pair(again: () -> Unit) { if (asked++ == 0) { ev.status("Scrie PIN-ul arătat de nod (fără ecran, de obicei 123456)…"); if (device.bondState == BluetoothDevice.BOND_NONE) device.createBond() }
        val stop = android.os.SystemClock.elapsedRealtime() + 60_000; busy = true
        fun wait() { main.postDelayed({ if (!closed) { if (device.bondState == BluetoothDevice.BOND_BONDED && asked < 6) { busy = false; again() } else if (android.os.SystemClock.elapsedRealtime() > stop || asked >= 6) fail("Asociere nereușită. Verifică PIN-ul nodului sau șterge-l din Bluetooth și încearcă din nou.") else wait() } }, 1500) }; wait() }
    private fun pump() { val g = gatt ?: return; if (busy || !up || closed) return
        if (q.isNotEmpty()) { val c = to ?: return; busy = true; c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; c.value = q.removeFirst(); if (!g.writeCharacteristic(c)) fail("Scriere Bluetooth refuzată") }
        else if (more) { busy = true; if (!g.readCharacteristic(from)) fail("Citire Bluetooth refuzată") } }
    override fun send(b: ByteArray) { if (q.size < 30) { q.addLast(b); pump() } }
    private fun shut() { closed = true; q.clear(); main.removeCallbacks(poll); gatt?.let { runCatching { it.disconnect(); it.close() } }; gatt = null; held.close() }
    /** The last words of the application get a moment to leave. */
    override fun close() { if (closed) return; if (!up || q.isEmpty() && !busy) { shut(); return }; main.postDelayed({ shut() }, 300) }
}

/** What the Meshtastic connections share. */
object MeshtasticHub {
    internal var app: Context? = null; private set
    val slots = listOf(MtSlot(0), MtSlot(1))
    /** Called at every change of a connection. */
    var screen: ((MtSlot) -> Unit)? = null; var notice: ((MtSlot, String) -> Unit)? = null
    val visible get() = viewers.isNotEmpty()
    /** Pages and side panels that show the nodes; closing one does not hide the others. */
    private val viewers = HashSet<Any>()
    fun see(who: Any, on: Boolean) { if (on) viewers += who else viewers -= who }
    /** What to open when the page appears: connection, conversation, node. */
    var goto: Triple<Int, String?, Int?>? = null
    fun open(c: Context) { if (app == null) app = c.applicationContext; MeshHub.open(c) }
    fun storeAll() = slots.forEach { it.store() }
    fun closeAll() = slots.forEach { if (it.busy) it.drop() }
    internal fun changed(s: MtSlot) { screen?.invoke(s); MeshHub.watcher?.invoke() }
}

/** One of the two connections with a Meshtastic node. It belongs to the process, so it outlives the page; with the owner's consent also with the screen off. */
class MtSlot(val index: Int) {
    private val main = Handler(Looper.getMainLooper()); private val app get() = MeshtasticHub.app; private var link: MeshLink? = null; private var turn = 0
    var loaded = false; private set
    var searching = false; private set
    private var make: ((MeshEvents) -> MeshLink)? = null; private var retries = false; private var attempt = 0; private var restartUntil = 0L
    var consent = false; var where = ""; private set
    private var by = ""
    /** Automatic position while the page is open: minutes, channel, precision, last place sent. */
    var every = 0; var spot: MtChannel? = null; var spotBits = 16; var lastShared: android.location.Location? = null
    var status = "Neconectat"; private set(v) { if (v != field) { field = v; LogTrail.step("MESHTASTIC", "nodul ${index + 1}: $v") } }
    var node = fresh(); private set
    val busy get() = link != null || searching; val wired get() = link is MtWireLink
    private val prefs get() = app?.getSharedPreferences("meshtastic", Context.MODE_PRIVATE)
    private var bridge: MtBridge? = null; var bridgeNote = ""; private set
    /** The owner lets the node use the internet of the phone. */
    var bridging: Boolean get() = node.me != 0 && prefs?.getBoolean("bridge${node.me}", false) == true
        set(v) { prefs?.edit()?.putBoolean("bridge${node.me}", v)?.apply(); bridge?.close(); bridge = null; bridgeNote = ""; if (v && node.ready) openBridge() }
    private fun openBridge() { bridge?.close(); bridge = MtBridge(node) { bridgeNote = it; AppLog.note("MESHTASTIC", "internet: $it"); MeshtasticHub.changed(this) }.also { it.start() } }
    private fun file(): File? = app?.takeIf { node.me != 0 }?.let { File(it.filesDir, "meshtastic-${MtFacts.id(node.me).drop(1)}.json") }
    private val saver = Runnable { store() }
    fun store() { main.removeCallbacks(saver); if (!loaded) return; val f = file() ?: return; runCatching { if (node.chats.isEmpty()) f.delete() else { val t = File(f.path + ".new"); t.writeText(node.save()); check(t.renameTo(f)) } }.onFailure { AppLog.problem("MESHTASTIC", "istoricul nu s-a salvat: ${it.message}") } }
    fun forget(chat: String) { node.chats.remove(chat); node.unread.remove(chat); store(); MeshtasticHub.changed(this) }
    fun forget(chat: String, m: MtMsg) { node.chats[chat]?.remove(m); store(); MeshtasticHub.changed(this) }
    private val ticker = object : Runnable { override fun run() { if (link == null) return; node.tick(); if (!node.ready && node.stalled) { down("Nodul nu a răspuns"); return }; main.postDelayed(this, 5000) } }
    private fun fresh(): MtNode { val g = ++turn; fun mine(): Boolean { return g == turn }
        val n = MtNode(System::currentTimeMillis, { if (mine()) link?.send(it) }) { if (mine()) changed() }
        n.trace = { AppLog.note("MESHTASTIC", it) }; n.notice = { if (mine()) MeshtasticHub.notice?.invoke(this, it) }; n.restarts = { restartUntil = System.currentTimeMillis() + 120_000 }; n.bridge = { t, b, k -> if (mine()) bridge?.send(t, b, k) }
        n.arrived = { chat, m -> app?.let { c -> if (mine() && !MeshtasticHub.visible) AlertCenter.post(c, AlertKind.MESH, "meshtastic", "$index$chat".hashCode() and 0xffff, "Meshtastic ${MeshBand.of(node)} • ${node.title(chat)}", (if (chat.startsWith("c:")) node.peer(m.who).title + ": " else "") + m.text) } }
        return n }
    private fun changed() { if (node.ready) { if (!loaded) { if (MeshtasticHub.slots.any { it !== this && it.loaded && it.node.me == node.me }) { drop("Nodul este deja conectat în cealaltă poziție"); return }; loaded = true; searching = false; learn(); attempt = 0; file()?.takeIf { f -> f.exists() }?.let { f -> runCatching { node.restore(f.readText()) } }; if (bridging) openBridge(); MeshHub.refreshService() }; status = "Conectat"; main.removeCallbacks(saver); main.postDelayed(saver, 3000) } else if (node.loading > 0) status = "Citesc rețeaua: ${node.loading} noduri…"; MeshtasticHub.changed(this); MeshHub.service?.update() }
    private fun learn() { val c = app ?: return; MeshBook.learn(c, MeshKnown(MeshKind.TASTIC, MtFacts.id(node.me), by, where, node.peers[node.me]?.title.orEmpty(), MeshBand.of(node), System.currentTimeMillis())) }
    /** A link by Bluetooth or network can be opened later without the owner; a cable cannot. */
    fun connect(place: String, by: String, how: (MeshEvents) -> MeshLink) { drop(); where = place; this.by = by; make = how; retries = by != MeshBook.USB; start() }
    /** Opens the present connection again, later; never over another node. */
    fun same(): (() -> Unit)? { val m = make ?: return null; val p = where; val k = by; return { check(!busy) { "Poziția este folosită de alt nod" }; connect(p, k, m) } }
    /** The owner disconnects: the node is not looked for again by itself. */
    fun leave() { if (node.me != 0) MeshBook.hold(MeshKind.TASTIC, MtFacts.id(node.me)); drop() }
    private fun start() { node = fresh(); val g = turn; fun mine(): Boolean { return g == turn }; status = if (searching) "Caut din nou nodul…" else "Mă conectez…"; MeshHub.awake()
        try { link = make!!(MeshEvents({ if (mine()) { status = "Citesc nodul…"; node.begin(); main.removeCallbacks(ticker); main.postDelayed(ticker, 5000); MeshtasticHub.changed(this) } }, { if (mine()) { MeshHub.awake(); node.frame(it) } }, { if (mine()) { status = it; MeshtasticHub.changed(this) } }, { if (mine()) down(it) })) } catch (e: Exception) { down(e.message ?: "Legătura nu poate fi deschisă"); return }
        main.postDelayed({ if (mine() && link != null && !node.ready && node.loading == 0) down("Nodul nu a răspuns. Verifică dacă este Meshtastic și nu este legat la alt telefon.") }, 90_000); MeshtasticHub.changed(this) }
    private fun release() { store(); if (link != null && node.ready) runCatching { node.goodbye() }; bridge?.close(); bridge = null; bridgeNote = ""; link?.close(); link = null; loaded = false; main.removeCallbacks(ticker); node = fresh() }
    /** The link was lost. After a restart asked by the owner, or when it must stay connected, the node is looked for again. */
    private fun down(why: String) { val worked = loaded || searching; val expected = System.currentTimeMillis() < restartUntil; release(); val wait = if (worked && retries && (expected || MeshHub.background || MeshtasticHub.visible)) MeshRetry.after(attempt) else null
        if (wait == null) { drop(why); return }; searching = true; attempt++; status = (if (expected) "Nodul repornește." else why) + " Caut din nou peste ${wait / 1000} s."; val g = turn; main.postDelayed({ if (g == turn && searching) start() }, wait); MeshHub.refreshService(); MeshtasticHub.changed(this) }
    fun drop(why: String = "Neconectat") { release(); make = null; searching = false; attempt = 0; restartUntil = 0; consent = false; every = 0; spot = null; lastShared = null; where = ""; status = why; MeshHub.refreshService(); MeshtasticHub.changed(this) }
}
