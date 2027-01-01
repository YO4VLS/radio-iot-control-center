package ro.radioiot.control

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** One entry of the callsign book. Without an SSID it means every station of that callsign. */
data class AprsBuddy(val call: String, val name: String = "", val follow: Boolean = false) {
    fun matches(source: String) = source == call || '-' !in call && source.substringBefore('-') == call
}
/** Callsign book and followed callsigns. Stored only on this phone. */
object AprsBuddies {
    const val ONLINE = 60 * 60_000L; const val QUIET = 30 * 60_000L; const val MAX = 200
    private fun prefs(c: Context) = c.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE)
    fun parse(s: String): List<AprsBuddy> = runCatching { val a = JSONArray(s); (0 until a.length()).mapNotNull { i -> val o = a.getJSONObject(i); val c = AprsProtocol.normalize(o.getString("c")); if (AprsProtocol.validCall(c)) AprsBuddy(c, o.optString("n").take(40), o.optBoolean("f")) else null } }.getOrDefault(emptyList())
    fun format(l: List<AprsBuddy>) = JSONArray().also { a -> l.forEach { a.put(JSONObject().put("c", it.call).put("n", it.name).put("f", it.follow)) } }.toString()
    fun put(l: List<AprsBuddy>, b: AprsBuddy) = (l.filter { it.call != b.call } + b).sortedBy { it.call }.take(MAX)
    fun load(c: Context) = parse(prefs(c).getString("buddies", "[]").orEmpty())
    fun save(c: Context, l: List<AprsBuddy>) = prefs(c).edit().putString("buddies", format(l)).apply().also { AprsTrackerState.follow(l) }
    /** Server filters add up, so followed stations arrive from anywhere, besides the chosen area. The server line has a length limit. */
    fun filter(base: String, l: List<AprsBuddy>, limit: Int = 200): String { var out = ""; for (b in l.filter { it.follow }) { val next = out + "/" + b.call + if ('-' in b.call) "" else "/${b.call}-*"; if (base.trim().length + 3 + next.length > limit) break; out = next }
        return if (out.isEmpty()) base else (base.trim() + " b" + out).trim() }
    /** What to tell after "Urmărește": whether the server already sends it. */
    fun told(now: Boolean = AprsTrackerState.active && AprsTrackerState.net) = if (now) "Urmărit de acum, oriunde s-ar afla. Primești o alertă când este auzit." else "Primești o alertă când este auzit. Ca să vină prin internet, pornește urmărirea din APRS → Hartă."
    /** Latest packet of the callsign, whichever its SSID. */
    fun last(b: AprsBuddy, stations: Collection<AprsStation>) = stations.filter { b.matches(it.packet.source) }.maxByOrNull { it.time }
    fun status(s: AprsStation?, now: Long): String { if (s == null) return "încă neauzit"; val via = if (s.source == "RF") "prin radio" else "prin internet"; val age = AprsGeo.age(s.time, now)
        return if (now - s.time <= ONLINE) "online, auzit " + (if (age == "acum") "acum" else "acum $age") + " $via" else "văzut ultima dată acum $age, $via" }
    /** Callsigns worth offering while typing: the book first, then the most recent stations. */
    fun suggest(l: List<AprsBuddy>, stations: Collection<AprsStation>) = (l.map { it.call } + stations.sortedByDescending { it.time }.map { it.packet.source }).filter(AprsProtocol::validCall).distinct().take(300)

    private val told = HashMap<String, Long>()
    /** Called for every received packet, from the screen and from the background tracker; announced once per half hour. */
    fun heard(c: Context, p: AprsPacket, rf: Boolean, now: Long) {
        val b = load(c).firstOrNull { it.follow && it.matches(p.source) } ?: return; val old = told[b.call]; if (old != null && now - old < QUIET) { told[b.call] = maxOf(old, now); return }; told[b.call] = now
        AlertCenter.post(c, AlertKind.FOLLOW, "follow", b.call.hashCode(), "${p.source} este pe APRS" + if (b.name.isBlank()) "" else " • ${b.name}", "Auzit " + (if (rf) "prin radio" else "prin internet") + (AprsProtocol.position(p)?.let { ", " + AprsSymbols.name(it.table, it.symbol).lowercase() } ?: "") + ".")
    }
}
