package ro.radioiot.control

object AprsReadableV36Test {
    private fun <T> same(name: String, want: T, got: T) = check(want == got) { "$name: expected $want, got $got" }
    private fun raw(s: String) = String(s.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
    @JvmStatic fun main(args: Array<String>) {
        // UTF-8 text arrives as one char per byte; the packet itself must stay untouched for gating.
        same("degree", "T:7.5°C", AprsText.show(raw("T:7.5°C"))); same("diacritics", "Stația țării", AprsText.show(raw("Stația țării"))); same("latin", "7°C", AprsText.show("7\u00b0C"))
        same("twice", "7°C", AprsText.show(AprsText.show(raw("7°C")))); same("ascii", "abc", AprsText.show("abc")); same("cut", "ab", AprsText.show(raw("abț").dropLast(1)))
        val line = "TEST1>APRS:>" + raw("cald °"); same("gate bytes", line, AprsProtocol.parse(line)!!.line())
        same("message", "salut ș", AprsProtocol.readMessage(":TEST1    :" + raw("salut ș") + "{12")!!.text)

        fun wx(info: String) = AprsWx.parse(AprsPacket("TEST1", "APRS", emptyList(), info))!!
        val a = wx("@230630z4400.00N/02800.00E_171/001g002t046h96b10180" + raw("WX: T:7.5°C"))
        same("direction", 171, a.windDirection); same("humidity", 96.0, a.humidity); same("pressure", 1018.0, a.pressureHpa); same("note", "WX: T:7.5°C", a.note)
        check(kotlin.math.abs(a.temperatureC!! - 7.78) < .01 && kotlin.math.abs(a.windMps!! - .447) < .01)
        val o = wx(";LRTC     *230630z4503.77N/02842.87E_.../001g...t036h00b10180T:2C")
        same("variable wind", null, o.windDirection); same("h00", 100.0, o.humidity); same("no gust", null, o.gustMps); check(o.windMps != null)
        same("snow is not wind", null, wx("!4400.00N/02800.00E_t050s010").windMps)
        same("positionless", 220, wx("_10090556c220s004g005t077").windDirection)
        same("words", "sud", AprsFacts.direction(171)); same("north", "nord", AprsFacts.direction(360)); same("brief", "2,2 °C • vânt calm • 1018 hPa", AprsFacts.brief(o))

        // The airport is named only when the object is really there.
        same("airport", "Aeroportul Tulcea „Delta Dunării”", Airports.match("LRTC", 45.0628, 28.7145)?.title); same("elsewhere", null, Airports.match("LRTC", 44.4, 26.1)); same("unknown", null, Airports.match("TEST", 45.0, 28.0))
        check(Airports.byCode.size > 200 && Airports.byCode.values.all { it.lat in 30.0..72.0 && it.lon in -10.0..50.0 && it.name.isNotBlank() })

        same("altitude", 100, AprsFacts.altitude("test/A=000328")); same("frequency", "145,650 MHz, ton 79 Hz, decalaj -0,6 MHz", AprsFacts.frequency("145.650MHz T079 -060 Repetor")); same("none", null, AprsFacts.frequency("fara"))
        same("clean", "Salut", AprsFacts.words("PHG2360/Salut/A=000100")); same("ssid", null, AprsFacts.ssid("TEST1"))
        println("APRS readable text, weather and airports: OK")
    }
}
