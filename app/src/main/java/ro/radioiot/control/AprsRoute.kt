package ro.radioiot.control

/** The way a running tracker uses, and what is still needed before it can move to another one by itself. Pure. */
object AprsRoute {
    const val NET = 0; const val RADIO = 1; const val BOTH = 2
    enum class Step { STAY, STATION, ASK_TX, PASSCODE, MOVE }
    fun of(rf: Boolean, net: Boolean) = if (rf && net) BOTH else if (rf) RADIO else NET
    /** Way that fits what the owner chose in "Cum folosesc APRS": 0 the phone, 1 and 2 a station, 3 the receiver, which works beside any way. */
    fun agreed(use: Int, way: Int) = when (use) { 0 -> NET; 1, 2 -> way.coerceAtLeast(RADIO); else -> way }
    /** [publish]: the position is to be sent on the new way. Transmitting is asked once for the same station, path and interval. */
    fun next(now: Int, to: Int, station: Boolean, publish: Boolean, txAllowed: Boolean, passcode: Boolean) = when {
        now == to -> Step.STAY
        to != NET && !station -> Step.STATION
        to != NET && publish && !txAllowed -> Step.ASK_TX
        to != RADIO && publish && !passcode -> Step.PASSCODE
        else -> Step.MOVE }
    /** What the permission to transmit was given for; anything else has to be asked again. */
    fun allowed(c: TrackerConfig) = c.rf?.let { "${c.call}|${it.tnc.store()}|${it.path}|${it.fixed}|${c.minutes}|${c.smart}|${c.symbol}|${c.comment}" }.orEmpty()
    fun title(way: Int) = when (way) { NET -> "Urmărire prin internet"; RADIO -> "Urmărire prin radio"; else -> "Urmărire prin internet și radio" }
    /** When the last packet left the application; it says nothing about its arrival. */
    fun sent(net: Long, radio: Long, now: Long): String { val n = if (net > 0) AprsTalk.heard(net, now) else ""; val r = if (radio > 0) AprsTalk.heard(radio, now) else ""
        return when { n.isEmpty() && r.isEmpty() -> ""; r.isEmpty() -> "trimis spre internet $n"; n.isEmpty() -> "predat stației $r"; n == r -> "trimis spre internet și predat stației $n"; else -> "trimis spre internet $n · predat stației $r" } }
}
