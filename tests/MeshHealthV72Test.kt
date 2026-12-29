package ro.radioiot.control

import java.nio.ByteBuffer
import java.nio.ByteOrder

object MeshHealthV72Test {
    private fun <T> same(name: String, want: T, got: T) = check(want == got) { "$name: expected $want, got $got" }
    private fun le(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun h(vararg v: Int) = v.map { it.toByte() }.toByteArray()
    private fun f(v: Float) = v.toRawBits()
    private const val ME = 0x11223344; private const val ANA = 0x55667788

    @JvmStatic fun main(args: Array<String>) {
        same("median", listOf(null, 3.0, 2.5), listOf(MeshHealth.median(emptyList()), MeshHealth.median(listOf(9.0, 1.0, 3.0)), MeshHealth.median(listOf(1.0, 4.0, 2.0, 3.0))))

        // MeshCore: the three replies laid out as in examples/companion_radio/MyMesh.cpp.
        var t = 1_800_000_000_000L; val sent = ArrayList<ByteArray>(); val n = MeshNode({ t }, { sent += it }, {})
        n.refreshStats(); same("not before it is ready", 0, sent.size)
        n.begin(); n.frame(h(13, 14, 50, 1) + ByteArray(78)); n.frame(h(5, 1, 22, 22) + MeshFrames.bytes("11".repeat(32)) + le(0) + le(0) + h(0, 0, 0x15, 1) + le(869618) + le(62500) + h(8, 8) + "Nod".toByteArray())
        var guard = 0; while (n.loading && guard++ < 200) when (sent.last()[0].toInt()) { 5 -> n.frame(h(9) + le((t / 1000).toInt() - 900)); 20 -> n.frame(h(12, 0x74, 0x0e)); 31 -> n.frame(h(18, sent.last()[1].toInt()) + "Public".toByteArray().copyOf(32) + ByteArray(16) { 1 }); 4 -> n.frame(h(4) + le(0)); else -> n.frame(h(10)) }
        check(!n.loading) { "still loading, last ${sent.last()[0]}" }; val before = sent.size; n.refreshStats(); same("asks the own node", listOf(56, 0), sent.last().map { it.toInt() })
        n.frame(h(24, 0, 0x74, 0x0e) + le(7200) + h(0, 0, 0)); n.frame(h(24, 1, 0x90, 0xff, -80, 24) + le(900) + le(1000)); n.frame(h(24, 2) + le(60) + le(20) + ByteArray(16) + le(40)); n.frame(h(12, 0x74, 0x0e)); n.frame(h(9) + le((t / 1000).toInt() - 900))
        same("five questions", 5, sent.size - before); n.refreshStats(); same("not again within a minute", 5, sent.size - before); t += 61_000; n.refreshStats(); same("again later", 6, sent.size - before)
        val a = MeshHealth.of(n, t); same("noise", -112, a.noise); same("air", 12.5, a.tx); same("all received", 100L, a.received); same("broken", 40.0, a.brokenPct); same("clock", -900L, a.drift)
        val said = a.advice("Nod").map { it.title }; for (w in listOf("emite", "stricate", "ceasul", "Baterie slabă")) check(said.any { w in it }) { "$w: $said" }; check("zgomot -112 dBm" in a.text() && "de la pornire" in a.text()) { a.text() }
        // An old firmware is never asked, because it would only refuse.
        val old = MeshNode({ t }, { sent += it }, {}); old.begin(); old.frame(h(13, 7, 50, 1) + ByteArray(78)); check((old.device?.protocol ?: 0) == 7); val k = sent.size; old.refreshStats(); same("old", k, sent.size)

        // Meshtastic: LocalStats of the own node; what is missing from the message is zero.
        val m = MtNode({ t }, {}) {}; m.frame(PbOut().msg(3, PbOut().int(1, ME)).done())
        fun rx(from: Int, body: ByteArray, id: Int, port: Int = 67) = PbOut().msg(2, PbOut().fixed(1, from).fixed(2, ME).msg(4, PbOut().int(1, port).data(2, body)).fixed(6, id).fixed(8, f(-12f)).int(9, 3).int(15, 3)).done()
        m.frame(rx(ME, PbOut().msg(6, PbOut().fixed(2, f(43f)).fixed(3, f(2f)).int(4, 10).int(5, 200).int(6, 50).int(9, 7).int(14, 3).int(15, -91)).done(), 1)); m.frame(rx(ANA, "x".toByteArray(), 2, 1))
        val b = MeshHealth.of(m, t); same("busy", 43.0, b.busy); same("bad is part of received", 25.0, b.brokenPct); same("missing is zero", 0L, b.relayed); same("signal", -12.0, b.snr); same("noise", -91, b.noise)
        val told = b.advice("M").map { it.title }; for (w in listOf("foarte ocupat", "stricate", "3 pachete aruncate", "zgomot")) check(told.any { w in it }) { "$w: $told" }
        m.frame(rx(ME, PbOut().msg(6, PbOut().fixed(2, f(5f)).int(5, 200)).done(), 3)); same("counters go back after a restart", 0L, MeshHealth.of(m, t).dropped); MeshHealth.of(m, t).advice("M").map { it.title }.let { l -> check(l.isEmpty()) { "$l" } }

        // Nothing is said about values that are missing or too few.
        check(MeshHealth().text().isEmpty() && MeshHealth().advice("x").isEmpty() && MeshHealth(received = 10, broken = 9, asked = 3, silent = 3).advice("x").isEmpty())
        check("repetor" in MeshHealth(snr = -14.0, asked = 4, silent = 2).advice("x").single().detail && "drumul" in MeshHealth(asked = 4, silent = 4).advice("x").single().detail)
        println("PASS: health of mesh nodes")
    }
}
