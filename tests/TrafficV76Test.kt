package ro.radioiot.control

import kotlin.math.abs

/** AIS and ADS-B in words. The messages are the public samples used by the pyais, gpsd and pyModeS projects. */
object TrafficV76Test {
    private fun <T> same(got: T, want: T) = check(got == want) { "$got instead of $want" }
    private fun near(got: Double?, want: Double, by: Double) = check(got != null && abs(got - want) <= by) { "$got instead of $want" }
    /** Six-bit armour of AIVDM sentences; [fill] is the number of added bits. */
    private fun ais(s: String, fill: Int = 0): ByteArray { val bits = s.flatMap { c -> var v = c.code - 48; if (v > 40) v -= 8; (5 downTo 0).map { (v shr it) and 1 } }.dropLast(fill)
        return ByteArray(bits.size / 8) { i -> (0..7).fold(0) { a, k -> (a shl 1) or bits[i * 8 + k] }.toByte() } }
    private fun ship(s: String, fill: Int = 0) = AisWords.read(ais(s, fill)) ?: error("Not decoded: $s")
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    private fun air(s: String) = AdsbWords.read(hex(s)) ?: error("Not decoded: $s")
    private fun TrafficNews.fact(k: String) = facts.firstOrNull { it.first == k }?.second

    /** The message as a frequency-shifted carrier at [at] Hz, in unsigned IQ. */
    private fun radio(m: ByteArray, rate: Int, at: Double): ByteArray {
        var crc = 0xffff; for (v in m) for (i in 0..7) { val mix = (crc xor (v.toInt() ushr i)) and 1; crc = crc ushr 1; if (mix != 0) crc = crc xor 0x8408 }; crc = crc xor 0xffff
        val bits = ArrayList<Int>(); repeat(120) { bits += it % 2 }; val flag = listOf(0, 1, 1, 1, 1, 1, 1, 0); bits += flag; var ones = 0
        for (v in m + byteArrayOf(crc.toByte(), (crc ushr 8).toByte())) for (i in 0..7) { val b = (v.toInt() ushr i) and 1; bits += b; ones = if (b == 1) ones + 1 else 0; if (ones == 5) { bits += 0; ones = 0 } }; bits += flag; repeat(60) { bits += it % 2 }
        var sign = 1; val levels = bits.map { if (it == 0) sign = -sign; sign }; val n = (levels.size * rate / 9600L).toInt(); val out = ByteArray(n * 2); var phase = 0.0; var f = 0.0
        for (i in 0 until n) { f += (levels[(i * 9600L / rate).toInt()] * 2400.0 - f) * .06; phase += 2 * Math.PI * (at + f) / rate; out[2 * i] = Math.round(127.5 + 60 * Math.cos(phase)).toInt().toByte(); out[2 * i + 1] = Math.round(127.5 + 60 * Math.sin(phase)).toInt().toByte() }
        return out }

