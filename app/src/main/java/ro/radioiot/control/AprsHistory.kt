package ro.radioiot.control

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

data class AprsStation(val packet: AprsPacket, val position: AprsPosition?, val source: String, val time: Long, val positionAt: Long)
data class AprsIncoming(val from: String, val text: String, val id: String?, val at: Long)
data class AprsOutgoing(val packet: AprsPacket, val recipient: String, val id: String, val rf: Boolean, var state: String, var attempts: Int = 1, val at: Long = System.currentTimeMillis()) {
    val open get() = !state.startsWith("ACK") && !state.startsWith("REJ") && !answered
    /** The other station wrote back later, although no confirmation came. */
    val answered get() = state.startsWith(ANSWER)
    companion object { const val ANSWER = "RĂSPUNS" }
}

/** One point of the own GPS track; [start] opens a new segment after a long pause. */
data class OwnPoint(val lat: Double, val lon: Double, val at: Long, val start: Boolean)

/** Stations, tracks and messages. The same packet may be added twice (tracker and screen) without changing anything. */
class AprsBook {
    val stations = linkedMapOf<String, AprsStation>()
    val trails = linkedMapOf<String, List<AprsPosition>>()
    val incoming = linkedMapOf<String, AprsIncoming>()
    val outgoing = linkedMapOf<String, AprsOutgoing>()
    var ownTrack: List<OwnPoint> = emptyList(); private set
    /** Current segment, for the map. */
    var own: List<AprsPosition> = emptyList(); private set
    private var ownAt = 0L

    fun add(p: AprsPacket, rf: Boolean, at: Long, me: String?) {
        val key = AprsMapPoint.key(p); val old = stations[key]
        if (old == null || old.time < at || old.time == at && old.packet != p) {
            if (AprsMapPoint.deleted(p)) { stations.remove(key); trails.remove(key) } else {
                val pos = AprsProtocol.position(p); stations.remove(key)
                stations[key] = AprsStation(p, pos ?: old?.position, if (rf) "RF" else "IS", at, if (pos != null) at else old?.positionAt ?: 0L)
                // After a long silence the old track stays, but no straight line crosses the map.
                if (pos != null) trails[key] = appendTrail(trails[key].orEmpty(), pos.copy(at = at, start = old != null && old.positionAt > 0 && at - old.positionAt > GAP), TRACK)
                while (stations.size > 200) { val k = stations.keys.first(); stations.remove(k); trails.remove(k) }
            }
        }
        val m = AprsProtocol.readMessage(p.info) ?: return; if (me == null || AprsProtocol.normalize(m.to) != me) return
        fun confirm(id: String?, no: Boolean) { outgoing[id ?: return]?.takeIf { same(it.recipient, p.source) }?.let { it.state = if (no) "REJ primit" else "ACK primit de la ${p.source}" } }
        if (m.ack != null) { confirm(m.ack, m.rejection); return }; confirm(m.also, false)
        val k = p.source + ":" + (m.id ?: "$at"); val before = incoming.remove(k)
        // A repeated message keeps its first time, so it does not become unread again.
        incoming[k] = AprsIncoming(p.source, m.text, m.id, before?.takeIf { it.text == m.text && at - it.at in 0..3_600_000L }?.at ?: at)
        answered(incoming[k]!!)
        while (incoming.size > 40) incoming.remove(incoming.keys.first())
    }
    /** The same operator may answer from another device: YO3ABC-7 instead of YO3ABC. */
    private fun same(a: String, b: String) = AprsProtocol.normalize(a).substringBefore('-') == AprsProtocol.normalize(b).substringBefore('-')
    /** Many radios and programs answer without sending the confirmation. What was sent in the last day before the answer needs no repeating. */
    private fun answered(m: AprsIncoming) = outgoing.values.forEach { if (it.open && m.at - it.at in 3_000..86_400_000L && same(it.recipient, m.from)) it.state = AprsOutgoing.ANSWER + " de la ${m.from}" }
    /** Own track from GPS: small movements inside the position error are ignored. */
    fun move(lat: Double, lon: Double, accuracy: Float, at: Long): Boolean {
        if (accuracy > 50f) return false; val next = AprsPosition(lat, lon, '/', '>'); val last = ownTrack.lastOrNull(); val gap = last == null || at - ownAt > GAP
        if (last != null && !gap && AprsProtocol.distance(last.lat, last.lon, lat, lon) < .06) { ownAt = at; return false }
        ownTrack = (ownTrack + OwnPoint(lat, lon, at, gap)).takeLast(5000); own = if (gap) listOf(next) else appendTrail(own, next, 500); ownAt = at; return true
    }
    fun prune(now: Long) {
        stations.entries.removeAll { now - it.value.time > KEEP || it.value.time > now + 3_600_000L }; trails.keys.retainAll(stations.keys)
        // All tracks share one limit, so that the file stays small; the oldest places go first.
        val times = trails.values.flatMap { l -> l.map { it.at } }; val from = if (times.size <= TRACKS) now - KEEP else maxOf(now - KEEP, times.sorted()[times.size - TRACKS])
        for (k in trails.keys.toList()) { val l = trails.getValue(k); val n = l.filterIndexed { i, q -> q.at == 0L && times.size <= TRACKS || q.at >= from || i == l.size - 1 }; if (n.size != l.size) trails[k] = n }
        incoming.values.removeAll { now - it.at > KEEP_TEXT }; outgoing.values.removeAll { now - it.at > KEEP_TEXT }; ownTrack = ownTrack.filter { now - it.at <= KEEP }; if (now - ownAt > KEEP) own = emptyList()
    }
    fun clear() { stations.clear(); trails.clear(); incoming.clear(); outgoing.clear(); own = emptyList(); ownTrack = emptyList(); ownAt = 0 }

