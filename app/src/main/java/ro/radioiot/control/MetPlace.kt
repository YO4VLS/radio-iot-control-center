package ro.radioiot.control

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where the forecast is for: the position of the phone, or a place chosen by the user. There is no built-in place. */
object MetPlace {
    class Place(val name: String, val lat: String, val lon: String)
    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("met-forecast", Context.MODE_PRIVATE)
    fun auto(p: SharedPreferences) = p.getBoolean("auto", true)
    /** Sending the phone's position needs its own agreement; an older one covered only a place typed by hand. */
    fun accepted(p: SharedPreferences) = p.getBoolean("accepted", false) && (!auto(p) || p.getBoolean("gpsOk", false))
    fun read(p: SharedPreferences): Place? { val g = if (auto(p)) "gps" else ""; fun s(k: String) = p.getString(if (g.isEmpty()) k else g + k, null)?.ifBlank { null }
        return Place(s("name") ?: "Locul ales", s("lat") ?: return null, s("lon") ?: return null) }
    /** Small movements keep the same forecast, so that a phone lying still does not ask the server again. */
    fun moved(old: Place?, lat: Double, lon: Double) = old == null || AprsProtocol.distance(old.lat.toDouble(), old.lon.toDouble(), lat, lon) > 2.5

    class Town(val name: String, val lat: Double, val lon: Double)
    fun towns(d: MapData) = d.labels.filter { it.rank > 0 }.map { Town(it.name, AprsMercator.lat(it.y / MapFile.UNITS.toDouble()), AprsMercator.lon(it.x / MapFile.UNITS.toDouble())) }
    fun name(towns: List<Town>, lat: Double, lon: Double): String { val t = towns.minByOrNull { AprsProtocol.distance(lat, lon, it.lat, it.lon) }; val km = t?.let { AprsProtocol.distance(lat, lon, it.lat, it.lon) } ?: 1e9
        return if (km <= 12) t!!.name else if (km <= 150) "La ${km.roundToInt()} km de ${t!!.name}" else String.format(Locale.US, "%.2f° %s, %.2f° %s", abs(lat), if (lat < 0) "S" else "N", abs(lon), if (lon < 0) "V" else "E").replace('.', ',') }
    fun plain(s: String) = java.text.Normalizer.normalize(s.trim().lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    /** Towns whose name, or a word of it, begins with [text]; accents do not matter. */
    fun find(towns: List<Town>, text: String): List<Town> { val q = plain(text); return if (q.length < 2) emptyList() else towns.filter { t -> plain(t.name).let { it.startsWith(q) || " $q" in it || "-$q" in it } }.sortedBy { !plain(it.name).startsWith(q) }.take(12) }
    /** What is wrong with a typed coordinate, or null. */
    fun problem(text: String, limit: Int): String? { val v = text.trim().replace(',', '.'); return if (v.isEmpty()) "Lipsește. Scrie un număr sau alege un oraș din listă." else v.toDoubleOrNull()?.takeIf { it.isFinite() }.let { n -> if (n == null) "Scrie numai un număr, de exemplu ${if (limit == 90) "61.22" else "-149.90"}." else if (abs(n) > limit) "Trebuie să fie între -$limit și $limit." else null } }

    /** Stores the position for the forecast, if it follows the phone. [done] gets true when the place changed. */
    fun take(c: Context, lat: Double, lon: Double, at: Long, done: (Boolean) -> Unit) { BaseMap.load(c) { Handler(Looper.getMainLooper()).post { val p = prefs(c)
        if (!auto(p) || !accepted(p) || at < p.getLong("gpsAt", 0)) { done(false); return@post }; p.edit().putLong("gpsAt", at).apply(); if (!moved(read(p), lat, lon)) { done(false); return@post }
        val (y, x) = MetMath.coords(lat, lon); p.edit().putString("gpslat", y).putString("gpslon", x).putString("gpsname", name(BaseMap.data?.let(::towns).orEmpty(), lat, lon)).apply(); done(true) } } }

    /** Keeps the place in step with the phone while a screen with the forecast is open. With the application closed, see OwnPlace.update. */
    class Follower(private val c: Context, private val state: (String) -> Unit = {}, private val changed: () -> Unit) {
        private val main = Handler(Looper.getMainLooper()); private var last = 0L; private var closed = false
        private val finder = StationLocator(c, { l, fresh -> WeatherUpdates.search(c, if (fresh) "Poziție nouă găsită" else "Folosesc ultima poziție cunoscută de telefon"); use(l.latitude, l.longitude, l.time) }, { WeatherUpdates.search(c, "Poziția: $it"); if (!closed) state(it) })
        fun tick(now: Boolean = false) { val p = prefs(c); if (closed || !auto(p) || !accepted(p) || !StationLocator.allowed(c)) return
            val t = android.os.SystemClock.elapsedRealtime(); if (!now && last != 0L && t - last < 300_000L) return; last = t; finder.start() }
        private fun use(lat: Double, lon: Double, at: Long) = take(c, lat, lon, at) { if (it && !closed) changed() }
        fun pause() { finder.stop(); last = 0 }
        fun close() { closed = true; finder.stop() }
    }
}
