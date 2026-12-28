package ro.radioiot.control

import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale
import kotlin.math.roundToInt

/** One bubble of a conversation; [out] is present for messages sent from this phone. */
data class AprsLine(val text: String, val at: Long, val out: AprsOutgoing? = null)
data class AprsThread(val call: String, val lines: List<AprsLine>, val unread: Int) { val last get() = lines.last() }

/** Conversations built from the stored messages, and the short sentences of the APRS page. */
object AprsTalk {
    const val LIMIT = 67; private const val PATIENCE = 10 * 60_000L; const val ATTEMPTS = 4
    /** Newest conversation first. A message is unread when it is newer than [since] and than the last look at that conversation. */
    fun threads(incoming: Collection<AprsIncoming>, outgoing: Collection<AprsOutgoing>, read: Map<String, Long>, since: Long): List<AprsThread> =
        (incoming.map { AprsProtocol.normalize(it.from) to AprsLine(it.text, it.at) } + outgoing.map { AprsProtocol.normalize(it.recipient) to AprsLine(AprsProtocol.readMessage(it.packet.info)?.text.orEmpty(), it.at, it) })
            .groupBy({ it.first }, { it.second }).map { (call, l) -> AprsThread(call, l.sortedBy { it.at }, l.count { it.out == null && it.at > maxOf(since, read[call] ?: 0L) }) }.sortedByDescending { it.last.at }
    fun waiting(m: AprsOutgoing, now: Long) = m.open && now - m.at <= PATIENCE
    fun state(m: AprsOutgoing, now: Long) = when {
        m.state.startsWith("ACK") -> "confirmat ✓"; m.state.startsWith("REJ") -> "refuzat de destinatar"
        m.answered -> "ți-a răspuns ✓"
        waiting(m, now) -> "aștept confirmarea" + if (m.attempts > 1) ", încercarea ${m.attempts}" else ""
        else -> "neconfirmat" + if (m.attempts < ATTEMPTS) ", apasă ca să retrimiți" else ""
    }
    /** APRS carries plain ASCII: Romanian letters lose their marks, typographic quotes and dashes become simple ones, the rest is dropped. */
    fun plain(s: String): String = Normalizer.normalize(s.replace(Regex("[„”“«»]"), "\"").replace(Regex("[’‘]"), "'").replace(Regex("[–—]"), "-").replace("…", "...").replace(Regex("\\s+"), " "), Normalizer.Form.NFD).filter { it.code in 32..126 && it !in "{|~" }.trim()
    fun parse(s: String): Map<String, Long> = runCatching { val o = JSONObject(s); o.keys().asSequence().associateWith { o.getLong(it) } }.getOrDefault(emptyMap())
    fun format(m: Map<String, Long>) = JSONObject().also { o -> m.entries.sortedByDescending { it.value }.take(100).forEach { o.put(it.key, it.value) } }.toString()

    fun count(n: Int) = if (n == 1) "o stație" else if (n == 0 || n % 100 in 1..19) "$n stații" else "$n de stații"
    fun age(minutes: Int?) = when (minutes) { null -> "oricând"; 60 -> "ultima oră"; in 1..59 -> "ultimele $minutes min"; else -> "ultimele ${minutes / 60} ore" }
    /** Label of the filter button over the map. */
    fun chip(shown: Int, f: AprsFilter) = count(shown) + " · " + age(f.maxAgeMinutes) + if (f.copy(maxAgeMinutes = null).active) " · filtrate" else ""
    /** "acum 4 min" and "chiar acum" read naturally after "auzită". */
    fun heard(at: Long, now: Long) = AprsGeo.age(at, now).let { if (it == "acum") "chiar acum" else "acum $it" }
    /** The three facts of the station card: where, how it moves or its weather, and how it was heard. */
    fun facts(s: AprsStation, me: AprsPosition?): List<Pair<String, String>> {
        val p = s.position; val wx = AprsWx.parse(s.packet); val l = ArrayList<Pair<String, String>>()
        if (p != null && me != null) { val km = AprsProtocol.distance(me.lat, me.lon, p.lat, p.lon)
            l += if (km < .05) "aici" to "lângă mine" else (if (km < 10) AprsFacts.number(km) else "${km.roundToInt()}") + " km" to "spre " + AprsFacts.direction(AprsGeo.bearing(me.lat, me.lon, p.lat, p.lon).roundToInt()) }
        else l += if (p == null) "—" to "fără poziție" else "—" to "poziția mea lipsește"
        val knots = p?.speedKnots
        if (wx?.temperatureC != null) l += AprsFacts.number(wx.temperatureC) + " °C" to "temperatură"
        else if (wx == null && knots != null) l += if (knots == 0) "oprită" to "0 km/h" else "${(knots * 1.852).roundToInt()} km/h" to (p.course?.takeIf { it > 0 }?.let { "merge spre " + AprsFacts.direction(it) } ?: "viteză")
        l += if (s.source == "RF") "Radio" to "auzită direct sau repetată" else "Internet" to "nu prin radio"
        return l
    }
    /** Current value shown on a closed settings row. */
    fun position(profile: Int, minutes: Int, smart: Boolean) = (if (smart) "Adaptiv, cel mult $minutes min" else "La $minutes " + if (minutes % 100 in 1..19) "minute" else "de minute") + if (profile == 1) ", stație fixă" else ", din GPS"
}
