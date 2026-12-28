package ro.radioiot.control

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.os.SystemClock
import android.widget.TextView
import java.io.File
import java.util.Locale

/** Toast that also leaves a trace in the log when it tells the user about a failure. */
object Notice {
    const val LENGTH_LONG = android.widget.Toast.LENGTH_LONG; const val LENGTH_SHORT = android.widget.Toast.LENGTH_SHORT
    fun makeText(c: Context, s: CharSequence?, length: Int): android.widget.Toast { if (s != null) AppLog.shown(s); return android.widget.Toast.makeText(c, Tr.of(s), length) }
}

/** Text whose later changes are status messages; those that report a failure are noted. Text present from the start is not. */
@SuppressLint("ViewConstructor")
class StatusText(c: Context, /** Text of other people: names and messages are never translated. */ private val raw: Boolean = false) : TextView(c) {
    private var source: CharSequence? = null
    override fun setText(s: CharSequence?, t: BufferType?) { if (Tr.english && !raw && s is String) { if (s == source) return; source = s; super.setText(Tr.of(s), t) } else { source = null; super.setText(s, t) } }
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, after: Int) {
        super.onTextChanged(s, start, before, after)
        // Also called by the constructor of TextView, before the view is attached.
        if (s != null && isAttachedToWindow) AppLog.shown(source ?: s)
    }
}

/** Plain-language meaning of the reason Android gives for a finished process. */
object ExitText {
    /** Text and whether it points to a problem of the application. */
    fun describe(reason: Int, status: Int, visible: Boolean): Pair<String, Boolean> = when (reason) {
        1 -> "aplicația s-a închis singură" to false
        2 -> (if (visible) "oprită de sistem cât era folosită (semnal $status)" else "oprită de sistem în fundal (semnal $status)") to visible
        3 -> (if (visible) "oprită din lipsă de memorie cât era folosită" else "oprită în fundal, memorie puțină pe telefon") to visible
        4 -> "eroare a aplicației (Java/Kotlin)" to true
        5 -> "cădere în codul nativ, de exemplu SDR (semnal $status)" to true
        6 -> "aplicația nu a mai răspuns (ANR)" to true
        7 -> "pornire eșuată a aplicației" to true
        8 -> "oprită după schimbarea unei permisiuni" to false
        9 -> "oprită pentru consum prea mare de resurse" to true
        10 -> "închisă de utilizator din lista de aplicații sau din Setări" to false
        11 -> "utilizatorul telefonului a fost oprit" to false
        12 -> "o componentă de care depinde s-a oprit" to visible
        13 -> "oprită de sistem din alt motiv" to visible
        14 -> "înghețată în fundal și oprită de sistem" to false
        15 -> "starea aplicației a fost schimbată de sistem" to false
        16 -> "oprită pentru actualizare" to false
        else -> "motiv necunoscut ($reason)" to visible
    }
    /** The first frames of the main thread out of an ANR trace. */
    fun mainThread(trace: String, limit: Int = 8): String =
        trace.substringAfter("\"main\"", "").substringBefore("\n\n").lines().map { it.trim() }.filter { it.startsWith("at ") || it.startsWith("- waiting") || it.startsWith("- locked") || it.startsWith("native:") }
            .take(limit).joinToString(" <- ") { it.removePrefix("at ") }
    /** Android stores native crashes as a binary record; only readable library and signal names are taken from it. */
    fun readable(b: ByteArray, limit: Int = 10): String {
        val out = LinkedHashSet<String>(); val s = StringBuilder()
        fun end() { if (s.length in 5..160) { val t = s.toString(); if (t.startsWith("SIG") || t.startsWith("SEGV") || t.contains("abort", true) || t.endsWith(".so")) out += t.substringAfterLast('/') }; s.setLength(0) }
        for (x in b) { val c = x.toInt() and 255; if (c in 32..126) { if (s.length <= 160) s.append(c.toChar()) } else end(); if (out.size >= limit) break }
        end(); return out.take(limit).joinToString(", ")
    }
}

/** Watches the whole application while it runs: earlier exits, frozen interface, memory, network, foreground changes. */
object BetaWatch {
    private const val STALL = 2000L
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var visible = false
    @Volatile private var answered = 0L
    private var thread: Thread? = null

