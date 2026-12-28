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
class MeshCorePanel(private val a: Activity, private val root: LinearLayout, private val footer: LinearLayout, private val inv: OwnInventory = OwnInventory.None) {
    companion object { const val PERMISSION = 7951; const val LOCATION = 7952; private const val USB = 7958 }
    private val ui = PanelUi(a); private val views = ScanViews(a, ui); private val form = PanelForm(a, ui); private val main = Handler(Looper.getMainLooper()); private var active = true
    private val prefs = a.getSharedPreferences("meshcore", 0); private val mapPrefs = a.getSharedPreferences("aprs_settings", 0)
    private val scroll get() = root.parent as? ScrollView

    private enum class Page { CONNECT, MAIN, CHAT, CONTACT, POSITION, SETTINGS, FAR, WAY, AROUND, MORE }
    private val slots = MeshHub.slots; private var slot = slots.firstOrNull { it.loaded } ?: slots[0]; private val node get() = slot.node
    private var page = Page.CONNECT; private var tab = 0; private var target = ""; private var refresh: () -> Unit = {}; private var dirty = false
    private var way = prefs.getInt("way", 0).coerceIn(0, 2); private var query = ""; private var kind = 0
    private val found = linkedMapOf<String, Pair<BluetoothDevice, Int>>(); private var scan: ScanCallback? = null; private var scanner: BluetoothLeScanner? = null; private var scanNote = ""
    private var map: AprsMapView? = null; private var here: Location? = null; private var locator: StationLocator? = null; private var pending: (() -> Unit)? = null; private var usbPending: (() -> Unit)? = null
    private val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val usbAction = a.packageName + ".MESHCORE_USB"
    private val usbReceiver = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (i?.action == usbAction) { val f = usbPending; usbPending = null; if (active) f?.invoke() } } }
    private val screen = object : MeshHub.Screen {
        override fun changed(s: MeshSlot) { if (active && s === slot && !dirty) { dirty = true; main.postDelayed({ dirty = false; if (active) refresh() }, 250) } }
        override fun opened(s: MeshSlot) { if (s === slot && page == Page.CONNECT) { page = Page.MAIN; tab = 0 }; show() }
        override fun lost(s: MeshSlot) { if (s === slot) page = Page.CONNECT; show() }
        override fun redraw() = show()
    }

    fun render() {
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(usbReceiver, IntentFilter(usbAction), Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(usbReceiver, IntentFilter(usbAction))
        ui.put(root, content, 0); MeshHub.open(a); MeshHub.attach(screen); MeshHub.notice = { s, t -> if (active && s === slot) form.toast(t) }; if (slot.loaded) page = Page.MAIN; MeshHub.goto?.let { (i, t) -> MeshHub.goto = null; slots.getOrNull(i)?.takeIf { it.node.ready }?.let { slot = it; page = if (t == null) Page.MAIN else if (t.length == 64) Page.CONTACT else Page.CHAT; target = t.orEmpty() } }; show()
    }
    /** The link stays up while the screen is not in front; the automatic position does not. */
    fun pause() { stopScan(); locator?.stop(); main.removeCallbacks(walker); MeshHub.visible = false; slots.forEach { it.node.open = null }; MeshHub.storeAll() }
    fun resume() { if (!active) return; MeshHub.visible = true; if (page == Page.CHAT && node.ready) { node.open = target; refresh() }; MeshHub.refreshService(); if (slots.any { it.every > 0 }) { main.removeCallbacks(walker); main.post(walker) } }
    fun close() { if (!active) return; stopScan(); locator?.stop(); active = false; password = ""; MeshHub.notice = null; MeshHub.detach(screen); map?.close(); map = null; usbPending = null; runCatching { a.unregisterReceiver(usbReceiver) }; main.removeCallbacksAndMessages(null) }
    /** One step back inside the companion; false when there is none. */
    fun back(): Boolean = when (page) { Page.CONNECT -> if (node.ready) { page = Page.MAIN; show(); true } else false; Page.MAIN -> false; Page.FAR, Page.WAY -> { page = Page.CONTACT; show(); true }; Page.MORE -> { page = Page.SETTINGS; show(); true }; else -> { page = Page.MAIN; show(); true } }
    fun permissionResult(code: Int) {
        if (!active || code != PERMISSION && code != LOCATION) return; val f = pending; pending = null
        val need = if (code == PERMISSION) blePermissions else StationLocator.permissions
        if (if (code == PERMISSION) need.all(::granted) else need.any(::granted)) ui.action("MeshCore") { f?.invoke() } else form.toast("Permisiunea nu a fost acordată")
    }
    private fun granted(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private val blePermissions get() = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun ask(code: Int, p: Array<String>, all: Boolean, f: () -> Unit) { if (if (all) p.all(::granted) else p.any(::granted)) f() else { pending = f; a.requestPermissions(p, code) } }

    // ---- state ----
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
        when (page) { Page.CONNECT -> connectPage(); Page.MAIN -> mainPage(); Page.CHAT -> chatPage(); Page.CONTACT -> contactPage(); Page.POSITION -> positionPage(); Page.SETTINGS -> settingsPage(); Page.FAR -> farPage(); Page.WAY -> wayPage(); Page.AROUND -> aroundPage(); Page.MORE -> morePage() }
        if (page != Page.CHAT) scroll?.scrollTo(0, 0)
    }
    private fun header(title: String, sub: String): TextView {
        val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        r.addView(ui.button("‹", ButtonKind.NORMAL) { back() }.apply { textSize = 22f; contentDescription = "Înapoi"; tag = "mesh:back" }, LinearLayout.LayoutParams(ui.dp(52), -2).apply { marginEnd = ui.dp(8) })
        val t = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; t.addView(ui.text(title, 20f, true)); val s = ui.text(sub, 13f); t.addView(s); r.addView(t, LinearLayout.LayoutParams(0, -2, 1f)); ui.put(content, r, 10); return s
    }
    private fun slotRow() = ui.rows(content, slots.map { s -> ui.chip("Nodul ${s.index + 1}: " + (s.node.self?.let { listOf(it.name, MeshBand.of(s.node)).filter { x -> x.isNotBlank() }.joinToString(", ") } ?: if (s.busy) "se conectează" else "liber"), s === slot) { slot = s; page = if (s.node.ready) Page.MAIN else Page.CONNECT; show() }.apply { maxLines = 2; tag = "mesh:slot:${s.index}" } }, 2, 8)

    private fun connectPage() {
        ui.put(content, ui.text("MeshCore Companion", 26f, true), 4); ui.put(content, ui.text("Conectează telefonul la nodul tău LoRa. Conectarea doar citește; nu schimbă nimic în nod.", 14f), 10); slotRow()
        val c = ui.card(content, "Cum este legat nodul?")
        ui.rows(c, listOf("Bluetooth", "Cablu USB", "Rețea (TCP)").mapIndexed { i, n -> ui.chip(n, i == way) { stopScan(); way = i; prefs.edit().putInt("way", i).apply(); show() }.apply { tag = "mesh:link:$i" } }, 3, 8)
        val status = ui.text("Stare: ${slot.status}", 14f, true).apply { tag = "mesh:status" }; ui.put(c, status, 8)
        if (slot.busy) ui.put(c, ui.button(if (slot.searching) "Nu mai căuta nodul" else "Renunță la conectare", ButtonKind.DANGER) { slot.drop(); show() })
        backgroundSwitch(c)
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
                    slot.connect("$h:$p", "TCP", true) { ev -> MeshWireLink(setOf(0x3c, 0x3e), { val s = Socket(); try { s.connect(InetSocketAddress(h, p), 5000); s.soTimeout = 200; CompanionTcp(s) } catch (e: Exception) { s.close(); throw e } }, ev) } } })
                refresh = { status.text = "Stare: ${slot.status}" } }
        }
    }
    private fun backgroundSwitch(c: LinearLayout) = ui.put(c, CheckBox(a).apply { text = "Rămâne conectat și anunță mesajele și cu ecranul stins"; setTextColor(ui.fg); isChecked = MeshHub.background; tag = "mesh:background"
        setOnCheckedChangeListener { _, v -> MeshHub.background = v; if (v && Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7704) } }, 6)
    private fun connectBle(d: BluetoothDevice) { stopScan(); if (slots.any { it !== slot && it.where == d.address }) { form.toast("Nodul este deja conectat în cealaltă poziție"); return }; val c = a.applicationContext; slot.connect(d.address, "Bluetooth", true) { MeshBleLink(c, d, it) } }
    private fun connectUsb(m: UsbManager, d: UsbDevice) {
        if (slots.any { it !== slot && it.where == d.deviceName }) { form.toast("Dispozitivul USB este deja folosit"); return }
        fun open() { if (!m.hasPermission(d)) form.toast("Accesul la USB nu a fost permis") else slot.connect(d.deviceName, "USB", false) { ev -> MeshWireLink(setOf(0x3e), { CompanionUsb(UsbBinaryPort.open(m, d, 115200)) }, ev) } }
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
        slotRow()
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
        val codes = ArrayList<Button>(); node.self?.takeIf { it.name.isNotBlank() }?.let { me -> codes += ui.button("Codul meu QR") { CodeActions.shareContact(a, me.name, me.key, 1) }.apply { tag = "mesh:mycode" } }; codes += scanButton(); codes += ui.button("Cine este aproape") { go(Page.AROUND) }.apply { tag = "mesh:around" }; codes += ui.button("Adaugă din text") { ask("Lipește contactul (meshcore://…)") { t -> if ("contact/add" in t) CodeActions.show(a, inv, ReadCode(t, "text", Codes.parse(t))) else runCatching { MeshMore.import(t) }.onFailure { form.toast(it.message ?: "Contact greșit") }.onSuccess { b -> node.change(b) { why -> result("Contact adăugat")(why); node.load() } } } }; ui.rows(body, codes, 2, 6)
        val chips = ArrayList<Button>(); listOf("Toate", "Persoane", "Repetoare", "Altele").forEachIndexed { i, n -> chips += ui.chip(n, i == kind) { kind = i; chips.forEachIndexed { k, b -> ui.mark(b, k == i) }; fill() }.apply { textSize = 12f * AppTheme.scale / 100f; setPadding(0, paddingTop, 0, paddingBottom); maxLines = 1 } }
        ui.rows(body, chips, 4, 6); ui.put(body, list, 0)
        fill = { list.removeAllViews(); val now = System.currentTimeMillis(); val me = myPlace()
            val l = node.contacts.values.filter { (kind == 0 || (if (kind == 3) it.type !in 1..2 else it.type == kind)) && it.name.contains(query.trim(), true) }.sortedWith(compareByDescending<MeshCoreProtocol.Contact> { node.favorite(it.key) }.thenByDescending { it.last.takeIf { t -> t * 1000 <= now + 600_000 } ?: 0 })
            ui.put(list, ui.text("${l.size} din ${node.contacts.size} contacte", 12f), 4)
            l.take(150).forEach { c -> row(list, when (c.type) { 2 -> "router"; 3 -> "server"; 4 -> "wave"; else -> "phone" }, (if (node.favorite(c.key)) "★ " else "") + c.name.ifBlank { c.key.take(8) }, kindName(c.type) + if (c.key in node.discovered) " • nesalvat în nod" else "", listOfNotNull(heard(c, now), if (c.type != 0) hops(c.hops) else null).joinToString(" • "), placeOf(c)?.let { p -> me?.let { AprsGeo.relation(it, p).substringBefore(" (") } }.orEmpty(), false) { go(Page.CONTACT, c.key) } }
            if (l.size > 150) ui.put(list, ui.text("Sunt afișate primele 150. Caută după nume pentru restul.", 12f)) }
        return fill
    }
    private fun channelsTab(body: LinearLayout): () -> Unit {
        val list = ui.col(); ui.put(body, list, 0)
        ui.put(body, scanButton(), 4); ui.put(body, ui.button("Adaugă canal cu temă (#nume)", ButtonKind.NORMAL) { addChannel(true) }.apply { tag = "mesh:channel:topic" }, 4); ui.put(body, ui.button("Adaugă sau creează canal privat", ButtonKind.NORMAL) { addChannel(false) })
        ui.put(body, ui.text("Canalul Public și canalele # pot fi citite de oricine le știe numele. Un canal privat este citit numai de cei care au cheia lui.", 12f), 0)
        return { list.removeAllViews(); if (node.channels.isEmpty()) ui.put(list, ui.text(if (node.loading) "Citesc canalele…" else "Niciun canal", 14f))
            node.channels.values.forEach { c -> val id = node.chatId(c); val pub = c.secret == "8b3387e9c5cdea6ac9e5edbaa115cd72" || c.name.startsWith("#") && c.secret == MeshCoreProtocol.hex(MeshFrames.hashtag(c.name)); val n = node.unread[id] ?: 0
                row(list, "network", c.name, if (pub) "Public: oricine îl poate citi" else "Privat: numai cu cheia lui", "", if (n > 0) "$n noi" else "", n > 0) { AlertDialog.Builder(a).setTitle(c.name).setItems(arrayOf("Deschide conversația", "Arată codul QR al canalului", "Copiază cheia, ca să o dai altcuiva", "Șterge canalul din nod")) { _, i -> when (i) { 0 -> go(Page.CHAT, id); 1 -> CodeActions.shareChannel(a, c.name, c.secret); 2 -> copy("Cheia canalului", c.secret); else -> confirm("Ștergi canalul ${c.name} din nod?", "Nu vei mai primi mesajele lui. Conversația salvată în telefon rămâne.") { node.change(MeshFrames.setChannel(c.index, "", ByteArray(16))) { why -> result("Canal șters")(why); node.loadChannels() } } } }.show() } } }
    }
    private fun scanButton() = ui.button("Scanează cod QR") { CodeScanner.open(a) { CodeActions.show(a, inv, it) } }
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
        if (c?.type == 3 && !node.far(c.key).open) ui.put(content, ui.button("Intră în cameră cu parola", ButtonKind.NORMAL) { go(Page.FAR, c.key) }.apply { tag = "mesh:room" }, 6)
        if (channel || c?.type == 1) ui.put(content, ui.button("Regiune: " + (node.scopes[id] ?: "cea a nodului"), ButtonKind.NORMAL) { ask("Regiunea acestei conversații", start = node.scopes[id].orEmpty()) { v -> if (v.isBlank()) node.scopes.remove(id) else runCatching { node.scopes[id] = MeshMore.region(v) }.onFailure { form.toast(it.message ?: "Regiune greșită") }; MeshHub.store(slot); show() } }.apply { tag = "mesh:scope" }, 6)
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
                b.addView(ui.text(m.text, 16f, true).apply { typeface = android.graphics.Typeface.DEFAULT; })
                b.setOnClickListener { messageMenu(id, m, input) }; b.addView(ui.text(clock.format(java.util.Date(m.at)) + " • " + if (m.mine) when (m.state) { MeshMsg.WAITING -> "se trimite…"; MeshMsg.DELIVERED -> "primit ✓"; MeshMsg.FAILED -> "netrimis"; MeshMsg.SILENT -> "emis, fără confirmare"; else -> if (channel) "emis" else "emis, aștept confirmarea" } else listOfNotNull(m.hops?.let(::hops) ?: "direct", m.snr?.let { "SNR ${AprsFacts.number(it)} dB" }).joinToString(" • "), 11f).apply { if (m.state == MeshMsg.FAILED) setTextColor(AppTheme.palette.danger) })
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
        if (saved && c.type in 2..4) ui.put(act, ui.button("Autentificare și administrare", if (c.type == 2) ButtonKind.PRIMARY else ButtonKind.NORMAL) { go(Page.FAR) }.apply { tag = "mesh:far" })
        if (saved) ui.rows(act, listOf(ui.button("Drum și semnal", ButtonKind.NORMAL) { go(Page.WAY) }.apply { tag = "mesh:way" }, ui.button(if (node.favorite(c.key)) "Scoate de la favorite" else "Adaugă la favorite", ButtonKind.NORMAL) { node.raw[c.key]?.takeIf { it.size >= 144 }?.let { node.changeContact(c.key, MeshMore.update(it, favorite = !node.favorite(c.key))) { why -> result("Salvat în nod")(why); show() } } }.apply { tag = "mesh:favorite" }, ui.button("Redenumește", ButtonKind.NORMAL) { ask("Numele din lista mea", start = c.name) { n -> runCatching { MeshMore.update(node.raw[c.key]!!, name = n) }.onFailure { form.toast(it.message ?: "Nume greșit") }.onSuccess { b -> node.changeContact(c.key, b) { why -> result("Redenumit")(why); show() } } } }, ui.button("Dă-l celor din jur", ButtonKind.NORMAL) { transmit("Anunțul lui ${c.name}, numai către nodurile care te aud direct.") { node.change(MeshMore.share(c.key), result("Contact emis")) } }), 2, 6)
        if (!saved) ui.put(act, ui.button("Salvează în nod", ButtonKind.PRIMARY) { val b = node.raw[c.key]; if (b == null || b.size < 144) form.toast("Așteaptă următorul anunț al nodului") else node.changeContact(c.key, MeshMore.update(b)) { why -> if (why == null) node.discovered.remove(c.key); result("Salvat în nod")(why); show() } })
        if (p != null) ui.put(act, ui.button("Arată în aplicația de hărți") { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${p.lat},${p.lon}?q=${p.lat},${p.lon}(${Uri.encode(c.name)})"))) }.onFailure { form.toast("Aplicație de hărți absentă") } })
        if (saved) { ui.put(act, ui.button("Cere starea senzorilor (telemetrie)") { transmit("O cerere de telemetrie către ${c.name}.") { node.askTelemetry(c) } })
            ui.put(act, ui.button("Șterge contactul", ButtonKind.DANGER) { confirm("Ștergi ${c.name} din nod?", "Reapare când nodul îi aude din nou anunțul.") { node.change(MeshFrames.remove(c.key)) { why -> if (why == null) { node.contacts.remove(c.key); if (page == Page.CONTACT) back() }; result("Contact șters")(why) } } }) }
        if (c.type in 1..4 && c.name.isNotBlank()) ui.put(act, ui.button("Arată codul QR al contactului") { CodeActions.shareContact(a, c.name, c.key, c.type) })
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
    private fun place(s: MeshSlot, l: Location, then: (String?) -> Unit) { val p = precision(); val self = s.node.self ?: return; s.node.change(MeshFrames.setPosition(MeshPlace.round(l.latitude, p), MeshPlace.round(l.longitude, p))) { why ->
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
        ui.put(radio, ui.button("Salvează parametrii radio") { runCatching { MeshFrames.radio(Math.round(num(f) * 1000), Math.round(num(b) * 1000), num(sf).toInt(), num(cr).toInt(), node.device?.repeats == true) }.onSuccess { x -> confirm("Schimbi parametrii radio?", "${f.text} MHz, ${b.text} kHz, SF ${sf.text}, CR ${cr.text}.\n\nVerifică dacă frecvența și puterea sunt permise la tine.") { node.change(x) { why -> result("Parametri salvați")(why); node.refreshSelf { refresh() } } } }.onFailure { form.toast(it.message ?: "Valori greșite") } })
        ui.labeled(radio, "Putere de emisie (dBm, cel mult ${s.maxDbm})", pw)
        ui.put(radio, ui.button("Salvează puterea") { runCatching { MeshFrames.power(num(pw).toInt(), s.maxDbm) }.onSuccess { x -> confirm("Schimbi puterea la ${pw.text} dBm?", "Respectă limita legală, socotind și câștigul antenei.") { node.change(x) { why -> result("Putere salvată")(why); node.refreshSelf { refresh() } } } }.onFailure { form.toast(it.message ?: "Valoare greșită") } }, 0)
        ui.put(content, ui.button("Mai multe setări ale nodului", ButtonKind.NORMAL) { go(Page.MORE) }.apply { tag = "mesh:more" }, 8)
        val more = ui.card(content, "Conexiune și jurnal")
        ui.put(more, ui.button("Citește din nou contactele și canalele") { node.contacts.clear(); node.discovered.clear(); node.load(); form.toast("Citesc din nod…") }); ui.put(more, ui.button("Conectează și al doilea nod") { slot = slots.first { it !== slot }; page = if (node.ready) Page.MAIN else Page.CONNECT; show() })
        ui.put(more, ui.button("Copiază jurnalul") { copy("MeshCore", node.log.joinToString("\n")) }); ui.put(more, ui.button("Șterge conversațiile din telefon", ButtonKind.DANGER) { confirm("Ștergi toate conversațiile acestui nod?", "Se șterg numai din telefon și nu pot fi recuperate.") { node.chats.clear(); node.unread.clear(); MeshHub.store(slot); form.toast("Conversații șterse") } })
        backgroundSwitch(more)
        ui.put(more, ui.button("Deconectează", ButtonKind.DANGER) { slot.leave(); page = Page.CONNECT; show() }.apply { tag = "mesh:disconnect" }, 0)
        refresh = { sensors.removeAllViews(); node.telemetry[s.key.take(12)]?.forEach { (n, v) -> views.fact(sensors, n, v) } }; refresh()
    }
    private fun confirm(title: String, text: String, op: () -> Unit) = AlertDialog.Builder(a).setTitle(title).setMessage(text).setNegativeButton("Renunță", null).setPositiveButton("Da") { _, _ -> ui.action("MeshCore", op) }.show().let {}
    private fun copy(label: String, s: String) { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, s)); form.toast("Copiat") }

    private fun messageMenu(id: String, m: MeshMsg, input: EditText) { val names = arrayListOf("Copiază textul"); val ops = arrayListOf<() -> Unit>({ copy("Mesaj", m.text) })
        if (!m.mine && m.who.isNotBlank()) { names += "Răspunde lui ${m.who}"; ops += { input.setText("@[${m.who}] "); input.setSelection(input.text.length); input.requestFocus() } }
        if (m.mine && m.state in setOf(MeshMsg.FAILED, MeshMsg.SILENT)) { names += "Trimite din nou"; ops += { transmit("Mesaj către ${node.title(id)}:\n" + m.text.take(200)) { val why = node.say(id, m.text); if (why == null) { node.chats[id]?.remove(m); refresh() } else form.toast(why) } } }
        names += "Șterge din telefon"; ops += { node.chats[id]?.remove(m); MeshHub.store(slot); refresh() }; AlertDialog.Builder(a).setItems(names.toTypedArray()) { _, i -> if (active) ops[i]() }.show() }

    // ---- rooms, repeaters and sensors: login, state, console ----
    private var password = ""
    private fun farPage() { val c = node.contacts[target]; if (c == null) { page = Page.MAIN; show(); return }; val x = node.far(c.key); header(c.name.ifBlank { "Fără nume" }, "${kindName(c.type)} • administrare prin radio")
        val login = ui.card(content, "Autentificare"); val state = ui.text("", 15f, true).apply { tag = "mesh:far:state" }; ui.put(login, state, 4); val pw = form.field(password).apply { tag = "mesh:far:password"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        ui.labeled(login, "Parola", pw, if (c.type == 3) "La multe camere, parola vizitatorilor este „hello”; întreabă proprietarul. Parola nu se salvează." else "Parola de administrator sau de vizitator. Unele acceptă și fără parolă. Parola nu se salvează.")
        ui.rows(login, listOf(ui.button("Intră", ButtonKind.PRIMARY) { password = pw.text.toString(); transmit("Autentificarea la ${c.name}. Parola pleacă criptată.") { node.login(c, password) } }.apply { tag = "mesh:far:login" }, ui.button("Ieși", ButtonKind.NORMAL) { password = ""; pw.setText(""); node.logout(c) }), 2, 4)
        if (c.type == 3) ui.put(login, ui.button("Deschide camera", ButtonKind.NORMAL) { go(Page.CHAT, node.chatId(c.key)) }, 0)
        val data = ui.card(content, "Stare"); val facts = ui.col(); fun q(name: String, what: String, op: () -> Unit) = ui.button(name, ButtonKind.NORMAL) { transmit("O cerere către ${c.name}: $what.", op) }
        ui.rows(data, listOfNotNull(q("Starea", "starea lui") { node.askStatus(c) }.apply { tag = "mesh:far:status" }, q("Senzorii", "senzorii") { node.askTelemetry(c) }, if (c.type == 2) q("Vecinii", "nodurile auzite direct") { node.askNear(c) } else null, q("Cine are acces", "lista de acces") { node.askPeople(c) }, if (c.type == 2) q("Proprietarul", "datele proprietarului") { node.askOwner(c) } else null, ui.button("Traseu", ButtonKind.NORMAL) { go(Page.WAY) }), 2, 6); ui.put(data, facts, 0)
        val sets = ui.foldCard(content, "Setările lui", "mesh_far_settings", "Numai pentru administrator"); val values = ArrayList<Pair<MeshMore.Setting, TextView>>()
        MeshMore.settings.forEach { s -> val now = ui.text("", 13f); val b = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }; val l = ui.col(); l.addView(ui.text(s.label, 14f, true)); l.addView(now); b.addView(l, LinearLayout.LayoutParams(0, -2, 1f)); values += s to now
            b.addView(ui.button("Citește", ButtonKind.NORMAL) { transmit("O cerere către ${c.name}: ${s.label}.") { node.askSetting(c, s.name) } }, LinearLayout.LayoutParams(-2, -2)); b.addView(ui.button("Schimbă", ButtonKind.NORMAL) { changeFar(c, s, x.values[s.name].orEmpty()) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = ui.dp(6) }); ui.put(sets, b, 8) }
        ui.rows(sets, listOf(ui.button("Potrivește ceasul", ButtonKind.NORMAL) { transmit("Comanda de potrivire a ceasului către ${c.name}.") { node.command(c, "clock sync") } }, ui.button("Trimite un anunț", ButtonKind.NORMAL) { transmit("Comanda către ${c.name} de a se anunța în rețea.") { node.command(c, "advert") } }, ui.button("Schimbă parola", ButtonKind.NORMAL) { ask("Parola nouă de administrator", true) { p -> if (p.isBlank() || p.length > 15 || ' ' in p) form.toast("Parola are 1–15 caractere, fără spații") else confirm("Schimbi parola lui ${c.name}?", "Notează parola nouă. Fără ea, nodul se mai poate administra numai prin cablu.") { transmit("Parola nouă, criptată, către ${c.name}.") { node.command(c, "password $p", true) } } } }, ui.button("Repornește-l", ButtonKind.NORMAL) { confirm("Repornești ${c.name}?", "Lipsește din rețea câteva secunde.") { transmit("Comanda de repornire către ${c.name}.") { node.command(c, "reboot") } } }), 2, 0)
        val con = ui.foldCard(content, "Consolă", "mesh_far_console", "Orice comandă a firmware-ului"); val out = ui.text("", 12.5f).apply { typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true); tag = "mesh:far:out" }; ui.put(con, out, 6); val cmd = form.field().apply { hint = "de exemplu: ver"; tag = "mesh:far:cmd" }; ui.put(con, cmd, 4)
        ui.put(con, ui.button("Trimite comanda", ButtonKind.PRIMARY) { val t = cmd.text.toString().trim(); if (t.isEmpty()) form.toast("Scrie o comandă") else if (t.lowercase(Locale.ROOT).let { it.startsWith("erase") || it.startsWith("set prv.key") || it.startsWith("get prv.key") }) form.toast("Comanda șterge nodul sau îi dă cheia privată; fă-o numai prin cablu") else transmit("Comanda „$t” către ${c.name}.") { node.command(c, t, t.contains("password")); cmd.setText("") } }.apply { tag = "mesh:far:send" }, 4); ui.put(con, ui.text("Lista comenzilor este în documentația MeshCore. O comandă greșită poate lăsa nodul fără legătură.", 12.5f), 0)
        refresh = { val busy = node.waiting(c.key); state.text = x.note.ifBlank { "Neautentificat" } + if (busy.isEmpty()) "" else "\nAștept: ${busy.joinToString(", ")}"; val now = System.currentTimeMillis(); facts.removeAllViews()
            x.status?.let { s -> views.fact(facts, "Aflat acum", AprsGeo.age(x.statusAt, now)); views.fact(facts, "Baterie", "≈${MeshFrames.battery(s.batteryMv)}% (${s.batteryMv} mV)"); views.fact(facts, "Pornit de", MeshMore.span(s.upSeconds)); views.fact(facts, "Zgomot radio", "${s.noise} dBm"); views.fact(facts, "Ultimul semnal", "${s.rssi} dBm, SNR ${AprsFacts.number(s.snr)} dB"); views.fact(facts, "Pachete", "${s.received} primite, ${s.sent} emise, ${s.queue} la rând"); views.fact(facts, "Timp de emisie", MeshMore.span(s.airSeconds) + if (s.upSeconds > 0) " (${AprsFacts.number(100.0 * s.airSeconds / s.upSeconds, 1)}%)" else ""); s.rest.forEach { (k, v) -> views.fact(facts, k, v) } }
            node.telemetry[c.key.take(12)]?.forEach { (n, v) -> views.fact(facts, n, v) }; if (x.owner.isNotBlank()) views.fact(facts, "Proprietar", x.owner.replace('\n', ' '))
            if (x.nearTotal > 0) views.fact(facts, "Vecini (${x.nearTotal})", x.near.joinToString("\n") { "${node.named(it.key)}: SNR ${AprsFacts.number(it.snr)} dB, acum ${MeshMore.span(it.ago)}" })
            if (x.people.isNotEmpty()) views.fact(facts, "Au acces", x.people.joinToString("\n") { (k, r) -> node.named(k) + ": " + when (r and 3) { 3 -> "administrator"; 2 -> "citește și scrie"; 1 -> "numai citește"; else -> "vizitator" } })
            values.forEach { (s, t) -> t.text = x.values[s.name]?.let { if (s.name.contains("password")) "•••" else it } ?: "necitit" }; out.text = x.console.toList().takeLast(60).joinToString("\n").ifBlank { "Nicio comandă trimisă" } }; refresh() }
    private fun ask(title: String, secret: Boolean = false, start: String = "", done: (String) -> Unit) { val e = form.field(start); if (secret) e.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD; val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }; ui.put(box, e, 0); val n = node; AlertDialog.Builder(a).setTitle(title).setView(box).setNegativeButton("Renunță", null).setPositiveButton("Continuă") { _, _ -> if (active && n === node) done(e.text.toString().trim()) }.show() }
    private fun changeFar(c: MeshCoreProtocol.Contact, s: MeshMore.Setting, old: String) { fun write(v: String) { if (v.isEmpty()) { form.toast("Scrie o valoare"); return }; confirm("Schimbi „${s.label}” la ${c.name}?", (if (s.name.contains("password")) "•••" else v) + if (s.help.isBlank()) "" else "\n\n${s.help}") { transmit("Setarea „${s.label}” către ${c.name}.") { node.command(c, "set ${s.name} $v", s.name.contains("password")); node.far(c.key).values.remove(s.name) } } }
        if (s.choices.isNotEmpty()) AlertDialog.Builder(a).setTitle(s.label).setItems(s.choices.map { when (it) { "on" -> "Da"; "off" -> "Nu"; else -> it } }.toTypedArray()) { _, i -> write(s.choices[i]) }.show() else ask(s.label, s.name.contains("password"), old) { write(it) } }

    // ---- the way to a contact ----
    private fun wayPage() { val c = node.contacts[target]; if (c == null) { page = Page.MAIN; show(); return }; val x = node.far(c.key); header("Drumul până la ${c.name}", hops(c.hops)); val card = ui.card(content, "Drum și semnal"); val facts = ui.col(); ui.put(card, facts, 4)
        ui.rows(card, listOf(ui.button("Caută drumul", ButtonKind.PRIMARY) { transmit("O căutare a drumului către ${c.name}, prin toată rețeaua.") { node.askWays(c) } }.apply { tag = "mesh:way:find" }, ui.button("Măsoară drumul", ButtonKind.NORMAL) { transmit("Un pachet dus-întors pe drumul cunoscut până la ${c.name}.") { node.askTrace(c) } }.apply { tag = "mesh:way:trace" }), 2, 0)
        val hand = ui.card(content, "Alege tu drumul"); val p = node.path(c.key); val f = form.field(p?.let { MeshMore.path(it.first, it.second).joinToString(",") }.orEmpty()).apply { tag = "mesh:way:path" }; ui.labeled(hand, "Repetoarele, în ordine", f, "Primele 2, 4 sau 6 caractere din cheia fiecăruia, separate prin virgulă. Gol înseamnă direct.")
        ui.put(hand, ui.button("Adaugă un repetor din listă", ButtonKind.NORMAL) { val l = node.contacts.values.filter { it.type == 2 }.sortedBy { it.name.lowercase() }; val n = f.text.toString().split(',').first().trim().length.takeIf { it in setOf(2, 4, 6) } ?: ((node.device?.hashBytes ?: 1) * 2); if (l.isEmpty()) form.toast("Niciun repetor în contacte") else AlertDialog.Builder(a).setItems(l.map { it.name }.toTypedArray()) { _, i -> f.setText((f.text.toString().split(',').filter { it.isNotBlank() } + l[i].key.take(n)).joinToString(",")) }.show() }, 4)
        ui.rows(hand, listOf(ui.button("Salvează drumul", ButtonKind.NORMAL) { runCatching { MeshMore.update(node.raw[c.key] ?: throw IllegalArgumentException("Contactul nu este salvat în nod"), path = MeshMore.typed(f.text.toString())) }.onFailure { form.toast(it.message ?: "Drum greșit") }.onSuccess { b -> node.changeContact(c.key, b, result("Drum salvat în nod")) } }.apply { tag = "mesh:way:save" }, ui.button("Uită drumul", ButtonKind.NORMAL) { confirm("Uiți drumul către ${c.name}?", "Următorul mesaj va căuta din nou drumul prin toată rețeaua.") { node.change(MeshFrames.resetPath(c.key), result("Drum șters")) } }), 2, 0)
        refresh = { facts.removeAllViews(); val now = node.path(c.key); views.fact(facts, "Folosit acum", if (now == null) "necunoscut: mesajele se trimit în toată rețeaua" else MeshMore.path(now.first, now.second).joinToString(" → ") { node.named(it) }.ifBlank { "direct" }); x.ways?.let { views.fact(facts, "Găsit la dus", it.out.joinToString(" → ") { h -> node.named(h) }.ifBlank { "direct" }); views.fact(facts, "Găsit la întors", it.back.joinToString(" → ") { h -> node.named(h) }.ifBlank { "direct" }) }
            x.trace?.let { t -> views.fact(facts, "Măsurat", t.hops.joinToString("\n") { (h, q) -> "auzit de ${node.named(h)}: SNR ${AprsFacts.number(q)} dB" } + "\nauzit de mine: SNR ${AprsFacts.number(t.last)} dB") }; node.waiting(c.key).takeIf { it.isNotEmpty() }?.let { views.fact(facts, "Aștept", it.joinToString(", ")) } }; refresh() }
    private fun aroundPage() { header("Cine este aproape", "Repetoare, camere și senzori auziți direct"); val c = ui.card(content, "Căutare"); ui.put(c, ui.text("Nodul emite o întrebare. Răspund numai cele în bătaie directă, dacă firmware-ul lor știe.", 14f), 6); ui.put(c, ui.button("Caută acum", ButtonKind.PRIMARY) { transmit("O întrebare către nodurile din jur.") { node.lookAround() } }.apply { tag = "mesh:around:go" }, 0); val list = ui.col(); ui.put(content, list, 0)
        refresh = { list.removeAllViews(); node.near.values.sortedByDescending { it.here }.forEach { x -> val known = node.contacts.values.firstOrNull { it.key.startsWith(x.key.take(16)) }; row(list, if (x.type == 2) "router" else "server", known?.name ?: x.key.take(12), kindName(x.type), "Îl aud cu ${AprsFacts.number(x.here)} dB, mă aude cu ${AprsFacts.number(x.there)} dB", "${x.rssi} dBm", false) { if (known != null) go(Page.CONTACT, known.key) else form.toast("Apare în contacte după ce își trimite anunțul") } } }; refresh() }

    // ---- preferences of the own node ----
    private fun morePage() { header("Mai multe setări", node.self?.name.orEmpty()); val s = node.self ?: return; if (node.autoAdd == null) node.preferences(); val stats = ui.card(content, "Cum merge radioul"); val facts = ui.col(); ui.put(stats, facts, 4); ui.put(stats, ui.button("Citește din nou", ButtonKind.NORMAL) { node.readStats() }, 0); node.readStats()
        val add = ui.card(content, "Contacte noi"); val bits = node.autoAdd; val manual = CheckBox(a).apply { text = "Aleg ce se adaugă singur; altfel nodul adaugă tot ce aude"; setTextColor(ui.fg); isChecked = s.manualAdd and 1 != 0; tag = "mesh:more:manual" }; ui.put(add, manual, 2)
        val kinds = if (bits == null) emptyList() else MeshMore.autoAdd.map { (b, n) -> b to CheckBox(a).apply { text = if (b == 1) n else "Adaugă singur și: $n"; setTextColor(ui.fg); isChecked = bits and b != 0 }.also { ui.put(add, it, 0) } }
        val who = listOf("nimeni", "contactele alese", "toate contactele"); var base = s.telemetry and 3; var loc = s.telemetry shr 2 and 3; var env = s.telemetry shr 4 and 3; val priv = ui.card(content, "Cine îmi poate citi nodul"); fun pick(l: String, v: Int, set: (Int) -> Unit) { ui.labeled(priv, l, form.spinner(who, v.coerceAtMost(2)) { set(it) }) }; pick("Bateria", base) { base = it }; pick("Poziția", loc) { loc = it }; pick("Senzorii", env) { env = it }
        var again = s.confirmations.coerceIn(0, 2); ui.labeled(priv, "Confirmări trimise de mai multe ori", form.spinner(listOf("Nu", "Încă o dată", "Încă de două ori"), again) { again = it }, "Ajută când legătura este slabă, dar ocupă mai mult timp radio.")
        ui.put(priv, ui.button("Salvează contactele și accesul", ButtonKind.PRIMARY) { node.change(MeshMore.others(manual.isChecked, base, loc, env, s.sharesPosition, again)) { why -> if (why == null && kinds.isNotEmpty()) node.change(MeshMore.autoAdd(kinds.filter { it.second.isChecked }.sumOf { it.first }, node.autoHops)) { w -> result("Salvat în nod")(w); node.preferences() } else result("Salvat în nod")(why); node.refreshSelf { refresh() } } }.apply { tag = "mesh:more:save" }, 0)
        val net = ui.card(content, "Rețea"); val region = form.field(node.region.orEmpty()).apply { tag = "mesh:more:region" }; ui.labeled(net, "Regiunea mesajelor", region, "De exemplu #ro. Repetoarele care nu au regiunea nu le retransmit. Gol înseamnă fără regiune.")
        ui.put(net, ui.button("Salvează regiunea", ButtonKind.NORMAL) { val r = region.text.toString().trim(); runCatching { MeshMore.defaultRegion(r.ifBlank { null }) }.onFailure { form.toast(it.message ?: "Regiune greșită") }.onSuccess { b -> node.change(b) { why -> result("Regiune salvată")(why); node.preferences() } } }, 6)
        node.device?.let { d -> var n = d.hashBytes; ui.labeled(net, "Octeți pentru fiecare repetor din drum", form.spinner(listOf("1, cel obișnuit", "2", "3"), n - 1) { n = it + 1 }, "Mai mulți octeți deosebesc mai bine repetoarele, dar cer firmware nou în toată rețeaua."); ui.put(net, ui.button("Salvează drumul", ButtonKind.NORMAL) { node.change(MeshMore.hashMode(n), result("Salvat în nod")) }, 6)
            ui.put(net, CheckBox(a).apply { text = "Nodul meu repetă pachetele altora"; setTextColor(ui.fg); isChecked = d.repeats; tag = "mesh:more:repeat"; setOnCheckedChangeListener { v, on -> if (on != node.device?.repeats) { v as CheckBox; confirm(if (on) "Pornești repetarea?" else "Oprești repetarea?", if (on) "Nodul va emite singur pachetele altora, numai pe frecvențele permise de firmware. Consumă mai multă baterie." else "Nodul nu mai ajută rețeaua.") { node.change(MeshFrames.radio(s.freqKhz, s.bandwidthHz, s.sf, s.cr, on)) { why -> result("Salvat în nod")(why); node.send(MeshCoreProtocol.query()) { show() } } } } } }, 0) }
        val sec = ui.card(content, "PIN Bluetooth"); val pin = form.field("", true); ui.labeled(sec, "PIN nou, 6 cifre", pin, "0 lasă nodul să aleagă. Se aplică după repornire; perechea veche trebuie ștearsă din telefon."); ui.put(sec, ui.button("Salvează PIN-ul", ButtonKind.NORMAL) { runCatching { MeshMore.pin(pin.text.toString().toInt()) }.onFailure { form.toast("PIN-ul are 6 cifre și nu începe cu 0") }.onSuccess { b -> node.change(b, result("PIN salvat")) } }, 0)
        if (node.variables.isNotEmpty()) { val v = ui.card(content, "Senzori și GPS"); node.variables.forEach { (k, x) -> if (k == "gps") ui.put(v, CheckBox(a).apply { text = "GPS-ul nodului este pornit"; setTextColor(ui.fg); isChecked = x == "1"; setOnCheckedChangeListener { _, on -> node.change(MeshMore.variable(k, if (on) "1" else "0"), result("Salvat în nod")) } }, 0) else { val e = form.field(x); ui.labeled(v, k, e); ui.put(v, ui.button("Salvează", ButtonKind.NORMAL) { node.change(MeshMore.variable(k, e.text.toString()), result("Salvat în nod")) }, 4) } } }
        val con = ui.foldCard(content, "Consola nodului meu", "mesh_console", "Pentru firmware nou"); val out = ui.text("", 12.5f).apply { typeface = android.graphics.Typeface.MONOSPACE }; val cmd = form.field(); ui.put(con, cmd, 4); ui.put(con, ui.button("Trimite nodului meu", ButtonKind.NORMAL) { val t = cmd.text.toString().trim(); if (t.lowercase(Locale.ROOT).let { "prv.key" in it || it.startsWith("erase") }) form.toast("Comanda atinge cheia privată sau șterge nodul; nu este permisă aici") else runCatching { MeshMore.console(t) }.onFailure { form.toast(it.message ?: "Comandă greșită") }.onSuccess { b -> node.send(b) { r -> out.text = if (r != null && r[0].toInt() == 29) MeshCoreProtocol.str(r, 1) else "Firmware-ul nodului nu are consolă" } } }, 4); ui.put(con, out, 0)
        ui.put(ui.card(content, "Repornire"), ui.button("Repornește nodul", ButtonKind.NORMAL) { confirm("Repornești nodul?", "Legătura se întrerupe câteva secunde.") { node.send(MeshMore.restart) {} } }, 0); val asked = bits != null
        refresh = { if (!asked && node.autoAdd != null) show() else { facts.removeAllViews(); node.stats.forEach { (k, v) -> views.fact(facts, k, v) } } }; refresh() }
}
