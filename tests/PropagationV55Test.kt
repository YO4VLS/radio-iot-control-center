package ro.radioiot.control

import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Reception reports, their sorting, and the DX Cluster client against a small local node. */
object PropagationV55Test {
    private fun same(a: Any?, b: Any?) = check(a == b) { "$a instead of $b" }
    private fun rec(tx: String, txAt: String, rx: String, rxAt: String, hz: Long, at: Long = 1000, mode: String = "FT8", snr: Int = -10, land: String = "Land") = "<receptionReport receiverCallsign=\"$rx\" receiverLocator=\"$rxAt\" senderCallsign=\"$tx\" senderLocator=\"$txAt\" frequency=\"$hz\" flowStartSeconds=\"$at\" mode=\"$mode\" senderDXCC=\"$land\" receiverDXCC=\"Rom&#226;nia &amp; co\" sNR=\"$snr\" />"
    private fun xml(vararg s: String) = "<?xml version=\"1.0\"?><receptionReports ><lastSequenceNumber value=\"1\"/>${s.joinToString("\n")}</receptionReports>"
    @JvmStatic fun main(args: Array<String>) {
        val me = HamMath.center("KN25")
        // Reading: entities, odd locators, missing fields and broken answers.
        val r = PropReports.parse(xml(rec("k1test", "FN42ab12cd", "N0CALL", "kn25AA", 14_075_200), "<receptionReport receiverCallsign=\"N0CALL\" senderCallsign=\"K2TEST\" flowStartSeconds=\"5\" mode=\"FT8\" />", "<receptionReport receiverCallsign=\"N0CALL\" senderCallsign=\"K3 TEST\" flowStartSeconds=\"5\" />", rec("K4TEST", "ZZ99", "N0CALL", "KN25", 1)))
        same(r.size, 3); same(r[0].tx, "K1TEST"); same(r[0].txAt, "FN42AB12"); same(r[0].rxAt, "KN25AA"); same(r[0].rxLand, "România & co"); same(r[0].at, 1_000_000L); same(r[1].hz, 0L); same(r[1].snr, null); same(r[2].txAt, "")
        same(PropReports.parse(xml()).size, 0); check(runCatching { PropReports.parse("<html>busy</html>") }.isFailure)
        same(PropReports.band(7_074_500), "40 m"); same(PropReports.band(3_850_000), "80 m"); same(PropReports.band(70_154_000), "4 m"); same(PropReports.band(11_000_000), null)

        // Links: both directions, neighbours and local traffic left out, reports of the same station joined.
        val l = PropReports.parse(xml(rec("K1TEST", "FN42", "N0CALL", "KN25aa", 14_075_200, 1000, snr = -15), rec("K1TEST", "FN42ab", "N1CALL", "KN25bb", 14_075_300, 1840, snr = -3), rec("N0CALL", "KN25aa", "G1TEST", "IO91", 7_075_000), rec("N0CALL", "KN25aa", "D1TEST", "JO62", 7_075_000), rec("D2TEST", "JO31", "N0CALL", "KN25", 7_075_000), rec("N0CALL", "KN25aa", "N1CALL", "KN25bb", 7_075_000), rec("Y1TEST", "KN26aa", "N0CALL", "KN25ax", 7_075_000), rec("ZL1TEST", "RF72", "N0CALL", "KN25", 7_075_000), rec("G1TEST", "IO91", "D1TEST", "JO62", 7_075_000)))
        val k = PropReports.links(l, "KN25", me); same(k.map { it.call }.toSet(), setOf("K1TEST", "G1TEST", "D1TEST", "D2TEST", "ZL1TEST")); val us = k.first { it.call == "K1TEST" }
        same(k[0].call, "K1TEST"); same(k[1].call, "ZL1TEST"); same(us.reports, 2); same(us.near, setOf("N0CALL", "N1CALL")); same(us.snr, -3); same(us.locator, "FN42AB"); check(us.heardHere && us.sure && us.km in 7000.0..7800.0 && us.azimuth in 290.0..320.0) { "${us.km} ${us.azimuth}" }; check(!k.first { it.call == "G1TEST" }.heardHere)
        val s = PropReports.summary(k); same(s.map { it.band to it.links }, listOf("40 m" to 4, "20 m" to 1)); same(s[0].best, null) // One single report never becomes the farthest station.
        same(PropReports.headline(k), "Cel mai activ: 40 m"); check("Cel mai departe: K1TEST" in PropReports.answer(k) && "4 stații" in PropReports.answer(k)) { PropReports.answer(k) }; same(PropReports.minutes(l), 14); same(PropReports.minutes(emptyList()), 0)
        same(PropReports.links(l, "", me, "N0CALL").map { it.call }.toSet(), setOf("G1TEST", "D1TEST")); same(PropReports.headline(emptyList()), "Niciun raport acum")
        check("o confirmă" in PropReports.compare(k, -20.0)!!); check("altceva: 40 m" in PropReports.compare(k, 30.0)!!); same(PropReports.compare(emptyList(), 0.0), null)

        // High bands: only distance that is unusual, and meteor or Moon modes are not called an opening.
        fun two(b: Long, at: String, mode: String = "FT8") = PropReports.links(PropReports.parse(xml(rec("K1TEST", at, "N0CALL", "KN25", b, mode = mode), rec("K1TEST", at, "N0CALL", "KN25", b, 1015, mode))), "KN25", me)
        check("sporadic E" in PropReports.openings(two(50_313_000, "JO31")).single()); check("troposferic" in PropReports.openings(two(144_174_000, "JN88")).single()); check("meteoriți" in PropReports.openings(two(144_360_000, "JO31", "MSK144")).single())
        same(PropReports.openings(two(144_174_000, "KN34")), emptyList<String>()); same(PropReports.openings(two(14_074_000, "JO31")), emptyList<String>()); same(PropReports.openings(PropReports.links(PropReports.parse(xml(rec("K1TEST", "JO31", "N0CALL", "KN25", 50_313_000))), "KN25", me)), emptyList<String>())

        // Tuning: digital reports carry the audio offset, the receiver needs the dial frequency.
        same(PropReports.tune(14_075_432, "FT8"), PropReports.Tune(14_074_000, RxMode.USB, LiveMode.FT8)); same(PropReports.tune(14_025_000, "CW"), PropReports.Tune(14_025_000, RxMode.USB, LiveMode.CW)); same(PropReports.tune(7_100_000, "SSB").rx, RxMode.LSB); same(PropReports.tune(14_200_000, "").rx, RxMode.USB); same(PropReports.tune(14_090_000, "FT8").hz, 14_090_000L)
        // The request names only a square, or only the callsign when the owner asks for it.
        same(PropStore.url("KN25", false), "https://retrieve.pskreporter.info/query?callsign=KN25&modify=grid&flowStartSeconds=-1800&rronly=1&noactive=1"); check("senderCallsign=N0CALL&" in PropStore.url("N0CALL", true)); for (x in listOf("KN25AA", "", "N0&x=1")) check(runCatching { PropStore.url(x, false) }.isFailure)

        // Announcements: lines from the DXSpider manual and from its source layout.
        val a = DxCluster.parse("DX de LZ4UX-#:    14015.5 ON7TQ        CW   6dB Q:9 Z:5,14,15,40   14 0646Z 20\u0007\u0007")!!; same(a.by, "LZ4UX-#"); same(a.hz, 14_015_500L); same(a.call, "ON7TQ"); same(a.time, "06:46"); same(a.mode, "CW"); check(a.auto); same(a.band, "20 m")
        val b = DxCluster.parse("DX de N0CALL:     7123.0  K1TEST       tnx qso up 5                   1234Z")!!; check(!b.auto && b.note == "tnx qso up 5" && b.mode == "" && b.hz == 7_123_000L); same(DxCluster.parse("DX de VE7CC-#:     3573.0 N8ADO        FT8 -14dB Q:4 Z:4,5          4 0647Z  3")!!.mode, "FT8")
        same(DxCluster.parse("DX de N0CALL/P:10489540.0 K1TEST       QO-100                         1234Z")!!.hz, 10_489_540_000L); same(DxCluster.parse("DX de N0CALL:    14075.0  K1TEST                                      0000Z")!!.mode, "FT8")
        for (x in listOf("", "To ALL de N0CALL: hi", "DX de N0CALL: x K1TEST 1234Z", "DX de N0CALL: 14000.0 K1TEST hi 2561Z", "login: ")) same(DxCluster.parse(x), null)
        same(DxCluster.node("DXCluster.pl"), DxCluster.Node("dxcluster.pl", 7300)); same(DxCluster.node("a.b:8000")?.port, 8000); for (x in listOf("", "a b:1", "x.y:0", "x.y:99999", "x:y:z", "-a.b")) same(DxCluster.node(x), null)
        check(DxCluster.validCall("N0CALL") && !DxCluster.validCall("N0 CALL") && !DxCluster.validCall("CALL")); same(DxCluster.asks("login: "), DxCluster.Ask.CALL); same(DxCluster.asks("Please enter your call: "), DxCluster.Ask.CALL); same(DxCluster.asks("password: "), DxCluster.Ask.PASSWORD); same(DxCluster.asks("DX de N0CALL:"), DxCluster.Ask.NOTHING)
        same(DxCluster.add(DxCluster.add(listOf(a), b), a.copy(time = "07:00")).map { it.time }, listOf("07:00", "12:34")); same((0 until 300).fold(emptyList<DxSpot>()) { q, i -> DxCluster.add(q, a.copy(call = "K$i")) }.size, 200)
        node(); refuse()
        println("Propagation v0.55: PASSED")
    }
    /** A node on this computer: telnet negotiation, prompt without line end, then two announcements. */
    private fun node() { ServerSocket(0).use { server -> val got = CopyOnWriteArrayList<String>(); val done = CountDownLatch(2); val spots = CopyOnWriteArrayList<DxSpot>()
        Thread { server.accept().use { s -> val o = s.getOutputStream(); o.write(byteArrayOf(-1, -5, 1, -1, -6, 24, 1, -1, -16)); o.write("Callbook: see the web\r\nWelcome\r\nlogin: ".toByteArray()); o.flush(); val i = s.getInputStream().bufferedReader(); repeat(3) { got += i.readLine() }
            o.write("Hello N0CALL\r\nDX de K1TEST:    14200.0  K2TEST       loud                           1200Z\r\nN0CALL de NODE >\r\nDX de K1TEST-#:  14020.0  K3TEST       CW 9dB                         1201Z\r\n".toByteArray()); o.flush(); done.await(5, TimeUnit.SECONDS) } }.apply { isDaemon = true }.start()
        val link = DxLink({ spots += it; done.countDown() }) { _, _ -> }; link.open(DxCluster.Node("127.0.0.1", server.localPort), "N0CALL", true); check(done.await(8, TimeUnit.SECONDS)) { "no announcements: $got" }; link.close()
        same(got.toList(), listOf("N0CALL", "set/skimmer", "show/fdx 30")); same(spots.map { it.call }, listOf("K2TEST", "K3TEST")) } }
    /** A node that wants a password gets nothing after the callsign. */
    private fun refuse() { ServerSocket(0).use { server -> val sent = CopyOnWriteArrayList<String>(); val end = CountDownLatch(1); val over = CountDownLatch(1); var why = ""
        Thread { server.accept().use { s -> val o = s.getOutputStream(); o.write("password: ".toByteArray()); o.flush(); s.getInputStream().bufferedReader().forEachLine { sent += it }; over.countDown() } }.apply { isDaemon = true }.start()
        DxLink({}) { t, ok -> if (!ok) { why = t; end.countDown() } }.open(DxCluster.Node("127.0.0.1", server.localPort), "N0CALL", null); check(end.await(8, TimeUnit.SECONDS)); check("parolă" in why) { why }; check(over.await(5, TimeUnit.SECONDS)); same(sent.toList(), emptyList<String>()) } }
}
