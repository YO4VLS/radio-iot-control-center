package ro.radioiot.control

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors
import kotlin.math.roundToInt

data class SatAlertRules(val ids: Set<Int>, val minimum: Int, val lead: Int, val quiet: Boolean)
data class SatAlert(val id: Int, val name: String, val pass: SatPass, val at: Long, val epochMs: Long) { val key get() = "$id:${pass.start / 600_000}" }

/** Notification before a pass of the chosen satellites. Everything is calculated on the phone, from the stored list and locator. */
object SatAlerts {
    const val ACTION = "ro.radioiot.control.SAT_ALERT"; const val MAX = 10; const val HOURS = 36
    private const val CHANNEL = "sat_pass"
    private val io = Executors.newSingleThreadExecutor()
    /** Alerts still to be shown, earliest first. A pass already in progress is not announced any more. */
    fun plan(orbits: List<Orbit>, r: SatAlertRules, lat: Double, lon: Double, now: Long, zone: TimeZone): List<SatAlert> =
        orbits.filter { it.id in r.ids }.take(MAX).flatMap { o ->
            runCatching { SatMath.passes(Sgp4(o), now, HOURS, lat, lon, r.minimum.toDouble()) }.getOrDefault(emptyList()).filter { it.start > now && !(r.quiet && night(it.start, zone)) }.map { SatAlert(o.id, o.name, it, it.start - r.lead * 60_000L, o.epochMs) }
        }.sortedBy { it.at }
    fun night(at: Long, zone: TimeZone): Boolean { val h = Calendar.getInstance(zone).apply { timeInMillis = at }.get(Calendar.HOUR_OF_DAY); return h >= 23 || h < 7 }
    fun title(x: SatAlert, now: Long): String { val m = ((x.pass.start - now) / 60_000.0).roundToInt(); return short(x.name) + if (m <= 0) ": trecerea începe acum" else ": trecere peste $m min" }
    fun text(x: SatAlert, now: Long, zone: TimeZone): String { val f = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = zone }; val days = (now - x.epochMs) / 86_400_000L
        return "${f.format(Date(x.pass.start))}–${f.format(Date(x.pass.end))} • maxim ${x.pass.maxElevation.roundToInt()}° • ${AprsGeo.compass(x.pass.from)} → ${AprsGeo.compass(x.pass.to)}" + if (days > 14) "\nElemente orbitale vechi de $days zile: ora poate fi greșită." else "" }
    fun short(name: String) = name.substringBefore(" (").substringBefore(" & ").take(24)

    fun rules(c: Context): SatAlertRules { val p = prefs(c); return SatAlertRules(p.getString("satAlerts", "").orEmpty().split(',').mapNotNull { it.toIntOrNull() }.toSet(), p.getInt("satAlertMin", 20), p.getInt("satAlertLead", 10), p.getBoolean("satAlertQuiet", true)) }
    private fun prefs(c: Context) = c.getSharedPreferences("radio_iot", Context.MODE_PRIVATE)
    private fun alarms(c: Context) = c.getSystemService(AlarmManager::class.java)
    /** Always true before Android 12; from Android 14 the user has to allow it in the system settings. */
    fun exact(c: Context) = Build.VERSION.SDK_INT < 31 || alarms(c).canScheduleExactAlarms()
    fun allowed(c: Context) = c.getSystemService(NotificationManager::class.java).areNotificationsEnabled() && (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    private fun intent(c: Context) = PendingIntent.getBroadcast(c, 7980, Intent(c, SatAlertReceiver::class.java).setAction(ACTION), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** Shows what is due, then sets one alarm for the next alert. [done] receives that alert, on a worker thread. */
    fun refresh(context: Context, done: (SatAlert?) -> Unit = {}) {
        val c = context.applicationContext
        io.execute { val next = runCatching { step(c) }.onFailure { AppLog.event(c, "SAT", "Alerte: ${it.message}") }.getOrNull(); done(next) }
    }
    private fun step(c: Context): SatAlert? {
        val r = rules(c); val alarm = alarms(c); val pending = intent(c); alarm.cancel(pending); if (r.ids.isEmpty()) return null
        val now = System.currentTimeMillis(); val (lat, lon) = HamMath.center(prefs(c).getString("hamLocator", "").orEmpty()); val file = File(c.filesDir, "satellites/gp.csv"); if (!file.exists()) return null
        val all = plan(OrbitData.parse(file.readText()), r, lat, lon, now, TimeZone.getDefault())
        val shown = prefs(c).getString("satNotified", "").orEmpty().split(' ').filter { it.isNotBlank() }.toMutableList()
        // Rise times move by seconds between calculations, so the neighbouring ten-minute slots count as the same pass.
        fun known(x: SatAlert) = (-1..1).any { "${x.id}:${x.pass.start / 600_000 + it}" in shown }
        if (allowed(c)) for (x in all) if (x.at <= now + 20_000 && !known(x)) { post(c, x, now); shown.add(x.key) }
        prefs(c).edit().putString("satNotified", shown.takeLast(40).joinToString(" ")).apply()
        val next = all.firstOrNull { it.at > now + 20_000 && !known(it) }
        val at = next?.at ?: (now + 12 * 3_600_000L)
        // Only a real alert is exact. The permission can be withdrawn at any moment, so the inexact alarm remains the fallback.
        val precise = next != null && exact(c) && runCatching { alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending) }.isSuccess
        if (!precise) alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        return next
    }
    fun post(c: Context, x: SatAlert, now: Long) {
        val m = c.getSystemService(NotificationManager::class.java); m.createNotificationChannel(NotificationChannel(CHANNEL, "Treceri de sateliți", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 7981 + x.id, Intent(c, MainActivity::class.java).putExtra("open_sat", x.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = text(x, now, TimeZone.getDefault())
        m.notify("sat", x.id, Notification.Builder(c, CHANNEL).setSmallIcon(c.applicationInfo.icon).setContentTitle(title(x, now)).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER).setTimeoutAfter(maxOf(60_000L, x.pass.end - now)).build())
    }
}
/** Own alarm, restart of the phone, permission change, update of the app or a clock change: all lead to the same recalculation. */
class SatAlertReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) {
        if (i?.action !in setOf(SatAlerts.ACTION, Intent.ACTION_BOOT_COMPLETED, "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED", Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIMEZONE_CHANGED, "android.intent.action.TIME_SET")) return
        val wait = goAsync(); SatAlerts.refresh(c) { wait.finish() }
    }
}
