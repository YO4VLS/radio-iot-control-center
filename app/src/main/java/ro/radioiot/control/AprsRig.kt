package ro.radioiot.control

import org.json.JSONArray
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.sqrt

/** Antenna and power written by the owner. The application cannot measure or change either of them. */
data class AprsRig(val antenna: String, val watts: Double) {
    val label get() = "$antenna · ${AprsFacts.number(watts, 2)} W"
    /** Neighbouring packets of two setups: how often only one of them arrived. [winner] is null while chance explains the difference. */
    data class Duel(val a: String, val b: String, val pairs: Int, val onlyA: Int, val onlyB: Int) { val p get() = chance(onlyA, onlyB); val winner get() = if (p >= SURE) null else if (onlyA > onlyB) a else b }
    companion object {
        /** Packets farther apart than this, in minutes or kilometres, met different conditions. */
        const val MINUTES = 20; const val KM = .2
        /** Strict, because the result is looked at after every packet. */
        const val SURE = .01
        fun of(antenna: String, watts: String): AprsRig? { val n = antenna.replace(Regex("[\\s·•]+"), " ").trim().take(30); val w = watts.trim().replace(',', '.').toDoubleOrNull() ?: return null; return if (n.isEmpty() || !w.isFinite() || w < .01 || w > 1500) null else AprsRig(n, w) }
        fun parse(s: String): List<AprsRig> = runCatching { val a = JSONArray(s); (0 until a.length()).mapNotNull { i -> a.getJSONArray(i).let { of(it.getString(0), it.getDouble(1).toString()) } } }.getOrDefault(emptyList())
        fun format(l: List<AprsRig>) = JSONArray().also { a -> l.forEach { a.put(JSONArray().put(it.antenna).put(it.watts)) } }.toString()
        /** Each packet enters one pair at most, with the next one of the other setup, sent soon after and from the same place. */
        fun compare(shots: List<AprsShot>, a: String, b: String): Duel {
            val l = shots.filter { it.watched && (it.rig == a || it.rig == b) }.sortedBy { it.at }; var i = 0; var n = 0; var x = 0; var y = 0
            while (i + 1 < l.size) { val p = l[i]; val q = l[i + 1]
                if (p.rig == q.rig || q.at - p.at > MINUTES * 60_000L || AprsProtocol.distance(p.lat, p.lon, q.lat, q.lon) > KM) { i++; continue }
                val first = if (p.rig == a) p else q; val second = if (p.rig == a) q else p; n++; if (first.confirmed && !second.confirmed) x++; if (!first.confirmed && second.confirmed) y++; i += 2 }
            return Duel(a, b, n, x, y)
        }
        /** Exact McNemar test: chance of a split at least this uneven when both setups are equally good. */
        fun chance(x: Int, y: Int): Double { val n = x + y; if (n == 0) return 1.0; var term = Math.pow(.5, n.toDouble()); var sum = 0.0; for (k in 0..minOf(x, y)) { sum += term; term = term * (n - k) / (k + 1) }; return minOf(1.0, 2 * sum) }
        /** Wilson interval at 95%, in whole percent. */
        fun range(yes: Int, all: Int): Pair<Int, Int> { if (all == 0) return 0 to 100; val z = 1.96; val p = yes.toDouble() / all; val d = 1 + z * z / all; val c = p + z * z / (2 * all); val h = z * sqrt(p * (1 - p) / all + z * z / (4.0 * all * all))
            return floor(100 * (c - h) / d + 1e-9).toInt().coerceIn(0, 100) to ceil(100 * (c + h) / d - 1e-9).toInt().coerceIn(0, 100) }
    }
}
