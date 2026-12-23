package ro.radioiot.control

import android.content.Context
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.*

/** Real reception reports of one band around the user in the last half hour. */
data class BandReport(val name: String, val links: Int, val far: Int, val median: Int, val best: Int, val toward: String, val near: Int = links - far)
object HfLive {
    const val MINUTES = 30; const val RADIUS = 700; const val PREFS = "hf-live"
    // Band codes of the WSPR network: whole megahertz. Compared with the frequencies on the real server on 23 December 2026.
    val bands = linkedMapOf(1 to "160 m", 3 to "80 m", 5 to "60 m", 7 to "40 m", 10 to "30 m", 14 to "20 m", 18 to "17 m", 21 to "15 m", 24 to "12 m", 28 to "10 m", 50 to "6 m")
    /** The position is reduced to the centre of a 2 by 1 degree square before it leaves the phone. */
    fun square(locator: String) = HamMath.center(locator.trim().take(4))
    fun query(lat: Double, lon: Double): String { val y = "%.1f".format(Locale.ROOT, lat); val x = "%.1f".format(Locale.ROOT, lon)
        // A pair counts as far only when it was heard twice or clearly: single very weak decodes are sometimes false.
        return "SELECT band, count() AS links, countIf(d >= 3000 AND sure) AS far, countIf(d < 3000) AS eu, round(median(d)) AS med, maxIf(d, sure) AS best, argMaxIf(spot, d, sure) AS place " +
            "FROM (SELECT band, tx_sign, rx_sign, max(distance) AS d, (count() >= 2 OR max(snr) >= -20) AS sure, any(if(near_rx, tx_loc, rx_loc)) AS spot " +
            "FROM (SELECT band, tx_sign, rx_sign, tx_loc, rx_loc, distance, snr, greatCircleDistance(rx_lon, rx_lat, $x, $y) < ${RADIUS}000 AS near_rx, greatCircleDistance(tx_lon, tx_lat, $x, $y) < ${RADIUS}000 AS near_tx FROM wspr.rx WHERE time > now() - INTERVAL $MINUTES MINUTE AND band IN (${bands.keys.joinToString()}) AND distance >= 300) " +
            "WHERE near_rx OR near_tx GROUP BY band, tx_sign, rx_sign) GROUP BY band ORDER BY band FORMAT JSON" }
    fun parse(s: String, lat: Double, lon: Double): List<BandReport> { val a = JSONObject(s).getJSONArray("data")
        return (0 until a.length()).mapNotNull { i -> val o = a.getJSONObject(i); val name = bands[o.getInt("band")] ?: return@mapNotNull null; val place = o.optString("place").trim()
            val to = runCatching { val (y, x) = HamMath.center(place.take(6).takeIf { HamMath.validLocator(it) } ?: place.take(4)); AprsGeo.compass(AprsGeo.bearing(lat, lon, y, x)) }.getOrDefault("")
            BandReport(name, o.optInt("links"), o.optInt("far"), o.optDouble("med", 0.0).roundToInt(), o.optDouble("best", 0.0).roundToInt(), to, o.optInt("eu", o.optInt("links") - o.optInt("far"))) } }
    /** Ranking value: how many stations hear each other, with long distances counted more. */
    fun score(b: BandReport) = b.links + 2 * b.far
    fun word(b: BandReport) = when { b.far >= 10 || b.links >= 40 -> "deschisă"; b.far >= 3 || b.links >= 10 -> "merge"; b.links >= 3 -> "semne slabe"; else -> "aproape închisă" }
    fun level(b: BandReport) = when (word(b)) { "deschisă" -> 4; "merge" -> 3; "semne slabe" -> 2; else -> 1 }
    fun rank(l: List<BandReport>) = l.sortedByDescending(::score)
    fun answer(l: List<BandReport>): String { val r = rank(l).filter { level(it) >= 2 }; if (r.isEmpty()) return "Nicio bandă nu are acum destule recepții în zona ta."
        val dx = r.filter { it.far > 0 }.maxByOrNull { it.far }; val near = r.filter { it.near >= 3 }.maxByOrNull { it.near }
        return "Acum merge cel mai bine ${r[0].name}." + (if (dx != null) " Pentru distanțe mari: ${dx.name}, până la ${dx.best} km" + (if (dx.toward.isNotBlank()) " spre ${dx.toward}." else ".") else " Nu se aud acum distanțe peste 3000 km.") + if (near != null && near != dx) " Pentru Europa: ${near.name}." else "" }
    fun short(l: List<BandReport>) = rank(l).filter { level(it) >= 2 }.take(3).let { r -> if (r.isEmpty()) "Nicio bandă deschisă clar" else "Acum merge: " + r.joinToString(", ") { it.name } }

    data class Result(val at: Long, val square: String, val rows: List<BandReport>)
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun accepted(c: Context) = prefs(c).getBoolean("accepted", false)
    fun accept(c: Context, v: Boolean) = prefs(c).edit().apply { putBoolean("accepted", v); if (!v) { remove("raw"); remove("at") } }.apply()
    fun locator(c: Context) = c.getSharedPreferences("radio_iot", Context.MODE_PRIVATE).getString("hamLocator", "").orEmpty().trim().uppercase(Locale.ROOT).takeIf { HamMath.validLocator(it) }?.take(4)
    fun cached(c: Context): Result? { val p = prefs(c); val q = p.getString("square", "").orEmpty(); if (q.isBlank() || q != locator(c)) return null; val (y, x) = square(q); return runCatching { Result(p.getLong("at", 0), q, parse(p.getString("raw", "")!!, y, x)) }.getOrNull() }
    /** At most one request in ten minutes; between them the stored answer is used. Call on a worker thread. */
    @Synchronized fun refresh(c: Context): Result? {
        val q = locator(c); if (!accepted(c) || q == null) return null; val now = System.currentTimeMillis(); val old = cached(c); if (old != null && now - old.at in 0..600_000) return old
        val p = prefs(c); if (now - p.getLong("tried", 0) in 0..120_000) return old; p.edit().putLong("tried", now).apply()
        val (y, x) = square(q); val raw = PanelForm.download("https://db1.wspr.live/?query=" + URLEncoder.encode(query(y, x), "UTF-8"), 200_000); val rows = parse(raw, y, x)
        p.edit().putString("raw", raw).putString("square", q).putLong("at", now).apply(); return Result(now, q, rows)
    }
}
