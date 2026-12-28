package ro.radioiot.control

import java.io.File
import kotlin.math.*

/** Antenna designs, cable loss, radiated power and the places of the radio map. */
object RadioMapV54Test {
    private fun near(a: Double, b: Double, t: Double, what: String = "") = check(abs(a - b) <= t) { "$what $a instead of $b" }
    private fun bad(f: () -> Unit) = check(runCatching(f).isFailure) { "accepted" }
    @JvmStatic fun main(args: Array<String>) {
        // Yagi: every table row is ordered, and interpolation passes through the simulated points and stays between them.
        for (y in HamDesign.yagis) { check(y.at.size == y.elements && y.lengths.size == 6 && y.lengths.all { it.size == y.elements }); check(y.at.toList().zipWithNext().all { (a, b) -> b > a }); check(y.lengths.all { l -> l[0] == l.max() && l.all { it in .38.. .51 } }) }
        check(HamDesign.yagis.zipWithNext().all { (a, b) -> b.dbi > a.dbi && b.beam < a.beam })
        val y5 = HamDesign.yagis.first { it.elements == 5 }; val w = HamMath.wavelength(145.0); val at = HamDesign.yagi(y5, 145.0, .002 * w * 1000); near(at[0].length / w, y5.lengths[2][0], 1e-9); val mid = HamDesign.yagi(y5, 145.0, .003 * w * 1000); check(mid.indices.all { mid[it].length / w in y5.lengths[3][it]..y5.lengths[2][it] })
        near(HamDesign.yagi(y5, 145.0, 6.0).last().position, .9 * w, 1e-6); check(at.map { it.name } == listOf("Reflector", "Element activ (dipol)", "Director 1", "Director 2", "Director 3")); bad { HamDesign.yagi(y5, 145.0, .5) }; bad { HamDesign.yagi(y5, 145.0, 60.0) }
        // Dish: 80 cm at 10.489 GHz is about 36 dBi at 55 percent.
        check("36,3 dBi" in HamDesign.answer(HamDesign.Type.DISH, 10489.0, 80.0)) { HamDesign.answer(HamDesign.Type.DISH, 10489.0, 80.0) }; check("prea mică" in HamDesign.answer(HamDesign.Type.DISH, 435.0, 80.0))
        check("11,5 dBi" in HamDesign.answer(HamDesign.Type.HELIX, 435.0, 10.0)); bad { HamDesign.answer(HamDesign.Type.HELIX, 435.0, 2.0) }; HamDesign.Type.entries.forEach { t -> HamDesign.answer(t, 145.0, t.start.toDoubleOrNull() ?: 0.0).let { check("NaN" !in it && "Infinity" !in it && !Regex("\\d\\.\\d").containsMatchIn(it)) { it } } }
        // Cables against the values of the data sheets, dB per 100 m.
        val sheet = mapOf("RG-174" to mapOf(100 to 27.56, 1000 to 104.99), "RG-58" to mapOf(10 to 5.0, 100 to 17.0, 1000 to 54.6), "H155" to mapOf(50 to 6.9, 100 to 9.1, 1000 to 29.6), "Aircell 7" to mapOf(50 to 4.29, 144 to 7.22, 432 to 12.92, 1296 to 23.6), "RG-213" to mapOf(10 to 2.0, 100 to 7.0, 1000 to 22.5), "Ecoflex 10" to mapOf(10 to 1.14, 1000 to 13.49), "LMR-400" to mapOf(150 to 5.04, 900 to 12.8), "Ecoflex 15" to mapOf(144 to 3.4, 432 to 6.1, 1296 to 11.4))
        check(sheet.keys == HamDesign.cables.map { it.name }.toSet()); HamDesign.cables.forEach { c -> sheet[c.name]!!.forEach { (f, v) -> near(c.loss(f.toDouble()) / v, 1.0, .065, "${c.name} $f") } }
        // Line: 3 dB of cable and SWR 3 give about 0.9 dB more, and the station sees 1.67.
        HamDesign.line(3.0, 3.0).let { near(it.total, 3.9, .1); near(it.radio, 1.67, .02) }; near(HamDesign.line(2.0, 1.0).total, 2.0, 1e-9); HamDesign.line(0.0, 2.0).let { near(it.total, 0.0, 1e-9); near(it.radio, 2.0, 1e-9) }
        val e = HamDesign.radiated(10.0, 10.0, null, 0.0, 145.0, 1.0, 0.0); check("EIRP: 100 W (50,0 dBm)" in e && "ERP: 61,0 W" in e) { e }; bad { HamDesign.radiated(-1.0, 0.0, null, 0.0, 145.0, 1.0, 0.0) }; near(HamDesign.directivity(40.0, 45.0), 12.55, .01)

        // Places
        val o = 45.0 to 25.0; Terrain.away(o, 60.0, 120.0).let { near(AprsProtocol.distance(o.first, o.second, it.first, it.second), 120.0, .5); near(AprsGeo.bearing(o.first, o.second, it.first, it.second), 60.0, .1) }; check(Terrain.away(10.0 to 179.9, 90.0, 100.0).second < -179)
        val off = RadioPlace("a", RadioPlace.Kind.FM, "YO0A", "Munte", 45.1, 25.1, 145_650_000, 145_050_000, source = "lista ANCOM"); check(off.shift() == "−0,6 MHz") { "${off.shift()}" }
        val twin = RadioPlaces.world("1", "YO0A", "Mountain", 45.12, 25.1, 145_650_000, -600_000, "88.5", "FM", true)!!; val dmr = RadioPlaces.world("2", "YO0B", "City", 45.5, 25.5, 439_000_000, -7_600_000, "1", "YSF/FM ", true)!!; val far = twin.copy(id = "3", lat = 47.0); val dead = dmr.copy(id = "4", live = false)
        check(RadioPlaces.world("9", "X", "", 0.0, 0.0, 145_000_000, 0, "", "FM", true) == null && RadioPlaces.world("9", "X", "", 95.0, 1.0, 145_000_000, 0, "", "FM", true) == null); check(dmr.kind == RadioPlace.Kind.DIGITAL && dmr.input == 431_400_000L)
        val all = RadioPlaces.merge(listOf(off), listOf(twin, dmr, far, dead)); check(all.map { it.id } == listOf("a", "world:2", "3", "4")) { "${all.map { it.id }}" }; check(all[0].tone == "88.5" && "hearham" in all[0].note && all[0].name == "Munte")
        fun ids(f: RadioPlaces.Filter) = RadioPlaces.pick(all, f, o).map { it.id }
        check(ids(RadioPlaces.Filter()) == listOf("a", "world:2", "3")); check(ids(RadioPlaces.Filter(km = 50.0)) == listOf("a")); check(ids(RadioPlaces.Filter(band = "70 cm", off = true)) == listOf("world:2", "4")); check(ids(RadioPlaces.Filter(mode = "C4FM")) == listOf("world:2")); check(ids(RadioPlaces.Filter("145,65")) == listOf("a", "3")); check(ids(RadioPlaces.Filter("munte")) == listOf("a")); check(ids(RadioPlaces.Filter(kinds = setOf(RadioPlace.Kind.SDR))).isEmpty())
        RadioPlaces.search(all, RadioPlaces.Filter("YO0B", km = 50.0), o).let { (l, wide) -> check(wide && l.single().id == "world:2") }; check(RadioPlaces.search(all, RadioPlaces.Filter("YO0A", km = 50.0), o).let { !it.second && it.first.single().id == "a" }); check(RadioPlaces.search(all, RadioPlaces.Filter(km = 1.0), o).first.isEmpty())
        // Modes: written differently in every list; mixed repeaters belong to both.
        fun kind(m: String) = RadioPlaces.world("5", "YO0C", "City", 45.5, 25.5, 145_700_000, -600_000, "", m, true)!!
        for (m in listOf("FM", "nfm", "Analog", "FM / EchoLink", "Wide FM")) check(kind(m).let { it.kind == RadioPlace.Kind.FM && RadioPlaces.families(it) == setOf(RadioPlaces.ANALOGUE) }) { m }
        check(kind("C4FM").kind == RadioPlace.Kind.DIGITAL && RadioPlaces.ANALOGUE !in RadioPlaces.families(kind("C4FM"))); check(RadioPlaces.families(kind("FM/DMR")).containsAll(listOf(RadioPlaces.ANALOGUE, "DMR"))); check(kind("").kind == RadioPlace.Kind.OTHER && kind("ATV").kind == RadioPlace.Kind.OTHER)
        // The list of Turkey: invented rows in its form.
        val tr = RadioPlaces.turkeyList("""[{"id":1,"sehir":"bolu","bant":"VHF","konum":"Tepe","frekans":"145.700","ton":"88,5","lat":40.7,"lon":31.6,"digital":null,"durum":true},{"id":2,"sehir":"bolu","bant":"UHF","konum":"Dag DMR","frekans":"439.1625","ton":null,"lat":40.75,"lon":31.61,"digital":1,"durum":true},{"id":3,"sehir":"x","bant":"UHF","konum":"Mahya / Analog-Digital","frekans":"439.275","ton":"77","lat":41.8,"lon":27.6,"digital":2,"durum":false},{"id":4,"bant":"Cross","konum":"C","frekans":"433.450 - 145.600","lat":41.0,"lon":32.0},{"id":5,"bant":"APRS","konum":"D","frekans":"144.800","lat":41.0,"lon":33.0},{"id":6,"bant":"VHF","konum":"fara loc","frekans":"145.600","lat":null,"lon":null}]""")
        check(tr.size == 5 && tr[0].let { it.kind == RadioPlace.Kind.FM && it.tone == "88.5" && it.input == 145_100_000L && it.name == "Tepe, Bolu" }) { "$tr" }; check(RadioPlaces.families(tr[1]) == setOf(RadioPlaces.ANY_DIGITAL, "DMR") && tr[1].input == 431_562_500L); check(tr[2].live == false && RadioPlaces.families(tr[2]).containsAll(listOf(RadioPlaces.ANALOGUE, RadioPlaces.ANY_DIGITAL))); check(tr[3].input == null && "145,600" in tr[3].note && tr[4].kind == RadioPlace.Kind.OTHER) { "${tr[3]}" }
        val seen = RadioPlaces.world("7", "YM0TEST", "Bolu", 40.751, 31.611, 439_162_500, 0, "", "DMR", true)!!; RadioPlaces.join(listOf(seen, far), tr).let { l -> check(l.size == 6 && l.none { it.id == "tr:2" } && l[0].call == "YM0TEST" && l[0].input == 431_562_500L) { "$l" } }
        check(RadioPlaces.pick(tr, RadioPlaces.Filter(mode = RadioPlaces.ANALOGUE, off = true), null).map { it.id }.toSet() == setOf("tr:1", "tr:3", "tr:4"))
        check("88,5" in all[0].details(o) && "Emiți pe 145,050" in all[0].details(o)) { all[0].details(o) }

        // Export and import keep everything, including awkward characters.
        val mine = listOf(RadioPlace("x", RadioPlace.Kind.DIGITAL, "N0CALL", "Deal, \"vârf\" <1> & co; țară", 45.123456, 25.654321, 439_012_500, 431_412_500, "CC1", "DMR", "linie; cu, semne", RadioPlaces.MINE, "27.12.2026"), RadioPlace("y", RadioPlace.Kind.SDR, "", "Receptor", -33.5, 151.2, mode = "KiwiSDR", source = RadioPlaces.MINE, url = "http://sdr.example.org:8073/"))
        for ((n, s) in listOf("csv" to RadioPlaces.writeCsv(mine), "json" to RadioPlaces.writeJson(mine), "kml" to RadioPlaces.writeKml(mine), "gpx" to RadioPlaces.writeGpx(mine))) { val r = RadioPlaces.read(s); check(r.skipped == 0 && r.places.map { it.copy(id = "") } == mine.map { it.copy(id = "") }) { "$n: ${r.places}" }; check(RadioPlaces.read("\uFEFF$s").places.map { it.id } == r.places.map { it.id }) }
        // Files made by other programs.
        val other = RadioPlaces.read("Callsign;Latitude;Longitude;Frequency;Offset;Mode\nN0AAA;45,5;25,5;145,600;-0,6;FM\nN0BBB;x;25;1;1;FM\n"); check(other.skipped == 1); other.places.single().let { check(it.listen == 145_600_000L && it.input == 145_000_000L && it.kind == RadioPlace.Kind.FM && it.mine) { "$it" } }
        RadioPlaces.read("<?xml version=\"1.0\"?><gpx><wpt lat=\"45\" lon=\"25\"><name>Cota</name><desc>&lt;b&gt;sus&lt;/b&gt;</desc></wpt></gpx>").places.single().let { check(it.name == "Cota" && it.note == "sus" && it.listen == null) { "$it" } }
        bad { RadioPlaces.read("<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><gpx><wpt lat=\"1\" lon=\"1\"><name>&x;</name></wpt></gpx>") }; bad { RadioPlaces.read("") }; bad { RadioPlaces.read("a,b\n1,2") }; bad { RadioPlaces.read("[]") }
        check(RadioPlaces.read("""[{"name":"a","lat":1,"lon":2,"url":"javascript:alert(1)"}]""").places.single().url.isEmpty())
        // The list inside the application.
        val real = File("app/src/main/assets/${Repeater.ASSET}").useLines { Repeater.parse(it) }.let { RadioPlaces.official(it, "2026-12-27") }; check(real.size > 50 && real.map { it.id }.distinct().size == real.size)
        val r0 = Repeater("YO0A", "Vârf", 145_600_000, 145_000_000, 45.0, 25.0, "8K50F3E", "2024-01-01", false); RadioPlaces.official(listOf(r0, r0.copy(name = "", until = "2031-01-01")), "2026-12-27").single().let { check(it.live == true && it.name == "Vârf") }; check(RadioPlaces.pick(real, RadioPlaces.Filter(), o).isNotEmpty())
        println("PASS: antenna designs, cable loss, radiated power, place merge, filters and file round trips")
    }
}
