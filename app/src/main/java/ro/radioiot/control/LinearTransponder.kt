package ro.radioiot.control

import java.util.Locale

/**
 * Linear (SSB/CW) transponder. One tuning value, the downlink as sent by the satellite, gives the uplink.
 * On an inverting transponder the uplink moves the other way and the sideband is reversed.
 * [trim] corrects the oscillator of the satellite, in Hz, after hearing one's own signal.
 */
data class LinearBand(val downLow: Long, val downHigh: Long, val upLow: Long, val upHigh: Long, val inverting: Boolean, val trim: Int = 0) {
    fun refusal(): String? = when {
        listOf(downLow, downHigh, upLow, upHigh).any { it !in 1_000_000L..11_000_000_000L } -> "Frecvență în afara limitelor"
        downHigh - downLow !in 5_000L..2_000_000L || upHigh - upLow !in 5_000L..2_000_000L -> "Limita de sus trebuie să fie peste cea de jos, cu 5 kHz până la 2 MHz"
        kotlin.math.abs((downHigh - downLow) - (upHigh - upLow)) > 5_000 -> "Banda de urcare și cea de coborâre trebuie să aibă aceeași lățime"
        kotlin.math.abs(trim) > MAX_TRIM -> "Corecția uplink este de cel mult ±$MAX_TRIM Hz"
        else -> null
    }
    /** Dial range that keeps a whole voice channel inside the downlink. */
    val dial: LongRange get() = downLow..downHigh - VOICE
    fun contains(tuned: Long) = tuned in downLow - 5_000..downHigh + 5_000
    /** Uplink as heard by the satellite for a downlink dial frequency. */
    fun up(down: Long): Long = (if (inverting) upHigh - (down - downLow) else upLow + (down - downLow)) + trim
    /** Uplink sideband that comes down as USB. */
    val uplink: TxModulation get() = if (inverting) TxModulation.LSB else TxModulation.USB
    fun holds(hz: Long, occupied: LongRange) = hz - trim + occupied.first >= upLow && hz - trim + occupied.last <= upHigh
    fun store() = "$downLow,$downHigh,$upLow,$upHigh,${if (inverting) 1 else 0},$trim"
    fun describe(): String { fun m(a: Long, b: Long) = String.format(Locale.US, "%.3f–%.3f", a / 1e6, b / 1e6)
        return "↓ ${m(downLow, downHigh)} MHz USB\n↑ ${m(upLow, upHigh)} MHz ${uplink.label}\n" + if (inverting) "Transponder inversor" else "Transponder neinversor" }

    companion object {
        const val VOICE = 3_200L; const val CW_PITCH = 700L; const val MAX_TRIM = 20_000
        fun parse(s: String?): LinearBand? { val f = s?.split(',')?.map { it.toLongOrNull() ?: return null } ?: return null
            return if (f.size != 6) null else LinearBand(f[0], f[1], f[2], f[3], f[4] == 1L, f[5].coerceIn(-MAX_TRIM.toLong(), MAX_TRIM.toLong()).toInt()).takeIf { it.refusal() == null } }
        /** Passbands published by AMSAT and ARRL, checked 22 December 2026. AO-7 is listed in mode B. */
        private val known = mapOf(
            44909 to LinearBand(435_610_000, 435_670_000, 145_935_000, 145_995_000, true),
            39444 to LinearBand(145_950_000, 145_970_000, 435_130_000, 435_150_000, true),
            7530 to LinearBand(145_925_000, 145_975_000, 432_125_000, 432_175_000, true),
            24278 to LinearBand(435_800_000, 435_900_000, 145_900_000, 146_000_000, true),
            43803 to LinearBand(145_855_000, 145_875_000, 435_100_000, 435_120_000, true))
        fun known(norad: Int): LinearBand? = known[norad]
        /** Passband from the SatNOGS list, or null. Its CW entry for JO-97 lacks the inversion that the SSB entry of the same transponder has. */
        fun listed(norad: Int, downLow: Long, downHigh: Long, upLow: Long, upHigh: Long, inverting: Boolean): LinearBand? {
            val k = known[norad]; val same = k != null && k.downLow == downLow && k.downHigh == downHigh && k.upLow == upLow && k.upHigh == upHigh
            return LinearBand(downLow, downHigh, upLow, upHigh, if (same) k!!.inverting else inverting).takeIf { it.refusal() == null }
        }
    }
}

/** When the orbital list is fetched without being asked. CelesTrak refreshes every two hours and refuses repeated requests. */
object OrbitRefresh {
    private const val H = 3_600_000L
    const val KEEP_DAYS = 60
    fun due(now: Long, empty: Boolean, fetched: Long, tried: Long): Boolean {
        fun older(at: Long, h: Int) = at <= 0 || at > now || now - at >= h * H
        return older(tried, 2) && (empty || older(fetched, 24))
    }
    /** New elements win unless the stored ones are more recent; imported satellites missing from the download stay for [KEEP_DAYS]. */
    fun merge(old: List<Orbit>, fresh: List<Orbit>, now: Long): List<Orbit> =
        (old.filter { now - it.epochMs < KEEP_DAYS * 24 * H } + fresh).groupBy { it.id }.map { (_, l) -> l.reduce { a, b -> if (b.epochMs >= a.epochMs) b else a } }.sortedBy { it.name }
}