    @JvmStatic fun main(args: Array<String>) {
        ship("15M67FC000G?ufbE`FepT@3n00Sa").let { same(it.id, "366053209"); near(it.lat, 37.802118, 1e-6); near(it.lon, -122.341618, 1e-6); near(it.course, 219.3, 1e-6); same(it.speed, 0.0); same(it.fact("Stare"), "manevră limitată"); same(it.fact("Cap"), "1°"); same(AisWords.country(it.id), "US") }
        ship("15NPOOPP00o?b=bE`UNv4?w428D;").let { same(it.course, null); same(it.fact("Cap"), null); same(it.fact("Întoarcere"), null) }
        ship("403OtVAv>lba;o?Ia`E`4G?02H6k").let { same(it.id, "003669145"); near(it.lat, 37.7943, 1e-4); same(it.fact("Ora stației"), "09.11.2019 10:41 UTC"); same(it.kind, "stație de coastă"); same(AisWords.country(it.id), "US") }
        ship("55?MbV02;H;s<HtKR20EHE:0@T4@Dn2222222216L961O5Gf0NSQEp6ClRp888888888880", 2).let { same(it.name, "EVER DIADEM"); same(it.kind, "cargou"); same(it.fact("Indicativ radio"), "3FOF8"); same(it.fact("Destinație"), "NEW YORK"); same(it.fact("Pescaj"), "12,2 m"); same(it.fact("Dimensiuni"), "295 × 32 m") }
        ship("91b55wi;hbOS@OdQAC062Ch2089h").let { same(it.id, "111232511"); same(it.fact("Altitudine"), "303 m"); same(it.speed, 42.0); near(it.lat, 58.144, 1e-5); same(it.glyph, '^'); same(AisWords.country(it.id), "GB") }
        same(ship(">5?Per18=HB1U:1@E=B0m<L", 2).fact("Mesaj de siguranță"), "RCVD YR TEST MSG")
        ship("B5NJ;PP005l4ot5Isbl03wsUkP06").let { same(it.id, "367430530"); near(it.lat, 37.79, .006); near(it.lon, -122.27, .006) }
        ship("C5N3SRgPEnJGEBT>NhWAwwo862PaLELTBJ:V00000000S0D:R220").let { same(it.name, "CAPT.J.RIMES"); same(it.kind, "cargou"); near(it.speed, 8.7, 1e-9); near(it.lat, 29.543695, 1e-6); same(it.fact("Dimensiuni"), "26 × 8 m") }
        ship("E4eHJhPR37q0000000000000000KUOSc=rq4h00000a@20", 4).let { same(it.name, "DFO2"); same(it.fact("Marcaj"), "punct de referință"); near(it.lat, 48.65457, 1e-5); near(it.lon, -123.429155, 1e-5); same(it.kind, "semn de navigație") }
        ship("H52KMeDU653hhhi0000000000000").let { same(it.id, "338091445"); same(it.kind, "ambarcațiune de agrement"); same(it.fact("Fabricant"), "FEC") }
        ship("H8=;nnT000000000000000Wg8Jb0").let { same(it.fact("Dimensiuni"), "773 × 68 m") }
        ship("H>W@vFTe6??406t2??21J0Wg8Jb0").let { same(it.fact("Nava de care ține"), "666666666"); same(it.fact("Dimensiuni"), null); same(it.fact("Indicativ radio"), "BOOBAZ"); same(it.kind, "navă rapidă") }
        // A damaged or shortened message gives nothing, and an unknown type tells only the sender.
        same(AisWords.read(ais("15M67FC000G?ufbE`FepT@3n00Sa").copyOf(20)), null); check(AisDecoder.parse(ais("702R5`hwCjq8"))!!.contains("doar antet"))
        same(AisWords.country("970123456"), null); same(AisWords.country("264000001"), "RO"); same(AisWords.shipType(81), "tanc petrolier sau chimic, marfă periculoasă categoria A"); same(AisWords.shipType(150), "")

        same(air("8D406B902015A678D4D220AA4BDA").name, "EZY85MH")
        air("8D40058B58C901375147EFD09357").let { same(it.id, "40058B"); same(it.altitude, 39000); check(it.cpr != null) }
        air("8D485020994409940838175B284F").let { near(it.speed, 159.0, .6); near(it.course, 182.88, .1); same(it.fact("Urcă sau coboară"), "coboară 832 ft/min (4,2 m/s)") }
        // Speed through the air is not the speed over the ground.
        air("8DA05F219B06B6AF189400CBC33F").let { same(it.speed, null); near(it.course, 243.98, .1); same(it.fact("Viteză față de aer (TAS)"), "375 kn"); check(it.fact("Urcă sau coboară")!!.startsWith("coboară 2304")) }
        air("8FC8200A3AB8F5F893096B000000").let { near(it.speed, 19.0, .01); near(it.course, 42.2, .1); check(it.ground); val p = AdsbWords.near(it.cpr!!, -43.5 to 172.5)!!; near(p.first, -43.48564, 1e-4); near(p.second, 172.53942, 1e-4) }
        air("8DA2C1B6E112B600000000760759").let { same(it.fact("Cod transponder"), "6513"); same(it.alarm, "") }
        air("8DA05629EA21485CBF3F8CADAEEB").let { same(it.fact("Altitudine aleasă"), "16992 ft"); same(it.fact("Presiune reglată"), "1012,8 hPa"); same(it.fact("Cap ales"), "67°") }
        same(AdsbWords.squawkAlarm("7700"), "Cod 7700: urgență"); same(AdsbWords.squawkAlarm("1000"), null)
        val odd = air("8D40058B58C904A87F402D3B8C59"); val even = air("8D40058B58C901375147EFD09357")
        AdsbWords.pair(even.cpr!!, odd.cpr!!, true)!!.let { near(it.first, 49.81755, 1e-4); near(it.second, 6.08442, 1e-4) }; AdsbWords.near(even.cpr, 49.0 to 6.0)!!.let { near(it.first, 49.82410, 1e-4); near(it.second, 6.06785, 1e-4) }
        AdsbWords.near(air("8D06A15358BF17FF7D4A84B47B95").cpr!!, 30.508474576271183 to 36.000000000000003)!!.let { near(it.first, 30.50540, 1e-4); near(it.second, 33.44787, 1e-4) }

        // The list: one message gives no place, a pair does, and an old half is not used.
        val book = TrafficBook(3); val hz = 1_090_000_000L; book.add(even, hz, 0); same(book.list(false, 0).single().lat, null); book.add(odd, hz, 11_000); same(book.list(false, 11_000).single().lat, null); book.add(even, hz, 12_000)
        book.list(false, 12_000).single().let { near(it.lat, 49.82410, 1e-4); near(it.lon, 6.06785, 1e-4); same(it.altitude, 39000); same(it.count, 3); same(it.channels, listOf(hz)); same(it.trail.size, 1) }
        book.add(odd, hz, 13_000); near(book.list(false, 13_000).single().lat, 49.81755, 1e-4); same(book.list(false, 13_000).single().trail.size, 2)
        // Emergency on, then off again.
        book.add(TrafficNews(false, "40058B", alarm = "Urgență generală"), hz, 14_000); same(book.list(false, 14_000).single().alarm, "Urgență generală"); book.add(even, hz, 14_500); check(book.list(false, 14_500).single().alarm != null); book.add(TrafficNews(false, "40058B", alarm = ""), hz, 15_000); same(book.list(false, 15_000).single().alarm, null)
        same(book.list(true, 15_000).size, 0); same(book.list(false, 15_000 + TrafficBook.PLANE_MS + 1).size, 0)
        // Name and position of a ship come in different messages and on both channels.
        val sea = TrafficBook(3); sea.add(TrafficNews(true, "264000001", "TEST", "cargou", 's'), 161_975_000, 0); sea.add(TrafficNews(true, "264000001", glyph = 's', lat = 44.1, lon = 28.7, speed = 9.5, course = 90.0), 162_025_000, 5000)
        sea.list(true, 5000).single().let { same(it.title, "TEST"); same(it.lat, 44.1); same(it.channels.map(TrafficBook::channel), listOf("AIS 1 • 161,975 MHz", "AIS 2 • 162,025 MHz")); same(Traffic.line(it), "cargou • 9,5 kn • E") }
        sea.add(TrafficNews(true, "264000001", lat = 0.0, lon = 0.0), 162_025_000, 6000); same(sea.list(true, 6000).single().lat, 44.1)
        for (i in 1..5) sea.add(TrafficNews(true, "26400010$i"), 161_975_000, 6000L + i); same(sea.list(true, 7000).size, 3)
        check(Traffic.aprs("N0CALL>APRS,WIDE1-1:!4404.00N/02606.00E>Test").startsWith("N0CALL • ")); same(Traffic.aprs("garbage"), "garbage")
        // Both channels from one recording: the second is 50 kHz away from the first, as in the receiver.
        val twin = ArrayList<TrafficNews>(); val one = ArrayList<TrafficNews>(); val iq = radio(ais("15M67FC000G?ufbE`FepT@3n00Sa"), 1_024_000, 200_000.0)
        for ((offset, into) in listOf(200_000.0 to twin, 150_000.0 to one)) { val d = SdrDemodulator(1_024_000, RxMode.NFM, offset, null, AisDecoder({ into += it }) {}); for (at in iq.indices step 16384) d.process(iq.copyOfRange(at, minOf(iq.size, at + 16384)), 1f) }
        same(twin.map { it.id }, listOf("366053209")); same(one.size, 0)
        println("PASS: AIS and ADS-B in words, positions, channels, alarms and expiry")
    }
}
