package ro.radioiot.control

object AprsProofV76Test {
    @JvmStatic fun main(args: Array<String>) {
        val info = "!4500.00N/02500.00E>Test"
        fun server(path: String, body: String = info, from: String = "N0CALL-9") = AprsProtocol.parse("$from>APZRIO,$path:$body")!!
        // How a packet came to the server, from the path the server shows.
        fun road(path: String) = AprsProof.road(server(path))
        road("WIDE1-1,WIDE2-1,qAR,N1GATE-10")!!.let { check(it.radio && it.gate == "N1GATE-10" && it.digis.isEmpty()) }
        road("N1DIG-3*,WIDE2-1,qAO,N1GATE")!!.let { check(it.radio && it.digis == listOf("N1DIG-3")) }
        // Only the last used digipeater may carry the mark; aliases are not stations.
        road("N1DIG,WIDE1,N2DIG-2,WIDE2*,qAo,N1GATE")!!.let { check(it.digis == listOf("N1DIG", "N2DIG-2")) { it.digis } }
        for (p in listOf("TCPIP*,qAC,T2TEST", "TCPIP*,qAU,T2TEST", "TCPXX*,qAX,T2TEST")) check(road(p)!!.radio.not()) { p }
        check(road("WIDE1-1") == null && road("qAR") == null)

        val t = 1_800_000_000_000L; val p = AprsProof(); val me = "N0CALL-9"
        check(p.last(true) == null && p.words(true, t) == "")
        p.sent(true, me, info, t, true); check(p.waiting(true, t + 5_000)); check("aștept" in p.words(true, t + 5_000)) { p.words(true, t + 5_000) }
        // Another station, another text or the internet copy prove nothing about this radio packet.
        check(p.server(server("qAR,N1GATE", from = "N1CALL"), t + 1_000) == null && p.server(server("qAR,N1GATE", "!altceva"), t + 1_000) == null && p.server(server("TCPIP*,qAC,T2TEST"), t + 1_000) == null)
        // The own station hears the digipeater: the repeater was reached, the server not yet.
        check(null == p.air(AprsPacket(me, "APZRIO", listOf("WIDE1-1"), info), t + 1_500)) { "Not repeated by anyone" }
        check(p.air(AprsPacket(me, "APZRIO", listOf("N1DIG*", "WIDE1*", "WIDE2-1"), info), t + 2_000) != null && "N1DIG" in p.words(true, t + 3_000) && p.last(true)!!.arrival == null)
        check(p.server(server("N1DIG*,WIDE2-1,qAR,N1GATE"), t + 3_000) != null); p.words(true, t + 9_000).let { check("ajuns la server în 3 s" in it && "N1GATE" in it && "N1DIG" in it) { it } }
        check(p.score(true) == 1 to 1 && !p.waiting(true, t + 4_000))
        // Direct reception by the gateway is said as such.
        p.sent(true, me, info, t + 300_000, true); p.server(server("WIDE1-1,qAR,N2GATE"), t + 301_000); check("direct" in p.words(true, t + 302_000)) { p.words(true, t + 302_000) }
        // Silence is never called a failure; without a connection nothing is claimed at all.
        p.sent(true, me, info, t + 600_000, true); p.words(true, t + 700_000).let { check("neconfirmat" in it && "aștept" !in it) { it } }; check(p.score(true) == 2 to 3)
        p.sent(true, me, info, t + 900_000, false); check("verifica" in p.words(true, t + 1_000_000)); check(p.score(true) == 2 to 3) { "An unchecked packet counted as lost" }
        // A very late copy belongs to nothing.
        check(p.server(server("qAR,N1GATE"), t + 900_000 + 700_000) == null)
        p.sent(false, me, info, t + 2_000_000, true); check(p.server(server("TCPIP*,qAC,T2TEST"), t + 2_001_000) != null && "ajuns la server în 1 s" in p.words(false, t + 2_002_000))
        repeat(100) { p.sent(true, me, info, t + 3_000_000 + it, true) }; check(p.list.size <= AprsProof.KEEP)

        // Both ways: the radio goes first, because the server drops the second copy of the same text for 30 seconds.
        fun net(due: Boolean = true, ready: Boolean = true, radio: Long = 0, net: Long = 0, ok: Boolean = false, now: Long = 100_000) = AprsProof.net(due, ready, radio, net, ok, now)
        check(net(ready = false) == AprsProof.Net.SEND && net(due = false, ready = false) == AprsProof.Net.WAIT && net() == AprsProof.Net.SEND)
        check(net(radio = 95_000) == AprsProof.Net.WAIT && net(radio = 95_000, ok = true) == AprsProof.Net.SKIP && net(radio = 60_000, due = false) == AprsProof.Net.SEND)
        check(net(radio = 60_000, net = 95_000, due = false) == AprsProof.Net.WAIT)
        println("PASS: APRS proof of arrival")
    }
}
