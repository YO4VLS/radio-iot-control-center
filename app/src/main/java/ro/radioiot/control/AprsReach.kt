package ro.radioiot.control

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

/** One own position sent by radio. [gate] is empty while nothing confirmed it; [first] is the station that heard it, empty when that one did not sign. */
data class AprsShot(val at: Long, val lat: Double, val lon: Double, val watched: Boolean, val gate: String = "", val first: String = "", val digis: Int = 0, val hidden: Boolean = false, val rig: String = "") { val confirmed get() = gate.isNotEmpty() }
/** Station heard here without any digipeater; [km] is the largest distance, with its moment and direction. */
data class AprsFar(val count: Int, val last: Long, val km: Double, val at: Long, val azimuth: Int, val lat: Double, val lon: Double, val air: Boolean)
/** Who received an own packet by radio, and how far away it is, when its position is known. */
data class AprsHop(val call: String, val km: Double?, val gateway: Boolean)
data class AprsReceiver(val call: String, val count: Int, val km: Double?, val last: Long, val gateway: Boolean)
/** Results of one antenna and power: [direct] packets reached a gateway without a digipeater. */
data class AprsRigScore(val rig: String, val yes: Int, val all: Int, val direct: Int, val km: Double?)
data class AprsBest(val call: String, val km: Double, val at: Long)

/** Confirmed radio reach in both directions, kept for a year. Pure; used on the main thread. */
class AprsReachLog {
    val shots = ArrayList<AprsShot>(); val heard = LinkedHashMap<String, AprsFar>(); private val places = LinkedHashMap<String, Pair<Double, Double>>()
    /** Adds a sent position, or completes it when more is known about it. [rig] is what was in use when it left. */
    fun put(s: AprsSent, rig: String = ""): Boolean {
        if (!s.radio) return false; val p = AprsProtocol.position(AprsPacket(s.call, "APZRIO", emptyList(), s.info)) ?: return false; val a = s.arrival; val hop = a?.digis?.firstOrNull()
        val n = AprsShot(s.at, p.lat, p.lon, s.watched || a != null, a?.gate.orEmpty(), if (a == null) s.repeated.takeIf(AprsProtocol::validCall).orEmpty() else if (a.hidden) "" else hop ?: a.gate, a?.digis?.size ?: 0, a?.hidden == true, rig)
        val i = shots.indexOfLast { it.at == s.at }; if (i >= 0) { val m = n.copy(rig = shots[i].rig); if (shots[i] == m) return false; shots[i] = m } else { shots += n; while (shots.size > SHOTS) shots.removeAt(0) }; return true
    }
    /** Remembers where the gateways and digipeaters of this log are. */
    fun seen(p: AprsPacket, at: Long): Boolean { if (shots.none { it.first == p.source } || !own(p)) return false; val q = AprsProtocol.position(p) ?: return false; if (places[p.source] == q.lat to q.lon) return false; places[p.source] = q.lat to q.lon; while (places.size > 300) places.remove(places.keys.first()); return true }
    /** Latest receivers whose position is still missing. */
    fun unknown(limit: Int = 8) = shots.asReversed().asSequence().map { it.first }.filter { it.isNotEmpty() && it !in places }.distinct().take(limit).toList()
    fun reach(s: AprsShot): AprsHop? { if (s.first.isEmpty()) return null; return AprsHop(s.first, places[s.first]?.let { AprsProtocol.distance(s.lat, s.lon, it.first, it.second) }, s.first == s.gate) }
    fun rigs(): List<AprsRigScore> = shots.filter { it.rig.isNotEmpty() && it.watched }.groupBy { it.rig }.map { (r, l) -> AprsRigScore(r, l.count { it.confirmed }, l.size, l.count { it.confirmed && it.digis == 0 && !it.hidden }, l.mapNotNull { reach(it)?.km }.maxOrNull()) }.sortedByDescending { it.all }
    /** Setups with neighbouring packets, best documented first. */
    fun duels(): List<AprsRig.Duel> { val r = rigs().take(6).map { it.rig }; return r.flatMapIndexed { i, a -> r.drop(i + 1).map { AprsRig.compare(shots, a, it) } }.filter { it.pairs > 0 }.sortedByDescending { it.pairs } }
    fun best(): AprsBest? = shots.mapNotNull { s -> reach(s)?.let { h -> h.km?.let { AprsBest(h.call, it, s.at) } } }.maxByOrNull { it.km }
    /** Farthest first, then those without a known position. */
    fun receivers(): List<AprsReceiver> = shots.mapNotNull { s -> reach(s)?.let { s to it } }.groupBy { it.second.call }.map { (c, l) -> AprsReceiver(c, l.size, l.mapNotNull { it.second.km }.maxOrNull(), l.maxOf { it.first.at }, l.any { it.second.gateway }) }.sortedByDescending { it.km ?: -1.0 }
    /** Confirmed positions and those that could be checked, since [from]. */
    fun score(from: Long): Pair<Int, Int> { val l = shots.filter { it.at >= from && it.watched }; return l.count { it.confirmed } to l.size }
    /** A packet received by radio at [me]. Counted only when it came straight from its sender. */
    fun heard(p: AprsPacket, me: Pair<Double, Double>?, at: Long): Boolean {
        if (me == null || !own(p) || p.path.any { it.endsWith("*") || it.startsWith("q") }) return false; val q = AprsProtocol.position(p) ?: return false
        val km = AprsProtocol.distance(me.first, me.second, q.lat, q.lon); if (km > MAX) return false; val old = heard.remove(p.source); val air = q.table == '/' && q.symbol in "O^'Xg"
        val far = if (old != null && old.km >= km) old.copy(count = old.count + 1, last = at) else AprsFar((old?.count ?: 0) + 1, at, km, at, Math.round(AprsGeo.bearing(me.first, me.second, q.lat, q.lon)).toInt() % 360, q.lat, q.lon, air)
        heard[p.source] = far; while (heard.size > STATIONS) heard.remove(heard.keys.first()); return true
    }
    fun farthest() = heard.entries.filter { !it.value.air }.maxByOrNull { it.value.km }?.toPair()
    /** The position belongs to the sender: objects, items and third-party packets speak about somebody else. */
    private fun own(p: AprsPacket) = p.info.firstOrNull()?.let { it in "!=/@'`" } == true
    fun prune(now: Long) { shots.removeAll { now - it.at > KEEP }; heard.values.removeAll { now - it.last > KEEP } }
    fun clear() { shots.clear(); heard.clear(); places.clear() }

