package ro.radioiot.control

object LogTrailV62Test {
    @JvmStatic fun main(args: Array<String>) {
        fun eq(a: Any?, b: Any?) = check(a == b) { "$a != $b" }
        // Labels keep their sense, without callsigns and places.
        eq(LogTrail.label("Răspunde lui YO0ABC-7"), "Răspunde lui [indicativ]"); eq(LogTrail.label("Locator KN00AA11"), "Locator [locator]")
        listOf("Pornește", "FT8 14.074", "QO-100", "30 s", "WFM\n99,5 MHz").forEach { eq(LogTrail.label(it), it.replace('\n', ' ')) }
        check(LogTrail.label("x".repeat(200)).length <= 61)
        LogTrail.tap("Pornește"); LogTrail.step("SDR MESAJ", "fără aplicație") // harmless before the start
        // A counter that advances is one message, a new text is another.
        check(LogTrail.fresh("T", "Scanez 1 din 40") && !LogTrail.fresh("T", "Scanez 2 din 40") && LogTrail.fresh("T", "Scanare oprită") && LogTrail.fresh("U", "Scanare oprită"))
        // Messages of a receiver that did not start count as problems.
        listOf("Niciun receptor conectat. Leagă un HackRF sau RTL-SDR prin USB.", "Leagă RTL-SDR prin USB, cu adaptor OTG", "Conectează un singur RTL-SDR", "Acces USB RTL-SDR refuzat", "Consolă: Nu există conexiune").forEach { check(AppLog.soundsLikeFailure(it)) { "Missed: $it" } }
        listOf("Niciun receptor USB conectat acum.", "Aștept permisiunea USB RTL-SDR…", "Conectat: RTL-SDR", "Oprit").forEach { check(!AppLog.soundsLikeFailure(it)) { "False alarm: $it" } }
        // Running reception: healthy, dead, slow, overloaded, silent.
        eq(LogTrail.reception(2.39e6, 2400000, .0, true, 5), null); eq(LogTrail.reception(2.39e6, 2400000, .0, false, 0), null)
        val faults = listOf(LogTrail.reception(0.0, 2400000, .0, true, 5), LogTrail.reception(1.2e6, 2400000, .0, true, 5), LogTrail.reception(2.4e6, 2400000, .3, true, 5), LogTrail.reception(2.4e6, 2400000, .0, true, 0))
        check(faults.all { it != null } && faults.toSet().size == 4) { "$faults" }
        // The newest events survive a cut.
        eq(AppLog.newestFirst("a\nb\n\nc\n"), "c\nb\na")
        println("Log trail: labels, repeated messages, receiver faults, order: OK")
    }
}
