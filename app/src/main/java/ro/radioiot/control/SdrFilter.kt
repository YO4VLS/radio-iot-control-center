package ro.radioiot.control

import kotlin.math.*

/** Channel filter chosen by the user, as edges in Hz relative to the tuned frequency. Without a choice the usual one of the mode is used. */
object SdrFilter {
    /** Smallest and largest distance of an edge from the carrier; null when the width is fixed. */
    fun limits(mode: RxMode): IntRange? = when (mode) {
        RxMode.NFM -> 3_000..15_000; RxMode.WFM -> 40_000..120_000; RxMode.AM -> 1_500..10_000
        RxMode.USB, RxMode.LSB -> 0..6_000; else -> null
    }
    private fun raster(mode: RxMode) = when (mode) { RxMode.WFM -> 5_000; RxMode.USB, RxMode.LSB -> 50; else -> 100 }
    /** The narrowest single sideband filter, enough for one telegraphy signal. */
    const val NARROW = 200
    /** Ready-made widths; the first one is the usual filter. */
    fun presets(mode: RxMode): List<Pair<String, IntRange>> = when (mode) {
        RxMode.NFM -> listOf("Obișnuit" to 8_000, "12,5 kHz" to 5_500, "Foarte îngust" to 4_000, "Larg" to 12_500).map { it.first to -it.second..it.second }
        RxMode.WFM -> listOf("Obișnuit" to 100_000, "Post slab" to 65_000, "Vecin puternic" to 50_000).map { it.first to -it.second..it.second }
        RxMode.AM -> listOf("Obișnuit" to 5_000, "Muzică" to 9_000, "Voce" to 3_500, "Vecin puternic" to 2_500).map { it.first to -it.second..it.second }
        RxMode.USB -> listOf("Obișnuit" to 250..3_050, "Voce îngustă" to 300..2_400, "Larg" to 100..4_000, "Telegrafie" to 550..850)
        RxMode.LSB -> presets(RxMode.USB).map { it.first to -it.second.last..-it.second.first }
        else -> emptyList()
    }
    /** Correct edges for any request: symmetric for FM and AM, on one side of the carrier for single sideband. */
    fun fit(mode: RxMode, low: Int, high: Int): IntRange? {
        val l = limits(mode) ?: return null; val r = raster(mode); fun step(v: Int) = (v / r.toDouble()).roundToInt() * r
        return when (mode) {
            RxMode.USB -> { val a = step(low).coerceIn(l.first, l.last - NARROW); a..step(high).coerceIn(a + NARROW, l.last) }
            RxMode.LSB -> fit(RxMode.USB, -high, -low)?.let { -it.last..-it.first }
            else -> step(max(abs(low), abs(high))).coerceIn(l.first, l.last).let { -it..it }
        }
    }
    /** One edge was moved to [to]; the other one stays, or follows on the other side for FM and AM. */
    fun drag(mode: RxMode, now: IntRange, upper: Boolean, to: Int): IntRange? = when {
        limits(mode) == null -> null
        mode == RxMode.USB || mode == RxMode.LSB -> if (upper) fit(mode, now.first, max(to, now.first + NARROW)) else fit(mode, min(to, now.last - NARROW), now.last)
        else -> abs(to).let { v -> fit(mode, -v, v) }
    }
    /** What is used now: the choice, or the usual filter. */
    fun of(mode: RxMode, chosen: Map<RxMode, IntRange>) = chosen[mode] ?: SdrBands.channel(mode)
    fun label(mode: RxMode, r: IntRange): String { val w = r.last - r.first
        val s = if (w < 1000) "$w Hz" else String.format(java.util.Locale.ROOT, "%.1f", w / 1000.0).removeSuffix(".0").replace('.', ',') + " kHz"
        return if (mode == RxMode.USB || mode == RxMode.LSB) "$s (${min(abs(r.first), abs(r.last))}–${max(abs(r.first), abs(r.last))} Hz)" else s }
    fun format(m: Map<RxMode, IntRange>) = m.entries.joinToString(";") { "${it.key.name}:${it.value.first}:${it.value.last}" }
    fun parse(s: String): Map<RxMode, IntRange> = s.split(';').mapNotNull { e ->
        val p = e.split(':'); val mode = RxMode.values().firstOrNull { it.name == p[0] }; val a = p.getOrNull(1)?.toIntOrNull(); val b = p.getOrNull(2)?.toIntOrNull()
        if (mode == null || a == null || b == null || abs(a) > 1_000_000 || abs(b) > 1_000_000) null else fit(mode, a, b)?.let { mode to it }
    }.filter { it.second != SdrBands.channel(it.first) }.toMap()
}
