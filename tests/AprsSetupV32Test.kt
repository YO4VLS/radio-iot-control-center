package ro.radioiot.control

import java.util.TimeZone

/** v0.32: guided APRS setup and ISS passes on the APRS screen. */
object AprsSetupV32Test {
    private fun check(name: String, ok: Boolean) { require(ok) { "FAIL: $name" }; println("PASS: $name") }
    @JvmStatic fun main(args: Array<String>) {
        check("Callsign rules", listOf("", "N1CALL-9", "N0CALL", "nocall", "ABC", "123", "N1TOOLONG", "N1 A").all { AprsSetup.callProblem(it) != null } && listOf("N1CALL", " n1call ", "4X1A").all { AprsSetup.callProblem(it) == null })
        check("SSID is added only when chosen", AprsSetup.join("n1call", 9) == "N1CALL-9" && AprsSetup.join("N1CALL", 0) == "N1CALL")
        check("Comment limits", AprsSetup.commentProblem("a".repeat(43)) == null && AprsSetup.commentProblem("a".repeat(44)) != null && AprsSetup.commentProblem("sta\u021bie") != null && AprsSetup.commentProblem("a|b") != null)
        check("Position from locator or coordinates", AprsSetup.position("45.1234, 25.5") == (45.1234 to 25.5) && AprsSetup.position("-33.5 -70.25") == (-33.5 to -70.25) && AprsSetup.position("KN34ab")!!.first in 44.0..45.0 && listOf("KN34", "95.0, 25.0", "45.0", "x", "45.0, 190.5").all { AprsSetup.position(it) == null })
        for (p in AprsSetup.profiles.indices) { val s = AprsSetup("N1CALL-9", p, AprsSetup.symbol(p), "Test", 45.123 to 25.678); val path = AprsPath.parse(s.path)
            check("Profile $p gives a configuration that the tracker accepts, without transmission", AprsPath.refusal(path) == null && path.sumOf { if (it.startsWith("WIDE")) it.substringAfter('-').toInt() else 0 } <= (if (p == 1) 1 else 3) && (p < 3) == ("ARISS" !in path) && !AprsSymbols.name(s.symbol[0], s.symbol[1]).startsWith("Simbol"))
            TrackerConfig(s.call, "example.invalid", 14580, "-1", s.filter!!, s.interval, s.symbol, s.comment, false, false, if (s.internet) null else TrackerRf(Tnc(TncKind.TCP, "127.0.0.1", 8001, "TNC"), path, p == 1)).validate() }
        check("The server gets only a rounded region", AprsSetup("N1CALL", 2, "/>", "", 45.123 to 25.678).filter == "r/45.1/25.7/100" && AprsSetup("N1CALL", 2, "/>", "", null).filter == null)

        fun p(vararg path: String) = AprsPacket("N1CALL", "CQ", path.toList(), ">x")
        check("ISS repeat only with proof in the path", AprsIss.repeated(p("RS0ISS*")) && AprsIss.repeated(p("NA1SS-11*", "qAR", "N1IG")) && AprsIss.repeated(p("ARISS*")) && !AprsIss.repeated(p("ARISS")) && !AprsIss.repeated(p("RS0ISS", "WIDE2-1*")) && !AprsIss.repeated(p()))
        val o = OrbitData.parse("ISS (ZARYA)\n1 25544U 98067A   08264.51782528 -.00002182  00000-0 -11606-4 0  2927\n2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537").single(); val s = Sgp4(o); val z = TimeZone.getTimeZone("Europe/Bucharest")
        val pass = SatMath.passes(s, o.epochMs, 36, 45.0, 25.0, 20.0).first { it.start > o.epochMs }
        val early = AprsIss.live(s, pass.start + 30_000, 45.0, 25.0); val late = AprsIss.live(s, pass.end - 30_000, 45.0, 25.0); println(early); println(AprsIss.line(pass, o.epochMs, z))
        check("Doppler on 70 cm: higher when coming, lower when leaving", Regex("437,83\\d MHz \\(Doppler \\+\\d+,\\d kHz\\)").containsMatchIn(early) && Regex("437,81\\d MHz \\(Doppler -\\d+,\\d kHz\\)").containsMatchIn(late))
        check("Pass line", "maxim" in AprsIss.line(pass, o.epochMs, z) && AprsIss.line(pass, pass.top, z).startsWith("acum"))
    }
}
