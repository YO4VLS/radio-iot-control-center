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
    private fun via(vararg x: String) = x.filter { it.isNotBlank() }.joinToString(" • ")
    fun talks(core: List<Pair<Int, MeshNode>>, tastic: List<Pair<Int, MtNode>>): List<MeshTalk> {
        val a = core.flatMap { (i, n) -> n.chats.filter { it.value.isNotEmpty() }.map { (id, l) -> val m = l.last(); MeshTalk(MeshKind.CORE, i, id, n.title(id), via(MeshBand.of(n), n.self?.name.orEmpty()), (if (m.mine) "Tu: " else if (m.who.isBlank()) "" else m.who + ": ") + m.text, m.at, n.unread[id] ?: 0, id.startsWith("h:")) } }
        val b = tastic.flatMap { (i, n) -> n.chats.filter { it.value.isNotEmpty() }.map { (id, l) -> val m = l.last(); MeshTalk(MeshKind.TASTIC, i, id, n.title(id), via(MeshBand.of(n), n.peers[n.me]?.title.orEmpty()), (if (m.mine) "Tu: " else if (id.startsWith("c:")) n.peer(m.who).title + ": " else "") + m.text, m.at, n.unread[id] ?: 0, id.startsWith("c:")) } }
        return (a + b).sortedByDescending { it.at }
    }
    /** The same contact known by two connected nodes appears once, from the node that heard it last. */
    fun seen(core: List<Pair<Int, MeshNode>>, tastic: List<Pair<Int, MtNode>>, now: Long): List<MeshSeen> {
        val a = core.flatMap { (i, n) -> n.contacts.values.map { c -> val ok = !(c.latitude == 0.0 && c.longitude == 0.0) && c.latitude in -90.0..90.0 && c.longitude in -180.0..180.0
            MeshSeen(MeshKind.CORE, i, c.key, c.name.ifBlank { c.key.take(8) }, when (c.type) { 1 -> "Persoană"; 2 -> "Repetor"; 3 -> "Cameră"; 4 -> "Senzor"; else -> "Nod" } + " • " + MeshBand.of(n), (c.last * 1000).takeIf { it <= now + 600_000 } ?: 0, if (ok) AprsPosition(c.latitude, c.longitude, '/', '[') else null, c.type == 2) } }.sortedByDescending { it.at }.distinctBy { it.key }
        val b = tastic.flatMap { (i, n) -> n.peers.values.filter { it.num != n.me }.map { p -> MeshSeen(MeshKind.TASTIC, i, "${p.num}", p.title, if (p.mqtt) "prin internet" else "Nod • " + MeshBand.of(n), p.heard, if (p.placed) AprsPosition(p.lat, p.lon, '/', '[') else null, p.role in setOf(2, 3, 4, 11, 12)) } }.sortedByDescending { it.at }.distinctBy { it.key }
        return (a + b).sortedByDescending { it.at }
    }
}

