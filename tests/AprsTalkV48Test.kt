package ro.radioiot.control

/** Conversations, message states and the short sentences of the APRS page. Invented callsigns only. */
object AprsTalkV48Test {
    private fun <T> same(got: T, want: T) = check(got == want) { "$got instead of $want" }
    private fun out(to: String, text: String, id: String, state: String, at: Long, tries: Int = 1) = AprsOutgoing(AprsPacket("N1CALL-7", "APZRIO", listOf("TCPIP*"), AprsProtocol.message(to, text, id)), to, id, false, state, tries, at)
    private const val SENT = "Predat conexiunii; ACK așteptat"

    @JvmStatic fun main(args: Array<String>) {
        val t = 1_000_000_000L
        // Two conversations, the newest first, each in the order of time, with sent and received messages together.
        val inc = listOf(AprsIncoming("N0ABC-9", "Salut", "1", t), AprsIncoming("N0ABC-9", "Te aud", "2", t + 200), AprsIncoming("N0DEF", "73", null, t + 50))
        val sent = listOf(out("N0ABC-9", "Bine", "11", "ACK primit de la N0ABC-9", t + 100), out("N0DEF", "Acasa?", "12", SENT, t + 300))
        val l = AprsTalk.threads(inc, sent, mapOf("N0ABC-9" to t + 100), 0)
        same(l.map { it.call }, listOf("N0DEF", "N0ABC-9")); same(l[1].lines.map { it.text }, listOf("Salut", "Bine", "Te aud")); same(l[1].lines.map { it.out != null }, listOf(false, true, false))
        same(l.map { it.unread }, listOf(1, 1)); same(AprsTalk.threads(inc, sent, emptyMap(), t + 500).sumOf { it.unread }, 0); same(AprsTalk.threads(emptyList(), emptyList(), emptyMap(), 0).size, 0)
        // The SSID separates stations of one callsign.
        same(AprsTalk.threads(listOf(AprsIncoming("N0ABC-7", "a", "1", t)) + inc, emptyList(), emptyMap(), 0).size, 3)

        // States, including one that never got an answer.
        fun state(s: String, tries: Int, age: Long) = AprsTalk.state(out("N0DEF", "x", "1", s, t, tries), t + age)
        same(state("ACK primit de la N0DEF", 1, 0), "confirmat ✓"); same(state("REJ primit", 1, 0), "refuzat de destinatar"); same(state(SENT, 1, 0), "aștept confirmarea"); same(state(SENT, 2, 60_000), "aștept confirmarea, încercarea 2")
        same(state(SENT, 3, 3_600_000), "neconfirmat, apasă ca să retrimiți"); same(state(SENT, AprsTalk.ATTEMPTS, 3_600_000), "neconfirmat")

        // The other station answers without a confirmation, from another device, or confirms inside its own message.
        val book = AprsBook()
        fun hear(info: String, from: String, at: Long) = book.add(AprsPacket(from, "APRS", listOf("TCPIP*"), info), false, at, "N1CALL-7")
        fun st(id: String) = AprsTalk.state(book.outgoing.getValue(id), t + 7_200_000)
        book.outgoing["21"] = out("N0ABC", "Unu", "21", SENT, t); book.outgoing["22"] = out("N0DEF", "Doi", "22", SENT, t); book.outgoing["23"] = out("N0ABC", "Trei", "23", SENT, t + 4_000_000)
        hear(AprsProtocol.message("N1CALL-7", "Te aud", "5"), "N0ABC-9", t + 2_700_000); same(st("21"), "ți-a răspuns ✓"); check(!book.outgoing.getValue("21").open); same(st("22"), "neconfirmat, apasă ca să retrimiți"); check(book.outgoing.getValue("23").open) { "Sent after the answer" }
        hear(":N1CALL-7 :Da{8}22", "N0DEF", t + 100_000); same(st("22"), "confirmat ✓"); same(book.incoming.getValue("N0DEF:8").text, "Da"); hear(":N1CALL-7 :ACK23 ", "N0ABC", t + 4_100_000); same(st("23"), "confirmat ✓")
        // A stranger confirms nothing; a history written by an older version is corrected when it is read.
        book.outgoing["24"] = out("N0XYZ", "Patru", "24", SENT, t); hear(":N1CALL-7 :ack24", "N0ABC", t + 5_000); check(book.outgoing.getValue("24").open); book.outgoing["21"]!!.state = SENT; val again = AprsBook(); again.read(book.write()); check(again.outgoing.getValue("21").answered && again.outgoing.getValue("24").open)

        // What is typed becomes something APRS accepts.
        same(AprsTalk.plain("  Mulțumesc, „73” – și ție… {|~\n😀"), "Multumesc, \"73\" - si tie..."); same(AprsTalk.plain("ĂÂÎȘȚ ăâîșț şţ"), "AAIST aaist st"); same(AprsTalk.plain("😀"), "")
        val long = AprsTalk.plain("ș".repeat(AprsTalk.LIMIT)); AprsProtocol.message("N0DEF", long, "1"); check(runCatching { AprsProtocol.message("N0DEF", long + "s", "1") }.isFailure) { "Too long accepted" }
        same(AprsTalk.parse(AprsTalk.format(mapOf("N0ABC-9" to t))), mapOf("N0ABC-9" to t)); same(AprsTalk.parse(""), emptyMap()); same(AprsTalk.parse("[1"), emptyMap()); same(AprsTalk.parse(AprsTalk.format((1..150).associate { "N$it" to it.toLong() })).keys.minOf { it.drop(1).toInt() }, 51)

        // Counts follow the Romanian rule for numbers.
        same(listOf(0, 1, 2, 19, 20, 101, 119, 120).map(AprsTalk::count), listOf("0 stații", "o stație", "2 stații", "19 stații", "20 de stații", "101 stații", "119 stații", "120 de stații"))
        same(AprsTalk.chip(4, AprsFilter(maxAgeMinutes = 60)), "4 stații · ultima oră"); same(AprsTalk.chip(1, AprsFilter(source = "RF")), "o stație · oricând · filtrate"); same(AprsTalk.chip(2, AprsFilter(maxAgeMinutes = 360)), "2 stații · ultimele 6 ore")
        same(AprsTalk.position(0, 5, false), "La 5 minute, din GPS"); same(AprsTalk.position(1, 30, false), "La 30 de minute, stație fixă"); same(AprsTalk.position(0, 5, true), "Adaptiv, cel mult 5 min, din GPS")
        same(AprsTalk.heard(t, t + 10_000), "chiar acum"); same(AprsTalk.heard(t, t + 240_000), "acum 4 min")

        // Facts of the station card, from packets as they are received.
        fun station(info: String, from: String = "IS"): AprsStation { val p = AprsPacket("N0ABC-9", "APRS", emptyList(), info); return AprsStation(p, AprsProtocol.position(p), from, t, t) }
        val me = AprsPosition(45.0, 25.0, '/', '>'); val car = station("!4506.00N/02500.00E>180/029In drum")
        same(car.position!!.course to car.position!!.speedKnots, 180 to 29); same(AprsTalk.facts(car, me), listOf("11 km" to "spre nord", "54 km/h" to "merge spre sud", "Internet" to "nu prin radio"))
        same(AprsTalk.facts(station("!4506.00N/02500.00E>000/000", "RF"), null), listOf("—" to "poziția mea lipsește", "oprită" to "0 km/h", "Radio" to "auzită direct sau repetată"))
        val wx = station("!4500.00N/02500.00E_180/005g010t053h60b10180"); same(wx.position!!.speedKnots, null); same(AprsTalk.facts(wx, me)[0].first, "aici"); same(AprsTalk.facts(wx, me)[1], "11,7 °C" to "temperatură")
        same(station("!4500.00N/02500.00E-Acasa").position!!.speedKnots, null); same(AprsTalk.facts(station(">Doar text"), me).size, 2)

        // A message repeated by its sender keeps its first time; the same number used later is a new message.
        val b = AprsBook(); fun hear(text: String, at: Long) = b.add(AprsPacket("N0ABC-9", "APRS", emptyList(), ":N1CALL-7 :$text{5"), false, at, "N1CALL-7")
        hear("Salut", t); hear("Salut", t + 60_000); same(b.incoming.values.single().at, t); hear("Altceva", t + 90_000); same(b.incoming.values.single().at, t + 90_000); hear("Altceva", t + 90_000 + 4 * 3_600_000L); same(b.incoming.values.single().at, t + 90_000 + 4 * 3_600_000L)
        println("PASS: APRS conversations, message states, plain text, counters and station facts")
    }
}
