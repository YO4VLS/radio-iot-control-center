package ro.radioiot.control

import java.io.File
import java.nio.file.Files

/** v0.24: event log content, receiver tuning steps, APRS filters, bearings, symbols and tracks. */
object SdrAprsScreensV24Test {
    private fun log() {
        val dir = Files.createTempDirectory("radio-iot-log").toFile()
        try {
            check(AppLog.tailOf(dir, 10) == "")
            File(dir, "events.2.log").writeText("a\nb\n"); File(dir, "events.1.log").writeText("c\n"); File(dir, "events.log").writeText("d\ne\n")
            // v0.23 regression: the screen showed the file path instead of the events.
            check(AppLog.tailOf(dir, 10) == "a\nb\nc\nd\ne") { AppLog.tailOf(dir, 10) }
            check(AppLog.tailOf(dir, 2) == "d\ne")
        } finally { dir.deleteRecursively() }
    }

    private fun tuning() {
        check(SdrTuning.display(439075000) == "439.075 000" && SdrTuning.display(7100050) == "7.100 050")
        check(SdrTuning.parse("145,5") == 145500000L && SdrTuning.parse("439.075") == 439075000L)
        listOf("", "x", "-1", "0", "7000", "NaN").forEach { check(SdrTuning.parse(it) == null) { it } }
        check(SdrTuning.move(439075000, 12500, true) == 439087500L && SdrTuning.move(439075000, 12500, false) == 439062500L)
        check(SdrTuning.move(439076000, 12500, true) == 439087500L && SdrTuning.move(439076000, 12500, false) == 439075000L)
        check(SdrTuning.move(1000, 100000, false) == SdrTuning.MIN_HZ && SdrTuning.move(SdrTuning.MAX_HZ, 100, true) == SdrTuning.MAX_HZ)
        check(SdrTuning.steps.map(SdrTuning::stepLabel) == listOf("10 Hz", "100 Hz", "500 Hz", "1 kHz", "5 kHz", "6,25 kHz", "9 kHz", "10 kHz", "12,5 kHz", "25 kHz", "50 kHz", "100 kHz", "1 MHz"))
        check(RxMode.values().all { SdrTuning.defaultStep(it) in SdrTuning.steps })
    }

    private fun aprs() {
        val own = AprsPosition(44.0, 28.0, '/', '>')
        fun near(a: Double, b: Double) = check(Math.abs(a - b) < .01) { "$a != $b" }
        near(AprsGeo.bearing(0.0, 0.0, 1.0, 0.0), 0.0); near(AprsGeo.bearing(0.0, 0.0, 0.0, 1.0), 90.0)
        near(AprsGeo.bearing(0.0, 0.0, -1.0, 0.0), 180.0); near(AprsGeo.bearing(0.0, 0.0, 0.0, -1.0), 270.0)
        check(listOf(0.0, 22.6, 90.0, 225.0, 337.6).map(AprsGeo::compass) == listOf("N", "NE", "E", "SV", "N"))
        check(AprsGeo.relation(own, own) == "aici")
        check(AprsGeo.age(0, 9) == "—" && AprsGeo.age(1000, 31_000) == "acum" && AprsGeo.age(1000, 301_000) == "5 min")

        check(AprsSymbols.category('/', '_') == AprsCategory.WEATHER && AprsSymbols.category('I', '#') == AprsCategory.INFRASTRUCTURE)
        check(AprsSymbols.category('/', '>') == AprsCategory.MOBILE && AprsSymbols.category('/', '-') == AprsCategory.FIXED)
        check(AprsSymbols.name('/', '~') == "Simbol /~")

        val now = 100_000_000L
        val wx = AprsPosition(44.1, 28.0, '/', '_', "Statie test")
        fun ok(f: AprsFilter, position: AprsPosition? = wx, from: String = "IS", time: Long = now, me: AprsPosition? = own) = f.matches("N0CALL-13", position, from, time, now, me)
        check(ok(AprsFilter()) && !AprsFilter().active && AprsFilter(maxKm = 5).active)
        check(ok(AprsFilter("call")) && ok(AprsFilter("statie")) && !ok(AprsFilter("N1")))
        check(ok(AprsFilter(source = "IS")) && !ok(AprsFilter(source = "RF")))
        check(ok(AprsFilter(maxAgeMinutes = 30), time = now - 29 * 60_000L) && !ok(AprsFilter(maxAgeMinutes = 30), time = now - 31 * 60_000L))
        // 0.1 degree of latitude is about 11 km.
        check(ok(AprsFilter(maxKm = 25)) && !ok(AprsFilter(maxKm = 10)) && !ok(AprsFilter(maxKm = 25), position = null))
        check(ok(AprsFilter(maxKm = 10), me = null)) { "An unknown own position must not hide stations" }
        check(ok(AprsFilter(category = AprsCategory.WEATHER)) && !ok(AprsFilter(category = AprsCategory.MOBILE)) && !ok(AprsFilter(category = AprsCategory.MOBILE), position = null))

        var trail = appendTrail(emptyList(), own)
        check(appendTrail(trail, own.copy(comment = "again")).size == 1)
        repeat(100) { trail = appendTrail(trail, own.copy(lat = 44.0 + it / 100.0 + .001)) }
        check(trail.size == 60 && trail.last().lat > 44.9)
    }

    @JvmStatic fun main(args: Array<String>) {
        log(); tuning(); aprs()
        println("PASS v0.24: event log content, SDR tuning steps, APRS filters, bearings, symbols and tracks")
    }
}
