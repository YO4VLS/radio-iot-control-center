package ro.radioiot.control

import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Reception reports for the ISS radios, sent by amateurs to AMSAT. They show what was heard and when, not an official ARISS status. */
object IssReports {
    const val HOST = "https://status.amsat.org/api/v1/sat_info.php"
    data class Radio(val key: String, val title: String)
    val radios = listOf(Radio("ISS_[UHF_Digi]", "APRS 437,825 MHz"), Radio("ISS_[VHF_Digi]", "APRS 145,825 MHz"), Radio("ISS_[FM]", "Repetor FM"), Radio("ISS_[SSTV]", "Imagini SSTV"))
    data class Report(val at: Long, val heard: Boolean, val grid: String)
    fun url(key: String) = "$HOST?name=" + java.net.URLEncoder.encode(key, "UTF-8") + "&hours=96"
    fun parse(text: String): List<Report> { val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC"); isLenient = false }; val a = JSONArray(text)
        return (0 until a.length()).mapNotNull { i -> val o = a.optJSONObject(i) ?: return@mapNotNull null; val at = runCatching { f.parse(o.optString("reported_time"))!!.time }.getOrNull() ?: return@mapNotNull null
            // Anything else, such as "Telemetry Only", says nothing about this radio.
            val heard = when (o.optString("report")) { "Heard" -> true; "Not Heard" -> false; else -> return@mapNotNull null }
            Report(at, heard, o.optString("grid_square").take(6)) }.sortedByDescending { it.at } }
    fun line(r: Radio, l: List<Report>, now: Long): String { val past = l.filter { it.at <= now + 600_000 }; val yes = past.firstOrNull { it.heard }; val after = past.count { !it.heard && (yes == null || it.at > yes.at) }
        fun reports(n: Int) = if (n == 1) "un raport „nu se aude”" else "$n rapoarte „nu se aude”"
        return "${r.title}: " + when { past.isEmpty() -> "niciun raport în ultimele 4 zile"; yes == null -> "neauzit în ultimele 4 zile, " + reports(after)
            else -> "auzit ultima dată " + AprsGeo.age(yes.at, now).let { if (it.startsWith("acum")) it else "acum $it" } + (if (yes.grid.isBlank()) "" else " din ${yes.grid}") + (if (after == 0) "" else ", apoi " + reports(after)) } }
}