    fun write(): String = JSONObject().put("schema", 1)
        .put("sent", JSONArray().also { a -> shots.forEach { a.put(JSONArray().put(it.at).put(it.lat).put(it.lon).put(if (it.watched) 1 else 0).put(it.gate).put(it.first).put(it.digis).put(if (it.hidden) 1 else 0).put(it.rig)) } })
        .put("heard", JSONArray().also { a -> heard.forEach { (c, x) -> a.put(JSONArray().put(c).put(x.count).put(x.last).put(x.km).put(x.at).put(x.azimuth).put(x.lat).put(x.lon).put(if (x.air) 1 else 0)) } })
        .put("places", JSONArray().also { a -> places.forEach { (c, x) -> a.put(JSONArray().put(c).put(x.first).put(x.second)) } }).toString()
    fun read(text: String) {
        val o = JSONObject(text); require(o.getInt("schema") == 1) { "Jurnal necunoscut" }; clear()
        fun each(k: String, f: (JSONArray) -> Unit) { val a = o.optJSONArray(k) ?: return; for (i in 0 until a.length()) runCatching { f(a.getJSONArray(i)) } }
        each("sent") { shots += AprsShot(it.getLong(0), it.getDouble(1), it.getDouble(2), it.getInt(3) == 1, it.getString(4), it.getString(5), it.getInt(6), it.getInt(7) == 1, it.optString(8)) }
        each("heard") { heard[it.getString(0)] = AprsFar(it.getInt(1), it.getLong(2), it.getDouble(3), it.getLong(4), it.getInt(5), it.getDouble(6), it.getDouble(7), it.getInt(8) == 1) }
        each("places") { places[it.getString(0)] = it.getDouble(1) to it.getDouble(2) }
    }
    fun state(s: AprsShot) = if (s.confirmed) "ajuns la server" else if (s.first.isNotEmpty()) "repetat, fără confirmare de la server" else if (s.watched) "neconfirmat" else "neverificat"
    fun csv(zone: ZoneId): String {
        val f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zone); fun n(v: Double?, d: Int) = v?.let { String.format(Locale.ROOT, "%.${d}f", it) }.orEmpty()
        val rows = shots.map { s -> val h = reach(s); s.at to listOf("emis", h?.call.orEmpty(), n(h?.km, 1), "", n(s.lat, 5), n(s.lon, 5), s.gate, "${s.digis + if (s.hidden) 1 else 0}", state(s), s.rig) } +
            heard.map { (c, x) -> x.at to listOf("recepționat direct", c, n(x.km, 1), "${x.azimuth}", "", "", "", "0", "de ${x.count} ori", "") }
        return "\uFEFFdata,sens,statia,km,azimut,latitudinea mea,longitudinea mea,igate,digipeatere,stare,antena si puterea\r\n" + rows.sortedBy { it.first }.joinToString("") { (at, r) -> (listOf(f.format(Instant.ofEpochMilli(at))) + r).joinToString(",", postfix = "\r\n") { AprsExport.cell(it) } }
    }
    companion object { const val SHOTS = 1000; const val STATIONS = 500; const val KEEP = 365 * 86_400_000L; /** Farther than any known direct contact on this band: a wrong position. */ const val MAX = 3000.0 }
}

