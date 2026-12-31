package ro.radioiot.control

import kotlin.math.abs

object AprsCoverV76Test {
    @JvmStatic fun main(args: Array<String>) {
        val t = 1_800_000_000_000L; fun shot(i: Int, lat: Double, lon: Double, gate: String = "", watched: Boolean = true, rig: String = "", first: String = gate) = AprsShot(t + i * 60_000L, lat, lon, watched, gate, first, rig = rig)
        // Squares are as wide as they are high, at any latitude, and hold the point they were made for.
        for (lat in listOf(-60.0, -.2, 0.1, 44.43, 69.0)) for (size in AprsCover.sizes) { val l = AprsReachLog(); l.shots += shot(0, lat, 26.1, "N1GATE"); val a = AprsCover.areas(l, size).single(); check(a.has(lat, 26.1)) { "$lat $size $a" }
            val m = (a.south + a.north) / 2; val high = AprsProtocol.distance(a.south, a.west, a.north, a.west); val wide = AprsProtocol.distance(m, a.west, m, a.east); check(abs(high - size) < size * .01 && abs(wide - size) < size * .02) { "$lat $size $high $wide" } }
        val log = AprsReachLog(); val y = 45.0; val x = 25.0
        // Heard, heard by a digipeater only, sometimes, silent, too few; an unchecked one says nothing.
        log.shots += shot(1, y, x, "N1GATE"); log.shots += shot(2, y + .1, x, first = "N1DIG")
        log.shots += shot(3, y + .2, x, "N1GATE"); for (i in 4..6) log.shots += shot(i, y + .2, x)
        for (i in 7..9) log.shots += shot(i, y + .3, x); for (i in 10..11) log.shots += shot(i, y + .4, x); log.shots += shot(12, y + .5, x, watched = false)
        val a = AprsCover.areas(log, 1.0); fun at(d: Double) = a.firstOrNull { it.has(y + d, x) }
        check(at(.0)!!.level == AprsArea.Level.HEARD && at(.1)!!.let { it.level == AprsArea.Level.HEARD && it.calls == listOf("N1DIG") } && at(.2)!!.level == AprsArea.Level.SOMETIMES && at(.3)!!.level == AprsArea.Level.SILENT && at(.4)!!.level == AprsArea.Level.FEW && at(.5) == null) { a }
        // Distance of the farthest receiver, once its position is known.
        log.seen(AprsPacket("N1GATE", "APRS", emptyList(), AprsProtocol.beacon(45.0, 26.0, '/', '&', "")), t); AprsCover.areas(log, 1.0).first { it.has(y, x) }.let { check(it.far == "N1GATE" && it.km!! in 78.0..79.5) { it } }
        // One antenna at a time.
        val rigs = AprsReachLog(); rigs.shots += shot(1, y, x, "N1GATE", rig = "A"); rigs.shots += shot(2, y, x, rig = "B"); check(AprsCover.areas(rigs, 1.0).single().let { it.yes == 1 && it.all == 2 } && AprsCover.areas(rigs, 1.0, "B").single().let { it.yes == 0 && it.all == 1 })
        // Beyond the list, old places stay on the map with their numbers, also after the file is read again; they leave after a year.
        val proof = AprsProof(); val old = AprsReachLog(); val me = "N0CALL-9"; val info = AprsProtocol.beacon(y, x, '/', '>', "Test"); val far = AprsProtocol.beacon(y + 1, x, '/', '>', "Test")
        for (i in 0 until AprsReachLog.SHOTS + 200) { val v = if (i < 200) info else far; val s = t + i * 1000_000L; proof.sent(true, me, v, s, true); old.put(proof.last(true)!!, "A"); if (i % 2 == 0) old.put(proof.server(AprsProtocol.parse("$me>APZRIO,qAR,N1GATE:$v")!!, s + 2_000)!!, "A") }
        check(old.shots.size == AprsReachLog.SHOTS && old.past.size == 1)
        for (l in listOf(old, AprsReachLog().apply { read(old.write()) })) for (size in AprsCover.sizes) { val all = AprsCover.areas(l, size, "A"); check(all.sumOf { it.all } == AprsReachLog.SHOTS + 200 && all.sumOf { it.yes } == AprsReachLog.SHOTS / 2 + 100 && all.size == 2) { "$size $all" }; check(all.minByOrNull { it.south }!!.calls == listOf("N1GATE")) }
        old.prune(t + 400L * 86_400_000 + 1_200_000_000_000L); check(old.past.isEmpty() && AprsCover.areas(old, 1.0).isEmpty())
        println("PASS: APRS coverage map")
    }
}
