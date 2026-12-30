package ro.radioiot.control

object PlayerBarV73Test {
    @JvmStatic fun main(args: Array<String>) {
        check(PlayerText.title(439_075_000, RxMode.NFM, "RTL-SDR") == "439.0750 MHz • NFM • RTL-SDR"); check(PlayerText.title(98_500_000, RxMode.SPECTRUM, "") == "98.5000 MHz")
        fun s(m: RxMode = RxMode.NFM, on: Boolean = true, level: Float? = -40.4f, sq: Float = -100f, over: Boolean = false) = PlayerText.state(m, on, level, sq, over)
        check(s() == "Se aude • -40 dBFS" && s(level = null) == "Se aude"); check("sunet oprit" in s(on = false)); check("fără sunet" in s(RxMode.SPECTRUM, false))
        check("squelch" in s(level = -90f, sq = -80f) && "Se aude" in s(level = -70f, sq = -80f)); check("prea puternic" in s(over = true, on = false))
        println("PASS: player bar")
    }
}
