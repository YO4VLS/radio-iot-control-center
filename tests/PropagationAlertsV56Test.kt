package ro.radioiot.control

/** Watched callsigns, openings around the user and the rules that keep alerts rare. */
object PropagationAlertsV56Test {
    private fun same(a: Any?, b: Any?) = check(a == b) { "$a instead of $b" }
    private fun rec(tx: String, txAt: String, rx: String, rxAt: String, hz: Long, at: Long = 1000, mode: String = "FT8") = "<receptionReport receiverCallsign=\"$rx\" receiverLocator=\"$rxAt\" senderCallsign=\"$tx\" senderLocator=\"$txAt\" frequency=\"$hz\" flowStartSeconds=\"$at\" mode=\"$mode\" senderDXCC=\"Land\" sNR=\"-9\" />"
    private fun read(vararg s: String) = PropReports.parse("<receptionReports>${s.joinToString("")}</receptionReports>")
    @JvmStatic fun main(args: Array<String>) {
        val me = HamMath.center("KN25")
        // The list: separators, stars, repeated and unknown entries, at most twenty.
        same(PropWatch.calls("k1test, 3y0*;K1TEST\nN0CALL/P  VP8*"), listOf("K1TEST", "3Y0*", "N0CALL/P", "VP8*") to emptyList<String>()); same(PropWatch.calls("*, K*, HELLO, K1-T, A1").second, listOf("*", "K*", "HELLO", "K1-T", "A1")); same(PropWatch.calls(""), emptyList<String>() to emptyList<String>())
        PropWatch.calls((10..34).joinToString(" ") { "K${it}A" }).let { (ok, more) -> same(ok.size, 20); same(more.size, 5) }
        for ((w, c, yes) in listOf(Triple("K1TEST", "K1TEST", true), Triple("K1TEST", "F/K1TEST", true), Triple("K1TEST", "K1TEST/P", true), Triple("K1TEST", "K1TEST-7", true), Triple("K1TEST", "K1TESTA", false), Triple("K1TES", "K1TEST", false), Triple("3Y0*", "3Y0J", true), Triple("3Y0*", "3Y1J", false), Triple("K1TEST/P", "K1TEST/P", true), Triple("K1TEST/P", "K1TEST", false))) check(PropWatch.matches(w, c) == yes) { "$w $c" }

        // A watched callsign is announced only after two reports, once for each band.
        val area = PropReports.links(read(rec("K1TEST", "FN42", "N0CALL", "KN25", 14_075_000), rec("K1TEST", "FN42", "N1CALL", "KN25", 14_075_100, 1015), rec("K2TEST", "FN42", "N0CALL", "KN25", 14_075_000), rec("K3TEST", "FN42", "N0CALL", "KN25", 7_075_000), rec("K3TEST", "FN42", "N0CALL", "KN25", 7_075_000, 1030)), "KN25", me, least = 0.0)
        val e = PropWatch.events(area, emptyList(), listOf("K1TEST", "K2*"), PropWatch.bands.toSet()); same(e.map { it.key }, listOf("dx:K1TEST:20 m")); same(e[0].kind, AlertKind.PROP_DX); same(e[0].title, "K1TEST pe 20 m"); check("Se aude în zona ta: 14,0751 MHz, FT8" in e[0].text && "2 rapoarte" in e[0].text) { e[0].text }
        same(PropWatch.events(area, emptyList(), emptyList(), PropWatch.bands.toSet()).size, 0)

        // Openings: a neighbour in another square counts, a station far from the user does not, and the path is measured from the neighbour.
        val six = PropReports.nearby(read(rec("G1TEST", "IO91", "N0CALL", "KN34", 50_313_000), rec("G1TEST", "IO91", "N1CALL", "KN15", 50_313_000, 1015), rec("G2TEST", "IO91", "D1TEST", "JO62", 50_313_000), rec("G2TEST", "IO91", "D2TEST", "JO62", 50_313_000)), me, PropWatch.AROUND)
        same(six.map { it.call }, listOf("G1TEST")); same(six[0].near, setOf("N0CALL", "N1CALL")); val (y, x) = HamMath.center("KN34"); val (v, u) = HamMath.center("IO91"); check(kotlin.math.abs(six[0].km - AprsProtocol.distance(y, x, v, u)) < 1.0); check(six[0].heardHere && six[0].reports == 2)
        val o = PropWatch.events(emptyList(), six, emptyList(), setOf("6 m")).single(); same(o.key, "open:6 m"); same(o.kind, AlertKind.PROP_OPEN); check("sporadic E" in o.text); same(PropWatch.events(emptyList(), six, emptyList(), setOf("2 m")).size, 0)
        // The user's area may also be the sending end; ordinary distances stay quiet.
        val two = PropReports.nearby(read(rec("N0CALL", "KN25", "D1TEST", "JO62", 144_174_000), rec("N0CALL", "KN25", "D1TEST", "JO62", 144_174_000, 1015), rec("N1CALL", "KN34", "N0CALL", "KN25", 144_174_000), rec("N1CALL", "KN34", "N0CALL", "KN25", 144_174_000, 1015)), me, PropWatch.AROUND)
        check(!two.first { it.call == "D1TEST" }.heardHere); same(PropWatch.events(emptyList(), two, emptyList(), PropWatch.bands.toSet()).map { it.key }, listOf("open:2 m")); same(PropReports.openings(six), listOf("6 m: " + PropReports.opening(six)[0].second))

        // Once in six hours for the same news; a clock set back does not silence it for ever.
        val now = 1_800_000_000_000L; val shown = listOf("dx:K1TEST:20 m=${now - 3_600_000}", "open:6 m=${now - 7 * 3_600_000L}"); check(!PropWatch.fresh("dx:K1TEST:20 m", shown, now) && PropWatch.fresh("dx:K1TEST:40 m", shown, now) && PropWatch.fresh("open:6 m", shown, now) && PropWatch.fresh("dx:K1TEST:20 m", shown, now - 7_200_000))
        // 1 800 000 000 is 08:00 UTC. Old announcements are not news, also around midnight.
        for ((t, yes) in listOf("08:00" to true, "07:31" to true, "07:20" to false, "08:01" to true, "09:00" to false, "" to false)) check(PropWatch.recent(t, now) == yes) { t }; check(PropWatch.recent("23:50", now - 8 * 3_600_000L + 600_000) && !PropWatch.recent("23:00", now - 8 * 3_600_000L + 600_000))
        // Only the field goes out for the high bands.
        same(PropStore.highUrl("KN"), "https://retrieve.pskreporter.info/query?callsign=KN&modify=grid&flowStartSeconds=-1800&frange=50000000-1300000000&rronly=1&noactive=1"); check(runCatching { PropStore.highUrl("KN25") }.isFailure)
        println("Propagation alerts v0.56: PASSED")
    }
}
