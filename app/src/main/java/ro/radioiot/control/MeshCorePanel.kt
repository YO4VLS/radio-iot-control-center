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
import android.net.Uri
import android.os.*
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

/** Companion for MeshCore nodes: conversations, contacts, channels, map, position of the phone and node settings.
 * Connecting only reads. Anything transmitted by radio or written to the node starts from the owner's tap. */
@SuppressLint("MissingPermission")
class MeshCorePanel(private val a: Activity, private val root: LinearLayout, private val footer: LinearLayout) {
    companion object { const val PERMISSION = 7951; const val LOCATION = 7952; private const val USB = 7958 }
    private val ui = PanelUi(a); private val views = ScanViews(a, ui); private val form = PanelForm(a, ui); private val main = Handler(Looper.getMainLooper()); private var active = true
    private val prefs = a.getSharedPreferences("meshcore", 0); private val mapPrefs = a.getSharedPreferences("aprs_settings", 0)
    private val scroll get() = root.parent as? ScrollView

    private inner class Slot(val index: Int) {
        var link: MeshLink? = null; private val started get() = "nodul ${index + 1}, ${listOf("Bluetooth", "USB", "TCP")[way]}: "
        /** Every change of state is logged; the address of the node is not. */
        var status = "Neconectat"; set(v) { if (v != field) { field = v; report(v) } }
        private var began = 0L
        fun report(s: String) { if (AppLog.soundsLikeFailure(s) || s.startsWith("Fără răspuns") || s.startsWith("Asociere") || s.startsWith("Dispozitivul nu")) AppLog.problem("MESHCORE", started + s) else AppLog.note("MESHCORE", started + s) }
        fun took() = if (began == 0L) "" else " în ${(SystemClock.elapsedRealtime() - began) / 100 / 10.0} s"
        var where = ""; var consent = false; var loaded = false; var generation = 0; var every = 0; var lastSent: Location? = null
        var node = fresh()
        private fun fresh(): MeshNode { val g = ++generation; return MeshNode(System::currentTimeMillis, { b -> if (g == generation) link?.send(b) }) { if (g == generation) changed(this@Slot) }.also { it.trace = { s -> if (g == generation) report(s) } } }
        fun drop(why: String = "Neconectat") { store(this); link?.close(); link = null; node.closed(); generation++; node = fresh(); loaded = false; consent = false; every = 0; lastSent = null; where = ""; status = why }
        fun connect(place: String, make: (MeshEvents) -> MeshLink) {
            drop(); where = place; began = SystemClock.elapsedRealtime(); status = "Mă conectez…"; val g = generation
            link = make(MeshEvents({ status = "Verific nodul…"; node.begin(); show() }, { node.frame(it) }, { status = it; changed(this) }, { if (g == generation) { drop(it); page = Page.CONNECT; show() } }))
            main.postDelayed({ if (g == generation && link != null && !node.ready) { drop("Nodul nu a răspuns. Poate nu este MeshCore Companion sau PIN-ul nu a fost confirmat."); show() } }, 60_000)
            show()
        }
    }
    private enum class Page { CONNECT, MAIN, CHAT, CONTACT, POSITION, SETTINGS }
    private val slots = listOf(Slot(0), Slot(1)); private var slot = slots[0]; private val node get() = slot.node
    private var page = Page.CONNECT; private var tab = 0; private var target = ""; private var refresh: () -> Unit = {}; private var dirty = false
    private var way = prefs.getInt("way", 0).coerceIn(0, 2); private var query = ""; private var kind = 0
    private val found = linkedMapOf<String, Pair<BluetoothDevice, Int>>(); private var scan: ScanCallback? = null; private var scanner: BluetoothLeScanner? = null; private var scanNote = ""
    private var map: AprsMapView? = null; private var here: Location? = null; private var locator: StationLocator? = null; private var pending: (() -> Unit)? = null; private var usbPending: (() -> Unit)? = null
    private val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val usbAction = a.packageName + ".MESHCORE_USB"
    private val usbReceiver = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (i?.action == usbAction) { val f = usbPending; usbPending = null; if (active) f?.invoke() } } }
    private val ticker = object : Runnable { override fun run() { if (!active) return; slots.forEach { s -> s.node.tick(); if (s.node.ready && !s.loaded) opened(s) }; main.postDelayed(this, 1000) } }
    private val saver = Runnable { slots.forEach(::store) }

    fun render() {
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(usbReceiver, IntentFilter(usbAction), Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(usbReceiver, IntentFilter(usbAction))
        ui.put(root, content, 0); show(); main.post(ticker)
    }
    /** The link stays up during a short visit to another application; the automatic position does not. */
    fun pause() { stopScan(); locator?.stop(); main.removeCallbacks(walker); slots.forEach(::store) }
    fun resume() { if (active && slots.any { it.every > 0 }) { main.removeCallbacks(walker); main.post(walker) } }
    fun close() { if (!active) return; stopScan(); locator?.stop(); slots.forEach { it.drop() }; active = false; map?.close(); map = null; usbPending = null; runCatching { a.unregisterReceiver(usbReceiver) }; main.removeCallbacksAndMessages(null) }
    /** One step back inside the companion; false when there is none. */
    fun back(): Boolean = when (page) { Page.CONNECT -> if (node.ready) { page = Page.MAIN; show(); true } else false; Page.MAIN -> false; else -> { page = Page.MAIN; show(); true } }
    fun permissionResult(code: Int) {
        if (!active || code != PERMISSION && code != LOCATION) return; val f = pending; pending = null
        val need = if (code == PERMISSION) blePermissions else StationLocator.permissions
        if (if (code == PERMISSION) need.all(::granted) else need.any(::granted)) ui.action("MeshCore") { f?.invoke() } else form.toast("Permisiunea nu a fost acordată")
    }
    private fun granted(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private val blePermissions get() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun ask(code: Int, p: Array<String>, all: Boolean, f: () -> Unit) { if (if (all) p.all(::granted) else p.any(::granted)) f() else { pending = f; a.requestPermissions(p, code) } }

    // ---- state ----
    private fun changed(s: Slot) { if (!active) return; if (s.node.chats.isNotEmpty()) { main.removeCallbacks(saver); main.postDelayed(saver, 3000) }; if (s === slot && !dirty) { dirty = true; main.postDelayed({ dirty = false; if (active) refresh() }, 250) } }
    private fun opened(s: Slot) { s.loaded = true; s.status = "Conectat"; s.node.device?.let { d -> s.report("răspuns${s.took()}: ${d.model}, firmware ${d.version}, protocol ${d.protocol}") }; val f = file(s); if (f != null && f.exists()) runCatching { s.node.restore(f.readText()) }.onFailure { s.node.note("Istoricul nu a putut fi citit") }
        prefs.edit().putString("last", s.where).apply(); if (s === slot && page == Page.CONNECT) { page = Page.MAIN; tab = 0 }; show() }
    private fun file(s: Slot) = s.node.self?.let { File(a.filesDir, "meshcore-${it.key.take(12)}.json") }
    private fun store(s: Slot) { if (!s.loaded) return; val f = file(s) ?: return; runCatching { if (s.node.chats.isEmpty()) f.delete() else { val t = File(f.path + ".new"); t.writeText(s.node.save()); check(t.renameTo(f)) } } }
    private fun go(p: Page, t: String = target) { page = p; target = t; show() }
    private fun result(ok: String): (String?) -> Unit = { why -> if (active) form.toast(why ?: ok) }
    /** Radio transmission: asked every time until the owner chooses otherwise for this connection. */
    private fun transmit(what: String, op: () -> Unit) {
        if (!node.ready) { form.toast("Conectează întâi nodul"); return }; if (slot.consent) { op(); return }
        val s = slot; val keep = CheckBox(a).apply { text = "Nu mai întreba cât sunt conectat la acest nod"; setTextColor(ui.fg); setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8)) }
        AlertDialog.Builder(a).setTitle("Transmiți prin radio?").setMessage("$what\n\nNodul emite pe ${mhz()} MHz, cu parametrii lui actuali.").setView(keep).setNegativeButton("Renunță", null).setPositiveButton("Transmite") { _, _ -> if (s.node.ready && s === slot) { s.consent = keep.isChecked; ui.action("MeshCore", op) } }.show()
    }
    private fun mhz() = AprsFacts.number((node.self?.freqKhz ?: 0) / 1000.0, 3)

    // ---- pages ----
    private fun show() {
        if (!active) return; map?.close(); map = null; content.removeAllViews(); footer.removeAllViews(); footer.visibility = View.GONE; refresh = {}; slots.forEach { it.node.open = null }
        if (page != Page.CONNECT && !node.ready) page = Page.CONNECT
        when (page) { Page.CONNECT -> connectPage(); Page.MAIN -> mainPage(); Page.CHAT -> chatPage(); Page.CONTACT -> contactPage(); Page.POSITION -> positionPage(); Page.SETTINGS -> settingsPage() }
        if (page != Page.CHAT) scroll?.scrollTo(0, 0)
    }
    private fun header(title: String, sub: String): TextView {
        val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        r.addView(ui.button("‹", ButtonKind.NORMAL) { back() }.apply { textSize = 22f; contentDescription = "Înapoi"; tag = "mesh:back" }, LinearLayout.LayoutParams(ui.dp(52), -2).apply { marginEnd = ui.dp(8) })
        val t = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; t.addView(ui.text(title, 20f, true)); val s = ui.text(sub, 13f); t.addView(s); r.addView(t, LinearLayout.LayoutParams(0, -2, 1f)); ui.put(content, r, 10); return s
    }
    private fun slotRow() = ui.rows(content, slots.map { s -> ui.chip("Nodul ${s.index + 1}: " + (s.node.self?.name ?: if (s.link != null) "se conectează" else "liber"), s === slot) { slot = s; page = if (s.node.ready) Page.MAIN else Page.CONNECT; show() }.apply { maxLines = 2; tag = "mesh:slot:${s.index}" } }, 2, 8)

    private fun connectPage() {
        ui.put(content, ui.text("MeshCore Companion", 26f, true), 4); ui.put(content, ui.text("Conectează telefonul la nodul tău LoRa. Conectarea doar citește; nu schimbă nimic în nod.", 14f), 10); slotRow()
        val c = ui.card(content, "Cum este legat nodul?")
        ui.rows(c, listOf("Bluetooth", "Cablu USB", "Rețea (TCP)").mapIndexed { i, n -> ui.chip(n, i == way) { stopScan(); way = i; prefs.edit().putInt("way", i).apply(); show() }.apply { tag = "mesh:link:$i" } }, 3, 8)
        val status = ui.text("Stare: ${slot.status}", 14f, true).apply { tag = "mesh:status" }; ui.put(c, status, 8)
        if (slot.link != null) ui.put(c, ui.button("Renunță la conectare", ButtonKind.DANGER) { slot.drop(); show() })
        val list = ui.col()
        when (way) {
            0 -> { ui.put(c, ui.button("Caută noduri Bluetooth", ButtonKind.PRIMARY) { ask(PERMISSION, blePermissions, true) { startScan() } }.apply { tag = "mesh:scan" })
                val note = ui.text(scanNote, 13f); ui.put(c, note, 6); ui.put(c, list, 0)
                refresh = { status.text = "Stare: ${slot.status}"; note.text = scanNote; list.removeAllViews()
                    found.values.sortedByDescending { it.second }.forEach { (d, rssi) -> val card = CardLayout(a).apply { background = ui.shape(ui.surface2, 14) }; ui.put(list, card, 8)
                        val level = if (rssi > -65) 4 else if (rssi > -78) 3 else if (rssi > -90) 2 else 1
                        views.row(card, "mesh", runCatching { d.name }.getOrNull() ?: "Nod fără nume", "Apasă pentru conectare", d.address, views.signal(level, "$rssi dBm"), false) { connectBle(d) } } }
                refresh()
                ui.put(c, ui.text("Lista arată dispozitivele cu serviciul Nordic UART, folosit și de MeshCore. Aplicația verifică nodul după conectare. Dacă Android cere un PIN, îl găsești pe ecranul nodului sau este cel ales la instalare.", 12f), 0) }
            1 -> { val m = a.getSystemService(UsbManager::class.java); val devices = m?.deviceList?.values?.filter(UsbBinaryPort::supported).orEmpty()
                if (devices.isEmpty()) ui.put(c, ui.text("Niciun dispozitiv serial USB. Firmware-ul nodului trebuie să fie varianta „USB companion”.", 14f))
                devices.forEach { d -> ui.put(c, ui.button("Conectează " + (d.productName ?: "USB") + String.format(Locale.US, " (%04X:%04X)", d.vendorId, d.productId), ButtonKind.PRIMARY) { connectUsb(m!!, d) }) }
                ui.put(c, ui.button("Reîmprospătează lista") { show() }); refresh = { status.text = "Stare: ${slot.status}" } }
            else -> { val host = form.field(prefs.getString("host", "").orEmpty()); val port = form.field(prefs.getString("port", "5000").orEmpty(), number = true)
                ui.labeled(c, "Adresa IP sau numele nodului", host, "Pentru noduri cu firmware „WiFi companion” sau pentru un server meshcore-proxy din rețeaua ta."); ui.labeled(c, "Port", port, "5000 este portul obișnuit al firmware-ului WiFi. Legătura nu este criptată: folosește doar rețeaua ta sau un VPN.")
                ui.put(c, ui.button("Conectează", ButtonKind.PRIMARY) { val h = host.text.toString().trim(); val p = port.text.toString().toIntOrNull(); if (h.isBlank() || p == null || p !in 1..65535) form.toast("Scrie adresa și un port între 1 și 65535") else {
                    prefs.edit().putString("host", h).putString("port", "$p").apply()
                    slot.connect("$h:$p") { ev -> MeshWireLink(setOf(0x3c, 0x3e), { val s = Socket(); try { s.connect(InetSocketAddress(h, p), 5000); s.soTimeout = 200; CompanionTcp(s) } catch (e: Exception) { s.close(); throw e } }, ev) } } })
                refresh = { status.text = "Stare: ${slot.status}" } }
        }
    }
    private fun connectBle(d: BluetoothDevice) { stopScan(); if (slots.any { it !== slot && it.where == d.address }) { form.toast("Nodul este deja conectat în cealaltă poziție"); return }; slot.connect(d.address) { MeshBleLink(a, d, it) } }
    private fun connectUsb(m: UsbManager, d: UsbDevice) {
        if (slots.any { it !== slot && it.where == d.deviceName }) { form.toast("Dispozitivul USB este deja folosit"); return }
        fun open() { if (!m.hasPermission(d)) form.toast("Accesul la USB nu a fost permis") else slot.connect(d.deviceName) { ev -> MeshWireLink(setOf(0x3e), { CompanionUsb(UsbBinaryPort.open(m, d, 115200)) }, ev) } }
        if (m.hasPermission(d)) open() else { usbPending = ::open; m.requestPermission(d, PendingIntent.getBroadcast(a, USB, Intent(usbAction).setPackage(a.packageName), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))) }
    }
    private fun stopScan() { scan?.let { runCatching { scanner?.stopScan(it) } }; scan = null; scanner = null }
    private fun startScan() {
        stopScan(); found.clear(); scanner = a.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: run { scanNote = "Pornește Bluetooth"; refresh(); return }
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) { main.post { if (active && scan === this) { found[r.device.address] = r.device to r.rssi; scanNote = "Caut… ${found.size} găsite"; if (!dirty) { dirty = true; main.postDelayed({ dirty = false; if (active) refresh() }, 500) } } } }
            override fun onScanFailed(code: Int) { main.post { if (active) { scanNote = "Căutarea a eșuat (cod $code)"; AppLog.problem("MESHCORE", scanNote); refresh() } } }
        }
        scan = cb; scanNote = "Caut…"; refresh()
        scanner?.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(MeshBleLink.SERVICE)).build()), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        main.postDelayed({ if (scan === cb) { stopScan(); scanNote = if (found.isEmpty()) "Niciun nod găsit. Verifică dacă nu este deja conectat la alt telefon." else "${found.size} găsite. Alege nodul tău."; refresh() } }, 15_000)
    }

    private fun mainPage() {
        if (slots.count { it.link != null } > 1 || slots.any { it !== slot && it.link != null }) slotRow()
        val head = CardLayout(a).apply { background = ui.shape(ui.surface, 20, ui.stroke); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(10)) }; ui.put(content, head, 10)
        val line = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(ModuleIcon(a, "mesh", ui.accent).apply { background = ui.shape(ui.accentSoft, 12); setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9)) }, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)).apply { marginEnd = ui.dp(12) })
        val names = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; val title = ui.text("", 18f, true).apply { tag = "mesh:name" }; val sub = ui.text("", 12f); names.addView(title); names.addView(sub); line.addView(names, LinearLayout.LayoutParams(0, -2, 1f)); ui.put(head, line, 8)
        ui.rows(head, listOf(ui.button("Anunță-mă", ButtonKind.NORMAL) { advert() }.apply { tag = "mesh:advert" }, ui.button("Locația mea", ButtonKind.NORMAL) { go(Page.POSITION) }.apply { tag = "mesh:position" }, ui.button("Setări", ButtonKind.NORMAL) { go(Page.SETTINGS) }.apply { tag = "mesh:settings" }), 3, 0)
        val tabs = ArrayList<Button>(); listOf("Mesaje", "Contacte", "Canale", "Hartă").forEachIndexed { i, n -> tabs += ui.chip(n, i == tab) { tab = i; query = ""; show() }.apply { tag = "mesh:tab:$i"; textSize = 13f * AppTheme.scale / 100f; setPadding(0, paddingTop, 0, paddingBottom); maxLines = 1 } }
        ui.rows(content, tabs, 4, 8)
        val body = ui.col()
        val fill: () -> Unit = when (tab) { 0 -> chats(body); 1 -> contacts(body); 2 -> channelsTab(body); else -> mapTab(body) }
        ui.put(content, body, 0)
        refresh = { val s = node.self; title.text = s?.name.orEmpty().ifBlank { "Nod fără nume" }
            sub.text = listOfNotNull(node.batteryMv.takeIf { it > 0 }?.let { "baterie ≈${MeshFrames.battery(it)}%" }, mhz() + " MHz", if (node.loading) "se încarcă…" else null).joinToString(" • ")
            val n = node.unread.values.sum(); tabs[0].text = if (n > 0) "Mesaje ($n)" else "Mesaje"; fill() }
        refresh()
    }
    private fun advert() = AlertDialog.Builder(a).setTitle("Anunță-mă în rețea").setItems(arrayOf("Local — doar nodurile care mă aud direct", "În toată rețeaua — retransmis de repetoare")) { _, i ->
        transmit("Un anunț cu numele nodului" + (if ((node.self?.sharesPosition ?: 0) != 0 && node.self?.placed == true) " și cu poziția salvată în el" else "") + (if (i == 1) ", repetat în toată rețeaua" else "") + ".") { node.change(MeshFrames.advert(i == 1), result("Anunț trimis")) } }.show()

    private fun row(parent: LinearLayout, icon: String, title: String, kind: String, facts: String, right: String, bold: Boolean, tap: () -> Unit) {
        val card = CardLayout(a).apply { background = ui.shape(ui.surface, 14, ui.stroke) }; ui.put(parent, card, 6)
        views.row(card, icon, title, kind, facts, ui.text(right, 12f, bold).apply { gravity = Gravity.END; if (bold) setTextColor(ui.accent) }, false, tap)
    }
    private fun chats(body: LinearLayout): () -> Unit {
        val list = ui.col(); ui.put(body, ui.button("Conversație nouă", ButtonKind.PRIMARY) { val people = node.contacts.values.filter { it.type != 2 && it.key !in node.discovered }.sortedBy { it.name.lowercase() }; val items = node.channels.values.map { "Canal: ${it.name}" to node.chatId(it) } + people.map { it.name to node.chatId(it.key) }
            if (items.isEmpty()) form.toast("Nodul nu are încă niciun contact sau canal") else AlertDialog.Builder(a).setTitle("Cu cine vorbești?").setItems(items.map { it.first }.toTypedArray()) { _, i -> go(Page.CHAT, items[i].second) }.show() }.apply { tag = "mesh:new" }, 8); ui.put(body, list, 0)
        return { list.removeAllViews(); val now = System.currentTimeMillis()
            if (node.chats.isEmpty()) ui.put(list, ui.text("Niciun mesaj încă. Mesajele primite de nod apar aici singure.", 14f))
            node.chats.entries.sortedByDescending { it.value.lastOrNull()?.at ?: 0 }.forEach { (id, m) -> val last = m.lastOrNull(); val n = node.unread[id] ?: 0
                row(list, if (id.startsWith("h:")) "network" else "phone", node.title(id), last?.let { (if (it.mine) "Tu: " else if (it.who.isBlank()) "" else it.who + ": ") + it.text }.orEmpty(), "", last?.let { AprsGeo.age(it.at, now) }.orEmpty() + if (n > 0) "\n$n noi" else "", n > 0) { go(Page.CHAT, id) } } }
    }
    private fun kindName(t: Int) = when (t) { 1 -> "Persoană"; 2 -> "Repetor"; 3 -> "Cameră de discuții"; 4 -> "Senzor"; else -> "Nod" }
    private fun placeOf(c: MeshCoreProtocol.Contact) = if (c.latitude == 0.0 && c.longitude == 0.0 || c.latitude !in -90.0..90.0 || c.longitude !in -180.0..180.0) null else AprsPosition(c.latitude, c.longitude, '/', when (c.type) { 2 -> 'r'; 3 -> 'I'; 4 -> '_'; else -> '[' })
    private fun myPlace() = here?.let { AprsPosition(it.latitude, it.longitude, '/', '[') } ?: node.self?.takeIf { it.placed }?.let { AprsPosition(it.lat, it.lon, '/', '[') }
    private fun heard(c: MeshCoreProtocol.Contact, now: Long) = (c.last * 1000).takeIf { it in 1_600_000_000_000L..now + 600_000 }?.let { "auzit acum " + AprsGeo.age(it, now) }?.replace("acum acum", "chiar acum") ?: "ora anunțului necunoscută"
    private fun hops(h: Int) = when { h < 0 -> "drum necunoscut"; h == 0 -> "direct"; h == 1 -> "prin 1 repetor"; else -> "prin $h repetoare" }
    private fun contacts(body: LinearLayout): () -> Unit {
        val list = ui.col(); lateinit var fill: () -> Unit
        ui.put(body, form.field(query) { if (query != it) { query = it; fill() } }.apply { hint = "Caută un nume"; tag = "mesh:search" }, 6)
        val chips = ArrayList<Button>(); listOf("Toate", "Persoane", "Repetoare", "Altele").forEachIndexed { i, n -> chips += ui.chip(n, i == kind) { kind = i; chips.forEachIndexed { k, b -> ui.mark(b, k == i) }; fill() }.apply { textSize = 12f * AppTheme.scale / 100f; setPadding(0, paddingTop, 0, paddingBottom); maxLines = 1 } }
        ui.rows(body, chips, 4, 6); ui.put(body, list, 0)
        fill = { list.removeAllViews(); val now = System.currentTimeMillis(); val me = myPlace()
            val l = node.contacts.values.filter { (kind == 0 || (if (kind == 3) it.type !in 1..2 else it.type == kind)) && it.name.contains(query.trim(), true) }.sortedByDescending { it.last.takeIf { t -> t * 1000 <= now + 600_000 } ?: 0 }
            ui.put(list, ui.text("${l.size} din ${node.contacts.size} contacte", 12f), 4)
            l.take(150).forEach { c -> row(list, when (c.type) { 2 -> "router"; 3 -> "server"; 4 -> "wave"; else -> "phone" }, c.name.ifBlank { c.key.take(8) }, kindName(c.type) + if (c.key in node.discovered) " • nesalvat în nod" else "", listOfNotNull(heard(c, now), if (c.type != 0) hops(c.hops) else null).joinToString(" • "), placeOf(c)?.let { p -> me?.let { AprsGeo.relation(it, p).substringBefore(" (") } }.orEmpty(), false) { go(Page.CONTACT, c.key) } }
            if (l.size > 150) ui.put(list, ui.text("Sunt afișate primele 150. Caută după nume pentru restul.", 12f)) }
        return fill
    }
    private fun channelsTab(body: LinearLayout): () -> Unit {
        val list = ui.col(); ui.put(body, list, 0)
        ui.put(body, ui.button("Adaugă canal cu temă (#nume)", ButtonKind.NORMAL) { addChannel(true) }.apply { tag = "mesh:channel:topic" }, 4); ui.put(body, ui.button("Adaugă sau creează canal privat", ButtonKind.NORMAL) { addChannel(false) })
        ui.put(body, ui.text("Canalul Public și canalele # pot fi citite de oricine le știe numele. Un canal privat este citit numai de cei care au cheia lui.", 12f), 0)
        return { list.removeAllViews(); if (node.channels.isEmpty()) ui.put(list, ui.text(if (node.loading) "Citesc canalele…" else "Niciun canal", 14f))
            node.channels.values.forEach { c -> val id = node.chatId(c); val pub = c.secret == "8b3387e9c5cdea6ac9e5edbaa115cd72" || c.name.startsWith("#") && c.secret == MeshCoreProtocol.hex(MeshFrames.hashtag(c.name)); val n = node.unread[id] ?: 0
                row(list, "network", c.name, if (pub) "Public: oricine îl poate citi" else "Privat: numai cu cheia lui", "", if (n > 0) "$n noi" else "", n > 0) { AlertDialog.Builder(a).setTitle(c.name).setItems(arrayOf("Deschide conversația", "Copiază cheia, ca să o dai altcuiva", "Șterge canalul din nod")) { _, i -> when (i) { 0 -> go(Page.CHAT, id); 1 -> copy("Cheia canalului", c.secret); else -> confirm("Ștergi canalul ${c.name} din nod?", "Nu vei mai primi mesajele lui. Conversația salvată în telefon rămâne.") { node.change(MeshFrames.setChannel(c.index, "", ByteArray(16))) { why -> result("Canal șters")(why); node.loadChannels() } } } }.show() } } }
    }
    private fun addChannel(topic: Boolean) {
        val free = (0 until (node.device?.channels ?: 8)).firstOrNull { it !in node.channels }; if (free == null) { form.toast("Nodul nu mai are loc pentru canale"); return }
        val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }; val name = form.field(); ui.labeled(box, if (topic) "Tema, de exemplu romania" else "Numele canalului", name)
        val key = form.field(); if (!topic) ui.labeled(box, "Cheia primită (32 de caractere 0–9, a–f); goală = creez una nouă", key)
        AlertDialog.Builder(a).setTitle(if (topic) "Canal cu temă" else "Canal privat").setView(box).setNegativeButton("Renunță", null).setPositiveButton("Adaugă") { _, _ ->
            runCatching { val n = if (topic) MeshFrames.topic(name.text.toString()) else name.text.toString().trim().also { require(it.isNotBlank() && !it.startsWith("#")) { "Scrie un nume care nu începe cu #" } }
                require(node.channels.values.none { it.name == n }) { "Canalul există deja" }; val k = key.text.toString().trim().lowercase()
                val secret = if (topic) MeshFrames.hashtag(n) else if (k.isEmpty()) ByteArray(16).also { java.security.SecureRandom().nextBytes(it) } else { require(k.matches(Regex("[0-9a-f]{32}"))) { "Cheia are 32 de caractere: cifre și litere de la a la f" }; MeshFrames.bytes(k) }
                node.change(MeshFrames.setChannel(free, n, secret)) { why -> result("Canal adăugat")(why); node.loadChannels() } }.onFailure { form.toast(it.message ?: "Canal greșit") } }.show()
    }
    private fun mapTab(body: LinearLayout): () -> Unit {
        val screen = a.resources.configuration.screenHeightDp * 100 / AppTheme.scale
        val m = AprsMapView(a, { p -> if (p.own) form.toast("Poziția ta • ${p.source}") else go(Page.CONTACT, p.key) }, mapPrefs.getBoolean("mapOnline", false), 1000); map = m
        val f = MapFrame(a, ui, m, "Portocaliu: repetoare • Verde: restul • Albastru: eu", "Hartă MeshCore", false, { mapPrefs.edit().putBoolean("mapOnline", true).apply() }) { b -> m.centerOwn(); locate({ b.busy = true }) { new, why -> refresh(); m.centerOwn(); if (new || why != null) b.busy = false } }
        body.addView(f.view, LinearLayout.LayoutParams(-1, ui.dp((screen - 400).coerceIn(280, 900))).apply { bottomMargin = ui.dp(8) }); val note = ui.text("", 13f); ui.put(body, note)
        ui.put(body, ui.text("© OpenStreetMap contributors", 12f).apply { setTextColor(ui.accent); setOnClickListener { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright"))) } } }, 0)
        return { val now = System.currentTimeMillis(); val l = node.contacts.values.mapNotNull { c -> placeOf(c)?.let { AprsMapPoint(c.key, c.name, it, if (c.type == 2) "RF" else "IS", (c.last * 1000).coerceAtMost(now)) } }
            m.setPoints(l + listOfNotNull(myPlace()?.let { AprsMapPoint("own", "Eu", it, if (here != null) "GPS telefon" else "salvată în nod", now, true) })); note.text = "${l.size} din ${node.contacts.size} contacte și-au anunțat poziția" }
    }

    private fun chatPage() {
        val id = target; node.open = id; val channel = id.startsWith("h:"); val c = node.contact(id)
        val sub = header(node.title(id), if (channel) "Canal" else c?.let { kindName(it.type) + " • " + hops(it.hops) }.orEmpty())
        if (c?.type == 3) ui.put(content, ui.text("Camerele cer autentificare cu parolă, care nu este încă în aplicație. Mesajele pot fi refuzate.", 13f).apply { setTextColor(AppTheme.palette.warn) })
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; tag = "mesh:bubbles" }; ui.put(content, list, 4)
        val input = form.field(lines = 1).apply { hint = "Scrie un mesaj"; tag = "mesh:input"; background = ui.shape(ui.surface2, 18); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10)); textSize = 16f * AppTheme.scale / 100f }
        val send = ui.button("Trimite", ButtonKind.PRIMARY) { val t = input.text.toString(); if (t.isBlank()) form.toast("Scrie un mesaj") else transmit("Mesaj către ${node.title(id)}:\n" + t.take(200)) { node.say(id, t)?.let(form::toast) ?: input.setText("") } }.apply { tag = "mesh:send" }
        val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        r.addView(ui.button("⌖", ButtonKind.NORMAL) { sharePlace(id) }.apply { textSize = 20f; contentDescription = "Trimite locația telefonului"; tag = "mesh:chat:place" }, LinearLayout.LayoutParams(ui.dp(52), -2)); r.addView(input, LinearLayout.LayoutParams(0, -2, 1f)); r.addView(send, LinearLayout.LayoutParams(-2, -2))
        footer.addView(r, LinearLayout.LayoutParams(-1, -2)); footer.visibility = View.VISIBLE
        var seen = -1; val clock = java.text.SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
        refresh = { if (page == Page.CHAT) { list.removeAllViews(); val l = node.chats[id].orEmpty(); sub.contentDescription = "${l.size} mesaje"
            if (l.isEmpty()) ui.put(list, ui.text("Nicio discuție încă.", 14f))
            l.forEach { m -> val b = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = ui.shape(if (m.mine) ui.accentSoft else ui.surface, 16, if (m.mine) null else ui.stroke); setPadding(ui.dp(13), ui.dp(9), ui.dp(13), ui.dp(8)) }
                if (!m.mine && m.who.isNotBlank()) b.addView(ui.text(m.who, 13f, true).apply { setTextColor(ui.accent) })
                b.addView(ui.text(m.text, 16f, true).apply { typeface = android.graphics.Typeface.DEFAULT; setTextIsSelectable(true) })
                b.addView(ui.text(clock.format(java.util.Date(m.at)) + " • " + if (m.mine) when (m.state) { MeshMsg.WAITING -> "se trimite…"; MeshMsg.DELIVERED -> "primit ✓"; MeshMsg.FAILED -> "netrimis"; MeshMsg.SILENT -> "emis, fără confirmare"; else -> if (channel) "emis" else "emis, aștept confirmarea" } else listOfNotNull(m.hops?.let(::hops) ?: "direct", m.snr?.let { "SNR ${AprsFacts.number(it)} dB" }).joinToString(" • "), 11f).apply { if (m.state == MeshMsg.FAILED) setTextColor(AppTheme.palette.danger) })
                MeshPlace.find(m.text)?.let { (x, y) -> b.addView(ui.button("Vezi pe hartă", ButtonKind.NORMAL) { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$x,$y?q=$x,$y"))) }.onFailure { form.toast("Aplicație de hărți absentă") } }) }
                list.addView(b, LinearLayout.LayoutParams(-2, -2).apply { gravity = if (m.mine) Gravity.END else Gravity.START; bottomMargin = ui.dp(8); if (m.mine) leftMargin = ui.dp(44) else rightMargin = ui.dp(44) }) }
            if (l.size != seen) { seen = l.size; val s = scroll; s?.post { s.scrollTo(0, root.height) } } } }
        refresh()
    }
    private fun contactPage() {
        val c = node.contacts[target]; if (c == null) { page = Page.MAIN; show(); return }
        header(c.name.ifBlank { "Fără nume" }, kindName(c.type)); val now = System.currentTimeMillis(); val p = placeOf(c); val saved = c.key !in node.discovered
        val card = ui.card(content, "Despre nod"); views.fact(card, "Ultimul anunț", heard(c, now)); views.fact(card, "Drum", hops(c.hops))
        if (p != null) { views.fact(card, "Poziție", String.format(Locale.US, "%.5f, %.5f", p.lat, p.lon)); myPlace()?.let { views.fact(card, "Față de mine", AprsGeo.relation(it, p)) } } else views.fact(card, "Poziție", "neanunțată")
        views.fact(card, "Cheie publică", c.key.take(8) + "…" + c.key.takeLast(8))
        val sensors = ui.col(); ui.put(card, sensors, 0)
        val act = ui.card(content, "Ce pot face")
        if (!saved) ui.put(act, ui.text("Nodul tău l-a auzit, dar nu l-a salvat, fiindcă adaugă contactele manual.", 13f))
        if (saved && c.type != 2) ui.put(act, ui.button("Scrie mesaj", ButtonKind.PRIMARY) { go(Page.CHAT, node.chatId(c.key)) })
        if (p != null) ui.put(act, ui.button("Arată în aplicația de hărți") { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode(c.name)})"))) }.onFailure { form.toast("Aplicație de hărți absentă") } })
        if (saved) { ui.put(act, ui.button("Cere starea senzorilor (telemetrie)") { transmit("O cerere de telemetrie către ${c.name}.") { node.change(MeshFrames.askTelemetry(c.key), result("Cerere trimisă. Răspunde numai dacă nodul îți permite.")) } })
            ui.put(act, ui.button("Uită drumul și caută altul") { confirm("Uiți drumul către ${c.name}?", "Următorul mesaj va căuta din nou drumul prin toată rețeaua.") { node.change(MeshFrames.resetPath(c.key), result("Drum șters")) } })
            ui.put(act, ui.button("Șterge contactul", ButtonKind.DANGER) { confirm("Ștergi ${c.name} din nod?", "Reapare când nodul îi aude din nou anunțul.") { node.change(MeshFrames.remove(c.key)) { why -> if (why == null) { node.contacts.remove(c.key); if (page == Page.CONTACT) back() }; result("Contact șters")(why) } } }) }
        ui.put(act, ui.button("Copiază cheia publică") { copy("Cheie publică", c.key) }, 0)
        refresh = { sensors.removeAllViews(); node.telemetry[c.key.take(12)]?.forEach { (n, v) -> views.fact(sensors, n, v) } }; refresh()
    }

    // ---- position of the phone ----
    private fun locate(start: () -> Unit = {}, done: (Boolean, String?) -> Unit) = ask(LOCATION, StationLocator.permissions, false) { start(); locator?.stop(); locator = StationLocator(a, { l, new -> if (active) { here = l; done(new, null) } }, { if (active) { form.toast(it); done(false, it) } }).also { it.start(true) } }
    private fun precision() = prefs.getInt("precision", 0).coerceIn(0, 2)
    private fun sharePlace(chat: String) {
        val l = here; if (l == null || System.currentTimeMillis() - l.time > 120_000) { form.toast("Iau poziția din GPS…"); var asked = false; locate { new, why -> if (new && !asked) { asked = true; sharePlace(chat) } }; return }
        val t = MeshPlace.text(l.latitude, l.longitude, precision())
        AlertDialog.Builder(a).setTitle("Trimiți locația ta?").setMessage("Către: ${node.title(chat)}\n$t\nPrecizie GPS: ±${l.accuracy.toInt()} m" + if (chat.startsWith("h:")) "\n\nO vede oricine poate citi canalul." else "").setNegativeButton("Renunță", null).setPositiveButton("Trimite") { _, _ -> node.say(chat, t)?.let(form::toast) }.show()
    }
    /** Writes the phone position into the node; the node includes it in its announcements. */
    private fun place(s: Slot, l: Location, then: (String?) -> Unit) { val p = precision(); val self = s.node.self ?: return; s.node.change(MeshFrames.setPosition(MeshPlace.round(l.latitude, p), MeshPlace.round(l.longitude, p))) { why ->
        if (why != null) then(why) else if (self.sharesPosition != 0) { s.lastSent = l; s.node.refreshSelf(); then(null) } else s.node.change(MeshFrames.sharePosition(self, true)) { w -> if (w == null) s.lastSent = l; s.node.refreshSelf(); then(w) } } }
    private fun positionPage() {
        header("Locația telefonului", "Pentru noduri fără GPS, cum este Heltec V3"); val s = slot
        val now = ui.card(content, "Ce știe rețeaua acum"); val state = ui.text("", 15f, true).apply { tag = "mesh:position:state" }; ui.put(now, state); val gps = ui.text("", 13f); ui.put(now, gps)
        ui.put(now, ui.button("Ia poziția din GPS", ButtonKind.NORMAL) { locate { _, _ -> refresh() } })
        ui.labeled(now, "Cât de exactă să fie poziția trimisă", form.spinner(MeshPlace.precisions, precision()) { prefs.edit().putInt("precision", it).apply() }, "Poziția anunțată este văzută de toți cei din rețea și poate ajunge pe hărți publice. Acasă, alege 100 m sau 1 km.")
        val once = ui.card(content, "Arată-mă pe harta rețelei"); ui.put(once, ui.text("Pune poziția telefonului în nod și trimite un anunț.", 14f))
        fun publish(flood: Boolean) { val l = here; if (l == null || System.currentTimeMillis() - l.time > 300_000) { var asked = false; form.toast("Iau poziția din GPS…"); locate { new, _ -> refresh(); if (new && !asked) { asked = true; publish(flood) } }; return }
            transmit("Poziția telefonului (${MeshPlace.precisions[precision()].lowercase()}) și numele nodului, " + (if (flood) "în toată rețeaua" else "doar către nodurile care te aud direct") + ". Oricine le primește le poate vedea și păstra.") { place(s, l) { why -> if (why != null) result("")(why) else s.node.change(MeshFrames.advert(flood), result("Poziție anunțată")) } } }
        ui.put(once, ui.button("Anunță local", ButtonKind.PRIMARY) { publish(false) }.apply { tag = "mesh:place:local" }); ui.put(once, ui.button("Anunță în toată rețeaua") { publish(true) }.apply { tag = "mesh:place:flood" })
        ui.put(once, ui.button("Trimite-o doar cuiva, ca mesaj") { val items = node.channels.values.map { "Canal: ${it.name}" to node.chatId(it) } + node.contacts.values.filter { it.type == 1 && it.key !in node.discovered }.sortedBy { it.name.lowercase() }.map { it.name to node.chatId(it.key) }; if (items.isEmpty()) form.toast("Niciun contact") else AlertDialog.Builder(a).setTitle("Cui trimiți locația?").setItems(items.map { it.first }.toTypedArray()) { _, i -> sharePlace(items[i].second) }.show() }, 0)
        val auto = ui.card(content, "Actualizare automată, când mă deplasez"); val steps = listOf(0, 10, 20, 30, 60)
        ui.put(auto, ui.text("Cât timp ecranul MeshCore este deschis și nodul conectat, aplicația ia poziția și o anunță local, numai dacă te-ai mutat cu peste 100 m.", 14f))
        lateinit var pick: Spinner; pick = form.spinner(steps.map { if (it == 0) "Oprită" else "La $it minute" }, steps.indexOf(s.every).coerceAtLeast(0)) { i -> val v = steps[i]; if (v != s.every) { if (v == 0) { s.every = 0; main.removeCallbacks(walker) } else { pick.setSelection(steps.indexOf(s.every).coerceAtLeast(0)); confirm("Pornești actualizarea automată?", "Nodul va emite singur poziția telefonului, la $v minute, până pleci din ecran sau o oprești.") { s.every = v; pick.setSelection(i); main.removeCallbacks(walker); main.post(walker) } } } }.apply { tag = "mesh:place:auto" }
        ui.labeled(auto, "Repetare", pick)
        val stop = ui.card(content, "Nu mai arăta poziția"); ui.put(stop, ui.button("Ascunde-mă și șterge poziția din nod", ButtonKind.DANGER) { s.every = 0; val self = s.node.self ?: return@button; s.node.change(MeshFrames.sharePosition(self, false)) { w1 -> s.node.change(MeshFrames.setPosition(0.0, 0.0)) { w2 -> s.node.refreshSelf(); result("Poziția nu va mai fi anunțată")(w1 ?: w2); show() } } }.apply { tag = "mesh:place:hide" }); ui.put(stop, ui.text("Anunțurile deja primite de alții rămân la ei.", 13f), 0)
        refresh = { val n = node.self; state.text = when { n == null -> ""; n.sharesPosition == 0 -> "Poziția nu este anunțată"; !n.placed -> "Anunțarea este pornită, dar nodul nu are o poziție"; else -> String.format(Locale.US, "Anunțată: %.5f, %.5f", n.lat, n.lon) }
            gps.text = here?.let { String.format(Locale.US, "Telefon: %.5f, %.5f", it.latitude, it.longitude) + " • ±${it.accuracy.toInt()} m • " + AprsGeo.age(it.time, System.currentTimeMillis()) } ?: "Telefon: poziție neluată încă" }; refresh()
    }
    private val walker = object : Runnable { override fun run() {
        val on = slots.filter { it.every > 0 && it.node.ready }; if (!active || on.isEmpty()) return
        locate { new, _ -> val l = here; if (new && l != null) on.forEach { s -> if (s.every > 0 && s.node.ready && (s.lastSent?.distanceTo(l) ?: 1e9f) > 100) place(s, l) { why -> if (why == null) s.node.change(MeshFrames.advert(false)) { s.node.note("Poziție anunțată automat") } } }; refresh() }
        main.postDelayed(this, on.minOf { it.every } * 60_000L)
    } }

    private fun settingsPage() {
        header("Setările nodului", slot.where); val s = node.self ?: return; val d = node.device
        val info = ui.card(content, "Nodul meu"); if (d != null) { views.fact(info, "Aparat", d.model); views.fact(info, "Firmware", listOf(d.version, d.build).filter { it.isNotBlank() }.joinToString(" • ")) }
        views.fact(info, "Baterie", if (node.batteryMv > 0) "≈${MeshFrames.battery(node.batteryMv)}% (${node.batteryMv} mV)" else "necunoscută"); views.fact(info, "Cheie publică", s.key.take(8) + "…" + s.key.takeLast(8))
        node.clockDrift?.let { views.fact(info, "Ceasul nodului", if (kotlin.math.abs(it) < 60) "corect" else if (it < 0) "în urmă" else "înainte") }
        val sensors = ui.col(); ui.put(info, sensors, 0)
        ui.rows(info, listOf(ui.button("Copiază cheia") { copy("Cheie publică", s.key) }, ui.button("Citește senzorii") { node.send(byteArrayOf(39, 0, 0, 0)) { if (it == null) form.toast("Nodul nu a răspuns") } }), 2, 4)
        if ((node.clockDrift ?: 0) < -60) ui.put(info, ui.button("Potrivește ceasul după telefon") { node.change(MeshFrames.time(System.currentTimeMillis() / 1000), result("Ceas potrivit")) })
        val id = ui.card(content, "Numele văzut de ceilalți"); val name = form.field(s.name); ui.put(id, name)
        ui.put(id, ui.button("Salvează numele") { runCatching { MeshFrames.name(name.text.toString()) }.onSuccess { f -> node.change(f) { why -> result("Nume salvat")(why); node.refreshSelf { refresh() } } }.onFailure { form.toast(it.message ?: "Nume greșit") } }, 0)
        val radio = ui.card(content, "Radio"); ui.put(radio, ui.text("Toate nodurile care vorbesc între ele trebuie să aibă aceleași valori. O valoare greșită te scoate din rețea.", 13f))
        val f = form.field(AprsFacts.number(s.freqKhz / 1000.0, 3), number = true); val b = form.field(AprsFacts.number(s.bandwidthHz / 1000.0, 2), number = true); val sf = form.field("${s.sf}", number = true); val cr = form.field("${s.cr}", number = true); val pw = form.field("${s.txDbm}", number = true)
        form.pair(radio, "Frecvență (MHz)", f, "Lățime (kHz)", b); form.pair(radio, "Factor SF (5–12)", sf, "Corecție CR (5–8)", cr)
        ui.put(radio, ui.button("Completează EU/UK Narrow") { f.setText("869,618"); b.setText("62,5"); sf.setText("8"); cr.setText("8"); form.toast("Valori completate; încă nesalvate") })
        fun num(e: EditText) = e.text.toString().trim().replace(',', '.').toDoubleOrNull() ?: throw IllegalArgumentException("Completează toate valorile radio")
        ui.put(radio, ui.button("Salvează parametrii radio") { runCatching { MeshFrames.radio(Math.round(num(f) * 1000), Math.round(num(b) * 1000), num(sf).toInt(), num(cr).toInt()) }.onSuccess { x -> confirm("Schimbi parametrii radio?", "${f.text} MHz, ${b.text} kHz, SF ${sf.text}, CR ${cr.text}.\n\nRepetarea pachetelor de către acest nod, dacă era pornită, se oprește. Verifică dacă frecvența și puterea sunt permise la tine.") { node.change(x) { why -> result("Parametri salvați")(why); node.refreshSelf { refresh() } } } }.onFailure { form.toast(it.message ?: "Valori greșite") } })
        ui.labeled(radio, "Putere de emisie (dBm, cel mult ${s.maxDbm})", pw)
        ui.put(radio, ui.button("Salvează puterea") { runCatching { MeshFrames.power(num(pw).toInt(), s.maxDbm) }.onSuccess { x -> confirm("Schimbi puterea la ${pw.text} dBm?", "Respectă limita legală, socotind și câștigul antenei.") { node.change(x) { why -> result("Putere salvată")(why); node.refreshSelf { refresh() } } } }.onFailure { form.toast(it.message ?: "Valoare greșită") } }, 0)
        val more = ui.card(content, "Conexiune și jurnal")
        ui.put(more, ui.button("Citește din nou contactele și canalele") { node.contacts.clear(); node.discovered.clear(); node.load(); form.toast("Citesc din nod…") }); ui.put(more, ui.button("Conectează și al doilea nod") { slot = slots.first { it !== slot }; page = if (node.ready) Page.MAIN else Page.CONNECT; show() })
        ui.put(more, ui.button("Copiază jurnalul") { copy("MeshCore", node.log.joinToString("\n")) }); ui.put(more, ui.button("Șterge conversațiile din telefon", ButtonKind.DANGER) { confirm("Ștergi toate conversațiile acestui nod?", "Se șterg numai din telefon și nu pot fi recuperate.") { node.chats.clear(); node.unread.clear(); store(slot); form.toast("Conversații șterse") } })
        ui.put(more, ui.button("Deconectează", ButtonKind.DANGER) { slot.drop(); page = Page.CONNECT; show() }.apply { tag = "mesh:disconnect" }, 0)
        refresh = { sensors.removeAllViews(); node.telemetry[s.key.take(12)]?.forEach { (n, v) -> views.fact(sensors, n, v) } }; refresh()
    }
    private fun confirm(title: String, text: String, op: () -> Unit) = AlertDialog.Builder(a).setTitle(title).setMessage(text).setNegativeButton("Renunță", null).setPositiveButton("Da") { _, _ -> ui.action("MeshCore", op) }.show().let {}
    private fun copy(label: String, s: String) { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, s)); form.toast("Copiat") }
}
