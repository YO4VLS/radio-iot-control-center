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
data class AprsShot(val at: Long, val lat: Double, val lon: Double, val watched: Boolean, val gate: String = "", val first: String = "", val digis: Int = 0, val hidden: Boolean = false, val rig: String = "") { val confirmed get() = gate.isNotEmpty(); /** Some station received it, even if the server did not. */ val heard get() = confirmed || first.isNotEmpty(); /** Its fate is known or was looked for. */ val checked get() = watched || heard }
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
    val hours = ArrayList<AprsHour>(); val rare = ArrayList<AprsRare>(); private var fresh: AprsRare? = null; private val now = HashSet<String>()
    val shots = ArrayList<AprsShot>(); val heard = LinkedHashMap<String, AprsFar>(); private val places = LinkedHashMap<String, Pair<Double, Double>>()
    /** Positions that no longer fit in [shots], by place and setup, so that the coverage map does not forget them. */
    val past = LinkedHashMap<Pair<AprsCover.Cell, String>, AprsPast>()
    private fun gather(s: AprsShot) { if (!s.checked) return; val k = AprsCover.cell(s.lat, s.lon, AprsCover.FINE) to s.rig; val o = past.remove(k); val h = reach(s); val farther = h?.km != null && h.km > (o?.km ?: -1.0)
        past[k] = AprsPast((o?.yes ?: 0) + if (s.heard) 1 else 0, (o?.all ?: 0) + 1, if (farther) h!!.call else o?.call?.ifEmpty { null } ?: h?.call.orEmpty(), if (farther) h!!.km else o?.km, maxOf(o?.last ?: 0, s.at)); while (past.size > PLACES) past.remove(past.keys.first()) }
    fun place(call: String) = places[call]
    /** Adds a sent position, or completes it when more is known about it. [rig] is what was in use when it left. */
    fun put(s: AprsSent, rig: String = ""): Boolean {
        if (!s.radio) return false; val p = AprsProtocol.position(AprsPacket(s.call, "APZRIO", emptyList(), s.info)) ?: return false; val a = s.arrival; val hop = a?.digis?.firstOrNull()
        val n = AprsShot(s.at, p.lat, p.lon, s.watched || a != null, a?.gate.orEmpty(), if (a == null) s.repeated.takeIf(AprsProtocol::validCall).orEmpty() else if (a.hidden) "" else hop ?: a.gate, a?.digis?.size ?: 0, a?.hidden == true, rig)
        val i = shots.indexOfLast { it.at == s.at }; if (i >= 0) { val m = n.copy(rig = shots[i].rig); if (shots[i] == m) return false; shots[i] = m } else { shots += n; while (shots.size > SHOTS) gather(shots.removeAt(0)) }; return true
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
        val km = AprsProtocol.distance(me.first, me.second, q.lat, q.lon); if (km > MAX || (heard[p.source]?.last ?: 0) >= at) return false; /* The open page hands over again what the tracker received. */ val old = heard.remove(p.source); val air = q.table == '/' && q.symbol in "O^'Xg"
        val far = if (old != null && old.km >= km) old.copy(count = old.count + 1, last = at) else AprsFar((old?.count ?: 0) + 1, at, km, at, Math.round(AprsGeo.bearing(me.first, me.second, q.lat, q.lon)).toInt() % 360, q.lat, q.lon, air)
        heard[p.source] = far; while (heard.size > STATIONS) heard.remove(heard.keys.first()); if (!air) hour(p.source, km, me, at); return true
    }
    private fun hour(call: String, km: Double, me: Pair<Double, Double>, at: Long) {
        val h = at / HOUR; val o = hours.lastOrNull()?.takeIf { it.hour == h && near(it.lat, it.lon, me) }; if (o == null) now.clear(); now += call
        if (o == null) { hours += AprsHour(h, me.first, me.second, 1, call, km); while (hours.size > HOURS) hours.removeAt(0) }
        else hours[hours.size - 1] = o.copy(stations = maxOf(o.stations, now.size), call = if (km > o.km) call else o.call, km = maxOf(km, o.km))
        compare(false, call, km, at, me.first, me.second)
    }
    private fun near(lat: Double, lon: Double, p: Pair<Double, Double>) = AprsProtocol.distance(lat, lon, p.first, p.second) <= AROUND
    /** Hours of one direction: stations heard here, or, for [tx], those that heard the own packets. */
    fun links(tx: Boolean): List<AprsHour> = if (!tx) hours else shots.mapNotNull { s -> reach(s)?.let { h -> h.km?.let { AprsHour(s.at / HOUR, s.lat, s.lon, 1, h.call, it) } } }.groupBy { it.hour }.map { (_, l) -> l.maxByOrNull { it.km }!!.copy(stations = l.map { it.call }.distinct().size) }
    /** Distance exceeded in only one of twenty hours near this place, in the last month. The last day is left out, so that an opening does not become its own normal. */
    fun usual(tx: Boolean, at: Long, lat: Double, lon: Double): AprsUsual {
        val l = links(tx).filter { at - it.hour * HOUR in 24 * HOUR..30 * 24 * HOUR && near(it.lat, it.lon, lat to lon) }; val days = l.map { it.hour / 24 }.distinct().size
        return AprsUsual(l.size, days, if (l.size < ENOUGH || days < DAYS) null else l.map { it.km }.sorted()[(l.size * 95 + 99) / 100 - 1])
    }
    private fun compare(tx: Boolean, call: String, km: Double, at: Long, lat: Double, lon: Double) {
        val last = rare.lastOrNull { it.tx == tx }; if (last != null && at - last.at < 6 * HOUR && km <= last.km * 1.25) return
        val u = usual(tx, at, lat, lon).km ?: return; if (km < maxOf(u * 1.5, u + 30)) return
        fresh = AprsRare(at, tx, call, km, u).also { rare += it }; while (rare.size > 50) rare.removeAt(0)
    }
    /** Looks again at the packets of the last two hours: the position of a gateway may come late. */
    fun reached(now: Long) { shots.filter { now - it.at in 0..2 * HOUR }.mapNotNull { s -> reach(s)?.takeIf { it.km != null }?.let { s to it } }.maxByOrNull { it.second.km!! }?.let { (s, h) -> compare(true, h.call, h.km!!, s.at, s.lat, s.lon) } }
    /** The unusual link found since the last question. */
    fun news(): AprsRare? = fresh.also { fresh = null }
    /** Farthest link of each of the last [days] days, oldest first. */
    fun byDay(tx: Boolean, at: Long, days: Int, zone: ZoneId): List<AprsDay> { fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val best = links(tx).groupBy { day(it.hour * HOUR) }.mapValues { e -> e.value.maxOf { it.km } }
        val f = DateTimeFormatter.ofPattern("dd.MM"); return (days - 1 downTo 0).map { val x = day(at).minusDays(it.toLong()); AprsDay(f.format(x), best[x]) } }
    /** Middle value of the farthest links for each hour of the day, over the last month. */
    fun byHour(tx: Boolean, at: Long, zone: ZoneId): List<Double?> { val l = links(tx).filter { at - it.hour * HOUR in 0..30 * 24 * HOUR }.groupBy { Instant.ofEpochMilli(it.hour * HOUR).atZone(zone).hour }
        return (0..23).map { h -> l[h]?.map { it.km }?.sorted()?.let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 } } }
    fun farthest() = heard.entries.filter { !it.value.air }.maxByOrNull { it.value.km }?.toPair()
    /** The position belongs to the sender: objects, items and third-party packets speak about somebody else. */
    private fun own(p: AprsPacket) = p.info.firstOrNull()?.let { it in "!=/@'`" } == true
    fun prune(now: Long) { past.values.removeAll { now - it.last > KEEP }; shots.removeAll { now - it.at > KEEP }; heard.values.removeAll { now - it.last > KEEP }; hours.removeAll { now - it.hour * HOUR > KEEP }; rare.removeAll { now - it.at > KEEP } }
    fun clear() { shots.clear(); past.clear(); heard.clear(); places.clear(); hours.clear(); rare.clear(); fresh = null; now.clear() }

    fun write(): String = JSONObject().put("schema", 1)
        .put("sent", JSONArray().also { a -> shots.forEach { a.put(JSONArray().put(it.at).put(it.lat).put(it.lon).put(if (it.watched) 1 else 0).put(it.gate).put(it.first).put(it.digis).put(if (it.hidden) 1 else 0).put(it.rig)) } })
        .put("heard", JSONArray().also { a -> heard.forEach { (c, x) -> a.put(JSONArray().put(c).put(x.count).put(x.last).put(x.km).put(x.at).put(x.azimuth).put(x.lat).put(x.lon).put(if (x.air) 1 else 0)) } })
        .put("hours", JSONArray().also { a -> hours.forEach { a.put(JSONArray().put(it.hour).put(it.lat).put(it.lon).put(it.stations).put(it.call).put(it.km)) } })
        .put("rare", JSONArray().also { a -> rare.forEach { a.put(JSONArray().put(it.at).put(if (it.tx) 1 else 0).put(it.call).put(it.km).put(it.usual)) } })
        .put("past", JSONArray().also { a -> past.forEach { (k, x) -> a.put(JSONArray().put(k.first.row).put(k.first.col).put(k.second).put(x.yes).put(x.all).put(x.call).put(x.km ?: -1.0).put(x.last)) } })
        .put("places", JSONArray().also { a -> places.forEach { (c, x) -> a.put(JSONArray().put(c).put(x.first).put(x.second)) } }).toString()
    fun read(text: String) {
        val o = JSONObject(text); require(o.getInt("schema") == 1) { "Jurnal necunoscut" }; clear()
        fun each(k: String, f: (JSONArray) -> Unit) { val a = o.optJSONArray(k) ?: return; for (i in 0 until a.length()) runCatching { f(a.getJSONArray(i)) } }
        each("sent") { shots += AprsShot(it.getLong(0), it.getDouble(1), it.getDouble(2), it.getInt(3) == 1, it.getString(4), it.getString(5), it.getInt(6), it.getInt(7) == 1, it.optString(8)) }
        each("heard") { heard[it.getString(0)] = AprsFar(it.getInt(1), it.getLong(2), it.getDouble(3), it.getLong(4), it.getInt(5), it.getDouble(6), it.getDouble(7), it.getInt(8) == 1) }
        each("hours") { hours += AprsHour(it.getLong(0), it.getDouble(1), it.getDouble(2), it.getInt(3), it.getString(4), it.getDouble(5)) }
        each("rare") { rare += AprsRare(it.getLong(0), it.getInt(1) == 1, it.getString(2), it.getDouble(3), it.getDouble(4)) }
        each("past") { past[AprsCover.Cell(it.getInt(0), it.getInt(1)) to it.getString(2)] = AprsPast(it.getInt(3), it.getInt(4), it.getString(5), it.getDouble(6).takeIf { d -> d >= 0 }, it.getLong(7)) }
        each("places") { places[it.getString(0)] = it.getDouble(1) to it.getDouble(2) }
    }
    fun state(s: AprsShot) = if (s.confirmed) "ajuns la server" else if (s.first.isNotEmpty()) "repetat, fără confirmare de la server" else if (s.watched) "neconfirmat" else "neverificat"
    fun csv(zone: ZoneId): String {
        val f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zone); fun n(v: Double?, d: Int) = v?.let { String.format(Locale.ROOT, "%.${d}f", it) }.orEmpty()
        val rows = shots.map { s -> val h = reach(s); s.at to listOf("emis", h?.call.orEmpty(), n(h?.km, 1), "", n(s.lat, 5), n(s.lon, 5), s.gate, "${s.digis + if (s.hidden) 1 else 0}", state(s), s.rig) } +
            heard.map { (c, x) -> x.at to listOf("recepționat direct", c, n(x.km, 1), "${x.azimuth}", "", "", "", "0", "de ${x.count} ori", "") }
        return "\uFEFFdata,sens,statia,km,azimut,latitudinea mea,longitudinea mea,igate,digipeatere,stare,antena si puterea\r\n" + rows.sortedBy { it.first }.joinToString("") { (at, r) -> (listOf(f.format(Instant.ofEpochMilli(at))) + r).joinToString(",", postfix = "\r\n") { AprsExport.cell(it) } }
    }
    companion object { const val SHOTS = 1000; const val PLACES = 5000; const val STATIONS = 500; const val HOURS = 2000; private const val HOUR = 3_600_000L; /** Kilometres around a place that count as the same place. */ const val AROUND = 20.0; const val ENOUGH = 20; const val DAYS = 5; const val KEEP = 365 * 86_400_000L; /** Farther than any known direct contact on this band: a wrong position. */ const val MAX = 3000.0 }
}

