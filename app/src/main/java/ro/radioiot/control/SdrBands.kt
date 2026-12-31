package ro.radioiot.control

import kotlin.math.*

/** A part of the spectrum with the mode and channel step normally used there (IARU Region 1, CEPT and broadcast use). */
data class SdrBand(val name: String, val low: Long, val high: Long, val mode: RxMode, val step: Int, val start: Long)

object SdrBands {
    private fun b(name: String, low: Double, high: Double, mode: RxMode, step: Int, start: Double) =
        SdrBand(name, Math.round(low * 1e6), Math.round(high * 1e6), mode, step, Math.round(start * 1e6))
    /** Ordered by frequency, without overlaps; the narrow entries describe the SSB parts of the VHF and UHF bands. */
    val all = listOf(
        b("Unde medii", .5265, 1.6065, RxMode.AM, 9_000, .855),
        b("160 m", 1.81, 2.0, RxMode.LSB, 100, 1.85),
        b("80 m", 3.5, 3.8, RxMode.LSB, 100, 3.7),
        b("60 m", 5.3515, 5.3665, RxMode.USB, 100, 5.354),
        b("Unde scurte 49 m", 5.9, 6.2, RxMode.AM, 5_000, 6.0),
        b("40 m", 7.0, 7.2, RxMode.LSB, 100, 7.1),
        b("Unde scurte 41 m", 7.2, 7.45, RxMode.AM, 5_000, 7.3),
        b("Unde scurte 31 m", 9.4, 9.9, RxMode.AM, 5_000, 9.6),
        b("30 m", 10.1, 10.15, RxMode.USB, 100, 10.12),
        b("Unde scurte 25 m", 11.6, 12.1, RxMode.AM, 5_000, 11.8),
        b("20 m", 14.0, 14.35, RxMode.USB, 100, 14.2),
        b("17 m", 18.068, 18.168, RxMode.USB, 100, 18.13),
        b("15 m", 21.0, 21.45, RxMode.USB, 100, 21.25),
        b("12 m", 24.89, 24.99, RxMode.USB, 100, 24.94),
        b("CB", 26.96, 27.41, RxMode.NFM, 5_000, 27.185),
        b("10 m", 28.0, 29.5, RxMode.USB, 100, 28.5),
        b("10 m FM", 29.5, 29.7, RxMode.NFM, 10_000, 29.6),
        b("6 m", 50.0, 50.4, RxMode.USB, 100, 50.15),
        b("6 m FM", 50.4, 52.0, RxMode.NFM, 10_000, 51.51),
        b("Radio FM", 87.5, 108.0, RxMode.WFM, 100_000, 100.0),
        b("Aviație", 108.0, 137.0, RxMode.AM, 5_000, 121.5),
        b("Sateliți 137 MHz", 137.0, 138.0, RxMode.NFM, 5_000, 137.1),
        b("2 m SSB", 144.0, 144.4, RxMode.USB, 100, 144.3),
        b("2 m", 144.4, 146.0, RxMode.NFM, 12_500, 145.5),
        b("Marină și servicii VHF", 156.0, 162.05, RxMode.NFM, 25_000, 156.8),
        b("Radiosonde", 400.0, 406.1, RxMode.NFM, 10_000, 402.7),
        b("70 cm", 430.0, 432.0, RxMode.NFM, 12_500, 431.0),
        b("70 cm SSB", 432.0, 432.4, RxMode.USB, 100, 432.2),
        b("70 cm FM", 432.4, 440.0, RxMode.NFM, 12_500, 433.5),
        b("PMR446", 446.0, 446.2, RxMode.NFM, 6_250, 446.00625),
        b("ADS-B", 1089.0, 1091.0, RxMode.SPECTRUM, 100_000, 1090.0),
        b("23 cm", 1240.0, 1300.0, RxMode.NFM, 25_000, 1297.5)
    )
    fun at(hz: Long) = all.firstOrNull { hz >= it.low && hz < it.high }
    /** Bands offered for a one-tap jump. */
    val quick = listOf("Radio FM", "Aviație", "2 m", "70 cm FM", "PMR446", "Marină și servicii VHF", "CB", "80 m", "40 m", "20 m", "10 m", "Unde medii", "Unde scurte 49 m", "Sateliți 137 MHz").map { n -> all.first { it.name == n } }
    /** Channel nearest to a touch; single sideband has no channels, so the touch is kept to 100 Hz. */
    fun snap(hz: Long, mode: RxMode): Long {
        val step = when (mode) {
            RxMode.SPECTRUM, RxMode.NFM_DATA -> return hz
            RxMode.USB, RxMode.LSB -> 100
            RxMode.WFM -> 100_000
            else -> at(hz)?.takeIf { it.mode == mode }?.step ?: SdrTuning.defaultStep(mode)
        }
        return Math.round(hz / step.toDouble()) * step
    }
    /** Edges of the part that is heard, relative to the tuned frequency; the same filters as [SdrDemodulator]. */
    fun channel(mode: RxMode): IntRange = when (mode) {
        RxMode.WFM -> -100_000..100_000; RxMode.NFM, RxMode.NFM_DATA -> -8_000..8_000; RxMode.AM -> -5_000..5_000
        RxMode.USB -> 250..3_050; RxMode.LSB -> -3_050..-250; RxMode.SPECTRUM -> 0..0
    }
    fun modeName(m: RxMode) = when (m) { RxMode.SPECTRUM -> "Spectru"; RxMode.NFM_DATA -> "NFM date"; else -> m.name }
    fun explain(m: RxMode) = when (m) {
        RxMode.SPECTRUM -> "Numai imaginea semnalelor, fără sunet"
        RxMode.NFM -> "FM îngust: stații portabile, repetoare, PMR, marină"
        RxMode.WFM -> "FM larg: posturile de radio de la 87,5 la 108 MHz"
        RxMode.AM -> "Avioane, unde medii și unde scurte"
        RxMode.USB -> "SSB, banda de sus: radioamatori peste 10 MHz, FT8"
        RxMode.LSB -> "SSB, banda de jos: radioamatori sub 10 MHz"
        RxMode.NFM_DATA -> "FM nefiltrat, pentru decodoare: DMR, C4FM, P25, radiosonde"
    }
    /** Distance between the marks of a frequency scale, from the series 1, 2, 5, so that about [marks] fit in [span]. */
    fun tick(span: Double, marks: Int): Double {
        val raw = span / marks.coerceAtLeast(1); val p = 10.0.pow(floor(log10(raw)))
        return listOf(1.0, 2.0, 5.0, 10.0).first { it * p >= raw * .999 } * p
    }
}

/** Vertical range of the graph that follows the noise and the strongest signal, slowly enough not to flicker. */
class SdrScale {
    var low = -85f; private set
    var high = -20f; private set
    private var fresh = true
    fun restart() { fresh = true }
    fun set(a: Float, b: Float) { low = a; high = maxOf(b, a + 10); fresh = true }
    fun feed(v: FloatArray) {
        val s = v.copyOf().also { it.sort() }; val floor = s[s.size / 4]; val peak = s[s.size - 1 - s.size / 500]
        if (!floor.isFinite() || !peak.isFinite()) return
        val a = floor - 6; val b = maxOf(floor + 30, peak + 6); val k = if (fresh) 1f else .08f
        low += (a - low) * k; high += (b - high) * (if (b > high) maxOf(k, .4f) else k); fresh = false
    }
}