    fun start(app: Application) {
        AppLog.app = app
        val prefs = app.getSharedPreferences("beta_log", 0); val version = appVersion(app); val before = prefs.getString("version", null)
        if (before != version) { AppLog.newVersion(); AppLog.event(app, "APP", if (before == null) "jurnal beta pornit în v$version" else "actualizat de la v$before la v$version"); prefs.edit().putString("version", version).apply() }
        val interrupted = prefs.getBoolean("visible", false); prefs.edit().putBoolean("visible", false).apply()
        Thread { runCatching { exits(app, interrupted) }.onFailure { AppLog.error(app, "Motivul închiderii", it) } }.apply { isDaemon = true; name = "RadioIoT-exits" }.start()
        runCatching { network(app) }.onFailure { AppLog.error(app, "Urmărire rețea", it) }
    }
    private fun exits(app: Application, interrupted: Boolean) {
        if (Build.VERSION.SDK_INT < 30) { if (interrupted && !AppExit.byButton(app.getSharedPreferences("beta_log", 0).getLong("userExit", 0), System.currentTimeMillis())) AppLog.problem("ÎNCHIDERE", "sesiunea trecută s-a întrerupt cât aplicația era pe ecran"); return }
        val prefs = app.getSharedPreferences("beta_log", 0); val seen = prefs.getLong("exitSeen", 0)
        val list = app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(app.packageName, 0, 12).filter { it.timestamp > seen }.sortedBy { it.timestamp }
        for (x in list) {
            val shown = x.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
            val (why, bad) = if (AppExit.byButton(prefs.getLong("userExit", 0), x.timestamp) && x.processName == app.packageName) "închisă de tine cu butonul Închide" to false else ExitText.describe(x.reason, x.status, shown)
            val detail = when (x.reason) {
                ApplicationExitInfo.REASON_ANR -> runCatching { x.traceInputStream?.use { ExitText.mainThread(String(limited(it, 400_000))) } }.getOrNull()
                ApplicationExitInfo.REASON_CRASH_NATIVE -> runCatching { x.traceInputStream?.use { ExitText.readable(limited(it, 2_000_000)) } }.getOrNull()
                else -> null
            }
            val text = AppLog.time(x.timestamp) + ": " + why + (if (x.processName != app.packageName) " (proces ${x.processName.substringAfterLast(':')})" else "") +
                (if (x.pss > 0) ", memorie ${x.pss / 1024} MB" else "") + x.description?.takeIf { it.isNotBlank() }?.let { " · ${it.take(120)}" }.orEmpty() + detail?.takeIf { it.isNotBlank() }?.let { " [$it]" }.orEmpty()
            if (bad) AppLog.problem("ÎNCHIDERE", text) else AppLog.event(app, "ÎNCHIDERE", text)
        }
        list.lastOrNull()?.let { prefs.edit().putLong("exitSeen", it.timestamp).apply() }
    }
    private fun limited(i: java.io.InputStream, max: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(16384); while (o.size() < max) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n) }; return o.toByteArray() }

    private fun network(app: Application) {
        val m = app.getSystemService(ConnectivityManager::class.java); var last = ""
        fun say(s: String) { if (s != last) { last = s; AppLog.event(app, "INTERNET", s) } }
        m.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = say(describe(c))
            override fun onLost(n: Network) = say("fără conexiune")
            override fun onBlockedStatusChanged(n: Network, blocked: Boolean) { if (blocked && visible) say("Android blochează internetul aplicației (economisire date sau baterie)") }
        })
    }
    fun describe(c: NetworkCapabilities): String = listOf(NetworkCapabilities.TRANSPORT_VPN to "VPN", NetworkCapabilities.TRANSPORT_WIFI to "Wi-Fi", NetworkCapabilities.TRANSPORT_CELLULAR to "date mobile", NetworkCapabilities.TRANSPORT_ETHERNET to "cablu")
        .filter { c.hasTransport(it.first) }.joinToString(" + ") { it.second }.ifBlank { "rețea" } + if (c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) ", cu internet" else ", internet neconfirmat"

    fun foreground(c: Context, on: Boolean) {
        if (visible == on) return; visible = on
        AppLog.event(c, "APP", if (on) "pe ecran" else "în fundal"); c.getSharedPreferences("beta_log", 0).edit().putBoolean("visible", on).apply()
        thread?.interrupt(); thread = null
        if (on) { answered = SystemClock.uptimeMillis(); thread = Thread(::watch, "RadioIoT-watch").apply { isDaemon = true; start() } }
    }
    /** A main thread that does not answer for two seconds is what the user feels as a frozen screen. */
    private fun watch() {
        val me = Thread.currentThread(); var asked = answered; var where: String? = null
        try { while (visible && !me.isInterrupted) {
            if (answered >= asked) {
                where?.let { AppLog.problem("BLOCAJ", "ecranul ${AppLog.screen} nu a răspuns ${String.format(Locale.US, "%.1f", (answered - asked) / 1000.0)} s [$it]") }; where = null
                asked = SystemClock.uptimeMillis(); val at = asked; main.post { answered = maxOf(SystemClock.uptimeMillis(), at) }
            } else if (where == null && SystemClock.uptimeMillis() - asked > STALL) {
                where = Looper.getMainLooper().thread.stackTrace.let { s -> (s.take(4) + s.filter { it.className.startsWith("ro.radioiot") }.take(3)).distinct() }.joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
                AppLog.event(AppLog.app ?: return, "BLOCAJ", "ecranul ${AppLog.screen} nu răspunde [$where]")
            }
            Thread.sleep(500)
        } } catch (_: InterruptedException) {}
    }
    fun memory(level: String) { val r = Runtime.getRuntime(); AppLog.problem("MEMORIE", "$level; aplicația folosește ${(r.totalMemory() - r.freeMemory()) shr 20} din ${r.maxMemory() shr 20} MB") }
}

