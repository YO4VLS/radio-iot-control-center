package ro.radioiot.control

import java.util.TimeZone

/** Callsign answers, touched APRS tracks, contrast and menu order. Invented data only. */
object CallComfortV65Test {
    private fun <T> same(name: String, want: T, got: T) = check(want == got) { "$name: expected $want, got $got" }
    private fun fails(name: String, f: () -> Unit) = check(runCatching(f).isFailure) { "$name accepted" }
    @JvmStatic fun main(args: Array<String>) { net(); track(); comfort(); println("Callsign sources, touched tracks, contrast, menu order: OK") }
    private fun net() {
        same("portable", "N0CALL%2FP", CallNet.safe("n0call/p")); for (x in listOf("A&B=1", "N0 CALL", "N0CALL?x", "")) fails(x) { CallNet.safe(x) }
        val now = 1_800_000_000_000L; val z = TimeZone.getTimeZone("UTC")
        val c = CallNet.cluster("""{"spots":[{"spotter":"T1TEST","dxcall":"N0CALL","freq":14025.0,"mode":"CW","comment":"tnx","time":"2027-01-15T07:30:00Z"},{"broken":1}]}"""); same("spots", 1, c.size); same("spot", "07:30 • 14,025 MHz (20 m) • raportat de T1TEST • CW tnx", CallNet.line(c[0], z, now))
        val s = CallNet.skimmers("""{"spots":[{"dxcall":"N0CALL","mode":"CW","freq":7012.1,"age":60,"skimmers":[{"call":"A1A","snr":24},{"call":"B1B","snr":9},{"call":"C1C","snr":8},{"call":"D1D","snr":7},{"call":"E1E","snr":6}]}]}""", now)[0]
        same("age", now - 60_000, s.at); check(s.skimmer && s.by.startsWith("A1A (24 dB)") && s.by.endsWith("și încă 1"))
        val a = CallNet.activity("""{"spots":[{"source":"rbn","spotter":"A1A","dxcall":"N0CALL","freq":10109.5,"comment":"CW","time":"2026-10-01T18:00:09Z"}],"inLogs":[{"log":"T1TEST","date":"2026-09-30","band":"20M","mode":"CW"}],"log":[]}"""); check(a.heard[0].skimmer && a.inLogs[0].with == "T1TEST" && a.inLogs[0].band == "20m" && a.own.isEmpty())
        val p = CallNet.person("""{"callsign":"N0CALL","nick":"Test","name":null,"qth":"Orașul Test","country":"Testland","location":{"lat":1.5,"lon":null,"grid":"JJ00"},"qsl":{"lotw":true,"eqsl":null,"bureau":false}}"""); check(p.name == "Test" && p.lat == 1.5 && p.lon == null && p.qsl == "LoTW" && p.since == "")
        val f = CallNet.places("""{"result":"ok","found":2,"entries":[{"name":"N0CALL","lat":"1.5","lng":"2.5","lasttime":"1800000000","symbol":"\/#","comment":"x"},{"name":"BAD","lat":"999","lng":"2","lasttime":"1"}]}"""); check(f.size == 1 && f[0].at == now && f[0].symbol == "/#" && f[0].kmh == null)
        val e = runCatching { CallNet.places("""{"result":"fail","code":"apikey-invalid","description":"invalid API key"}""") }.exceptionOrNull(); check(e is CallNet.Refused && e.code == 401 && "Cheia" in CallNet.why(e))
        check(CallKeys.valid("hamqth", "hqk_" + "a".repeat(64)) && !CallKeys.valid("hamqth", "parola mea") && CallKeys.valid("aprsfi", "") && !CallKeys.valid("aprsfi", "a b&c=d"))
    }
    private fun track() {
        val l = listOf(0f to 0f, 100f to 0f, 100f to 100f); val h = AprsTrack.nearest(l, 60f, 7f)!!; same("distance", 7f, h.first); same("closer end", 1, h.second); same("second piece", 2, AprsTrack.nearest(l, 104f, 80f)!!.second); check(AprsTrack.nearest(l.take(1), 0f, 0f) == null)
        same("same places", 5f, AprsTrack.nearest(listOf(0f to 0f, 0f to 0f), 3f, 4f)!!.first)
        // Times and speeds are kept in the history; an old file without them still opens.
        val b = AprsBook(); val t = 1_800_000_000_000L; b.add(AprsProtocol.parse("N0CALL-9>APRS:!4400.00N/02800.00E>090/036")!!, false, t, null); b.add(AprsProtocol.parse("N0CALL-9>APRS:!4402.00N/02800.00E>090/036")!!, true, t + 600_000, null)
        val x = b.trails.getValue("N0CALL-9"); same("times", listOf(t, t + 600_000), x.map { it.at }); val z = TimeZone.getTimeZone("UTC"); same("words", "2 poziții · 3,7 km · 08:00–08:10", AprsTrack.words(x, t, z)); same("point", "poziția 2 din 2, la 08:10, 67 km/h", AprsTrack.point(x, 1, t, z)); same("outside", "", AprsTrack.point(x, 9, t, z))
        val c = AprsBook(); c.read(b.write()); val y = c.trails.getValue("N0CALL-9"); same("stored", x.map { it.at to it.speedKnots }, y.map { it.at to it.speedKnots })
        val old = org.json.JSONObject(b.write()); old.getJSONArray("stations").getJSONObject(0).remove("wt"); c.read(old.toString()); check(c.trails.getValue("N0CALL-9").let { it.size == 2 && it.all { q -> q.at == 0L } }); same("no times", "2 poziții · 3,7 km", AprsTrack.words(c.trails.getValue("N0CALL-9"), t, z))
    }
    private fun comfort() {
        check(Contrast.ratio(-1, 0xff000000.toInt()) in 20.99..21.01 && Contrast.ratio(-1, -1) == 1.0)
        for (m in ThemeMode.entries) for (a in ThemeAccent.entries) for (night in listOf(true, false)) { val p = AppTheme.resolve(m, a, false, false, night); val s = Contrast.strong(p)
            for (q in listOf(p, s)) for (back in listOf(q.bg, q.surface, q.surface2)) { check(Contrast.ratio(q.fg, back) >= 4.5 && Contrast.ratio(q.muted, back) >= 4.5) { "$m $a text" } }
            check(Contrast.ratio(s.fg, s.surface) >= 12 && Contrast.ratio(s.stroke, s.bg) >= 3) { "$m $a strong" } }
        fun at(n: String, y: Double, x: Double) = RadioPlace(n, RadioPlace.Kind.FM, n, n, y, x)
        same("Black Sea", listOf("SAMSUN", "ODESA"), RadioPlaces.search(listOf(at("ODESA", 46.5, 30.7), at("SAMSUN", 41.3, 36.3), at("PARIS", 48.9, 2.3), at("ANKARA", 39.9, 32.9)), RadioPlaces.Filter(sea = true), 41.0 to 36.0).first.map { it.call })
        val l = listOf("a", "b", "c"); same("up", listOf("b", "a", "c"), MenuOrder.step(l, "b", -1)); same("first", listOf("c", "a", "b"), MenuOrder.step(l, "c", -1000)); same("last", listOf("b", "c", "a"), MenuOrder.step(l, "a", 1000)); same("end stays", l, MenuOrder.step(l, "c", 1)); same("unknown", l, MenuOrder.step(l, "x", 1))
        check(PowerMode.of("x") == PowerMode.NORMAL && PowerMode.SAVE.screenMs > PowerMode.NORMAL.screenMs && PowerMode.NORMAL.screenMs > PowerMode.FAST.screenMs)
    }
}
