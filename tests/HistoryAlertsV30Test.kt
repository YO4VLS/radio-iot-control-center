package ro.radioiot.control

import java.util.TimeZone
import kotlin.math.abs

/** v0.30: APRS history kept between sessions, symbols and satellite pass alerts. */
object HistoryAlertsV30Test {
    private fun check(name: String, ok: Boolean) { require(ok) { "FAIL: $name" }; println("PASS: $name") }
    private fun at(lat: Double, lon: Double) = AprsProtocol.beacon(lat, lon, '/', '>', "Test")

    @JvmStatic fun main(args: Array<String>) {
        val h = 3_600_000L; val t0 = 1_800_000_000_000L; val me = "N0CALL-9"; val b = AprsBook()
        fun p(info: String, from: String = "N1CALL", path: List<String> = listOf("N1DIG*", "WIDE1*")) = AprsPacket(from, "APRS", path, info)
        val a1 = p(at(45.0, 25.0)); val a2 = p(at(45.1, 25.1)); val a3 = p(at(45.2, 25.2))
        b.add(a1, true, t0, me); b.add(a2, true, t0 + 60_000, me); b.add(a3, true, t0 + 120_000, me)
        val once = b.write(); listOf(a1 to 0L, a2 to 60_000L, a3 to 120_000L).forEach { (x, d) -> b.add(x, true, t0 + d, me) }
        check("Packets seen by both tracker and screen count once", b.write() == once && b.trails.getValue("N1CALL").size == 3)
        b.add(p(at(46.0, 26.0)), true, t0 + 5 * h, me); check("A long silence breaks the line and keeps the old track", b.trails.getValue("N1CALL").map { it.start } == listOf(false, false, false, true))
        b.add(p(">Status only"), false, t0 + 5 * h + 1000, me); val st = b.stations.getValue("N1CALL"); check("Status keeps the last position and its time", st.source == "IS" && abs(st.position!!.lat - 46.0) < 1e-3 && st.positionAt == t0 + 5 * h)

        val out = AprsPacket(me, "APZRIO", listOf("WIDE1-1"), AprsProtocol.message("N1CALL", "Salut", "77"))
        b.outgoing["77"] = AprsOutgoing(out, "N1CALL", "77", true, "Predat conexiunii; ACK așteptat", 2, t0)
        b.add(p(AprsProtocol.message(me, "Hello \"73\"", "12")), true, t0 + 1, me); b.add(p(AprsProtocol.message(me, "Hello again", "12")), true, t0 + 2, me); b.add(p(AprsProtocol.message("N0CALL-7", "Not mine", "13")), true, t0 + 3, me)
        check("Only messages for the own callsign, repeats once", b.incoming.size == 1 && b.incoming.values.single().text == "Hello again")
        require(b.move(45.0, 25.0, 10f, t0)); check("Own track ignores jitter and poor fixes", !b.move(45.0001, 25.0, 10f, t0 + 1000) && !b.move(46.0, 25.0, 80f, t0 + 2000) && b.move(45.01, 25.0, 10f, t0 + 3000) && b.own.size == 2)

        val c = AprsBook(); c.read(b.write()); check("History survives storage unchanged", c.write() == b.write() && c.stations == b.stations && c.incoming == b.incoming && c.own.size == 2 && c.outgoing.getValue("77").let { it.attempts == 2 && it.open && it.packet == out })
        c.add(p(AprsProtocol.ack(me, "77")), true, t0 + 6 * h, me); check("ACK received after a restart confirms the old message", !c.outgoing.getValue("77").open)
        check("Damaged history is refused, content is not mixed", runCatching { AprsBook().read("{broken") }.isFailure && runCatching { AprsBook().read("{\"schema\":9}") }.isFailure)
        c.prune(t0 + 8 * 24 * h); check("Stations expire after 7 days, messages after 30", c.stations.isEmpty() && c.trails.isEmpty() && c.own.isEmpty() && c.incoming.size == 1); c.prune(t0 + 31 * 24 * h); check("Old messages expire", c.incoming.isEmpty() && c.outgoing.isEmpty())
        val big = AprsBook(); for (i in 0 until 260) for (k in 0 until 60) big.add(p(at(40 + i * .02 + k * .001, 20.0 + k * .001), "N${i % 10}T" + ('A' + i / 10 % 26) + ('A' + i / 260)), false, t0 + i * 60_000 + k * 1000, me)
        val text = big.write(); val s = System.nanoTime(); AprsBook().read(text); val ms = (System.nanoTime() - s) / 1_000_000; check("Full history: ${big.stations.size} stations, ${text.length / 1024} KB, read in $ms ms", big.stations.size <= 200 && text.length < 1_000_000 && ms < 1500)

        check("Symbols follow the APRS table", AprsGlyph.of('/', '>') == AprsGlyph.CAR && AprsGlyph.of('\\', '#') == AprsGlyph.DIGI && AprsGlyph.of('I', '&') == AprsGlyph.GATE && AprsGlyph.of('\\', 'k') == AprsGlyph.TEXT && AprsGlyph.of('/', 'r') == AprsGlyph.TOWER)
        check("Every offered symbol has a name and a drawing", AprsSymbols.common.all { it.length == 2 && !AprsSymbols.name(it[0], it[1]).startsWith("Simbol") && (AprsGlyph.of(it[0], it[1]) != AprsGlyph.TEXT || it == "/l") } && AprsSymbols.category('/', 'n') == AprsCategory.INFRASTRUCTURE)

        val o = OrbitData.parse("ISS (ZARYA)\n1 25544U 98067A   08264.51782528 -.00002182  00000-0 -11606-4 0  2927\n2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537").single(); val z = TimeZone.getTimeZone("Europe/Bucharest"); val now = o.epochMs
        val r = SatAlertRules(setOf(25544), 20, 10, false); val all = SatAlerts.plan(listOf(o, o.copy(id = 1, name = "X")), r, 45.0, 25.0, now, z); val want = SatMath.passes(Sgp4(o), now, SatAlerts.HOURS, 45.0, 25.0, 20.0).filter { it.start > now }
        check("Alerts: ${all.size} passes over 20 degrees, ten minutes early", all.isNotEmpty() && all.map { it.pass } == want && all.all { it.id == 25544 && it.pass.start - it.at == 600_000L && it.pass.maxElevation >= 20 })
        val quiet = SatAlerts.plan(listOf(o), r.copy(minimum = 5, quiet = true), 45.0, 25.0, now, z); val loud = SatAlerts.plan(listOf(o), r.copy(minimum = 5), 45.0, 25.0, now, z); check("Night passes are left out only when asked", quiet.none { SatAlerts.night(it.pass.start, z) } && quiet.size == loud.count { !SatAlerts.night(it.pass.start, z) } && quiet.size < loud.size)
        check("Deep-space satellites give alerts, unselected ones do not", SatAlerts.plan(listOf(o.copy(motion = 2.0)), r, 45.0, 25.0, now, z).let { l -> l.isNotEmpty() && l.all { it.pass.maxElevation >= 20 } } && SatAlerts.plan(listOf(o), r.copy(ids = emptySet()), 45.0, 25.0, now, z).isEmpty())
        val x = all.first(); check("Alert text: ${SatAlerts.title(x, x.at)} | ${SatAlerts.text(x, x.at, z)}", SatAlerts.title(x, x.at) == "ISS: trecere peste 10 min" && "maxim" in SatAlerts.text(x, x.at, z) && "vechi" !in SatAlerts.text(x, x.at, z) && "vechi" in SatAlerts.text(x, x.at + 20 * 24 * h, z))
    }
}
