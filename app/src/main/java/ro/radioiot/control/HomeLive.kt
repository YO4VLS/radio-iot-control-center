package ro.radioiot.control

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Short live facts for the home cards. Slow sources are read on one worker; views change only on the main thread. */
class HomeLive(private val a: Activity, private val ui: PanelUi) {
    private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor()
    private val views = HashMap<String, TextView>(); private val base = HashMap<String, String>(); private var glyph: LinearLayout? = null; private var weather: ((String) -> Unit)? = null
    private var closed = false; private var active = false
    private var weatherAt = 0L; private var satAt = 0L; private var countsAt = 0L; private var rolink: RoLinkLive? = null; private var talks: List<RoLinkTalk>? = null; private var talksLive = false; private var symbol: String? = null
    fun close() { closed = true; rolink?.close(); rolink = null; active = false; follower.close(); main.removeCallbacksAndMessages(null); io.shutdownNow() }
    fun pause() { active = false; follower.pause(); rolink?.close(); rolink = null; talksLive = false; main.removeCallbacks(tick); main.removeCallbacks(connect) }
    fun resume() { if (closed || active) return; active = true; main.post(tick); main.postDelayed(connect, 1500) }
    /** [description] is shown while there is nothing live to say. */
    fun attach(module: String, line: TextView, description: String) {
        line.tag = "live:$module"; line.fontFeatureSettings = "tnum"; views[module] = line; base[module] = description
        last[module]?.let { show(module, it.first, it.second) }
    }
    fun attachWeather(icon: LinearLayout, write: (String) -> Unit) { glyph = icon; weather = write; symbol = null; weatherAt = 0; last["Meteo"]?.let { write(it.first) } }
    /** The weather keeps its own place when the cards are rearranged. */
    fun clear() { views.clear(); base.clear() }
    fun show(module: String, text: String, color: Int = ui.fg) {
        last[module] = text to color; if (module == "Meteo" && text.isNotBlank()) weather?.invoke(text)
        val v = views[module] ?: return; val s = text.ifBlank { base[module].orEmpty() }; val c = if (text.isBlank()) ui.muted else color
        if (v.text.toString() != s) v.text = s
        if (v.currentTextColor != c) v.setTextColor(c)
    }
    private fun work(f: () -> Unit) { if (!io.isShutdown) io.execute { runCatching(f) } }
    private fun ui(f: () -> Unit) = main.post { if (!closed) f() }
    private val connect = Runnable { if (active && !closed) listen() }
    private val tick = object : Runnable { override fun run() {
        if (closed || !active) return
        val now = System.currentTimeMillis()
        if (now - weatherAt > 60_000) { weatherAt = now; weather() }
        if (now - satAt > 60_000) { satAt = now; satellites() }
        if (now - countsAt > 20_000) { countsAt = now; counts() }
        showTalks(now)
        hf(now)
        main.postDelayed(this, 5000)
    } }
    private var hfAt = 0L
    /** Real reports when the user allowed them, otherwise the beacon that transmits now. */
    private fun hf(now: Long) {
        fun beacon() = "Acum pe 14,100 MHz: " + HfBeacons.station(System.currentTimeMillis(), 0).let { "${it.first}, ${it.second}" }
        if (!HfLive.accepted(a) || HfLive.locator(a) == null) { show("HF și propagare", beacon()); return }
        if (now - hfAt < 60_000) return; hfAt = now
        work { val r = runCatching { HfLive.refresh(a.applicationContext) }.getOrNull() ?: HfLive.cached(a); val fresh = r != null && System.currentTimeMillis() - r.at < 3_600_000L
            ui { show("HF și propagare", if (fresh) HfLive.short(r!!.rows) + "\nVerificat la " + java.text.SimpleDateFormat("HH:mm", Locale.ROOT).format(java.util.Date(r.at)) else beacon()) } }
    }
    private val follower = MetPlace.Follower(a) { if (active) weather() }
    private fun weather() {
        val p = MetPlace.prefs(a); val accepted = MetPlace.accepted(p); follower.tick(); val at = MetPlace.read(p)
        work {
            // MET's own expiry time decides when a new download is allowed; until then this is a local read.
            // The stored forecast is shown at once; a slow or missing connection does not leave the card empty.
            val old = if (accepted && at != null) MetClient.cached(a, at.lat, at.lon) else null; if (old != null) write(old, at, p, accepted)
            if (accepted && at != null && (old == null || old.expires <= System.currentTimeMillis())) write(runCatching { MetClient.fetch(a.applicationContext, at.lat, at.lon) }.getOrNull() ?: old, at, p, accepted) else if (old == null) write(null, at, p, accepted)
        }
    }
    private fun write(c: MetClient.Cache?, at: MetPlace.Place?, p: android.content.SharedPreferences, accepted: Boolean) {
            val station = WeatherData.outdoor(System.currentTimeMillis())
            ui {
                val now = System.currentTimeMillis(); val point = c?.let { MetMath.nearest(it.data.points, now) }?.takeIf { kotlin.math.abs(it.time - now) <= WeatherUpdates.NEAR }
                val text = when { point != null -> weatherLine(point) + "\n" + at!!.name + " • actualizat la " + WeatherUpdates.time(c!!.retrieved, now) + (if (station.isBlank()) "" else " • Senzor: $station"); station.isNotBlank() -> "Senzor: $station"; accepted && at == null -> if (!MetPlace.auto(p)) "Atinge și alege un loc" else if (StationLocator.allowed(a)) "Caut poziția telefonului…" else "Atinge și permite locația sau alege un oraș"; accepted && c != null -> "Prognoza salvată este veche, de la ${WeatherUpdates.time(c.retrieved, now)} • reîncerc"; accepted -> "Prognoză indisponibilă • reîncerc"; else -> "Atinge pentru prognoza din locul tău" }
                show("Meteo", text, if (point == null && station.isBlank()) ui.muted else ui.fg)
                if (point != null && symbol != point.symbol) glyph?.let { box -> symbol = point.symbol; box.removeAllViews(); box.addView(MetWeatherGlyph(a, point.symbol), LinearLayout.LayoutParams(ui.dp(58), ui.dp(52))) }
            }
    }
    private fun satellites() {
        val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE); val loc = prefs.getString("hamLocator", "").orEmpty(); val id = prefs.getInt("satId", 25544)
        work {
            val now = System.currentTimeMillis(); val f = File(a.filesDir, "satellites/gp.csv"); if (!f.exists()) return@work
            val o = OrbitData.parse(f.readText()).let { l -> l.firstOrNull { it.id == id } ?: l.firstOrNull { it.id == 25544 } } ?: return@work
            val text = runCatching { HamMath.center(loc) }.getOrNull()?.let { (y, x) -> runCatching { SatMath.passes(Sgp4(o), now, 24, y, x, 5.0).firstOrNull() }.getOrNull()?.let { passLine(o.name, it, now) } } ?: if (loc.isBlank()) "Setează locatorul pentru treceri" else return@work
            ui { show("Sateliți și QO-100", text) }
        }
    }
    private fun counts() = work {
        val q = QsoStore(File(a.filesDir, "qso/log.adi")).let { runCatching { it.load().size }.getOrDefault(0) }
        val b = a.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra("level", -1) ?: -1; val scale = b?.getIntExtra("scale", 100) ?: 100; val temp = (b?.getIntExtra("temperature", 0) ?: 0) / 10.0
        val errors = CrashJournal.read(a).isNotBlank(); val problems = AppLog.problems(a).size
        ui {
            if (q > 0) show("Unelte radioamator", "$q QSO în jurnal")
            if (level >= 0) show("Diagnostic telefon", "Baterie ${level * 100 / scale}%" + if (temp > 0) String.format(Locale.forLanguageTag("ro-RO"), " • %.0f °C", temp) else "")
            show("Diagnostice", if (errors) "Există erori în jurnal" else if (problems > 0) "$problems feluri de probleme notate" else "Nicio problemă notată", if (errors || problems > 0) AppTheme.palette.warn else ui.muted)
        }
    }
    /** Red means on air, as on the official page. */
    private fun showTalks(now: Long) { val l = talks ?: return; show("RoLink Live", RoLinkLive.line(l, now, talksLive), if (!talksLive) ui.muted else if (RoLinkLive.current(l).isEmpty()) ui.fg else AppTheme.palette.danger) }
    private fun listen() { rolink?.close(); rolink = RoLinkLive { l -> ui { if (!active) return@ui; talksLive = l != null; if (l != null) talks = l; if (talks == null) show("RoLink Live", "Server indisponibil • reîncerc", ui.muted) else showTalks(System.currentTimeMillis()) } }.also { it.start() } }
    companion object {
        private val last = HashMap<String, Pair<String, Int>>()
        private val ro = Locale.forLanguageTag("ro-RO")
        fun weatherLine(p: MetPoint) = listOfNotNull(p.temp?.let { "${it.roundToInt()} °C" }, MetMath.label(p.symbol).takeIf { p.symbol.isNotBlank() }, p.wind?.let { "vânt ${(it * 3.6).roundToInt()} km/h" }, p.precipitation?.takeIf { it > 0 }?.let { String.format(ro, "%.1f mm", it) }).joinToString(" • ")
        fun passLine(name: String, p: SatPass, now: Long): String { val h = java.text.SimpleDateFormat("HH:mm", Locale.ROOT).format(java.util.Date(p.start)); val n = name.substringBefore(" (").take(18)
            return if (p.start <= now) "$n este deasupra acum" else "$n la $h • max ${p.maxElevation.roundToInt()}°" }
    }
}
