package ro.radioiot.control

import java.io.File

/** Repeater list, band plan and AMSAT reports for the ISS. */
object HamListsV40Test {
    private fun <T> same(name: String, want: T, got: T) = check(want == got) { "$name: expected $want, got $got" }
    @JvmStatic fun main(args: Array<String>) {
        val file = listOf("app/src/main/assets", "src/main/assets", "../app/src/main/assets").map { File(it, Repeater.ASSET) }.first { it.isFile }
        val raw = file.readLines().filter { !it.startsWith("#") }; val all = file.bufferedReader().useLines { Repeater.parse(it) }
        same("every row is read", raw.size, all.size); check(all.size > 200)
        check(all.all { it.lat in 43.4..48.5 && it.lon in 20.0..30.0 && Regex("\\d{4}-\\d\\d-\\d\\d").matches(it.until) }) { "bad coordinates or date" }
        val fm = Repeater.parse(sequenceOf("YO0AA-1\tProbă\t145650000\t145050000\t45.00\t25.00\t8K50F3E\t2028-01-01\tR")).single()
        same("shift", "ecart −0,6 MHz", fm.shift()); same("listen on the output", 145_650_000L, fm.listen); same("FM", Repeater.Kind.FM, fm.kind)
        same("digital", Repeater.Kind.DIGITAL, fm.copy(emission = "7K60FXE").kind); same("APRS", Repeater.Kind.APRS, fm.copy(tx = 144_800_000).kind); same("unknown stays unknown", Repeater.Kind.OTHER, fm.copy(emission = "").kind)
        check("CTCSS nu apare" in fm.details(null, "2026-12-25") && "nu arată că stația emite" in fm.details(null, "2026-12-25"))
        check(fm.valid("2028-01-01") && !fm.valid("2028-01-02") && "expirat" in fm.line(null, "2028-01-02"))
        check(!fm.swapped); val back = fm.copy(tx = 145_050_000, rx = 145_650_000); check(back.swapped && "inversate" in back.details(null, "2026-12-25"))
        same("three decimals", "145,650", Repeater.mhz(145_650_000)); same("full precision", "145,6125", Repeater.mhz(145_612_500)); same("cross band", "intrare pe 438,500 MHz", fm.copy(rx = 438_500_000).shift())
        val far = fm.copy(call = "YO0BB-1", lat = 47.0); val list = listOf(far, fm)
        fun pick(q: String = "", band: String? = null, day: String = "2026-12-25", old: Boolean = false, from: Pair<Double, Double>? = 45.0 to 25.0) = Repeater.pick(list, q, band, null, old, day, from).map { it.call }
        same("nearest first", listOf("YO0AA-1", "YO0BB-1"), pick()); same("by call", listOf("YO0BB-1"), pick("0bb")); same("by frequency", 2, pick("145,65").size); same("other band", 0, pick(band = "70 cm").size)
        same("expired hidden", 0, pick(day = "2030-01-01").size); same("expired on request", 2, pick(day = "2030-01-01", old = true).size)
        println("PASS: repeater list")

        for (b in HamPlan.bands) { val p = HamPlan.parts(b); same("${b.name} start", b.low, Math.round(p.first().low * 1000)); same("${b.name} end", b.high, Math.round(p.last().high * 1000)); p.zipWithNext { x, y -> same("${b.name} gap at ${x.high}", x.high, y.low) } }
        same("bands covered", HamBands.all.filter { it.high <= 440_000_000 }.map { it.name }, HamPlan.bands.map { it.name })
        check("apel FM" in HamPlan.explain(145_500_000)); check("balize" in HamPlan.explain(14_100_000)); check("Telegrafie" in HamPlan.explain(7_010_000)); check("cel mult 200 Hz" in HamPlan.explain(7_010_000)); check("nu este" in HamPlan.explain(100_000_000)); check("nu este inclus" in HamPlan.explain(1_250_000_000))
        println("PASS: band plan")

        val now = 1_798_200_000_000L
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'").apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        fun row(h: Int, r: String) = """{"name":"ISS_[UHF_Digi]","reported_time":"${iso.format(now - h * 3_600_000L)}","callsign":"N0CALL","report":"$r","grid_square":"KN44"}"""
        val u = IssReports.radios[0]
        val l = IssReports.parse("[" + listOf(row(30, "Heard"), row(2, "Not Heard"), row(5, "Not Heard"), row(1, "Telemetry Only"), """{"report":"Heard","reported_time":"x"}""").joinToString(",") + "]")
        same("usable reports", 3, l.size); val s = IssReports.line(u, l, now); check("auzit ultima dată acum" in s && "KN44" in s && "2 rapoarte" in s) { s }; check("N0CALL" !in s)
        check("neauzit" in IssReports.line(u, l.filter { !it.heard }, now)); check("niciun raport" in IssReports.line(u, emptyList(), now)); check("%5BUHF_Digi%5D" in IssReports.url(u.key))
        println("PASS: ISS reports")
    }
}
