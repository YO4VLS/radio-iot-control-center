package ro.radioiot.control

import java.util.TimeZone

/** Home and road, the nearest repeaters and the words of the "Unde sunt" card. */
object HomeRoadV61Test {
    private fun check(name: String, ok: Boolean) { if (!ok) throw AssertionError(name); println("PASS: $name") }
    @JvmStatic fun main(args: Array<String>) {
        val o = OwnPlace; val home = HamMath.locator(45.0, 25.0, 4); val (hy, hx) = HamMath.center(home); fun north(km: Double) = hy + km / 111.2
        check("home is kept nearby", o.choose(north(.8), hx, home, false, "KN00AA") == home); check("away the phone is followed", o.choose(north(3.0), hx, home, false, home) == HamMath.locator(north(3.0), hx))
        check("no swinging at the edge", o.choose(north(1.3), hx, home, false, home) == home && o.choose(north(1.3), hx, home, false, "KN00AA") != home)
        check("on the road home is ignored", o.choose(hy, hx, home, true, home) == HamMath.locator(hy, hx)); check("no home", o.choose(hy, hx, "", false, "") == HamMath.locator(hy, hx))
        val six = home.take(6); val (sy, sx) = HamMath.center(six); check("a coarse home reaches farther", o.choose(sy + 4 / 111.2, sx, six, false, "") == six)
        check("a large square is not a home", !o.validHome("KN35") && o.validHome(six) && o.validHome(home) && !o.validHome("XX99ZZ"))
        check("modes", o.modeOf(true, false, home, "X") == PlaceMode.AUTO && o.modeOf(true, true, home, "X") == PlaceMode.ROAD && o.modeOf(true, false, "", "X") == PlaceMode.ROAD && o.modeOf(false, false, home, home) == PlaceMode.HOME && o.modeOf(false, false, home, "KN35AA") == PlaceMode.TYPED)
        fun rep(call: String, km: Double, emission: String = "16K0F3E", tone: String = "", works: Boolean? = null, beacon: Boolean = false, tx: Long = 439_000_000) = Repeater(call, "", tx, tx - 7_600_000, north(km), hx, emission, "2030-01-01", beacon, tone = tone, works = works)
        val at = hy to hx; val l = listOf(rep("FAR", 90.0), rep("NEAR", 10.0), rep("STOPPED", 5.0, works = false), rep("BEACON", 6.0, beacon = true), rep("APRS", 7.0, tx = 144_800_000), rep("ABROAD", 900.0), rep("MID", 40.0, tone = "103.5"))
        check("nearest first, only usable ones", Repeater.near(l, at, 5).map { it.call } == listOf("NEAR", "MID", "FAR")); check("count is respected", Repeater.near(l, at, 1).map { it.call } == listOf("NEAR")); check("nothing far away is offered", Repeater.near(l, 40.71 to -74.0, 5).isEmpty())
        check("moving changes the order", Repeater.near(l, north(85.0) to hx, 1).first().call == "FAR")
        val line = l[1].nearLine(at, "2026-12-27"); check("distance, shift and missing tone: $line", "10 km spre N" in line && "ecart −7,6 MHz" in line && "tonul nu este în listă" in line); check("known tone", l.last().nearLine(at, "2026-12-27").let { "ton 103,5" in it && "nu este în listă" !in it })
        val w = WhereText; check("titles", listOf(Qth("Acasă", home)).let { q -> w.title(home, PlaceMode.AUTO, q) == "$home • Acasă" && w.title("KN35AA", PlaceMode.AUTO, q) == "KN35AA • Pe drum" && w.title("KN35AA", PlaceMode.ROAD, emptyList()) == "KN35AA" && w.title("KN35AA", PlaceMode.TYPED, q) == "KN35AA • pus manual" })
        check("height says what it is", w.height(81.6, true) == "Altitudine 82 m" && "GPS" in w.height(81.6, false)!! && w.height(null, true) == null)
        // Bucharest, 27 December: sunrise about 07:50 and sunset about 16:41, local time.
        val z = TimeZone.getTimeZone("Europe/Bucharest"); val noon = java.time.Instant.parse("2026-12-27T10:00:00Z").toEpochMilli(); val sun = w.sun(noon, 44.43, 26.10, z)
        check("sun in Bucharest: $sun", Regex("Apus 16:(39|4[0-3]) • Răsărit 07:(4[89]|5[0-2])").matches(sun)); check("polar night", "nu răsare" in w.sun(noon, 78.0, 15.0, z)); check("polar day", "nu apune" in w.sun(java.time.Instant.parse("2026-06-21T10:00:00Z").toEpochMilli(), 78.0, 15.0, z))
        println("HomeRoadV61Test PASS")
    }
}
