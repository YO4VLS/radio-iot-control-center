package ro.radioiot.control

object AprsGlanceV74Test {
    @JvmStatic fun main(args: Array<String>) {
        val now = 1_800_000_000_000L; val b = AprsBook(); val me = "N0CALL-7"
        fun p(from: String, info: String) = AprsPacket(from, "APRS", emptyList(), info)
        val place = p("N0CALL-1", "!4430.00N/02606.00E>proba"); val mail = p("N0CALL-2", ":N0CALL-7 :salut{12"); val plain = p("N0CALL-3", ":N0CALL-7 :fara numar")
        // The receiver writes the packet at once; the APRS page reads it later with the same time and must change nothing.
        for (x in listOf(place, mail, plain)) b.add(x, true, now - 60_000, me)
        val before = b.write(); val trail = b.trails.toString(); for (x in listOf(place, mail, plain)) b.add(x, true, now - 60_000, me)
        check(b.incoming.size == 2 && b.trails.toString() == trail && b.stations.size == 3) { b.incoming.keys.toString() }; check(b.write() == before)
        // A confirmation is noted, not kept as a message.
        b.outgoing["9"] = AprsOutgoing(p(me, ":N0CALL-2 :test{9"), "N0CALL-2", "9", true, "în așteptare"); b.add(p("N0CALL-2", ":N0CALL-7 :ack9"), true, now - 30_000, me)
        check(b.outgoing["9"]!!.state.startsWith("ACK") && AprsGlance.messages(b).size == 2)
        b.add(p("N0CALL-4", ">veche"), false, now - 2 * AprsGlance.HOUR, me); b.add(p("N0CALL-5", ">viitor"), false, now + 60_000, me)
        val l = AprsGlance.stations(b, AprsPosition(44.4, 26.1, '/', '-'), now); check(l.map { it.name } == listOf("N0CALL-2", "N0CALL-1", "N0CALL-3")) { l.map { it.name }.toString() }
        check(l[0].facts == "RF" && l[1].facts.startsWith("RF • ")) { l.map { it.facts }.toString() }; check(AprsGlance.stations(b, null, now, 1).size == 1 && AprsGlance.stations(b, null, now)[1].facts == "RF")
        // The view never holds a link or a sender: transmitting modules are not offered beside a page.
        check(listOf("SDR", "Emisie HackRF", "Radio Manager", "Meshtastic", "ESP32 Firmware").none { it in SideLayout.modules }); check(SideLayout.modules.containsAll(listOf("APRS", "Hartă radio", "Mesh", "MeshCore Companion")))
        println("PASS: APRS beside a page, common history")
    }
}