    private fun packet(p: AprsPacket) = JSONArray().put(p.source).put(p.destination).put(p.path.joinToString(",")).put(p.info)
    private fun packet(a: JSONArray) = AprsPacket(a.getString(0), a.getString(1), a.getString(2).split(',').filter { it.isNotBlank() }, a.getString(3))
    private fun track(l: List<AprsPosition>) = JSONArray().also { o -> l.forEach { o.put(Math.round(it.lat * 1e5)).put(Math.round(it.lon * 1e5)) } }
    private fun track(a: JSONArray) = (0 until a.length() / 2).map { AprsPosition(a.getLong(2 * it) / 1e5, a.getLong(2 * it + 1) / 1e5, '/', '>') }.filter { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }
    fun write(): String {
        val s = JSONArray(); stations.forEach { (k, x) -> val o = JSONObject().put("p", packet(x.packet)).put("s", x.source).put("t", x.time).put("a", x.positionAt); trails[k]?.let { o.put("w", track(it)); if (it.any { q -> q.at > 0 }) o.put("wt", JSONArray().also { z -> it.forEach { q -> z.put(q.at / 1000).put(q.speedKnots ?: -1) } }); val b = it.indices.filter { i -> it[i].start }; if (b.isNotEmpty()) o.put("wb", JSONArray(b)) }
            x.position?.let { q -> o.put("q", JSONArray().put(q.lat).put(q.lon).put(q.table.toString()).put(q.symbol.toString()).put(q.comment).put(q.course ?: -1).put(q.speedKnots ?: -1)) }; s.put(o) }
        val i = JSONArray(); incoming.values.forEach { i.put(JSONArray().put(it.from).put(it.text).put(it.id ?: "").put(it.at)) }
        val u = JSONArray(); outgoing.values.forEach { u.put(JSONObject().put("p", packet(it.packet)).put("r", it.recipient).put("i", it.id).put("f", it.rf).put("s", it.state).put("n", it.attempts).put("t", it.at)) }
        return JSONObject().put("schema", 1).put("stations", s).put("in", i).put("out", u).put("own", track(own)).put("ownAt", ownAt).put("ownTrack", JSONArray().also { o -> ownTrack.forEach { o.put(Math.round(it.lat * 1e5)).put(Math.round(it.lon * 1e5)).put(it.at / 1000).put(if (it.start) 1 else 0) } }).toString()
    }
    /** Replaces the content; a damaged entry is skipped, a damaged file throws. */
    fun read(text: String) {
        val o = JSONObject(text); require(o.getInt("schema") == 1) { "Istoric APRS necunoscut" }; clear()
        fun each(k: String, f: (JSONArray, Int) -> Unit) { val a = o.getJSONArray(k); for (n in 0 until a.length()) runCatching { f(a, n) } }
        each("stations") { a, n -> val x = a.getJSONObject(n); val p = packet(x.getJSONArray("p")); val k = AprsMapPoint.key(p)
            val q = x.optJSONArray("q")?.let { AprsPosition(it.getDouble(0), it.getDouble(1), it.getString(2)[0], it.getString(3)[0], it.getString(4), it.getInt(5).takeIf { v -> v >= 0 }, it.getInt(6).takeIf { v -> v >= 0 }) }
            stations[k] = AprsStation(p, q, x.getString("s"), x.getLong("t"), x.getLong("a")); x.optJSONArray("w")?.let { trails[k] = track(it).let { l -> val z = x.optJSONArray("wt"); if (z == null || z.length() != 2 * l.size) l else l.mapIndexed { i, q -> q.copy(at = z.getLong(2 * i) * 1000, speedKnots = z.getInt(2 * i + 1).takeIf { v -> v >= 0 }) } }; x.optJSONArray("wb")?.let { b -> val at = (0 until b.length()).map { b.getInt(it) }.toSet(); trails[k] = trails.getValue(k).mapIndexed { i, q -> if (i in at) q.copy(start = true) else q } } } }
        each("in") { a, n -> val x = a.getJSONArray(n); val id = x.getString(2).ifEmpty { null }; val at = x.getLong(3); incoming[x.getString(0) + ":" + (id ?: "$at")] = AprsIncoming(x.getString(0), x.getString(1), id, at) }
        each("out") { a, n -> val x = a.getJSONObject(n); val id = x.getString("i"); outgoing[id] = AprsOutgoing(packet(x.getJSONArray("p")), x.getString("r"), id, x.getBoolean("f"), x.getString("s"), x.getInt("n"), x.getLong("t")) }
        incoming.values.forEach(::answered)
        own = track(o.getJSONArray("own")); ownAt = o.optLong("ownAt")
        // Files written by v0.30 have no times: that track stays on the map but cannot be exported.
        o.optJSONArray("ownTrack")?.let { a -> ownTrack = (0 until a.length() / 4).map { OwnPoint(a.getLong(4 * it) / 1e5, a.getLong(4 * it + 1) / 1e5, a.getLong(4 * it + 2) * 1000, a.getInt(4 * it + 3) == 1) } }
    }
    companion object { const val GAP = 2 * 3_600_000L; const val TRACK = 1000; const val TRACKS = 12_000; const val KEEP = 7 * 86_400_000L; const val KEEP_TEXT = 30 * 86_400_000L }
}

