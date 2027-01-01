package ro.radioiot.propagation.terrain

/**
 * Display steps above the receiver threshold. Values are margins (dB), or levels (dBm) when no sensitivity was given.
 * At the reference of -120 dBm they fall on -73 (S9+20), -93 (S9), -105 (S7), -113 and -120 dBm, by the S meter of
 * IARU Region 1 Recommendation R.1 above 30 MHz: S9 is -93 dBm, one S unit is 6 dB.
 */
object CoverageLevels {
    val names = listOf("Foarte puternic","Puternic","Mediu","Slab","La limită")
    val steps = listOf(47.0,27.0,15.0,7.0,0.0)
    const val REFERENCE_DBM = -120.0
    /** The value at which coverage begins, in the unit of the results. */
    fun floor(unit: String) = when (unit) { "dB" -> 0.0; "dBm" -> REFERENCE_DBM; else -> throw IllegalArgumentException("UNIT") }
    /** 0 is the strongest; null is below the threshold. */
    fun of(value: Double, unit: String): Int? {
        require(value.isFinite())
        return steps.indexOfFirst { value-floor(unit) >= it }.takeIf { it>=0 }
    }
    fun sMeter(dbm: Double, hz: Long): String {
        val over = dbm-if (hz<30_000_000) -73 else -93
        return if (over>=10) "S9+${(over/10).toInt()*10}" else "S"+(9+Math.floor(over/6).toInt()).coerceIn(0,9)
    }
}
