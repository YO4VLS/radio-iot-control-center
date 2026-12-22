package ro.radioiot.control

import java.util.Locale

/** Amateur allocations used as a transmit guard and as a frequency guide.
 * Edges follow the IARU Region 1 / Romanian allocations. The ANCOM table could not be read while this was written,
 * so power limits and secondary-status rules are deliberately not stated: the operator checks the authorisation.
 */
data class HamBand(val name: String, val low: Long, val high: Long, val hf: Boolean = false) {
    fun range() = "%s–%s MHz".format(HamBands.mhz(low), HamBands.mhz(high))
}
object HamBands {
    fun mhz(hz: Long): String = String.format(Locale.US, "%.6f", hz / 1e6).trimEnd('0').trimEnd('.')
    val all = listOf(
        HamBand("160 m", 1_810_000, 2_000_000, true), HamBand("80 m", 3_500_000, 3_800_000, true), HamBand("60 m", 5_351_500, 5_366_500, true),
        HamBand("40 m", 7_000_000, 7_200_000, true), HamBand("30 m", 10_100_000, 10_150_000, true), HamBand("20 m", 14_000_000, 14_350_000, true),
        HamBand("17 m", 18_068_000, 18_168_000, true), HamBand("15 m", 21_000_000, 21_450_000, true), HamBand("12 m", 24_890_000, 24_990_000, true),
        HamBand("10 m", 28_000_000, 29_700_000, true), HamBand("6 m", 50_000_000, 52_000_000), HamBand("2 m", 144_000_000, 146_000_000),
        HamBand("70 cm", 430_000_000, 440_000_000), HamBand("23 cm", 1_240_000_000, 1_300_000_000), HamBand("13 cm", 2_300_000_000, 2_450_000_000),
        HamBand("6 cm", 5_650_000_000, 5_850_000_000)
    )
    /** Narrow slots that must never be covered by a transmission: IBP beacons and the QO-100 beacons (uplink side). */
    private val reserved = listOf(14_100_000L, 18_110_000L, 21_150_000L, 24_930_000L, 28_200_000L).map { it - 500..it + 500 to "balizele internaționale IBP" } +
        listOf(2_399_990_000L..2_400_005_000L, 2_400_245_000L..2_400_255_000L, 2_400_495_000L..2_400_505_000L).map { it to "balizele QO-100" }

    fun of(hz: Long) = all.firstOrNull { hz in it.low..it.high }
    /** Null when the whole occupied range is inside one amateur band and clear of beacons, otherwise the reason. */
    fun refusal(low: Long, high: Long): String? {
        val band = of(low)
        if (low > high || band == null || high > band.high) return "Semnalul (${mhz(low)}–${mhz(high)} MHz) iese din benzile de radioamatori."
        return reserved.firstOrNull { (r, _) -> low <= r.last && high >= r.first }?.let { "Frecvența este rezervată: ${it.second}." }
    }

    data class Spot(val name: String, val hz: Long, val rx: RxMode, val tx: TxKind?)
    /** Community and IARU centre-of-activity frequencies (dial frequency for USB modes). */
    val spots: List<Spot> = buildList {
        listOf(1840000, 3573000, 5357000, 7074000, 10136000, 14074000, 18100000, 21074000, 24915000, 28074000, 50313000, 144174000).forEach { add(Spot("FT8", it.toLong(), RxMode.USB, TxKind.FT8)) }
        listOf(3575000, 7047500, 10140000, 14080000, 18104000, 21140000, 24919000, 28180000, 50318000).forEach { add(Spot("FT4", it.toLong(), RxMode.USB, TxKind.FT4)) }
        listOf(1836600, 3568600, 7038600, 10138700, 14095600, 18104600, 21094600, 24924600, 28124600, 50293000, 144489000).forEach { add(Spot("WSPR", it.toLong(), RxMode.USB, TxKind.WSPR)) }
        listOf(3730000 to RxMode.LSB, 7165000 to RxMode.LSB, 14230000 to RxMode.USB, 21340000 to RxMode.USB, 28680000 to RxMode.USB).forEach { (f, m) -> add(Spot("SSTV", f.toLong(), m, TxKind.SSTV)) }
        listOf(3760000 to RxMode.LSB, 7110000 to RxMode.LSB, 14300000 to RxMode.USB, 18160000 to RxMode.USB, 21360000 to RxMode.USB).forEach { (f, m) -> add(Spot("Centru de urgență IARU", f.toLong(), m, TxKind.VOICE)) }
        add(Spot("APRS Europa", 144_800_000, RxMode.NFM, TxKind.APRS)); add(Spot("APRS satelit / ISS", 145_825_000, RxMode.NFM, TxKind.APRS))
        add(Spot("ISS voce / SSTV (recepție)", 145_800_000, RxMode.NFM, null))
        add(Spot("Apel FM 2 m", 145_500_000, RxMode.NFM, TxKind.VOICE)); add(Spot("Apel FM 70 cm", 433_500_000, RxMode.NFM, TxKind.VOICE))
        add(Spot("Apel SSB 2 m", 144_300_000, RxMode.USB, TxKind.VOICE)); add(Spot("Apel SSB 70 cm", 432_200_000, RxMode.USB, TxKind.VOICE))
    }.sortedBy { it.hz }
}
