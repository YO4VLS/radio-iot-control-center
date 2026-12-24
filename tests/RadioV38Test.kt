package ro.radioiot.control

object RadioV38Test {
    private fun yes(ok: Boolean, what: String) { if (!ok) throw AssertionError(what) }
    @JvmStatic fun main(args: Array<String>) {
        // One callsign for every module, each keeping its own station number.
        yes(Station.withBase("N0CALL-9", "n1call") == "N1CALL-9" && Station.withBase("", "N1CALL") == "N1CALL" && Station.withBase("N0CALL", "N1CALL-7") == "N1CALL" && Station.withBase("N0CALL-9", "") == "", "callsign")

        // A beacon names the one thing that is missing, in the order in which it can be solved.
        fun need(call: Boolean = true, rf: Boolean = true, linked: Boolean = true, send: Boolean = true, rx: Boolean = false, pos: Boolean = true, tx: Boolean = true) = BeaconNeed.of(call, rf, linked, send, rx, pos, tx)
        yes(need() == null && need(rf = false, tx = false) == null, "ready")
        yes(need(call = false, linked = false) == BeaconNeed.CALL && need(linked = false, tx = false) == BeaconNeed.RADIO && need(rf = false, linked = false) == BeaconNeed.INTERNET, "link")
        yes(need(send = false) == BeaconNeed.RECEIVE_ONLY && need(rf = false, send = false, rx = true) == BeaconNeed.PASSCODE && need(rf = false, send = false) == BeaconNeed.CHECKING, "send")
        yes(need(pos = false, tx = false) == BeaconNeed.POSITION && need(tx = false) == BeaconNeed.ALLOW, "transmit permission is never assumed")

        // Every path offered is accepted for automatic beacons and recognised again.
        for (p in PathChoice.all) { val l = AprsPath.parse(p.path); yes(AprsPath.refusal(l) == null, "path ${p.path}"); yes(PathChoice.of(l.joinToString(",")) == p, "path found ${p.path}") }
        yes(PathChoice.title(" wide1-1 , wide2-1 ").startsWith("Mobil") && PathChoice.title("YO0ABC-1") == "YO0ABC-1" && PathChoice.title("").startsWith("Direct"), "path title")

        // The radio of the owner announces itself as walkie-talkie; the service is a second sign.
        yes(KissText.likely("walkie-talkie", emptyList()) && KissText.likely(null, listOf("0000ffe0-0000-1000-8000-00805f9b34fb")) && !KissText.likely("Căști", emptyList()) && !KissText.likely(null, emptyList()), "likely radio")
        yes("Conectează stația Radtel" in KissText.tcp("127.0.0.1", 14580, "failed to connect: ECONNREFUSED (Connection refused)") && "8001" in KissText.tcp("192.0.2.4", 9000, "ECONNREFUSED") && "IP" in KissText.tcp("192.0.2.4", 8001, "failed after 5000ms"), "tcp text")
        yes("133" in KissText.gatt(133) && "raza" in KissText.gatt(8), "gatt text")

        // Moving the band: 145 MHz to 121 MHz lies outside a 2.4 MHz capture.
        val c = SdrTuning.center(145_000_000, 2_400_000, true)
        yes(c == 144_700_000L && SdrTuning.inBand(145_000_000, c, 2_400_000) && !SdrTuning.inBand(121_000_000, c, 2_400_000), "band")
        yes(SdrTuning.center(121_000_000, 2_400_000, false) == 121_000_000L && 5_900_000_000L in SdrTuning.limits("hack") && 5_900_000_000L !in SdrTuning.limits("rtl-native") && 500_000L !in SdrTuning.limits("hack"), "limits")
        for (rate in listOf(250_000, 1_024_000, 2_400_000, 20_000_000)) yes(SdrTuning.inBand(100_000_000, SdrTuning.center(100_000_000, rate, true), rate), "own centre $rate")

        // Ten megahertz are exactly ten; a small move keeps the station; an uneven move lands on the channel raster.
        yes(SdrTuning.follow(145_000_000, 144_700_000, 154_700_000, 2_400_000, 12_500) == 155_000_000L && SdrTuning.follow(145_000_000, 144_700_000, 145_200_000, 2_400_000, 12_500) == 145_000_000L, "follow")
        yes(SdrTuning.follow(98_500_000, 98_500_000, 118_500_000, 250_000, 12_500) == 118_500_000L && SdrTuning.follow(145_000_000, 144_700_000, 121_003_100, 2_400_000, 12_500) % 12_500 == 0L, "follow raster")
        // Deleting one note leaves the others, in the problem list and in the event log.
        val p = AppLog.Problem(AppLog.MINE, "SDR: prima notă", "2026-01-01 10:00:00.000", 1)
        val problems = listOf("2026-01-01 10:00:00.000 | ${AppLog.MINE} | SDR: prima notă", "2026-01-01 10:01:00.000 | ${AppLog.MINE} | SDR: a doua notă", "2026-01-01 10:02:00.000 | SDR | SDR: prima notă")
        yes(AppLog.without(problems, p, false) == problems.drop(1), "note deleted")
        val events = listOf("2026-01-01 10:00:00.000 | ! ${AppLog.MINE} | SDR: prima notă", "2026-01-01 10:00:01.000 | NAV | SDR", "2026-01-01 10:01:00.000 | ! ${AppLog.MINE} | SDR: a doua notă")
        yes(AppLog.without(events, p, true) == events.drop(1), "event deleted")
        // Closing: only what really runs is named, a write in progress is warned about, alerts are not hidden.
        yes("recepția SDR și trackerul APRS" in AppExit.message(true, true, false, false) && "SDR" !in AppExit.message(false, false, false, false), "exit text")
        yes(AppExit.message(false, false, true, false).startsWith("Atenție") && "Alertele" in AppExit.message(false, false, false, true), "exit warnings")
        yes(AppExit.byButton(10_000, 12_000) && !AppExit.byButton(0, 12_000) && !AppExit.byButton(10_000, 60_000) && !AppExit.byButton(10_000, 9_000), "exit reason")
        println("PASS: one callsign, beacon needs, paths, radio search, SDR band shift and note deletion")
    }
}
