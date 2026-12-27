package ro.radioiot.control

import android.content.Context

/** Packets decoded by the receiver of the application, kept until the APRS page reads them. */
object SdrAprs {
    /** The European APRS frequency. */
    const val HZ = 144_800_000L
    private const val LIMIT = 300
    data class Heard(val seq: Long, val packet: AprsPacket, val time: Long)
    private val list = ArrayDeque<Heard>(); private var seq = 0L
    @Volatile var lastAt = 0L; private set
    val count get() = seq
    /** [frame] is an AX.25 frame whose checksum was already verified and removed. */
    @Synchronized fun add(frame: ByteArray, time: Long = System.currentTimeMillis()) { val p = AprsProtocol.decode(frame) ?: return; list.addLast(Heard(++seq, p, time)); while (list.size > LIMIT) list.removeFirst(); lastAt = time }
    @Synchronized fun after(cursor: Long): List<Heard> = list.filter { it.seq > cursor }
    /** The receiver runs and looks for packets. */
    val listening get() = SdrPlayback.snapshot.let { it.active && it.config?.aprs == true }
    /** Handed over by the transmit page after the whole signal went out through USB; the radio signal itself is not measured. */
    fun sent(c: Context, p: AprsPacket) {
        AprsStore.open(c); val m = AprsProtocol.readMessage(p.info); val id = m?.id; if (m == null || id == null || m.ack != null) return
        val old = AprsStore.book.outgoing[id]; if (old != null && old.packet == p) old.attempts++ else AprsStore.book.outgoing[id] = AprsOutgoing(p, AprsProtocol.normalize(m.to), id, true, "Emis cu HackRF; ACK așteptat"); AprsStore.changed()
    }
}
