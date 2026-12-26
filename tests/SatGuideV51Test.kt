package ro.radioiot.control

import kotlin.math.abs

/** Known satellites, words for a pass and the geometry of the sky chart and world map. */
object SatGuideV51Test {
    @JvmStatic fun main(args: Array<String>) {
        check(SatGuide.all.map { it.id }.toSet().size == SatGuide.all.size)
        for (x in SatGuide.all) { check((x.uses.isEmpty()) == (LinearBand.known(x.id) != null)) { "${x.name}: exactly one kind of access" }; check(x.plain.isNotBlank() && x.tip.endsWith(".")) { x.name }
            for (u in x.uses) { check(u.tone == null || u.tone in TxSignals.ctcss) { u.name }; for (hz in listOfNotNull(u.down, u.up)) check(hz in 144_000_000L..146_000_000L || hz in 435_000_000L..438_000_000L) { "${x.name} $hz" } } }
        val so = SatGuide.of(27607)!!.uses.single(); check(so.down == 436_795_000L && so.up == 145_850_000L && so.tone == 67.0); check(SatGuide.of(43017)!!.uses.single().tone == null); check(SatGuide.of(1) == null)
        check(SatGuide.mhz(145_800_000) == "145,800" && SatGuide.mhz(435_638_400) == "435,6384" && SatGuide.mhz(10_489_700_000) == "10489,700" && SatGuide.mhz(438_000_000) == "438,000")

        check(listOf(75.0, 60.0, 30.0, 15.0, 6.0).map { SatGuide.quality(it).take(12) } == listOf("foarte bună", "foarte bună", "bună", "joasă, cere ", "foarte joasă"))
        check(SatGuide.span(9_000) == "9 s" && SatGuide.span(332_000) == "5 min 32 s" && SatGuide.span(4_320_000) == "1 h 12 min" && SatGuide.span(90_000_000) == "1 z 1 h" && SatGuide.span(-5) == "0 s")
        val pass = SatPass(1_000_000, 1_200_000, 1_400_000, 40.0, 0.0, 90.0); check(SatGuide.soon(pass, 1_100_000) == "acum pe cer" && SatGuide.soon(pass, -380_000) == "peste 23 min" && SatGuide.soon(pass, -3_320_000) == "peste 1 h 12 min")
        check(SatGuide.direction(0.0) == "nord" && SatGuide.direction(359.0) == "nord" && SatGuide.direction(225.0) == "sud-vest" && SatGuide.direction(292.6) == "nord-vest")
        fun near(a: Pair<Double, Double>, x: Double, y: Double) = check(abs(a.first - x) < 1e-6 && abs(a.second - y) < 1e-6) { "$a" }
        near(SatGuide.sky(Look(0.0, 0.0, 1.0)), 0.0, -1.0); near(SatGuide.sky(Look(90.0, 0.0, 1.0)), 1.0, 0.0); near(SatGuide.sky(Look(180.0, 45.0, 1.0)), 0.0, .5); near(SatGuide.sky(Look(77.0, 90.0, 1.0)), 0.0, 0.0)

        val o = OrbitData.parse("ISS (ZARYA)\n1 25544U 98067A   08264.51782528 -.00002182  00000-0 -11606-4 0  2927\n2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537").single(); val s = Sgp4(o)
        for (i in 0..95 step 5) { val t = o.epochMs + i * 60_000L; val u = SatGuide.under(s, t); check(abs(u.lat) < 51.9 && u.km in 320.0..380.0) { "$i ${u.lat} ${u.km}" }
            // The same point seen from the ground: straight up below the satellite, on the horizon at the edge of the area.
            val l = SatMath.look(s, t, u.lat, u.lon); check(l.elevation > 89.9 && abs(l.km - u.km) < .5) { "$i $l ${u.km}" }
            for ((la, lo) in SatGuide.footprint(u)) { check(lo in -180.0..180.0); val e = SatMath.look(s, t, la, lo).elevation; check(abs(e) < .6) { "$i edge $e" } } }
        check(SatGuide.place(SatGuide.Under(-12.4, -99.6, 1337.2)) == "12° S, 100° V · 1337 km înălțime")
        // The drawn path starts and ends on the horizon and reaches the announced height.
        val p = SatMath.passes(s, o.epochMs, 24, 45.0, 25.0, 5.0).maxBy { it.maxElevation }; val k = SatGuide.track(s, p, 45.0, 25.0, 200); check(abs(k.first().elevation) < .2 && abs(k.last().elevation) < .2 && abs(k.maxOf { it.elevation } - p.maxElevation) < 2) { "${k.first()} ${k.last()}" }
        println("PASS: satellite guide, pass words, sky chart, ground point and visibility area")
    }
}
