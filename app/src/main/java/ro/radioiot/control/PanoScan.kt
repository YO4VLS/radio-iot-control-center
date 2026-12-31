package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** A digital channel with a known place: DAB block or television channel. */
data class WideChannel(val name: String, val center: Long, val width: Int, /** Distance from the centre to the free space between channels. */ val gap: IntRange)
/** [db] is the level above the free space beside the channel. */
data class WideFound(val channel: WideChannel, val db: Float)
data class WideSignal(val low: Long, val high: Long, val db: Float)

/** One wide picture put together from pictures received one after another; pure calculation. Levels are dBFS, not dBm. */
class PanoScan(val low: Long, val high: Long) {
    companion object {
        const val WIDEST = 300_000_000L; const val EDGE = .39
        /** Centres that cover the band using only the flat part of each picture. */
        fun plan(low: Long, high: Long, rate: Int): List<Long> { require(high > low && high - low <= WIDEST) { "Interval nepotrivit" }
            val n = ceil((high - low) / (rate * .7)).toInt().coerceAtLeast(1); return List(n) { low + (high - low) * (2L * it + 1) / (2L * n) } }
        /** Blocks 5A–13F of Band III (ETSI TS 101 756): 1.536 MHz wide. */
        val dab: List<WideChannel> = run { val khz = intArrayOf(174928, 176640, 178352, 180064, 181936, 183648, 185360, 187072, 188928, 190640, 192352, 194064, 195936, 197648, 199360, 201072, 202928, 204640, 206352, 208064, 209936, 211648, 213360, 215072, 216928, 218640, 220352, 222064, 223936, 225648, 227360, 229072, 230784, 232496, 234208, 235776, 237488, 239200)
            khz.mapIndexed { i, f -> WideChannel(if (i < 32) "${5 + i / 4}${'A' + i % 4}" else "13${'A' + (i - 32)}", f * 1000L, 1_536_000, 805_000..905_000) } }
        /** Television channels 21–48, 470–694 MHz, 8 MHz apart. */
        val tv = (21..48).map { WideChannel("$it", 474_000_000L + (it - 21) * 8_000_000L, 7_610_000, 3_920_000..4_060_000) }
        fun mhz(hz: Long, digits: Int = 3) = String.format(Locale.ROOT, "%.${digits}f", hz / 1e6).replace('.', ',')
    }
    val cell = if (high - low > 40_000_000) 10_000 else 4_000
    val size = ((high - low) / cell).toInt()
    private val mean = DoubleArray(size); private val peak = DoubleArray(size); private val held = DoubleArray(size); private val off = IntArray(size) { Int.MAX_VALUE }
    /** Parts not received at all. */
    var missed = 0
    /** A new pass: every part may be measured again; with [keep] weak signals are averaged over the passes. */
    fun pass(keep: Boolean) { off.fill(Int.MAX_VALUE); smooth = keep; missed = 0 }
    private var smooth = false

    /** [frames] are pictures of the same band; their powers are averaged. */
    fun add(frames: List<FloatArray>, center: Long, rate: Int) {
        val n = frames.firstOrNull()?.size ?: return; val used = frames.filter { it.size == n }; val p = DoubleArray(n)
        used.forEach { f -> for (i in p.indices) p[i] += 10.0.pow(f[i] / 10.0) / used.size }
        // The receiver leaves a line in the middle; it is replaced by what is beside it.
        val mid = n / 2; val near = min(p[mid - 6], p[mid + 6]); for (i in mid - 3..mid + 3) p[i] = min(p[i], near)
        val per = rate.toDouble() / n; val first = center - rate / 2.0
        val from = floor((center - rate * EDGE - low) / cell).toInt().coerceAtLeast(0); val to = ceil((center + rate * EDGE - low) / cell).toInt().coerceAtMost(size - 1)
        for (c in from..to) { val hz = low + (c + .5) * cell; val away = abs(hz - center); if (away > rate * EDGE || away >= off[c]) continue
            val a = ((hz - cell / 2.0 - first) / per).roundToInt().coerceIn(0, n - 1); val b = max(a, ceil((hz + cell / 2.0 - first) / per - 1).toInt().coerceIn(0, n - 1))
            var sum = 0.0; var top = 0.0; for (i in a..b) { sum += p[i]; top = max(top, p[i]) }; sum /= b - a + 1
            mean[c] = if (smooth && mean[c] > 0) .7 * mean[c] + .3 * sum else sum; peak[c] = top; held[c] = max(held[c], top); off[c] = away.toInt() }
    }
    /** [count] levels from low to high. Parts not measured yet take the lowest measured level. */
    fun frame(count: Int = 2048, hold: Boolean = false): FloatArray { val v = if (hold) held else peak
        val out = FloatArray(count) { i -> val a = (i.toLong() * size / count).toInt(); val b = max(a, ((i + 1L) * size / count).toInt() - 1); var m = 0.0; for (c in a..b.coerceAtMost(size - 1)) m = max(m, v[c]); if (m > 0) (10 * log10(m)).toFloat() else Float.NaN }
        val floor = out.filter { !it.isNaN() }.minOrNull() ?: -120f; for (i in out.indices) if (out[i].isNaN()) out[i] = floor; return out }
    fun level(hz: Long): Float? = peak.getOrNull(((hz - low) / cell).toInt())?.takeIf { it > 0 }?.let { (10 * log10(it)).toFloat() }
    private fun part(from: Long, to: Long): DoubleArray? { val a = ((from - low) / cell).toInt(); val b = ((to - low) / cell).toInt(); if (from < low || a < 0 || b >= size) return null
        return DoubleArray(b - a + 1) { mean[a + it] }.takeIf { l -> l.all { it > 0 } } }
    private fun db(x: Double) = 10 * log10(x)

