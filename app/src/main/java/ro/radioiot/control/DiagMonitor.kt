package ro.radioiot.control

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.*
import java.io.File
import java.util.concurrent.Executors

/**
 * Measures while something works (reception, tracker, mesh node, disk) or while the page is open, and stops by itself.
 * It keeps no wake lock: with the phone asleep there are simply fewer points. Everything runs on the main thread, except reading and saving.
 */
internal object DiagMonitor {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "RadioIoT-diag").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private var app: Context? = null
    private var running = false
    private var loaded = false
    /** A service calls before its work shows as active, so the monitor waits a little for it. */
    private var until = 0L
    val live = DiagTrack()
    private var session = DiagTrack(); private var what = ""; private var began = 0L; private var saved = 0L
    var history: List<DiagSession> = emptyList(); private set
    /** The page that shows the values; it is told after every point. */
    var page: (() -> Unit)? = null
        set(v) { field = v; if (v != null) app?.let { wake(it) } }
    private var rawLost = 0L; private var rawBreaks = 0L; private var lost = 0L; private var breaks = 0L
    private val tick = object : Runnable { override fun run() { step() } }

    /** May be called from any thread. */
    fun wake(c: Context) { val x = c.applicationContext; main.post { app = x; load(x); until = SystemClock.elapsedRealtime() + 60_000; if (!running) { running = true; step() } else if (page != null) { main.removeCallbacks(tick); main.postDelayed(tick, 1000) } } }
    private fun load(c: Context) { if (loaded) return; loaded = true; worker.execute { val l = runCatching { DiagSession.decode(file(c).readText()) }.getOrDefault(emptyList()); main.post { history = (l + history).takeLast(DiagSession.KEEP); page?.invoke() } } }
    private fun file(c: Context) = File(c.filesDir, "diag_sessions.json")
    fun clear() { history = emptyList(); app?.let { c -> worker.execute { file(c).delete() } }; page?.invoke() }

    private fun activity(): String { val l = ArrayList<String>(); val s = SdrPlayback.snapshot
        if (s.active) l += s.config?.title ?: "SDR"; if (AprsTrackerState.active) l += "tracker APRS"; if (MeshHub.slots.any { it.busy } || MeshtasticHub.slots.any { it.busy }) l += "mesh"; if (DiskJob.background) l += "disc USB"
        return l.joinToString(" + ") }

    private fun step() {
        main.removeCallbacks(tick); val c = app ?: return; val now = activity()
        if (now.isEmpty() && page == null && SystemClock.elapsedRealtime() > until) { finish(); running = false; return }
        val s = SdrPlayback.snapshot
        // The counters of a new receiver or player start again from zero.
        fun grow(new: Long, old: Long) = if (new >= old) new - old else new
        if (s.active) { lost += grow(s.lost, rawLost); rawLost = s.lost; val b = (s.underruns ?: 0).toLong(); breaks += grow(b, rawBreaks); rawBreaks = b } else { rawLost = 0; rawBreaks = 0 }
        val flow = s.config?.rate?.takeIf { s.active && s.flow > 0 }?.let { s.flow * 100 / it }; val l = lost; val b = breaks
        worker.execute { val p = runCatching { sample(c, flow, l, b) }.getOrNull(); main.post { if (p != null) add(p, now) } }
        main.postDelayed(tick, if (page != null || s.active) 10_000 else 30_000)
    }
    private fun sample(c: Context, flow: Double?, lost: Long, breaks: Long): DiagPoint {
        val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)); fun x(k: String) = b?.takeIf { it.hasExtra(k) }?.getIntExtra(k, 0)
        val plugged = (x(BatteryManager.EXTRA_PLUGGED) ?: 0) != 0; val scale = x(BatteryManager.EXTRA_SCALE)?.takeIf { it > 0 }
        val raw = runCatching { c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }.getOrNull()
        return DiagPoint(SystemClock.elapsedRealtime(), Process.getElapsedCpuTime(), DiagPower.mw(raw, x(BatteryManager.EXTRA_VOLTAGE), plugged), x(BatteryManager.EXTRA_LEVEL)?.let { v -> scale?.let { v * 100 / it } }, plugged,
            x(BatteryManager.EXTRA_TEMPERATURE), if (Build.VERSION.SDK_INT >= 29) runCatching { c.getSystemService(PowerManager::class.java).currentThermalStatus }.getOrNull() else null, flow, lost, breaks)
    }
    private fun add(p: DiagPoint, now: String) {
        // After a long pause the old curve no longer belongs to what is measured now.
        live.points.lastOrNull()?.let { if (p.at - it.at > 900_000) live.clear() }; live.add(p)
        if (now != what) { finish(); what = now; began = System.currentTimeMillis() }
        if (now.isNotEmpty()) { session.add(p); if (p.at - saved > 300_000) { saved = p.at; store(DiagSession.of(began, what, session.points)) } }
        page?.invoke()
    }
    private fun finish() { val d = if (what.isEmpty()) null else DiagSession.of(began, what, session.points); if (d != null) { history = (history + d).takeLast(DiagSession.KEEP); store(null); AppLog.note("DIAG", "$what: ${d.text()}") }; session = DiagTrack(); what = "" }
    /** [open] is the session still running, saved as it is so that a killed process does not lose it. */
    private fun store(open: DiagSession?) { val c = app ?: return; val l = history + listOfNotNull(open); worker.execute { runCatching { val t = File(c.filesDir, "diag_sessions.tmp"); t.writeText(DiagSession.encode(l)); check(t.renameTo(file(c))) } } }
    fun current(): Pair<String, DiagSession>? = if (what.isEmpty()) null else DiagSession.of(began, what, session.points)?.let { what to it }

    class Links(val rows: List<Pair<String, String>>, val state: DiagState)
    /** State of the connections now. The name of the network and the addresses are not read. */
    fun links(c: Context, ha: List<Pair<String, HaReport?>>, faults: List<String>): Links { val rows = ArrayList<Pair<String, String>>(); val t = AprsTrackerState; val s = SdrPlayback.snapshot
        val usb = runCatching { c.getSystemService(android.hardware.usb.UsbManager::class.java).deviceList.size }.getOrNull(); rows += "USB" to when (usb) { null -> "indisponibil"; 0 -> "niciun dispozitiv"; 1 -> "un dispozitiv"; else -> "$usb dispozitive" }
        DeviceUse.all().let { l -> if (l.isNotEmpty()) rows += "Aparate deschise" to l.joinToString("\n") { (if (it.key.startsWith("usb:")) "USB" else "Bluetooth") + " • " + it.owner + " • de la " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(it.since)) } }
        val on = runCatching { c.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled }.getOrNull(); rows += "Bluetooth" to when (on) { null -> "indisponibil"; true -> "pornit"; else -> "oprit" } + (t.signal?.let { ", stație $it" } ?: "")
        val m = c.getSystemService(ConnectivityManager::class.java); val n = runCatching { m.getNetworkCapabilities(m.activeNetwork) }.getOrNull(); val online = n?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false
        val kind = when { n == null -> "fără rețea"; n.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"; n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi" + (if (Build.VERSION.SDK_INT >= 29) n.signalStrength.takeIf { it in -120..-1 }?.let { ", $it dBm" } ?: "" else ""); n.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "date mobile"; n.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "cablu Ethernet"; else -> "altă rețea" }
        rows += "Rețea" to kind + if (n == null) "" else if (online) ", internet confirmat" else ", internet neconfirmat"
        if (s.active && s.config?.source == "tcp") rows += "RTL-TCP" to if (s.flow > 0) "primește flux" else "fără flux"
        if (t.active && t.net) rows += "APRS-IS" to t.status(false); if (t.active && t.rf) rows += "Stație APRS" to t.status(true)
        val wall = System.currentTimeMillis(); val mesh = ArrayList<Pair<String, MeshHealth>>()
        fun mesh(name: String, status: String, h: MeshHealth?) { val more = h?.text().orEmpty(); rows += name to status + if (more.isEmpty()) "" else "\n$more"; if (h != null) mesh += name to h }
        MeshHub.slots.filter { it.busy }.forEach { x -> x.node.refreshStats(); mesh("MeshCore ${x.index + 1}", x.status, if (x.loaded) MeshHealth.of(x.node, wall) else null) }
        MeshtasticHub.slots.filter { it.busy }.forEach { x -> mesh("Meshtastic ${x.index + 1}", x.status, if (x.loaded) MeshHealth.of(x.node, wall) else null) }
        val net = NetDelay.rows(SystemClock.elapsedRealtime()); net.forEach { r -> rows += "TCP • ${r.name}" to r.text() }
        return Links(rows, DiagState(s.active, s.rf, s.cause, online, t.active && t.net, t.signal?.substringBefore(" dBm")?.toIntOrNull(), t.active && t.rf && !t.verified(true), ha, faults,
            MeshHub.slots.count { it.searching } + MeshtasticHub.slots.count { it.searching }, mesh, net)) }
}