/** The one log of the process, on this phone only, never in backups. It follows the choice to keep the APRS history. */
object AprsReach {
    val log = AprsReachLog(); private val io = Executors.newSingleThreadExecutor(); private var file: File? = null; private var app: Context? = null; /** What is written next to the positions sent from now on. */ var rig = ""; private set; private var keep = true; private var dirty = false
    private val main by lazy { Handler(Looper.getMainLooper()) }; private val later = Runnable { flush() }
    fun use(c: Context, label: String) { rig = label; c.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE).edit().putString("rigNow", label).apply() }
    fun open(c: Context, on: Boolean) { if (file != null) return; app = c.applicationContext; rig = c.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE).getString("rigNow", "").orEmpty(); keep = on; val f = File(c.filesDir, "aprs/reach.json"); file = f; if (!on || !f.exists()) return
        runCatching { log.read(f.readText()); log.prune(System.currentTimeMillis()) }.onFailure { log.clear(); f.renameTo(File(f.path + ".bad")); AppLog.event(c, "APRS", "Jurnalul recepțiilor este ilizibil, pus deoparte: ${it.message}") } }
    private fun changed(yes: Boolean) { if (yes && !dirty) { dirty = true; if (file != null && keep) main.postDelayed(later, 60_000) } }
    fun sent(s: AprsSent) { changed(log.put(s, rig)); val a = s.arrival; (listOfNotNull(a?.gate, s.repeated) + a?.digis.orEmpty()).forEach { c -> AprsStore.book.stations[c]?.let { changed(log.seen(it.packet, it.time)) } }; far(true) }
    /** Every packet of the application passes here; [me] is the own position, for those received by radio. */
    fun packet(p: AprsPacket, rf: Boolean, me: Pair<Double, Double>?, at: Long, own: String?) { val place = log.seen(p, at); changed(place); if (rf && p.source != own) changed(log.heard(p, me, at)); far(place) }
    private fun far(tx: Boolean) { if (tx) log.reached(System.currentTimeMillis()); val r = log.news() ?: return; changed(true); val c = app ?: return
        val title = if (r.tx) "${r.call} te-a auzit de la ${Math.round(r.km)} km" else "Ai auzit ${r.call} de la ${Math.round(r.km)} km"; AppLog.event(c, "APRS", title)
        AlertCenter.post(c, AlertKind.APRS_FAR, "aprsfar", if (r.tx) 1 else 0, title, "Aici este normal până la ${Math.round(r.usual)} km. Poate fi propagare deosebită sau o poziție greșită.") }
    fun flush() { val f = file ?: return; main.removeCallbacks(later); if (!dirty || !keep) return; dirty = false; log.prune(System.currentTimeMillis()); val text = log.write()
        io.execute { runCatching { f.parentFile?.mkdirs(); val t = File(f.path + ".new"); t.writeText(text); if (!t.renameTo(f)) t.delete() } } }
    fun keep(on: Boolean) { keep = on; if (on) { dirty = true; flush() } else { main.removeCallbacks(later); dirty = false; erase() } }
    fun clear() { log.clear(); dirty = false; main.removeCallbacks(later); erase() }
    private fun erase() { val f = file ?: return; io.execute { f.delete(); File(f.path + ".bad").delete() } }
}
