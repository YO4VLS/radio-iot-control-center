package ro.radioiot.control

/** When the position is read with the application closed, and what the user is told about it. */
object OwnPlaceV60Test {
    private fun check(name: String, ok: Boolean) { if (!ok) throw AssertionError(name); println("PASS: $name") }
    @JvmStatic fun main(args: Array<String>) {
        val o = OwnPlace; fun w(forecast: Boolean = false, met: Boolean = false, alerts: Boolean = false, follows: Boolean = false, sat: Boolean = false, prop: Boolean = false) = o.wanted(forecast, met, alerts, follows, sat, prop)
        check("nothing switched on, nothing read", !w(met = true, follows = true)); check("forecast in the background", w(forecast = true, met = true)); check("weather warnings", w(alerts = true, met = true))
        check("chosen town needs no position", !w(forecast = true, alerts = true, follows = true)); check("satellite alerts", w(follows = true, sat = true)); check("propagation alerts", w(follows = true, prop = true))
        check("typed locator needs no position", !w(sat = true, prop = true))
        check("the question names every service", listOf("MET Norway", "WSPR.live", "PSK Reporter", "adresa IP", "1 km").all { it in o.TEXT }); check("APRS is excluded", "nu se publică în APRS" in o.TEXT)
        check("not allowed", "nu permite" in o.state(false, false, true, true)); check("typed", "scris de tine" in o.state(true, true, false, true)); check("only while open", "cât este deschisă" in o.state(true, false, true, true))
        check("read when closed", "30 de minute" in o.state(true, true, true, true)); check("not read without need", "nu se citește" in o.state(true, true, true, false))
        val u = WeatherUpdates; check("forecast follows the phone", "după poziția telefonului" in u.state(true, 0, "", 1, true)); check("otherwise the last place", "ultimul loc cunoscut" in u.state(true, 0, "", 1))
        println("OwnPlaceV60Test PASS")
    }
}
