package ro.radioiot.control

/** Notices a sudden loss of satellite signal. It is a hint: a roof, a tunnel or a hand over the antenna look similar. */
class GnssGuard {
    enum class State { LEARNING, NORMAL, DROP, SUSPECT }
    private data class Sample(val at: Long, val level: Double, val satellites: Int, val agc: Double?)
    private val history = ArrayDeque<Sample>(); private var lowSince = 0L
    var state = State.LEARNING; private set
    var drop = 0.0; private set
    var agcDrop: Double? = null; private set

    /** [cn0]: C/N₀ of the satellites heard, dB-Hz; [agc]: receiver gain in dB when the phone reports it. */
    fun add(now: Long, cn0: List<Double>, agc: Double? = null): State {
        if (history.lastOrNull()?.let { now <= it.at || now - it.at > 15_000 } == true) reset()
        val heard = cn0.filter { it > 0 }.sortedDescending(); val level = if (heard.isEmpty()) 0.0 else heard.take(6).average()
        val baseline = history.toList()
        val enough = baseline.size >= 20 && baseline.last().at - baseline.first().at >= 20_000
        if (!enough) { history += Sample(now, level, heard.size, agc); state = State.LEARNING; return state }
        val usual = median(baseline.map { it.level }); val count = median(baseline.map { it.satellites.toDouble() })
        if (usual < 25 || count < 5) { keep(Sample(now, level, heard.size, agc)); state = State.LEARNING; return state }
        drop = usual - level; val before = baseline.mapNotNull { it.agc }
        agcDrop = if (agc != null && before.size >= 10) median(before) - agc else null
        if (drop >= 10 || heard.size <= count * .3) {
            if (lowSince == 0L) lowSince = now
            // Five seconds of low signal; after five minutes the new level becomes the normal one.
            if (now - lowSince >= 5_000) state = if ((agcDrop ?: 0.0) >= 4) State.SUSPECT else State.DROP
            if (now - lowSince > 300_000) reset()
        } else { lowSince = 0L; state = State.NORMAL; keep(Sample(now, level, heard.size, agc)) }
        return state
    }
    private fun keep(s: Sample) { history += s; while (history.size > 1 && s.at - history.first().at > 90_000) history.removeFirst() }
    fun reset() { history.clear(); lowSince = 0L; state = State.LEARNING; drop = 0.0; agcDrop = null }
    private fun median(v: List<Double>) = v.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else (it[it.size / 2 - 1] + it[it.size / 2]) / 2 }
    fun text() = when (state) {
        State.LEARNING -> "Învăț nivelul normal. Este nevoie de cel puțin 20 de secunde cu semnal bun, afară."
        State.NORMAL -> "Nimic neobișnuit."
        State.DROP -> "⚠ Semnalul sateliților a scăzut brusc cu ${"%.0f".format(drop.coerceAtLeast(0.0))} dB. De obicei: ai intrat sub un acoperiș sau antena este acoperită. Dacă ești tot afară, poate fi o interferență."
        State.SUSPECT -> "⚠ Posibil bruiaj sau interferență: semnalul sateliților a scăzut cu ${"%.0f".format(drop.coerceAtLeast(0.0))} dB, iar receptorul și-a redus câștigul cu ${"%.0f".format(agcDrop ?: 0.0)} dB, semn că primește un semnal străin puternic. Este un indiciu, nu o dovadă."
    }
}
