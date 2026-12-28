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
import org.json.JSONArray
import org.json.JSONObject

/** Where the locator comes from. [TYPED] is not offered as a choice: it follows from writing a locator by hand. */
enum class PlaceMode(val title: String, val detail: String) {
    AUTO("Automat", "Urmez telefonul. Când ești la un QTH salvat, folosesc locatorul lui."), HOME("QTH fix", "Folosesc mereu locatorul acestui QTH, oriunde ai fi."),
    ROAD("Pe drum", "Urmez mereu telefonul, și lângă un QTH salvat."), TYPED("Pus manual", "Locatorul este cel pus manual. Alege „Automat” ca să urmeze din nou telefonul.");
    companion object { val choices = listOf(AUTO, ROAD) }
}

/** One of the places the owner works from. */
data class Qth(val name: String, val locator: String)

/** The phone's position for the whole application: one agreement, one locator, kept up to date. */
object OwnPlace {
    const val ASK = 7851; const val ASK_BACKGROUND = 7852; const val STEP = 300_000L; const val MOVING = 60_000L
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

    // Home and road
    /** The saved places; the one from versions with a single home stays as "Acasă". */
    fun qths(c: Context): List<Qth> = readQths(prefs(c).getString("qths", "").orEmpty()).ifEmpty { home(c).takeIf(::validHome)?.let { listOf(Qth("Acasă", it)) }.orEmpty() }
    fun readQths(s: String): List<Qth> = runCatching { val a = JSONArray(s); (0 until a.length()).map { a.getJSONObject(it) }.map { Qth(it.getString("name"), it.getString("locator")) }.filter { validHome(it.locator) } }.getOrDefault(emptyList())
    fun writeQths(l: List<Qth>) = JSONArray(l.map { JSONObject().put("name", it.name).put("locator", it.locator) }).toString()
    /** What is wrong with a place before it is stored, or null. [at] is the one being changed. */
    fun wrong(l: List<Qth>, q: Qth, at: Int?) = when { !validHome(q.locator) -> "Locatorul are nevoie de 6 sau 8 caractere, de exemplu KN34AB."; q.name.isBlank() -> "Scrie un nume, de exemplu Acasă sau Cabană."
        l.withIndex().any { (i, x) -> i != at && x.locator == q.locator } -> "Acest locator este deja salvat."; l.withIndex().any { (i, x) -> i != at && x.name.equals(q.name, true) } -> "Ai deja un QTH cu acest nume."; else -> null }
    /** Stores the list. A fixed place that was changed stays fixed; one that was deleted gives way to the automatic mode. */
    fun saveQths(c: Context, l: List<Qth>, changed: Pair<Qth, Qth?>? = null) { val before = mode(c); val old = home(c); val now = if (changed?.first?.locator == old) changed.second?.locator else old
        prefs(c).edit().putString("qths", if (l.isEmpty()) "" else writeQths(l)).putString("homeLocator", now?.takeIf { n -> l.any { it.locator == n } } ?: l.firstOrNull()?.locator.orEmpty()).apply()
        if (before == PlaceMode.HOME) { if (now != old) setMode(c, if (now == null) PlaceMode.AUTO else PlaceMode.HOME) }
        else if (following(c)) setMode(c, if (prefs(c).getBoolean("placeRoad", false)) PlaceMode.ROAD else PlaceMode.AUTO) }
    /** Works from this place until another choice is made. */
    fun fix(c: Context, q: Qth) { prefs(c).edit().putString("homeLocator", q.locator).apply(); setMode(c, PlaceMode.HOME) }
    /** Versions before 0.67 stopped following the phone for good when a locator was typed anywhere, without saying it. Once, this is undone where the phone's position is allowed. */
    fun automatic(c: Context) { val p = prefs(c); if (p.getBoolean("placeAuto67", false) || !StationLocator.allowed(c)) return; val typed = mode(c) == PlaceMode.TYPED; p.edit().putBoolean("placeAuto67", true).apply()
        if (typed) { follow(c, true); AppLog.event(c, "POZIȚIE", "Locatorul pus manual urmează din nou telefonul") } }
    fun home(c: Context) = prefs(c).getString("homeLocator", "").orEmpty()
    fun validHome(s: String) = s.length >= 6 && HamMath.validLocator(s)
    fun mode(c: Context) = modeOf(following(c), prefs(c).getBoolean("placeRoad", false), home(c), Station.locator(c))
    fun modeOf(follows: Boolean, road: Boolean, home: String, locator: String) = if (follows) (if (road || home.isBlank()) PlaceMode.ROAD else PlaceMode.AUTO) else if (home.isNotBlank() && locator == home) PlaceMode.HOME else PlaceMode.TYPED
    fun setMode(c: Context, m: PlaceMode) {
        if (m == PlaceMode.TYPED) return; follow(c, m != PlaceMode.HOME); prefs(c).edit().putBoolean("placeRoad", m == PlaceMode.ROAD).apply()
        val now = here?.takeIf { System.currentTimeMillis() - it.at < FRESH }; val s = if (m == PlaceMode.HOME) home(c) else now?.let { square(c, it.lat, it.lon) }
        if (!s.isNullOrBlank() && s != Station.locator(c)) { Station.setLocator(c, s); SatAlerts.refresh(c) }
        if (m != PlaceMode.HOME && now == null && StationLocator.allowed(c)) update(c) {}
    }
    /** With several places the nearest one is considered. */
    fun choose(lat: Double, lon: Double, homes: List<String>, road: Boolean, now: String): String =
        choose(lat, lon, homes.filter(::validHome).minByOrNull { h -> HamMath.center(h).let { (y, x) -> AprsProtocol.distance(y, x, lat, lon) } }.orEmpty(), road, now)
    /** Home reaches 1 km around an eight-character locator and 5 km around a six-character one; leaving needs half as much more, so the locator does not swing at the edge. */
    fun choose(lat: Double, lon: Double, home: String, road: Boolean, now: String): String {
        val limit = (if (home.length >= 8) 1.0 else 5.0) * if (now == home) 1.5 else 1.0
        return if (!road && validHome(home) && HamMath.center(home).let { (y, x) -> AprsProtocol.distance(y, x, lat, lon) } <= limit) home else HamMath.locator(lat, lon)
    }
    /** The locator for a position of the phone; every page that reads the position uses this one. */
    fun square(c: Context, lat: Double, lon: Double) = choose(lat, lon, qths(c).map { it.locator }, prefs(c).getBoolean("placeRoad", false), Station.locator(c))
    /** The locator of the present position, good enough for a house; [found] is called once and only when it was read. */
    fun precise(a: Activity, found: (String) -> Unit) {
        fun give(h: Here) { if (!a.isFinishing && !a.isDestroyed) found(HamMath.locator(h.lat, h.lon, 4)) }
        val h = here; if (h != null && System.currentTimeMillis() - h.at < 120_000 && h.accuracy <= 200) { give(h); return }
        Notice.makeText(a, "Caut poziția exactă…", Notice.LENGTH_LONG).show(); var over = false
        StationLocator(a, { l, fresh -> note(a, l); if (fresh && !over) { over = true; if (l.accuracy <= 1000) give(Here(l.latitude, l.longitude, l.time, l.accuracy)) else Notice.makeText(a, "Poziția este prea imprecisă. Încearcă lângă fereastră sau scrie locatorul.", Notice.LENGTH_LONG).show() } }, { if (!over) { over = true; Notice.makeText(a, it, Notice.LENGTH_LONG).show() } }).start(true)
    }

