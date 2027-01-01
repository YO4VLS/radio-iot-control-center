package ro.radioiot.control

import java.io.File

/** What the coverage simulator receives about a repeater: the list's own data, and nothing made up. */
object CoverageSitesV76Test {
    @JvmStatic fun main(a: Array<String>) {
        fun row(s: String) = Repeater.parse(sequenceOf(s)).single()
        // Invented entries, in the format of the list.
        val r = row("YO0TST\tTest\t145675000\t145075000\t44.5\t28.25\t16K0F3E\t2030-01-01\tR"); val s = CoverageSites.of(r)
        check(s.downlinkHz == 145_675_000L && s.uplinkHz == 145_075_000L) { "The repeater transmits on its output" }
        check(s.txPowerW == null && s.antennaAglM == null && s.rxSensitivityDbm == null && s.observedAtEpochMs == null) { "Unknown values must stay unknown" }
        check(s.site.latitudeDeg == 44.5 && s.site.longitudeDeg == 28.25 && s.site.horizontalAccuracyM == 1000.0 && "YO0TST" in s.id && "ANCOM" in s.source!!)
        // A correction of the tone leaves the rounded position; a corrected position is not called rounded.
        check(CoverageSites.of(r.copy(tone = "88.5", mine = r.id)).site.horizontalAccuracyM == 1000.0 && CoverageSites.of(r.copy(lat = 44.5123, mine = r.id)).site.horizontalAccuracyM == null)
        check("inversate" in CoverageSites.of(r.copy(tx = 145_075_000, rx = 145_675_000)).source!! && "inversate" !in s.source!!)
        check(CoverageSites.of(r.copy(beacon = true)).uplinkHz == null && CoverageSites.all(listOf(r, r.copy(tx = null), r.copy(works = false))).size == 1)
        check(CoverageSites.of(RadioPlaces.ancom(r, "2027-01-01")).let { it.downlinkHz == r.tx && it.uplinkHz == r.rx && it.site.horizontalAccuracyM == 1000.0 && it.txPowerW == null })
        // The real list: every entry is usable and none gets a power or a height.
        val list = listOf("app/src/main/assets", "src/main/assets", "../app/src/main/assets").map { File(it, Repeater.ASSET) }.first { it.exists() }.useLines { Repeater.parse(it) }
        val all = CoverageSites.all(list); check(all.size > 100 && all.all { it.downlinkHz != null && it.txPowerW == null && it.antennaAglM == null && it.id.isNotBlank() })
        println("PASS: ${all.size} repeaters for the coverage simulator, unknown values stay unknown")
    }
}