/** The one book of the process, used on the main thread by the screen and by the tracker service. Stored only on this phone, never in backups. */
object AprsStore {
    val book = AprsBook()
    private val io = Executors.newSingleThreadExecutor(); private var loaded = false; private var dirty = false; private var file: File? = null; private var enabled = true
    private val main by lazy { Handler(Looper.getMainLooper()) }; private val later = Runnable { flush() }
    fun open(c: Context) {
        if (loaded) return; loaded = true; enabled = c.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE).getBoolean("keepHistory", true)
        val f = File(c.filesDir, "aprs/history.json"); file = f; AprsReach.open(c, enabled); if (!enabled) return
        runCatching { if (f.exists()) { book.read(f.readText()); book.prune(System.currentTimeMillis()) } }.onFailure { book.clear(); f.renameTo(File(f.path + ".bad")); AppLog.event(c, "APRS", "Istoric ilizibil, pus deoparte: ${it.message}") }
    }
    fun changed() { if (!dirty) { dirty = true; if (loaded && enabled) main.postDelayed(later, 30_000) } }
    fun flush() {
        AprsReach.flush(); val f = file ?: return; if (!dirty || !enabled) return; dirty = false; main.removeCallbacks(later); book.prune(System.currentTimeMillis()); val text = book.write()
        io.execute { runCatching { f.parentFile?.mkdirs(); val t = File(f.path + ".new"); t.writeText(text); if (!t.renameTo(f)) t.delete() } }
    }
    fun keep(c: Context, on: Boolean) {
        c.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE).edit().putBoolean("keepHistory", on).apply(); enabled = on; AprsReach.keep(on)
        if (on) { dirty = true; flush() } else { main.removeCallbacks(later); dirty = false; erase() }
    }
    fun clear() { AprsReach.clear(); book.clear(); dirty = false; main.removeCallbacks(later); erase() }
    private fun erase() { val f = file ?: return; io.execute { f.delete(); File(f.path + ".bad").delete() } }
}
