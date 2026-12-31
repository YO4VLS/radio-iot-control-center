package ro.radioiot.control

object AprsRouteV721Test {
    @JvmStatic fun main(args: Array<String>) {
        fun step(now: Int, to: Int, station: Boolean = true, publish: Boolean = true, tx: Boolean = false, pass: Boolean = true) = AprsRoute.next(now, to, station, publish, tx, pass)
        // To the station: asked once, then by itself; never without the permission.
        check(step(0, 1) == AprsRoute.Step.ASK_TX && step(0, 1, tx = true) == AprsRoute.Step.MOVE && step(0, 1, publish = false) == AprsRoute.Step.MOVE && step(0, 1, station = false) == AprsRoute.Step.STATION && step(1, 1) == AprsRoute.Step.STAY)
        for (now in 0..2) for (to in 1..2) if (now != to) check(step(now, to, pass = false) == AprsRoute.Step.ASK_TX)
        // Back to the internet: nothing is asked while the passcode is known.
        check(step(1, 0) == AprsRoute.Step.MOVE && step(1, 0, pass = false) == AprsRoute.Step.PASSCODE && step(1, 0, publish = false, pass = false) == AprsRoute.Step.MOVE && step(1, 0, station = false) == AprsRoute.Step.MOVE)
        // The permission holds for the same station, path and interval only.
        val rf = TrackerRf(Tnc(TncKind.TCP, "127.0.0.1", 8001, "TNC"), listOf("WIDE1-1")); val c = TrackerConfig("N0CALL-9", "", 0, "", "", 5, "/>", "Test", true, false, rf); val a = AprsRoute.allowed(c)
        check(a == AprsRoute.allowed(c.copy(net = true, pass = "1", host = "x")) && AprsRoute.allowed(c.copy(rf = null)).isEmpty())
        for (o in listOf(c.copy(minutes = 2), c.copy(call = "N0CALL-7"), c.copy(rf = rf.copy(path = listOf("WIDE2-1"))), c.copy(rf = rf.copy(tnc = rf.tnc.copy(target = "127.0.0.2"))))) check(AprsRoute.allowed(o) != a)
        val now = 1_800_000_000_000; val two = now - 120_000
        check(AprsRoute.sent(0, 0, now) == "" && AprsRoute.sent(two, 0, now) == "trimis spre internet acum 2 min" && AprsRoute.sent(0, two, now) == "predat stației acum 2 min") { AprsRoute.sent(two, 0, now) }
        check(AprsRoute.sent(two, two, now) == "trimis spre internet și predat stației acum 2 min" && AprsRoute.sent(two, now - 300_000, now) == "trimis spre internet acum 2 min · predat stației acum 5 min")
        check(listOf(0, 1, 2).map(AprsRoute::title).toSet().size == 3 && AprsRoute.of(true, true) == 2 && AprsRoute.of(true, false) == 1 && AprsRoute.of(false, true) == 0)
        // Going back and forth sends no extra position.
        val old = BeaconSchedule(5, false); check(old.due(0, null, null)); old.sent(0, null); val back = BeaconSchedule(5, false).follow(old); check(!back.due(60_000, null, null) && back.due(300_000, null, null)); check(BeaconSchedule(5, false).follow(null).due(0, null, null))
        // The choice shown on the card decides: "only the phone" never looks for a station, whatever the older setting still says.
        for (way in 0..2) check(AprsRoute.agreed(0, way) == AprsRoute.NET) { "Phone chosen, way $way" }
        for (use in 1..2) check(AprsRoute.agreed(use, 0) == AprsRoute.RADIO && AprsRoute.agreed(use, 1) == AprsRoute.RADIO && AprsRoute.agreed(use, 2) == AprsRoute.BOTH)
        for (way in 0..2) check(AprsRoute.agreed(3, way) == way)
        println("PASS: APRS route change")
    }
}
