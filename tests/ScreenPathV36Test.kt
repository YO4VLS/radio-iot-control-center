package ro.radioiot.control

object ScreenPathV36Test {
    @JvmStatic fun main(args: Array<String>) {
        val p = ScreenPath(3); check(p.back() == null)
        p.leave("Acasă", 40, "group:Radio"); p.leave("group:Radio", 0, "APRS"); p.leave("APRS", 120, "Sateliți")
        check(p.back() == ("APRS" to 120) && p.back() == ("group:Radio" to 0) && p.back() == ("Acasă" to 40) && p.back() == null) { "Back does not follow the path" }
        p.leave("A", 0, "B"); p.leave("B", 0, "Acasă"); check(p.back() == null) { "Going home starts a new path" }
        for (i in 0..9) p.leave("s$i", i, "s${i + 1}"); check(p.back()?.first == "s9" && p.back()?.first == "s8" && p.back()?.first == "s7" && p.back() == null) { "Path must stay bounded" }
        println("Back along the visited screens: OK")
    }
}
