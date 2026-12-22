package ro.radioiot.control

import java.util.Locale

/** Frequency display, entry and channel steps for the receiver screen. */
object SdrTuning {
    const val MIN_HZ = 1_000L
    const val MAX_HZ = 6_000_000_000L
    val steps = listOf(100, 1_000, 5_000, 6_250, 10_000, 12_500, 25_000, 100_000, 1_000_000)

    /** 439075000 -> "439.075 000": MHz, kHz and Hz groups. */
    fun display(hz: Long) = String.format(Locale.ROOT, "%d.%03d %03d", hz / 1_000_000, hz / 1000 % 1000, hz % 1000)
    fun mhz(hz: Long): String = String.format(Locale.US, "%.6f", hz / 1e6)
    fun parse(mhz: String): Long? = mhz.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
        ?.let { Math.round(it * 1e6) }?.takeIf { it in MIN_HZ..MAX_HZ }
    /** Moves to the next multiple of the step, so that an off-channel frequency lands on the raster first. */
    fun move(hz: Long, step: Int, up: Boolean): Long {
        val next = if (up) Math.floorDiv(hz, step.toLong()) * step + step else -Math.floorDiv(-hz, step.toLong()) * step - step
        return next.coerceIn(MIN_HZ, MAX_HZ)
    }
    fun stepLabel(step: Int) = when {
        step >= 1_000_000 -> "${step / 1_000_000} MHz"
        step % 1000 == 0 -> "${step / 1000} kHz"
        step < 1000 -> "$step Hz"
        else -> (step / 1000.0).toString().replace('.', ',') + " kHz"
    }
    /** Channel step normally used with a mode. */
    fun defaultStep(mode: RxMode) = when (mode) { RxMode.WFM -> 100_000; RxMode.USB, RxMode.LSB -> 100; RxMode.AM -> 5_000; RxMode.SPECTRUM -> 100_000; else -> 12_500 }
}
