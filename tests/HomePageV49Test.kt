package ro.radioiot.control

import java.io.File
import java.util.TimeZone

/** Grouping of the menus, the weather line and the clock of the home page. */
object HomePageV49Test {
    private fun <T> same(got: T, want: T) = check(got == want) { "$got instead of $want" }

    @JvmStatic fun main(args: Array<String>) {
        // The real module lists: every module is listed once and none falls into the leftover section.
        val source = listOf("app/src/main/java", "src/main/java", "../app/src/main/java").map { File("$it/ro/radioiot/control/MainActivity.kt") }.first { it.exists() }.readText()
        val groups = Regex("Group\\(\"([^\"]+)\", \"[a-z]+\", listOf\\((.*?)\\n        \\)\\)", RegexOption.DOT_MATCHES_ALL).findAll(source).associate { g -> g.groupValues[1] to Regex("Module\\(\"([^\"]+)\"").findAll(g.groupValues[2]).map { it.groupValues[1] }.toList() }
        same(groups.keys, setOf("Radio", "Rețea", "IoT", "Instrumente")); same(groups["Radio"]!!.size, 24); check("Hartă radio" in groups["Radio"]!! && "Antenna & Propagation Lab" in groups["Radio"]!!)
        for ((g, l) in groups) { val s = HomePlan.sections(g, l); same(s.flatMap { it.second }.sorted(), l.sorted()); check(s.none { it.first == "Altele" }) { "$g: ${s.last()}" } }
        same(HomePlan.sections("Radio", groups["Radio"]!!).first().first, "Ascultă"); same(HomePlan.sections("IoT", groups["IoT"]!!).map { it.first }, listOf(""))
        // A module added later is still reachable, and an empty section is not shown.
        same(HomePlan.sections("Radio", listOf("SDR", "Modul nou")), listOf("Ascultă" to listOf("SDR"), "Altele" to listOf("Modul nou")))

        same(HomePlan.weather("4 °C • Ploaie • vânt 18 km/h • 1,2 mm\nSenzor: Curte 6,4 °C • 81%"), Triple("4 °C", "Ploaie · vânt 18 km/h · 1,2 mm", "Senzor: Curte 6,4 °C • 81%"))
        same(HomePlan.weather("-3 °C"), Triple("-3 °C", "", "")); same(HomePlan.weather("Atinge pentru a activa prognoza"), Triple("Meteo", "Atinge pentru a activa prognoza", "")); same(HomePlan.weather("Senzor: 6,4 °C").first, "Meteo")

        // Local date and UTC stay right around midnight and in summer.
        val ro = TimeZone.getTimeZone("Europe/Bucharest")
        same(HomePlan.date(1_798_237_800_000L, ro), "Sâmbătă, 26 decembrie"); same(HomePlan.clock(1_798_237_800_000L, ro), "00:30 · UTC 22:30"); same(HomePlan.clock(1_782_900_000_000L, ro), "13:00 · UTC 10:00")

        for (w in 200..4000 step 20) for (wide in listOf(false, true)) { val c = HomePlan.columns(w, wide); check(HomePlan.large(c) % c == 0 && HomePlan.large(c) in 8..12) { "$w $wide" }; check(HomePlan.rows(w) in 1..3) }
        same(HomePlan.columns(292, false), 2)
        println("PASS: home page and menu sections, weather line, local time and UTC")
    }
}
