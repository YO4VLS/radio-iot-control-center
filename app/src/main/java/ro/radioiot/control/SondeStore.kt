package ro.radioiot.control

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

/** Everything heard from one radiosonde. */
class SondeTrack(val serial: String) {
    var last = SondeFrame(serial, 0); internal set
    var at = 0L; internal set
    var count = 0; internal set
    var highest = 0.0; internal set
    var tuned = 0L; internal set
    val trail = ArrayList<Pair<Long, Triple<Double, Double, Double>>>()
    /** Average vertical speed over about the last half minute; single frames swing with the sonde. */
    fun climb(): Double? { val b = trail.lastOrNull() ?: return null; val a = trail.lastOrNull { b.first - it.first >= 25_000 } ?: return last.climb; return (b.second.third - a.second.third) / ((b.first - a.first) / 1000.0) }
    fun phase(): String { val c = climb() ?: return "fără poziție"; return if (c > 1) "urcă" else if (c < -1) "coboară" else if ((last.alt ?: 0.0) < 3000) "aproape nemișcată, posibil la sol" else "altitudine constantă" }
}

object SondeStore {
    private const val KEY = "sondes"; private val map = LinkedHashMap<String, SondeTrack>(); private var loaded = false; private var saved = 0L
    @Volatile var changes = 0; private set
    @Synchronized fun record(f: SondeFrame, now: Long, tuned: Long) {
        val t = map.remove(f.serial) ?: SondeTrack(f.serial); map[f.serial] = t; val old = t.last
        t.last = f.copy(lat = f.lat ?: old.lat, lon = f.lon ?: old.lon, alt = f.alt ?: old.alt, climb = f.climb ?: old.climb, speed = f.speed ?: old.speed, course = f.course ?: old.course, satellites = f.satellites ?: old.satellites,
            battery = f.battery ?: old.battery, temperature = f.temperature ?: old.temperature, mhz = f.mhz ?: old.mhz, type = f.type ?: old.type, encrypted = f.encrypted || old.encrypted)
        t.at = now; t.count++; t.tuned = tuned
        if (f.lat != null && f.lon != null && f.alt != null) { t.highest = max(t.highest, f.alt); if (t.trail.isEmpty() || now - t.trail.last().first >= 5000) { t.trail += now to Triple(f.lat, f.lon, f.alt); if (t.trail.size > 3000) t.trail.removeAt(0) } }
        while (map.size > 30) map.remove(map.keys.first()); changes++
    }
    @Synchronized fun list() = map.values.sortedByDescending { it.at }
    @Synchronized fun clear(c: Context) { map.clear(); prefs(c).edit().remove(KEY).apply(); changes++ }
    private fun prefs(c: Context) = c.getSharedPreferences("radio_iot", Context.MODE_PRIVATE)
    /** The last positions survive a restart, because the sonde is usually looked for hours later. */
    @Synchronized fun save(c: Context, now: Long, force: Boolean = false) { if (map.isEmpty() || !force && now - saved < 20_000) return; saved = now; prefs(c).edit().putString(KEY, json()).apply() }
    @Synchronized fun load(c: Context) { if (loaded) return; loaded = true; runCatching { read(prefs(c).getString(KEY, null) ?: return) } }
    @Synchronized fun json(): String = JSONArray().apply { for (t in map.values) { val f = t.last; put(JSONObject().put("s", t.serial).put("n", f.number).put("at", t.at).put("c", t.count).put("h", t.highest).put("hz", t.tuned).put("lat", f.lat).put("lon", f.lon).put("alt", f.alt).put("type", f.type)
        .put("p", JSONArray(t.trail.takeLast(400).map { JSONArray(listOf(it.first, it.second.first, it.second.second, it.second.third)) }))) } }.toString()
    @Synchronized fun read(s: String) { val a = JSONArray(s); for (i in 0 until a.length()) { val o = a.getJSONObject(i); val id = o.getString("s"); if (id in map) continue; val t = SondeTrack(id); fun d(k: String) = if (o.has(k) && !o.isNull(k)) o.getDouble(k) else null
        t.last = SondeFrame(id, o.optInt("n"), lat = d("lat"), lon = d("lon"), alt = d("alt"), type = o.optString("type").ifBlank { null }); t.at = o.getLong("at"); t.count = o.optInt("c"); t.highest = d("h") ?: 0.0; t.tuned = o.optLong("hz")
        o.optJSONArray("p")?.let { p -> for (k in 0 until p.length()) { val x = p.getJSONArray(k); t.trail += x.getLong(0) to Triple(x.getDouble(1), x.getDouble(2), x.getDouble(3)) } }; map[id] = t }; changes++ }
}

/** Narrow signals inside the received band, from averaged spectra. */
object SondeFinder {
    /** Parts of 400.15–406 MHz that together cover the sonde band with a 2.4 MS/s receiver. */
    val windows = listOf(400_900_000L, 402_500_000L, 404_100_000L, 405_300_000L)
    fun average(frames: List<FloatArray>): FloatArray? { val n = frames.firstOrNull()?.size ?: return null; val l = frames.filter { it.size == n }; return FloatArray(n) { i -> (10 * log10(l.sumOf { 10.0.pow(it[i] / 10.0) } / l.size)).toFloat() } }
    fun peaks(power: FloatArray, center: Long, rate: Int, low: Long = 400_100_000L, high: Long = 406_000_000L, over: Double = 6.0): List<Pair<Long, Double>> {
        val n = power.size; val bin = rate.toDouble() / n; val wide = max(1, (5200 / bin).roundToInt()); val sum = DoubleArray(n + 1); for (i in 0 until n) sum[i + 1] = sum[i] + 10.0.pow(power[i] / 10.0)
        fun at(i: Int) = (sum[min(n, i + wide)] - sum[i]) / wide
        val edge = (n * .14).toInt(); val found = ArrayList<Pair<Long, Double>>(); val level = DoubleArray(n) { if (it + wide <= n) at(it) else 0.0 }
        val db = DoubleArray(n) { i -> if (i < edge || i + wide > n - edge) 0.0 else { val near = level.copyOfRange(max(edge, i - 40), min(n - edge, i + 41)).filter { it > 0 }.sorted(); 10 * log10(level[i] / near[near.size / 3]) } }
        val order = (edge until n - edge - wide).sortedByDescending { db[it] }; val taken = BooleanArray(n)
        for (i in order) { if (db[i] < over || found.size >= 12) break; if (taken[i]) continue; val mid = i + wide / 2.0; for (k in max(0, i - (14000 / bin).toInt())..min(n - 1, i + (14000 / bin).toInt())) taken[k] = true
            // The receiver's own spike sits exactly in the middle of the band.
            if (abs(mid - n / 2.0) < 3 + wide / 2.0) continue
            val hz = center + ((mid - n / 2.0) * bin).toLong(); if (hz in low..high) found += (hz / 10_000.0).roundToLong() * 10_000 to db[i] }
        return found
    }
}
