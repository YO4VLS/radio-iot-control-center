package ro.radioiot.control

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.*
import android.location.Location
import android.net.wifi.WifiManager
import android.os.*
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** A page of the RF Analyzer that owns its radio. */
interface RfPage { fun render(c: LinearLayout); fun start() {}; fun resume() {}; fun pause(); fun close(); fun notice(s: String) {} }

/** Drones that broadcast Remote ID over Bluetooth or Wi-Fi beacons. Receive only. */
@SuppressLint("MissingPermission")
class DronePanel(private val a: Activity, private val ui: PanelUi, private val authorize: () -> Unit) : RfPage {
    private val look = ScanViews(a, ui); private val main = Handler(Looper.getMainLooper()); private val book = DroneBook(); private val open = hashSetOf<String>()
    private var bar: LinearLayout? = null; private var busy: View? = null; private var big: TextView? = null; private var status: TextView? = null; private var list: LinearLayout? = null; private var map: AprsMapView? = null; private var frame: View? = null
    private var scanner: BluetoothLeScanner? = null; private var callback: ScanCallback? = null; private var receiver: BroadcastReceiver? = null
    private var here: Location? = null; private var locator: StationLocator? = null; private var running = false; private var bleOk = false; private var began = 0L; private var shown = ""
    private val wifi get() = a.applicationContext.getSystemService(WifiManager::class.java)
    private val prefs get() = a.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE)

    override fun render(c: LinearLayout) {
        ui.put(c, ui.text("Drone din jur • Remote ID", 18f, true)); 
        bar = LinearLayout(a).apply { gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10)); minimumHeight = ui.dp(64); tag = "drone:bar" }
        busy = android.widget.ProgressBar(a).apply { isIndeterminate = true; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }; bar!!.addView(busy, LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)).apply { marginEnd = ui.dp(12) })
        bar!!.addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; big = ui.text("", 17f, true).apply { tag = "drone:state" }; status = ui.text("", 13f); addView(big); addView(status) }, LinearLayout.LayoutParams(0, -2, 1f)); ui.put(c, bar!!)
        ui.rows(c, listOf(ui.button("Caută drone", ButtonKind.PRIMARY) { authorize() }.apply { tag = "drone:start" }, ui.button("Oprește") { pause() }.apply { tag = "drone:stop" }), 2, 6)
        val m = AprsMapView(a, { p -> open += p.key.removeSuffix("/pilot"); draw(true) }, prefs.getBoolean("mapOnline", false), 300); map = m
        val f = MapFrame(a, ui, m, "Elicopter: dronă • Persoană: pilot sau eu", "Hartă drone", false, { prefs.edit().putBoolean("mapOnline", true).apply() }) { b -> if (!m.centerOwn()) { b.busy = true; locate { b.busy = false; m.centerOwn() } } }
        f.view.visibility = View.GONE; frame = f.view; c.addView(f.view, LinearLayout.LayoutParams(-1, ui.dp(340)).apply { bottomMargin = ui.dp(10) })
        list = ui.col(); ui.put(c, list!!)
        ui.put(c, ui.text("Apar numai dronele care transmit Remote ID prin Bluetooth sau prin balize Wi-Fi. Cele vechi, cele construite acasă și unele modele mici nu transmit. Datele sunt declarate de dronă și pot fi greșite. Raza depinde de telefon, de obicei câteva sute de metri cu vedere directă. Varianta Wi-Fi NAN nu este citită.", 13f))
        DroneGuide(a, ui).render(c)
        state(); draw(true)
    }
    override fun start() {
        stopRadio(); val adapter = a.getSystemService(BluetoothManager::class.java)?.adapter; running = true; began = SystemClock.elapsedRealtime(); bleOk = false
        if (adapter?.isEnabled == true) runCatching {
            val s = adapter.bluetoothLeScanner ?: error("indisponibil"); val cb = object : ScanCallback() {
                override fun onScanResult(type: Int, r: ScanResult) { if (callback !== this) return; val d = r.scanRecord?.getServiceData(uuid) ?: return
                    if (book.bluetooth(r.device.address, d, r.rssi, System.currentTimeMillis())) heard() }
                override fun onScanFailed(code: Int) { if (callback !== this) return; bleOk = false; AppLog.problem("DRONE", "Scanarea Bluetooth a eșuat: cod $code"); state() }
            }
            val set = ScanSettings.Builder().setScanMode(PowerMode.now(a).bleScan); if (adapter.isLeExtendedAdvertisingSupported) set.setLegacy(false).setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
            callback = cb; scanner = s; s.startScan(listOf(ScanFilter.Builder().setServiceData(uuid, byteArrayOf(0x0d)).build()), set.build(), cb); bleOk = true
        }.onFailure { callback = null; scanner = null; AppLog.problem("DRONE", "Bluetooth: ${it.message ?: it.javaClass.simpleName}") }
        if (Build.VERSION.SDK_INT >= 30) runCatching {
            val r = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (receiver === this) readWifi() } }
            val f = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION); if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else a.registerReceiver(r, f); receiver = r; main.post(wifiScan)
        }
        AppLog.note("DRONE", "Căutare pornită • Bluetooth ${if (bleOk) "da" else "nu"} • distanță mare ${if (adapter?.isLeCodedPhySupported == true) "da" else "nu"}")
        locate {}; main.post(tick)
    }
    // Android allows four Wi-Fi scans in two minutes.
    @Suppress("DEPRECATION") private val wifiScan = object : Runnable { override fun run() { if (!running) return; runCatching { wifi.startScan() }; main.postDelayed(this, 32_000) } }
    private fun readWifi() { if (Build.VERSION.SDK_INT < 30) return; val now = System.currentTimeMillis(); var any = false
        runCatching { for (r in wifi.scanResults) { val at = now - (SystemClock.elapsedRealtime() - r.timestamp / 1000); if (now - at > 40_000) continue
            for (e in r.informationElements) if (e.id == 221) { val b = e.getBytes(); val x = ByteArray(b.remaining()); b.get(x); if (book.wifi(r.BSSID.orEmpty(), x, r.level, at)) any = true } } }.onFailure { AppLog.problem("DRONE", "Wi-Fi: ${it.javaClass.simpleName}") }
        if (any) heard() }
    private var dirty = false; private val refresh = Runnable { dirty = false; draw() }
    private fun heard() { if (!dirty) { dirty = true; main.postDelayed(refresh, 900) } }
    private val tick = object : Runnable { override fun run() { if (!running) return; state(); draw(); main.postDelayed(this, 5000) } }
    private fun state() { val s = (SystemClock.elapsedRealtime() - began) / 1000; val n = book.size
        val deaf = running && !bleOk && receiver == null
        big?.text = if (deaf) "Căutarea nu poate porni" else if (running) "Căutare pornită" else "Căutare oprită"; busy?.visibility = if (running && !deaf) View.VISIBLE else View.GONE
        bar?.background = ui.shape(if (running && !deaf) ui.accentSoft else ui.surface2, 14, if (deaf) AppTheme.palette.danger else if (running) ui.accent else null)
        status?.text = if (!running) (if (began == 0L) "Apasă „Caută drone”. Continuă până o oprești sau ieși din pagină." else "Găsite: $n ${if (n == 1) "dronă" else "drone"}") else "Ascult ${if (bleOk) "Bluetooth" else ""}${if (receiver != null) (if (bleOk) " și " else "") + "Wi-Fi" else ""} de ${if (s < 60) "$s s" else "${s / 60} min"} • ${if (n == 0) "nicio dronă până acum" else if (n == 1) "o dronă" else "$n drone"}"
        if (running && !bleOk && receiver == null) status?.text = "Bluetooth este oprit sau indisponibil. Pornește-l și apasă din nou." }
    private fun locate(done: () -> Unit) { locator?.stop(); locator = StationLocator(a, { l, _ -> here = l; draw(true); done() }, { done() }).also { it.start() } }
    private fun ago(t: Long) = ((System.currentTimeMillis() - t) / 1000).coerceAtLeast(0).let { if (it < 60) "acum $it s" else "acum ${it / 60} min" }
    private fun distance(lat: Double?, lon: Double?): String { val l = here ?: return ""; if (lat == null || lon == null) return ""; val km = AprsProtocol.distance(l.latitude, l.longitude, lat, lon); return if (km < 1) "${(km * 1000).toInt()} m" else "%.1f km".format(km) }

    private fun draw(force: Boolean = false) {
        val out = list ?: return; val l = book.list(); val key = l.joinToString { "${it.address}${it.messages}${(System.currentTimeMillis() - it.at) / 10_000}" }; if (!force && key == shown) return; shown = key
        val points = ArrayList<AprsMapPoint>()
        for (d in l) { val id = d.id.ifBlank { d.address }; val lat = d.lat; val lon = d.lon; if (lat != null && lon != null) points += AprsMapPoint(id, d.id.takeLast(8).ifBlank { "Dronă" }, AprsPosition(lat, lon, '/', 'X'), "", d.at, false, d.trail.map { AprsPosition(it.first, it.second, '/', 'X') })
            val pa = d.pilotLat; val po = d.pilotLon; if (pa != null && po != null) points += AprsMapPoint("$id/pilot", d.pilotKind, AprsPosition(pa, po, '/', '['), "", d.at) }
        frame?.visibility = if (points.isEmpty()) View.GONE else View.VISIBLE
        here?.let { points += AprsMapPoint("own", "Eu", AprsPosition(it.latitude, it.longitude, '/', '['), "", it.time, true) }; map?.setPoints(points)
        out.removeAllViews()
        for (d in l) { val id = d.id.ifBlank { d.address }; val on = id in open; val c = ui.card(out, id); c.removeAllViews(); val old = System.currentTimeMillis() - d.at > 30_000; val away = distance(d.lat, d.lon)
            look.row(c, "pin", d.id.ifBlank { "Dronă fără identificator" }, d.type.ifBlank { "Dronă" } + if (d.status.isNotBlank()) " • ${d.status}" else "", listOf(if (old) "nu se mai aude • ${ago(d.at)}" else "", away.let { if (it.isBlank()) "" else "la $it" }, d.height?.let { "%.0f m ${d.heightAbove}".format(it) }.orEmpty()).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "Fără poziție deocamdată" },
                look.signal(when { old -> 0; d.rssi >= -60 -> 4; d.rssi >= -75 -> 3; d.rssi >= -88 -> 2; else -> 1 }, "${d.rssi} dBm"), on) { if (!open.add(id)) open.remove(id); draw(true) }
            if (!on) continue
            look.fact(c, d.idKind.replaceFirstChar { it.uppercase() }.ifBlank { "Identificator" }, d.id); look.fact(c, "Operator", d.operatorId); look.fact(c, "Descriere", d.note)
            look.fact(c, "Distanță până la dronă", away); look.fact(c, "Poziție", d.lat?.let { "%.5f, %.5f".format(java.util.Locale.ROOT, it, d.lon) }.orEmpty())
            look.fact(c, "Altitudine", d.altitude?.let { "%.0f m față de nivelul de referință".format(it) }.orEmpty()); look.fact(c, "Înălțime", d.height?.let { "%.0f m ${d.heightAbove}".format(it) }.orEmpty())
            look.fact(c, "Viteză", d.speed?.let { "%.0f km/h".format(it * 3.6) }.orEmpty()); look.fact(c, "Urcă / coboară", d.climb?.let { "%+.1f m/s".format(it) }.orEmpty()); look.fact(c, "Direcție", d.course?.let { "$it°" }.orEmpty())
            look.fact(c, d.pilotKind.ifBlank { "Pilot" }, d.pilotLat?.let { "%.5f, %.5f".format(java.util.Locale.ROOT, it, d.pilotLon) + distance(it, d.pilotLon).let { k -> if (k.isBlank()) "" else " • la $k" } }.orEmpty())
            look.fact(c, "Recepționat prin", d.via.joinToString(" și ") + " • " + ago(d.at)); look.fact(c, "Mesaje", d.messages.toString()) }
        if (l.isNotEmpty()) state()
    }
    private fun stopRadio() { main.removeCallbacks(wifiScan); main.removeCallbacks(tick); main.removeCallbacks(refresh); dirty = false; running = false
        callback?.let { cb -> callback = null; runCatching { scanner?.stopScan(cb) } }; scanner = null; receiver?.let { r -> receiver = null; runCatching { a.unregisterReceiver(r) } }; locator?.stop(); locator = null }
    override fun pause() { val was = running; stopRadio(); if (was) { AppLog.note("DRONE", "Căutare oprită • ${book.size} drone"); state() } }
    override fun close() { pause(); main.removeCallbacksAndMessages(null); map?.close(); map = null; list = null; status = null; frame = null }
    companion object { private val uuid = ParcelUuid.fromString("0000fffa-0000-1000-8000-00805f9b34fb") }
}
