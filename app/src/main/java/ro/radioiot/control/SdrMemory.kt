package ro.radioiot.control

/** Named receiver frequency. Stored one per line: hz|mode|name. */
data class SdrMemory(val name: String, val hz: Long, val mode: RxMode) {
    companion object {
        const val LIMIT = 200
        fun parse(text: String): List<SdrMemory> = text.lines().mapNotNull { line ->
            val p = line.split('|', limit = 3); if (p.size != 3) return@mapNotNull null
            val hz = p[0].toLongOrNull()?.takeIf { it in SdrTuning.MIN_HZ..SdrTuning.MAX_HZ } ?: return@mapNotNull null
            val mode = RxMode.values().firstOrNull { it.name == p[1] } ?: return@mapNotNull null
            SdrMemory(p[2].ifBlank { SdrTuning.display(hz) }, hz, mode)
        }.take(LIMIT)
        fun format(items: List<SdrMemory>) = items.joinToString("\n") { "${it.hz}|${it.mode.name}|${it.name.replace(Regex("[\r\n]+"), " ").trim()}" }
        /** A name for a frequency saved with one tap. */
        fun quickName(hz: Long) = listOfNotNull(SdrBands.at(hz)?.name, String.format(java.util.Locale.ROOT, "%.4f", hz / 1e6).trimEnd('0').trimEnd('.').replace('.', ',')).joinToString(" ")
        /** Same frequency and mode replaces the older entry. */
        fun add(items: List<SdrMemory>, item: SdrMemory) = (items.filterNot { it.hz == item.hz && it.mode == item.mode } + item).sortedBy { it.hz }.takeLast(LIMIT)
    }
}
