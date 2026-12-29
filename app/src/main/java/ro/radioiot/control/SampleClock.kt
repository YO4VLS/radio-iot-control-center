package ro.radioiot.control

/**
 * Compares the samples that arrived with the time that passed. Samples lost inside the receiver, in the USB cable or
 * in the USB host never reach the application, so no queue can count them; here they are missing from the total.
 * Written by the reading thread only.
 */
internal class SampleClock(private val rate: Int) {
    private var from = 0L
    private var last = 0L
    private var samples = 0L
    private var open = false
    private var doneNs = 0L
    private var doneSamples = 0L
    /** Missing samples in parts per million, null for the first [SETTLE_NS]. Negative when more arrived than expected. */
    @Volatile var missingPpm: Double? = null
        private set

    /** The first block after a start only marks the moment: how long its samples waited is not known. */
    fun add(count: Int, nowNs: Long) {
        if (!open) { open = true; from = nowNs; last = nowNs; samples = 0; return }
        samples += count; last = nowNs
        val ns = doneNs + (nowNs - from)
        if (ns >= SETTLE_NS) missingPpm = (1 - (doneSamples + samples) / (ns / 1e9 * rate)) * 1e6
    }

    /** The stream is interrupted on purpose or starts again; the time until the next block does not count. */
    fun pause() { if (!open) return; open = false; doneNs += last - from; doneSamples += samples }

    companion object {
        const val SETTLE_NS = 30_000_000_000L
        /** Crystals of cheap receivers and of phones differ by up to about 200 ppm; more than this is lost data. */
        const val LOSS_PPM = 500.0
        fun text(ppm: Double?) = when {
            ppm == null -> "se măsoară"
            ppm > LOSS_PPM -> "lipsesc %.2f%%".format(ppm / 1e4)
            ppm < -LOSS_PPM -> "cu %.2f%% peste rata cerută".format(-ppm / 1e4)
            else -> "complet (%+.0f ppm)".format(-ppm)
        }
    }
}

/** The most probable reason of the breaks in the sound, from counters that start with the player. It is an indication, not a proof. */
internal object UnderrunCause {
    fun of(underruns: Int, iqLost: Long, missingPpm: Double?, maxGapMs: Long): String? = when {
        underruns <= 0 -> null
        iqLost > 0 -> "procesare prea lentă: coada IQ s-a umplut"
        missingPpm == null -> "încă nu se poate stabili (sunt necesare 30 s de flux)"
        missingPpm > SampleClock.LOSS_PPM -> "receptorul trimite prea puține eșantioane; verifică USB, cablul, hubul sau rețeaua"
        maxGapMs >= 120 -> "pauză de $maxGapMs ms în producerea sunetului"
        else -> "fluxul radio este complet; de căutat în redarea Android sau în ruta audio"
    }
}
