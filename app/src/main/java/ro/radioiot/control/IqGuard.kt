package ro.radioiot.control

/**
 * Automatic gain of an RTL-SDR from the samples themselves. The automatic mode of the tuner looks only at its own stages and
 * cannot see that the converter is full. Down quickly, up slowly, so that short transmissions do not pump the gain. Tenths of dB.
 */
internal class RtlGain(var total: Int = START) {
    private var wait = 0L; private var high = 0; private var low = 0
    /** True when the gain changed and has to be sent to the receiver. */
    fun feed(b: ByteArray, rate: Int): Boolean {
        if (wait > 0) { wait -= b.size / 2; return false }
        val (level, clipped) = HackGain.measure(b, 4096); val n = next(total, level, clipped); wait = rate / 20L
        if (n < total) { high++; low = 0 } else if (n > total) { low++; high = 0 } else { high = 0; low = 0 }
        if (high < 2 && low < 10) return false
        high = 0; low = 0; total = n; wait = rate / 4L; return true
    }
    companion object {
        const val START = 300
        const val MAX = 496
        /** Steps up are at most 12 dB inside a window of 24 dB, so that one correction cannot cause the opposite one. */
        fun next(total: Int, level: Double, clipped: Double): Int = when {
            clipped > .002 || level > -10 -> total - maxOf(60, ((level + 22) * 10).toInt())
            level < -34 -> total + ((-26 - level) * 10).toInt().coerceIn(20, 120)
            else -> total
        }.coerceIn(0, MAX)
    }
}

/** Says when the converter of the receiver is full or almost empty. It cannot see distortion made earlier, in the amplifiers. */
internal class IqGuard {
    enum class State { OK, OVERLOAD, WEAK }
    @Volatile var state = State.OK; private set
    /** Average power without the constant part, dBFS. */
    @Volatile var level = -24.0; private set
    private var wait = 0L; private var full = 0.0; private var seen = 0; private var over = 0.0
    /** Seconds spent overloaded since the start. */
    val overSeconds get() = over.toLong()
    fun feed(b: ByteArray, rate: Int) {
        wait -= b.size / 2; if (wait > 0) return; val span = maxOf(rate / 10L, b.size / 2L); wait = span
        val (now, clipped) = HackGain.measure(b, 4096)
        level = if (seen == 0) now else level * .9 + now * .1; full = full * .85 + if (clipped > .002) .15 else 0.0; seen++
        state = when { full > .5 || state == State.OVERLOAD && full > .15 -> State.OVERLOAD; seen >= 20 && level < -42 -> State.WEAK; else -> State.OK }
        if (state == State.OVERLOAD) over += span.toDouble() / rate
    }
    companion object {
        fun advice(state: State, source: String, auto: Boolean, amp: Boolean): String? = when {
            state == State.OVERLOAD && source == "hack" && amp -> "Semnal prea puternic. Oprește amplificatorul HackRF."
            state == State.OVERLOAD && auto -> "Semnal prea puternic, deși reglarea este automată. Folosește un atenuator, un filtru sau îndepărtează antena de emițător."
            state == State.OVERLOAD -> "Semnal prea puternic. Micșorează câștigul la Sunet sau alege reglarea automată."
            state == State.WEAK && !auto -> "Semnal sub rezoluția receptorului. Mărește câștigul la Sunet și verifică antena."
            state == State.WEAK -> "Semnal foarte slab la câștigul ales automat. Verifică antena."
            else -> null
        }
    }
}

/** One form for the lines of every decoder, and how many each one gave. The counters may be shared; lines and texts are not. */
internal class DecoderLog(source: String) {
    private val receiver = when (source) { "rtl-native" -> "RTL-SDR USB"; "hack" -> "HackRF USB"; "rtl" -> "rtl_tcp local"; "tcp" -> "rtl_tcp"; else -> "SDR" }
    private class Count { var n = 0L; var last = 0L }
    private val counts = LinkedHashMap<String, Count>()
    @Synchronized fun count(kind: String, atMs: Long, n: Int = 1) { if (n > 0) counts.getOrPut(kind) { Count() }.let { it.n += n; it.last = maxOf(it.last, atMs) } }
    /** [check] tells which test the message passed; empty when the protocol has none that is verified here. */
    fun line(kind: String, check: String, message: String, hz: Long, mode: String, atMs: Long): String { count(kind, atMs)
        return listOf(java.time.Instant.ofEpochMilli(atMs).toString(), receiver, "$hz Hz $mode", kind, check, message).filter { it.isNotBlank() }.joinToString(" • ") }
    /** Slot modes give a heading and one line for each message; an error or an empty slot has no such lines. */
    fun slot(kind: String, text: String, hz: Long, atMs: Long): String { val l = text.lines(); if (l.size < 2) return "$text • $receiver • $hz Hz"
        count(kind, atMs, l.drop(1).count { it.isNotBlank() && !it.startsWith("Nicio ") && !it.startsWith("Niciun ") }); return (listOf("${l[0]} • $receiver • $hz Hz") + l.drop(1)).joinToString("\n") }
    @Synchronized fun summary(nowMs: Long): String = counts.entries.joinToString(" • ") { (k, c) -> "$k ${c.n}, ultimul acum ${DiagText.duration(maxOf(0, nowMs - c.last) / 1000)}" }
    /** For the technical log: numbers only. */
    @Synchronized fun totals(): String = counts.entries.joinToString(" • ") { (k, c) -> "$k ${c.n}" }
}
