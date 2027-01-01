package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

enum class AprsCategory(val label: String) { ALL("toate"), MOBILE("mobile"), FIXED("fixe"), WEATHER("meteo"), INFRASTRUCTURE("digi / iGate / repetor"), OTHER("altele") }

/** Names for common symbols of the primary and alternate APRS tables; unknown symbols are reported as such. */
object AprsSymbols {
    private val mobile = mapOf('>' to "Autoturism", '<' to "Motocicletă", 'k' to "Camion", 'u' to "Autotren", 'v' to "Dubă", 'j' to "Jeep", 'b' to "Bicicletă",
        '[' to "Persoană", 's' to "Navă", 'Y' to "Velier", '^' to "Avion mare", '\'' to "Avion mic", 'X' to "Elicopter", 'O' to "Balon",
        'R' to "Rulotă", 'a' to "Ambulanță", 'f' to "Autospecială pompieri", 'P' to "Mașină de poliție", 'U' to "Autobuz", '=' to "Locomotivă",
        'g' to "Planor", 'C' to "Canoe")
    private val fixed = mapOf('-' to "Locuință", '$' to "Telefon", ';' to "Camping", 'y' to "Locuință cu antenă Yagi", 'h' to "Spital", 'K' to "Școală", 'd' to "Pompieri", '!' to "Poliție", '`' to "Antenă parabolică",
        'l' to "Laptop", 'I' to "Stație TCP/IP", '+' to "Crucea Roșie", 'o' to "Centru de urgență", 'H' to "Hotel")
    /** Offered when choosing the own symbol. */
    val common = listOf("/>", "/<", "/b", "/[", "/v", "/k", "/R", "/s", "/Y", "/O", "/-", "/y", "/;", "/l", "/$", "/_")
    fun name(table: Char, symbol: Char): String = when {
        symbol == '_' -> "Stație meteo"
        symbol == '#' -> "Digipeater"
        symbol == '&' -> if (table == '/') "Gateway HF" else "iGate / gateway"
        table == '/' && symbol == 'r' -> "Repetor"
        table == '/' && symbol == 'm' -> "Repetor Mic-E"
        table == '/' && symbol == 'n' -> "Nod"
        table == '/' -> mobile[symbol] ?: fixed[symbol] ?: "Simbol $table$symbol"
        symbol == '>' -> "Autoturism"
        else -> "Simbol $table$symbol"
    }
    fun category(table: Char, symbol: Char): AprsCategory = when {
        symbol == '_' -> AprsCategory.WEATHER
        symbol == '#' || symbol == '&' || table == '/' && symbol in "rmn" -> AprsCategory.INFRASTRUCTURE
        symbol == '>' || table == '/' && symbol in mobile -> AprsCategory.MOBILE
        table == '/' && symbol in fixed -> AprsCategory.FIXED
        else -> AprsCategory.OTHER
    }
}

object AprsGeo {
    private val names = listOf("N", "NE", "E", "SE", "S", "SV", "V", "NV")
    /** Initial great-circle bearing in degrees, 0 = north. */
    fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val a = Math.toRadians(lat1); val b = Math.toRadians(lat2); val d = Math.toRadians(lon2 - lon1)
        return (Math.toDegrees(atan2(sin(d) * cos(b), cos(a) * sin(b) - sin(a) * cos(b) * cos(d))) + 360) % 360
    }
    fun compass(degrees: Double) = names[((degrees + 22.5) / 45).toInt().mod(8)]
    fun relation(from: AprsPosition, to: AprsPosition): String {
        val km = AprsProtocol.distance(from.lat, from.lon, to.lat, to.lon)
        if (km < .05) return "aici"
        val deg = bearing(from.lat, from.lon, to.lat, to.lon)
        return String.format(Locale.US, if (km < 10) "%.1f km %s (%.0f°)" else "%.0f km %s (%.0f°)", km, compass(deg), deg)
    }
    fun age(at: Long, now: Long): String {
        if (at <= 0) return "—"
        val s = ((now - at) / 1000).coerceAtLeast(0)
        return when { s < 60 -> "acum"; s < 3600 -> "${s / 60} min"; s < 86400 -> "${s / 3600} h ${s % 3600 / 60} min"; s < 172800 -> "1 zi"; else -> "${s / 86400} zile" }
    }
}

