package ro.radioiot.control

import android.content.Context

/** Packets decoded by the receiver of the application, kept until the APRS page reads them for its journal and answers. */
object SdrAprs {
    /** The European APRS frequency. */
    const val HZ = 144_800_000L
    private const val LIMIT = 300
    data class Heard(val seq: Long, val packet: AprsPacket, val time: Long)
    private val list = ArrayDeque<Heard>(); private var seq = 0L
    @Volatile var lastAt = 0L; private set
    val count get() = seq
    /** [frame] is an AX.25 frame whose checksum was already verified and removed. */
    @Synchronized fun add(frame: ByteArray, time: Long = System.currentTimeMillis()): Heard? { val p = AprsProtocol.decode(frame) ?: return null; val h = Heard(++seq, p, time); list.addLast(h); while (list.size > LIMIT) list.removeFirst(); lastAt = time; return h }
    /** Into the common history at once, also while the APRS page is closed. The page reads the packet again with the same time, which changes nothing. Main thread only. */
    fun store(c: Context, h: Heard) { AprsStore.open(c); val me = AprsProtocol.normalize(c.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE).getString("call", "").orEmpty()); AprsStore.book.add(h.packet, true, h.time, me.takeIf { it.isNotBlank() }); AprsReach.packet(h.packet, true, AprsTrackerState.freshFix()?.let { it.latitude to it.longitude }, h.time, me); AprsStore.changed() }
    @Synchronized fun after(cursor: Long): List<Heard> = list.filter { it.seq > cursor }
    /** The receiver runs and looks for packets. */
    val listening get() = SdrPlayback.snapshot.let { it.active && it.config?.aprs == true }
    /** Handed over by the transmit page after the whole signal went out through USB; the radio signal itself is not measured. */
    fun sent(c: Context, p: AprsPacket) {
        AprsStore.open(c); val m = AprsProtocol.readMessage(p.info); val id = m?.id; if (m == null || id == null || m.ack != null) return
        val old = AprsStore.book.outgoing[id]; if (old != null && old.packet == p) old.attempts++ else AprsStore.book.outgoing[id] = AprsOutgoing(p, AprsProtocol.normalize(m.to), id, true, "Emis cu HackRF; ACK așteptat"); AprsStore.changed()
    }
}
