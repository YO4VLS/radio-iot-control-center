package ro.radioiot.control

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** A place, station or satellite the antenna can be turned to. [ground] is the height above the sea when it is known. */
data class LabTarget(val kind: Kind, val name: String, val detail: String, val lat: Double, val lon: Double, val hz: Long? = null, val sat: Int? = null, val rough: Double = 0.0) {
    enum class Kind(val title: String, val icon: String) { PLACE("Loc", "map"), LOCATOR("Locator", "globe"), POINT("Coordonate", "pin"), REPEATER("Repetor", "radio"), APRS("Stație APRS", "person"), SATELLITE("Satelit", "satellite") }
    val key get() = "${kind.name}:${sat ?: name}"
}
object LabTargets {
    private val point = Regex("""\s*([-+]?\d{1,2}(?:[.,]\d+)?)\s*°?\s*[;, ]\s*([-+]?\d{1,3}(?:[.,]\d+)?)\s*°?\s*""")
    /** "45.65, 25.60" or "45,65; 25,60"; null when the text is something else. */
    fun coordinates(s: String): Pair<Double, Double>? { val m = point.matchEntire(s) ?: return null; val y = m.groupValues[1].replace(',', '.').toDouble(); val x = m.groupValues[2].replace(',', '.').toDouble(); return if (y in -90.0..90.0 && x in -180.0..180.0) y to x else null }
    /** Everything that matches the typed text, exact kinds first. Distances only order the list. */
    fun find(text: String, towns: List<MetPlace.Town>, repeaters: List<Repeater>, heard: List<LabTarget>, own: Pair<Double, Double>?): List<LabTarget> {
        val t = text.trim(); val q = MetPlace.plain(t); if (q.length < 2) return emptyList(); val out = ArrayList<LabTarget>()
        coordinates(t)?.let { (y, x) -> out += LabTarget(LabTarget.Kind.POINT, String.format(Locale.US, "%.4f, %.4f", y, x), "Punct introdus de tine", y, x) }
        val u = t.uppercase(Locale.ROOT); if (HamMath.validLocator(u) && u.length >= 4) { val (y, x) = HamMath.center(u); out += LabTarget(LabTarget.Kind.LOCATOR, u, "Mijlocul pătratului", y, x, rough = if (u.length == 4) 70.0 else if (u.length == 6) 5.0 else .5) }
        q.filter { it.isLetterOrDigit() }.let { n -> if (n.length >= 2 && qoNames.any { it.startsWith(n) }) out += qo100 }
        SatGuide.all.filter { q in MetPlace.plain(it.name) }.forEach { out += satellite(it) }
        fun near(y: Double, x: Double) = own?.let { AprsProtocol.distance(it.first, it.second, y, x) } ?: 0.0
        out += heard.filter { q in MetPlace.plain(it.name) }.take(8)
        out += repeaters.filter { q in MetPlace.plain(it.call) || q in MetPlace.plain(it.name) }.sortedBy { near(it.lat, it.lon) }.take(12).map(::repeater)
        out += MetPlace.find(towns, t).sortedBy { near(it.lat, it.lon) }.take(8).map { LabTarget(LabTarget.Kind.PLACE, it.name, "Localitate", it.lat, it.lon, rough = 2.0) }
        return out.distinctBy { it.key + it.lat }.take(24)
    }
    /** Catalogue number of Es'hail-2. It never moves for an observer, so no orbital elements are needed. */
    const val QO100 = 43700
    val qo100 = LabTarget(LabTarget.Kind.SATELLITE, "QO-100", "Stă fix pe cer. Fasciculul unei parabole offset pleacă mai sus decât pare: la înălțime urmează scala suportului, nu înclinarea farfuriei.", 0.0, SatMath.QO100_LON, null, QO100)
    private val qoNames = listOf("qo100", "q100", "oscar100", "eshail2")
    fun satellites() = listOf(qo100) + SatGuide.all.map(::satellite)
    fun satellite(s: SatInfo) = LabTarget(LabTarget.Kind.SATELLITE, s.name, s.plain, 0.0, 0.0, s.uses.firstOrNull()?.down, s.id)
    /** Positions in the public list are rounded to about 1 km. */
    fun repeater(r: Repeater) = LabTarget(LabTarget.Kind.REPEATER, r.call.ifBlank { r.name }.ifBlank { Repeater.mhz(r.listen) }, listOf(r.name, Repeater.mhz(r.listen) + " MHz").filter { it.isNotBlank() }.joinToString(" · "), r.lat, r.lon, r.listen, rough = 1.0)
    fun nearest(l: List<Repeater>, own: Pair<Double, Double>, today: String) = l.filter { it.valid(today) }.sortedBy { it.km(own) }.take(15).map(::repeater)
    fun write(l: List<LabTarget>) = JSONArray().apply { l.forEach { t -> put(JSONObject().put("k", t.kind.name).put("n", t.name).put("d", t.detail).put("y", t.lat).put("x", t.lon).put("r", t.rough).apply { t.hz?.let { put("f", it) }; t.sat?.let { put("s", it) } }) } }.toString()
    fun read(s: String): List<LabTarget> = runCatching { val a = JSONArray(s); (0 until a.length()).mapNotNull { i -> runCatching { val o = a.getJSONObject(i); LabTarget(LabTarget.Kind.valueOf(o.getString("k")), o.getString("n"), o.optString("d"), o.getDouble("y"), o.getDouble("x"), if (o.has("f")) o.getLong("f") else null, if (o.has("s")) o.getInt("s") else null, o.optDouble("r", 0.0)) }.getOrNull() } }.getOrDefault(emptyList())
}