    /** The last position, kept only in memory. [height] is above the sea when [sea], otherwise above the satellite ellipsoid. */
    data class Here(val lat: Double, val lon: Double, val at: Long, val accuracy: Float, val height: Double? = null, val sea: Boolean = false)
    @Volatile var here: Here? = null; private set
    const val FRESH = 30 * 60_000L
    @Synchronized private fun keep(h: Here) { if ((here?.at ?: 0) <= h.at) here = h }
    private fun note(c: Context, l: Location) {
        if ((here?.at ?: 0) >= l.time) return; val h = Here(l.latitude, l.longitude, l.time, l.accuracy, if (l.hasAltitude()) l.altitude else null); keep(h)
        // The conversion reads a table stored in Android, so it stays off the main thread.
        if (Build.VERSION.SDK_INT >= 34 && l.hasAltitude()) Thread { runCatching { val x = Location(l); android.location.altitude.AltitudeConverter().addMslAltitudeToLocation(c.applicationContext, x); if (x.hasMslAltitude()) keep(h.copy(height = x.mslAltitudeMeters, sea = true)) } }.start()
    }
    /** For distances: the phone itself while it is followed, otherwise the centre of the locator. */
    fun position(c: Context): Pair<Double, Double>? = here?.takeIf { following(c) && System.currentTimeMillis() - it.at < FRESH }?.let { it.lat to it.lon } ?: Station.locator(c).takeIf { HamMath.validLocator(it) }?.let(HamMath::center)

    /** Stores the locator; an older position never replaces a newer one. True when the square changed. */
    private fun take(c: Context, l: Location): Boolean {
        note(c, l); val p = prefs(c); if (!following(c) || l.time < p.getLong("placeAt", 0)) return false; val s = runCatching { square(c, l.latitude, l.longitude) }.getOrNull() ?: return false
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
        private val main = Handler(Looper.getMainLooper()); private var last = 0L; private var open = false; private var step = STEP; private var before: Location? = null
        private val finder = StationLocator(a, { l, fresh -> if (open) { if (take(a, l)) SatAlerts.refresh(a); if (fresh) { step = if ((before?.distanceTo(l) ?: 0f) > 300) MOVING else STEP; before = l } } }, {})
        private val tick = object : Runnable { override fun run() { if (!open) return; now(); main.postDelayed(this, 30_000) } }
        fun now(force: Boolean = false) { if (!following(a) || !StationLocator.allowed(a)) return; val t = SystemClock.elapsedRealtime(); if (!force && last != 0L && t - last < step) return; last = t; finder.start(true) }
        fun resume() { if (open) return; open = true; automatic(a); WeatherUpdates.keep(a); main.post(tick) }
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
        !follows -> "Locatorul este fix și nu urmează telefonul."
        !always -> "Locatorul urmează telefonul cât este deschisă aplicația."
        needed -> "Locatorul urmează telefonul. Cu aplicația închisă, poziția se citește cam la 30 de minute."
        else -> "Locatorul urmează telefonul. Cu aplicația închisă, poziția nu se citește: nicio prognoză sau alertă nu are nevoie de ea."
    }
}
