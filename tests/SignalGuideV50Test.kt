package ro.radioiot.control

/** The list of decodable signals and the advice shown when nothing was decoded. */
object SignalGuideV50Test {
    @JvmStatic fun main(args: Array<String>) {
        // The decoder numbers 0..13 are used by the page, by CaptureTime and by the saved choice.
        check(SignalGuide.all.map { it.index }.sorted() == (0..13).toList()); check(SignalGuide.all.map { it.name }.toSet().size == 14)
        check(SignalGuide.of(3).name == "FT8" && SignalGuide.of(5).name == "Morse (CW)" && SignalGuide.of(7).name == "DMR" && SignalGuide.of(10).name == "WEFAX" && SignalGuide.of(11).name == "WSPR"); check(SignalGuide.of(99).index == 0)
        for (s in SignalGuide.all) { check(s.plain.isNotBlank() && s.where.endsWith(".") && s.tip.endsWith(".")) { s.name }
            for (p in s.places) { check(p.hz in 1_000_000L..6_000_000_000L) { p.name }; val shown = p.name.substringAfterLast(' ').replace(',', '.').toDouble(); check(kotlin.math.abs(shown * 1e6 - p.hz) < 1) { p.name } } }
        // The dial of digital modes matches the prepared bands used elsewhere in the app; fax sits 1.9 kHz under the station.
        check(SignalGuide.of(3).places.all { it.mode == RxMode.USB } && SignalGuide.of(8).places.single().mode == RxMode.AM); check(SignalGuide.of(10).places.single().hz == 7_880_000L - 1900)
        // Signals without settings hide the card; those with fields must keep it.
        check(SignalGuide.all.filter { !it.settings }.map { it.index }.toSet() == setOf(1, 2, 8, 11, 12, 13))

        val ft8 = SignalGuide.of(3)
        check("aproape mut" in SignalGuide.advice(ft8, 100, 45.0, 45)); check("încet" in SignalGuide.advice(ft8, 2000, 45.0, 45)); check("distorsionat" in SignalGuide.advice(ft8, 32767, 45.0, 45))
        val fine = SignalGuide.advice(ft8, 12000, 45.0, 45); check(fine == "• ${ft8.tip}") { fine }
        check("Înregistrarea are 6 s; pentru FT8 se propun 45 s." in SignalGuide.advice(ft8, 12000, 6.4, 45))
        println("PASS: list of signals, listening places and advice")
    }
}
