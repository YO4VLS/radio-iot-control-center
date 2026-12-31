package ro.radioiot.control

object AprsReachV76Test {
    @JvmStatic fun main(args: Array<String>) {
        val t = 1_800_000_000_000L; val me = "N0CALL-9"; val info = AprsProtocol.beacon(45.0, 25.0, '/', '>', "Test"); val log = AprsReachLog(); val proof = AprsProof()
        fun fire(at: Long, path: String?, watched: Boolean = true) { proof.sent(true, me, info, at, watched); log.put(proof.last(true)!!); if (path != null) log.put(proof.server(AprsProtocol.parse("$me>APZRIO,$path:$info")!!, at + 2_000)!!) }
        fun beacon(call: String, lat: Double, lon: Double, path: List<String> = emptyList(), symbol: Char = '#') = AprsPacket(call, "APRS", path, AprsProtocol.beacon(lat, lon, '/', symbol, ""))
        fire(t, "WIDE1-1,qAR,N1GATE"); check(log.shots.size == 1) { "The answer opened a second line" }
        check(log.best() == null && log.unknown() == listOf("N1GATE")) { "Distance without a position" }
        // The position of the gateway may come later; the distance is then filled in.
        log.seen(beacon("N1GATE", 45.0, 26.0), t + 60_000); log.best()!!.let { check(it.call == "N1GATE" && it.km in 78.0..79.5) { it } }; check(log.unknown().isEmpty())
        // Through a digipeater the radio reached the digipeater, not the far gateway.
        check(!log.seen(beacon("N1DIG", 45.1, 25.0), t)) { "Position of a station that heard nothing" }; fire(t + 300_000, "N1DIG*,WIDE2-1,qAR,N2GATE"); log.seen(beacon("N1DIG", 45.1, 25.0), t); check(log.reach(log.shots.last())!!.let { it.call == "N1DIG" && it.km!! in 11.0..11.3 && !it.gateway })
        // A digipeater that hides its callsign: neither direct, nor a known distance.
        fire(t + 600_000, "WIDE1*,WIDE2-1,qAR,N1GATE"); check(log.reach(log.shots.last()) == null); proof.words(true, t + 603_000).let { check("direct" !in it && "necunoscut" in it) { it } }
        fire(t + 900_000, null); fire(t + 1_200_000, null, false); check(log.score(0) == 3 to 4) { log.score(0) }
        log.receivers().let { l -> check(l.map { it.call }.toSet() == setOf("N1GATE", "N1DIG") && l.first().km!! > 70) { l } }
        // Heard here: only packets that nobody repeated, with their own position.
        val own = 45.0 to 25.0
        check(!log.heard(beacon("N2CALL", 46.0, 25.0, listOf("N1DIG*")), own, t) && !log.heard(beacon("N2CALL", 46.0, 25.0), null, t) && !log.heard(AprsPacket("N2CALL", "APRS", emptyList(), ";OBIECT   *111111z4600.00N/02500.00E>"), own, t) && !log.heard(AprsPacket("N2CALL", "APRS", emptyList(), "}N3CALL>APRS:!4600.00N/02500.00E>"), own, t))
        check(log.heard(beacon("N2CALL", 46.0, 25.0, symbol = '>'), own, t) && log.heard(beacon("N2CALL", 45.5, 25.0, symbol = '>'), own, t + 1)); log.heard.getValue("N2CALL").let { check(it.count == 2 && it.km in 110.0..112.0 && it.last == t + 1) { it } }
        // Balloons and aircraft are kept, but they are not a record of the ground path; a broken position is refused.
        log.heard(beacon("N4BAL", 48.0, 25.0, symbol = 'O'), own, t); check(log.farthest()!!.first == "N2CALL"); check(!log.heard(beacon("N5BAD", -45.0, 25.0), own, t))
        // The file brings everything back; a damaged entry is skipped, old ones leave.
        val back = AprsReachLog().apply { read(log.write()) }; check(back.shots.size == 5 && back.score(0) == 3 to 4 && back.best() == log.best() && back.heard == log.heard && back.reach(back.shots[2]) == null) { back.write() }
        back.prune(t + 400L * 86_400_000); check(back.shots.isEmpty() && back.heard.isEmpty())
        log.csv(java.time.ZoneId.of("UTC")).let { check(it.lines().count { l -> l.isNotBlank() } == 1 + 5 + 2 && "N1GATE" in it && "neconfirmat" in it) { it } }
        repeat(1200) { fire(t + 10_000_000L + it * 1000, null) }; check(log.shots.size <= AprsReachLog.SHOTS)
        println("PASS: APRS reach log")
    }
}