/** Filter shared by the map and the station list. Own position is always kept. */
data class AprsFilter(val query: String = "", val source: String? = null, val maxAgeMinutes: Int? = null, val maxKm: Int? = null, val category: AprsCategory = AprsCategory.ALL) {
    val active get() = query.isNotBlank() || source != null || maxAgeMinutes != null || maxKm != null || category != AprsCategory.ALL
    /** Stations without a position pass only when neither distance nor category is limited. */
    fun matches(label: String, position: AprsPosition?, from: String, time: Long, now: Long, own: AprsPosition?): Boolean {
        if (query.isNotBlank() && !label.contains(query.trim(), true) && position?.comment?.contains(query.trim(), true) != true) return false
        if (source != null && from != source) return false
        if (maxAgeMinutes != null && now - time > maxAgeMinutes * 60_000L) return false
        if (category != AprsCategory.ALL && (position == null || AprsSymbols.category(position.table, position.symbol) != category)) return false
        // Without an own position the distance is unknown, so the limit cannot be applied.
        if (maxKm != null && own != null && (position == null || AprsProtocol.distance(own.lat, own.lon, position.lat, position.lon) > maxKm)) return false
        return true
    }
}

/** Finding whose track was touched, and what is known about it. */
object AprsTrack {
    /** Distance from a touched place to the nearest piece of a drawn line, with the index of the closer end. */
    fun nearest(line: List<Pair<Float, Float>>, x: Float, y: Float, broken: (Int) -> Boolean = { false }): Pair<Float, Int>? { var best: Pair<Float, Int>? = null
        for (i in 1 until line.size) { if (broken(i)) continue; val (ax, ay) = line[i - 1]; val (bx, by) = line[i]; val dx = bx - ax; val dy = by - ay; val n = dx * dx + dy * dy; val t = if (n == 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / n).coerceIn(0f, 1f)
            val d = kotlin.math.hypot(x - ax - t * dx, y - ay - t * dy); if (best == null || d < best.first) best = d to if (t < .5f) i - 1 else i }
        return best }
    fun km(l: List<AprsPosition>) = l.zipWithNext().sumOf { (a, b) -> if (b.start) 0.0 else AprsProtocol.distance(a.lat, a.lon, b.lat, b.lon) }
    /** Hours of track that can be shown; 0 is everything kept. */
    val windows = listOf(1, 3, 6, 24, 0); const val USUAL = 24
    fun window(hours: Int) = when (hours) { 0 -> "tot, până la 7 zile"; 1 -> "ultima oră"; 24 -> "ultimele 24 de ore"; else -> "ultimele $hours ore" }
    /** Places without a time come from old files; they are shown only when everything is asked for. */
    fun since(l: List<AprsPosition>, hours: Int, now: Long) = if (hours <= 0 || l.isEmpty() || l[0].at > now - hours * 3_600_000L) l else l.filter { it.at > 0 && now - it.at <= hours * 3_600_000L }
    private fun prefs(c: android.content.Context) = c.getSharedPreferences("aprs_settings", android.content.Context.MODE_PRIVATE)
    fun hours(c: android.content.Context) = prefs(c).getInt("trackHours", USUAL).let { if (it in windows) it else USUAL }
    fun keepHours(c: android.content.Context, h: Int) = prefs(c).edit().putInt("trackHours", if (h in windows) h else USUAL).apply()
    private fun clock(t: Long, z: java.util.TimeZone, now: Long): String { fun f(p: String): java.text.SimpleDateFormat { return java.text.SimpleDateFormat(p, java.util.Locale.ROOT).apply { timeZone = z } }; return f(if (f("yyyyMMdd").format(t) == f("yyyyMMdd").format(now)) "HH:mm" else "dd.MM HH:mm").format(t) }
    private fun length(v: Double) = if (v < 10) String.format(java.util.Locale.ROOT, "%.1f", v).replace('.', ',') + " km" else "${Math.round(v)} km"
    /** "12 poziții · 34 km · 14:02–15:10" */
    fun words(l: List<AprsPosition>, now: Long, z: java.util.TimeZone = java.util.TimeZone.getDefault()): String { if (l.size < 2) return ""; val t = l.map { it.at }.filter { it > 0 }
        return listOfNotNull("${l.size} poziții", length(km(l)), if (t.size < 2) null else clock(t.first(), z, now) + "–" + clock(t.last(), z, now)).joinToString(" · ") }
    /** What was heard at one place of the track. */
    fun point(l: List<AprsPosition>, i: Int, now: Long, z: java.util.TimeZone = java.util.TimeZone.getDefault()): String { val p = l.getOrNull(i) ?: return ""
        return listOfNotNull("poziția ${i + 1} din ${l.size}", if (p.at > 0) "la " + clock(p.at, z, now) else null, p.speedKnots?.takeIf { it > 0 }?.let { "${Math.round(it * 1.852)} km/h" }).joinToString(", ") }
}

/** Observed track: ignores repeats and keeps a bounded number of points. */
fun appendTrail(trail: List<AprsPosition>, next: AprsPosition, limit: Int = 60): List<AprsPosition> {
    val last = trail.lastOrNull()
    if (last != null && abs(last.lat - next.lat) < 1e-5 && abs(last.lon - next.lon) < 1e-5) return trail
    return (trail + next).takeLast(limit)
}