/** Conditions on the phone that most often explain a function that does not work. Nothing is sent and no device is contacted. */
object SelfCheck {
    enum class State(val mark: String) { OK("✓"), NOTE("•"), BAD("!") }
    class Item(val name: String, val state: State, val text: String) { val line get() = "${state.mark} $name: $text" }

    fun run(c: Context): List<Item> {
        val out = ArrayList<Item>()
        fun add(name: String, f: () -> Pair<State, String>) { out += runCatching(f).fold({ Item(name, it.first, it.second) }, { Item(name, State.BAD, "verificare eșuată: ${it.javaClass.simpleName}") }) }
        fun has(p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        add("Internet") { val m = c.getSystemService(ConnectivityManager::class.java); val n = m.activeNetwork?.let(m::getNetworkCapabilities)
            if (n == null) State.BAD to "telefonul nu are conexiune" else (if (n.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) State.OK else State.BAD) to BetaWatch.describe(n) }
        add("Spațiu liber") { val mb = StatFs(c.filesDir.path).availableBytes shr 20; (if (mb < 300) State.BAD else State.OK) to if (mb > 2048) "${mb / 1024} GB" else "$mb MB" }
        add("Memorie") { val i = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }; (if (i.lowMemory) State.BAD else State.OK) to "${i.availMem shr 20} MB liberi din ${i.totalMem shr 20}" }
        add("Scriere fișiere") { val f = File(c.filesDir, "selfcheck.tmp"); f.writeText("ok"); val good = f.readText() == "ok"; f.delete(); (if (good) State.OK else State.BAD) to if (good) "funcționează" else "fișierul scris nu se poate citi" }
        add("Baterie") { val p = c.getSystemService(PowerManager::class.java)
            when { p.isPowerSaveMode -> State.NOTE to "economisirea bateriei este pornită; poate opri recepția și alertele"; p.isIgnoringBatteryOptimizations(c.packageName) -> State.OK to "aplicația nu este restricționată"; else -> State.NOTE to "optimizată de Android; poate opri funcțiile cu ecranul stins" } }
        add("Notificări") { if (c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) State.OK to "permise" else State.NOTE to "oprite; alertele nu se văd" }
        add("Alarme exacte") { if (Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) State.OK to "permise" else State.NOTE to "nepermise; alertele de sateliți pot întârzia" }
        add("Locație") { val on = c.getSystemService(LocationManager::class.java).let { if (Build.VERSION.SDK_INT >= 28) it.isLocationEnabled else it.getProviders(true).isNotEmpty() }
            when { !has(android.Manifest.permission.ACCESS_COARSE_LOCATION) -> State.NOTE to "nepermisă; lipsesc harta, scanarea Wi-Fi și 4G/5G"; !on -> State.NOTE to "permisă, dar oprită din telefon"; !has(android.Manifest.permission.ACCESS_FINE_LOCATION) -> State.NOTE to "numai aproximativă"; else -> State.OK to "precisă și pornită" + if (OwnPlace.always(c)) ", și în fundal" else ", numai cu aplicația deschisă" } }
        add("Bluetooth") { val b = c.getSystemService(BluetoothManager::class.java)?.adapter
            when { b == null -> State.NOTE to "telefonul nu are"; Build.VERSION.SDK_INT >= 31 && !(has(android.Manifest.permission.BLUETOOTH_SCAN) && has(android.Manifest.permission.BLUETOOTH_CONNECT)) -> State.NOTE to "nepermis; MeshCore, TNC și scanarea nu merg"; !b.isEnabled -> State.NOTE to "oprit"; else -> State.OK to "permis și pornit" } }
        add("Microfon") { if (has(android.Manifest.permission.RECORD_AUDIO)) State.OK to "permis" else State.NOTE to "nepermis; decodarea din sunet nu merge" }
        add("Volum media") { val m = c.getSystemService(android.media.AudioManager::class.java); val v = m.getStreamVolume(android.media.AudioManager.STREAM_MUSIC); (if (v == 0) State.NOTE else State.OK) to "$v din ${m.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)}" + if (v == 0) "; SDR nu se aude" else "" }
        add("USB") { val t = LogTrail.usb(c); (if (t.startsWith("lista")) State.BAD else if (t.startsWith("telefonul nu") || "nepermis" in t) State.NOTE else State.OK) to t }
        add("Pagini web") { val p = android.webkit.WebView.getCurrentWebViewPackage(); if (p == null) State.BAD to "Android WebView lipsește; SDR online nu merge" else State.OK to "WebView ${p.versionName}" }
        return out
    }
}

/** Memory warnings of the whole process. */
class BetaMemory : android.content.ComponentCallbacks2 {
    override fun onConfigurationChanged(c: android.content.res.Configuration) {}
    @Deprecated("Deprecated in Java") override fun onLowMemory() = BetaWatch.memory("telefonul a rămas aproape fără memorie")
    @Suppress("DEPRECATION") override fun onTrimMemory(level: Int) { if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) BetaWatch.memory("memorie foarte puțină cât aplicația rulează") }
}
