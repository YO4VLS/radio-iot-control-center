package ro.radioiot.control

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Forecast refreshed while the application is closed. The position is read again only if the user allowed it for a closed application. */
object WeatherUpdates {
    const val JOB = 7993; const val PERIOD = 30 * 60_000L; private const val WINDOW = 10 * 60_000L
    /** A model point farther than this from now does not describe the present weather. */
    const val NEAR = 3 * 3_600_000L
    private val io = Executors.newSingleThreadExecutor()

    fun on(c: Context) = MetPlace.prefs(c).getBoolean("background", false)
    /** The work starts only with the user's agreement for MET; it ends with the switch or with the agreement. */
    fun enable(c: Context, on: Boolean) { MetPlace.prefs(c).edit().putBoolean("background", on).apply(); AppLog.event(c, "METEO", if (on) "Actualizare din fundal: pornită, la ${PERIOD / 60_000} minute" else "Actualizare din fundal: oprită"); keep(c, true) }
    private fun forecast(c: Context) = on(c) && MetPlace.accepted(MetPlace.prefs(c))
    /** Makes the schedule agree with the settings; an existing one is left alone, so that its period does not start again. */
    fun keep(c: Context, renew: Boolean = false) {
        val s = c.getSystemService(JobScheduler::class.java); if (!forecast(c) && !OwnPlace.background(c)) { s.cancel(JOB); return }
        if (!renew && s.getPendingJob(JOB) != null) return
        s.schedule(JobInfo.Builder(JOB, ComponentName(c, WeatherUpdateJob::class.java)).setPeriodic(PERIOD, WINDOW).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
    }
    fun run(context: Context, done: () -> Unit) { val c = context.applicationContext; fun work() { io.execute { runCatching { step(c) }; done() } }
        if (OwnPlace.background(c)) OwnPlace.update(c) { work() } else work() }
    private fun step(c: Context) {
        val p = MetPlace.prefs(c); if (!on(c) || !MetPlace.accepted(p)) return
        val at = MetPlace.read(p); val now = System.currentTimeMillis()
        val said = if (at == null) "niciun loc cunoscut" else runCatching {
            val until = MetClient.validUntil(c, at.lat, at.lon, now)
            if (until != null) "datele sunt încă valabile până la " + time(until, now)
            else result(MetClient.fetch(c, at.lat, at.lon), now)
        }.getOrElse { reason(it) }
        if (!forecast(c)) return
        p.edit().putLong("bgAt", now).putString("bgSaid", said).apply(); AppLog.event(c, "METEO", "Din fundal: $said")
    }
    fun result(r: MetClient.Cache, now: Long) = when { r.retrieved >= now -> "date noi"; r.expires > now -> "datele sunt încă valabile până la ${time(r.expires, now)}"; else -> "nu am putut lua date noi; le păstrez pe cele de la ${time(r.retrieved, now)}" }
    /** One line for the forecast page. */
    fun state(on: Boolean, at: Long, said: String, now: Long, follows: Boolean = false) = if (!on) "În fundal: oprit. Prognoza se actualizează numai cu aplicația deschisă." else
        "În fundal: cam la ${PERIOD / 60_000} de minute, ${if (follows) "după poziția telefonului" else "pentru ultimul loc cunoscut"}" + if (at > 0) " • ${time(at, now)}: $said" else " • aștept prima verificare"
    /** Hour alone for the last half day, otherwise with the date. */
    fun time(at: Long, now: Long): String = SimpleDateFormat(if (kotlin.math.abs(now - at) < 12 * 3_600_000L) "HH:mm" else "dd.MM HH:mm", Locale.ROOT).format(Date(at))
    /** Plain cause of a failed download, without addresses or coordinates. */
    fun reason(e: Throwable): String = when (e) {
        is java.net.UnknownHostException -> "fără internet sau adresa serverului nu a fost găsită"
        is java.net.SocketTimeoutException -> "serverul nu a răspuns la timp"
        is java.net.ConnectException -> "serverul nu poate fi contactat"
        is javax.net.ssl.SSLException -> "legătura sigură nu s-a putut face; verifică data și ora telefonului"
        else -> (e.message ?: e.javaClass.simpleName).replace(Regex("https?://\\S+"), "[adresă]").replace(Regex("(lat|lon)=[-0-9.]+"), "$1=…").take(120)
    }
    private var searchSaid = ""
    /** Steps of the position search, each written once until something else happens; never the position itself. */
    @Synchronized fun search(c: Context, text: String) { if (text != searchSaid) { searchSaid = text; AppLog.event(c, "METEO", text) } }
}

class WeatherUpdateJob : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean { WeatherUpdates.run(this) { jobFinished(p, false) }; return true }
    override fun onStopJob(p: JobParameters?) = false
}
