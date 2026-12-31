package ro.radioiot.control

import android.Manifest
import android.app.*
import android.app.job.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.LinearLayout
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Every notification the user can hear. The mode is chosen separately for each one. */
enum class AlertKind(val id: String, val label: String, val detail: String, val start: Int, val open: String) {
    SAT("sat_pass", "Treceri de sateliți", "Pentru sateliții bifați în ecranul Sateliți.", 2, "Sateliți și QO-100"),
    STORM("wx_storm", "Furtună", "Descărcări electrice în prognoză. Bun de știut și pentru antene.", 2, "Meteo"),
    WIND("wx_wind", "Vânt puternic", "Rafale peste limita aleasă.", 2, "Meteo"),
    FROST("wx_frost", "Îngheț", "Temperatură sub limita aleasă.", 1, "Meteo"),
    RAIN("wx_rain", "Ploaie multă", "Cantitate mare în 6 ore.", 1, "Meteo"),
    HEAT("wx_heat", "Caniculă", "Temperatură peste limita aleasă.", 1, "Meteo"),
    APRS("aprs_msg", "Mesaj APRS primit", "Mesaje pentru indicativul tău, cât timp rulează trackerul.", 2, "APRS"),
    MESH("mesh_msg", "Mesaj MeshCore sau Meshtastic primit", "Cât timp nodul este conectat, și cu ecranul stins.", 2, "Mesh"),
    FOLLOW("aprs_follow", "Indicativ urmărit", "Când este auzit pe APRS un indicativ pe care îl urmărești.", 2, "APRS"),
    PROP_DX("prop_dx", "Indicativ urmărit pe unde scurte", "Din rapoarte și DX Cluster. Le pornești în Propagare live.", 2, "Propagare live"),
    PROP_OPEN("prop_open", "Distanțe mari pe 6 m, 2 m, 70 cm", "Posibile deschideri ale benzilor înalte. Le pornești în Propagare live.", 2, "Propagare live"),
    APRS_FAR("aprs_far", "Legătură APRS neobișnuit de lungă", "Directă, prin radio, față de ce este normal în zona ta.", 1, "APRS"),
    DAB("dab_new", "Posibil multiplex DAB nou", "Cât timp rulează scanarea benzii DAB din Spectru panoramic.", 2, "Spectru panoramic")
}

/** 0 = off, 1 = shown without sound, 2 = with sound. */
object AlertCenter {
    const val PREFS = "alerts-v1"; val modes = listOf("Oprită", "Fără sunet", "Cu sunet")
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun mode(c: Context, k: AlertKind) = prefs(c).getInt(k.id, k.start).coerceIn(0, 2)
    fun set(c: Context, k: AlertKind, mode: Int) = prefs(c).edit().putInt(k.id, mode).apply()
    fun nightSilent(c: Context) = prefs(c).getBoolean("night", true)
    fun setNight(c: Context, v: Boolean) = prefs(c).edit().putBoolean("night", v).apply()
    /** What really happens now: at night a sound alert becomes a silent one if the user wants so. */
    fun effective(mode: Int, night: Boolean, nightSilent: Boolean) = if (mode == 2 && night && nightSilent) 1 else mode
    fun allowed(c: Context) = c.getSystemService(NotificationManager::class.java).areNotificationsEnabled() && (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    /** Asks for the permission once; afterwards only the system settings can change it. */
    fun ask(a: Activity) { if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED && !a.getPreferences(0).getBoolean("askedPost", false)) { a.getPreferences(0).edit().putBoolean("askedPost", true).apply(); a.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7991) }
        else a.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName)) }
    /** Android fixes the sound of a channel when it is created, so each alert has one channel with sound and one without. */
    fun channel(c: Context, k: AlertKind, mode: Int): String {
        val id = if (mode == 2) k.id else k.id + "_silent"
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id, k.label + if (mode == 2) "" else " (fără sunet)", if (mode == 2) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW))
        return id
    }
    /** Returns false when the alert is off or not permitted. */
    fun post(c: Context, k: AlertKind, tag: String, id: Int, title: String, text: String, open: Intent? = null, timeout: Long = 0): Boolean {
        val mode = effective(mode(c, k), SatAlerts.night(System.currentTimeMillis(), TimeZone.getDefault()), nightSilent(c)); if (mode == 0 || !allowed(c)) return false
        val intent = (open ?: Intent(c, MainActivity::class.java).putExtra("open_module", k.open)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(c, 8100 + k.ordinal * 1000 + id % 1000, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(c, channel(c, k, mode)).setSmallIcon(c.applicationInfo.icon).setContentTitle(Tr.of(title)).setContentText(Tr.of(text)).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(tap).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER)
        if (timeout > 0) b.setTimeoutAfter(timeout)
        c.getSystemService(NotificationManager::class.java).notify(tag, id, b.build()); return true
    }
}

