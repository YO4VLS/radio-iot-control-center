package ro.radioiot.control

import java.util.Locale

/** A short USB throughput sample. A missing continuity counter is never treated as zero. */
data class SdrRateProbe(
    val wanted: Int, val bytes: Long, val ms: Long, val gaps: Long?,
    val fault: String = ""
) {
    val rate get() = if (ms > 0) bytes * 500.0 / ms else 0.0
    val canAdvance get() = fault.isEmpty() && ms >= 4000 &&
        rate in wanted * .97..wanted * 1.03 && (gaps == null || gaps == 0L)
    val stable get() = canAdvance && gaps == 0L

    fun detail(): String {
        if (fault.isNotEmpty() && ms <= 0) return fault
        return "Debit măsurat ${format(rate)} MS/s în $ms ms • întreruperi: ${gaps?.toString() ?: "contor indisponibil"}" +
            when {
                fault.isNotEmpty() -> " • $fault"
                ms < 4000 -> " • durată insuficientă"
                !canAdvance -> " • limită de transfer observată, repetă la o rată mai mică"
                gaps == null -> " • continuitate neverificată"
                else -> " • stabil în această probă"
            }
    }

    companion object {
        fun format(rate: Number) = "%.3f".format(Locale.US, rate.toDouble() / 1e6).replace('.', ',')
        fun rates(hack: Boolean) = if (hack) listOf(8_000_000, 10_000_000, 12_500_000, 16_000_000, 20_000_000)
            else listOf(1_024_000, 2_048_000, 2_400_000, 2_560_000, 2_880_000, 3_200_000)

        fun summary(rows: List<SdrRateProbe>): String {
            val best = rows.filter { it.stable }.maxOfOrNull { it.wanted }
            return if (best == null) "Nicio rată confirmată în proba scurtă"
                else "Cea mai mare rată stabilă testată: ${format(best)} MS/s"
        }

        fun run(hack: Boolean, measure: (Int, Int) -> SdrRateProbe, save: (List<SdrRateProbe>) -> Unit) {
            val rows = mutableListOf<SdrRateProbe>()
            val steps = rates(hack)
            for ((i, rate) in steps.withIndex()) {
                val row = measure(rate, i * 1000 / steps.size)
                rows += row
                save(rows.toList())
                if (!row.canAdvance) break
            }
        }
    }
}
