package ro.radioiot.control

/** Links from aprs.fi, how much of a track is shown, longer tracks and every station of a callsign. */
object AprsTrackV77Test {
    private fun same(name: String, want: Any?, got: Any?) = check(want == got) { "$name: $got instead of $want" }
    private const val H = 3_600_000L; private const val T = 1_800_000_000_000L
    private fun at(lat: Double, from: String = "N0CALL-9") = AprsPacket(from, "APRS", emptyList(), AprsProtocol.beacon(lat, 25.0, '/', '>', ""))

    private fun links() {
        fun l(s: String) = AprsLink.parse(s)
        same("map link", AprsLink(listOf("N0CALL-7"), 1), l("https://aprs.fi/#!call=a%2FN0CALL-7&timerange=3600&tail=3600"))
        same("shared text", AprsLink(listOf("N0CALL-7"), 24), l("Uite: https://aprs.fi/#!mt=roadmap&z=11&call=a%2Fn0call-7&timerange=604800&tail=86400 ok"))
        same("only the range", 0, l("https://aprs.fi/#!call=a%2FN0CALL-7&timerange=604800")!!.hours); same("two hours", 3, l("aprs.fi/?call=N0CALL&tail=7200")!!.hours)
        same("info", AprsLink(listOf("N0CALL-7"), null), l("https://aprs.fi/info/a/N0CALL-7")); same("short info", listOf("N0CALL"), l("https://aprs.fi/info/N0CALL")!!.calls); same("short", listOf("N0CALL-7"), l("HTTPS://APRS.FI/N0CALL-7")!!.calls)
        same("language", listOf("N0CALL-7"), l("http://ro.aprs.fi/info/a/N0CALL-7?x=1")!!.calls); same("several", listOf("N0CALL", "N1CALL-9"), l("https://aprs.fi/?call=N0CALL,a/N1CALL-9,N0CALL")!!.calls)
        for (x in listOf("https://aprs.fi/", "aprs.fi", "https://aprs.fi/page/api", "https://aprs.fi/#!call=m%2F247320162", "https://aprs.fi/info/i/N0CALL", "https://aprs.fi/#!lat=45&lng=25", "https://aprs.fi/#!call=%ZZ")) same(x, emptyList<String>(), l(x)!!.calls)
        for (x in listOf("N0CALL-7", "", "https://example.com/N0CALL", "https://notaprs.fi/N0CALL", "https://example.com/aprs.fi/N0CALL")) same(x, null, l(x))
    }
    private fun window() {
        val l = listOf(30, 10, 5, 2, 0).map { AprsPosition(45.0 + it, 25.0, '/', '>', at = T - it * H) }
        for ((h, n) in listOf(1 to 1, 3 to 2, 6 to 3, 24 to 4, 0 to 5)) same("$h h", n, AprsTrack.since(l, h, T).size)
        val old = l.map { it.copy(at = 0) }; same("without times", 0, AprsTrack.since(old, 24, T).size); same("without times, all", 5, AprsTrack.since(old, 0, T).size); same("nothing", 0, AprsTrack.since(emptyList(), 1, T).size)
        same("usual", true, AprsTrack.USUAL in AprsTrack.windows)
    }
    private fun book() {
        val b = AprsBook(); for (i in 0 until 300) b.add(at(40 + i * .01), false, T + i * 60_000L, null); same("more than 60 places", 300, b.trails.getValue("N0CALL-9").size)
        // Parked and heard all the time: no break. Silent for three hours: the line breaks, nothing is lost.
        val t = T + 300 * 60_000L; for (i in 0..5) b.add(at(42.99), false, t + i * H, null); b.add(at(43.1), false, t + 6 * H, null); same("parked", 0, b.trails.getValue("N0CALL-9").count { it.start })
        b.add(at(44.0), false, t + 9 * H, null); b.add(at(44.1), false, t + 9 * H + 60_000, null); val l = b.trails.getValue("N0CALL-9"); same("break", listOf(l.size - 2), l.indices.filter { l[it].start })
        same("silence adds no distance", true, kotlin.math.abs(AprsTrack.km(l.takeLast(3)) - AprsTrack.km(l.takeLast(2))) < 1e-9)
        val bent = listOf(0f to 0f, 100f to 0f, 100f to 50f); same("line touched", 0f, AprsTrack.nearest(bent, 50f, 0f)!!.first); same("nothing to touch on the break", 50f, AprsTrack.nearest(bent, 50f, 0f) { it == 1 }!!.first)
        val c = AprsBook(); c.read(b.write()); same("stored", l.map { Triple(it.at, it.start, Math.round(it.lat * 1e4)) }, c.trails.getValue("N0CALL-9").map { Triple(it.at, it.start, Math.round(it.lat * 1e4)) }); same("unchanged", b.write(), c.write())
        for (i in 0 until 1200) b.add(at(50 + (i % 1000) * .01), false, t + 20 * H + i * 1000L, null); same("limit of a station", AprsBook.TRACK, b.trails.getValue("N0CALL-9").size)
        b.prune(t + 20 * H + AprsBook.KEEP + 600_000L); same("places older than 7 days", true, b.trails.getValue("N0CALL-9").let { it.size in 1..700 })
        // All stations together stay within the limit; every station keeps its last place.
        val many = AprsBook(); for (s in 0 until 30) for (i in 0 until 600) many.add(at(40 + i * .01, "N${s % 10}CAL" + ('A' + s / 10)), false, T + i * 60_000L + s, null); many.prune(T + 700 * 60_000L)
        val total = many.trails.values.sumOf { it.size }; same("together: $total", true, total in AprsBook.TRACKS - 100..AprsBook.TRACKS + 30); val text = many.write(); same("file of ${text.length / 1024} KB", true, text.length < 1_000_000)
    }
    private fun calls() {
        val f = CallNet.family("N0CALL"); same("family", 16, f.size); same("first and last", "N0CALL" to "N0CALL-15", f.first() to f.last()); check(f.all(AprsProtocol::validCall)); same("exact", listOf("N0CALL-7"), CallNet.family("N0CALL-7"))
        val p = CallNet.places("""{"result":"ok","entries":[{"name":"N0CALL-9","lat":"1","lng":"2","lasttime":"1700000000","symbol":"/>"},{"name":"N0CALL-7","lat":"1","lng":"2","lasttime":"1800000000","symbol":"/["}]}"""); same("all stations", listOf("N0CALL-7", "N0CALL-9"), p.sortedByDescending { it.at }.map { it.name })
        same("filter", "r/45.0/25.0/100 b/N0CALL/N0CALL-*/N1CALL-7", AprsBuddies.filter("r/45.0/25.0/100", listOf(AprsBuddy("N0CALL", follow = true), AprsBuddy("N1CALL-7", follow = true), AprsBuddy("N2CALL"))))
    }
    @JvmStatic fun main(a: Array<String>) { links(); window(); book(); calls(); println("AprsTrackV77Test OK") }
}
