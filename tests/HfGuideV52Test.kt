package ro.radioiot.control

import kotlin.math.abs

/** Short wave page: frequencies inside the bands, plain words, the NOAA values and the night on the map. */
object HfGuideV52Test {
    private fun same(n: String, want: Any?, got: Any?) = check(want == got) { "$n: expected $want, got $got" }
    @JvmStatic fun main(args: Array<String>) {
        same("bands", HfLive.bands.values.toList(), HfGuide.bands.map { it.name })
        for (b in HfGuide.bands) { val l = HfGuide.uses(b.name); check(l.size >= 3 && l.map { it.id }.toSet().size == l.size) { b.name }
            for (u in l) { check(u.hz in b.low..b.high) { "${b.name} ${u.name} ${u.hz}" }; check(u.live?.required == null || u.live.required == u.rx) { "${b.name} ${u.name}: decoder needs another mode" }; check(u.detail.endsWith("."))
                if (u.id == "ibp") check(u.tx == null) { "beacon frequencies are only for listening" }
                // The voice signal, 2.7 kHz wide, stays inside the band on its side.
                if (u.id == "voice") { val side = if (u.rx == RxMode.LSB) -2700 else 2700; check(u.hz + side in b.low..b.high && HamBands.refusal(minOf(u.hz, u.hz + side), maxOf(u.hz, u.hz + side)) == null) { "${b.name} voice" } } } }
        check(HfGuide.uses("30 m").none { it.id == "voice" }) { "no voice on 30 m" }; same("unknown", emptyList<HfGuide.Use>(), HfGuide.uses("2 m"))
        same("side", listOf(RxMode.LSB, RxMode.USB, RxMode.LSB, RxMode.USB), listOf("80 m", "60 m", "40 m", "20 m").map { HfGuide.side(HfGuide.band(it)!!) })
        same("light", listOf("zi", "linia gri", "linia gri", "noapte"), listOf(20.0, 5.0, -5.0, -20.0).map(HfGuide::light)); for (e in listOf(30.0, 0.0, -30.0)) check(HfGuide.usual(e).all { HfGuide.band(it) != null })
        same("counts", listOf("o legătură", "2 legături", "19 legături", "20 de legături", "101 legături", "485 de legături"), listOf(1, 2, 19, 20, 101, 485).map { HfGuide.count(it, "o legătură", "legături") })
        same("reach", "32 de legături · 9000 km spre NV", HfGuide.reach(BandReport("40 m", 32, 5, 900, 9000, "NW"))); same("weak", "2 legături · numai semnale slabe", HfGuide.reach(BandReport("15 m", 2, 0, 9, 0, "")))

        val text = ":Product: Geophysical Alert Message wwv.txt\n:Issued: 2026 Jan 02 2105 UTC\n# Prepared by NOAA\nSolar-terrestrial indices for 02 January follow.\nSolar flux 108 and estimated planetary A-index 3.\nThe estimated planetary K-index at 2100 UTC on 02 January was 1.33.\n\nNo space weather storms were observed for the past 24 hours."
        same("bulletin", HfGuide.Bulletin(108, 3, 1.33, "2026 Jan 02 2105 UTC"), HfGuide.bulletin(text)); same("broken line", 5.0, HfGuide.bulletin("K-index at 2100 UTC on\n02 January was 5.").k); same("empty", HfGuide.Bulletin(null, null, null, null), HfGuide.bulletin("Service unavailable 503"))
        check("liniștit" in HfGuide.quiet(1.33) && "Furtună" in HfGuide.quiet(5.0) && "agitat:" in HfGuide.quiet(4.0)); check("puțin" in HfGuide.flux(75) && "medie" in HfGuide.flux(108) && "bune" in HfGuide.flux(180))

        // The map uses the same Sun as the rest of the application.
        val t = 1_798_300_000_000L; val s = HfGuide.Sun(t); for (y in -80..80 step 20) for (x in -180..180 step 45) check(abs(s.elevation(y.toDouble(), x.toDouble()) - SunMath.elevation(t, y.toDouble(), x.toDouble())) < 1e-6) { "$y $x" }
        println("HfGuideV52: all checks passed")
    }
}
