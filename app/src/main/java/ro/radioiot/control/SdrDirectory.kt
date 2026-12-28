package ro.radioiot.control

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import kotlin.math.*

data class WebReceiver(val name: String, val url: String, val type: String, val lat: Double, val lon: Double) {
    fun json(): JSONObject = JSONObject().put("n", name).put("u", url).put("t", type).put("y", lat).put("x", lon)
}

/** Public receivers listed by their owners on receiverbook.de. */
object SdrDirectory {
    const val PAGE = "https://www.receiverbook.de/map"
    val regions = listOf("Toată lumea", "Europa", "America de Nord", "America de Sud", "Asia", "Africa", "Oceania")
    val bands = listOf("Toate benzile", "HF / unde scurte", "VHF / UHF", "Aviație", "QO-100 / satelit")
    /** Narrow band transponder of QO-100. Both pages answered on 28.12.2026; the first one also took the frequency from the address. */
    val qo100 = listOf(WebReceiver("QO-100 • BATC și AMSAT-UK, Goonhilly", "https://eshail.batc.org.uk/nb/", "WebSDR", 50.05, -5.18), WebReceiver("QO-100 • DL0FHR, Rosenheim", "https://openwebrx.db0fhr.de/", "OpenWebRX", 47.87, 12.11))
    const val QO100_BAND = 4
    /** What the owner sees first: favourites, then the QO-100 receivers known by the application, then the public list. */
    fun merged(own: List<WebReceiver>, public: List<WebReceiver>) = (own + qo100 + public).distinctBy { it.url }
    fun safe(u: String) = runCatching { val x = URI(u.trim()); x.scheme in setOf("http", "https") && !x.host.isNullOrBlank() && x.userInfo == null }.getOrDefault(false)
    fun parse(page: String): List<WebReceiver> {
        val at = page.indexOf("var receivers = ["); require(at >= 0) { "Formatul listei s-a schimbat" }
        val sites = JSONArray(org.json.JSONTokener(page.substring(page.indexOf('[', at)))); val out = ArrayList<WebReceiver>()
        for (i in 0 until min(sites.length(), 10000)) { val s = sites.optJSONObject(i) ?: continue; val c = s.optJSONObject("location")?.optJSONArray("coordinates") ?: continue; val x = c.optDouble(0); val y = c.optDouble(1); val r = s.optJSONArray("receivers") ?: continue
            for (k in 0 until min(r.length(), 50)) { val e = r.optJSONObject(k) ?: continue; val u = e.optString("url"); if (!safe(u) || !(abs(y) <= 90 && abs(x) <= 180)) continue
                out += WebReceiver(clean(e.optString("label")).ifBlank { clean(s.optString("label")) }.ifBlank { URI(u.trim()).host }, u.trim(), e.optString("type").take(20), y, x) } }
        require(out.isNotEmpty()) { "Lista este goală" }; return out.distinctBy { it.url }
    }
    private fun clean(s: String) = s.replace(Regex("<[^>]*>"), " ").replace("&amp;", "&").filter { !it.isISOControl() }.replace("\\", "").replace(Regex("\\s+"), " ").trim(' ', '#', '*', '|', '-').take(140)
    fun write(l: List<WebReceiver>) = JSONArray(l.map { it.json() }).toString()
    fun read(s: String): List<WebReceiver> = runCatching { val a = JSONArray(s); (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { WebReceiver(it.optString("n"), it.optString("u"), it.optString("t"), it.optDouble("y", 0.0), it.optDouble("x", 0.0)) }?.takeIf { safe(it.url) } } }.getOrDefault(emptyList())
    /** Coarse continents from coordinates; the list carries no country field. */
    fun region(y: Double, x: Double) = when { y in 34.5..72.0 && x in -25.0..45.0 && !(y < 37.5 && x in -6.0..11.5) || y in 72.0..82.0 && x in 5.0..70.0 -> "Europa"; y in -30.0..30.0 && x < -150 -> "Oceania"; y > 7.5 && x in -170.0..-25.0 -> "America de Nord"; x in -95.0..-30.0 -> "America de Sud"; y in -37.0..37.6 && x in -26.0..34.0 || y < 12 && x in 34.0..52.0 -> "Africa"; y < 0 && x > 110 || y < 25 && x > 160 || x < -130 -> "Oceania"; else -> "Asia" }
    fun covers(n: String, band: Int): Boolean { val s = n.lowercase(Locale.ROOT); return when (band) {
        1 -> Regex("\\bhf\\b|\\blf\\b|\\bmf\\b|shortwave|\\b(160|80|60|40|30|20|17|15|10) ?m\\b|\\b0(?:[.,]0\\d*)?(?: ?k?hz)? ?[-–] ?(30|32|64)\\b|30 ?mhz|32 ?mhz").containsMatchIn(s)
        2 -> Regex("vhf|uhf|\\b2 ?m\\b|70 ?cm|14[4-6] ?mhz|43\\d ?mhz").containsMatchIn(s); 3 -> Regex("air ?band|airport|ads-?b|acars|aero|avia").containsMatchIn(s); 4 -> Regex("qo-?100|es.?hail|satel").containsMatchIn(s); else -> true } }
    /** KiwiSDR receivers cover 0–30 MHz by design, so they always match the short-wave filter. */
    fun filter(l: List<WebReceiver>, text: String, region: Int, type: String, band: Int, here: Pair<Double, Double>?): List<Pair<WebReceiver, Int?>> {
        val words = text.lowercase(Locale.ROOT).split(' ').filter { it.isNotBlank() }
        return l.filter { r -> val n = (r.name + " " + r.url).lowercase(Locale.ROOT); words.all { it in n } && (region == 0 || region(r.lat, r.lon) == regions[region]) && (type.isBlank() || r.type == type) && (covers(r.name, band) || band == 1 && r.type == "KiwiSDR") }
            .map { r -> r to here?.let { distance(it.first, it.second, r.lat, r.lon) } }.let { x -> if (here != null) x.sortedBy { it.second } else x.sortedBy { it.first.name.lowercase(Locale.ROOT) } }
    }
    fun distance(a: Double, b: Double, c: Double, d: Double): Int { val y = Math.toRadians(c - a); val x = Math.toRadians(d - b); val h = sin(y / 2).pow(2) + cos(Math.toRadians(a)) * cos(Math.toRadians(c)) * sin(x / 2).pow(2); return (12742 * asin(min(1.0, sqrt(h)))).roundToInt() }
    val modes = listOf("AM", "USB", "LSB", "CW", "NFM", "WFM")
    /** Adds the start frequency in the form each server program accepts. */
    fun tuned(r: WebReceiver, hz: Long?, mode: String): String { if (hz == null) return r.url
        val m = mode.lowercase(Locale.ROOT); val k = String.format(Locale.ROOT, "%.3f", hz / 1000.0).trimEnd('0').trimEnd('.'); val base = r.url.substringBefore('#').substringBefore('?')
        return when (r.type) { "KiwiSDR" -> base + "?f=" + k + (if (m == "nfm") "nbfm" else if (m == "wfm") "am" else m) + "z8"; "OpenWebRX" -> "$base#freq=$hz,mod=$m"; "WebSDR" -> base + "?tune=" + k + (if (m == "nfm") "fm" else m); else -> r.url } }
}
