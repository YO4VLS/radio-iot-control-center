package ro.radioiot.control

import java.time.ZoneId

object AprsTrendV76Test {
    @JvmStatic fun main(args: Array<String>) {
        val h = 3_600_000L; val d = 24 * h; val t = 1_800_000_000_000L / d * d; val utc = ZoneId.of("UTC"); val me = 45.0 to 25.0
        // One degree of latitude is about 111 km.
        fun p(call: String, km: Double, symbol: Char = '#', from: Double = 45.0) = AprsPacket(call, "APRS", emptyList(), AprsProtocol.beacon(from + km / 111.19, 25.0, '/', symbol, ""))
        // The tracker and the open page hand over the same packet; it was received once.
        AprsReachLog().let { l -> check(l.heard(p("N1CALL", 20.0), me, t) && !l.heard(p("N1CALL", 20.0), me, t)) { "Counted twice" }; check(l.heard.getValue("N1CALL").count == 1 && l.hours.single().stations == 1) }

        AprsReachLog().let { l -> for (at in listOf(t, t + 500, t, t + 500)) l.heard(p("N1CALL", 20.0), me, at); check(l.heard.getValue("N1CALL").count == 2) { "Replay counted" } }
        val log = AprsReachLog()
        // Two hours, two stations: the farthest is kept, aircraft do not count.
        log.heard(p("N1CALL", 20.0), me, t); log.heard(p("N2CALL", 40.0), me, t + 60_000); log.heard(p("N1CALL", 20.0), me, t + 120_000); log.heard(p("N4BAL", 300.0, 'O'), me, t + 180_000)
        log.hours.single().let { check(it.stations == 2 && it.call == "N2CALL" && it.km in 39.5..40.5) { it } }
        // Nothing is called unusual before enough hours on enough days are known.
        check(log.usual(false, t + 2 * d, me.first, me.second).let { it.km == null && it.hours == 1 }); log.heard(p("N3CALL", 200.0), me, t + h); check(log.rare.isEmpty() && log.news() == null)
        log.clear()
        for (day in 0 until 6) for (hour in 8 until 14) log.heard(p("N2CALL", 30.0 + hour), me, t + day * d + hour * h)
        val now = t + 7 * d + 10 * h
        log.usual(false, now, me.first, me.second).let { check(it.hours == 36 && it.days == 6 && it.km!! in 42.0..44.0) { it } }
        // Somewhere else nothing is known, and an old month does not count.
        check(log.usual(false, now, 46.0, 25.0).hours == 0 && log.usual(false, now + 60 * d, me.first, me.second).hours == 0)
        log.heard(p("N5CALL", 60.0), me, now); check(log.news() == null) { "A little farther is not unusual" }
        log.heard(p("N6DX", 180.0), me, now + 60_000); log.news()!!.let { check(it.call == "N6DX" && !it.tx && it.km in 178.0..182.0 && it.usual in 42.0..44.0) { it } }; check(log.news() == null)
        // The same opening is announced once; a much longer link or another evening again.
        log.heard(p("N7DX", 190.0), me, now + 2 * h); check(log.news() == null); log.heard(p("N8DX", 260.0), me, now + 3 * h); check(log.news()?.call == "N8DX"); log.heard(p("N6DX", 180.0), me, now + 10 * h); check(log.news()?.call == "N6DX")
        // The opening itself does not become the normal within the same day.
        check(log.usual(false, now + 10 * h, me.first, me.second).km!! < 44)
        // Farthest per day, and the middle value of the hours that have receptions.
        log.byDay(false, now, 8, utc).let { check(it.size == 8 && it[7].km!! > 250 && it[6].km == null && it[5].km!! in 42.0..44.0) { it } }
        log.byHour(false, now + 11 * h, utc).let { check(it.size == 24 && it[8]!! in 37.5..38.5 && it[3] == null) { it } }

        // Own packets: who heard them gives the hours of the other direction.
        val x = AprsReachLog(); val proof = AprsProof(); val info = AprsProtocol.beacon(45.0, 25.0, '/', '>', "")
        fun fire(at: Long, gate: String) { proof.sent(true, "N0CALL", info, at, true); x.put(proof.last(true)!!); proof.server(AprsProtocol.parse("N0CALL>APZRIO,qAR,$gate:$info")!!, at + 1000); x.put(proof.last(true)!!) }
        for (day in 0 until 6) for (hour in 8 until 14) fire(t + day * d + hour * h, "N1GATE"); x.seen(p("N1GATE", 25.0), t)
        check(x.usual(true, now, me.first, me.second).let { it.hours == 36 && it.km!! in 24.0..26.0 }); fire(now, "N9GATE"); x.reached(now + 60_000); check(x.news() == null) { "Distance not known yet" }
        x.seen(p("N9GATE", 150.0), now + 20 * 60_000); x.reached(now + 20 * 60_000); x.news()!!.let { check(it.tx && it.call == "N9GATE") { it } }; x.reached(now + 21 * 60_000); check(x.news() == null)

        val back = AprsReachLog().apply { read(log.write()) }; check(back.hours == log.hours && back.rare == log.rare)
        // A log written before the history existed is still read.
        check(AprsReachLog().apply { read("""{"schema":1,"sent":[],"heard":[["N1CALL",3,$t,20.0,$t,0,45.1,25.0,0]]}""") }.let { it.heard.size == 1 && it.hours.isEmpty() })
        back.prune(now + 400 * d); check(back.hours.isEmpty() && back.rare.isEmpty())
        repeat(3000) { log.heard(p("N1CALL", 20.0), me, now + d + it * h) }; check(log.hours.size <= AprsReachLog.HOURS)
        println("PASS: APRS propagation history")
    }
}
