package ro.radioiot.control

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.*
import android.view.Gravity
import android.widget.*

/** One line of the common inbox. */
class MeshTalk(val kind: MeshKind, val slot: Int, val chat: String, val title: String, val via: String, val text: String, val at: Long, val unread: Int, val shared: Boolean)
/** One node known by any of the connected nodes. */
class MeshSeen(val kind: MeshKind, val slot: Int, val key: String, val name: String, val about: String, val at: Long, val place: AprsPosition?, val relay: Boolean)

/** Puts the MeshCore nodes and the Meshtastic node side by side. Reads only. */
object MeshAll {
    fun talks(core: List<Pair<Int, MeshNode>>, tastic: MtNode?): List<MeshTalk> {
        val a = core.flatMap { (i, n) -> n.chats.filter { it.value.isNotEmpty() }.map { (id, l) -> val m = l.last(); MeshTalk(MeshKind.CORE, i, id, n.title(id), n.self?.name.orEmpty(), (if (m.mine) "Tu: " else if (m.who.isBlank()) "" else m.who + ": ") + m.text, m.at, n.unread[id] ?: 0, id.startsWith("h:")) } }
        val b = tastic?.chats?.filter { it.value.isNotEmpty() }?.map { (id, l) -> val m = l.last(); MeshTalk(MeshKind.TASTIC, 0, id, tastic.title(id), tastic.peers[tastic.me]?.title.orEmpty(), (if (m.mine) "Tu: " else if (id.startsWith("c:")) tastic.peer(m.who).title + ": " else "") + m.text, m.at, tastic.unread[id] ?: 0, id.startsWith("c:")) }.orEmpty()
        return (a + b).sortedByDescending { it.at }
    }
    /** The same contact known by two connected nodes appears once, from the node that heard it last. */
    fun seen(core: List<Pair<Int, MeshNode>>, tastic: MtNode?, now: Long): List<MeshSeen> {
        val a = core.flatMap { (i, n) -> n.contacts.values.map { c -> val ok = !(c.latitude == 0.0 && c.longitude == 0.0) && c.latitude in -90.0..90.0 && c.longitude in -180.0..180.0
            MeshSeen(MeshKind.CORE, i, c.key, c.name.ifBlank { c.key.take(8) }, when (c.type) { 1 -> "Persoană"; 2 -> "Repetor"; 3 -> "Cameră"; 4 -> "Senzor"; else -> "Nod" }, (c.last * 1000).takeIf { it <= now + 600_000 } ?: 0, if (ok) AprsPosition(c.latitude, c.longitude, '/', '[') else null, c.type == 2) } }.sortedByDescending { it.at }.distinctBy { it.key }
        val b = tastic?.peers?.values?.filter { it.num != tastic.me }?.map { p -> MeshSeen(MeshKind.TASTIC, 0, "${p.num}", p.title, if (p.mqtt) "Nod prin internet" else "Nod", p.heard, if (p.placed) AprsPosition(p.lat, p.lon, '/', '[') else null, p.role in setOf(2, 3, 4, 11, 12)) }.orEmpty()
        return (a + b).sortedByDescending { it.at }
    }
}