/** The common page: finds a node of either network, then shows all messages and all nodes together. */
@SuppressLint("MissingPermission")
class MeshPage(private val a: Activity, private val root: LinearLayout, /** False beside another page: there remembered nodes wait for a touch. */ private val alone: Boolean = true, private val go: (String) -> Unit) {
    companion object { const val PERMISSION = 7994; private const val USB = 7995 }
    private val ui = PanelUi(a); private val views = ScanViews(a, ui); private val form = PanelForm(a, ui); private val main = Handler(Looper.getMainLooper()); private var active = true; private var dirty = false; private var refresh: () -> Unit = {}
    private val prefs = a.getSharedPreferences("mesh_all", 0); private val mapPrefs = a.getSharedPreferences("aprs_settings", 0); private val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private var tab = 0; private var way = prefs.getInt("way", 0).coerceIn(0, 2); private var connecting = false; private var query = ""; private var shape = ""; private var map: AprsMapView? = null
    private class Hit(val device: BluetoothDevice, val name: String, val kind: MeshKind, val rssi: Int); private val found = linkedMapOf<String, Hit>(); private var scan: ScanCallback? = null; private var scanner: BluetoothLeScanner? = null; private var scanNote = ""
    private var pending: (() -> Unit)? = null; private var usbPending: (() -> Unit)? = null; private val usbAction = a.packageName + ".MESH_USB"
    private val usbReceiver = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (i?.action == usbAction) { val f = usbPending; usbPending = null; if (active) f?.invoke() } } }
    /** Only the node chosen by the owner, or all of them. */
    private var only: String? = null
    private val core get() = MeshHub.slots.filter { it.loaded && (only == null || only == "c${it.index}") }.map { it.index to it.node }; private val tastic get() = MeshtasticHub.slots.filter { it.loaded && (only == null || only == "t${it.index}") }.map { it.index to it.node }
    private val any get() = MeshHub.slots.any { it.busy } || MeshtasticHub.slots.any { it.busy }
    /** Changes when a node comes or goes; then the page is drawn again. */
    private fun form() = MeshHub.slots.joinToString { "${it.busy}${it.loaded}" } + MeshtasticHub.slots.joinToString { "${it.busy}${it.loaded}" }

    fun render() { if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(usbReceiver, IntentFilter(usbAction), Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(usbReceiver, IntentFilter(usbAction))
        ui.put(root, content, 0); MeshtasticHub.open(a); see(true); MeshHub.watcher = ::changed; show(); rejoin() }
    private fun see(on: Boolean) { MeshHub.see(this, on); MeshtasticHub.see(this, on) }
    private fun changed() { main.removeCallbacks(joiner); main.post(joiner); if (active && !dirty) { dirty = true; main.postDelayed({ dirty = false; if (active) { if (form() != shape) show() else refresh() } }, 300) } }
    fun pause() { stopScan(); see(false); MeshHub.storeAll(); MeshtasticHub.storeAll() }
    fun resume() { if (active) { see(true); MeshHub.refreshService(); show(); rejoin() } }
    fun close() { if (!active) return; active = false; stopScan(); MeshConnect.cancel(); see(false); MeshHub.watcher = null; map?.close(); map = null; usbPending = null; runCatching { a.unregisterReceiver(usbReceiver) }; main.removeCallbacksAndMessages(null) }
    fun back(): Boolean { if (!connecting || !any) return false; connecting = false; show(); return true }
    private fun granted(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private val need get() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    fun permissionResult(code: Int) { if (!active || code != PERMISSION) return; val f = pending; pending = null; if (need.all(::granted)) f?.invoke() else form.toast("Permisiunea nu a fost acordată") }

    private fun show() { map?.close(); map = null; content.removeAllViews(); refresh = {}; shape = form(); ui.put(content, ui.text("Mesh", 26f, true), 4); ui.put(content, ui.text("MeshCore și Meshtastic la un loc. Conectarea doar citește nodul.", 14f), 10)
        if (!any || connecting) connect() else together() }
    private fun row(p: LinearLayout, icon: String, title: String, kind: String, facts: String, right: String, bold: Boolean, key: String? = null, tap: () -> Unit) { val card = CardLayout(a).apply { background = ui.shape(ui.surface, 14, ui.stroke) }; ui.put(p, card, 6); views.row(card, icon, title, kind, facts, ui.text(right, 12f, bold).apply { gravity = Gravity.END; if (bold) setTextColor(ui.accent) }, false, tap).tag = key }
    private fun start(why: String?) { if (why != null) form.toast(why) else { stopScan(); connecting = false }; show() }

    // ---- remembered nodes ----
    private var lastJoin = 0L; private val waiting = ArrayDeque<Pair<MeshKnown, () -> String?>>()
    /** Looks for the remembered nodes when the page appears; nothing is transmitted by radio and nothing is asked. */
    private fun rejoin() { if (!alone) return; val w = MeshBook.wanted(a); if (w.isEmpty() || SystemClock.elapsedRealtime() - lastJoin < 30_000 && lastJoin != 0L) return; lastJoin = SystemClock.elapsedRealtime()
        w.filter { it.by == MeshBook.TCP }.forEach(::later); if (w.any { it.by == MeshBook.BLE } && need.all(::granted)) startScan(); join() }
    private fun later(k: MeshKnown) { if (waiting.any { it.first.id == k.id }) return; if (k.by == MeshBook.TCP) waiting += k to { MeshConnect.network(k.place.substringBeforeLast(':'), k.place.substringAfterLast(':').toInt(), k.kind) } else found[k.place]?.let { h -> waiting += k to { MeshConnect.ble(a, h.device, k.kind) } } }
    /** Never inside a change of state: a slot being emptied for one node would be taken by the next. */
    private val joiner = Runnable { join() }
    /** One at a time: Android often refuses several Bluetooth connections started together. */
    private fun join() { if (!active || scan != null && waiting.none { it.first.by == MeshBook.TCP }) return; if (MeshHub.slots.any { it.busy && !it.loaded && !it.searching } || MeshtasticHub.slots.any { it.busy && !it.loaded && !it.searching }) return
        val next = (if (scan != null) waiting.firstOrNull { it.first.by == MeshBook.TCP } else waiting.firstOrNull()) ?: return; waiting.remove(next); if (MeshBook.busy(next.first)) { join(); return }; val why = runCatching { next.second() }.getOrElse { it.message ?: "eroare" }; if (why != null) { AppLog.note("MESH", "reconectare: $why"); join() } }
    private fun remembered() { val l = MeshBook.all(a).filter { !MeshBook.busy(it) }; if (l.isEmpty()) return; val c = ui.card(content, "Nodurile mele"); val now = System.currentTimeMillis()
        l.forEach { k -> row(c, "mesh", k.name.ifBlank { "Nod ${k.kind.title}" }, listOf(k.kind.title, k.band).filter { it.isNotBlank() }.joinToString(" • "), "${k.by} • acum ${AprsGeo.age(k.at, now)}".replace("acum acum", "chiar acum") + if (k.auto) "" else " • numai la cerere", "Conectează", true, "mx:known:${k.id}") { choose(k) } }
        ui.put(c, ui.text(if (alone) "Cele legate prin Bluetooth sau rețea se conectează singure când deschizi pagina sau cauți din nou." else "În panoul alăturat nodurile nu se conectează singure. Atinge nodul sau caută din nou.", 13f), 0) }
    private fun choose(k: MeshKnown) = TrDialog(a).setTitle(k.name.ifBlank { k.kind.title }).setItems(arrayOf("Conectează acum", if (k.auto) "Nu îl mai conecta singur" else "Conectează-l singur", "Uită nodul")) { _, i -> if (active) when (i) {
        0 -> { MeshBook.release(); when (k.by) { MeshBook.TCP -> { val h = k.place; start(MeshConnect.network(h.substringBeforeLast(':'), h.substringAfterLast(':').toIntOrNull() ?: 0, k.kind)) }; MeshBook.BLE -> withBluetooth { val d = runCatching { a.getSystemService(BluetoothManager::class.java).adapter.getRemoteDevice(k.place) }.getOrNull(); if (d == null) form.toast("Caută nodul din nou") else start(MeshConnect.ble(a, d, k.kind)) }; else -> { way = 1; connecting = true; show(); form.toast("Leagă nodul prin cablu și alege-l din listă") } } }
        1 -> { MeshBook.auto(a, k, !k.auto); show() }
        else -> TrDialog(a).setTitle("Uiți nodul?").setMessage("Nu se mai conectează singur. Mesajele păstrate în telefon rămân.").setNegativeButton("Renunță", null).setPositiveButton("Uită") { _, _ -> MeshBook.forget(a, k); if (active) show() }.show() } }.show().let {}
    private fun withBluetooth(f: () -> Unit) { if (need.all(::granted)) f() else { pending = f; a.requestPermissions(need, PERMISSION) } }

    private fun connect() { remembered(); val c = ui.card(content, "Cum este legat nodul?")
        ui.rows(c, listOf("Bluetooth", "Cablu USB", "Rețea (TCP)").mapIndexed { i, n -> ui.chip(n, i == way) { stopScan(); way = i; prefs.edit().putInt("way", i).apply(); show() }.apply { tag = "mx:link:$i" } }, 3, 8); val note = ui.text("", 14f).apply { tag = "mx:note" }; val list = ui.col()
        when (way) {
            0 -> { ui.put(c, ui.button("Caută noduri", ButtonKind.PRIMARY) { MeshBook.release(); withBluetooth(::startScan) }.apply { tag = "mx:scan" }, 6); ui.put(c, note, 6); ui.put(c, list, 0); ui.put(c, ui.text("Aplicația recunoaște singură felul nodului. Închide aplicațiile MeshCore și Meshtastic: un nod acceptă un singur telefon. La prima legătură, Android cere PIN-ul nodului.", 13f), 0)
                refresh = { note.text = scanNote; list.removeAllViews(); found.values.sortedByDescending { it.rssi }.forEach { h -> val k = MeshBook.all(a).firstOrNull { it.by == MeshBook.BLE && it.place == h.device.address }; row(list, "mesh", k?.name?.ifBlank { null } ?: h.name, h.kind.title + if (k == null) "" else " • ${k.band} • nodul meu", "${h.rssi} dBm", if (k != null && MeshBook.busy(k)) "conectat" else "Conectează", true) { start(MeshConnect.ble(a, h.device, h.kind)) } } } }
            1 -> { val m = a.getSystemService(UsbManager::class.java); val l = m.deviceList.values.filter { UsbBinaryPort.supported(it) }; if (l.isEmpty()) ui.put(c, ui.text("Telefonul nu vede niciun nod pe USB. Leagă-l cu un adaptor OTG, apoi apasă „Caută din nou”.", 14f), 6)
                l.forEach { d -> row(c, "plug", d.productName ?: "Dispozitiv USB", "%04X:%04X".format(d.vendorId, d.productId), "", "Conectează", true) { usb(m, d) } }; ui.put(c, note, 6); ui.put(c, ui.button("Caută din nou", ButtonKind.NORMAL) { show() }, 4); ui.put(c, ui.text("Întreb placa ce firmware are, apoi o conectez. Unele plăci repornesc când se deschide portul.", 13f), 0); refresh = { note.text = MeshConnect.status } }
            else -> { var k = if (prefs.getInt("kind", 0) == 1) MeshKind.TASTIC else MeshKind.CORE; val h = form.field(prefs.getString("host", "").orEmpty()).apply { tag = "mx:host" }; val p = form.field(prefs.getString("port", if (k == MeshKind.CORE) "5000" else "4403").orEmpty(), true).apply { tag = "mx:port" }
                ui.rows(c, MeshKind.entries.map { x -> ui.chip(x.title, x == k) { prefs.edit().putInt("kind", x.ordinal).putString("host", h.text.toString()).putString("port", if (x == MeshKind.CORE) "5000" else "4403").apply(); show() }.apply { tag = "mx:kind:${x.ordinal}" } }, 2, 6); form.pair(c, "Adresa nodului", h, "Port", p)
                ui.put(c, ui.button("Conectează", ButtonKind.PRIMARY) { val host = h.text.toString().trim(); val port = p.text.toString().toIntOrNull(); if (host.isBlank() || port == null || port !in 1..65535) form.toast("Scrie adresa nodului și portul") else { prefs.edit().putString("host", host).putString("port", "$port").apply(); start(MeshConnect.network(host, port, k)) } }.apply { tag = "mx:tcp" }, 4); ui.put(c, ui.text("Numai în rețeaua ta: legătura nu este criptată.", 13f), 0) } }
        if (any) ui.put(content, ui.button("Înapoi la mesaje", ButtonKind.NORMAL) { connecting = false; show() }.apply { tag = "mx:messages" }, 6); refresh() }
    private fun usb(m: UsbManager, d: UsbDevice) { fun open() { if (!m.hasPermission(d)) form.toast("Accesul la USB nu a fost permis") else MeshConnect.usbAuto(m, d) { if (active) { if (MeshConnect.status.isEmpty()) connecting = false; changed() } } }
        if (m.hasPermission(d)) open() else { usbPending = ::open; UsbAccess.request(a, m, d, USB, usbAction) } }
    private fun stopScan() { scan?.let { runCatching { scanner?.stopScan(it) } }; scan = null; scanner = null }
    private var joinAt = 0L
    /** Ends the search, then connects the remembered nodes that were found. */
    private fun finishScan() { stopScan(); scanNote = if (found.isEmpty()) "Niciun nod găsit. Verifică dacă este pornit și nu este legat la alt telefon." else "${found.size} găsite. Alege nodul tău."; MeshBook.wanted(a).filter { it.by == MeshBook.BLE }.forEach(::later); if (active) { refresh(); join() } }
    private fun startScan() { stopScan(); found.clear(); joinAt = 0; scanner = a.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: run { scanNote = "Pornește Bluetooth"; refresh(); return }
        val cb = object : ScanCallback() { override fun onScanResult(t: Int, r: ScanResult) { val k = if (r.scanRecord?.serviceUuids?.any { it.uuid == MtBleLink.SERVICE } == true) MeshKind.TASTIC else MeshKind.CORE; main.post { if (active && scan === this) { found[r.device.address] = Hit(r.device, r.scanRecord?.deviceName ?: "Nod fără nume", k, r.rssi); if (joinAt == 0L && MeshBook.wanted(a).any { it.place == r.device.address }) { joinAt = 1; main.postDelayed({ if (scan === this) finishScan() }, 5000) }; scanNote = "Caut… ${found.size} găsite"; changed() } } }
            override fun onScanFailed(code: Int) { main.post { if (active) { scanNote = "Căutarea a eșuat (cod $code)"; AppLog.problem("MESH", scanNote); refresh() } } } }
        scan = cb; scanNote = "Caut…"; refresh(); scanner?.startScan(listOf(MeshBleLink.SERVICE, MtBleLink.SERVICE).map { ScanFilter.Builder().setServiceUuid(ParcelUuid(it)).build() }, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        main.postDelayed({ if (scan === cb) finishScan() }, 15_000) }

    private fun openCore(i: Int, t: String?) { MeshHub.goto = i to t; go(MeshKind.CORE.module) }
    private fun openTastic(i: Int, chat: String?, peer: Int? = null) { MeshtasticHub.goto = Triple(i, chat, peer); go(MeshKind.TASTIC.module) }
    private fun together() { val nodes = ui.col(); ui.put(content, nodes, 0); remembered(); ui.rows(content, listOf(ui.button("Conectează alt nod", ButtonKind.NORMAL) { connecting = true; show() }.apply { tag = "mx:add" }, ui.button("Scanează cod QR", ButtonKind.NORMAL) { CodeScanner.open(a) { CodeActions.show(a, OwnInventory.None, it) } }), 2, 8)
        ui.rows(content, listOf("Mesaje", "Noduri", "Hartă").mapIndexed { i, n -> ui.chip(n, i == tab) { tab = i; show() }.apply { tag = "mx:tab:$i" } }, 3, 8); val names = listOf<Pair<String?, String>>(null to "Toate") + MeshHub.slots.filter { it.loaded }.map { "c${it.index}" to listOf(it.node.self?.name.orEmpty(), MeshBand.of(it.node)).joinToString(" ") } + MeshtasticHub.slots.filter { it.loaded }.map { "t${it.index}" to listOf(it.node.peers[it.node.me]?.title.orEmpty(), MeshBand.of(it.node)).joinToString(" ") }
        if (names.none { it.first == only }) only = null; if (names.size > 2) ui.rows(content, names.map { (k, n) -> ui.chip(n, k == only) { only = k; show() }.apply { maxLines = 2; textSize = 12f * AppTheme.scale / 100f; tag = "mx:only:${k ?: "all"}" } }, 3, 8); val body = ui.col(); ui.put(content, body, 0); val fill = when (tab) { 0 -> talks(body); 1 -> seen(body); else -> mapTab(body) }
        refresh = { nodes.removeAllViews(); MeshHub.slots.filter { it.busy }.forEach { s -> row(nodes, "mesh", s.node.self?.name?.ifBlank { null } ?: "Nod MeshCore", bandLine("MeshCore", MeshBand.of(s.node), s.loaded, s.status), s.node.batteryMv.takeIf { it > 0 }?.let { "Baterie ≈${MeshFrames.battery(it)}%" }.orEmpty(), "Deschide", true, "mx:node:${s.index}") { openCore(s.index, null) } }
            MeshtasticHub.slots.filter { it.busy }.forEach { s -> val me = s.node.peers[s.node.me].takeIf { s.loaded }; row(nodes, "mesh", me?.title ?: "Nod Meshtastic", bandLine("Meshtastic", MeshBand.of(s.node), s.loaded, s.status), me?.battery?.takeIf { it in 1..100 }?.let { "Baterie $it%" }.orEmpty(), "Deschide", true, "mx:node:mt${s.index}") { openTastic(s.index, null) } }
            fill() }; refresh() }
    private fun bandLine(kind: String, band: String, loaded: Boolean, status: String) = if (loaded) listOf(kind, band, "conectat").filter { it.isNotBlank() }.joinToString(" • ") else "$kind • $status"
    private fun talks(body: LinearLayout): () -> Unit { val list = ui.col(); ui.put(body, list, 0); return { list.removeAllViews(); val now = System.currentTimeMillis(); val l = MeshAll.talks(core, tastic); if (l.isEmpty()) ui.put(list, ui.text("Niciun mesaj încă. Mesajele din ambele rețele apar aici. Ca să scrii primul, deschide nodul de mai sus.", 14f), 0)
        l.take(100).forEach { t -> row(list, if (t.shared) "network" else "phone", t.title, t.text.take(90), listOf(t.kind.title, t.via).filter { it.isNotBlank() }.joinToString(" • "), AprsGeo.age(t.at, now) + if (t.unread > 0) "\n${t.unread} noi" else "", t.unread > 0) { if (t.kind == MeshKind.CORE) openCore(t.slot, t.chat) else openTastic(t.slot, t.chat) } } } }
    private fun open(x: MeshSeen) = if (x.kind == MeshKind.CORE) openCore(x.slot, x.key) else openTastic(x.slot, null, x.key.toInt())
    private fun seen(body: LinearLayout): () -> Unit { val list = ui.col(); lateinit var fill: () -> Unit; ui.put(body, form.field(query) { if (it != query) { query = it; fill() } }.apply { hint = "Caută un nume"; tag = "mx:search" }, 6); ui.put(body, list, 0)
        fill = { list.removeAllViews(); val now = System.currentTimeMillis(); val l = MeshAll.seen(core, tastic, now).filter { it.name.contains(query.trim(), true) }; ui.put(list, ui.text("${l.size} noduri", 12f), 4); l.take(150).forEach { x -> row(list, if (x.relay) "router" else "phone", x.name, "${x.kind.title} • ${x.about}", "", if (x.at > 0) AprsGeo.age(x.at, now) else "", false) { open(x) } }; if (l.size > 150) ui.put(list, ui.text("Sunt afișate primele 150. Caută după nume pentru restul.", 12f), 0) }; return fill }
    private fun mapTab(body: LinearLayout): () -> Unit { val screen = a.resources.configuration.screenHeightDp * 100 / AppTheme.scale; var now = emptyList<MeshSeen>()
        val m = AprsMapView(a, { p -> now.firstOrNull { "${it.kind}${it.key}" == p.key }?.let(::open) }, mapPrefs.getBoolean("mapOnline", false), 1000); map = m; val f = MapFrame(a, ui, m, "Portocaliu: MeshCore • Verde: Meshtastic", "Hartă mesh", false, { mapPrefs.edit().putBoolean("mapOnline", true).apply() }) { it.busy = false; m.centerOwn() }
        body.addView(f.view, LinearLayout.LayoutParams(-1, ui.dp((screen - 400).coerceIn(280, 900))).apply { bottomMargin = ui.dp(8) }); val note = ui.text("", 13f); ui.put(body, note, 4); ui.put(body, ui.text("© OpenStreetMap contributors", 12f), 0)
        return { val t = System.currentTimeMillis(); val all = MeshAll.seen(core, tastic, t); now = all.filter { it.place != null }; val own = core.mapNotNull { (_, n) -> n.self?.takeIf { it.placed }?.let { AprsPosition(it.lat, it.lon, '/', '[') } }.firstOrNull() ?: tastic.firstNotNullOfOrNull { (_, n) -> n.peers[n.me]?.takeIf { it.placed } }?.let { AprsPosition(it.lat, it.lon, '/', '[') }
            m.setPoints(now.map { AprsMapPoint("${it.kind}${it.key}", it.name, it.place!!, if (it.kind == MeshKind.CORE) "RF" else "IS", it.at.coerceAtMost(t)) } + listOfNotNull(own?.let { AprsMapPoint("own", "Eu", it, "nod", t, true) })); note.text = "${now.size} din ${all.size} noduri și-au anunțat poziția" } }
}
