package ro.radioiot.control

import java.util.Locale

/** Frequency display, entry and channel steps for the receiver screen. */
object SdrTuning {
    const val MIN_HZ = 1_000L
    const val MAX_HZ = 6_000_000_000L
    val steps = listOf(10, 100, 500, 1_000, 5_000, 6_250, 9_000, 10_000, 12_500, 25_000, 50_000, 100_000, 1_000_000)

    /** 439075000 -> "439.075 000": MHz, kHz and Hz groups. */
    fun display(hz: Long) = String.format(Locale.ROOT, "%d.%03d %03d", hz / 1_000_000, hz / 1000 % 1000, hz % 1000)
    fun mhz(hz: Long): String = String.format(Locale.US, "%.6f", hz / 1e6)
    fun parse(mhz: String): Long? = mhz.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
        ?.let { Math.round(it * 1e6) }?.takeIf { it in MIN_HZ..MAX_HZ }
    /** Part of the captured band, on each side of the centre, that is received without distortion. */
    fun inBand(hz: Long, center: Long, rate: Int) = Math.abs(hz - center) <= (rate * .36).toLong()
    /** Receiver centre for a wanted frequency; the offset keeps the signal away from the spike in the middle. */
    fun center(hz: Long, rate: Int, offset: Boolean) = if (offset) (hz - rate / 8L).coerceAtLeast(MIN_HZ) else hz
    /** From the spectrum to sound the receiver moves only when the signal would sit on the spike in the middle; the external driver cannot move. */
    fun recentres(source: String, hz: Long, center: Long, from: RxMode, to: RxMode) =
        from == RxMode.SPECTRUM && to != RxMode.SPECTRUM && source != "rtl" && Math.abs(hz - center) < (if (to == RxMode.WFM) 110_000 else 20_000)
    /** Frequency to hear after the band moves: the same one while it is still inside, otherwise the same place in the new band. */
    fun follow(tuned: Long, from: Long, to: Long, rate: Int, step: Long): Long =
        if (inBand(tuned, to, rate)) tuned else (tuned + to - from).let { x -> if ((to - from) % step == 0L) x else Math.round(x / step.toDouble()) * step }
    /** Frequencies of a source. HackRF starts at 1 MHz; RTL-SDR on short waves is specified from 500 kHz, and the local NAVTEX channel is just below. */
    fun limits(source: String): LongRange = when (source) { "hack" -> 1_000_000L..MAX_HZ; "rtl-native" -> 400_000L..1_766_000_000L; else -> MIN_HZ..4_294_967_000L }
    /** Moves to the next multiple of the step, so that an off-channel frequency lands on the raster first. */
    fun move(hz: Long, step: Int, up: Boolean): Long {
        val next = if (up) Math.floorDiv(hz, step.toLong()) * step + step else -Math.floorDiv(-hz, step.toLong()) * step - step
        return next.coerceIn(MIN_HZ, MAX_HZ)
    }
    /** Value in hertz of the digit at [index] in a text made by [display]; null on a separator. */
    fun place(text: String, index: Int): Long? { if (index !in text.indices || !text[index].isDigit()) return null
        return (1..text.drop(index + 1).count { it.isDigit() }).fold(1L) { v, _ -> v * 10 } }
    /** Turns one digit up or down, with the carry of a mechanical counter. */
    fun turn(hz: Long, place: Long, up: Boolean) = (hz + if (up) place else -place).let { if (it in MIN_HZ..MAX_HZ) it else hz }
    fun stepLabel(step: Int) = when {
        step >= 1_000_000 -> "${step / 1_000_000} MHz"
        step % 1000 == 0 -> "${step / 1000} kHz"
        step < 1000 -> "$step Hz"
        else -> (step / 1000.0).toString().replace('.', ',') + " kHz"
    }
    /** A step chosen by hand is kept for one band, or for one mode outside the known bands and in a mode that the band does not use. */
    fun stepKey(hz: Long, mode: RxMode) = SdrBands.at(hz)?.takeIf { it.mode == mode }?.name ?: "mod ${mode.name}"
    fun autoStep(hz: Long, mode: RxMode) = SdrBands.at(hz)?.takeIf { it.mode == mode }?.step ?: defaultStep(mode)
    /** [saved] answers with the step chosen for a key, or 0. */
    fun step(hz: Long, mode: RxMode, saved: (String) -> Int) = saved(stepKey(hz, mode)).takeIf { it in steps } ?: autoStep(hz, mode)
    /** Channel step normally used with a mode. */
    fun defaultStep(mode: RxMode) = when (mode) { RxMode.WFM -> 100_000; RxMode.USB, RxMode.LSB -> 100; RxMode.AM -> 5_000; RxMode.SPECTRUM -> 100_000; else -> 12_500 }
}
