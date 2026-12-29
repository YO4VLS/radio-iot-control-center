package ro.radioiot.control

/**
 * How the tracker looks for a station that went away. A direct attempt is quick but short; between the attempts Android itself
 * waits for the station (autoConnect) and connects when it hears it. Direct attempts go on, because some phones and stations
 * with a changing address never answer to the waiting alone.
 */
internal class BleReturn {
    data class Step(val waiting: Boolean, val limitMs: Long, val pauseMs: Long)
    private var steps = 0
    private var wait = 60_000L

    /** [spentMs] = how long the previous step lasted; one that ends at once is followed by a longer pause. */
    fun next(spentMs: Long): Step {
        val waiting = steps++ % 2 == 1
        val pause = when { steps == 1 -> 0L; spentMs >= 5_000L -> 1_000L; else -> 15_000L }
        if (!waiting) return Step(false, DIRECT_MS, pause)
        return Step(true, wait, pause).also { wait = (wait * 2).coerceAtMost(300_000L) }
    }
    fun reset() { steps = 0; wait = 60_000L }
    companion object { const val DIRECT_MS = 15_000L }
}

/** Strength of the Bluetooth signal of one connection, as the phone reports it. */
internal class BleSignal {
    var last: Int? = null
        private set
    var weakest: Int? = null
        private set
    /** Values outside the range of the Bluetooth standard (127 = unknown) are not measurements. */
    fun add(dbm: Int): Boolean {
        if (dbm !in -127..20) return false
        last = dbm; weakest = minOf(weakest ?: dbm, dbm); return true
    }
    fun text(): String? = last?.let { "$it dBm, ${word(it)}" }
    companion object {
        /** Rough guide only: phones differ by several dB. */
        fun word(dbm: Int) = when { dbm >= -65 -> "puternic"; dbm >= -80 -> "bun"; dbm >= -90 -> "slab"; else -> "foarte slab" }
        /** What the signal says about a lost link, when it says something. */
        fun hint(code: Int, last: Int?): String? = when {
            last == null || code != 8 -> null
            last < -80 -> "Ultimul semnal: $last dBm, slab. Apropie telefonul de stație."
            else -> "Ultimul semnal: $last dBm, suficient. Verifică dacă stația s-a oprit sau dacă bateria ei este descărcată."
        }
    }
}
