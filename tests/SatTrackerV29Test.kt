package ro.radioiot.control

import kotlin.math.abs

/** v0.29: linked transponder tuning, automatic orbital list and the radio APRS tracker rules. */
object SatTrackerV29Test {
    private fun check(name: String, ok: Boolean) { require(ok) { "FAIL: $name" }; println("PASS: $name") }
    private fun fails(f: () -> Unit) = runCatching(f).isFailure

    /** Frequency that a transponder sends down for a signal at [up], independent of the class under test. */
    private fun retransmit(up: Long, downLow: Long, upLow: Long, upHigh: Long, inverting: Boolean) = if (inverting) downLow + (upHigh - up) else downLow + (up - upLow)

    @JvmStatic fun main(args: Array<String>) {
        val rs = LinearBand.known(44909)!!
        check("RS-44 centre maps to centre, edges are crossed", rs.up(435_640_000) == 145_965_000L && rs.up(435_610_000) == 145_995_000L && rs.up(435_670_000) == 145_935_000L)
        for (id in listOf(44909, 39444, 7530, 24278, 43803)) { val b = LinearBand.known(id)!!; val o = TxModulator.occupied(b.uplink)
            for (d in b.dial step 1300) { require(retransmit(b.up(d), b.downLow, b.upLow, b.upHigh, true) == d) { "FAIL: $id at $d" }; require(b.holds(b.up(d), o)) { "FAIL: $id leaves the passband at $d" }; require(HamBands.refusal(b.up(d) + o.first, b.up(d) + o.last) == null) { "FAIL: $id uplink outside amateur bands" } } }
        check("Known transponders: exact round trip, whole channel inside, amateur uplink", LinearBand.known(25544) == null)
        val a = LinearBand(29_400_000, 29_500_000, 145_850_000, 145_950_000, false)
        check("Non-inverting transponder keeps direction and sideband", a.up(29_450_000) == 145_900_000L && a.up(29_451_000) - a.up(29_450_000) == 1000L && a.uplink == TxModulation.USB && rs.uplink == TxModulation.LSB)
        // A voice tone of 1 kHz: LSB on the uplink must come down as USB, 1 kHz above the dial.
        check("LSB uplink returns as USB", retransmit(rs.up(435_640_000) - 1000, rs.downLow, rs.upLow, rs.upHigh, true) == 435_641_000L)
        val t = rs.copy(trim = -350); check("Uplink trim is applied and stored", t.up(435_640_000) == 145_964_650L && LinearBand.parse(t.store()) == t && t.holds(t.up(t.dial.first), TxModulator.occupied(t.uplink)))
        check("Damaged or impossible passbands refused", LinearBand.parse("1,2,3") == null && LinearBand.parse(null) == null && LinearBand.parse("435670000,435610000,145935000,145995000,1,0") == null && rs.copy(upHigh = 146_100_000).refusal() != null && rs.copy(trim = 30_000).refusal() != null)

        check("SatNOGS entries: AO-7 mode A, single channel, wrong JO-97 CW flag", LinearBand.listed(7530, 29_400_000, 29_500_000, 145_850_000, 145_950_000, false) == a && LinearBand.listed(25544, 145_800_000, 0, 145_990_000, 0, false) == null && LinearBand.listed(43803, 145_855_000, 145_875_000, 435_100_000, 435_120_000, false) == LinearBand.known(43803))
        // Doppler on both directions: the satellite must hear the linked uplink and the operator must hear the dial.
        val o = OrbitData.parse("ISS (ZARYA)\n1 25544U 98067A   08264.51782528 -.00002182  00000-0 -11606-4 0  2927\n2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537").single(); val s = Sgp4(o)
        val p = SatMath.passes(s, o.epochMs, 24, 45.0, 25.0).maxBy { it.maxElevation }; val track = SatTrack("T", 145_800_000, s, 45.0, 25.0, rs); val at = p.start + 60_000; val dial = 435_655_000L
        val d = track.receive(at, dial); check("Receiver is corrected across the whole passband: %.0f Hz".format(d), d > 5000 && track.receive(at, rs.downLow) > 5000 && track.receive(at, 435_400_000) == 0.0 && track.receive(p.start - 600_000, dial) == 0.0)
        val up = rs.up(dial); val sent = up + track.transmit(at, up); val v = SatMath.doppler(s, at, 45.0, 25.0, 1_000_000_000) / 1e9; check("Satellite hears the linked uplink", abs(sent * (1 + v) - up) < 1)

        // Orbital list.
        val h = 3_600_000L; val now = 1_800_000_000_000L
        check("Missing list is fetched at once, failures wait two hours", OrbitRefresh.due(now, true, 0, 0) && !OrbitRefresh.due(now, true, 0, now - h) && OrbitRefresh.due(now, true, 0, now - 2 * h))
        check("Existing list is refreshed once a day", !OrbitRefresh.due(now, false, now - 23 * h, now - 23 * h) && OrbitRefresh.due(now, false, now - 24 * h, now - 24 * h) && OrbitRefresh.due(now, false, now + h, now + h))
        val fresh = o.copy(epochMs = now - h); val mine = o.copy(id = 99001, name = "MINE", epochMs = now - 5 * 24 * h); val gone = o.copy(id = 99002, name = "GONE", epochMs = now - 90 * 24 * h)
        val m = OrbitRefresh.merge(listOf(o.copy(epochMs = now - 48 * h), mine, gone), listOf(fresh), now); check("Download keeps recent imported satellites", m.map { it.id }.sorted() == listOf(25544, 99001) && m.first { it.id == 25544 }.epochMs == fresh.epochMs)
        check("Newer stored elements survive an older download", OrbitRefresh.merge(listOf(fresh), listOf(o.copy(epochMs = now - 48 * h)), now).single().epochMs == fresh.epochMs)
        check("Old or coarse positions do not set the locator", StationLocator.usable(now - h, 50f, now) && !StationLocator.usable(now - 13 * h, 50f, now) && !StationLocator.usable(now, 9000f, now) && !StationLocator.usable(now + h, 50f, now))

        // Radio tracker.
        val tnc = Tnc(TncKind.BLE, "02:00:00:00:00:01", 0, "Test\tTNC"); check("TNC is stored and restored", Tnc.parse(tnc.store()) == tnc.copy(name = "Test TNC") && Tnc.parse("BLE\tx\t0\ty") == null && Tnc.parse(null) == null && fails { Tnc(TncKind.TCP, "a b", 8001, "x").validate() })
        check("TNC address never enters a backup", !AppBackup.allowed("tncAddress") && AppBackup.allowed("satLin:44909"))
        val rf = TrackerRf(tnc, AprsPath.parse("wide1-1, WIDE2-1")); val c = TrackerConfig("N0CALL-9", "", 0, "", "", 5, "/>", "Test", true, true, rf)
        c.validate(); check("Radio tracker needs no internet settings", rf.path == listOf("WIDE1-1", "WIDE2-1") && fails { c.copy(rf = null).validate() })
        check("Radio tracker refuses bad paths and a missing callsign", fails { c.copy(call = "").validate() } && fails { c.copy(rf = rf.copy(path = listOf("WIDE2-2", "WIDE2-2"))).validate() } && fails { c.copy(rf = rf.copy(path = listOf("ARISS", "WIDE2-1"))).validate() } && AprsPath.refusal(listOf("ARISS")) == null && AprsPath.refusal(emptyList()) == null)
        check("Fixed station: ten minutes at least", fails { c.copy(rf = rf.copy(fixed = true)).validate() } && runCatching { c.copy(minutes = 10, rf = rf.copy(fixed = true)).validate() }.isSuccess)
        fun heard(path: String) = AprsPath.digipeater(AprsPacket("N0CALL-9", "APZRIO", path.split(','), "!x"))
        check("Only a repeated packet proves transmission", heard("WIDE1-1,WIDE2-1") == null && heard("N1DIG*,WIDE1*,WIDE2-1") == "N1DIG" && heard("WIDE1*,WIDE2-1") == "WIDE1")
        val b = BeaconSchedule(5, false); check("First beacon is due after the start", b.due(1000, null, null)); b.sent(1000, null)
        b.connected(30_000); check("Reconnecting sends nothing by itself", !b.due(31_000, null, null) && !b.due(200_000, null, null) && b.due(301_000, null, null))
        b.connected(400_000); check("An overdue beacon waits a minute after reconnecting", !b.due(401_000, null, null) && b.due(460_000, null, null))
    }
}
