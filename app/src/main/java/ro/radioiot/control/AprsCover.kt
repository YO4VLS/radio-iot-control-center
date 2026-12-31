package ro.radioiot.control

import kotlin.math.cos
import kotlin.math.floor

/** Own radio positions sent from one small area and setup, after they left the detailed list. [call] is the farthest station that heard one. */
data class AprsPast(val yes: Int, val all: Int, val call: String, val km: Double?, val last: Long)
/** One square of the map: [yes] of [all] checked positions were heard by some station. [calls] names those stations, the most frequent first. */
data class AprsArea(val south: Double, val west: Double, val north: Double, val east: Double, val yes: Int, val all: Int, val calls: List<String>, val far: String, val km: Double?, val last: Long) {
    enum class Level(val mark: String) { HEARD("✓"), SOMETIMES("~"), SILENT("✕"), FEW("?") }
    val level get() = if (yes * 2 >= all) Level.HEARD else if (yes > 0) Level.SOMETIMES else if (all >= AprsCover.TRIES) Level.SILENT else Level.FEW
    fun has(lat: Double, lon: Double) = lat >= south && lat < north && lon >= west && lon < east
}

/** From where the own packets were heard. Only places where something was sent appear: the rest of the map is untested, not uncovered. */
object AprsCover {
    /** Silent packets needed before a place is called silent: one or two are lost by chance or by collisions. */
    const val TRIES = 3
    /** Squares in which old positions are gathered; the shown sizes are never finer. */
    const val FINE = .5
    val sizes = listOf(.5, 1.0, 2.0, 5.0)
    private const val DEGREE = 111.195
    data class Cell(val row: Int, val col: Int)
    private fun wide(row: Int, size: Double): Double { val high = size / DEGREE; return high / cos(Math.toRadians((row + .5) * high)).coerceAtLeast(.02) }
    /** Rows of equal height; the columns of each row are made as wide as the row is high. */
    fun cell(lat: Double, lon: Double, size: Double): Cell { val row = floor(lat / (size / DEGREE)).toInt(); return Cell(row, floor(lon / wide(row, size)).toInt()) }
    private fun middle(c: Cell, size: Double) = (c.row + .5) * size / DEGREE to (c.col + .5) * wide(c.row, size)

    private class Sum { var yes = 0; var all = 0; val calls = HashMap<String, Int>(); var far = ""; var km: Double? = null; var last = 0L
        fun far(call: String, d: Double?) { if (d != null && d > (km ?: -1.0)) { km = d; far = call } } }
    /** [rig] null means every antenna. */
    fun areas(log: AprsReachLog, size: Double, rig: String? = null): List<AprsArea> {
        val sums = HashMap<Cell, Sum>()
        for ((k, p) in log.past) { if (rig != null && k.second != rig) continue; val (y, x) = middle(k.first, FINE); val s = sums.getOrPut(cell(y, x, size)) { Sum() }; s.yes += p.yes; s.all += p.all; s.far(p.call, p.km); s.last = maxOf(s.last, p.last); if (p.call.isNotEmpty()) s.calls.merge(p.call, 1, Int::plus) }
        for (o in log.shots) { if (!o.checked || rig != null && o.rig != rig) continue; val s = sums.getOrPut(cell(o.lat, o.lon, size)) { Sum() }; s.all++; s.last = maxOf(s.last, o.at); if (o.heard) s.yes++; val h = log.reach(o); if (h != null) { s.calls.merge(h.call, 1, Int::plus); s.far(h.call, h.km) } }
        val high = size / DEGREE
        return sums.map { (c, s) -> val w = wide(c.row, size); AprsArea(c.row * high, c.col * w, (c.row + 1) * high, (c.col + 1) * w, s.yes, s.all, s.calls.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }, s.far, s.km, s.last) }.sortedByDescending { it.last }
    }
}
