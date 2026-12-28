package ro.radioiot.control

object ScreenPathV36Test {
    @JvmStatic fun main(args: Array<String>) {
        val p = ScreenPath(3); check(p.back() == null)
        p.leave("Acasă", 40, "group:Radio"); p.leave("group:Radio", 0, "APRS"); p.leave("APRS", 120, "Sateliți")
        check(p.back() == ("APRS" to 120) && p.back() == ("group:Radio" to 0) && p.back() == ("Acasă" to 40) && p.back() == null) { "Back does not follow the path" }
        p.leave("A", 0, "B"); p.leave("B", 0, "Acasă"); check(p.back() == null) { "Going home starts a new path" }
        for (i in 0..9) p.leave("s$i", i, "s${i + 1}"); check(p.back()?.first == "s9" && p.back()?.first == "s8" && p.back()?.first == "s7" && p.back() == null) { "Path must stay bounded" }
        // Forward, as in a browser: it goes on again until another page is opened.
        val d = ScreenPath(); d.leave("Acasă", 5, "SDR", true); d.leave("SDR", 7, "APRS", true); check(!d.canForward && d.back("APRS", 9) == ("SDR" to 7) && d.canForward && d.forward("SDR", 8) == ("APRS" to 9) && !d.canForward && d.back("APRS", 9) == ("SDR" to 8)) { "Forward does not follow the path" }
        d.leave("SDR", 1, "Meteo", true); check(!d.canForward && d.forward("Meteo", 0) == null) { "A new page ends the way forward" }; d.leave("Meteo", 3, "Acasă", true); check(d.back("Acasă", 0) == ("Meteo" to 3)) { "On the desktop Back works from home too" }
        println("Back along the visited screens: OK")
    }
}
