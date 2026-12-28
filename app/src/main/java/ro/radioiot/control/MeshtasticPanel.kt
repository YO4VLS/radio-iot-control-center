package ro.radioiot.control

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.location.Location
import android.os.*
import android.view.Gravity
import android.view.View
import android.widget.*
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/** Conversations, nodes, channels and map of a Meshtastic node. Connecting only reads; every transmission starts from the owner's tap. */
@SuppressLint("MissingPermission")
class MeshtasticPanel(private val a: Activity, private val root: LinearLayout, private val footer: LinearLayout) {
    companion object { const val PERMISSION = 7991; const val LOCATION = 7992; private const val USB = 7993 }
    private val ui = PanelUi(a); private val views = ScanViews(a, ui); private val form = PanelForm(a, ui); private val main = Handler(Looper.getMainLooper()); private var active = true; private val hub = MeshtasticHub; private val node get() = hub.node
    private val prefs = a.getSharedPreferences("meshtastic", 0); private val mapPrefs = a.getSharedPreferences("aprs_settings", 0)
    private val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; private var refresh: () -> Unit = {}; private var dirty = false; private var shownReady = false
    private var way = prefs.getInt("way", 0).coerceIn(0, 2); private var tab = 0; private var chat: String? = null; private var peer: Int? = null; private var query = ""
    private val found = linkedMapOf<String, Triple<BluetoothDevice, String, Int>>(); private var scan: ScanCallback? = null; private var scanner: BluetoothLeScanner? = null; private var scanNote = ""
    private var map: AprsMapView? = null; private var here: Location? = null; private var locator: StationLocator? = null; private var pending: (() -> Unit)? = null; private var usbPending: (() -> Unit)? = null
    private val usbAction = a.packageName + ".MESHTASTIC_USB"
    private val usbReceiver = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (i?.action == usbAction) { val f = usbPending; usbPending = null; if (active) f?.invoke() } } }

    fun render() {
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(usbReceiver, IntentFilter(usbAction), Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(usbReceiver, IntentFilter(usbAction))
        ui.put(root, content, 0); hub.open(a); hub.visible = true
        hub.screen = { if (active && !dirty) { dirty = true; main.postDelayed({ dirty = false; if (active) { if (node.ready != shownReady) { if (!node.ready) { chat = null; peer = null }; show() } else refresh() } }, 250) } }
        show()
    }
    fun pause() { stopScan(); locator?.stop(); hub.visible = false; node.open = null; hub.store() }
    fun resume() { if (!active) return; hub.visible = true; if (node.ready) { node.open = chat; refresh() } }
    fun close() { if (!active) return; active = false; stopScan(); locator?.stop(); node.open = null; hub.visible = false; hub.screen = null; hub.store(); map?.close(); map = null; usbPending = null; runCatching { a.unregisterReceiver(usbReceiver) }; main.removeCallbacksAndMessages(null) }
    fun back(): Boolean { if (chat == null && peer == null) return false; if (chat != null) chat = null else peer = null; show(); return true }
    private fun granted(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private val blePermissions get() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun ask(code: Int, p: Array<String>, all: Boolean, f: () -> Unit) { if (if (all) p.all(::granted) else p.any(::granted)) f() else { pending = f; a.requestPermissions(p, code) } }
    fun permissionResult(code: Int) { if (!active || code != PERMISSION && code != LOCATION) return; val f = pending; pending = null; if (if (code == PERMISSION) blePermissions.all(::granted) else StationLocator.permissions.any(::granted)) f?.invoke() else form.toast("Permisiunea nu a fost acordată") }

    private fun show() {
        map?.close(); map = null; content.removeAllViews(); footer.removeAllViews(); footer.visibility = View.GONE; refresh = {}; shownReady = node.ready; node.open = chat.takeIf { node.ready }
        if (!node.ready) connectPage() else if (chat != null) chatPage(chat!!) else if (peer != null) peerPage(peer!!) else mainPage()
    }

    // ---- connection ----
    private fun connectPage() {
        ui.put(content, ui.text("Meshtastic", 26f, true), 4); ui.put(content, ui.text("Conectează telefonul la nodul tău Meshtastic. Conectarea doar citește; nu schimbă nimic în nod.", 14f), 10)
        val c = ui.card(content, "Cum este legat nodul?")
        ui.rows(c, listOf("Bluetooth", "Cablu USB", "Rețea (TCP)").mapIndexed { i, n -> ui.chip(n, i == way) { stopScan(); way = i; prefs.edit().putInt("way", i).apply(); show() }.apply { tag = "mt:link:$i" } }, 3, 8)
        val status = ui.text("Stare: ${hub.status}", 14f, true).apply { tag = "mt:status" }; ui.put(c, status, 8)
        val stop = ui.button("Renunță la conectare", ButtonKind.DANGER) { hub.drop() }.apply { visibility = if (hub.busy) View.VISIBLE else View.GONE; tag = "mt:cancel" }; ui.put(c, stop, 4)
        val note = ui.text(scanNote, 13f); val list = ui.col()
        refresh = { status.text = "Stare: ${hub.status}"; stop.visibility = if (hub.busy) View.VISIBLE else View.GONE; note.text = scanNote; if (way == 0) { list.removeAllViews(); found.values.sortedByDescending { it.third }.forEach { (d, n, r) -> row(list, "mesh", n, "Nod Meshtastic", "$r dBm", "Conectează", true) { ble(d) } } } }
        when (way) {
            0 -> { ui.put(c, ui.button("Caută noduri Bluetooth", ButtonKind.PRIMARY) { ask(PERMISSION, blePermissions, true) { startScan() } }.apply { tag = "mt:scan" }); ui.put(c, note, 6); ui.put(c, list, 0); ui.put(c, ui.text("Un nod acceptă un singur telefon. Închide aplicația Meshtastic dacă este legată la el. La prima legătură, Android cere PIN-ul arătat pe ecranul nodului.", 13f), 0) }
            1 -> { val m = a.getSystemService(UsbManager::class.java); val l = m.deviceList.values.filter { UsbBinaryPort.supported(it) }
                if (l.isEmpty()) ui.put(c, ui.text("Telefonul nu vede niciun nod pe USB. Leagă-l cu un adaptor OTG, apoi apasă „Caută din nou”.", 14f), 6)
                l.forEach { d -> row(c, "plug", d.productName ?: "Dispozitiv USB", "%04X:%04X".format(d.vendorId, d.productId), "", "Conectează", true) { usb(m, d) } }; ui.put(c, ui.button("Caută din nou", ButtonKind.NORMAL) { show() }, 0) }
            else -> { val h = form.field(prefs.getString("host", "").orEmpty()).apply { hint = "de exemplu meshtastic.local"; tag = "mt:host" }; val p = form.field(prefs.getString("port", "4403").orEmpty(), true).apply { tag = "mt:port" }; form.pair(c, "Adresa nodului", h, "Port", p)
                ui.put(c, ui.button("Conectează", ButtonKind.PRIMARY) { val host = h.text.toString().trim(); val port = p.text.toString().toIntOrNull(); if (host.isBlank() || port == null || port !in 1..65535) form.toast("Scrie adresa nodului și portul; de obicei 4403") else { prefs.edit().putString("host", host).putString("port", "$port").apply()
                    hub.connect(host) { ev -> MtWireLink(false, { val s = Socket(); try { s.connect(InetSocketAddress(host, port), 8000); s.soTimeout = 200; s.tcpNoDelay = true } catch (e: Exception) { s.close(); throw e }; CompanionTcp(s) }, ev) } } }.apply { tag = "mt:tcp" }, 0); ui.put(c, ui.text("Merge la nodurile cu Wi-Fi sau Ethernet, în aceeași rețea cu telefonul.", 13f), 0) }
        }
        ui.put(content, ui.text("Modul nou, verificat numai cu un nod simulat. Setările nodului (regiune, nume, canale) se fac deocamdată în aplicația Meshtastic.\n\nMeshtastic® este marca Meshtastic LLC; acest modul este independent de ea.", 12.5f), 8)
    }
    private fun ble(d: BluetoothDevice) { stopScan(); val c = a.applicationContext; hub.connect(d.address) { MtBleLink(c, d, it) } }
    private fun usb(m: UsbManager, d: UsbDevice) { fun open() { if (!m.hasPermission(d)) form.toast("Accesul la USB nu a fost permis") else hub.connect(d.deviceName) { ev -> MtWireLink(true, { CompanionUsb(UsbBinaryPort.open(m, d, 115200)) }, ev) } }
        if (m.hasPermission(d)) open() else { usbPending = ::open; m.requestPermission(d, PendingIntent.getBroadcast(a, USB, Intent(usbAction).setPackage(a.packageName), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))) } }
    private fun stopScan() { scan?.let { runCatching { scanner?.stopScan(it) } }; scan = null; scanner = null }
    private fun startScan() {
        stopScan(); found.clear(); scanner = a.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: run { scanNote = "Pornește Bluetooth"; refresh(); return }
        val cb = object : ScanCallback() { override fun onScanResult(t: Int, r: ScanResult) { main.post { if (active && scan === this) { found[r.device.address] = Triple(r.device, r.scanRecord?.deviceName ?: "Nod fără nume", r.rssi); scanNote = "Caut… ${found.size} găsite"; hub.screen?.invoke() } } }
            override fun onScanFailed(code: Int) { main.post { if (active) { scanNote = "Căutarea a eșuat (cod $code)"; AppLog.problem("MESHTASTIC", scanNote); refresh() } } } }
        scan = cb; scanNote = "Caut…"; refresh(); scanner?.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(MtBleLink.SERVICE)).build()), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        main.postDelayed({ if (scan === cb) { stopScan(); scanNote = if (found.isEmpty()) "Niciun nod găsit. Verifică dacă este pornit și nu este legat la alt telefon." else "${found.size} găsite. Alege nodul tău."; if (active) refresh() } }, 15_000)
    }

    // ---- pages ----
    private fun row(p: LinearLayout, icon: String, title: String, kind: String, facts: String, right: String, bold: Boolean, key: String? = null, tap: () -> Unit) { val card = CardLayout(a).apply { background = ui.shape(ui.surface, 14, ui.stroke) }; ui.put(p, card, 6); views.row(card, icon, title, kind, facts, ui.text(right, 12f, bold).apply { gravity = Gravity.END; if (bold) setTextColor(ui.accent) }, false, tap).tag = key }
    private fun header(title: String, sub: String): TextView { val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }; r.addView(ui.button("‹", ButtonKind.NORMAL) { back() }.apply { textSize = 22f; contentDescription = "Înapoi"; tag = "mt:back" }, LinearLayout.LayoutParams(ui.dp(52), -2).apply { marginEnd = ui.dp(8) })
        val t = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; t.addView(ui.text(title, 20f, true)); val s = ui.text(sub, 13f); t.addView(s); r.addView(t, LinearLayout.LayoutParams(0, -2, 1f)); ui.put(content, r, 10); return s }
    private fun hops(p: MtPeer) = if (p.mqtt) "prin internet" else when (val h = p.hops) { null -> "drum necunoscut"; 0 -> "direct"; 1 -> "prin 1 nod"; else -> "prin $h noduri" }
    private fun heard(p: MtPeer, now: Long) = if (p.heard == 0L) "neauzit încă" else AprsGeo.age(p.heard, now).let { if (it == "acum") "auzit chiar acum" else "auzit acum $it" }
    private fun place(p: MtPeer) = if (p.placed) AprsPosition(p.lat, p.lon, '/', '[') else null
    private fun myPlace() = here?.let { AprsPosition(it.latitude, it.longitude, '/', '[') } ?: node.peers[node.me]?.let(::place)
    private fun transmit(what: String, op: () -> Unit) { node.refusal()?.let { form.toast(it); return }; if (hub.consent) { op(); return }; val n = node; val keep = CheckBox(a).apply { text = "Nu mai întreba cât sunt conectat la acest nod"; setTextColor(ui.fg) }
        AlertDialog.Builder(a).setTitle("Transmiți prin radio?").setMessage("$what\n\nNodul emite în banda: ${MtFacts.region(node.region)}.").setView(keep).setNegativeButton("Renunță", null).setPositiveButton("Transmite") { _, _ -> if (active && n === node && n.ready) { hub.consent = keep.isChecked; op() } }.show() }

    private fun mainPage() {
        val head = ui.card(content, node.peers[node.me]?.title ?: "Nodul meu"); val sub = ui.text("", 13.5f).apply { tag = "mt:me" }; ui.put(head, sub, 6); node.refusal()?.let { ui.put(head, ui.text(it, 14f, true).apply { setTextColor(AppTheme.palette.warn) }, 6) }
        ui.rows(head, listOf(ui.button("Trimite poziția", ButtonKind.NORMAL) { sharePlace() }.apply { tag = "mt:place" }, ui.button("Deconectează", ButtonKind.NORMAL) { hub.drop() }.apply { tag = "mt:drop" }), 2, 0)
        val tabs = ArrayList<Button>(); listOf("Mesaje", "Noduri", "Canale", "Hartă").forEachIndexed { i, n -> tabs += ui.chip(n, i == tab) { tab = i; query = ""; show() }.apply { tag = "mt:tab:$i"; textSize = 13f * AppTheme.scale / 100f; setPadding(0, paddingTop, 0, paddingBottom); maxLines = 1 } }; ui.rows(content, tabs, 4, 8)
        val body = ui.col(); val fill = when (tab) { 0 -> chats(body); 1 -> peers(body); 2 -> channels(body); else -> mapTab(body) }; ui.put(content, body, 0)
        refresh = { val p = node.peers[node.me]; sub.text = listOfNotNull(p?.battery?.takeIf { it in 1..100 }?.let { "baterie $it%" } ?: p?.battery?.takeIf { it > 100 }?.let { "alimentat" }, MtFacts.region(node.region), MtFacts.preset(node.preset), node.firmware.takeIf { it.isNotBlank() }?.let { "firmware $it" }).joinToString(" · ")
            val n = node.unread.values.sum(); tabs[0].text = if (n > 0) "Mesaje ($n)" else "Mesaje"; fill() }; refresh()
    }
    private fun go(c: String) { chat = c; show() }
    private fun chats(body: LinearLayout): () -> Unit { val list = ui.col(); ui.put(body, list, 0); return { list.removeAllViews(); val now = System.currentTimeMillis()
        val ids = (node.channels.values.map(node::chat) + node.chats.keys).distinct().sortedByDescending { node.chats[it]?.lastOrNull()?.at ?: 0 }
        ids.forEach { id -> val m = node.chats[id]?.lastOrNull(); val n = node.unread[id] ?: 0; row(list, if (id[0] == 'c') "network" else "chat", node.title(id), m?.let { (if (it.mine) "Tu: " else if (id[0] == 'c') node.peer(it.who).title + ": " else "") + it.text } ?: "Niciun mesaj încă", "", m?.let { AprsGeo.age(it.at, now) }.orEmpty() + if (n > 0) "\n$n noi" else "", n > 0, "mt:chat:$id") { go(id) } }
        ui.put(list, ui.text("Pentru un mesaj către un singur nod, alege-l din „Noduri”.", 13f), 0) } }
    private fun peers(body: LinearLayout): () -> Unit { val list = ui.col(); lateinit var fill: () -> Unit; ui.put(body, form.field(query) { if (query != it) { query = it; fill() } }.apply { hint = "Caută un nume"; tag = "mt:search" }, 6); ui.put(body, list, 0)
        fill = { list.removeAllViews(); val now = System.currentTimeMillis(); val me = myPlace(); val l = node.peers.values.filter { it.num != node.me && (it.title + " " + it.short + " " + it.id).contains(query.trim(), true) }.sortedByDescending { it.heard }; ui.put(list, ui.text("${l.size} noduri", 12f), 4)
            l.take(150).forEach { p -> row(list, "mesh", p.title, listOfNotNull(p.short.ifBlank { null }, hops(p), p.snr?.takeIf { p.hops == 0 }?.let { "SNR ${AprsFacts.number(it.toDouble())} dB" }).joinToString(" · "), listOfNotNull(heard(p, now), p.env.ifBlank { null }).joinToString(" · "), place(p)?.let { x -> me?.let { AprsGeo.relation(it, x).substringBefore(" (") } }.orEmpty(), false, "mt:peer:${p.id}") { peer = p.num; show() } }
            if (l.size > 150) ui.put(list, ui.text("Sunt afișate primele 150. Caută după nume pentru restul.", 12f)) }; return fill }
    private fun channels(body: LinearLayout): () -> Unit { val list = ui.col(); ui.put(body, list, 0); return { list.removeAllViews(); node.channels.values.forEach { c -> row(list, "network", node.title(c), if (c.primary) "Canal principal" else "Canal secundar", when { c.keyBytes == 0 -> "Necriptat: îl poate citi oricine"; c.open -> "Cheie publică: îl poate citi oricine"; else -> "Criptat cu cheie proprie, ${c.keyBytes * 8} de biți" }, "", false) { go(node.chat(c)) } }
        if (node.foreign > 0) ui.put(list, ui.text("Auzite și ${node.foreign} pachete ale unor canale sau noduri pentru care nodul tău nu are cheia.", 13f), 0) } }
    private fun mapTab(body: LinearLayout): () -> Unit {
        val h = a.resources.configuration.screenHeightDp * 100 / AppTheme.scale; val m = AprsMapView(a, { p -> if (!p.own) { peer = p.key.toInt(); show() } }, mapPrefs.getBoolean("mapOnline", false), 1000); map = m
        val f = MapFrame(a, ui, m, "Verde: noduri • Albastru: eu", "Hartă Meshtastic", false, { mapPrefs.edit().putBoolean("mapOnline", true).apply() }) { b -> m.centerOwn(); locate({ b.busy = true }) { new, why -> refresh(); m.centerOwn(); if (new || why != null) b.busy = false } }
        body.addView(f.view, LinearLayout.LayoutParams(-1, ui.dp((h - 400).coerceIn(280, 900))).apply { bottomMargin = ui.dp(8) }); val note = ui.text("", 13f); ui.put(body, note, 4); ui.put(body, ui.text("© OpenStreetMap contributors", 12f), 0)
        return { val now = System.currentTimeMillis(); val l = node.peers.values.filter { it.num != node.me }.mapNotNull { p -> place(p)?.let { AprsMapPoint("${p.num}", p.title, it, "IS", p.heard.coerceAtMost(now)) } }; m.setPoints(l + listOfNotNull(myPlace()?.let { AprsMapPoint("own", "Eu", it, "", now, true) })); note.text = "${l.size} noduri și-au trimis poziția. Multe sunt rotunjite intenționat." }
    }
    private fun locate(start: () -> Unit = {}, done: (Boolean, String?) -> Unit) = ask(LOCATION, StationLocator.permissions, false) { start(); locator?.stop(); locator = StationLocator(a, { l, new -> if (active) { here = l; done(new, null) } }, { if (active) { form.toast(it); done(false, it) } }).also { it.start(true) } }
    private fun sharePlace() { node.refusal()?.let { form.toast(it); return }; val l = here; if (l == null || System.currentTimeMillis() - l.time > 120_000) { form.toast("Iau poziția din GPS…"); var asked = false; locate { new, _ -> if (new && !asked) { asked = true; sharePlace() } }; return }
        val cs = node.channels.values.toList(); if (cs.isEmpty()) return; val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }; var c = cs[0]; var bits = MtFacts.precisions[1].first
        ui.labeled(box, "Pe canalul", form.spinner(cs.map(node::title), 0) { c = cs[it] }); ui.labeled(box, "Cât de exactă", form.spinner(MtFacts.precisions.map { it.second }, 1) { bits = MtFacts.precisions[it].first })
        ui.put(box, ui.text("O vede oricine poate citi canalul și poate ajunge pe hărți publice. Se emite o singură dată, acum.", 13f), 0); val n = node
        AlertDialog.Builder(a).setTitle("Trimiți poziția prin radio?").setView(box).setNegativeButton("Renunță", null).setPositiveButton("Trimite") { _, _ -> if (active && n === node) form.toast(n.position(c, l.latitude, l.longitude, bits) ?: "Poziția a fost dată nodului") }.show() }

    private fun peerPage(n: Int) { val p = node.peer(n); header(p.title, p.id); val c = ui.card(content, "Ce știu despre el"); val facts = ui.col(); ui.put(c, facts, 4)
        if (p.silent) ui.put(c, ui.text("Nodul anunță că nu citește mesaje.", 14f, true), 4) else ui.put(c, ui.button("Trimite mesaj", ButtonKind.PRIMARY) { go(node.chat(n)) }.apply { tag = "mt:write" }, 0)
        refresh = { facts.removeAllViews(); val now = System.currentTimeMillis(); views.fact(facts, "Ultima dată", heard(p, now)); views.fact(facts, "Drum", hops(p)); views.fact(facts, "Baterie", if (p.battery in 1..100) "${p.battery}%" else if (p.battery > 100) "alimentat" else ""); views.fact(facts, "Senzori", p.env); place(p)?.let { x -> views.fact(facts, "Față de tine", myPlace()?.let { AprsGeo.relation(it, x) }.orEmpty()) }; views.fact(facts, "Mesaje directe", if (p.key) "criptate numai pentru el" else "pe cheia canalului: le pot citi și ceilalți de pe canal") }; refresh() }
    private fun chatPage(id: String) {
        val channel = id[0] == 'c'; header(node.title(id), if (channel) "Canal" else node.peer(id.drop(2).toInt()).let { hops(it) + if (it.key) " · criptat numai pentru el" else " · pe cheia canalului" })
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; tag = "mt:bubbles" }; ui.put(content, list, 4)
        ui.put(content, ui.button("Șterge conversația", ButtonKind.NORMAL) { AlertDialog.Builder(a).setTitle("Ștergi conversația?").setMessage("Se șterge numai din telefon și nu se poate recupera.").setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> if (active) { hub.forget(id); chat = null; show() } }.show() }.apply { tag = "mt:forget" }, 0)
        val input = form.field(lines = 1).apply { hint = "Scrie un mesaj"; tag = "mt:input"; background = ui.shape(ui.surface2, 18); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10)); textSize = 16f * AppTheme.scale / 100f }
        val send = ui.button("Trimite", ButtonKind.PRIMARY) { val t = input.text.toString(); if (t.isBlank()) form.toast("Scrie un mesaj") else transmit("Mesaj către ${node.title(id)}:\n$t") { node.say(id, t)?.let(form::toast) ?: input.setText("") } }.apply { tag = "mt:send" }
        val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }; r.addView(input, LinearLayout.LayoutParams(0, -2, 1f)); r.addView(send, LinearLayout.LayoutParams(-2, -2)); footer.addView(r, LinearLayout.LayoutParams(-1, -2)); footer.visibility = View.VISIBLE
        var seen = -1; val clock = java.text.SimpleDateFormat("dd.MM HH:mm", Locale.ROOT)
        refresh = { list.removeAllViews(); val l = node.chats[id].orEmpty(); if (l.isEmpty()) ui.put(list, ui.text("Nicio discuție încă.", 14f))
            l.forEach { m -> val b = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = ui.shape(if (m.mine) ui.accentSoft else ui.surface, 16, if (m.mine) null else ui.stroke); setPadding(ui.dp(13), ui.dp(9), ui.dp(13), ui.dp(8)) }
                if (!m.mine && channel) b.addView(ui.text(node.peer(m.who).title, 13f, true).apply { setTextColor(ui.accent) }); b.addView(ui.text(m.text, 16f).apply { setTextColor(ui.fg); setTextIsSelectable(true) })
                b.addView(ui.text(clock.format(java.util.Date(m.at)) + " • " + if (m.mine) when (m.state) { MtMsg.WAITING -> "se trimite…"; MtMsg.SENT -> "în nod, aștept confirmarea"; MtMsg.RELAYED -> if (channel) "preluat de rețea ✓" else "preluat de rețea, nu încă de el"; MtMsg.DELIVERED -> "primit ✓"; else -> "netrimis: ${m.why}" } else listOfNotNull(m.hops?.let { if (it == 0) "direct" else "$it salturi" }, m.snr?.let { "SNR ${AprsFacts.number(it.toDouble())} dB" }).joinToString(" • "), 11f).apply { if (m.state == MtMsg.FAILED) setTextColor(AppTheme.palette.danger) })
                list.addView(b, LinearLayout.LayoutParams(-2, -2).apply { gravity = if (m.mine) Gravity.END else Gravity.START; bottomMargin = ui.dp(8); if (m.mine) leftMargin = ui.dp(44) else rightMargin = ui.dp(44) }) }
            if (l.size != seen) { seen = l.size; val s = root.parent as? ScrollView; s?.post { s.scrollTo(0, root.height) } } }; refresh()
    }
}