    /** A channel is taken when it is flat, as wide as it should be, and lower on both sides. This is not decoding: the shape alone is recognised. */
    fun channels(list: List<WideChannel>): List<WideFound> = list.mapNotNull { ch ->
        val inside = part(ch.center - ch.width * 47L / 100, ch.center + ch.width * 47L / 100) ?: return@mapNotNull null
        val sides = listOfNotNull(part(ch.center - ch.gap.last, ch.center - ch.gap.first), part(ch.center + ch.gap.first, ch.center + ch.gap.last)).map { db(it.average()) }; if (sides.isEmpty()) return@mapNotNull null
        // Pieces of about 1/12 of the channel: the noise is smoothed, a narrow signal stays in one piece.
        val pieces = inside.toList().chunked(max(1, inside.size / 12)).filter { it.size > 1 || inside.size < 24 }.map { db(it.average()) }.sorted()
        val level = pieces[pieces.size / 2]; val low = sides.min()
        if (level - low < 4 || level - sides.max() < 1 || pieces.last() - pieces.first() > 14 || pieces.count { it > low + 2.5 } < pieces.size * .85) null else WideFound(ch, (level - low).toFloat())
    }
    /** Other emissions at least 300 kHz wide, above the noise of the whole picture. */
    fun wide(limit: Int = 12): List<WideSignal> { val step = 100_000 / cell; val l = (0 until size / step).map { i -> var s = 0.0; var k = 0; for (c in i * step until (i + 1) * step) if (mean[c] > 0) { s += mean[c]; k++ }; if (k == 0) -200.0 else db(s / k) }
        val known = l.filter { it > -199 }.sorted(); if (known.size < 10) return emptyList(); val floor = known[known.size / 5]; val out = ArrayList<WideSignal>(); var from = -1
        for (i in 0..l.size) { val on = i < l.size && l[i] > floor + 6; if (on && from < 0) from = i else if (!on && from >= 0) { if (i - from >= 3) out += WideSignal(low + from * 100_000L, low + i * 100_000L, ((from until i).map { l[it] }.sorted()[(i - from) / 2] - floor).toFloat()); from = -1 } }
        return out.sortedByDescending { it.db }.take(limit).sortedBy { it.low } }
}

/** What was received in each DAB block over time, and which one is new. */
class DabWatch(saved: String = "") {
    data class Entry(val name: String, val first: Long, val last: Long, val best: Float, val passes: Int)
    private val all = LinkedHashMap<String, Entry>(); private var before = emptySet<String>()
    init { saved.lines().forEach { l -> val p = l.split('|'); if (p.size == 5 && PanoScan.dab.any { it.name == p[0] }) runCatching { all[p[0]] = Entry(p[0], p[1].toLong(), p[2].toLong(), p[3].toFloat(), p[4].toInt()) } } }
    fun entries() = PanoScan.dab.mapNotNull { all[it.name] }
    fun format() = entries().joinToString("\n") { "${it.name}|${it.first}|${it.last}|${it.best}|${it.passes}" }
    /** Returns the blocks to announce: seen in two passes in a row and not in the last [QUIET]. */
    fun pass(found: List<WideFound>, now: Long): List<WideFound> { val names = found.map { it.channel.name }.toSet()
        val fresh = found.filter { it.channel.name in before && (all[it.channel.name]?.let { e -> now - e.last > QUIET } ?: true) }
        found.filter { it.channel.name in before }.forEach { f -> val e = all[f.channel.name]; all[f.channel.name] = if (e == null) Entry(f.channel.name, now, now, f.db, 1) else e.copy(last = now, best = max(e.best, f.db), passes = e.passes + 1) }
        before = names; return fresh }
    companion object { const val QUIET = 6 * 3_600_000L }
}
