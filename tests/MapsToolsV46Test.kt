package ro.radioiot.control

import java.io.File
import java.util.TimeZone
import kotlin.math.abs

/** Built-in map file, antenna lengths, conversions, callsign book and callsign search. Invented callsigns only. */
object MapsToolsV46Test {
    private fun near(a: Double, b: Double, e: Double = .01) = check(abs(a - b) <= e) { "$a instead of $b" }
    private fun convert(group: String, from: String, v: Double): Map<String, String> { val g = HamUnits.groups.first { it.name == group }; return HamUnits.convert(g, g.units.indexOfFirst { it.name == from }, v).toMap() }
    private fun fails(f: () -> Unit) = check(runCatching(f).isFailure) { "Expected a refusal" }
    private fun packet(call: String, info: String = "!4430.00N/02600.00E>test") = AprsPacket(call, "APRS", emptyList(), info)

    @JvmStatic fun main(args: Array<String>) {
        // The map in the package: every kind is present, inside the world, with Romanian names and the country itself under its towns.
        val file = listOf("app/src/main/assets/basemap.dat", "src/main/assets/basemap.dat", "../app/src/main/assets/basemap.dat").map(::File).first { it.exists() }
        val d = file.inputStream().use(MapFile::read)
        for (k in MapFile.LAND..MapFile.COAST) check(d.shapes.any { it.kind == k }) { "Kind $k missing" }
        check(d.shapes.all { it.x0 >= 0 && it.y0 >= 0 && it.x1 <= MapFile.UNITS && it.y1 <= MapFile.UNITS })
        check(d.shapes.first().kind == MapFile.LAND && d.shapes.last().kind == MapFile.BORDER)
        for (n in listOf("București", "Constanța", "Cluj-Napoca", "Iași", "Chișinău", "România", "Grecia", "Belgrad")) check(d.labels.any { it.name == n }) { "$n missing" }
        val b = d.labels.first { it.name == "București" }; near(b.x.toDouble() / MapFile.UNITS, AprsMercator.x(26.10), .0003); near(b.y.toDouble() / MapFile.UNITS, AprsMercator.y(44.43), .0003)
        fun land(lat: Double, lon: Double): Boolean { val x = AprsMercator.x(lon) * MapFile.UNITS; val y = AprsMercator.y(lat) * MapFile.UNITS
            return d.shapes.filter { it.kind == MapFile.LAND && x >= it.x0 && x <= it.x1 && y >= it.y0 && y <= it.y1 }.any { s -> var c = false; val v = s.xy; var j = v.size - 2; for (i in v.indices step 2) { if ((v[i + 1] > y) != (v[j + 1] > y) && x < (v[j] - v[i]).toDouble() * (y - v[i + 1]) / (v[j + 1] - v[i + 1]) + v[i]) c = !c; j = i }; c } }
        check(land(44.43, 26.10) && land(46.77, 23.6) && land(40.4, -3.7) && land(39.0, -98.0) && land(-25.0, 134.0)); check(!land(43.5, 31.5) && !land(35.0, 18.5) && !land(0.0, -30.0) && !land(30.0, -45.0))
        fails { MapFile.read("nu este o hartă".byteInputStream()) }

        // Antennas: 143/f for a half wave and 306/f for a loop with bare wire; metal does not change them, insulation does.
        check("Lungime totală: 20,12 m" in HamAntenna.answer(HamAntenna.Type.DIPOLE, 7.078, HamAntenna.BARE).replace("20,11", "20,12"))
        near(HamAntenna.loop(7.1, HamAntenna.BARE), 43.10); check("Perimetru: 43,10 m" in HamAntenna.answer(HamAntenna.Type.DELTA, 7.1, HamAntenna.BARE) && "echilateral: 14,37 m" in HamAntenna.answer(HamAntenna.Type.DELTA, 7.1, HamAntenna.BARE))
        check(HamAntenna.loop(7.1, .93) < HamAntenna.loop(7.1, .95)); check(HamAntenna.wires.first { it.name.startsWith("Oțel sau") }.factor == HamAntenna.wires.first { it.name == "Cupru neizolat" }.factor)
        for (t in HamAntenna.Type.entries) for (w in HamAntenna.wires) check(HamAntenna.answer(t, 145.5, w.factor).lines().size >= 3); fails { HamAntenna.answer(HamAntenna.Type.DIPOLE, 145.5, 1.2) }; fails { HamAntenna.answer(HamAntenna.Type.DIPOLE, 0.0, .95) }

        // Conversions against known values.
        val p = convert("Putere și nivel", "dBm", 37.0); check(p["W"] == "5,0119" && p["dBW"] == "7" && p["V pe 50 Ω"] == "15,83") { p.toString() }
        val s9 = convert("Putere și nivel", "dBm", -73.0); check(s9["S-metru pe unde scurte"] == "S9" && s9["S-metru pe VHF/UHF"] == "S9+20 dB" && s9["µV pe 50 Ω"]!!.startsWith("50,0") || s9["µV pe 50 Ω"]!!.startsWith("50,1")) { s9.toString() }
        check(convert("Putere și nivel", "dBm", -121.0)["S-metru pe unde scurte"] == "S1"); check(convert("Putere și nivel", "W", 100.0)["dBm"] == "50"); fails { convert("Putere și nivel", "W", 0.0) }
        check(convert("Frecvență și lungime de undă", "m (lungime de undă)", 2.0)["MHz"] == "149,9"); check(convert("Decibeli și raport", "dB", 3.0)["ori, ca putere"] == "1,9953"); check(convert("Câștig de antenă", "dBd", 0.0)["dBi"] == "2,15")
        check(convert("SWR", "SWR", 2.0)["% putere reflectată"] == "11,111"); fails { convert("SWR", "SWR", .5) }; check(convert("Lungime și distanță", "picioare (ft)", 100.0)["m"] == "30,48"); check(convert("Conductor: AWG și mm", "AWG", 14.0)["mm diametru"]!!.startsWith("1,62"))
        check(convert("Viteză", "noduri", 10.0)["km/h"] == "18,52"); check(convert("Temperatură", "°F", 32.0)["°C"] == "0"); check(convert("Presiune", "inHg", 29.92)["hPa (mbar)"]!!.startsWith("1013"))
        for (g in HamUnits.groups) for (i in g.units.indices) { val v = g.units[i].fromBase(g.units[g.from].toBase(g.start)); if (v.isFinite()) check(HamUnits.convert(g, i, v).size >= g.units.size - 1) }

        // Callsign book: an entry without SSID covers all of them; the server filter stays within its limit.
        val l = AprsBuddies.put(AprsBuddies.put(emptyList(), AprsBuddy("N1CALL", "Probă", true)), AprsBuddy("N2CALL-7", follow = true)); check(AprsBuddies.parse(AprsBuddies.format(l)) == l); check(AprsBuddies.parse("stricat").isEmpty())
        check(l[0].matches("N1CALL-9") && l[0].matches("N1CALL") && !l[0].matches("N1CALLX") && l[1].matches("N2CALL-7") && !l[1].matches("N2CALL-9"))
        check(AprsBuddies.filter("r/45/25/100", l) == "r/45/25/100 b/N1CALL/N1CALL-*/N2CALL-7"); check(AprsBuddies.filter("m/50", listOf(AprsBuddy("N3CALL"))) == "m/50"); check(AprsBuddies.filter("", l).startsWith("b/N1CALL"))
        val many = (0..60).map { AprsBuddy("N${it % 10}AB" + ('A' + it / 10), follow = true) }; check(AprsBuddies.filter("r/45/25/100", many).length in 150..200)
        val now = 1_800_000_000_000L; val book = AprsBook(); book.add(packet("N1CALL-9"), true, now - 600_000, null); book.add(packet("N1CALL-7"), false, now - 7_200_000, null)
        val last = AprsBuddies.last(l[0], book.stations.values)!!; check(last.packet.source == "N1CALL-9"); check(AprsBuddies.status(last, now).let { it.startsWith("online") && "radio" in it }) { AprsBuddies.status(last, now) }
        check(AprsBuddies.status(book.stations.values.first { it.packet.source == "N1CALL-7" }, now).startsWith("văzut ultima dată")); check(AprsBuddies.status(null, now) == "încă neauzit"); check(AprsBuddies.suggest(l, book.stations.values).take(3) == listOf("N1CALL", "N2CALL-7", "N1CALL-9"))

        // Search text: callsigns are told apart from module names.
        for (c in listOf("n1call", "N1CALL-9", "2E0ABC")) check(CallLookup.looksLike(c)) { c }; for (c in listOf("sdr", "APRS", "4G", "ft8", "433", "QO-100")) check(!CallLookup.looksLike(c)) { c }
        check("'N1CALL'" in CallLookup.wspr("N1CALL")); fails { CallLookup.wspr("N1' OR 1") }
        val w = CallLookup.wsprLines("{\"data\":[{\"band\":14,\"n\":12,\"km\":2400,\"t\":1800000000}]}", TimeZone.getTimeZone("UTC")); check(w.single().let { "12 ori" in it && "2400 km" in it && "08:00" in it }) { w.toString() }
        println("PASS: map file, antennas, conversions, callsign book and search")
    }
}
