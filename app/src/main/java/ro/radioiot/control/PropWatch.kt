package ro.radioiot.control

import android.app.job.*
import android.content.*
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/** Alerts for watched callsigns and for unusual distances on the high bands. Off until the owner starts them. */
object PropWatch {
    const val JOB = 7992; const val MAX = 20; const val PERIOD = 15 * 60_000L; const val QUIET = 6 * 3_600_000L; const val AROUND = 400.0
    val bands = listOf("6 m", "4 m", "2 m", "70 cm", "23 cm"); private val usual = setOf("6 m", "2 m", "70 cm")
    data class Event(val kind: AlertKind, val key: String, val title: String, val text: String)
    private val pattern = Regex("(?=.*[A-Z])(?=.*[0-9])[A-Z0-9/]{3,12}|[A-Z0-9]{2,8}\\*"); private val io = Executors.newSingleThreadExecutor()

    /** Good entries and those that cannot be understood. A star at the end means every callsign that starts like this. */
    fun calls(s: String): Pair<List<String>, List<String>> { val (ok, bad) = s.uppercase(Locale.ROOT).split(',', ';', ' ', '\n', '\t').map { it.trim() }.filter { it.isNotEmpty() }.distinct().partition { pattern.matches(it) }; return ok.take(MAX) to (bad + ok.drop(MAX)) }
    /** Portable forms count too: F/K1TEST and K1TEST/P are both K1TEST. */
    fun matches(want: String, call: String): Boolean { val c = call.substringBefore('-'); val all = listOf(c) + c.split('/').filter { it.length >= 3 }; return if (want.endsWith("*")) all.any { it.startsWith(want.dropLast(1)) } else want in all }
    fun watched(l: List<String>, call: String) = l.any { matches(it, call) }