data class WeatherLimits(val wind: Int = 60, val frost: Int = 0, val rain: Int = 20, val heat: Int = 35)
data class WeatherAlert(val kind: AlertKind, val at: Long, val title: String, val text: String)

/** Warnings worked out from the stored forecast. They are not the official warnings of the meteorological service. */
object WeatherAlerts {
    const val JOB = 7990; const val HOURS = 18
    private val io = Executors.newSingleThreadExecutor()
    fun plan(points: List<MetPoint>, l: WeatherLimits, now: Long, zone: TimeZone): List<WeatherAlert> {
        val p = points.filter { it.time in now - 1_800_000..now + HOURS * 3_600_000L }.sortedBy { it.time }; val out = ArrayList<WeatherAlert>()
        val f = SimpleDateFormat("EEE HH:mm", Tr.locale).apply { timeZone = zone }; fun at(t: Long) = f.format(Date(t))
        fun kmh(x: MetPoint) = maxOf(x.gust ?: 0.0, x.wind ?: 0.0) * 3.6
        fun span(l: List<MetPoint>) = if (l.size == 1) "în jur de ${at(l[0].time)}" else "${at(l.first().time)} – ${at(l.last().time)}"
        p.filter { "thunder" in it.symbol }.takeIf { it.isNotEmpty() }?.let { out += WeatherAlert(AlertKind.STORM, it[0].time, "Furtună posibilă", "Descărcări electrice ${span(it)}. Deconectează antenele exterioare.") }
        p.filter { kmh(it) >= l.wind }.takeIf { it.isNotEmpty() }?.let { w -> out += WeatherAlert(AlertKind.WIND, w[0].time, "Vânt puternic: ${w.maxOf(::kmh).roundToInt()} km/h", "Vânt sau rafale peste ${l.wind} km/h ${span(w)}. Verifică antenele și pilonii.") }
        p.filter { it.temp != null && it.temp < l.frost + if (l.frost == 0) .05 else .0 }.takeIf { it.isNotEmpty() }?.let { w -> out += WeatherAlert(AlertKind.FROST, w[0].time, "Îngheț: ${w.minOf { it.temp!! }.roundToInt()} °C", "Temperatură sub ${l.frost} °C ${span(w)}.") }
        p.filter { it.temp != null && it.temp >= l.heat }.takeIf { it.isNotEmpty() }?.let { w -> out += WeatherAlert(AlertKind.HEAT, w[0].time, "Caniculă: ${w.maxOf { it.temp!! }.roundToInt()} °C", "Temperatură peste ${l.heat} °C ${span(w)}.") }
        // Heaviest six hours, from periods that do not overlap.
        val rain = p.filter { it.precipitation != null && it.precipHours in 1..6 }
        rain.map { s -> var sum = 0.0; var end = s.time; for (x in rain) if (x.time >= end && x.time + x.precipHours * 3_600_000L <= s.time + 6 * 3_600_000L) { sum += x.precipitation!!; end = x.time + x.precipHours * 3_600_000L }; s to sum }
            .maxByOrNull { it.second }?.takeIf { it.second >= l.rain }?.let { (s, sum) -> out += WeatherAlert(AlertKind.RAIN, s.time, "Ploaie multă: ${sum.roundToInt()} mm", "Aproximativ ${sum.roundToInt()} mm în 6 ore, începând cu ${at(s.time)}.") }
        return out.sortedBy { it.at }
    }
    /** The same event moves a little between forecasts; it is announced again only for another part of the day. */
    fun isNew(a: WeatherAlert, shown: List<String>) = shown.none { s -> val (k, t) = s.split(':').let { it[0] to (it.getOrNull(1)?.toLongOrNull() ?: 0) }; k == a.kind.id && kotlin.math.abs(t - a.at / 3_600_000) < 12 }
    private fun prefs(c: Context) = c.getSharedPreferences(AlertCenter.PREFS, Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("weather", false)
    fun limits(c: Context) = prefs(c).let { WeatherLimits(it.getInt("wind", 60), it.getInt("frost", 0), it.getInt("rain", 20), it.getInt("heat", 35)) }
    fun limit(c: Context, key: String, v: Int) = prefs(c).edit().putInt(key, v).apply()
    fun last(c: Context) = prefs(c).getLong("wxChecked", 0)
    fun enable(c: Context, on: Boolean) { prefs(c).edit().putBoolean("weather", on).apply(); val s = c.getSystemService(JobScheduler::class.java)
        if (!on) { s.cancel(JOB); return }
        // Survives a restart; Android chooses the exact moment and waits for a network.
        s.schedule(JobInfo.Builder(JOB, ComponentName(c, WeatherAlertJob::class.java)).setPeriodic(3_600_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()) }
    /** [done] receives how many warnings are in the forecast, or null when it could not be read. */
    fun check(context: Context, done: (Int?) -> Unit = {}) { val c = context.applicationContext; io.execute { done(runCatching { step(c) }.onFailure { AppLog.event(c, "METEO", "Avertizări: ${it.message}") }.getOrNull()) } }
    private fun step(c: Context): Int? {
        val m = c.getSharedPreferences("met-forecast", Context.MODE_PRIVATE); if (!enabled(c) || !MetPlace.accepted(m)) return null; val at = MetPlace.read(m) ?: return null
        val now = System.currentTimeMillis(); val data = MetClient.fetch(c, at.lat, at.lon)
        // An old copy may come back when the server cannot be reached; it must not raise warnings.
        if (now - data.retrieved > 24 * 3_600_000L) return null
        val all = plan(data.data.points, limits(c), now, TimeZone.getDefault()); val shown = prefs(c).getString("wxShown", "").orEmpty().split(' ').filter { it.isNotBlank() }.toMutableList()
        for (a in all) if (isNew(a, shown) && AlertCenter.post(c, a.kind, "wx", a.kind.ordinal, a.title, a.text + "\n" + at.name + " • prognoză MET Norway")) shown += "${a.kind.id}:${a.at / 3_600_000}"
        prefs(c).edit().putString("wxShown", shown.takeLast(30).joinToString(" ")).putLong("wxChecked", now).apply(); return all.size
    }
}
class WeatherAlertJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean { WeatherAlerts.check(this) { jobFinished(p, false) }; return true }
    override fun onStopJob(p: JobParameters?) = false
}

/** One place for all alerts: in Settings, and shortened on the weather screen. */
class AlertsCard(private val a: Activity, private val root: LinearLayout, private val kinds: List<AlertKind>, private val weather: Boolean) {
    private val ui = PanelUi(a); private val form = PanelForm(a, ui)
    private val box = ui.foldCard(root, if (weather) "Avertizări meteo" else "Alerte și sunete", if (weather) "alerts-weather" else "alerts", open = weather)
    fun render() {
        box.removeAllViews()
        if (!AlertCenter.allowed(a)) { ui.put(box, ui.text("Android nu permite acum notificări pentru această aplicație.", 13f).apply { setTextColor(AppTheme.palette.warn) }, 4)
            ui.put(box, ui.button("Permite notificările") { AlertCenter.ask(a) }) }
        val on = WeatherAlerts.enabled(a); val ok = MetPlace.accepted(MetPlace.prefs(a))
        if (weather || on) {
            ui.put(box, ui.text(when { !ok -> "Pornește întâi prognoza, mai sus."; !on -> "Oprite. Pornite, aplicația verifică prognoza cam o dată pe oră, și când este închisă, pentru ultimul loc cunoscut."
                else -> "Pornite • " + (WeatherAlerts.last(a).takeIf { it > 0 }?.let { "ultima verificare " + SimpleDateFormat("dd.MM HH:mm", Locale.ROOT).format(Date(it)) } ?: "aștept prima verificare") }, 14f).apply { tag = "alerts:state" }, 6)
            if (ok || on) ui.put(box, ui.button(if (on) "Oprește avertizările meteo" else "Pornește avertizările meteo", if (on) ButtonKind.NORMAL else ButtonKind.PRIMARY) { WeatherAlerts.enable(a, !on); if (!on) WeatherAlerts.check(a) { a.runOnUiThread { if (box.isAttachedToWindow) render() } }; render() }.apply { tag = "alerts:weather" })
        }
        for (k in kinds) { val now = AlertCenter.mode(a, k); ui.put(box, ui.text(k.label, 15f, true), 0); ui.put(box, ui.text(k.detail, 12f), 4)
            val row = ArrayList<android.widget.Button>(); AlertCenter.modes.forEachIndexed { i, n -> row += ui.chip(n, i == now) { AlertCenter.set(a, k, i); row.forEachIndexed { j, b -> ui.mark(b, j == i) }; if (k == AlertKind.SAT) SatAlerts.refresh(a) }.apply { tag = "alert:${k.id}:$i" } }; ui.rows(box, row, 3, 10) }
        if (weather) { val l = WeatherAlerts.limits(a)
            fun choice(name: String, key: String, values: List<Int>, unit: String, now: Int, help: String) = ui.labeled(box, name, form.spinner(values.map { "$it $unit" }, values.indexOf(now).coerceAtLeast(0)) { WeatherAlerts.limit(a, key, values[it]) }, help)
            choice("Avertizează la vânt peste", "wind", listOf(40, 50, 60, 70, 80, 100), "km/h", l.wind, "Se compară cu rafala din prognoză. De la 60 km/h pot fi afectate antenele ușoare și umbrelele.")
            choice("Avertizează la temperaturi sub", "frost", listOf(3, 0, -5, -10, -15), "°C", l.frost, "0 °C înseamnă îngheț. Alege 3 °C dacă ai plante sau conducte sensibile.")
            choice("Avertizează la ploaie peste", "rain", listOf(10, 20, 30, 50), "mm în 6 ore", l.rain, "1 mm înseamnă un litru de apă pe metru pătrat.")
            choice("Avertizează la temperaturi peste", "heat", listOf(30, 33, 35, 38, 40), "°C", l.heat, "Temperatura aerului la umbră.")
            ui.put(box, ui.text("Sunt calculate din prognoza MET Norway pentru următoarele ${WeatherAlerts.HOURS} ore. Nu înlocuiesc avertizările oficiale ANM sau RO-Alert.", 12f), 4) }
        ui.put(box, TrCheck(a).apply { text = "Fără sunet între 23:00 și 07:00"; setTextColor(ui.fg); isChecked = AlertCenter.nightSilent(a); setOnCheckedChangeListener { _, v -> AlertCenter.setNight(a, v) } }, 4)
        if (!weather) { ui.put(box, ui.button("Încearcă: fără sunet și cu sunet") { val c = a.applicationContext
            if (!AlertCenter.allowed(c)) render() else for (m in 1..2) c.getSystemService(NotificationManager::class.java).notify("test", m, Notification.Builder(c, AlertCenter.channel(c, AlertKind.SAT, m)).setSmallIcon(c.applicationInfo.icon).setContentTitle(Tr.of("Probă ${AlertCenter.modes[m].lowercase()}")).setContentText(Tr.of("Alertă de probă din aplicație")).setTimeoutAfter(60_000).build()) })
            ui.put(box, ui.text("Volumul și sunetul le alege Android, din setările de notificări ale aplicației. Modul „Nu deranja” are prioritate.", 12f), 4) }
    }
}
