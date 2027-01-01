package ro.radioiot.propagation.core

enum class HfOrder { REL, SNR }

data class HfComparison(val bandIndex: Int, val mhz: Double, val hour: HfHour)

// Ties stay visible. Secondary order uses frequency, never a hidden model score.
fun HfReport.compareAt(utc: Int, order: HfOrder): List<HfComparison> {
    require(utc in 1..24)
    val rows = bands.mapIndexed { i, band ->
        val hour = band.hours[utc-1]
        require(hour.utc==utc)
        HfComparison(i,band.mhz,hour)
    }
    val byValue = when (order) {
        HfOrder.REL -> compareByDescending<HfComparison> { it.hour.reliability }
        HfOrder.SNR -> compareByDescending<HfComparison> { it.hour.snr }
    }
    return rows.sortedWith(byValue.thenBy { it.mhz })
}
