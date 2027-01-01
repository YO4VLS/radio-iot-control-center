package ro.radioiot.propagation.terrain

/** Display steps above the receiver threshold. Values are margins (dB), or levels (dBm) when no sensitivity was given. */
object CoverageLevels {
    val names = listOf("Excelent","Bun","Mediu","Slab")
    val steps = listOf(20.0,15.0,8.0,0.0)
    const val REFERENCE_DBM = -120.0
    /** The value at which coverage begins, in the unit of the results. */
    fun floor(unit: String) = when (unit) { "dB" -> 0.0; "dBm" -> REFERENCE_DBM; else -> throw IllegalArgumentException("UNIT") }
    /** 0 is the strongest; null is below the threshold. */
    fun of(value: Double, unit: String): Int? {
        require(value.isFinite())
        return steps.indexOfFirst { value-floor(unit) >= it }.takeIf { it>=0 }
    }
}
