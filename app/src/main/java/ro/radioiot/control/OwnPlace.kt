package ro.radioiot.control

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** The phone's position for the whole application: one agreement, one locator, kept up to date. */
object OwnPlace {
    const val ASK = 7851; const val ASK_BACKGROUND = 7852; const val STEP = 300_000L
    private const val ALWAYS = "android.permission.ACCESS_BACKGROUND_LOCATION"
    private fun prefs(c: Context) = c.getSharedPreferences("radio_iot", Context.MODE_PRIVATE)
    /** Whether the locator follows the phone. The same option is shown in Satellites and in Settings. */
    fun following(c: Context) = prefs(c).getBoolean("satGps", true)
    fun follow(c: Context, on: Boolean) = prefs(c).edit().putBoolean("satGps", on).apply()
    /** A locator written by hand stays as written. */
    fun typed(c: Context, value: String) { if (value.isNotBlank()) follow(c, false); Station.setLocator(c, value) }
    fun always(c: Context) = StationLocator.allowed(c) && (Build.VERSION.SDK_INT < 29 || c.checkSelfPermission(ALWAYS) == PackageManager.PERMISSION_GRANTED)
    /** With the application closed the position is read only when a forecast or an alert depends on it. */
    fun wanted(forecast: Boolean, forecastFollows: Boolean, weatherAlerts: Boolean, follows: Boolean, satellites: Boolean, propagation: Boolean) = forecastFollows && (forecast || weatherAlerts) || follows && (satellites || propagation)
    fun needed(c: Context): Boolean { val m = MetPlace.prefs(c)
        return wanted(WeatherUpdates.on(c), MetPlace.auto(m) && MetPlace.accepted(m), WeatherAlerts.enabled(c), following(c), SatAlerts.rules(c).ids.isNotEmpty(), PropWatch.enabled(c)) }
    fun background(c: Context) = always(c) && needed(c)

    /** Stores the locator; an older position never replaces a newer one. True when the square changed. */
    private fun take(c: Context, l: Location): Boolean {
        val p = prefs(c); if (!following(c) || l.time < p.getLong("placeAt", 0)) return false; val s = runCatching { HamMath.locator(l.latitude, l.longitude) }.getOrNull() ?: return false
        p.edit().putLong("placeAt", l.time).apply(); if (s == Station.locator(c)) return false; Station.setLocator(c, s); AppLog.event(c, "POZIȚIE", "Locatorul a fost actualizat după telefon"); return true
    }
    /** One reading with the application closed. [done] is called once, on the main thread, after everything is stored. */
    fun update(context: Context, done: () -> Unit) {
        val c = context.applicationContext; val main = Handler(Looper.getMainLooper())
        main.post {
            var over = false; var moved = false; fun end() { if (!over) { over = true; if (moved) SatAlerts.refresh(c) { main.post(done) } else done() } }
            StationLocator(c, { l, fresh ->
                if (take(c, l)) moved = true
                val last = fresh || System.currentTimeMillis() - l.time in 0..StationLocator.RECENT
                MetPlace.take(c, l.latitude, l.longitude, l.time) { if (last) end() }
            }, { end() }).start()
        }
    }

    /** Keeps the locator in step with the phone while the application is on the screen. */
    class Follower(private val a: Activity) {
        private val main = Handler(Looper.getMainLooper()); private var last = 0L; private var open = false
        private val finder = StationLocator(a, { l, _ -> if (open && take(a, l)) SatAlerts.refresh(a) }, {})
        private val tick = object : Runnable { override fun run() { if (!open) return; now(); main.postDelayed(this, 30_000) } }
        fun now(force: Boolean = false) { if (!following(a) || !StationLocator.allowed(a)) return; val t = SystemClock.elapsedRealtime(); if (!force && last != 0L && t - last < STEP) return; last = t; finder.start() }
        fun resume() { if (open) return; open = true; WeatherUpdates.keep(a); main.post(tick) }
        fun pause() { open = false; main.removeCallbacks(tick); finder.stop() }
    }

    // One question for all services
    const val TEXT = "Aplicația folosește poziția telefonului peste tot unde este nevoie: meteo, sateliți, repetoare, propagare, hărți și direcții. Întreb o singură dată.\n\nCe pleacă din telefon, împreună cu adresa IP:\n• coordonatele rotunjite la aproximativ 1 km, la MET Norway, pentru prognoză;\n• numai pătratul mare al locatorului (de exemplu KN34), la WSPR.live și PSK Reporter, pentru propagare.\n\nPoziția nu se publică în APRS fără comanda ta. Totul se poate opri din Setări și din fiecare pagină."
    fun asked(c: Context) = prefs(c).getBoolean("placeAsked", false)
    private fun answered(c: Context) = prefs(c).edit().putBoolean("placeAsked", true).putBoolean("satGpsAsked", true).apply()
    fun first(a: Activity, f: Follower) { if (!asked(a) && !a.isFinishing) ask(a, f) }
    fun ask(a: Activity, f: Follower) {
        AlertDialog.Builder(a).setTitle("Folosești poziția telefonului?").setMessage(TEXT)
            .setNegativeButton("Nu acum") { _, _ -> answered(a) }.setOnCancelListener { answered(a) }
            .setPositiveButton("Permite") { _, _ -> answered(a); if (StationLocator.allowed(a)) agreed(a, f) else a.requestPermissions(StationLocator.permissions, ASK) }.show()
    }
    /** The agreement covers the services named in [TEXT]; choices already made by the user are kept. */
    fun accept(c: Context) {
        follow(c, true); val m = MetPlace.prefs(c); m.edit().putBoolean("accepted", true).putBoolean("gpsOk", true).apply(); HfLive.accept(c, true); PropStore.accept(c, true)
        AppLog.event(c, "POZIȚIE", "Acord dat pentru poziție, prognoză și propagare"); if (m.contains("background")) WeatherUpdates.keep(c, true) else WeatherUpdates.enable(c, true)
    }
    private fun agreed(a: Activity, f: Follower) { accept(a); f.now(true); if (!always(a)) askAlways(a) }
    /** Android gives the permission for a closed application only separately, from its own screen. */
    fun askAlways(a: Activity) {
        AlertDialog.Builder(a).setTitle("Și cu aplicația închisă?")
            .setMessage("Ca prognoza și alertele să te urmeze când aplicația este închisă, alege „Permite tot timpul” în ecranul care se deschide. Poziția se citește cam la 30 de minute și numai dacă ai pornit prognoza din fundal sau alerte. Fără acest pas se folosește ultimul loc cunoscut.")
            .setNegativeButton("Nu acum", null).setPositiveButton("Deschide") { _, _ -> a.requestPermissions(arrayOf(ALWAYS), ASK_BACKGROUND) }.show()
    }
    fun permissionResult(a: Activity, f: Follower, code: Int) {
        if (code == ASK && StationLocator.allowed(a)) agreed(a, f)
        if (code == ASK_BACKGROUND) WeatherUpdates.keep(a, true)
    }
    fun state(allowed: Boolean, always: Boolean, follows: Boolean, needed: Boolean) = when {
        !allowed -> "Android nu permite acum poziția. Locatorul se scrie de mână."
        !follows -> "Locatorul este cel scris de tine și nu urmează telefonul."
        !always -> "Locatorul urmează telefonul cât este deschisă aplicația."
        needed -> "Locatorul urmează telefonul. Cu aplicația închisă, poziția se citește cam la 30 de minute."
        else -> "Locatorul urmează telefonul. Cu aplicația închisă, poziția nu se citește: nicio prognoză sau alertă nu are nevoie de ea."
    }
}