/** The common page: finds a node of either network, then shows all messages and all nodes together. */
@SuppressLint("MissingPermission")
class MeshPage(private val a: Activity, private val root: LinearLayout, private val go: (String) -> Unit) {
    companion object { const val PERMISSION = 7994; private const val USB = 7995 }
    private val ui = PanelUi(a); private val views = ScanViews(a, ui); private val form = PanelForm(a, ui); private val main = Handler(Looper.getMainLooper()); private var active = true; private var dirty = false; private var refresh: () -> Unit = {}
    private val prefs = a.getSharedPreferences("mesh_all", 0); private val mapPrefs = a.getSharedPreferences("aprs_settings", 0); private val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private var tab = 0; private var way = prefs.getInt("way", 0).coerceIn(0, 2); private var connecting = false; private var query = ""; private var shape = ""; private var map: AprsMapView? = null
    private class Hit(val device: BluetoothDevice, val name: String, val kind: MeshKind, val rssi: Int); private val found = linkedMapOf<String, Hit>(); private var scan: ScanCallback? = null; private var scanner: BluetoothLeScanner? = null; private var scanNote = ""
    private var pending: (() -> Unit)? = null; private var usbPending: (() -> Unit)? = null; private val usbAction = a.packageName + ".MESH_USB"
    private val usbReceiver = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (i?.action == usbAction) { val f = usbPending; usbPending = null; if (active) f?.invoke() } } }
    private val core get() = MeshHub.slots.filter { it.loaded }.map { it.index to it.node }; private val tastic get() = MeshtasticHub.node.takeIf { MeshtasticHub.loaded }
    private val any get() = MeshHub.slots.any { it.busy } || MeshtasticHub.busy
    /** Changes when a node comes or goes; then the page is drawn again. */
    private fun form() = MeshHub.slots.joinToString { "${it.busy}${it.loaded}" } + MeshtasticHub.busy + MeshtasticHub.loaded

    fun render() { if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(usbReceiver, IntentFilter(usbAction), Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(usbReceiver, IntentFilter(usbAction))
        ui.put(root, content, 0); MeshtasticHub.open(a); see(true); MeshHub.watcher = ::changed; MeshtasticHub.screen = ::changed; show() }
    private fun see(on: Boolean) { MeshHub.visible = on; MeshtasticHub.visible = on }
    private fun changed() { if (active && !dirty) { dirty = true; main.postDelayed({ dirty = false; if (active) { if (form() != shape) show() else refresh() } }, 300) } }
    fun pause() { stopScan(); see(false); MeshHub.storeAll(); MeshtasticHub.store() }
    fun resume() { if (active) { see(true); MeshHub.refreshService(); show() } }
    fun close() { if (!active) return; active = false; stopScan(); MeshConnect.cancel(); see(false); MeshHub.watcher = null; MeshtasticHub.screen = null; map?.close(); map = null; usbPending = null; runCatching { a.unregisterReceiver(usbReceiver) }; main.removeCallbacksAndMessages(null) }
    fun back(): Boolean { if (!connecting || !any) return false; connecting = false; show(); return true }
    private fun granted(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private val need get() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    fun permissionResult(code: Int) { if (!active || code != PERMISSION) return; val f = pending; pending = null; if (need.all(::granted)) f?.invoke() else form.toast("Permisiunea nu a fost acordată") }

    private fun show() { map?.close(); map = null; content.removeAllViews(); refresh = {}; shape = form(); ui.put(content, ui.text("Mesh", 26f, true), 4); ui.put(content, ui.text("MeshCore și Meshtastic la un loc. Conectarea doar citește nodul.", 14f), 10)
        if (!any || connecting) connect() else together() }
    private fun row(p: LinearLayout, icon: String, title: String, kind: String, facts: String, right: String, bold: Boolean, key: String? = null, tap: () -> Unit) { val card = CardLayout(a).apply { background = ui.shape(ui.surface, 14, ui.stroke) }; ui.put(p, card, 6); views.row(card, icon, title, kind, facts, ui.text(right, 12f, bold).apply { gravity = Gravity.END; if (bold) setTextColor(ui.accent) }, false, tap).tag = key }
    private fun start(why: String?) { if (why != null) form.toast(why) else { stopScan(); connecting = false }; show() }

    private fun connect() { val c = ui.card(content, "Cum este legat nodul?")
        ui.rows(c, listOf("Bluetooth", "Cablu USB", "Rețea (TCP)").mapIndexed { i, n -> ui.chip(n, i == way) { stopScan(); way = i; prefs.edit().putInt("way", i).apply(); show() }.apply { tag = "mx:link:$i" } }, 3, 8); val note = ui.text("", 14f).apply { tag = "mx:note" }; val list = ui.col()
        when (way) {
            0 -> { ui.put(c, ui.button("Caută noduri", ButtonKind.PRIMARY) { if (need.all(::granted)) startScan() else { pending = ::startScan; a.requestPermissions(need, PERMISSION) } }.apply { tag = "mx:scan" }, 6); ui.put(c, note, 6); ui.put(c, list, 0); ui.put(c, ui.text("Aplicația recunoaște singură felul nodului. Închide aplicațiile MeshCore și Meshtastic: un nod acceptă un singur telefon. La prima legătură, Android cere PIN-ul nodului.", 13f), 0)
                refresh = { note.text = scanNote; list.removeAllViews(); found.values.sortedByDescending { it.rssi }.forEach { h -> row(list, "mesh", h.name, h.kind.title, "${h.rssi} dBm", "Conectează", true) { start(MeshConnect.ble(a, h.device, h.kind)) } } } }
            1 -> { val m = a.getSystemService(UsbManager::class.java); val l = m.deviceList.values.filter { UsbBinaryPort.supported(it) }; if (l.isEmpty()) ui.put(c, ui.text("Telefonul nu vede niciun nod pe USB. Leagă-l cu un adaptor OTG, apoi apasă „Caută din nou”.", 14f), 6)
                l.forEach { d -> row(c, "plug", d.productName ?: "Dispozitiv USB", "%04X:%04X".format(d.vendorId, d.productId), "", "Conectează", true) { usb(m, d) } }; ui.put(c, note, 6); ui.put(c, ui.button("Caută din nou", ButtonKind.NORMAL) { show() }, 4); ui.put(c, ui.text("Întreb placa ce firmware are, apoi o conectez. Unele plăci repornesc când se deschide portul.", 13f), 0); refresh = { note.text = MeshConnect.status } }
            else -> { var k = if (prefs.getInt("kind", 0) == 1) MeshKind.TASTIC else MeshKind.CORE; val h = form.field(prefs.getString("host", "").orEmpty()).apply { tag = "mx:host" }; val p = form.field(prefs.getString("port", if (k == MeshKind.CORE) "5000" else "4403").orEmpty(), true).apply { tag = "mx:port" }
                ui.rows(c, MeshKind.entries.map { x -> ui.chip(x.title, x == k) { prefs.edit().putInt("kind", x.ordinal).putString("host", h.text.toString()).putString("port", if (x == MeshKind.CORE) "5000" else "4403").apply(); show() }.apply { tag = "mx:kind:${x.ordinal}" } }, 2, 6); form.pair(c, "Adresa nodului", h, "Port", p)
                ui.put(c, ui.button("Conectează", ButtonKind.PRIMARY) { val host = h.text.toString().trim(); val port = p.text.toString().toIntOrNull(); if (host.isBlank() || port == null || port !in 1..65535) form.toast("Scrie adresa nodului și portul") else { prefs.edit().putString("host", host).putString("port", "$port").apply(); start(MeshConnect.network(host, port, k)) } }.apply { tag = "mx:tcp" }, 4); ui.put(c, ui.text("Numai în rețeaua ta: legătura nu este criptată.", 13f), 0) } }
        if (any) ui.put(content, ui.button("Înapoi la mesaje", ButtonKind.NORMAL) { connecting = false; show() }, 6); refresh() }
    private fun usb(m: UsbManager, d: UsbDevice) { fun open() { if (!m.hasPermission(d)) form.toast("Accesul la USB nu a fost permis") else MeshConnect.usbAuto(m, d) { if (active) { if (MeshConnect.status.isEmpty()) connecting = false; changed() } } }
        if (m.hasPermission(d)) open() else { usbPending = ::open; m.requestPermission(d, PendingIntent.getBroadcast(a, USB, Intent(usbAction).setPackage(a.packageName), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))) } }
    private fun stopScan() { scan?.let { runCatching { scanner?.stopScan(it) } }; scan = null; scanner = null }
    private fun startScan() { stopScan(); found.clear(); scanner = a.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: run { scanNote = "Pornește Bluetooth"; refresh(); return }
        val cb = object : ScanCallback() { override fun onScanResult(t: Int, r: ScanResult) { val k = if (r.scanRecord?.serviceUuids?.any { it.uuid == MtBleLink.SERVICE } == true) MeshKind.TASTIC else MeshKind.CORE; main.post { if (active && scan === this) { found[r.device.address] = Hit(r.device, r.scanRecord?.deviceName ?: "Nod fără nume", k, r.rssi); scanNote = "Caut… ${found.size} găsite"; changed() } } }
            override fun onScanFailed(code: Int) { main.post { if (active) { scanNote = "Căutarea a eșuat (cod $code)"; AppLog.problem("MESH", scanNote); refresh() } } } }
        scan = cb; scanNote = "Caut…"; refresh(); scanner?.startScan(listOf(MeshBleLink.SERVICE, MtBleLink.SERVICE).map { ScanFilter.Builder().setServiceUuid(ParcelUuid(it)).build() }, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        main.postDelayed({ if (scan === cb) { stopScan(); scanNote = if (found.isEmpty()) "Niciun nod găsit. Verifică dacă este pornit și nu este legat la alt telefon." else "${found.size} găsite. Alege nodul tău."; if (active) refresh() } }, 15_000) }

    private fun openCore(i: Int, t: String?) { MeshHub.goto = i to t; go(MeshKind.CORE.module) }
    private fun openTastic(chat: String?, peer: Int? = null) { MeshtasticHub.goto = chat; MeshtasticHub.gotoPeer = peer; go(MeshKind.TASTIC.module) }
    private fun together() { val nodes = ui.col(); ui.put(content, nodes, 0); ui.rows(content, listOf(ui.button("Conectează alt nod", ButtonKind.NORMAL) { connecting = true; show() }.apply { tag = "mx:add" }, ui.button("Scanează cod QR", ButtonKind.NORMAL) { CodeScanner.open(a) { CodeActions.show(a, OwnInventory.None, it) } }), 2, 8)
        ui.rows(content, listOf("Mesaje", "Noduri", "Hartă").mapIndexed { i, n -> ui.chip(n, i == tab) { tab = i; show() }.apply { tag = "mx:tab:$i" } }, 3, 8); val body = ui.col(); ui.put(content, body, 0); val fill = when (tab) { 0 -> talks(body); 1 -> seen(body); else -> mapTab(body) }
        refresh = { nodes.removeAllViews(); MeshHub.slots.filter { it.busy }.forEach { s -> row(nodes, "mesh", s.node.self?.name?.ifBlank { null } ?: "Nod MeshCore", "MeshCore • " + if (s.loaded) "conectat" else s.status, s.node.batteryMv.takeIf { it > 0 }?.let { "Baterie ≈${MeshFrames.battery(it)}%" }.orEmpty(), "Deschide", true, "mx:node:${s.index}") { openCore(s.index, null) } }
            if (MeshtasticHub.busy) row(nodes, "mesh", tastic?.let { it.peers[it.me]?.title } ?: "Nod Meshtastic", "Meshtastic • " + if (MeshtasticHub.loaded) "conectat" else MeshtasticHub.status, tastic?.let { it.peers[it.me] }?.battery?.takeIf { it in 1..100 }?.let { "Baterie $it%" }.orEmpty(), "Deschide", true, "mx:node:mt") { openTastic(null) }; fill() }; refresh() }
    private fun talks(body: LinearLayout): () -> Unit { val list = ui.col(); ui.put(body, list, 0); return { list.removeAllViews(); val now = System.currentTimeMillis(); val l = MeshAll.talks(core, tastic); if (l.isEmpty()) ui.put(list, ui.text("Niciun mesaj încă. Mesajele din ambele rețele apar aici. Ca să scrii primul, deschide nodul de mai sus.", 14f), 0)
        l.take(100).forEach { t -> row(list, if (t.shared) "network" else "phone", t.title, t.text.take(90), listOf(t.kind.title, t.via).filter { it.isNotBlank() }.joinToString(" • "), AprsGeo.age(t.at, now) + if (t.unread > 0) "\n${t.unread} noi" else "", t.unread > 0) { if (t.kind == MeshKind.CORE) openCore(t.slot, t.chat) else openTastic(t.chat) } } } }
    private fun open(x: MeshSeen) = if (x.kind == MeshKind.CORE) openCore(x.slot, x.key) else openTastic(null, x.key.toInt())
    private fun seen(body: LinearLayout): () -> Unit { val list = ui.col(); lateinit var fill: () -> Unit; ui.put(body, form.field(query) { if (it != query) { query = it; fill() } }.apply { hint = "Caută un nume"; tag = "mx:search" }, 6); ui.put(body, list, 0)
        fill = { list.removeAllViews(); val now = System.currentTimeMillis(); val l = MeshAll.seen(core, tastic, now).filter { it.name.contains(query.trim(), true) }; ui.put(list, ui.text("${l.size} noduri", 12f), 4); l.take(150).forEach { x -> row(list, if (x.relay) "router" else "phone", x.name, "${x.kind.title} • ${x.about}", "", if (x.at > 0) AprsGeo.age(x.at, now) else "", false) { open(x) } }; if (l.size > 150) ui.put(list, ui.text("Sunt afișate primele 150. Caută după nume pentru restul.", 12f), 0) }; return fill }
    private fun mapTab(body: LinearLayout): () -> Unit { val screen = a.resources.configuration.screenHeightDp * 100 / AppTheme.scale; var now = emptyList<MeshSeen>()
        val m = AprsMapView(a, { p -> now.firstOrNull { "${it.kind}${it.key}" == p.key }?.let(::open) }, mapPrefs.getBoolean("mapOnline", false), 1000); map = m; val f = MapFrame(a, ui, m, "Portocaliu: MeshCore • Verde: Meshtastic", "Hartă mesh", false, { mapPrefs.edit().putBoolean("mapOnline", true).apply() }) { it.busy = false; m.centerOwn() }
        body.addView(f.view, LinearLayout.LayoutParams(-1, ui.dp((screen - 400).coerceIn(280, 900))).apply { bottomMargin = ui.dp(8) }); val note = ui.text("", 13f); ui.put(body, note, 4); ui.put(body, ui.text("© OpenStreetMap contributors", 12f), 0)
        return { val t = System.currentTimeMillis(); val all = MeshAll.seen(core, tastic, t); now = all.filter { it.place != null }; val own = core.mapNotNull { (_, n) -> n.self?.takeIf { it.placed }?.let { AprsPosition(it.lat, it.lon, '/', '[') } }.firstOrNull() ?: tastic?.let { it.peers[it.me] }?.takeIf { it.placed }?.let { AprsPosition(it.lat, it.lon, '/', '[') }
            m.setPoints(now.map { AprsMapPoint("${it.kind}${it.key}", it.name, it.place!!, if (it.kind == MeshKind.CORE) "RF" else "IS", it.at.coerceAtMost(t)) } + listOfNotNull(own?.let { AprsMapPoint("own", "Eu", it, "nod", t, true) })); note.text = "${now.size} din ${all.size} noduri și-au anunțat poziția" } }
}
