package ro.radioiot.control

object AprsSetupsV76Test {
    @JvmStatic fun main(args: Array<String>) {
        // What the owner writes: a name and the power set in the station.
        val a = AprsRig.of(" Nagoya\t771 ", "5")!!; val b = AprsRig.of("Diamond X30", "0,5")!!
        check(a.label == "Nagoya 771 · 5 W" && b.label == "Diamond X30 · 0,5 W") { a.label + b.label }
        for ((n, w) in listOf("" to "5", "X30" to "", "X30" to "0", "X30" to "-1", "X30" to "NaN", "X30" to "5000")) check(AprsRig.of(n, w) == null) { "$n $w" }
        check(AprsRig.parse(AprsRig.format(listOf(a, b))) == listOf(a, b) && AprsRig.parse("x").isEmpty())

        val t = 1_800_000_000_000L; val m = 60_000L
        fun shot(minute: Long, rig: AprsRig?, ok: Boolean, lat: Double = 45.0, watched: Boolean = true) = AprsShot(t + minute * m, lat, 25.0, watched, if (ok) "N1GATE" else "", if (ok) "N1GATE" else "", 0, false, rig?.label.orEmpty())
        // Alternating from the same place: neighbours make pairs.
        val even = (0L until 20).map { shot(it * 3, if (it % 2 == 0L) a else b, it % 2 == 0L) }
        AprsRig.compare(even, a.label, b.label).let { check(it.pairs == 10 && it.onlyA == 10 && it.onlyB == 0 && it.p < .01 && it.winner == a.label) { it } }
        AprsRig.compare(even, b.label, a.label).let { check(it.onlyB == 10 && it.winner == a.label) }
        // Few pairs prove nothing, however one-sided.
        AprsRig.compare(even.take(8), a.label, b.label).let { check(it.pairs == 4 && it.winner == null) { it } }
        // Another place, another hour and unchecked packets are not compared: the famous hill does not win for the antenna.
        check(AprsRig.compare((0L until 20).map { shot(it * 3, if (it < 10) a else b, it < 10, if (it < 10) 45.0 else 45.1) }, a.label, b.label).pairs == 0)
        check(AprsRig.compare(listOf(shot(0, a, true), shot(200, b, false)), a.label, b.label).pairs == 0 && AprsRig.compare(listOf(shot(0, a, true), shot(3, b, false, watched = false)), a.label, b.label).pairs == 0)
        // Every packet is used once.
        check(AprsRig.compare(listOf(shot(0, a, true), shot(3, b, false), shot(6, a, true)), a.label, b.label).pairs == 1)
        // Exact two-sided binomial values.
        fun near(x: Double, y: Double) = Math.abs(x - y) < 1e-9
        check(near(AprsRig.chance(5, 0), .0625) && near(AprsRig.chance(6, 0), .03125) && near(AprsRig.chance(3, 3), 1.0) && near(AprsRig.chance(0, 0), 1.0) && near(AprsRig.chance(9, 1), 22 / 1024.0))
        // Wilson interval against the published value for 8 of 10: 49.0 to 94.3 percent, rounded outwards.
        AprsRig.range(8, 10).let { check(it.first == 49 && it.second == 95) { it } }; check(AprsRig.range(0, 5).first == 0 && AprsRig.range(5, 5).second == 100)

        // The log writes the setup of the moment of sending; a later change does not touch what was sent before.
        val log = AprsReachLog(); val proof = AprsProof(); val info = AprsProtocol.beacon(45.0, 25.0, '/', '>', "")
        proof.sent(true, "N0CALL", info, t, true); val s = proof.last(true)!!; log.put(s, a.label); proof.server(AprsProtocol.parse("N0CALL>APZRIO,qAR,N1GATE:$info")!!, t + 1000); log.put(s, b.label)
        check(log.shots.single().let { it.rig == a.label && it.confirmed }); check(AprsReachLog().apply { read(log.write()) }.shots == log.shots && a.label in log.csv(java.time.ZoneId.of("UTC")))
        // A file written before setups existed is still read.
        check(AprsReachLog().apply { read("""{"schema":1,"sent":[[$t,45.0,25.0,1,"N1GATE","N1GATE",0,0]]}""") }.shots.single().rig == "")
        log.rigs().single().let { check(it.rig == a.label && it.yes == 1 && it.all == 1 && it.direct == 1) }
        println("PASS: APRS antenna and power setups")
    }
}
