package ro.radioiot.control

import java.util.Locale
import kotlin.math.roundToInt

/** One station heard in FT8, FT4 or WSPR. */
data class DigiSpot(val at: Long, val mode: String, val dial: Long, val audioHz: Double, val snr: Int, val dt: Double, val text: String, val from: String = "", val to: String = "", val grid: String = "", val dbm: Int? = null) {
    val cq get() = to == "CQ"
    val hz get() = dial + audioHz.toLong()
}

/** Reads decoder lines and keeps the stations heard in this session. */
object DigiStore {
    const val LIMIT = 600
    private val spots = ArrayDeque<DigiSpot>(); private val grids = LinkedHashMap<String, String>()
    private val native = Regex("""^(\d+) Hz \| ([+-]\d+) dB \| dt ([+-][\d.]+) s \| (.+)$""")
    private val square = Regex("[A-R]{2}[0-9]{2}")
    /** Callsign shape: a digit between letters, optional prefix or suffix. */
    private val call = Regex("(?=[A-Z0-9/]*[0-9])(?=[A-Z0-9/]*[A-Z])[A-Z0-9/]{3,11}")
    @Volatile var changes = 0; private set

    fun parse(line: String, mode: String, at: Long, dial: Long): DigiSpot? {
        val m = native.find(line.trim()) ?: return null; val (hz, snr, dt, text) = m.destructured; val s = DigiSpot(at, mode, dial, hz.toDouble(), snr.toInt(), dt.toDouble(), text)
        val w = text.replace("<", "").replace(">", "").split(' ').filter { it.isNotBlank() }; if (w.size < 2) return s
        // "RR73" has the shape of a grid square but always means the end of a contact.
        val grid = w.last().takeIf { w.size > 2 && square.matches(it) && it != "RR73" }.orEmpty()
        val cq = w[0] == "CQ" || w[0] == "QRZ" || w[0] == "DE"; val from = if (cq) w.drop(1).firstOrNull { call.matches(it) && !square.matches(it) } else w[1].takeIf { call.matches(it) }
        return s.copy(from = from ?: return s, to = if (cq) "CQ" else w[0], grid = grid)
    }
    @Synchronized fun add(s: DigiSpot): DigiSpot {
        if (s.from.isNotEmpty() && s.grid.isNotEmpty()) { grids.remove(s.from); grids[s.from] = s.grid; while (grids.size > 2000) grids.remove(grids.keys.first()) }
        val full = if (s.grid.isEmpty()) s.copy(grid = grids[s.from].orEmpty()) else s
        spots.addFirst(full); while (spots.size > LIMIT) spots.removeLast(); changes++; return full
    }
    @Synchronized fun all(): List<DigiSpot> = spots.toList()
    @Synchronized fun clear() { spots.clear(); changes++ }

    /** Latest reception of every station; [sort] 0 newest, 1 farthest, 2 strongest. */
    fun stations(l: List<DigiSpot>, own: String, sort: Int, cqOnly: Boolean): List<Pair<DigiSpot, Int>> {
        val seen = LinkedHashMap<String, DigiSpot>(); for (s in l) { if (cqOnly && !s.cq) continue; seen.putIfAbsent(if (s.from.isEmpty()) s.text else s.from + s.mode + s.dial, s) }
        val km = seen.values.associateWith { path(own, it.grid)?.first ?: -1.0 }
        val order: Comparator<DigiSpot> = when (sort) { 1 -> compareByDescending { km[it]!! }; 2 -> compareByDescending { it.snr }; else -> compareByDescending { it.at } }
        return seen.values.sortedWith(order).map { x -> x to l.count { x.from.isNotEmpty() && it.from == x.from && it.mode == x.mode && it.dial == x.dial } }
    }
    /** Kilometres and bearing between locators. */
    fun path(own: String, grid: String): Pair<Double, Int>? { if (!HamMath.validLocator(own) || !HamMath.validLocator(grid)) return null; val a = HamMath.center(own.uppercase(Locale.ROOT)); val b = HamMath.center(grid)
        return AprsProtocol.distance(a.first, a.second, b.first, b.second) to AprsGeo.bearing(a.first, a.second, b.first, b.second).roundToInt() % 360 }
    fun where(own: String, grid: String) = path(own, grid)?.let { (km, deg) -> "${km.roundToInt()} km • $deg° ${side(deg)}" }.orEmpty()
    fun side(deg: Int) = listOf("nord", "nord-est", "est", "sud-est", "sud", "sud-vest", "vest", "nord-vest")[((deg + 22) / 45) % 8]
    fun line(s: DigiSpot, own: String) = listOf("%+d dB".format(s.snr), "${s.audioHz.roundToInt()} Hz", s.text, CallCountry.of(s.from), where(own, s.grid)).filter { it.isNotBlank() }.joinToString(" • ")

    /** Text received in Morse, for the page and the receiver status. */
    private val cw = StringBuilder(); private var held = ""; private var lastNoise = false
    /** Lone E, T and I in a row are noise between transmissions and are not shown. */
    @Synchronized fun cw(s: String) { if (s != " ") { held += s; return }; if (held.isEmpty()) return
        val noise = held.all { it in "ETI?" } && held.length < 3; if (!(noise && lastNoise)) { cw.append(held).append(' '); if (cw.length > 6000) cw.delete(0, 1000); changes++ }; lastNoise = noise; held = "" }
    @Synchronized fun cwText() = (cw.toString() + held).trim()
    @Synchronized fun clearCw() { cw.setLength(0); held = ""; lastNoise = false; changes++ }
}
