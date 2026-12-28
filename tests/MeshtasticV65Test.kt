package ro.radioiot.control

import kotlin.math.abs

/** A simulated node: it answers with the messages described in the public protocol. */
object MeshtasticV65Test {
    private const val ME = 0x11223344; private const val ANA = 0x55667788; private const val FAR = -0x1234567
    private fun f(v: Float) = v.toRawBits()
    private fun user(n: Int, long: String, short: String, key: Boolean) = PbOut().data(1, MtFacts.id(n).toByteArray()).data(2, long.toByteArray()).data(3, short.toByteArray()).also { if (key) it.data(8, ByteArray(32)) }
    private fun rx(from: Int, to: Int, ch: Int, port: Int, body: ByteArray, id: Int, req: Int = 0) = PbOut().msg(2, PbOut().fixed(1, from).fixed(2, to).int(3, ch).msg(4, PbOut().int(1, port).data(2, body).fixed(6, req)).fixed(6, id).fixed(8, f(6.25f)).int(9, 2).int(15, 3)).done()
    @JvmStatic fun main(args: Array<String>) {
        // Encoding against values worked out by hand from the protocol description.
        check(PbOut().int(1, 150).done().toList() == listOf<Byte>(8, 0x96.toByte(), 1)); check(PbOut().fixed(1, -1).done().toList() == listOf<Byte>(13, -1, -1, -1, -1)); check(PbOut().int(1, -5).done().size == 11)
        val r = PbIn(PbOut().int(1, 300).data(2, "ț".toByteArray()).fixed(3, f(-1.5f)).int(9, -5).done()); check(r.int(1) == 300 && r.text(2) == "ț" && r.float(3) == -1.5f && r.int(9) == -5 && !r.has(4))
        for (bad in listOf(byteArrayOf(8), byteArrayOf(18, 5, 1), byteArrayOf(13, 1, 2), byteArrayOf(11), byteArrayOf(-1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1))) check(runCatching { PbIn(bad) }.isFailure)
        // Framing with debug text around, in pieces of every size.
        val a = ByteArray(300) { it.toByte() }; val s = "boot ok\n".toByteArray() + byteArrayOf(0x94.toByte()) + MtFramer.frame(a) + "x".toByteArray() + MtFramer.frame(byteArrayOf(7)); for (k in 1..40) { val got = ArrayList<ByteArray>(); val m = MtFramer(); s.toList().chunked(k).forEach { p -> m.feed(p.toByteArray()) { got += it } }; check(got.size == 2 && got[0].contentEquals(a) && got[1].contentEquals(byteArrayOf(7))) }

        var t = 1_800_000_000_000L; val out = ArrayList<PbIn>(); val log = ArrayList<String>(); val came = ArrayList<String>(); val n = MtNode({ t }, { out += PbIn(it) }) {}; n.trace = { log += it }; n.arrived = { c, m -> came += "$c ${m.text}" }
        check(n.say("c:0", "a") != null && out.isEmpty()); n.begin(); val nonce = out.single().int(3); check(nonce > 0)
        n.frame(PbOut().msg(3, PbOut().int(1, ME)).done()); n.frame(PbOut().msg(13, PbOut().data(1, "2.7.1".toByteArray())).done())
        n.frame(PbOut().msg(4, PbOut().int(1, ME).msg(2, user(ME, "Nodul meu", "EU", true))).done())
        n.frame(PbOut().msg(4, PbOut().int(1, ANA).msg(2, user(ANA, "Test Unu", "T1", true)).msg(3, PbOut().fixed(1, 456_000_000).fixed(2, 255_000_000)).fixed(4, f(7.5f)).fixed(5, (t / 1000 - 60).toInt()).msg(6, PbOut().int(1, 88).fixed(2, f(4.1f))).int(9, 1)).done())
        n.frame(PbOut().msg(5, PbOut().msg(6, PbOut().int(1, 1).int(2, 0).int(7, 0).int(8, 3).int(9, 1))).done()); n.frame(PbOut().msg(10, PbOut().msg(2, PbOut().data(2, byteArrayOf(1))).int(3, 1)).done()); n.frame(PbOut().msg(10, PbOut().int(1, 1).msg(2, PbOut().data(2, ByteArray(32)).data(3, "Prieteni".toByteArray())).int(3, 2)).done()); n.frame(PbOut().msg(10, PbOut().int(1, 2)).done())
        check(!n.ready); n.frame(PbOut().int(7, nonce + 1).done()); check(!n.ready); n.frame(PbOut().int(7, nonce).done()); check(n.ready && n.me == ME && n.channels.size == 2)
        check("regiunea" in n.say("c:0", "a")!!); n.frame(PbOut().msg(5, PbOut().msg(6, PbOut().int(1, 1).int(7, 3).int(8, 5).int(9, 1))).done()); check(n.refusal() == null)
        val ana = n.peers[ANA]!!; check(ana.title == "Test Unu" && ana.key && ana.battery == 88 && ana.hops == 1 && abs(ana.lat - 45.6) < 1e-6 && abs(ana.lon - 25.5) < 1e-6 && ana.heard == t - 60_000)
        check(n.title("c:0") == "LongFast" && n.title("c:1") == "Prieteni" && n.channels[0]!!.open && !n.channels[1]!!.open)

        // A direct message: encrypted for the peer, with the hop limit of the node, confirmed only by the peer itself.
        out.clear(); check(n.say("n:$ANA", " Salut ") == null); val p = out.single().msg(1)!!; check(p.int(2) == ANA && p.int(9) == 5 && p.flag(10) && p.flag(17) && p.msg(4)!!.int(1) == 1 && p.msg(4)!!.text(2) == "Salut"); val id = p.int(6); val m = n.chats["n:$ANA"]!!.single()
        n.frame(PbOut().msg(11, PbOut().int(2, 15).fixed(4, id)).done()); check(m.state == MtMsg.WAITING || m.state == MtMsg.SENT); n.frame(PbOut().msg(11, PbOut().int(2, 15).int(4, id.toLong() and 0xffffffffL)).done()); check(m.state == MtMsg.SENT)
        n.frame(rx(ME, ME, 0, 5, PbOut().int(3, 0).done(), 901, id)); check(m.state == MtMsg.RELAYED); t += 4000; n.frame(rx(ANA, ME, 0, 5, PbOut().int(3, 0).done(), 902, id)); check(m.state == MtMsg.DELIVERED); n.frame(rx(ME, ME, 0, 5, PbOut().int(3, 5).done(), 903, id)); check(m.state == MtMsg.DELIVERED)
        n.say("n:$ANA", "Doi"); val m2 = n.chats["n:$ANA"]!!.last(); n.frame(rx(ME, ME, 0, 5, PbOut().int(3, 5).done(), 904, m2.id)); check(m2.state == MtMsg.FAILED && "confirmat" in m2.why)
        // On a channel nobody can confirm for everyone.
        out.clear(); n.say("c:1", "Tuturor"); val q = out.single().msg(1)!!; check(q.int(2) == -1 && q.int(3) == 1 && !q.flag(17)); val m3 = n.chats["c:1"]!!.single(); n.frame(rx(ANA, ME, 1, 5, ByteArray(0), 905, m3.id)); check(m3.state == MtMsg.RELAYED)
        check(n.say("c:1", "ț".repeat(101))!!.contains("202")); check(n.say("c:4", "x") != null && n.say("n:$ME", "x") != null)
        // Reception: channel, direct, a repeated packet, an unknown sender, a foreign key.
        n.open = "c:0"; n.frame(rx(ANA, -1, 0, 1, "Bună".toByteArray(), 77)); n.frame(rx(ANA, -1, 0, 1, "Bună".toByteArray(), 77)); n.frame(rx(FAR, ME, 0, 1, "Direct".toByteArray(), 78)); check(came == listOf("c:0 Bună", "n:$FAR Direct")) { "$came" }; check(n.unread == hashMapOf("n:$FAR" to 1) && n.title("n:$FAR") == "!fedcba99") { n.title("n:$FAR") }; check(n.chats["c:0"]!!.single().let { it.hops == 1 && it.snr == 6.25f })
        n.frame(PbOut().msg(2, PbOut().fixed(1, FAR).fixed(2, -1).int(3, 99).data(5, ByteArray(20)).fixed(6, 80)).done()); check(n.foreign == 1)
        n.frame(rx(ANA, -1, 0, 67, PbOut().fixed(1, 5).msg(3, PbOut().fixed(1, f(21.5f)).fixed(2, f(40f))).done(), 81)); check(ana.env == "21,5 °C · 40 %") { ana.env }
        // Position rounded on purpose.
        out.clear(); n.position(n.channels[0]!!, 45.654321, 25.512345, 16); val w = PbIn(out.single().msg(1)!!.msg(4)!!.data(2)!!); check(w.int(23) == 16 && w.int(1) and 0xffff == 0x8000 && abs(w.int(1) / 1e7 - 45.654321) < .0034 && abs(w.int(2) / 1e7 - 25.512345) < .0034); check(MtFacts.coarse(-0.0000001, 32) == -1 && abs(MtFacts.coarse(-45.654321, 16) / 1e7 + 45.654321) < .0034)
        // Damaged bytes do no harm; a restarted node is asked again.
        val rnd = java.util.Random(5); repeat(3000) { n.frame(ByteArray(rnd.nextInt(60)).also(rnd::nextBytes)) }
        val k = MtNode({ t }, { out += PbIn(it) }) {}; k.restore(n.save()); check(k.chats["n:$ANA"]!!.map { it.text to it.state } == listOf("Salut" to MtMsg.DELIVERED, "Doi" to MtMsg.FAILED)); out.clear(); k.begin(); k.frame(PbOut().flag(8, true).done()); check(out.size == 2 && !k.ready); check(!k.stalled); t += 31_000; check(k.stalled)
        check(log.none { "Salut" in it || "Test Unu" in it || "Bună" in it || "!5566" in it }) { "names or texts in the log" }
        println("Meshtastic: encoding, framing, node list, messages, confirmations, position, history: OK")
    }
}
