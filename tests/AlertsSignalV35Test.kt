package ro.radioiot.control

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

object AlertsSignalV35Test {
    private fun <T> same(name: String, want: T, got: T) = check(want == got) { "$name: expected $want, got $got" }
    @JvmStatic fun main(args: Array<String>) {
        // Audio inputs: the codes shown to the owner as "tip 15", 18, 25 and 28.
        check(AudioInputs.describe(15, "SM-X", "bottom", false).name.endsWith("jos") && AudioInputs.describe(15, "SM-X", "back", true).name.contains("sus"))
        same("no declared place", "Al doilea microfon al telefonului", AudioInputs.describe(15, "SM-X", "", true).name)
        for (t in listOf(16, 17, 18, 25, 28)) check(!AudioInputs.describe(t, "SM-X", "", false).useful) { "internal input $t offered" }
        same("USB name", "USB: Digirig", AudioInputs.describe(11, "Digirig", "", false).name); same("no name", "Bluetooth", AudioInputs.describe(7, " ", "", false).name)
        val mic = AudioInputs.describe(15, "", "bottom", false); val bt = AudioInputs.describe(7, "Statie", "", false); val usb = AudioInputs.describe(22, "Placa", "", false)
        same("USB first", 2, AudioInputs.recommended(listOf(mic, bt, usb))); same("Bluetooth next", 1, AudioInputs.recommended(listOf(mic, bt))); same("only microphones", null, AudioInputs.recommended(listOf(mic)))

        // Every suggested time must hold the whole picture, within the 320 s limit.
        same("automatic", 150, CaptureTime.seconds(0, null)); check(SstvRx.modes.isNotEmpty())
        for (m in SstvRx.modes) { val s = CaptureTime.seconds(0, m); check(s <= 320 && s >= minOf(320.0, CaptureTime.transmission(m))) { "${m.label}: $s s for ${CaptureTime.transmission(m)}" } }
        for (k in 1..11) check(CaptureTime.seconds(k, null) in 1..320); check(CaptureTime.seconds(11, null) >= 113 && CaptureTime.seconds(3, null) >= 30)
        same("words", "2 min 30 s", CaptureTime.words(150))

        // Mixing and rate conversion of imported audio.
        val pcm = PcmMono(2); val stereo = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putShort(1000).putShort(3000).putShort(-1000).putShort(-3000); stereo.flip(); pcm.add(stereo, 48000, 2, 2)
        same("stereo to mono", listOf<Short>(2000, -2000), pcm.finish().toList())
        val fl = PcmMono(2); val fb = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(.5f).putFloat(-2f); fb.flip(); fl.add(fb, 48000, 1, 4); same("float", listOf<Short>(16383, -32768), fl.finish().toList())
        val limited = PcmMono(1); limited.add(ByteBuffer.allocate(200_000), 48000, 1, 2); check(limited.full && limited.finish().size == 48000)
        val slow = PcmMono(3); slow.add(ByteBuffer.allocate(32000), 16000, 1, 2); check(abs(slow.finish().size - 48000) <= 48) { "16 kHz second" }

        // Sound over UDP on the loopback: the tone must arrive unchanged and the wait must end by itself.
        val port = DatagramSocket(0).use { it.localPort }.coerceAtLeast(1024); var said = ""
        val t = Thread { Thread.sleep(300); DatagramSocket().use { s -> var n = 0; repeat(48) { val b = ByteBuffer.allocate(2000).order(ByteOrder.LITTLE_ENDIAN); repeat(1000) { b.putShort((8000 * sin(2 * PI * 1000 * n++ / 48000)).toInt().toShort()) }; s.send(DatagramPacket(b.array(), 2000, InetAddress.getLoopbackAddress(), port)); Thread.sleep(2) } } }.apply { start() }
        val got = UdpAudio.capture(port, 1, false, { true }) { _, who -> if (who.isNotBlank()) said = who }; t.join()
        check(got.size == 48000 && got.withIndex().all { (i, v) -> v == (8000 * sin(2 * PI * 1000 * i / 48000)).toInt().toShort() }) { "UDP audio ${got.size}" }; check(said.isNotBlank())

        // Weather warnings.
        val z = TimeZone.getTimeZone("UTC"); val now = 1_770_000_000_000L; val h = 3_600_000L
        fun p(i: Int, temp: Double? = 10.0, wind: Double? = 2.0, gust: Double? = null, symbol: String = "cloudy", rain: Double? = 0.0) = MetPoint(now + i * h, temp, 50.0, 1013.0, wind, 0.0, gust, 50.0, symbol, rain, 1, null)
        val lim = WeatherLimits()
        check(WeatherAlerts.plan((0..17).map { p(it) }, lim, now, z).isEmpty()) { "calm day gives no warning" }
        val storm = WeatherAlerts.plan((0..17).map { p(it, if (it == 9) -3.0 else 10.0, 2.0, if (it == 5) 17.0 else 3.0, if (it in 4..6) "rainandthunder" else "cloudy", if (it in 4..8) 5.0 else 0.0) }, lim, now, z).associateBy { it.kind }
        same("kinds", setOf(AlertKind.STORM, AlertKind.WIND, AlertKind.FROST, AlertKind.RAIN), storm.keys)
        same("gust in km/h", "Vânt puternic: 61 km/h", storm[AlertKind.WIND]!!.title); same("start of storm", now + 4 * h, storm[AlertKind.STORM]!!.at); same("rain sum", "Ploaie multă: 25 mm", storm[AlertKind.RAIN]!!.title)
        check(WeatherAlerts.plan(listOf(p(30, -10.0)), lim, now, z).isEmpty()) { "beyond the horizon" }; check(WeatherAlerts.plan(listOf(p(1, null, null, null, "", null)), lim, now, z).isEmpty()) { "missing values are not zero" }
        // A six-hour total must not be added to the hours inside it.
        val six = MetPoint(now, 10.0, 50.0, 1013.0, 1.0, 0.0, null, 0.0, "rain", 12.0, 6, null); check(WeatherAlerts.plan(listOf(six) + (1..5).map { p(it, rain = 2.0) }, lim, now, z).isEmpty()) { "rain counted twice" }
        val w = storm[AlertKind.WIND]!!; val shown = listOf("${w.kind.id}:${w.at / h}"); check(!WeatherAlerts.isNew(w.copy(at = w.at + 2 * h), shown) && WeatherAlerts.isNew(w.copy(at = w.at + 13 * h), shown) && WeatherAlerts.isNew(storm[AlertKind.FROST]!!, shown))
        same("silent at night", listOf(1, 2, 2, 1, 0), listOf(AlertCenter.effective(2, true, true), AlertCenter.effective(2, true, false), AlertCenter.effective(2, false, true), AlertCenter.effective(1, false, false), AlertCenter.effective(0, false, true)))
        check(AlertKind.entries.map { it.id }.distinct().size == AlertKind.entries.size)

        // New devices.
        fun d(ip: String, name: String = "", mac: String = "") = SeenDevices.Item(ip, name, mac)
        var seen = SeenDevices(); seen.learn(listOf(d("192.0.2.1", "router"), d("192.0.2.5")), now); seen = SeenDevices.decode(seen.encode())
        check(listOf(d("192.0.2.1", "router"), d("192.0.2.5")).none { seen.fresh(it, now) }) { "the first scan is the starting point" }
        val later = listOf(d("192.0.2.9", "router"), d("192.0.2.5", "tv"), d("192.0.2.7"), d("192.0.2.1", "other")); same("known", listOf(true, true, false, false), later.map(seen::known))
        seen.learn(later, now + h); same("fresh", listOf(false, false, true, true), later.map { seen.fresh(it, now + h) }); check(later.none { seen.fresh(it, now + 26 * h) }); seen.learn(later, now + 2 * h); same("first time kept", now + h, seen.since(later[2]))
        check(SeenDevices.lasting("C0:00:00:00:00:01", false) && !SeenDevices.lasting("40:00:00:00:00:01", false) && SeenDevices.lasting("40:00:00:00:00:01", true)); check(SeenDevices.decode("broken").empty)

        // Lists copied from computers.
        val win = "Interface: 192.0.2.4 --- 0x5\n  192.168.137.12   02-00-5e-00-53-0a   dynamic\n  192.168.137.255  ff-ff-ff-ff-ff-ff   static\n  224.0.0.22  01-00-5e-00-00-16  static"
        same("Windows", listOf(BehindHost.Entry("192.168.137.12", "02:00:5E:00:53:0A")), BehindHost.parse(win))
        same("macOS", "02:00:5E:00:53:0A", BehindHost.parse("? (10.0.0.3) at 2:0:5e:0:53:a on bridge100 ifscope [bridge]").single().mac)
        same("Linux", 1, BehindHost.parse("172.17.0.2 dev docker0 lladdr 02:42:ac:11:00:02 REACHABLE\n172.17.0.3 dev docker0 FAILED").size)
        val (behind, near) = BehindHost.split(BehindHost.parse("10.0.0.2 lladdr 02:00:5e:00:53:01\n192.168.1.7 lladdr 02:00:5e:00:53:02"), setOf("192.168.1.7"), "192.168.1.4"); check(behind.single().ip == "10.0.0.2" && near.single().ip == "192.168.1.7")

        // Names of the networks to scan.
        same("Wi-Fi", "Wi-Fi: Exemplu" to 0, LanChoices.title("Wi-Fi client", "wlan0", true, "Exemplu", "")); same("hotspot", "Hotspotul creat de acest telefon: Telefonul meu" to 2, LanChoices.title("x", "swlan0", false, "Exemplu", "Telefonul meu"))
        check(LanChoices.title("Date mobile (RAT în Diagnostic telefon)", "rmnet0", true, "", "") == null && LanChoices.title("VPN", "tun0", true, "", "") == null && LanChoices.title("x", "rmnet1", false, "", "") == null)

        // Mobile network.
        fun cell(dbm: Int?, op: String = "Orange", sinr: Int? = null, on: Boolean = true, tech: String = "4G LTE") = CellReading(tech, on, op, dbm, null, sinr, 3, 1400, 7, 123456, 1, null, 5, "226-10")
        check(CellExplain.mismatch("Vodafone RO", "Vodafone", false, 1) == null && CellExplain.mismatch("", "Orange", false, 1) == null); val mm = CellExplain.mismatch("Vodafone RO", "Orange RO", false, 2)!!; check("al doilea SIM" in mm && "nu îl alege aplicația" in mm)
        check("folosită în comun de operatori" in CellExplain.mismatch("Vodafone RO", "Orange RO", false, 1, "Vodafone (226-01)")!! && "Cauze posibile" in CellExplain.mismatch("Vodafone RO", "Orange RO", false, 1, "Digi (226-05)")!!)
        same("PLMN", "226-10", CellExplain.plmn("22610")); same("PLMN name", "Orange (226-10)", CellExplain.network("226-10")); same("foreign", "310-260", CellExplain.network(CellExplain.plmn("310260"))); same("counts", "5G: 0 • 4G: 1 • 3G: 0 • 2G: 1", CellExplain.counts(listOf(cell(-90), cell(-80, tech = "2G GSM"))))
        fun s(place: String, dbm: Int?, op: String = "Orange", sinr: Int? = 10, tech: String = "4G LTE", lat: Double? = null) = SignalSample(now, place, if (dbm == null) "" else tech, if (dbm == null) "" else op, if (dbm == null) "" else "B3 • 1800 MHz", dbm, null, sinr, "celula 1", lat, lat)
        val l = listOf(s("Pod", -85), s("Pod", -87), s("Birou", -108), s("Birou", -112), s("Birou", null), s("Pivniță", null)); for (x in l) same("stored sample", x, SignalSurvey.parse(SignalSurvey.line(x)))
        val pl = SignalSurvey.places(l); same("best place", "Pod", pl[0].place); same("median", -86, pl[0].median); same("lost", 1, pl[1].lost); check("Pod" in SignalSurvey.advice(pl) && "routerul" in SignalSurvey.advice(pl))
        check("două locuri" in SignalSurvey.advice(emptyList()) && "alt loc" in SignalSurvey.advice(SignalSurvey.places(l.take(2)))); check("Vodafone" in SignalSurvey.advice(SignalSurvey.places(l + s("Pod", -70, "Vodafone") + s("Pod", -72, "Vodafone"))).substringAfter("Rețeaua cu semnal"))
        // A strong 2G signal is not a place for an LTE router.
        check("Pod" in SignalSurvey.advice(SignalSurvey.places(l + s("Garaj", -55, tech = "2G GSM") + s("Garaj", -55, tech = "2G GSM"))).lines()[0].substringBefore("•"))
        val head = SignalSurvey.Header("Telefon", "Vodafone", "Orange", "Strada Exemplu", "Se întrerup apelurile", false); val r = SignalSurvey.report(l, head, now)
        for (part in listOf("Fără semnal raportat: 2 din 6 (33%)", "Semnal slab sau foarte slab: 2 din 6", "Se întrerup apelurile", "Pivniță: fără semnal", "Telefonul nu este un aparat etalonat")) check(part in r) { "report lacks: $part\n$r" }
        val gps = listOf(s("Pod", -80, lat = 45.0)); check("45.0" !in SignalSurvey.csv(gps, false) && "45.0" in SignalSurvey.csv(gps, true) && "Punctul" !in SignalSurvey.report(gps, head, now)) { "position exported without consent" }

        // Real propagation reports.
        val (y, x) = HfLive.square("KN34AB"); same("only the square leaves", HfLive.square("KN34"), y to x); val q = HfLive.query(y, x); check("44.5" in q && "25.0" in q || "44.5" in q && "27.0" in q) { q }; check("INTERVAL 30 MINUTE" in q && !q.contains("KN34"))
        val json = """{"data":[{"band":7,"links":"80","far":"2","med":900,"best":5200,"place":"FN42"},{"band":14,"links":"60","far":"30","med":2500,"best":9900,"place":"PM95"},{"band":28,"links":"1","far":"0","med":800,"best":800,"place":"JN58"},{"band":999,"links":"9","far":"0","med":1,"best":1,"place":""}]}"""
        val b = HfLive.parse(json, y, x); same("bands", listOf("40 m", "20 m", "10 m"), b.map { it.name }); same("order", listOf("20 m", "40 m", "10 m"), HfLive.rank(b).map { it.name }); same("direction", "NE", b[1].toward)
        val a = HfLive.answer(b); check("cel mai bine 20 m" in a && "Pentru Europa: 40 m" in a) { a }; same("closed", "aproape închisă", HfLive.word(b[2])); same("card", "Acum merge: 20 m, 40 m", HfLive.short(b)); check("Nicio bandă" in HfLive.answer(emptyList()))
        // Totals of a real answer: 40 m has most European links although its median distance is above 1500 km.
        val real = HfLive.parse("""{"data":[{"band":1,"links":4,"far":0,"eu":4,"med":1562,"best":1366,"place":"JO22"},{"band":3,"links":42,"far":0,"eu":42,"med":1246,"best":2343,"place":"IN53"},{"band":5,"links":6,"far":0,"eu":6,"med":1750,"best":1757,"place":"IO90"},{"band":7,"links":217,"far":1,"eu":212,"med":1701,"best":3519,"place":"LL69"},{"band":10,"links":4,"far":1,"eu":1,"med":3416,"best":3302,"place":"LL69"},{"band":14,"links":3,"far":2,"eu":0,"med":8909,"best":8976,"place":"PM74"},{"band":21,"links":2,"far":0,"eu":0,"med":9991,"best":0,"place":""}]}""", y, x)
        val said2 = HfLive.answer(real); check("cel mai bine 40 m" in said2 && "Pentru Europa: 40 m" in said2 && "80 m" !in said2 && "distanțe mari: 20 m, până la 8976 km" in said2) { said2 }; same("nothing confirmed", 0, real.last().best); same("no direction", "", real.last().toward)
        check("sure" in q && "band IN (1, 3, 5, 7, 10, 14, 18, 21, 24, 28, 50)" in q)
        println("PASS: audio sources and times, imported and network audio, weather warnings, new devices, hidden devices, network names, mobile survey and report, propagation reports")
    }
}