    /** Events of one check. A callsign needs two reports that agree, because a rare callsign is often a wrong decode. */
    fun events(area: List<RadioLink>, high: List<RadioLink>, want: List<String>, on: Set<String>): List<Event> =
        area.filter { it.sure && watched(want, it.call) }.map { l -> Event(AlertKind.PROP_DX, "dx:${l.call}:${l.band}", "${l.call} pe ${l.band}", (if (l.heardHere) "Se aude în zona ta" else "Aude zona ta") + ": ${HamBands.mhz(l.hz).replace('.', ',')} MHz, ${l.mode}\n${listOf(l.land, PropReports.km(l.km)).filter { it.isNotBlank() }.joinToString(", ")} spre ${PropReports.side(l.azimuth)} · ${l.reports} rapoarte PSK Reporter") }.distinctBy { it.key } +
        PropReports.opening(high).filter { it.first in on }.map { (b, t) -> Event(AlertKind.PROP_OPEN, "open:$b", "Distanțe mari pe $b", "$t\nDin rapoartele stațiilor aflate la cel mult ${AROUND.toInt()} km de tine.") }
    /** [shown] holds "key=time"; the same news is told again only after six hours. */
    fun fresh(key: String, shown: List<String>, now: Long) = shown.none { it.substringBeforeLast('=') == key && now - (it.substringAfterLast('=').toLongOrNull() ?: 0) in 0 until QUIET }
    /** The node also sends old announcements after the connection; only those of the last half hour are news. */
    fun recent(time: String, now: Long): Boolean { val t = time.split(':').mapNotNull { it.toIntOrNull() }; if (t.size != 2) return false; val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = now }; val d = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE) - t[0] * 60 - t[1]; return Math.floorMod(d + 2, 1440) <= 32 }

    private fun prefs(c: Context) = c.getSharedPreferences("prop-live", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("watchOn", false)
    fun list(c: Context) = calls(prefs(c).getString("watchCalls", "").orEmpty()).first
    fun setCalls(c: Context, l: List<String>) = prefs(c).edit().putString("watchCalls", l.joinToString(", ")).apply()
    fun chosen(c: Context): Set<String> = prefs(c).getStringSet("watchBands", null)?.toSet() ?: usual
    fun setBands(c: Context, s: Set<String>) = prefs(c).edit().putStringSet("watchBands", s).apply()
    fun last(c: Context) = prefs(c).getLong("watchAt", 0); fun note(c: Context) = prefs(c).getString("watchNote", "").orEmpty()
    /** The last alert stays visible: a second check right after it finds nothing new. */
    fun told(c: Context): Pair<String, Long>? = prefs(c).getString("watchTold", null)?.let { it to prefs(c).getLong("watchToldAt", 0) }
    fun enable(c: Context, on: Boolean) { prefs(c).edit().putBoolean("watchOn", on).apply(); val s = c.getSystemService(JobScheduler::class.java)
        if (!on) { s.cancel(JOB); return }
        // Fifteen minutes is the shortest period Android allows; it may wait longer while the phone sleeps.
        s.schedule(JobInfo.Builder(JOB, ComponentName(c, PropAlertJob::class.java)).setPeriodic(PERIOD).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()) }
    @Synchronized private fun tell(c: Context, l: List<Event>, now: Long): Int { val shown = prefs(c).getString("watchShown", "").orEmpty().split('|').filter { it.isNotBlank() }.toMutableList(); var n = 0
        for (e in l) if (fresh(e.key, shown, now) && AlertCenter.post(c, e.kind, "prop", e.key.hashCode(), e.title, e.text, timeout = 3 * 3_600_000L)) { shown += "${e.key}=$now"; n++; prefs(c).edit().putString("watchTold", e.title).putLong("watchToldAt", now).apply() }
        if (n > 0) prefs(c).edit().putString("watchShown", shown.takeLast(100).joinToString("|")).apply(); return n }
    /** [done] runs on a worker thread. */
    fun check(context: Context, done: () -> Unit = {}) { val c = context.applicationContext; io.execute { try { step(c) } catch (e: Exception) { prefs(c).edit().putString("watchNote", "Ultima încercare nu a reușit: ${e.message ?: "fără răspuns"}").apply(); AppLog.event(c, "PROPAGARE", "Alerte: ${e.message}") } finally { done() } } }
    private fun step(c: Context) { if (!enabled(c) || !PropStore.accepted(c)) return; val q = HfLive.locator(c) ?: error("lipsește locul tău"); val own = HamMath.center(Station.locator(c)); val now = System.currentTimeMillis(); val want = list(c); val on = chosen(c)
        fun news(l: List<HeardReport>) = l.filter { now - it.at < 45 * 60_000L }
        // Watched callsigns are compared on the phone; they are never sent.
        val area = if (want.isEmpty()) emptyList() else PropReports.links(news(PropStore.refresh(c, q, false)?.reports.orEmpty()), q, own, least = 0.0)
        val high = if (on.isEmpty()) emptyList() else PropReports.nearby(news(PropStore.high(c, q.take(2))), own, AROUND)
        if (!enabled(c)) return; val n = tell(c, events(area, high, want, on), now); prefs(c).edit().putLong("watchAt", now).putString("watchNote", if (n == 0) "nimic nou" else HfGuide.count(n, "o alertă nouă", "alerte noi")).apply() }
    /** Announcements of the DX Cluster, only while the owner is connected to a node. */
    fun spot(context: Context, s: DxSpot) { val c = context.applicationContext; val now = System.currentTimeMillis(); if (!recent(s.time, now) || !watched(list(c), s.call)) return
        val b = s.band ?: "${HamBands.mhz(s.hz)} MHz"; tell(c, listOf(Event(AlertKind.PROP_DX, "dx:${s.call}:$b", "${s.call} pe $b", "Anunțat de ${s.by} pe ${HamBands.mhz(s.hz).replace('.', ',')} MHz" + (if (s.note.isBlank()) "" else ": ${s.note}") + "\nDX Cluster, ${s.time} UTC")), now) }
}
class PropAlertJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean { PropWatch.check(this) { jobFinished(p, false) }; return true }
    override fun onStopJob(p: JobParameters?) = false
}