/** The one log of the process, on this phone only, never in backups. It follows the choice to keep the APRS history. */
object AprsReach {
    val log = AprsReachLog(); private val io = Executors.newSingleThreadExecutor(); private var file: File? = null; /** What is written next to the positions sent from now on. */ var rig = ""; private set; private var keep = true; private var dirty = false
    private val main by lazy { Handler(Looper.getMainLooper()) }; private val later = Runnable { flush() }
    fun use(c: Context, label: String) { rig = label; c.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE).edit().putString("rigNow", label).apply() }
    fun open(c: Context, on: Boolean) { if (file != null) return; rig = c.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE).getString("rigNow", "").orEmpty(); keep = on; val f = File(c.filesDir, "aprs/reach.json"); file = f; if (!on || !f.exists()) return
        runCatching { log.read(f.readText()); log.prune(System.currentTimeMillis()) }.onFailure { log.clear(); f.renameTo(File(f.path + ".bad")); AppLog.event(c, "APRS", "Jurnalul recepțiilor este ilizibil, pus deoparte: ${it.message}") } }
    private fun changed(yes: Boolean) { if (yes && !dirty) { dirty = true; if (file != null && keep) main.postDelayed(later, 20_000) } }
    fun sent(s: AprsSent) { changed(log.put(s, rig)); val a = s.arrival; (listOfNotNull(a?.gate, s.repeated) + a?.digis.orEmpty()).forEach { c -> AprsStore.book.stations[c]?.let { changed(log.seen(it.packet, it.time)) } } }
    /** Every packet of the application passes here; [me] is the own position, for those received by radio. */
    fun packet(p: AprsPacket, rf: Boolean, me: Pair<Double, Double>?, at: Long, own: String?) { changed(log.seen(p, at)); if (rf && p.source != own) changed(log.heard(p, me, at)) }
    fun flush() { val f = file ?: return; main.removeCallbacks(later); if (!dirty || !keep) return; dirty = false; log.prune(System.currentTimeMillis()); val text = log.write()
        io.execute { runCatching { f.parentFile?.mkdirs(); val t = File(f.path + ".new"); t.writeText(text); if (!t.renameTo(f)) t.delete() } } }
    fun keep(on: Boolean) { keep = on; if (on) { dirty = true; flush() } else { main.removeCallbacks(later); dirty = false; erase() } }
    fun clear() { log.clear(); dirty = false; main.removeCallbacks(later); erase() }
    private fun erase() { val f = file ?: return; io.execute { f.delete(); File(f.path + ".bad").delete() } }
}
